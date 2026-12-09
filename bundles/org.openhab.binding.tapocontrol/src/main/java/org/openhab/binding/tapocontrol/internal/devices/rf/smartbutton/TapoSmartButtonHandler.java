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
package org.openhab.binding.tapocontrol.internal.devices.rf.smartbutton;

import static org.openhab.binding.tapocontrol.internal.constants.TapoThingConstants.*;

import java.util.ArrayList;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.openhab.binding.tapocontrol.internal.devices.dto.TapoChildLogData;
import org.openhab.binding.tapocontrol.internal.devices.dto.TapoChildLogListData;
import org.openhab.binding.tapocontrol.internal.devices.rf.TapoChildDeviceHandler;
import org.openhab.core.thing.Thing;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.google.gson.JsonElement;

/**
 * TAPO Smart-Button devices
 *
 * @author Manfred Krämer - Initial contribution
 */
@NonNullByDefault
public class TapoSmartButtonHandler extends TapoChildDeviceHandler {
    private final Logger logger = LoggerFactory.getLogger(TapoSmartButtonHandler.class);
    private int lastIndex = 0;
    private boolean firstGetLogs = true;

    /**
     * Constructor
     *
     * @param thing Thing object representing device
     */
    public TapoSmartButtonHandler(Thing thing) {
        super(thing);
    }

    /**
     * called from hub when list of trigger logs changed
     */
    @Override
    protected void logListChanged(@Nullable TapoChildLogListData loglist) {
        getTriggerLogs(loglist);
    }

    // set event channels
    private void getTriggerLogs(@Nullable TapoChildLogListData logData) {
        if (logData == null) {
            return;
        }
        if (firstGetLogs) {
            firstGetLogs = false;
            lastIndex = logData.getStartIndex();
        }
        ArrayList<Integer> newLogsIds = newLogsIds(logData.getStartIndex());
        for (int logId : newLogsIds) {
            TapoChildLogData log = logData.getEvent(logId);
            if (log == null) {
                return;
            }
            switch (log.getEvent()) {
                case (EVENT_SINGLE_CLICK):
                    triggerChannel(getChannelID(CHANNEL_GROUP_TRIGGER_EVENTS, EVENT_SINGLE_CLICK), EVENT_SINGLE_CLICK);
                    break;
                case (EVENT_ROTATION):
                    JsonElement rotParams = log.getparams().get("rotate_deg");
                    Double deg = rotParams.getAsDouble();
                    if (deg > 0) {
                        triggerChannel(getChannelID(CHANNEL_GROUP_TRIGGER_EVENTS, EVENT_ROTATE_RIGHT),
                                EVENT_ROTATE_RIGHT);
                    } else {
                        triggerChannel(getChannelID(CHANNEL_GROUP_TRIGGER_EVENTS, EVENT_ROTATE_LEFT),
                                EVENT_ROTATE_LEFT);
                    }
                    break;
                case (EVENT_DOUBLE_CLICK):
                    triggerChannel(getChannelID(CHANNEL_GROUP_TRIGGER_EVENTS, EVENT_DOUBLE_CLICK), EVENT_DOUBLE_CLICK);
                    break;
                default:
                    logger.warn("({}) event type '{}' not supported for channel", uid, log.getEvent());
            }
        }
    }

    private ArrayList<Integer> newLogsIds(int startIndex) {
        ArrayList<Integer> logs = new ArrayList<>();
        int maxCount = PAGE_SIZE_TRIGGER_LOGS;
        for (int idx = startIndex; idx > lastIndex; idx--) {
            logs.add(idx);
            maxCount--;
            if (maxCount <= 0) {
                break;
            }
        }
        lastIndex = startIndex;
        return logs;
    }
}
