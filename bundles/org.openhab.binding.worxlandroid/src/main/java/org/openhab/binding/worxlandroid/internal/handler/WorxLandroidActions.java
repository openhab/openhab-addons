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
package org.openhab.binding.worxlandroid.internal.handler;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.openhab.core.automation.annotation.ActionInput;
import org.openhab.core.automation.annotation.RuleAction;
import org.openhab.core.thing.binding.ThingActions;
import org.openhab.core.thing.binding.ThingActionsScope;
import org.openhab.core.thing.binding.ThingHandler;
import org.osgi.service.component.annotations.Component;
import org.osgi.service.component.annotations.ServiceScope;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Thing Actions for Positec mowers (one-time schedule, edgecut, counter resets, OTA upgrade,
 * safe zone rotation, RTK zone cutting height, and raw MQTT command).
 *
 * @author Pauli Anttila - Initial contribution
 */
@Component(scope = ServiceScope.PROTOTYPE, service = WorxLandroidActions.class)
@ThingActionsScope(name = "worxlandroid")
@NonNullByDefault
public class WorxLandroidActions implements ThingActions {
    private final Logger logger = LoggerFactory.getLogger(WorxLandroidActions.class);
    private @Nullable WorxLandroidMowerHandler handler;

    @Override
    public void setThingHandler(@Nullable ThingHandler handler) {
        if (handler instanceof WorxLandroidMowerHandler mowerHandler) {
            this.handler = mowerHandler;
        }
    }

    @Override
    public @Nullable ThingHandler getThingHandler() {
        return handler;
    }

    @RuleAction(label = "Start One-Time Schedule", description = "Starts a one-time mowing session for the specified duration in minutes.")
    public void startOneTimeSchedule(
            @ActionInput(name = "durationMinutes", label = "Duration (minutes)") int durationMinutes,
            @ActionInput(name = "borderCut", label = "Include Border Cut") boolean borderCut) {
        WorxLandroidMowerHandler mower = handler;
        if (mower == null) {
            logger.warn("WorxLandroidMowerHandler is null; cannot execute startOneTimeSchedule");
            return;
        }
        mower.startOneTimeSchedule(durationMinutes, borderCut);
    }

    public static void startOneTimeSchedule(ThingActions actions, int durationMinutes, boolean borderCut) {
        ((WorxLandroidActions) actions).startOneTimeSchedule(durationMinutes, borderCut);
    }

    @RuleAction(label = "Edge Cut", description = "Starts a border/edge cutting routine.")
    public void edgeCut() {
        WorxLandroidMowerHandler mower = handler;
        if (mower == null) {
            logger.warn("WorxLandroidMowerHandler is null; cannot execute edgeCut");
            return;
        }
        mower.edgeCut();
    }

    public static void edgeCut(ThingActions actions) {
        ((WorxLandroidActions) actions).edgeCut();
    }

    @RuleAction(label = "Reset Blade Counter", description = "Resets the current blade work-time counter in the cloud.")
    public void resetBladeCounter() {
        WorxLandroidMowerHandler mower = handler;
        if (mower == null) {
            logger.warn("WorxLandroidMowerHandler is null; cannot execute resetBladeCounter");
            return;
        }
        mower.resetBladeCounter();
    }

    public static void resetBladeCounter(ThingActions actions) {
        ((WorxLandroidActions) actions).resetBladeCounter();
    }

    @RuleAction(label = "Reset Battery Counter", description = "Resets the current battery charge-cycle counter in the cloud.")
    public void resetBatteryCounter() {
        WorxLandroidMowerHandler mower = handler;
        if (mower == null) {
            logger.warn("WorxLandroidMowerHandler is null; cannot execute resetBatteryCounter");
            return;
        }
        mower.resetBatteryCounter();
    }

    public static void resetBatteryCounter(ThingActions actions) {
        ((WorxLandroidActions) actions).resetBatteryCounter();
    }

    @RuleAction(label = "Start Firmware Upgrade", description = "Queues an available OTA firmware upgrade for the mower.")
    public void startFirmwareUpgrade() {
        WorxLandroidMowerHandler mower = handler;
        if (mower == null) {
            logger.warn("WorxLandroidMowerHandler is null; cannot execute startFirmwareUpgrade");
            return;
        }
        mower.startFirmwareUpgrade();
    }

    public static void startFirmwareUpgrade(ThingActions actions) {
        ((WorxLandroidActions) actions).startFirmwareUpgrade();
    }

    @RuleAction(label = "Set Next Zone", description = "Rotates the multi-zone allocation list so the specified zone (0-3) is mowed next.")
    public void setZone(@ActionInput(name = "zone", label = "Zone Index (0-3)") int zone) {
        WorxLandroidMowerHandler mower = handler;
        if (mower == null) {
            logger.warn("WorxLandroidMowerHandler is null; cannot execute setZone");
            return;
        }
        mower.setZone(zone);
    }

    public static void setZone(ThingActions actions, int zone) {
        ((WorxLandroidActions) actions).setZone(zone);
    }

    @RuleAction(label = "Set Zone Cutting Height", description = "Sets the electronic cutting height (mm) for a specific Protocol 1 RTK zone.")
    public void setZoneCuttingHeight(@ActionInput(name = "zoneId", label = "RTK Zone ID") int zoneId,
            @ActionInput(name = "heightMm", label = "Height (mm)") int heightMm) {
        WorxLandroidMowerHandler mower = handler;
        if (mower == null) {
            logger.warn("WorxLandroidMowerHandler is null; cannot execute setZoneCuttingHeight");
            return;
        }
        mower.setZoneCuttingHeight(zoneId, heightMm);
    }

    public static void setZoneCuttingHeight(ThingActions actions, int zoneId, int heightMm) {
        ((WorxLandroidActions) actions).setZoneCuttingHeight(zoneId, heightMm);
    }

    @RuleAction(label = "Send Raw Command", description = "Publishes a raw JSON command payload to the mower's MQTT command topic.")
    public void sendRawCommand(@ActionInput(name = "jsonPayload", label = "JSON Payload") String jsonPayload) {
        WorxLandroidMowerHandler mower = handler;
        if (mower == null) {
            logger.warn("WorxLandroidMowerHandler is null; cannot execute sendRawCommand");
            return;
        }
        mower.sendRawCommand(jsonPayload);
    }

    public static void sendRawCommand(ThingActions actions, String jsonPayload) {
        ((WorxLandroidActions) actions).sendRawCommand(jsonPayload);
    }
}
