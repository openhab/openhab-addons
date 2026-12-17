import { Logger, Transaction } from "@matter/main";
import { OnOffServer } from "@matter/main/behaviors";
import { DeviceFunctions } from "../DeviceFunctions";

const logger = Logger.get("CustomOnOffServer");

/**
 * This class is used to send on/off events to the bridge.
 * The OnOff state is set once openHAB confirms the change, or after 5 seconds without a confirmation.
 * An on/off change that a level command already sent to openHAB is only set locally.
 */
export class CustomOnOffServer extends OnOffServer {
    static readonly DEFAULTS = { onOff: false } as const;

    static readonly #sentByLevelCommand = new WeakSet<Transaction>();

    /**
     * Marks a "with On/Off" level command that already sent its result to openHAB.
     * matter.js then calls on() or off() in the same transaction. Those calls only set the local state.
     * matter.js runs all commands of one invoke message in one transaction and commits after each command.
     * The mark therefore ends with the commit of this command.
     */
    static markSentByLevelCommand(transaction: Transaction, endpointId: string) {
        const marked = CustomOnOffServer.#sentByLevelCommand;
        if (marked.has(transaction)) {
            return;
        }
        marked.add(transaction);
        transaction.addParticipants({
            toString: () => `openHAB level command on ${endpointId}`,
            conclusion: () => {
                marked.delete(transaction);
            },
        });
    }

    override async on() {
        if (this.sentByLevelCommand) {
            return super.on();
        }
        // we only wait for ON/OFF if waiting for a different state
        if (this.state.onOff !== true) {
            await this.sendOnOffAndWait(true);
        } else {
            this.sendOnOff(true);
        }
        return super.on();
    }
    override async off() {
        if (this.sentByLevelCommand) {
            return super.off();
        }
        if (this.state.onOff !== false) {
            await this.sendOnOffAndWait(false);
        } else {
            this.sendOnOff(false);
        }
        return super.off();
    }

    private get sentByLevelCommand() {
        return CustomOnOffServer.#sentByLevelCommand.has(this.context.transaction);
    }

    protected sendOnOff(onOff: boolean) {
        this.env.get(DeviceFunctions).sendAttributeChangedEvent(this.endpoint.id, "onOff", "onOff", onOff);
    }

    protected async sendOnOffAndWait(onOff: boolean) {
        this.sendOnOff(onOff);
        try {
            const result = await this.env
                .get(DeviceFunctions)
                .waitForStateUpdate(this.endpoint.id, "onOff", "onOff", 5000);
            if (result !== onOff) {
                logger.debug(`onOff confirmation for ${this.endpoint.id} returned ${result}, expected ${onOff}`);
            }
        } catch {
            logger.debug(`No onOff confirmation from openHAB for ${this.endpoint.id}, proceeding`);
        }
    }
}
