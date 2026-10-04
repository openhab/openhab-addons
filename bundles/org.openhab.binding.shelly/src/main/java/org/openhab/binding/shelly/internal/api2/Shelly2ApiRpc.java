/*
 * Copyright (c) 2010-2026 Contributors to the openHAB project
 *
 * See the NOTICE file(s) distributed with this work for additional
 * information.
 *
 * This program and the accompanying materials are made available under the
 * terms of the Eclipse Public License 2.0 which is available at
 * http://www.eclipse.org/legal/epl-2.0
 *
 * SPDX-License-Identifier: EPL-2.0
 */
package org.openhab.binding.shelly.internal.api2;

import static org.openhab.binding.shelly.internal.ShellyBindingConstants.*;
import static org.openhab.binding.shelly.internal.api.ShellyApiLightUtil.*;
import static org.openhab.binding.shelly.internal.api1.Shelly1ApiJsonDTO.*;
import static org.openhab.binding.shelly.internal.api2.Shelly2ApiJsonDTO.*;
import static org.openhab.binding.shelly.internal.api2.dto.Shelly2DeviceJsonDTO.*;
import static org.openhab.binding.shelly.internal.api2.dto.ShellyBluJsonDTO.*;
import static org.openhab.binding.shelly.internal.api2.dto.ShellyCameraJsonDTO.*;
import static org.openhab.binding.shelly.internal.api2.dto.ShellyPresenceJsonDTO.*;
import static org.openhab.binding.shelly.internal.util.ShellyUtils.*;

import java.io.BufferedReader;
import java.io.EOFException;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.UncheckedIOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.stream.Collectors;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.eclipse.jetty.client.ContentResponse;
import org.eclipse.jetty.client.Request;
import org.eclipse.jetty.http.HttpHeader;
import org.eclipse.jetty.http.HttpMethod;
import org.eclipse.jetty.http.HttpStatus;
import org.eclipse.jetty.io.EofException;
import org.eclipse.jetty.websocket.api.StatusCode;
import org.eclipse.jetty.websocket.client.WebSocketClient;
import org.openhab.binding.shelly.internal.api.ShellyApiException;
import org.openhab.binding.shelly.internal.api.ShellyApiInterface;
import org.openhab.binding.shelly.internal.api.ShellyApiResult;
import org.openhab.binding.shelly.internal.api.ShellyDeviceProfile;
import org.openhab.binding.shelly.internal.api1.Shelly1ApiJsonDTO.ShellyInputState;
import org.openhab.binding.shelly.internal.api1.Shelly1ApiJsonDTO.ShellyOtaCheckResult;
import org.openhab.binding.shelly.internal.api1.Shelly1ApiJsonDTO.ShellyRollerStatus;
import org.openhab.binding.shelly.internal.api1.Shelly1ApiJsonDTO.ShellySettingsDevice;
import org.openhab.binding.shelly.internal.api1.Shelly1ApiJsonDTO.ShellySettingsLogin;
import org.openhab.binding.shelly.internal.api1.Shelly1ApiJsonDTO.ShellySettingsRelay;
import org.openhab.binding.shelly.internal.api1.Shelly1ApiJsonDTO.ShellySettingsRgbwLight;
import org.openhab.binding.shelly.internal.api1.Shelly1ApiJsonDTO.ShellySettingsStatus;
import org.openhab.binding.shelly.internal.api1.Shelly1ApiJsonDTO.ShellySettingsUpdate;
import org.openhab.binding.shelly.internal.api1.Shelly1ApiJsonDTO.ShellyShortLightStatus;
import org.openhab.binding.shelly.internal.api1.Shelly1ApiJsonDTO.ShellyStatusLight;
import org.openhab.binding.shelly.internal.api1.Shelly1ApiJsonDTO.ShellyStatusLightChannel;
import org.openhab.binding.shelly.internal.api1.Shelly1ApiJsonDTO.ShellyStatusSensor;
import org.openhab.binding.shelly.internal.api2.Shelly2ApiJsonDTO.Shelly2AuthChallenge;
import org.openhab.binding.shelly.internal.api2.Shelly2ApiJsonDTO.Shelly2AuthRsp;
import org.openhab.binding.shelly.internal.api2.Shelly2ApiJsonDTO.Shelly2NotifyEvent;
import org.openhab.binding.shelly.internal.api2.Shelly2ApiJsonDTO.Shelly2NotifyEventData;
import org.openhab.binding.shelly.internal.api2.Shelly2ApiJsonDTO.Shelly2RpcBaseMessage;
import org.openhab.binding.shelly.internal.api2.Shelly2ApiJsonDTO.Shelly2RpcNotifyEvent;
import org.openhab.binding.shelly.internal.api2.Shelly2ApiJsonDTO.Shelly2RpcNotifyStatus;
import org.openhab.binding.shelly.internal.api2.Shelly2ApiJsonDTO.Shelly2RpcNotifyStatus.Shelly2NotifyStatus;
import org.openhab.binding.shelly.internal.api2.Shelly2ApiJsonDTO.Shelly2RpcRequest;
import org.openhab.binding.shelly.internal.api2.Shelly2ApiJsonDTO.Shelly2RpcRequest.Shelly2RpcRequestParams;
import org.openhab.binding.shelly.internal.api2.Shelly2ApiJsonDTO.Shelly2WsConfigResponse;
import org.openhab.binding.shelly.internal.api2.Shelly2ApiJsonDTO.Shelly2WsConfigResponse.Shelly2WsConfigResult;
import org.openhab.binding.shelly.internal.api2.Shelly2ApiJsonDTO.ShellyScriptListResponse;
import org.openhab.binding.shelly.internal.api2.Shelly2ApiJsonDTO.ShellyScriptListResponse.ShellyScriptListEntry;
import org.openhab.binding.shelly.internal.api2.Shelly2ApiJsonDTO.ShellyScriptPutCodeParams;
import org.openhab.binding.shelly.internal.api2.Shelly2ApiJsonDTO.ShellyScriptResponse;
import org.openhab.binding.shelly.internal.api2.dto.Shelly2ConfigJsonDTO.Shelly2APClientList;
import org.openhab.binding.shelly.internal.api2.dto.Shelly2ConfigJsonDTO.Shelly2APClientList.Shelly2APClient;
import org.openhab.binding.shelly.internal.api2.dto.Shelly2ConfigJsonDTO.Shelly2ConfigParms;
import org.openhab.binding.shelly.internal.api2.dto.Shelly2ConfigJsonDTO.Shelly2DevConfigBle.Shelly2DevConfigBleObserver;
import org.openhab.binding.shelly.internal.api2.dto.Shelly2ConfigJsonDTO.Shelly2DeviceConfig.Shelly2GetConfigResult;
import org.openhab.binding.shelly.internal.api2.dto.Shelly2ConfigJsonDTO.Shelly2DeviceConfigAp;
import org.openhab.binding.shelly.internal.api2.dto.Shelly2ConfigJsonDTO.Shelly2DeviceConfigAp.Shelly2DeviceConfigApRE;
import org.openhab.binding.shelly.internal.api2.dto.Shelly2StatusJsonDTO.Shelly2DeviceStatus.Shelly2DeviceStatusResult;
import org.openhab.binding.shelly.internal.api2.dto.Shelly2StatusJsonDTO.Shelly2DeviceStatus.Shelly2DeviceStatusSysAvlUpdate;
import org.openhab.binding.shelly.internal.api2.dto.ShellyCameraJsonDTO.Shelly2CameraConfig.Shelly2CameraEnable;
import org.openhab.binding.shelly.internal.api2.dto.ShellyLightJsonDTO.Shelly2DeviceStatusLight;
import org.openhab.binding.shelly.internal.api2.dto.ShellyLightJsonDTO.Shelly2RGBCCTStatus;
import org.openhab.binding.shelly.internal.api2.dto.ShellyLightJsonDTO.Shelly2RGBWStatus;
import org.openhab.binding.shelly.internal.api2.dto.ShellyLoraJsonDTO.Shelly2NotifyEventLoraInfo;
import org.openhab.binding.shelly.internal.api2.dto.ShellyPresenceJsonDTO.Shelly2StatusPresence;
import org.openhab.binding.shelly.internal.config.ShellyApiConfiguration;
import org.openhab.binding.shelly.internal.handler.ShellyCameraHandler;
import org.openhab.binding.shelly.internal.handler.ShellyComponents;
import org.openhab.binding.shelly.internal.handler.ShellyThingInterface;
import org.openhab.binding.shelly.internal.handler.ShellyThingTable;
import org.openhab.binding.shelly.internal.util.ShellyVersionComparator;
import org.openhab.core.library.unit.SIUnits;
import org.openhab.core.library.unit.Units;
import org.openhab.core.thing.ThingStatusDetail;
import org.openhab.core.thing.ThingTypeUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * {@link Shelly2ApiRpc} implements Gen2 RPC interface
 *
 * @author Markus Michels - Initial contribution
 */
@NonNullByDefault
public class Shelly2ApiRpc extends Shelly2ApiClient implements ShellyApiInterface, Shelly2RpctInterface {
    private static final String REALM_WALLDISPLAY = "ShellyWallDisplay";

    private final Logger logger = LoggerFactory.getLogger(Shelly2ApiRpc.class);
    private final ShellyThingInterface owner;
    private final ShellyThingTable thingTable;

    protected volatile boolean initialized;
    protected final boolean alwaysOn;
    // All access must be guarded by "this"
    private @Nullable Shelly2RpcSocket rpcSocket;
    private volatile @Nullable Shelly2AuthChallenge authInfo;
    // The Wall Display rejects the Digest Authorization header on POST /rpc, it wants the "auth" object in the message
    private volatile @Nullable Shelly2AuthChallenge bodyAuthInfo;
    // collapses concurrent refreshes of a stale nonce onto one, each extra nonce fills the device's nonce cache
    private final Object authLock = new Object();
    private volatile @Nullable String pendingAsyncMethod;
    private final WebSocketClient client;
    private final ScheduledExecutorService scheduler;
    private final Shelly2DebugLogController debugLog;

    // Pro/Plus RGBW(W) PM: RPC method family per settings.lights[i].apiComponent tag - replaces per-call-site
    // profile-string checks (SHELLY2_PROFILE_CCTX2.equals(...)) with a single lookup, correct for hybrid profiles.
    private record LightRpcMethods(String getStatus, String set, String setConfig) {
    }

    private static final LightRpcMethods LIGHT_RPC_METHODS_LIGHT = new LightRpcMethods(SHELLYRPC_METHOD_LIGHT_STATUS,
            SHELLYRPC_METHOD_LIGHT_SET, SHELLYRPC_METHOD_LIGHT_SETCONFIG);
    private static final Map<ShellyLightApiComponent, LightRpcMethods> LIGHT_RPC_METHODS = Map.of(
            ShellyLightApiComponent.RGB,
            new LightRpcMethods(SHELLYRPC_METHOD_RGB_STATUS, SHELLYRPC_METHOD_RGB_SET, SHELLYRPC_METHOD_RGB_SETCONFIG),
            ShellyLightApiComponent.RGBW,
            new LightRpcMethods(SHELLYRPC_METHOD_RGBW_STATUS, SHELLYRPC_METHOD_RGBW_SET,
                    SHELLYRPC_METHOD_RGBW_SETCONFIG),
            ShellyLightApiComponent.CCT,
            new LightRpcMethods(SHELLYRPC_METHOD_CCT_STATUS, SHELLYRPC_METHOD_CCT_SET, SHELLYRPC_METHOD_CCT_SETCONFIG),
            ShellyLightApiComponent.LIGHT, LIGHT_RPC_METHODS_LIGHT);

    private ShellyLightApiComponent lightComponentTag(ShellyDeviceProfile profile, int index) {
        return tagAt(profile.settings.lights, index);
    }

    private LightRpcMethods lightRpcMethods(ShellyDeviceProfile profile, int index) {
        LightRpcMethods methods = LIGHT_RPC_METHODS.get(lightComponentTag(profile, index));
        return methods != null ? methods : LIGHT_RPC_METHODS_LIGHT;
    }

    /**
     * Regular constructor - called by Thing handler
     *
     * @param thingName Symbolic thing name
     * @param thing Thing Handler (ThingHandlerInterface)
     * @param scheduler the {@link ScheduledExecutorService} to use for scheduling.
     */
    public Shelly2ApiRpc(String thingName, ShellyThingTable thingTable, ShellyThingInterface thing,
            ShellyApiConfiguration config, WebSocketClient webSocketClient, ScheduledExecutorService scheduler) {
        super(thingName, config, thing);
        this.owner = thing;
        this.thingTable = thingTable;
        this.client = webSocketClient;
        this.scheduler = scheduler;
        this.alwaysOn = profile.alwaysOn;
        this.debugLog = new Shelly2DebugLogController(thingName, this, config, webSocketClient);
    }

    @Override
    public synchronized void initialize() {
        reattachThing();
        if (alwaysOn) {
            // dispose, not just disconnect: late Jetty callbacks of the replaced socket must not reach this handler
            Shelly2RpcSocket oldSocket = this.rpcSocket;
            this.rpcSocket = null;
            if (oldSocket != null) {
                oldSocket.dispose();
            }
            InetSocketAddress socketAddr = config.getDeviceSocketAddress();
            if (socketAddr == null) {
                logger.warn("{}: Failed to initialize because the IP address is unknown", thingName);
                return;
            }
            Shelly2RpcSocket rpcSocket = new Shelly2RpcSocket(thingName, thingTable, socketAddr, client, scheduler);
            rpcSocket.addMessageHandler(this);
            this.rpcSocket = rpcSocket;
        }

        initialized = true;
    }

    @Override
    public boolean isInitialized() {
        return initialized;
    }

    @Override
    public void startScan() {
        try {
            if (!profile.isBlu) { // Do not try for BLU devices
                installScript(SHELLY2_BLU_GWSCRIPT, config.getEnableBluGateway(), true);
            }
        } catch (ShellyApiException e) {
            logger.trace("{}: Unable to start/stop {}", thingName, SHELLY2_BLU_GWSCRIPT);
        }
    }

    @Override
    public ShellyDeviceProfile getDeviceProfile(ThingTypeUID thingTypeUID, @Nullable ShellySettingsDevice devInfo)
            throws ShellyApiException {
        ShellyDeviceProfile profile = this.profile;
        boolean firstInit = !profile.initialized;

        Shelly2GetConfigResult dc = initProfile(profile, thingTypeUID, devInfo);
        if (profile.hasBattery) {
            checkSetWsCallback();
        }

        if (firstInit && alwaysOn) {
            getStatus(); // make sure profile.status is initialized (e.g. relay/meter status)
            asyncApiRequest(SHELLYRPC_METHOD_GETSTATUS); // request periodic status updates from device
        }

        profile.initialized = true;

        var sys = dc.sys;
        var debug = sys != null ? sys.debug : null;
        var debugWs = debug != null ? debug.websocket : null;
        if (profile.capDebugLog && debugWs != null && getBool(debugWs.enable)) {
            debugLog.resume();
        }

        try {
            var ble = dc.ble;
            if (alwaysOn && ble != null) {
                boolean enableBluGateway = config.getEnableBluGateway();
                logger.debug("{}: BLU Gateway support is {} for this device", thingName,
                        enableBluGateway ? "enabled" : "disabled");
                if (enableBluGateway) {
                    if (profile.fwVersion.isEmpty()) {
                        // fw version not resolved yet (e.g. transient during device boot); skip for now rather
                        // than risk taking the legacy BLE.SetConfig branch on an actual FW 2.0+ device
                        logger.debug("{}: Firmware version unknown, skipping BLU Gateway setup for now", thingName);
                    } else {
                        boolean restart = false;
                        ShellyVersionComparator versionComparator = new ShellyVersionComparator();
                        if (versionComparator.compare(profile.fwVersion, SHELLY2_API_FW_BLEAUTOSCAN) >= 0) {
                            // FW 2.0 removed the BLE enable/observer config; scanning auto-activates when the
                            // script starts, so calling setBluetooth() here would only get rejected by the device
                            installScript(SHELLY2_BLU_GWSCRIPT, true);
                        } else {
                            boolean bluetooth = getBool(ble.enable);
                            Shelly2DevConfigBleObserver bleObserver = ble.observer;
                            boolean observer = bleObserver != null && getBool(bleObserver.enable);
                            if (!bluetooth) {
                                logger.debug("{}: Bluetooth will be enabled to activate BLU Gateway mode", thingName);
                            }
                            if (observer) {
                                logger.debug("{}: Shelly Cloud Bluetooth Gateway conflicts with openHAB, disabling it",
                                        thingName);
                            }
                            if (!bluetooth || observer) {
                                logger.info("{}: Setup openHAB BLU Gateway", thingName);
                                restart = setBluetooth(true);
                                bluetooth = true; // setBluetooth() didn't throw, so BLE.SetConfig succeeded
                            }

                            installScript(SHELLY2_BLU_GWSCRIPT, enableBluGateway && bluetooth);
                        }

                        if (restart) {
                            logger.info("{}: Restart device to activate BLU Gateway", thingName);
                            deviceReboot();
                            getThing().reinitializeThing();
                        }
                    }
                } else {
                    installScript(SHELLY2_BLU_GWSCRIPT, false);
                }
            }
        } catch (ShellyApiException e) {
            logger.debug("{}: Device config failed", thingName, e);
        }

        return profile;
    }

    private void checkSetWsCallback() throws ShellyApiException {
        Shelly2ConfigParms wsConfig = apiRequest(SHELLYRPC_METHOD_WSGETCONFIG, null, Shelly2ConfigParms.class);
        String url = config.getWebSocketCallback();
        if (!url.isEmpty() && (!getBool(wsConfig.enable) || !url.equalsIgnoreCase(getString(wsConfig.server)))) {
            logger.debug("{}: A battery device was detected without correct callback, fix it", thingName);
            wsConfig.enable = true;
            wsConfig.server = url;
            Shelly2RpcRequest request = new Shelly2RpcRequest();
            request.id = 0;
            request.method = SHELLYRPC_METHOD_WSSETCONFIG;
            request.params.config = wsConfig;
            Shelly2WsConfigResponse response = apiRequest(SHELLYRPC_METHOD_WSSETCONFIG, request.params,
                    Shelly2WsConfigResponse.class);
            Shelly2WsConfigResult result = response.result;
            if (result != null && getBool(result.restartRequired)) {
                logger.info("{}: WebSocket callback was updated, device is restarting", thingName);
                getThing().getApi().deviceReboot();
                getThing().reinitializeThing();
            }
        }
    }

    protected void installScript(String script, boolean install) throws ShellyApiException {
        installScript(script, install, false);
    }

    /**
     * Installs, updates or removes a script on the device.
     *
     * @param script name of the script
     * @param install true to install/start the script, false to remove it
     * @param restart true to restart the script even if the current version is already running. The restart empties
     *            the scanner's device cache, so already known BLU devices announce themselves again when they send
     *            their next packet. The Inbox scan uses this.
     * @throws ShellyApiException on API errors
     */
    protected void installScript(String script, boolean install, boolean restart) throws ShellyApiException {
        try {
            ShellyScriptListResponse scriptList = apiRequest(
                    new Shelly2RpcRequest().withMethod(SHELLYRPC_METHOD_SCRIPT_LIST), ShellyScriptListResponse.class);
            int ourId = -1;
            String code = "";

            if (install) {
                logger.debug("{}: Install or restart script {} on Shelly Device", thingName, script);
            }
            boolean running = false, upload = false;
            for (ShellyScriptListEntry s : scriptEntries(scriptList)) {
                Integer id = s.id;
                if (id != null && getString(s.name).startsWith(script)) {
                    ourId = id;
                    running = getBool(s.running);
                    logger.debug("{}: Script {} is already installed, id={}", thingName, script, ourId);
                    break;
                }
            }

            if (!install) {
                if (ourId != -1) {
                    startScript(ourId, false);
                    enableScript(script, ourId, false);
                    deleteScript(ourId);
                    logger.debug("{}: Script {} was disabled, id={}", thingName, script, ourId);
                }
                return;
            }

            // a user-supplied file overrides the version bundled in the JAR, e.g. to enable DEBUG/TRACE
            File userFile = new File(USERDATA_SCRIPT_FOLDER, script);
            if (userFile.isFile()) {
                try {
                    code = Files.readString(userFile.toPath(), StandardCharsets.UTF_8);
                    logger.info("{}: Using custom script {} from {}", thingName, script, userFile);
                } catch (IOException e) {
                    logger.warn("{}: Unable to read custom script {}, falling back to bundled version", thingName,
                            userFile, e);
                }
            }

            if (code.isEmpty()) {
                String file = BUNDLE_RESOURCE_SCRIPTS + "/" + script;
                ClassLoader cl = Shelly2ApiRpc.class.getClassLoader();
                if (cl != null) {
                    try (InputStream inputStream = cl.getResourceAsStream(file)) {
                        if (inputStream != null) {
                            code = new BufferedReader(new InputStreamReader(inputStream, StandardCharsets.UTF_8))
                                    .lines().collect(Collectors.joining("\n"));
                        }
                    } catch (IOException | UncheckedIOException e) {
                        logger.debug("{}: Installation of script {} failed: Unable to read {} from bundle resources!",
                                thingName, script, file, e);
                    }
                }
            }

            if (ourId == -1) {
                // script not installed -> install it
                upload = true;
            } else {
                try {
                    // verify that the same code version is active (avoid unnecessary flash updates)
                    ShellyScriptResponse rsp = apiRequest(
                            new Shelly2RpcRequest().withMethod(SHELLYRPC_METHOD_SCRIPT_GETCODE).withId(ourId),
                            ShellyScriptResponse.class);
                    if (!getString(rsp.data).trim().equals(code.trim())) {
                        logger.debug("{}: A newer script version was found, updating", thingName);
                        upload = true;
                    } else if (running) {
                        enableScript(script, ourId, true); // ensure auto-start flag is set
                        if (restart) {
                            logger.debug("{}: Restarting script {}", thingName, script);
                            if (!startScript(ourId, false) || !startScript(ourId, true)) {
                                logger.warn("{}: Failed to restart script {}", thingName, script);
                            }
                        } else {
                            // Same version already running — nothing to do; leave it undisturbed so no
                            // event gap is created and no risk of a silent restart failure.
                            logger.debug("{}: Script {} already running with current version, leaving it", thingName,
                                    script);
                        }
                        return;
                    } else {
                        // Same version but not running — start it
                        logger.debug("{}: Script {} installed but not running, starting it", thingName, script);
                        enableScript(script, ourId, true);
                        if (!startScript(ourId, true)) {
                            logger.warn("{}: Failed to start script {}", thingName, script);
                        }
                        return;
                    }
                } catch (ShellyApiException e) {
                    logger.debug("{}: Unable to read current script code -> force update (device returned: {})",
                            thingName, e.getMessage());
                    upload = true;
                }
            }

            // upload=true from here: stop and delete the old script before uploading new code
            if (running) {
                startScript(ourId, false);
                running = false;
            }
            if (upload && ourId != -1) {
                deleteScript(ourId);
            }

            if (upload) {
                logger.debug("{}: Script will be installed...", thingName);

                if (ourId == -1) {
                    // find free script id
                    for (ourId = 1; ourId <= MAX_SCRIPT_ID; ourId++) {
                        if (!testScriptId(scriptList, ourId)) {
                            break;
                        }
                    }
                }
                if (ourId <= MAX_SCRIPT_ID) {
                    // Create new script, get id
                    ShellyScriptResponse rsp = apiRequest(new Shelly2RpcRequest()
                            .withMethod(SHELLYRPC_METHOD_SCRIPT_CREATE).withId(ourId).withName(script),
                            ShellyScriptResponse.class);
                    Integer createdId = rsp.id;
                    if (createdId == null) {
                        throw new ShellyApiException("Script.Create returned no script id");
                    }
                    ourId = createdId;
                    logger.debug("{}: Script has been created, id={}", thingName, ourId);
                } else {
                    logger.warn("{}: Too many scripts installed on this device, cannot install {}", thingName, script);
                    return;
                }
            }

            if (upload) {
                // Put script code for generated id
                ShellyScriptPutCodeParams parms = new ShellyScriptPutCodeParams();
                parms.id = ourId;
                parms.append = false;
                int length = code.length(), processed = 0, chunk = 1;
                do {
                    int nextlen = Math.min(SCRIPT_CHUNK_SIZE, length - processed);
                    parms.code = code.substring(processed, processed + nextlen);
                    logger.debug("{}: Uploading chunk {} of script (total {} chars, {} processed)", thingName, chunk,
                            length, processed);
                    apiRequest(SHELLYRPC_METHOD_SCRIPT_PUTCODE, parms, String.class);
                    processed += nextlen;
                    chunk++;
                    parms.append = true;
                } while (processed < length);
                if (enableScript(script, ourId, true)) {
                    logger.info("{}: Script {} installed successfully", thingName, script);
                }
            }

            if (!startScript(ourId, true)) {
                logger.warn("{}: Failed to start script {} after installation", thingName, script);
            }
        } catch (ShellyApiException e) {
            ShellyApiResult res = e.getApiResult();
            if (res.httpCode == HttpStatus.NOT_FOUND_404) { // Shely 4Pro
                logger.debug("{}: Script {} was not installed, device doesn't support scripts", thingName, script);
            } else {
                logger.debug("{}: Unable to install script {}: {}", thingName, script, res.toString());
            }
        }
    }

    private boolean testScriptId(ShellyScriptListResponse scriptList, int id) {
        for (ShellyScriptListEntry s : scriptEntries(scriptList)) {
            Integer scriptId = s.id;
            if (scriptId != null && scriptId == id) {
                return true;
            }
        }
        return false;
    }

    private static List<ShellyScriptListEntry> scriptEntries(ShellyScriptListResponse scriptList) {
        List<ShellyScriptListEntry> scripts = scriptList.scripts;
        return scripts != null ? scripts : List.of();
    }

    private boolean startScript(int ourId, boolean start) {
        if (ourId != -1) {
            try {
                apiRequest(new Shelly2RpcRequest()
                        .withMethod(start ? SHELLYRPC_METHOD_SCRIPT_START : SHELLYRPC_METHOD_SCRIPT_STOP)
                        .withId(ourId));
                return true;
            } catch (ShellyApiException e) {
            }
        }
        return false;
    }

    private boolean enableScript(String script, int scriptId, boolean enable) {
        try {
            Shelly2RpcRequestParams params = new Shelly2RpcRequestParams();
            Shelly2ConfigParms config = new Shelly2ConfigParms();
            params.config = config;
            params.id = scriptId;
            config.name = script;
            config.enable = enable;
            apiRequest(SHELLYRPC_METHOD_SCRIPT_SETCONFIG, params, String.class);
            return true;
        } catch (ShellyApiException e) {
            logger.debug("{}: Unable to enable script {}", thingName, script, e);
            return false;
        }
    }

    private boolean deleteScript(int id) {
        if (id == -1) {
            throw new IllegalArgumentException("Invalid Script Id");
        }
        try {
            logger.debug("{}: Delete existing script with id{}", thingName, id);
            apiRequest(new Shelly2RpcRequest().withMethod(SHELLYRPC_METHOD_SCRIPT_DELETE).withId(id));
            return true;
        } catch (ShellyApiException e) {
            logger.debug("{}: Unable to delete script with id {}", thingName, id);
        }
        return false;
    }

    @Override
    public void onConnect(InetSocketAddress deviceSocketAddr, boolean connected) {
        ShellyThingInterface thing = thingTable.getThing(deviceSocketAddr);
        if (thing.isStopping()) {
            logger.debug("{}: Thing is shutting down, ignore WebSocket connect", thingName);
            return;
        }
        this.thing = thing;
        logger.debug("{}: Get thing from thingTable for {}", thingName, deviceSocketAddr);

        if (profile.initialized && alwaysOn) {
            // The periodic-status-push request is only sent once, during the initial getDeviceProfile() call, and
            // is tied to that WebSocket session. A reconnect gets a new session, so the device stops pushing
            // NotifyStatus updates until this is re-armed here; also nudge an immediate poll to close the gap.
            try {
                asyncApiRequest(SHELLYRPC_METHOD_GETSTATUS);
                getThing().requestUpdates(1, false);
            } catch (ShellyApiException e) {
                logger.debug("{}: Unable to re-arm status updates after reconnect", thingName, e);
            }
        }
    }

    @Override
    public void onNotifyStatus(Shelly2RpcNotifyStatus message) throws ShellyApiException {
        logger.debug("{}: NotifyStatus update received: {}", thingName, gson.toJson(message));
        ShellyThingInterface t = thing;
        if (t == null) {
            logger.debug("{}: No matching thing on NotifyStatus for {}, ignore (src={}, dst={})", thingName, thingName,
                    message.src, message.dst);
            return;
        }
        if (t.isStopping()) {
            logger.debug("{}: Thing is shutting down, ignore WebSocket message", thingName);
            return;
        }
        // A sleeping device set OFFLINE by the watchdog can't be polled, its next wakeup push is the only recovery
        boolean sleepDevice = !getProfile().alwaysOn;
        if (!sleepDevice && !t.isThingOnline() && t.getThingStatusDetail() != ThingStatusDetail.CONFIGURATION_PENDING) {
            logger.debug("{}: Thing is not in online state/connectable, ignore NotifyStatus", thingName);
            return;
        }

        getThing().incProtMessages();
        var error = message.error;
        if (error != null) {
            String errorMessage = getString(error.message);
            if (getInteger(error.code) == HttpStatus.UNAUTHORIZED_401 && !errorMessage.isEmpty()) {
                // WebSocket requests are fire-and-forget, so the rejected one has to be resent with auth
                Shelly2AuthChallenge auth = fromJson(gson, errorMessage, Shelly2AuthChallenge.class, false);
                if (auth != null) {
                    logger.debug("{}: Authentication requested on WebSocket channel: {}", thingName, errorMessage);
                    synchronized (authLock) {
                        authInfo = auth;
                    }
                    retryPendingAsyncRequest(auth);
                }
            } else {
                logger.debug("{}: Error status received - {} {}", thingName, error.code, errorMessage);
                incProtErrors();
            }
        }

        Shelly2NotifyStatus params = message.params;
        if (params != null) {
            if (getThing().getThingStatusDetail() != ThingStatusDetail.FIRMWARE_UPDATING) {
                getThing().setThingOnline();
            }

            boolean updated = false;
            ShellyDeviceProfile profile = getProfile();
            ShellySettingsStatus status = profile.status;
            var sys = params.sys;
            if (sys != null) {
                Boolean restartRequired = sys.restartRequired;
                if (getBool(restartRequired)) {
                    logger.warn("{}: Device requires restart to activate changes", thingName);
                }
                status.uptime = sys.uptime;
                if (restartRequired != null) {
                    status.restartRequired = restartRequired;
                    ShellyComponents.updateRestartRequired(getThing(), status);
                }
                if (sys.ramSize != null) {
                    // NotifyFullStatus only, a NotifyStatus delta must not clear the known values
                    status.ramTotal = sys.ramSize;
                    status.ramFree = sys.ramFree;
                    status.fsSize = sys.fsSize;
                    status.fsFree = sys.fsFree;
                    ShellyComponents.updateDeviceUtilization(getThing(), status);
                }
                Integer wakeupPeriod = sys.wakeupPeriod;
                if (wakeupPeriod != null) {
                    profile.updateWakeupPeriod(wakeupPeriod / 60);
                    ShellyComponents.updateWakeupPeriod(getThing());
                }
            }
            status.temperature = SHELLY_API_INVTEMP; // mark invalid
            updated |= fillDeviceStatus(status, params, true);
            if (getDouble(status.temperature) == SHELLY_API_INVTEMP) {
                // no device temp available
                status.temperature = null;
            } else {
                if (status.tmp != null) {
                    updated |= updateChannel(CHANNEL_GROUP_DEV_STATUS, CHANNEL_DEVST_ITEMP,
                            toQuantityType(getDouble(status.tmp.tC), DIGITS_NONE, SIUnits.CELSIUS));
                }
            }

            profile.status = status;
            // A wakeup without changed values still proves that a sleeping device is alive
            if (updated || !profile.alwaysOn) {
                getThing().restartWatchdog();
            }
        }
    }

    @Override
    public void onNotifyEvent(String eventJSON) throws ShellyApiException {
        logger.debug("{}: NotifyEvent  received: {}", thingName, eventJSON);
        ShellyDeviceProfile profile = getProfile();
        Shelly2RpcNotifyEvent message = fromJson(gson, eventJSON, Shelly2RpcNotifyEvent.class);

        getThing().incProtMessages();
        getThing().restartWatchdog();

        Shelly2NotifyEventData params = message.params;
        ArrayList<Shelly2NotifyEvent> events = params != null ? params.events : null;
        if (events == null) {
            logger.debug("{}: Malformed event data: {}", thingName, eventJSON);
            return;
        }
        for (Shelly2NotifyEvent e : events) {
            String event = getString(e.event);
            int id = getInteger(e.id);
            String component = getString(e.component);
            // config_changed (e.g. from the Shelly app) takes the common path below, which re-reads the config
            boolean cameraEvent = getProfile().isCamera && !SHELLY2_EVENT_CFGCHANGED.equals(event);
            if (cameraEvent && component.startsWith(SHELLY2_CAMERA_COMPONENT_PREFIX)) {
                handleCameraEvent(event);
                continue;
            }
            if (cameraEvent && component.startsWith(SHELLY2_CAMERAZONE_COMPONENT_PREFIX)) {
                getThing().onCameraZoneEvent(id, event);
                continue;
            }
            switch (event) {
                case SHELLY2_EVENT_BTNUP:
                case SHELLY2_EVENT_BTNDOWN:
                    String bgroup = getProfile().getInputGroup(id);
                    updateChannel(bgroup, CHANNEL_INPUT + profile.getInputSuffix(id),
                            getOnOff(SHELLY2_EVENT_BTNDOWN.equals(event)));
                    getThing().triggerButton(profile.getInputGroup(id), id, mapValue(MAP_INPUT_EVENT_ID, event));
                    break;

                case SHELLY2_EVENT_1PUSH:
                case SHELLY2_EVENT_2PUSH:
                case SHELLY2_EVENT_3PUSH:
                case SHELLY2_EVENT_LPUSH:
                case SHELLY2_EVENT_SLPUSH:
                case SHELLY2_EVENT_LSPUSH:
                    List<@Nullable ShellyInputState> inputs = profile.status.inputs;
                    ShellyInputState input = inputs != null && id < profile.numInputs && id < inputs.size()
                            ? inputs.get(id)
                            : null;
                    if (input != null) {
                        input.event = getString(MAP_INPUT_EVENT_TYPE.get(event));
                        input.eventCount = getInteger(input.eventCount) + 1;

                        String group = getProfile().getInputGroup(id);
                        updateChannel(group, CHANNEL_STATUS_EVENTTYPE + profile.getInputSuffix(id),
                                getStringType(input.event));
                        updateChannel(group, CHANNEL_STATUS_EVENTCOUNT + profile.getInputSuffix(id),
                                getDecimal(input.eventCount));
                        getThing().triggerButton(profile.getInputGroup(id), id, mapValue(MAP_INPUT_EVENT_ID, event));
                    }
                    break;
                case SHELLY2_EVENT_CFGCHANGED:
                    logger.debug("{}: Configuration update detected, re-initialize", thingName);
                    getThing().requestUpdates(1, true); // refresh config
                    break;
                case SHELLY2_EVENT_OTASTART:
                    logger.debug("{}: Firmware update started: {}", thingName, getString(e.msg));
                    getThing().setThingStatus(ThingStatusDetail.FIRMWARE_UPDATING, "offline.status-error-fwupgrade");
                    break;
                case SHELLY2_EVENT_OTAPROGRESS:
                    logger.debug("{}: Firmware update in progress: {}", thingName, getString(e.msg));
                    break;
                case SHELLY2_EVENT_OTADONE:
                    logger.debug("{}: Firmware update completed with status {}", thingName, getString(e.msg));
                    getThing().setThingStatus(ThingStatusDetail.DUTY_CYCLE, "offline.status-error-fwcompleted");
                    break;
                case SHELLY2_EVENT_RESTART:
                    logger.debug("{}: Device was restarted: {}", thingName, getString(e.msg));
                    getThing().setThingStatus(ThingStatusDetail.DUTY_CYCLE, "offline.status-error-restarted");
                    getThing().postEvent(ALARM_TYPE_RESTARTED, true);
                    break;
                case SHELLY2_EVENT_SLEEP:
                    logger.debug("{}: Device signaled sleep mode", thingName);
                    break;
                case SHELLY2_EVENT_WIFICONNFAILED:
                    logger.debug("{}: WiFi connect failed, check setup, reason {}", thingName, getInteger(e.reason));
                    getThing().postEvent(event, false);
                    break;
                case SHELLY2_EVENT_WIFIDISCONNECTED:
                    logger.debug("{}: WiFi disconnected, reason {}", thingName, getInteger(e.reason));
                    getThing().postEvent(event, false);
                    break;
                case SHELLY2_EVENT_FLOOD_ALARM:
                    logger.debug("{}: Flood alarm triggered", thingName);
                    getThing().postEvent(ALARM_TYPE_FLOOD, true);
                    break;
                case SHELLY2_EVENT_FLOOD_ALARM_OFF:
                    logger.debug("{}: Flood alarm cleared", thingName);
                    getThing().postEvent(ALARM_TYPE_NONE, true);
                    break;
                case SHELLY2_EVENT_FLOOD_CABLE_UNPLUGGED:
                    logger.debug("{}: Flood sensor cable unplugged", thingName);
                    getThing().postEvent(ALARM_TYPE_SENSOR_ERROR, true);
                    break;
                case SHELLY2_EVENT_BLE_SCAN_RESULT:
                    logger.trace("{}: Ignoring {} event from non-BLU BLE scanner", thingName, event);
                    break;
                case SHELLY2_EVENT_LORADATA:
                case SHELLY2_EVENT_LORA_USERRX:
                    Shelly2NotifyEventLoraInfo loraInfo = e.info;
                    String loraRaw = loraInfo != null ? loraInfo.data : null;
                    logger.debug("{}: LoRa data received ({}), payload = {}, sender = {}", thingName, event, loraRaw,
                            loraInfo != null ? loraInfo.sender : null);
                    if (loraRaw != null) {
                        updateChannel(CHANNEL_GROUP_LORA, CHANNEL_LORA_RXDATARAW, getStringType(loraRaw));
                        try {
                            byte[] rxBytes = Base64.getDecoder().decode(fixBase64Padding(loraRaw));
                            String rxData = decodeUtf8Strict(rxBytes);
                            if (rxData != null) {
                                updateChannel(CHANNEL_GROUP_LORA, CHANNEL_LORA_RXDATA, getStringType(rxData));
                            } else {
                                logger.debug("{}: LoRa RX payload is not valid UTF-8, dataRx channel not updated",
                                        thingName);
                            }
                        } catch (IllegalArgumentException ex) {
                            logger.debug("{}: LoRa RX payload is not valid Base64: {}", thingName, ex.getMessage());
                        }
                    }
                    if (loraInfo != null && loraInfo.rssi != null) {
                        updateChannel(CHANNEL_GROUP_LORA, CHANNEL_LORA_RSSI,
                                toQuantityType(loraInfo.rssi, Units.DECIBEL_MILLIWATTS));
                    }
                    if (loraInfo != null && loraInfo.snr != null) {
                        updateChannel(CHANNEL_GROUP_LORA, CHANNEL_LORA_SNR,
                                toQuantityType(loraInfo.snr, Units.DECIBEL));
                    }
                    // force the trigger: the alarm value stays LORA_RECEIVED across consecutive packets, so
                    // postEvent's de-dup would otherwise swallow all but the first of a fast burst
                    getThing().postEvent(ALARM_TYPE_LORA_RECEIVED, true);
                    break;
                case SHELLY2_EVENT_PRESENCE:
                    if (profile.isPresence && isMainZoneEvent(profile, e) && e.value != null) {
                        sensorData.presence = e.value;
                        if (updateChannel(CHANNEL_GROUP_SENSOR, CHANNEL_SENSOR_PRESENCE, getOnOff(e.value))) {
                            updateChannel(CHANNEL_GROUP_SENSOR, CHANNEL_LAST_UPDATE, getTimestamp());
                        }
                    }
                    break;
                case SHELLY2_EVENT_COUNTER:
                    if (profile.isPresence && isMainZoneEvent(profile, e) && e.numObjects != null) {
                        sensorData.objectCount = e.numObjects;
                        if (updateChannel(CHANNEL_GROUP_SENSOR, CHANNEL_SENSOR_OBJECT_COUNT,
                                getDecimal(e.numObjects))) {
                            updateChannel(CHANNEL_GROUP_SENSOR, CHANNEL_LAST_UPDATE, getTimestamp());
                        }
                    }
                    break;
                default:
                    logger.debug("{}: Event {} was not handled", thingName, e.event);
            }
        }
    }

    /** Zones other than the configured main zone must not overwrite the channels of the main zone. */
    private static boolean isMainZoneEvent(ShellyDeviceProfile profile, Shelly2NotifyEvent e) {
        return profile.presenceMainZoneKey.equals(e.component);
    }

    @Override
    public void onPong() {
        ShellyThingInterface thing = this.thing;
        if (thing != null) {
            thing.restartWatchdog();
        }
    }

    @Override
    public void onClose(long connectionId, boolean inbound, int statusCode, String description) {
        try {
            String reason = getString(description);
            logger.debug("{}: WebSocket connection closed, status = {}/{}", thingName, statusCode, reason);
            if ("Bye".equalsIgnoreCase(reason) || inbound) {
                logger.debug("{}: Device went to sleep mode or was restarted", thingName);
            } else if (statusCode == StatusCode.ABNORMAL && alwaysOn) {
                // e.g. device rebooted
                if (getThing().getThingStatusDetail() != ThingStatusDetail.DUTY_CYCLE) {
                    thingOffline(connectionId, "WebSocket connection closed abnormally");
                }
            }
        } catch (ShellyApiException e) {
            logger.debug("{}: Exception on onClose()", thingName, e);
            incProtErrors();
        }
    }

    @Override
    public void onError(long connectionId, Throwable cause) {
        if (logger.isDebugEnabled()) {
            if (cause instanceof EofException || cause instanceof EOFException) {
                logger.debug("{}: WebSocket was closed ungracefully", thingName);
            } else {
                logger.debug("{}: WebSocket error", thingName, cause);
            }
        }
        ShellyThingInterface thing = this.thing;
        if (thing != null && alwaysOn) {
            thingOffline(connectionId, "WebSocket error");
        }
    }

    // synchronized like reconnect()/initialize(), so no replacement connection can be started between check and close
    private synchronized void thingOffline(long connectionId, String reason) {
        Shelly2RpcSocket rpcSocket = this.rpcSocket;
        if (rpcSocket == null || !rpcSocket.isCurrentConnection(connectionId)) {
            logger.debug("{}: Ignore {} of a replaced WebSocket connection", thingName, reason);
            return;
        }
        ShellyThingInterface thing = this.thing;
        if (thing != null && !thing.isStopping()) { // do not reinit of battery powered devices with sleep mode
            thing.setThingOfflineAndDisconnect(ThingStatusDetail.COMMUNICATION_ERROR,
                    "offline.status-error-unexpected-error", reason);
        }
    }

    @Override
    public ShellySettingsStatus getStatus() throws ShellyApiException {
        ShellyDeviceProfile profile = getProfile();
        ShellySettingsStatus status = profile.status;
        Shelly2DeviceStatusResult ds = apiRequest(SHELLYRPC_METHOD_GETSTATUS, null, Shelly2DeviceStatusResult.class);
        var sys = ds.sys;
        if (sys != null) {
            status.time = sys.time;
            status.uptime = sys.uptime;
            status.fsFree = sys.fsFree;
            status.fsSize = sys.fsSize;
            status.ramTotal = sys.ramSize;
            status.ramFree = sys.ramFree;
            status.restartRequired = sys.restartRequired;
            Integer wakeupPeriod = sys.wakeupPeriod;
            if (wakeupPeriod != null) {
                profile.updateWakeupPeriod(wakeupPeriod / 60);
            }
        }
        var cloud = ds.cloud;
        status.cloud.connected = cloud != null && getBool(cloud.connected);
        var mqtt = ds.mqtt;
        status.mqtt.connected = mqtt != null && getBool(mqtt.connected);
        var wifi = ds.wifi;
        status.wifiSta.ssid = wifi != null ? getString(wifi.ssid) : "";
        status.wifiSta.enabled = !status.wifiSta.ssid.isEmpty();
        status.wifiSta.ip = wifi != null ? getString(wifi.staIP) : "";
        status.wifiSta.rssi = wifi != null ? wifi.rssi : null;
        status.discoverable = getBool(profile.settings.discoverable);

        Shelly2DeviceStatusSysAvlUpdate avlUpdate = sys != null ? sys.availableUpdates : null;
        status.update.oldVersion = profile.fwVersion;
        status.update.newVersion = "";
        status.update.betaVersion = "";
        status.update.hasUpdate = false;
        status.hasUpdate = false;
        if (avlUpdate != null) {
            ShellyVersionComparator versionComparator = new ShellyVersionComparator();
            Shelly2DeviceStatusSysAvlUpdate.Shelly2DeviceStatusSysUpdate stableUpdate = avlUpdate.stable;
            if (stableUpdate != null) {
                String stableVer = ShellyDeviceProfile.extractFwVersion(getString(stableUpdate.version));
                status.update.newVersion = stableVer;
                boolean newerStable = versionComparator.isNewer(stableVer, profile.fwVersion);
                status.update.hasUpdate = newerStable;
                status.hasUpdate = newerStable;
            }
            Shelly2DeviceStatusSysAvlUpdate.Shelly2DeviceStatusSysUpdate betaUpdate = avlUpdate.beta;
            if (betaUpdate != null) {
                status.update.betaVersion = ShellyDeviceProfile.extractFwVersion(getString(betaUpdate.version));
                // beta availability is recorded but never sets the main update channel
            }
        }

        var wakeUpReason = sys != null ? sys.wakeUpReason : null;
        String boot = wakeUpReason != null ? wakeUpReason.boot : null;
        if (wakeUpReason != null && boot != null) {
            List<Object> values = new ArrayList<>();
            String cause = getString(wakeUpReason.cause);

            // Index 0 is aggregated status, 1 boot, 2 cause
            String reason = boot.equals(SHELLY2_WAKEUPO_BOOT_RESTART) ? ALARM_TYPE_RESTARTED : cause;
            values.add(reason);
            values.add(boot);
            values.add(cause);
            getThing().updateWakeupReason(values);
        }

        fillDeviceStatus(status, ds, false);
        if (profile.isPresence) {
            updatePresenceZoneStatus(profile);
        }
        if (getBool(profile.settings.rangeExtender)) {
            try {
                // Get List of AP clients
                Shelly2APClientList apClientList = apiRequest(SHELLYRPC_METHOD_WIFILISTAPCLIENTS, null,
                        Shelly2APClientList.class);
                profile.status.rangeExtender = apClientList;
                List<Shelly2APClient> apClients = apClientList.apClients;
                logger.debug("{}: Range extender is enabled, {} clients connected", thingName,
                        apClients != null ? apClients.size() : 0);
            } catch (ShellyApiException e) {
                logger.debug("{}: Range extender is enabled, but unable to read AP client list", thingName, e);
                profile.settings.rangeExtender = false;
            }
        }

        return status;
    }

    @Override
    public void setSleepTime(int value) throws ShellyApiException {
    }

    @Override
    public void setRelayTurn(int id, String turnMode) throws ShellyApiException {
        ShellyDeviceProfile profile = getProfile();
        int rIdx = id;
        List<ShellySettingsRelay> relays = profile.settings.relays;
        if (relays != null) {
            Integer rid = relays.get(id).id;
            if (rid != null) {
                rIdx = rid;
            }
        }
        Shelly2RpcRequestParams params = new Shelly2RpcRequestParams();
        String method = "";
        params.id = rIdx;
        if (!profile.isCB) {
            method = SHELLYRPC_METHOD_SWITCH_SET;
            params.on = SHELLY_API_ON.equals(turnMode);
        } else {
            method = SHELLYRPC_METHOD_CB_SET;
            params.output = SHELLY_API_ON.equals(turnMode);
        }
        apiRequest(method, params, String.class);
    }

    @Override
    public ShellyRollerStatus getRollerStatus(int rollerIndex) throws ShellyApiException {
        List<ShellyRollerStatus> rollers = getProfile().status.rollers;
        if (rollers != null && rollerIndex >= 0 && rollerIndex < rollers.size()) {
            return rollers.get(rollerIndex);
        }
        throw new IllegalArgumentException("Invalid rollerIndex on getRollerStatus");
    }

    @Override
    public void setRollerTurn(int relayIndex, String turnMode) throws ShellyApiException {
        String operation = "";
        switch (turnMode) {
            case SHELLY_ALWD_ROLLER_TURN_OPEN:
                operation = SHELLY2_COVER_CMD_OPEN;
                break;
            case SHELLY_ALWD_ROLLER_TURN_CLOSE:
                operation = SHELLY2_COVER_CMD_CLOSE;
                break;
            case SHELLY_ALWD_ROLLER_TURN_STOP:
                operation = SHELLY2_COVER_CMD_STOP;
                break;
        }

        apiRequest(new Shelly2RpcRequest().withMethod("Cover." + operation).withId(relayIndex));
    }

    @Override
    public void setRollerPos(int relayIndex, int position) throws ShellyApiException {
        apiRequest(
                new Shelly2RpcRequest().withMethod(SHELLYRPC_METHOD_COVER_SETPOS).withId(relayIndex).withPos(position));
    }

    @Override
    public ShellyStatusLight getLightStatus() throws ShellyApiException {
        ShellyDeviceProfile profile = getProfile();
        if (profile.isDuo) {
            ShellyStatusLightChannel lightChannel = new ShellyStatusLightChannel();
            @Nullable
            Boolean ison;
            if (profile.isRGBCCT) {
                Shelly2RGBCCTStatus ls = apiRequest(
                        new Shelly2RpcRequest().withMethod(SHELLYRPC_METHOD_RGBCCT_STATUS).withId(0),
                        Shelly2RGBCCTStatus.class);
                ison = ls.output;
                boolean inColor = SHELLY_RGBCCT_MODE_RGB.equals(ls.mode);
                profile.inColor = inColor;
                profile.device.mode = inColor ? SHELLY_MODE_COLOR : SHELLY_MODE_WHITE;
                applyBrightness(lightChannel, ls.brightness);
                if (inColor) {
                    applyRgbArray(lightChannel, ls.rgb);
                } else {
                    lightChannel.temp = ls.ct != null ? getInteger(ls.ct) : null;
                }
                lightChannel.hasTimer = ls.timerStartedAt != null;
                lightChannel.timerDuration = getDuration(ls.timerStartedAt, ls.timerDuration);
            } else {
                Shelly2DeviceStatusLight ls = apiRequest(
                        new Shelly2RpcRequest().withMethod(SHELLYRPC_METHOD_CCT_STATUS).withId(0),
                        Shelly2DeviceStatusLight.class);
                ison = ls.output;
                applyBrightness(lightChannel, ls.brightness);
                lightChannel.temp = ls.ct != null ? getInteger(ls.ct) : null;
                lightChannel.hasTimer = ls.timerStartedAt != null;
                lightChannel.timerDuration = getDuration(ls.timerStartedAt, ls.timerDuration);
            }
            return buildSingleLightStatus(lightChannel, ison);
        }
        if (!profile.isRGBW2) {
            throw new ShellyApiException("API call not implemented");
        }
        ShellyStatusLight status = new ShellyStatusLight();
        status.lights = new ArrayList<>();
        List<@Nullable ShellySettingsRgbwLight> settingLights = profile.settings.lights;
        int numLights = settingLights != null ? settingLights.size() : 1;
        for (int i = 0; i < numLights; i++) {
            LightRpcMethods methods = lightRpcMethods(profile, i);
            int componentId = profile.getLightComponentId(i);
            ShellyStatusLightChannel lightChannel;
            if (profile.hasColorTag(i)) {
                Shelly2RGBWStatus ls = apiRequest(
                        new Shelly2RpcRequest().withMethod(methods.getStatus()).withId(componentId),
                        Shelly2RGBWStatus.class);
                lightChannel = new ShellyStatusLightChannel();
                if (ls.rgb != null && ls.rgb.length >= 3) {
                    lightChannel.red = ls.rgb[0];
                    lightChannel.green = ls.rgb[1];
                    lightChannel.blue = ls.rgb[2];
                }
                lightChannel.white = ls.white;
                Double rgbBrightness = ls.brightness;
                if (rgbBrightness != null) {
                    lightChannel.brightness = rgbBrightness.intValue();
                }
                lightChannel.ison = ls.output;
            } else {
                Shelly2DeviceStatusLight ls = apiRequest(
                        new Shelly2RpcRequest().withMethod(methods.getStatus()).withId(componentId),
                        Shelly2DeviceStatusLight.class);
                lightChannel = new ShellyStatusLightChannel();
                lightChannel.ison = ls.output;
                lightChannel.hasTimer = ls.timerStartedAt != null;
                lightChannel.timerDuration = getDuration(ls.timerStartedAt, ls.timerDuration);
                Double b = ls.brightness;
                if (b != null) {
                    lightChannel.brightness = b.intValue();
                }
                lightChannel.temp = ls.ct;
            }
            status.lights.add(lightChannel);
        }
        status.ison = !status.lights.isEmpty() ? status.lights.get(0).ison : null;
        return status;
    }

    @Override
    public ShellyShortLightStatus getLightStatus(int index) throws ShellyApiException {
        ShellyDeviceProfile profile = getProfile();
        ShellyShortLightStatus status = new ShellyShortLightStatus();
        if (profile.isDuo) {
            ShellyStatusLight full = getLightStatus();
            status.ison = full.ison;
            if (!full.lights.isEmpty()) {
                ShellyStatusLightChannel light = full.lights.get(0);
                status.brightness = light.brightness;
                status.hasTimer = light.hasTimer;
                status.timerDuration = light.timerDuration;
            }
            return status;
        }
        String method = lightRpcMethods(profile, index).getStatus();
        Shelly2DeviceStatusLight ls = apiRequest(
                new Shelly2RpcRequest().withMethod(method).withId(profile.getLightComponentId(index)),
                Shelly2DeviceStatusLight.class);
        status.ison = ls.output;
        status.hasTimer = ls.timerStartedAt != null;
        status.timerDuration = getDuration(ls.timerStartedAt, ls.timerDuration);
        Double b = ls.brightness;
        if (b != null) {
            status.brightness = b.intValue();
        }
        return status;
    }

    @Override
    public void setBrightness(int id, int brightness, boolean autoOn) throws ShellyApiException {
        ShellyDeviceProfile profile = getProfile();
        Shelly2RpcRequestParams params = new Shelly2RpcRequestParams();
        params.id = profile.getLightComponentId(id);
        if (brightness > 0) {
            params.brightness = brightness;
            if (autoOn) {
                params.on = true;
            }
        } else {
            // Gen2 firmware rejects/clamps brightness=0; on=false is used to turn the light off instead
            params.on = false;
        }
        apiRequest(lightSetMethod(profile, id), params, String.class);
    }

    @Override
    public ShellyShortLightStatus setLightTurn(int id, String turnMode) throws ShellyApiException {
        ShellyDeviceProfile profile = getProfile();
        Shelly2RpcRequestParams params = new Shelly2RpcRequestParams();
        params.id = profile.getLightComponentId(id);
        params.on = turnMode.equals(SHELLY_API_ON);
        apiRequest(lightSetMethod(profile, id), params, String.class);
        return getLightStatus(id);
    }

    /**
     * RPC method for the light's Set call: Duo Bulb G3 (cct:0 or rgbcct:0) routes to its dedicated component,
     * everything else (incl. hybrid Pro/Plus RGBW(W) PM profiles) uses the per-index component lookup.
     */
    private String lightSetMethod(ShellyDeviceProfile profile, int index) {
        if (profile.isDuo) {
            return profile.isRGBCCT ? SHELLYRPC_METHOD_RGBCCT_SET : SHELLYRPC_METHOD_CCT_SET;
        }
        return lightRpcMethods(profile, index).set();
    }

    private record AutoTimerTarget(String method, int componentId) {
    }

    /**
     * RPC method + component id for the light's SetConfig call (auto-on/auto-off timers): Duo Bulb G3 routes to its
     * dedicated component, everything else (incl. hybrid Pro/Plus RGBW(W) PM profiles) falls through to the
     * per-index component lookup, with a Switch fallback for non-light devices.
     */
    private AutoTimerTarget autoTimerTarget(ShellyDeviceProfile profile, int index) {
        if (profile.isDuo) {
            return new AutoTimerTarget(
                    profile.isRGBCCT ? SHELLYRPC_METHOD_RGBCCT_SETCONFIG : SHELLYRPC_METHOD_CCT_SETCONFIG, 0);
        }
        if (profile.isRGBW2) {
            return new AutoTimerTarget(lightRpcMethods(profile, index).setConfig(), profile.getLightComponentId(index));
        }
        if (profile.isLight || profile.isDimmer) {
            return new AutoTimerTarget(SHELLYRPC_METHOD_LIGHT_SETCONFIG, index);
        }
        return new AutoTimerTarget(SHELLYRPC_METHOD_SWITCH_SETCONFIG, index);
    }

    @Override
    public ShellyStatusSensor getSensorStatus() throws ShellyApiException {
        return sensorData;
    }

    @Override
    public void setAutoTimer(int index, String timerName, double value) throws ShellyApiException {
        ShellyDeviceProfile profile = getProfile();
        AutoTimerTarget target = autoTimerTarget(profile, index);
        Shelly2RpcRequest req = new Shelly2RpcRequest().withMethod(target.method()).withId(target.componentId());
        Shelly2ConfigParms config = new Shelly2ConfigParms();
        req.params.config = config;
        // name is intentionally left unset - this call only changes the auto-timer, and the flat
        // settings.lights index used elsewhere in this method does not match the on-device component id
        if (timerName.equals(SHELLY_TIMER_AUTOON)) {
            config.autoOn = value > 0;
            config.autoOnDelay = value;
        } else {
            config.autoOff = value > 0;
            config.autoOffDelay = value;
        }
        apiRequest(req);
    }

    @Override
    public void setLedStatus(String ledName, boolean value) throws ShellyApiException {
        if (getProfile().isCamera && ledName.equals(SHELLY_LED_STATUS_DISABLE)) {
            Shelly2CameraEnable led = new Shelly2CameraEnable();
            led.enable = !value;
            Shelly2CameraConfig config = new Shelly2CameraConfig();
            config.led = led;
            setCameraConfig(config);
            return;
        }
        Shelly2RpcRequestParams params = new Shelly2RpcRequestParams();
        Shelly2ConfigParms config = new Shelly2ConfigParms();
        params.config = config;
        params.id = 0;
        if (ledName.equals(SHELLY_LED_STATUS_DISABLE)) {
            config.sysLedEnable = value;
        } else if (ledName.equals(SHELLY_LED_POWER_DISABLE)) {
            config.powerLed = value ? SHELLY2_POWERLED_OFF : SHELLY2_POWERLED_MATCH;
        } else {
            throw new ShellyApiException("API call not implemented for this LED type");
        }
        apiRequest(SHELLYRPC_METHOD_LED_SETCONFIG, params, Shelly2WsConfigResult.class);
    }

    @Override
    public void resetMeterTotal(int id) throws ShellyApiException {
        ShellyDeviceProfile profile = getProfile();
        // RGBW PM meters live on rgb:N/rgbw:N/cct:N/light:N, not a shared pm1:N
        if (profile.isRGBW2) {
            if (!profile.supportsMeterReset(id)) {
                throw new ShellyApiException("Meter reset is only supported by the Light component");
            }
            apiRequest(new Shelly2RpcRequest().withMethod(SHELLYRPC_METHOD_LIGHT_RESETCOUNTERS)
                    .withId(profile.getLightComponentId(id)));
            return;
        }
        apiRequest(new Shelly2RpcRequest().withMethod(resetCountersMethod(profile)).withId(id));
    }

    // Order matters: Pro EM-50 has isEM1 + hasRelays, roller-mode 2PM has isRoller + hasRelays, and
    // every dimmer has isDimmer + hasRelays (hasRelays is forced true for dimmers) — all three must be
    // checked before the generic hasRelays fallback. Dimmers measure power on their light:N component,
    // not switch:N, so they need Light.ResetCounters rather than Switch.ResetCounters.
    static String resetCountersMethod(ShellyDeviceProfile profile) {
        return profile.is3EM ? SHELLYRPC_METHOD_EMDATARESET
                : profile.isEM1 ? SHELLYRPC_METHOD_EM1DATARESET
                        : profile.isRoller ? SHELLYRPC_METHOD_COVER_RESETCOUNTERS
                                : profile.isDimmer ? SHELLYRPC_METHOD_LIGHT_RESETCOUNTERS
                                        : profile.hasRelays ? SHELLYRPC_METHOD_SWITCH_RESETCOUNTERS
                                                : SHELLYRPC_METHOD_PM1_RESETCOUNTERS;
    }

    @Override
    public void muteSmokeAlarm(int index) throws ShellyApiException {
        apiRequest(new Shelly2RpcRequest().withMethod(SHELLYRPC_METHOD_SMOKE_MUTE).withId(index));
    }

    @Override
    public void setPresenceSensor(boolean enable) throws ShellyApiException {
        Shelly2RpcRequestParams params = new Shelly2RpcRequestParams();
        params.enable = enable;
        apiRequest(SHELLYRPC_METHOD_PRESENCE_SETSENSOR, params, String.class);
        sensorData.sensorEnable = enable; // status has no such field, keep the cached config in sync
    }

    private void handleCameraEvent(String event) throws ShellyApiException {
        Shelly2CameraStatus delta = new Shelly2CameraStatus();
        if (!ShellyCameraHandler.applyEvent(delta, event)) {
            logger.debug("{}: Unhandled camera event {}", thingName, event);
            return;
        }
        ShellyDeviceProfile profile = getProfile();
        profile.status.camera = ShellyCameraHandler.mergeStatus(profile.status.camera, delta);
        getThing().updateDeviceStatus(profile.status);
    }

    public void setCamera(@Nullable Boolean arm, @Nullable Boolean privacy) throws ShellyApiException {
        Shelly2CameraSetParams params = new Shelly2CameraSetParams();
        params.arm = arm;
        params.privacy = privacy;
        apiRequest(SHELLYRPC_METHOD_CAMERA_SET, params, String.class);
        Shelly2CameraStatus status = getProfile().status.camera;
        if (status != null) {
            status.arm = arm != null ? arm : status.arm;
            status.privacy = privacy != null ? privacy : status.privacy;
        }
    }

    public void setCameraConfig(Shelly2CameraConfig config) throws ShellyApiException {
        Shelly2CameraSetConfigParams params = new Shelly2CameraSetConfigParams();
        params.config = config;
        apiRequest(SHELLYRPC_METHOD_CAMERA_SETCONFIG, params, String.class);
        // SetConfig takes a partial config, re-read the full config instead of merging it into the cache
        Shelly2RpcRequestParams getParams = new Shelly2RpcRequestParams();
        getParams.id = 0;
        getProfile().cameraConfig = apiRequest(SHELLYRPC_METHOD_CAMERA_GETCONFIG, getParams, Shelly2CameraConfig.class);
    }

    public void playCameraSound(String sound) throws ShellyApiException {
        Shelly2CameraPlaySoundParams params = new Shelly2CameraPlaySoundParams();
        params.sound = sound;
        apiRequest(SHELLYRPC_METHOD_CAMERA_PLAYSOUND, params, String.class);
    }

    /**
     * GET the JPEG snapshot, answering a Digest challenge from the device if required
     */
    public byte[] getCameraSnapshot() throws ShellyApiException {
        String uri = SHELLY2_CAMERA_SNAPSHOT_URL;
        String url = config.getDeviceApiUrl() + uri;
        try {
            ContentResponse response = newBinaryRequest(url, "");
            String challenge = getString(response.getHeaders().get(HttpHeader.WWW_AUTHENTICATE));
            if (response.getStatus() == HttpStatus.UNAUTHORIZED_401 && !challenge.isEmpty()) {
                Shelly2AuthRsp rsp = buildAuthResponse(HttpMethod.GET, uri, parseAuthChallenge(challenge),
                        SHELLY2_AUTHDEF_USER, config.getPassword());
                response = newBinaryRequest(url, formatAuthResponse(uri, rsp));
            }
            if (response.getStatus() != HttpStatus.OK_200) {
                throw new ShellyApiException(ShellyApiResult.builder(response).build());
            }
            return response.getContent();
        } catch (ExecutionException | InterruptedException | TimeoutException | IllegalArgumentException e) {
            throw new ShellyApiException(ShellyApiResult.builder(HttpMethod.GET.toString(), url).build(), e);
        }
    }

    private ContentResponse newBinaryRequest(String url, String authHeader)
            throws InterruptedException, TimeoutException, ExecutionException {
        Request request = httpClient.newRequest(url).method(HttpMethod.GET).timeout(SHELLY_API_TIMEOUT_MS,
                TimeUnit.MILLISECONDS);
        if (!authHeader.isEmpty()) {
            request.headers(h -> h.add(HTTP_HEADER_AUTH, authHeader));
        }
        return request.send();
    }

    /**
     * presence/objectCount aren't part of the aggregate Shelly.GetStatus response — the main zone's current state
     * has to be polled explicitly. Live updates in between full polls still come from NotifyEvent.
     */
    private void updatePresenceZoneStatus(ShellyDeviceProfile profile) {
        int mainZoneId = getPresenceMainZoneId(profile.presenceMainZoneKey);
        Shelly2RpcRequestParams params = new Shelly2RpcRequestParams();
        params.id = mainZoneId;
        try {
            Shelly2StatusPresence zone = apiRequest(SHELLYRPC_METHOD_PRESENCEZONE_GETSTATUS, params,
                    Shelly2StatusPresence.class);
            updatePresenceStatus(sensorData, zone);
        } catch (ShellyApiException e) {
            logger.debug("{}: Unable to read presence zone {} status", thingName, mainZoneId, e);
        }
    }

    @Override
    public ShellySettingsLogin getLoginSettings() throws ShellyApiException {
        return new ShellySettingsLogin();
    }

    @Override
    public ShellySettingsLogin setLoginCredentials(String user, String password) throws ShellyApiException {
        Shelly2RpcRequestParams params = new Shelly2RpcRequestParams();
        params.user = SHELLY2_DEFAULT_USERID;
        params.realm = config.getRealm();
        params.ha1 = sha256(params.user + ":" + params.realm + ":" + password);
        apiRequest(SHELLYRPC_METHOD_AUTHSET, params, String.class);

        ShellySettingsLogin res = new ShellySettingsLogin();
        res.enabled = true;
        res.username = params.user;
        res.password = password;
        return new ShellySettingsLogin();
    }

    @Override
    public boolean setWiFiRangeExtender(boolean enable) throws ShellyApiException {
        Shelly2DeviceConfigApRE rangeExtender = new Shelly2DeviceConfigApRE();
        rangeExtender.enable = enable;
        Shelly2DeviceConfigAp ap = new Shelly2DeviceConfigAp();
        ap.rangeExtender = rangeExtender;
        Shelly2ConfigParms config = new Shelly2ConfigParms();
        config.ap = ap;
        return setConfig(SHELLYRPC_METHOD_WIFISETCONG, config);
    }

    @Override
    public boolean setEthernet(boolean enable) throws ShellyApiException {
        Shelly2ConfigParms config = new Shelly2ConfigParms();
        config.enable = enable;
        return setConfig(SHELLYRPC_METHOD_ETHSETCONG, config);
    }

    @Override
    public boolean setBluetooth(boolean enable) throws ShellyApiException {
        Shelly2ConfigParms config = new Shelly2ConfigParms();
        config.enable = enable;
        if (enable) {
            Shelly2DevConfigBleObserver observer = new Shelly2DevConfigBleObserver();
            observer.enable = false;
            config.observer = observer;
        }
        return setConfig(SHELLYRPC_METHOD_BLESETCONG, config);
    }

    private boolean setConfig(String method, Shelly2ConfigParms config) throws ShellyApiException {
        Shelly2RpcRequestParams params = new Shelly2RpcRequestParams();
        params.config = config;
        Shelly2WsConfigResult res = apiRequest(method, params, Shelly2WsConfigResult.class);
        return getBool(res.restartRequired);
    }

    @Override
    public void deviceReboot() throws ShellyApiException {
        apiRequest(SHELLYRPC_METHOD_REBOOT, null, String.class);
    }

    @Override
    public String factoryReset() throws ShellyApiException {
        return apiRequest(SHELLYRPC_METHOD_RESET, null, String.class);
    }

    @Override
    public ShellyOtaCheckResult checkForUpdate() throws ShellyApiException {
        Shelly2DeviceStatusSysAvlUpdate status = apiRequest(SHELLYRPC_METHOD_CHECKUPD, null,
                Shelly2DeviceStatusSysAvlUpdate.class);
        ShellyOtaCheckResult result = new ShellyOtaCheckResult();
        result.status = status.stable != null || status.beta != null ? "new" : "ok";
        return result;
    }

    @Override
    public ShellySettingsUpdate firmwareUpdate(String fwurl) throws ShellyApiException {
        ShellySettingsUpdate res = new ShellySettingsUpdate();
        boolean prod = fwurl.contains("update");
        boolean beta = fwurl.contains("beta");

        Shelly2RpcRequestParams params = new Shelly2RpcRequestParams();
        if (prod || beta) {
            params.stage = prod ? "stable" : "beta";
        } else {
            params.url = fwurl;
        }
        apiRequest(SHELLYRPC_METHOD_UPDATE, params, String.class);
        res.status = "Update initiated";
        return res;
    }

    @Override
    public String setCloud(boolean enable) throws ShellyApiException {
        Shelly2ConfigParms config = new Shelly2ConfigParms();
        config.enable = enable;
        return setConfig(SHELLYRPC_METHOD_CLOUDSET, config) ? "restart required" : "ok";
    }

    @Override
    public String setDebug(boolean enabled) throws ShellyApiException {
        return "failed";
    }

    @Override
    public String getDebugLog(String id) throws ShellyApiException {
        return ""; // Gen2 uses WS to publish debug log
    }

    @Override
    public void setDebugLogEnabled(boolean enable) throws ShellyApiException {
        debugLog.setEnabled(enable);
    }

    @Override
    public boolean isDebugLogEnabled() {
        return debugLog.isEnabled();
    }

    @Nullable
    String buildDebugLogAuthHeader() throws ShellyApiException {
        // the /debug/log upgrade GET reuses the nonce of the last /rpc challenge
        Shelly2AuthChallenge challenge = authInfo;
        return challenge != null && !config.getPassword().isBlank()
                ? buildAuthHeader(HttpMethod.GET, SHELLY2_DEBUGLOG_ENDPOINT, challenge)
                : null;
    }

    @Override
    public void setLightParm(int lightIndex, String parm, String value) throws ShellyApiException {
        setLightParms(lightIndex, Map.of(parm, value));
    }

    private ShellyStatusLight buildSingleLightStatus(ShellyStatusLightChannel channel, @Nullable Boolean ison) {
        ShellyStatusLight status = new ShellyStatusLight();
        status.lights = new ArrayList<>();
        channel.ison = ison;
        status.lights.add(channel);
        status.ison = ison;
        return status;
    }

    private void applyRgbArray(ShellyStatusLightChannel channel, @Nullable Integer @Nullable [] rgb) {
        if (rgb != null && rgb.length >= 3) {
            channel.red = rgb[0];
            channel.green = rgb[1];
            channel.blue = rgb[2];
        }
    }

    private void applyBrightness(ShellyStatusLightChannel channel, @Nullable Double brightness) {
        if (brightness != null) {
            channel.brightness = brightness.intValue();
        }
    }

    private void applyRgbParams(Shelly2RpcRequestParams params, Map<String, String> parameters) {
        String red = parameters.get(SHELLY_COLOR_RED);
        String green = parameters.get(SHELLY_COLOR_GREEN);
        String blue = parameters.get(SHELLY_COLOR_BLUE);
        if (red != null && green != null && blue != null) {
            params.rgb = new Integer[] { Integer.parseInt(red), Integer.parseInt(green), Integer.parseInt(blue) };
        }
    }

    private void applyCctParam(Shelly2RpcRequestParams params, Map<String, String> parameters) {
        String ct = parameters.get(SHELLY_COLOR_TEMP);
        if (ct != null) {
            params.ct = Integer.parseInt(ct);
        }
    }

    @Override
    public void setLightParms(int lightIndex, Map<String, String> parameters) throws ShellyApiException {
        ShellyDeviceProfile profile = getProfile();
        Shelly2RpcRequestParams params = new Shelly2RpcRequestParams();
        if (parameters.containsKey(SHELLY_LIGHT_TURN)) {
            params.on = SHELLY_API_ON.equals(parameters.get(SHELLY_LIGHT_TURN));
        }
        String brightnessStr = parameters.get(SHELLY_COLOR_BRIGHTNESS);
        if (brightnessStr != null) {
            // Gen2 firmware rejects/clamps brightness=0; on=false is used to turn the light off instead
            int b = Integer.parseInt(brightnessStr);
            if (b > 0) {
                params.brightness = b;
            }
            params.on = b > 0;
        }

        if (profile.isDuo) {
            params.id = profile.getLightComponentId(lightIndex);
            if (profile.isRGBCCT) {
                setRgbcctParms(profile, params, parameters);
            } else {
                applyCctParam(params, parameters);
                if (params.on == null && params.brightness == null && params.ct == null) {
                    return; // CCT.Set requires at least one of on, brightness or ct
                }
                apiRequest(SHELLYRPC_METHOD_CCT_SET, params, String.class);
            }
            return;
        }
        if (!profile.isRGBW2) {
            throw new ShellyApiException("API call not implemented");
        }
        params.id = profile.getLightComponentId(lightIndex);
        ShellyLightApiComponent tag = lightComponentTag(profile, lightIndex);
        if (isRgbwComponent(tag)) {
            applyRgbParams(params, parameters);
            String white = parameters.get(SHELLY_COLOR_WHITE);
            if (white != null) {
                params.white = Integer.parseInt(white);
            }
        } else if (isRgbComponent(tag)) {
            applyRgbParams(params, parameters);
        } else if (isCctComponent(tag)) {
            applyCctParam(params, parameters);
        }
        apiRequest(lightRpcMethods(profile, lightIndex).set(), params, String.class);
    }

    /**
     * Single RGBCCT.Set request for the Multicolor Bulb G3: an optional mode switch (SHELLY_API_MODE) is combined with
     * the rgb/ct values of the target mode. RGBCCT.Set requires on or brightness, so a request that only carries
     * mode/rgb/ct repeats the current power state (the handler adds turn=on itself when autoOn is enabled).
     */
    private void setRgbcctParms(ShellyDeviceProfile profile, Shelly2RpcRequestParams params,
            Map<String, String> parameters) throws ShellyApiException {
        String mode = parameters.get(SHELLY_API_MODE);
        boolean inColor = mode != null ? SHELLY_MODE_COLOR.equals(mode) : profile.inColor;
        if (mode != null) {
            params.mode = inColor ? SHELLY_RGBCCT_MODE_RGB : SHELLY_RGBCCT_MODE_CCT;
        }
        if (inColor) {
            applyRgbParams(params, parameters);
        } else {
            applyCctParam(params, parameters);
        }
        if (params.on == null && params.brightness == null) {
            List<ShellySettingsLight> lights = profile.status.lights;
            Boolean ison = lights != null && !lights.isEmpty() ? lights.get(0).ison : null;
            params.on = ison != null ? ison : true;
        }
        apiRequest(SHELLYRPC_METHOD_RGBCCT_SET, params, String.class);
        if (mode != null) {
            profile.inColor = inColor;
            profile.device.mode = mode;
        }
    }

    @Override
    public void loraSendData(int index, String data) throws ShellyApiException {
        ShellyDeviceProfile profile = getProfile();
        if (profile.settings.loraComponentIds == null || index < 0
                || index >= profile.settings.loraComponentIds.length) {
            throw new ShellyApiException("Invalid LoRa component id (index=" + index + ")");
        }
        Integer componentId = profile.settings.loraComponentIds[index];
        Shelly2RpcRequest req = new Shelly2RpcRequest().withMethod(SHELLYRPC_METHOD_LORA_SENDDATA)
                .withId(componentId != null ? componentId.intValue() : 100).withData(data);
        apiRequest(req);
    }

    @Override
    public void setLightMode(String mode) throws ShellyApiException {
        ShellyDeviceProfile profile = getProfile();
        if (profile.isRGBCCT) {
            setLightParms(0, Map.of(SHELLY_API_MODE, mode));
            return;
        }
        throw new ShellyApiException("API call not implemented");
    }

    @Override
    public void setValveMode(int valveId, boolean auto) throws ShellyApiException {
        throw new ShellyApiException("API call not implemented");
    }

    @Override
    public void setValvePosition(int valveId, double value) throws ShellyApiException {
        throw new ShellyApiException("API call not implemented");
    }

    @Override
    public void setValveTemperature(int valveId, double value) throws ShellyApiException {
        throw new ShellyApiException("API call not implemented");
    }

    @Override
    public void setValveProfile(int valveId, int value) throws ShellyApiException {
        throw new ShellyApiException("API call not implemented");
    }

    @Override
    public void setValveBoostTime(int valveId, int value) throws ShellyApiException {
        throw new ShellyApiException("API call not implemented");
    }

    @Override
    public void startValveBoost(int valveId, int value) throws ShellyApiException {
        throw new ShellyApiException("API call not implemented");
    }

    @Override
    public String resetStaCache() throws ShellyApiException {
        throw new ShellyApiException("API call not implemented");
    }

    @Override
    public void setActionURLs() throws ShellyApiException {
        // not relevant for Gen2
    }

    @Override
    public ShellySettingsLogin setCoIoTPeer(String peer) throws ShellyApiException {
        // not relevant for Gen2
        return new ShellySettingsLogin();
    }

    @Override
    public String getCoIoTDescription() {
        return ""; // not relevant to Gen2
    }

    @Override
    public void sendIRKey(String keyCode) throws ShellyApiException {
        throw new ShellyApiException("API call not implemented");
    }

    @Override
    public String setWiFiRecovery(boolean enable) throws ShellyApiException {
        return "failed"; // not supported by Gen2
    }

    @Override
    public String setApRoaming(boolean enable) throws ShellyApiException {
        return "false";// not supported by Gen2
    }

    private void asyncApiRequest(String method) throws ShellyApiException {
        Shelly2RpcSocket rpcSocket;
        synchronized (this) {
            if (alwaysOn) {
                reconnect();
            }
            rpcSocket = this.rpcSocket;
        }
        if (rpcSocket != null) {
            Shelly2RpcBaseMessage request = buildRequest(method, null);
            pendingAsyncMethod = method;
            rpcSocket.sendMessage(gson.toJson(request)); // submit, result will be async
        } else {
            throw new ShellyApiException("RPC socket isn't connected, cannot send async request");
        }
    }

    // only asyncApiRequest() uses the WebSocket channel, so tracking a single pending method is enough
    private void retryPendingAsyncRequest(Shelly2AuthChallenge challenge) {
        String method = pendingAsyncMethod;
        Shelly2RpcSocket rpcSocket = this.rpcSocket;
        if (method == null || rpcSocket == null) {
            return;
        }
        pendingAsyncMethod = null;
        try {
            Shelly2RpcBaseMessage request = buildRequest(method, null);
            request.auth = buildChannelAuthResponse(challenge, SHELLY2_AUTHDEF_USER, config.getPassword());
            rpcSocket.sendMessage(gson.toJson(request));
        } catch (ShellyApiException e) {
            logger.debug("{}: Unable to authenticate WebSocket request", thingName, e);
        }
    }

    @Override
    public <T> T apiRequest(String method, @Nullable Object params, Class<T> classOfT) throws ShellyApiException {
        String json = "";
        Shelly2RpcBaseMessage req = buildRequest(method, params);
        Shelly2AuthChallenge sentAuth = authInfo; // snapshot of the nonce this request is about to use, if any
        Shelly2AuthChallenge sentBodyAuth = bodyAuthInfo;
        try {
            // only always-on devices have an RPC WebSocket; battery devices use HTTP RPC only
            if (alwaysOn) {
                reconnect(); // make sure WS is connected
            }

            json = rpcPost(req);
        } catch (ShellyApiException e) {
            ShellyApiResult res = e.getApiResult();
            String auth = getString(res.authChallenge);
            Shelly2AuthChallenge bodyChallenge = parseBodyAuthChallenge(res.getHttpResponse());
            boolean authInBody = bodyChallenge != null && getString(bodyChallenge.realm).startsWith(REALM_WALLDISPLAY);
            if (res.isHttpAccessUnauthorized() && (!auth.isEmpty() || authInBody)) {
                synchronized (authLock) {
                    // identity check: another thread may already have refreshed the nonce meanwhile
                    if (authInBody) {
                        if (bodyAuthInfo == sentBodyAuth) { // NOPMD CompareObjectsWithEquals
                            bodyAuthInfo = bodyChallenge;
                        }
                    } else if (authInfo == sentAuth) { // NOPMD CompareObjectsWithEquals
                        authInfo = parseAuthChallenge(auth);
                    }
                }
                req = buildRequest(method, params); // update RPC message id
                json = rpcPost(req);
            } else {
                // a 429 is retried by handleApiException() after the device's throttle window
                throw e;
            }
        }
        Shelly2RpcBaseMessage response = gson.fromJson(json, Shelly2RpcBaseMessage.class);
        if (response == null) {
            throw new ShellyApiException("Unable to convert API result to object");
        }
        if (response.result != null) {
            // return sub element result as requested class type
            json = gson.toJson(response.result);
            boolean isString = response.result instanceof String;
            return fromJson(gson, isString && "null".equalsIgnoreCase(((String) response.result)) ? "{}" : json,
                    classOfT);
        } else {
            // return direct format
            @Nullable
            T result = gson.fromJson(json, classOfT == String.class ? Shelly2RpcBaseMessage.class : classOfT);
            if (result == null) {
                throw new ShellyApiException("Unable to convert API result to object");
            }
            return result;
        }
    }

    public <T> T apiRequest(Shelly2RpcRequest request, Class<T> classOfT) throws ShellyApiException {
        return apiRequest(getString(request.method), request.params, classOfT);
    }

    public void apiRequest(Shelly2RpcRequest request) throws ShellyApiException {
        apiRequest(getString(request.method), request.params, Shelly2RpcBaseMessage.class);
    }

    private String rpcPost(Shelly2RpcBaseMessage request) throws ShellyApiException {
        Shelly2AuthChallenge bodyAuth = bodyAuthInfo;
        if (bodyAuth != null) { // Wall Display: authenticate inside the message, not with an Authorization header
            request.auth = buildChannelAuthResponse(bodyAuth, SHELLY2_AUTHDEF_USER, config.getPassword());
            return httpPost((Shelly2AuthChallenge) null, gson.toJson(request));
        }
        return httpPost(authInfo, gson.toJson(request));
    }

    private synchronized void reconnect() throws ShellyApiException {
        Shelly2RpcSocket rpcSocket = this.rpcSocket;
        if (rpcSocket != null) {
            if (!rpcSocket.isConnected()) {
                logger.debug("{}: Connect RPC Socket", thingName);
                rpcSocket.connect();
            }
        } else {
            throw new ShellyApiException("RPC socket is not connected");
        }
    }

    private synchronized void disconnect() {
        Shelly2RpcSocket rpcSocket = this.rpcSocket;
        if (rpcSocket == null) {
            return;
        }
        if (rpcSocket.isConnected()) {
            logger.trace("{}: Disconnect Rpc Socket", thingName);
        }
        rpcSocket.disconnect();
    }

    /**
     * The handler re-initializes the same API instance after {@link #dispose()} on a thing or config update.
     */
    protected void reattachThing() {
        thing = owner;
    }

    public Shelly2RpctInterface getRpcHandler() {
        return this;
    }

    @Override
    public synchronized void dispose() {
        Shelly2RpcSocket rpcSocket = this.rpcSocket;
        if (rpcSocket != null) {
            rpcSocket.dispose();
        }
        initialized = false;
        thing = null;
    }

    @Override
    public synchronized void close() {
        Shelly2RpcSocket rpcSocket = this.rpcSocket;
        ShellyThingInterface thing = this.thing;
        debugLog.close(thing != null && thing.isStopping());
        if (rpcSocket == null) {
            initialized = false;
            return;
        }
        if (initialized || rpcSocket.isConnected()) {
            logger.debug("{}: Closing Rpc API (socket is {})", thingName,
                    rpcSocket.isConnected() ? "connected" : "disconnected");
        }
        disconnect();
        initialized = false;
    }

    private void incProtErrors() {
        ShellyThingInterface thing = this.thing;
        if (thing != null) {
            thing.incProtErrors();
        }
    }
}
