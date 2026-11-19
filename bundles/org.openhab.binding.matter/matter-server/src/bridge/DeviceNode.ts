// Include this first to auto-register Crypto, Network and Time Node.js implementations
import "@matter/node";

import {
    Environment,
    Logger,
    MatterAggregateError,
    MaybePromise,
    StorageContext,
    StorageService,
} from "@matter/general";
import { AdministratorCommissioning } from "@matter/main/clusters";
import { Endpoint, ServerNode } from "@matter/node";
import { BasicInformationServer, BridgedDeviceBasicInformationServer } from "@matter/node/behaviors";
import { AggregatorEndpoint } from "@matter/node/endpoints";
import { DeviceCommissioner, FabricManager } from "@matter/protocol";
import { FabricIndex, VendorId } from "@matter/types";
import { BridgeEvent, BridgeEventType, EventType } from "../MessageTypes";
import { BridgeCommissioningServer } from "./behaviors";
import { BridgeController } from "./BridgeController";
import { DeviceFunctions } from "./DeviceFunctions";

import {
    BaseDeviceType,
    ColorDeviceType,
    ContactSensorDeviceType,
    DimmableDeviceType,
    DoorLockDeviceType,
    EndpointIdentity,
    FanDeviceType,
    HumiditySensorType,
    OccupancySensorDeviceType,
    OnOffLightDeviceType,
    OnOffPlugInDeviceType,
    TemperatureSensorType,
    ThermostatDeviceType,
    WindowCoveringDeviceType,
} from "./devices";
import { ModeSelectDeviceType } from "./devices/ModeSelectDeviceType";

type DeviceClass = new (
    bridgeController: BridgeController,
    attributeMap: { [key: string]: any },
    id: string,
    nodeLabel: string,
    productName: string,
    productLabel: string,
    serialNumber: string,
    reachable: boolean,
    identity: EndpointIdentity,
) => BaseDeviceType;

const DEVICE_TYPES: { [key: string]: DeviceClass } = {
    OnOffLight: OnOffLightDeviceType,
    OnOffPlugInUnit: OnOffPlugInDeviceType,
    DimmableLight: DimmableDeviceType,
    Thermostat: ThermostatDeviceType,
    WindowCovering: WindowCoveringDeviceType,
    DoorLock: DoorLockDeviceType,
    TemperatureSensor: TemperatureSensorType,
    HumiditySensor: HumiditySensorType,
    OccupancySensor: OccupancySensorDeviceType,
    ContactSensor: ContactSensorDeviceType,
    Fan: FanDeviceType,
    ColorLight: ColorDeviceType,
    ModeSelect: ModeSelectDeviceType,
};

const logger = Logger.get("DeviceNode");

/**
 * This represents the root device node for the Matter Bridge, creates the initial aggregator endpoint, adds devices to the bridge, and manages storage
 */
export class DeviceNode {
    static DEFAULT_NODE_ID = "oh-bridge";

    private server: ServerNode | null = null;
    #environment: Environment = Environment.default;

    private aggregator: Endpoint<AggregatorEndpoint> | null = null;
    private devices: Map<string, BaseDeviceType> = new Map();
    private storageService: StorageService;
    private deviceFunctions: DeviceFunctions;

    constructor(
        private bridgeController: BridgeController,
        private storagePath: string,
        private deviceName: string,
        private vendorName: string,
        private passcode: number,
        private discriminator: number,
        private vendorId: number,
        private productName: string,
        private productId: number,
        private port: number,
    ) {
        logger.info(`Device Node Storage location: ${this.storagePath} (Directory)`);
        this.#environment.vars.set("storage.path", this.storagePath);
        this.storageService = this.#environment.get(StorageService);
        this.deviceFunctions = new DeviceFunctions(this.bridgeController);
        this.#environment.set(DeviceFunctions, this.deviceFunctions);
        this.deviceFunctions.commissionable.on(() => this.#sendCommissioningStatus());
    }

    //public methods

    public async initializeBridge(resetStorage: boolean = false) {
        await this.close();
        // Give the OS a moment to release the operational port before re-binding.
        await new Promise(resolve => setTimeout(resolve, 250));
        logger.info(`Initializing bridge`);
        await this.#init();
        if (resetStorage) {
            logger.info(`!!! Erasing ServerNode Storage !!!`);
            await this.server?.erase();
            await this.close();
            await this.#withBridgeStorage(storage => storage.clearAll());
            logger.info(`Initializing bridge again`);
            await this.#init();
        }
        logger.info(`Bridge initialized`);
    }

    public async startBridge() {
        if (this.devices.size === 0) {
            throw new Error("No devices added, not starting");
        }
        if (!this.server) {
            throw new Error("Server not initialized, not starting");
        }
        if (this.server.lifecycle.isOnline) {
            throw new Error("Server is already started, not starting");
        }
        const events = this.server.events;
        // Also covers windows opened by a paired app, and the window that closes when pairing completes
        events.administratorCommissioning.windowStatus$Changed.on(() => this.#sendCommissioningStatus());
        events.commissioning.commissioned.on(() => this.#sendCommissioningStatus());
        events.commissioning.decommissioned.on(() => this.#sendCommissioningStatus());
        logger.info(this.server);
        logger.info(`Starting bridge`);
        await this.server.start();
        logger.info(`Bridge started`);
        this.#sendCommissioningStatus();
        await this.#withBridgeStorage(storage => storage.set("lastStart", Date.now()));
    }

    public async close() {
        await this.server?.close();
        this.server = null;
        this.devices.clear();
    }

    public async addEndpoint(
        deviceType: string,
        id: string,
        nodeLabel: string,
        productName: string,
        productLabel: string,
        serialNumber: string,
        attributeMap: { [key: string]: any },
        reachable = true,
    ) {
        if (this.devices.has(id)) {
            throw new Error(`Device ${id} already exists!`);
        }
        const device = this.#createDevice(
            deviceType,
            id,
            nodeLabel,
            productName,
            productLabel,
            serialNumber,
            attributeMap,
            reachable,
        );
        await this.#addDevice(id, device);
    }

    /**
     * Replaces an endpoint whose clusters changed. A device of the same type keeps its endpoint number and unique id,
     * so paired ecosystems keep it as the same device.
     */
    public async updateEndpoint(
        deviceType: string,
        id: string,
        nodeLabel: string,
        productName: string,
        productLabel: string,
        serialNumber: string,
        attributeMap: { [key: string]: any },
        reachable = true,
    ) {
        const existing = this.devices.get(id);
        let identity: EndpointIdentity = {};
        if (existing !== undefined && existing.constructor === this.#deviceClass(deviceType)) {
            identity = {
                number: existing.endpoint.number,
                uniqueId: existing.endpoint.stateOf(BridgedDeviceBasicInformationServer).uniqueId,
            };
        }
        // Build the new device first so bad options leave the current endpoint in place
        const device = this.#createDevice(
            deviceType,
            id,
            nodeLabel,
            productName,
            productLabel,
            serialNumber,
            attributeMap,
            reachable,
            identity,
        );
        await this.removeEndpoint(id);
        await this.#addDevice(id, device);
        if (identity.uniqueId !== undefined) {
            // Set after adding, as matter.js does not store values passed when the endpoint is created
            await device.endpoint.setStateOf(BridgedDeviceBasicInformationServer, { uniqueId: identity.uniqueId });
        }
    }

    /**
     * Tells paired ecosystems that the bridge's devices changed, so they read its structure again
     */
    public async increaseConfigurationVersion() {
        await this.#getStartedServer().act(agent => agent.get(BasicInformationServer).increaseConfigurationVersion());
    }

    public async removeEndpoint(id: string) {
        const device = this.devices.get(id);
        if (device === undefined) {
            return;
        }
        this.devices.delete(id);
        await device.endpoint.delete();
    }

    public async setEndpointStates(
        endpointId: string,
        states: { clusterName: string; attributeName: string; state: any }[],
    ) {
        const device = this.devices.get(endpointId);
        if (device) {
            // First notify waiters about the incoming states
            this.deviceFunctions.notifyStateWaiters(endpointId, states);
            void device.updateStates(states);
        }
    }

    public async openCommissioningWindow() {
        const dc = this.#getStartedServer().env.get(DeviceCommissioner);
        logger.debug("opening basic commissioning window");
        await dc.allowBasicCommissioning({
            onClose: () => {
                logger.debug("commissioning window closed");
                this.#sendCommissioningStatus();
            },
        });
        logger.debug("basic commissioning window open");
        this.#sendCommissioningStatus();
    }

    public async closeCommissioningWindow() {
        const server = this.#getStartedServer();
        if (!server.state.commissioning.commissioned) {
            throw new Error("Bridge is not commissioned, not closing commissioning window");
        }
        const dc = server.env.get(DeviceCommissioner);
        logger.debug("closing basic commissioning window");
        await dc.endCommissioning();
    }

    public getCommissioningState() {
        const server = this.#getStartedServer();
        return {
            pairingCodes: {
                manualPairingCode: server.state.commissioning.pairingCodes.manualPairingCode,
                qrPairingCode: server.state.commissioning.pairingCodes.qrPairingCode,
            },
            commissioningWindowOpen:
                server.env.get(DeviceCommissioner).windowStatus !==
                AdministratorCommissioning.CommissioningWindowStatus.WindowNotOpen,
        };
    }

    public getFabrics() {
        const fabricManager = this.#getStartedServer().env.get(FabricManager);
        return fabricManager.fabrics;
    }

    public async removeFabric(fabricIndex: number) {
        const fabricManager = this.#getStartedServer().env.get(FabricManager);
        const fabric = fabricManager.maybeFor(FabricIndex(fabricIndex));
        if (!fabric) {
            throw new Error(`Fabric ${fabricIndex} not found`);
        }
        await fabric.leave();
    }

    //private methods

    #deviceClass(deviceType: string) {
        const deviceClass = DEVICE_TYPES[deviceType];
        if (!deviceClass) {
            throw new Error(`Unsupported device type ${deviceType}`);
        }
        return deviceClass;
    }

    #createDevice(
        deviceType: string,
        id: string,
        nodeLabel: string,
        productName: string,
        productLabel: string,
        serialNumber: string,
        attributeMap: { [key: string]: any },
        reachable: boolean,
        identity: EndpointIdentity = {},
    ) {
        const DeviceClass = this.#deviceClass(deviceType);
        return new DeviceClass(
            this.bridgeController,
            attributeMap,
            id,
            nodeLabel,
            productName,
            productLabel,
            serialNumber,
            reachable,
            identity,
        );
    }

    async #addDevice(id: string, device: BaseDeviceType) {
        if (!this.aggregator) {
            throw new Error(`Aggregator not initialized, aborting.`);
        }
        this.devices.set(id, device);
        try {
            await this.aggregator.add(device.endpoint);
        } catch (e) {
            this.devices.delete(id);
            logger.error(`Error adding device ${id} to aggregator: ${e}`);
            if (e instanceof MatterAggregateError) {
                const errors = e.errors;
                logger.error(`Name: ${e.name} Message: ${e.message} Cause: ${e.cause}`);
                let errorMessage = "";
                for (const error of errors) {
                    errorMessage += `Error: ${error.message} Cause: ${error.cause}\n`;
                }
                logger.error(errorMessage);
                throw new Error(errorMessage);
            }
            throw e;
        }
    }

    async #init() {
        const uniqueId = await this.#uniqueIdForBridge();
        logger.info(`Unique ID: ${uniqueId}`);
        /**
         * Create a Matter ServerNode, which contains the Root Endpoint and all relevant data and configuration
         */
        try {
            // Groupcast is left out because it adds AccessControl features that matter.js 0.17 cannot load. After a
            // downgrade the bridge would lose the access settings of every paired app.
            this.server = await ServerNode.create(
                ServerNode.RootEndpointWithoutGroupcast.with(BridgeCommissioningServer),
                {
                    // Required: Give the Node a unique ID which is used to store the state of this node
                    id: DeviceNode.DEFAULT_NODE_ID,

                    // Provide Network relevant configuration like the port
                    // Optional when operating only one device on a host, Default port is 5540
                    network: {
                        port: this.port,
                        // Only the controller uses Bluetooth
                        ble: false,
                    },

                    // Provide Commissioning relevant settings
                    // Optional for development/testing purposes
                    commissioning: {
                        passcode: this.passcode,
                        discriminator: this.discriminator,
                    },

                    // Provide Node announcement settings
                    // Optional: If Ommitted some development defaults are used
                    productDescription: {
                        name: this.deviceName,
                        deviceType: AggregatorEndpoint.deviceType,
                    },

                    // Provide defaults for the BasicInformation cluster on the Root endpoint
                    // Optional: If Omitted some development defaults are used
                    basicInformation: {
                        vendorName: this.vendorName,
                        vendorId: VendorId(this.vendorId),
                        nodeLabel: this.productName,
                        productName: this.productName,
                        productLabel: this.productName,
                        productId: this.productId,
                        uniqueId: uniqueId,
                    },
                },
            );
            this.aggregator = new Endpoint(AggregatorEndpoint, { id: "aggregator" });
            await this.server.add(this.aggregator);
            logger.info(`ServerNode created with uniqueId: ${uniqueId}`);
        } catch (e) {
            logger.error(`Error starting server: ${e}`);
            throw e;
        }
    }

    #getStartedServer() {
        if (!this.server || !this.server.lifecycle.isOnline) {
            throw new Error("Server not ready");
        }
        return this.server;
    }

    /**
     * Runs fn with the bridge's own storage and closes it afterwards. Storage that stays open keeps its lock file
     * until the process exits.
     */
    async #withBridgeStorage<T>(fn: (storage: StorageContext) => MaybePromise<T>) {
        const manager = await this.storageService.open(DeviceNode.DEFAULT_NODE_ID);
        try {
            return await fn(manager.createContext("openhab"));
        } finally {
            await manager.close();
        }
    }

    async #uniqueIdForBridge() {
        return this.#withBridgeStorage<string>(async storage => {
            const basicContext = storage.createContext("basicInformation");
            if (await basicContext.has("uniqueId")) {
                return basicContext.get<string>("uniqueId");
            }
            const uniqueId = BasicInformationServer.createUniqueId();
            await basicContext.set("uniqueId", uniqueId);
            return uniqueId;
        });
    }

    #sendCommissioningStatus() {
        if (!this.server?.lifecycle.isOnline) {
            return;
        }
        const state = this.getCommissioningState();
        const be: BridgeEvent = {
            type: BridgeEventType.EventTriggered,
            data: {
                eventName: state.commissioningWindowOpen ? "commissioningWindowOpen" : "commissioningWindowClosed",
                data: state.pairingCodes,
            },
        };
        this.bridgeController.ws.sendEvent(EventType.BridgeEvent, be);
    }
}
