import { Logger } from "@matter/general";
import { ClientNode, IcdClient, NodeConnectionState } from "@matter/node";
import { TimeSynchronizationClient } from "@matter/node/behaviors/time-synchronization";
import { MATTER_EPOCH_OFFSET_US, StatusResponseError } from "@matter/types";
import { TimeSynchronization } from "@matter/types/clusters/time-synchronization";
import { TimeZoneData, TimeZonePeriod } from "../MessageTypes";

const logger = Logger.get("TimeSynchronizer");

const MINUTE_MS = 60 * 1000;
const RESYNC_INTERVAL_MS = 24 * 60 * MINUTE_MS;

// Sync shortly after an offset change, not on it, so the period that just ended is no longer sent
const OFFSET_CHANGE_MARGIN_MS = MINUTE_MS;

// A reconnect does not mean the device lost its time, so do not send it again each time a connection flaps
const RECONNECT_COOLDOWN_MS = 60 * MINUTE_MS;

// A device can report a lost time several times in a row
const TIME_FAILURE_COOLDOWN_MS = MINUTE_MS;

// List sizes the specification guarantees, used when the device does not report its own
const MIN_LIST_SIZE = 1;

/**
 * Keeps the clock of connected nodes that have the Time Synchronization cluster in sync with this host. matter.js has
 * the cluster but does not send the time to devices itself.
 *
 * Nodes get the UTC time, and the openHAB time zone with its daylight saving changes if they support time zones. This
 * happens when they connect, when they report that they lost their time, once a day, and after the UTC offset changed.
 */
export class TimeSynchronizer {
    #nodes = new Set<ClientNode>();
    #lastSync = new Map<ClientNode, number>();
    #running = new Set<ClientNode>();
    #timeZone?: TimeZoneData;
    #timer?: NodeJS.Timeout;
    #closed = false;

    constructor() {
        this.#schedule();
    }

    close() {
        this.#closed = true;
        clearTimeout(this.#timer);
        this.#nodes.clear();
        this.#lastSync.clear();
    }

    setTimeZone(timeZone: TimeZoneData) {
        this.#timeZone = timeZone;
        this.#syncAll();
    }

    nodeConnected(node: ClientNode) {
        this.#nodes.add(node);
        this.#syncAfterCooldown(node, RECONNECT_COOLDOWN_MS);
    }

    nodeLostTime(node: ClientNode) {
        this.#syncAfterCooldown(node, TIME_FAILURE_COOLDOWN_MS);
    }

    nodeRemoved(node: ClientNode) {
        this.#nodes.delete(node);
        this.#lastSync.delete(node);
    }

    #schedule() {
        clearTimeout(this.#timer);
        if (this.#closed) {
            return;
        }
        const now = Date.now();
        const offsetChange = this.#timeZone?.periods.find(({ end }) => end !== null && end > now)?.end;
        const delay = Math.min(RESYNC_INTERVAL_MS, (offsetChange ?? Infinity) + OFFSET_CHANGE_MARGIN_MS - now);
        this.#timer = setTimeout(() => this.#syncAll(), delay);
    }

    #syncAll() {
        this.#schedule();
        for (const node of this.#nodes) {
            void this.#sync(node);
        }
    }

    #syncAfterCooldown(node: ClientNode, cooldown: number) {
        if (Date.now() - (this.#lastSync.get(node) ?? -Infinity) >= cooldown) {
            void this.#sync(node);
        }
    }

    async #sync(node: ClientNode) {
        if (
            this.#closed ||
            this.#running.has(node) ||
            !node.behaviors.has(TimeSynchronizationClient) ||
            node.lifecycle.connectionState !== NodeConnectionState.Connected
        ) {
            return;
        }
        this.#running.add(node);
        try {
            let timeZone: TimeZoneData | undefined;
            do {
                timeZone = this.#timeZone;
                await this.#sendTime(node);
                if (timeZone !== undefined && node.maybeFeaturesOf(TimeSynchronizationClient)?.timeZone) {
                    await this.#sendTimeZone(node, timeZone);
                }
                // Repeat if openHAB's time zone was changed in the meantime
            } while (timeZone !== this.#timeZone && !this.#closed);
            if (this.#nodes.has(node)) {
                this.#lastSync.set(node, Date.now());
            }
            logger.debug(`Synchronized time of node ${node.id}`);
        } catch (error) {
            logger.info(`Could not synchronize time of node ${node.id}: ${error}`);
        } finally {
            this.#running.delete(node);
        }
    }

    async #sendTime(node: ClientNode) {
        if (node.behaviors.has(IcdClient)) {
            // matter.js holds requests to a sleeping device until it wakes up, by which time a timestamp taken now
            // would be outdated. Wait for the device to answer a read first.
            await node.getStateOf(TimeSynchronizationClient, ["granularity"]);
        }
        try {
            await node.commandsOf(TimeSynchronizationClient).setUtcTime({
                utcTime: toEpochUs(Date.now()),
                granularity: TimeSynchronization.Granularity.MillisecondsGranularity,
                timeSource: TimeSynchronization.TimeSource.Admin,
            });
        } catch (error) {
            // The device has a time source it prefers, but it can still need the time zone
            if (
                !(error instanceof StatusResponseError) ||
                error.clusterCode !== TimeSynchronization.StatusCode.TimeNotAccepted
            ) {
                throw error;
            }
            logger.debug(`Node ${node.id} keeps its own time`);
        }
    }

    async #sendTimeZone(node: ClientNode, { name, periods }: TimeZoneData) {
        const { timeZoneListMaxSize, dstOffsetListMaxSize } = node.stateOf(TimeSynchronizationClient);
        const now = Date.now();
        const remaining = periods.filter(({ end }) => end === null || end > now);

        const { timeZone, covered } = standardOffsets(name, remaining, timeZoneListMaxSize ?? MIN_LIST_SIZE);
        const commands = node.commandsOf(TimeSynchronizationClient);
        const { dstOffsetRequired } = await commands.setTimeZone({ timeZone });
        // Otherwise the device knows the daylight saving changes of this time zone
        if (dstOffsetRequired) {
            await commands.setDstOffset({ dstOffset: dstOffsets(covered, dstOffsetListMaxSize ?? MIN_LIST_SIZE) });
        }
    }
}

/**
 * Builds the time zone list, which has an entry for each change of the standard offset
 *
 * @returns the list, and the periods it is valid for
 */
function standardOffsets(name: string, periods: TimeZonePeriod[], maxSize: number) {
    const timeZone = new Array<TimeSynchronization.TimeZone>();
    const covered = new Array<TimeZonePeriod>();
    for (const period of periods) {
        if (timeZone.at(-1)?.offset !== period.standardOffset) {
            if (timeZone.length >= maxSize) {
                break;
            }
            // The first entry must have a validAt of 0, which is the Matter epoch
            const validAt = timeZone.length === 0 ? MATTER_EPOCH_OFFSET_US : toEpochUs(period.start);
            timeZone.push({ offset: period.standardOffset, validAt, name });
        }
        covered.push(period);
    }
    return { timeZone, covered };
}

/**
 * Builds the list of daylight saving periods. The standard offset applies at times without an entry.
 */
function dstOffsets(periods: TimeZonePeriod[], maxSize: number): TimeSynchronization.DstOffset[] {
    const dstOffset = periods
        .filter(period => period.dstOffset !== 0)
        .slice(0, maxSize)
        .map(({ dstOffset, start, end }) => ({
            offset: dstOffset,
            validStarting: toEpochUs(start),
            validUntil: end === null ? null : toEpochUs(end),
        }));
    // With an empty list the device has no local time, so no daylight saving is sent as a permanent offset of 0
    return dstOffset.length > 0 ? dstOffset : [{ offset: 0, validStarting: MATTER_EPOCH_OFFSET_US, validUntil: null }];
}

/**
 * Converts a Unix time in milliseconds to the microseconds matter.js expects. Matter cannot represent times before its
 * own epoch, so these and an unknown start become the Matter epoch.
 */
function toEpochUs(unixMs: number | null) {
    const us = BigInt(unixMs ?? 0) * 1000n;
    return us > MATTER_EPOCH_OFFSET_US ? us : MATTER_EPOCH_OFFSET_US;
}
