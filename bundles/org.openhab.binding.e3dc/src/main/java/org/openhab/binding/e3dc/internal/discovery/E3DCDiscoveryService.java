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
package org.openhab.binding.e3dc.internal.discovery;

import java.util.List;
import java.util.Set;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.function.BiFunction;
import java.util.function.Predicate;
import java.util.stream.IntStream;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.openhab.binding.e3dc.internal.E3DCBindingConstants;
import org.openhab.binding.e3dc.internal.E3DCContainerRequests;
import org.openhab.binding.e3dc.internal.handler.E3DCBridgeHandler;
import org.openhab.binding.e3dc.internal.rscp.RscpException;
import org.openhab.binding.e3dc.internal.rscp.RscpTag;
import org.openhab.binding.e3dc.internal.rscp.RscpValue;
import org.openhab.core.config.discovery.AbstractThingHandlerDiscoveryService;
import org.openhab.core.config.discovery.DiscoveryResult;
import org.openhab.core.thing.ThingUID;
import org.openhab.core.thing.binding.ThingHandlerService;
import org.osgi.service.component.annotations.Component;
import org.osgi.service.component.annotations.ServiceScope;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Proposes the power plant and its devices; power meters and wallboxes report no count, so they are probed.
 *
 * <p>
 * A scan is serialized by its own lock, so the lifecycle methods never wait for a running scan.
 *
 * @author Bernd Weymann - Initial contribution
 */
@Component(scope = ServiceScope.PROTOTYPE, service = ThingHandlerService.class)
@NonNullByDefault
public class E3DCDiscoveryService extends AbstractThingHandlerDiscoveryService<E3DCBridgeHandler> {

    private static final int TIMEOUT_SECONDS = 30;
    /** Stops a scan after this budget, keeping what was found; a running request still takes its timeout. */
    private static final int SCAN_BUDGET_SECONDS = 20;
    private static final int FIRST_SCAN_DELAY_SECONDS = 30;
    private static final int SCAN_INTERVAL_SECONDS = 3600;
    /** Gives the first poll after the connection came up a moment, before the discovery asks as well. */
    private static final int ONLINE_SCAN_DELAY_SECONDS = 5;

    private final Logger logger = LoggerFactory.getLogger(E3DCDiscoveryService.class);

    private final Object scanLock = new Object();

    /** Cleared on dispose, so a running scan stops proposing. */
    private volatile boolean active = true;

    private @Nullable ScheduledFuture<?> backgroundScan;

    private @Nullable ScheduledFuture<?> delayedScan;

    private final Runnable onlineScan = this::scheduleDelayedScan;

    public E3DCDiscoveryService() {
        super(E3DCBridgeHandler.class,
                Set.of(E3DCBindingConstants.THING_TYPE_POWER_PLANT, E3DCBindingConstants.THING_TYPE_BATTERY,
                        E3DCBindingConstants.THING_TYPE_BATTERY_MODULE, E3DCBindingConstants.THING_TYPE_POWER_METER,
                        E3DCBindingConstants.THING_TYPE_WALLBOX),
                TIMEOUT_SECONDS, false);
    }

    @Override
    public void initialize() {
        // the service instance is reused when the thing is enabled again
        active = true;
        super.initialize();
    }

    @Override
    public void dispose() {
        // a scan that is still running must not publish discoveries of a service that is gone
        active = false;
        // the bridge keeps its listener lists across a reinitialization, so a listener of this service has to go
        thingHandler.removeOnlineListener(onlineScan);
        ScheduledFuture<?> running = backgroundScan;
        backgroundScan = null;
        if (running != null) {
            running.cancel(true);
        }
        cancelDelayedScan();
        super.dispose();
    }

    @Override
    protected void startScan() {
        scan();
    }

    @Override
    protected synchronized void startBackgroundDiscovery() {
        thingHandler.addOnlineListener(onlineScan);
        ScheduledFuture<?> running = backgroundScan;
        if (running == null || running.isCancelled()) {
            backgroundScan = scheduler.scheduleWithFixedDelay(this::scan, FIRST_SCAN_DELAY_SECONDS,
                    SCAN_INTERVAL_SECONDS, TimeUnit.SECONDS);
        }
    }

    @Override
    protected synchronized void stopBackgroundDiscovery() {
        thingHandler.removeOnlineListener(onlineScan);
        cancelDelayedScan();
        ScheduledFuture<?> running = backgroundScan;
        if (running != null) {
            running.cancel(true);
            backgroundScan = null;
        }
    }

    private synchronized void scheduleDelayedScan() {
        cancelDelayedScan();
        if (!active) {
            return;
        }
        delayedScan = scheduler.schedule(this::scan, ONLINE_SCAN_DELAY_SECONDS, TimeUnit.SECONDS);
    }

    private synchronized void cancelDelayedScan() {
        ScheduledFuture<?> pending = delayedScan;
        if (pending != null) {
            pending.cancel(true);
            delayedScan = null;
        }
    }

    /** Runs one scan, waiting for a scan that is still in progress. */
    private void scan() {
        synchronized (scanLock) {
            runScan();
        }
    }

    private void runScan() {
        if (!active) {
            logger.debug("The discovery service is not in use any more, no scan is started");
            return;
        }
        E3DCBridgeHandler bridge = thingHandler;
        if (!bridge.isConnected()) {
            logger.debug("The device is not connected, so there is nothing to discover yet");
            return;
        }
        ThingUID bridgeUid = bridge.getThing().getUID();
        long started = System.nanoTime();
        long deadline = started + TimeUnit.SECONDS.toNanos(SCAN_BUDGET_SECONDS);
        logger.debug("Discovery scan of {} started", bridgeUid);
        thingDiscovered(E3DCDiscovery.powerPlant(bridgeUid));
        int batteries = scanBatteries(bridge, bridgeUid, deadline);
        int meters = probe(bridge, bridgeUid, E3DCBindingConstants.GROUP_METER, E3DCDiscovery.MAX_METERS,
                E3DCDiscovery::isMeterAnswered, E3DCDiscovery::meter, deadline);
        int wallboxes = probe(bridge, bridgeUid, E3DCBindingConstants.GROUP_WALLBOX, E3DCDiscovery.MAX_WALLBOXES,
                E3DCDiscovery::isWallboxAnswered, E3DCDiscovery::wallbox, deadline);
        logger.debug(
                "Discovery scan of {} finished after {} ms: 1 power plant, {} batteries, {} power meters, {} wallboxes",
                bridgeUid, (System.nanoTime() - started) / 1_000_000, batteries, meters, wallboxes);
    }

    private int scanBatteries(E3DCBridgeHandler bridge, ThingUID bridgeUid, long deadline) {
        RscpValue available = null;
        try {
            available = bridge.sendRequest(List.of(RscpValue.none(RscpTag.BAT_REQ_AVAILABLE_BATTERIES)));
            logAnswer("Answer of the battery query", available);
        } catch (RscpException e) {
            logger.debug("The batteries could not be queried, battery 0 is tried: {}", e.getMessage());
        }
        E3DCContainerRequests.Container request = E3DCContainerRequests.forGroup(E3DCBindingConstants.GROUP_MODULE);
        if (request == null) {
            return 0;
        }
        List<Integer> candidates = E3DCDiscovery.batteryCandidates(available);
        logger.debug("Batteries to ask for: {}", candidates);
        int proposed = 0;
        for (int battery : candidates) {
            if (!active) {
                logger.debug("The discovery service is not in use any more, the batteries are no longer asked for");
                break;
            }
            if (budgetUsedUp(deadline, "batteries")) {
                break;
            }
            try {
                RscpValue answer = bridge.sendRequest(List.of(request.request(battery, Set.of())));
                if (!E3DCDiscovery.isBatteryAnswered(answer)) {
                    logger.debug("The device reports no data for battery {}, it is not proposed", battery);
                    logAnswer("Answer for battery " + battery, answer);
                    continue;
                }
                logAnswer("Answer for battery " + battery, answer);
                thingDiscovered(E3DCDiscovery.battery(bridgeUid, battery));
                proposed++;
                List<Integer> found = modulesOf(bridge, request, battery, answer);
                logger.debug("Battery {} reports {} cell modules: {}", battery, found.size(), found);
                // a module index counts inside its battery, so every module is proposed with its battery
                for (int module : found) {
                    thingDiscovered(E3DCDiscovery.module(bridgeUid, battery, module));
                }
            } catch (RscpException e) {
                logger.debug("Battery {} could not be queried: {}", battery, e.getMessage());
            }
        }
        return proposed;
    }

    /** The device answers a module only by its index, so the battery's count decides what is asked. */
    private List<Integer> modulesOf(E3DCBridgeHandler bridge, E3DCContainerRequests.Container request, int battery,
            RscpValue batteryAnswer) throws RscpException {
        Number count = batteryAnswer.findNumber(RscpTag.BAT_DCB_COUNT);
        // without a count the first module is asked for, so a battery is never proposed without any module
        int modules = count == null || count.intValue() <= 0 ? 1
                : Math.min(count.intValue(), E3DCDiscovery.MAX_MODULES);
        List<Integer> wanted = IntStream.range(0, modules).boxed().toList();
        RscpValue answer = bridge.sendRequest(List.of(request.request(battery, Set.of(), wanted)));
        logAnswer("Answer for the modules of battery " + battery, answer);
        return E3DCDiscovery.moduleIndexes(answer);
    }

    /** Probes the indexes 0 to max-1, since the device reports no count for meters and wallboxes. */
    @SuppressWarnings("null") // the JDK functional interfaces carry no null annotations
    private int probe(E3DCBridgeHandler bridge, ThingUID bridgeUid, String groupId, int max,
            Predicate<RscpValue> answered, BiFunction<ThingUID, Integer, DiscoveryResult> result, long deadline) {
        E3DCContainerRequests.Container request = E3DCContainerRequests.forGroup(groupId);
        if (request == null) {
            return 0;
        }
        int proposed = 0;
        for (int index = 0; index < max; index++) {
            if (!active) {
                logger.debug("The discovery service is not in use any more, the remaining {} are not asked for",
                        groupId);
                break;
            }
            if (budgetUsedUp(deadline, groupId)) {
                break;
            }
            try {
                RscpValue answer = bridge.sendRequest(List.of(request.request(index, Set.of())));
                boolean found = answered.test(answer);
                logger.debug("{} {}: {}", groupId, index,
                        found ? "answers with values, proposed" : "no values, not proposed");
                logAnswer("Answer for " + groupId + " " + index, answer);
                if (found) {
                    thingDiscovered(result.apply(bridgeUid, index));
                    proposed++;
                }
            } catch (RscpException e) {
                logger.debug("{} {} could not be queried, the remaining indexes are skipped: {}", groupId, index,
                        e.getMessage());
                break;
            }
        }
        return proposed;
    }

    /** Keeps a manual scan within the timeout of the framework. */
    private boolean budgetUsedUp(long deadline, String what) {
        if (System.nanoTime() > deadline) {
            logger.debug("The scan budget is used up, the remaining {} are no longer asked for", what);
            return true;
        }
        return false;
    }

    /** Builds the tree only when DEBUG is enabled, because an answer can be long. */
    private void logAnswer(String what, RscpValue answer) {
        if (logger.isDebugEnabled()) {
            logger.debug("{}:{}{}", what, System.lineSeparator(), answer.describeTree());
        }
    }
}
