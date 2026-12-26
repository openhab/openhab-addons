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
package org.openhab.binding.ecovacs.internal.api.impl;

import static org.mockito.Mockito.*;

import java.util.Optional;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.junit.jupiter.api.Test;
import org.openhab.binding.ecovacs.internal.api.EcovacsDevice;
import org.openhab.binding.ecovacs.internal.api.EcovacsDevice.EventListener;
import org.openhab.binding.ecovacs.internal.api.impl.dto.response.deviceapi.json.ProtectStateReport.Flags;
import org.openhab.binding.ecovacs.internal.api.model.CleanMode;
import org.openhab.binding.ecovacs.internal.api.model.DeviceType;
import org.openhab.binding.ecovacs.internal.api.util.DataParsingException;
import org.slf4j.Logger;

import com.google.gson.Gson;

/**
 * Tests parsing GOAT mower reports.
 *
 * @author Stefan Höhn - Initial contribution
 */
@NonNullByDefault
class JsonReportParserTest {
    private final EcovacsDevice device = mock(EcovacsDevice.class);
    private final EventListener listener = mock(EventListener.class);
    private final JsonReportParser parser = new JsonReportParser(device, listener, ProtocolVersion.JSON_V2, new Gson(),
            mock(Logger.class));

    @Test
    void reportsPanelLockFromPinCodeFlag() throws DataParsingException {
        // Payloads as sent by a GOAT (300lc5, fw 1.11.23) while waiting for its PIN and after it was entered
        parser.handleMessage("onprotectstate", """
                {"header":{"fwVer":"1.11.23"},"body":{"data":{"isAnimProtect":0,"isRainProtect":0,"isRainDelay":0,\
                "isEStop":0,"isLocked":0,"isPinCode":1,"isPrepareDataSuccess":1}}}
                """);
        parser.handleMessage("onprotectstate", """
                {"header":{"fwVer":"1.11.23"},"body":{"data":{"isAnimProtect":0,"isRainProtect":0,"isRainDelay":0,\
                "isEStop":0,"isLocked":0,"isPinCode":0,"isPrepareDataSuccess":1}}}
                """);

        var updates = inOrder(listener);
        updates.verify(listener).onProtectStateUpdated(device, new Flags(true, false, false));
        updates.verify(listener).onProtectStateUpdated(device, new Flags(false, false, false));
    }

    @Test
    void reportsPanelLockFromStopLock() throws DataParsingException {
        // STOP pressed, then the task continued on the mower: isEStop stays set, only isLocked clears
        parser.handleMessage("onprotectstate", """
                {"body":{"data":{"isAnimProtect":0,"isRainProtect":0,"isRainDelay":1,\
                "isEStop":1,"isLocked":1,"isPinCode":0,"isPrepareDataSuccess":1}}}
                """);
        parser.handleMessage("onprotectstate", """
                {"body":{"data":{"isAnimProtect":0,"isRainProtect":0,"isRainDelay":1,\
                "isEStop":1,"isLocked":0,"isPinCode":0,"isPrepareDataSuccess":1}}}
                """);

        var updates = inOrder(listener);
        updates.verify(listener).onProtectStateUpdated(device, new Flags(false, true, true));
        updates.verify(listener).onProtectStateUpdated(device, new Flags(false, false, true));
    }

    @Test
    void preservesMissingLockFlags() throws DataParsingException {
        parser.handleMessage("onprotectstate", """
                {"body":{"data":{"isLocked":1}}}
                """);
        parser.handleMessage("onprotectstate", """
                {"body":{"data":{"isPinCode":0}}}
                """);

        var updates = inOrder(listener);
        updates.verify(listener).onProtectStateUpdated(device, new Flags(null, true, null));
        updates.verify(listener).onProtectStateUpdated(device, new Flags(false, null, null));
    }

    @Test
    void ignoresEmergencyStopFlagForPanelLock() throws DataParsingException {
        parser.handleMessage("onprotectstate", """
                {"body":{"data":{"isEStop":1}}}
                """);

        verifyNoInteractions(listener);
    }

    @Test
    void reportsRainDelay() throws DataParsingException {
        parser.handleMessage("onprotectstate", """
                {"body":{"data":{"isRainProtect":1,"isRainDelay":1}}}
                """);
        parser.handleMessage("onprotectstate", """
                {"body":{"data":{"isRainProtect":1,"isRainDelay":0}}}
                """);

        var updates = inOrder(listener);
        updates.verify(listener).onProtectStateUpdated(device, new Flags(null, null, true));
        updates.verify(listener).onProtectStateUpdated(device, new Flags(null, null, false));
    }

    @Test
    void ignoresMissingProtectStateValues() throws DataParsingException {
        parser.handleMessage("onprotectstate", """
                {"body":{"data":{"isRainProtect":1}}}
                """);
        parser.handleMessage("onprotectstate", """
                {"body":{"data":{"isPinCode":null,"isRainDelay":null}}}
                """);

        verifyNoInteractions(listener);
    }

    @Test
    void reportsReturnToDockState() throws DataParsingException {
        parser.handleMessage("onchargeinfo",
                """
                        {"header":{"fwVer":"1.11.23"},"body":{"data":{"cid":"122","trigger":"app","state":"goCharging","other":"0"}}}
                        """);
        parser.handleMessage("onchargeinfo", """
                {"body":{"data":{"state":"idle","trigger":"workComplete"}}}
                """);

        var updates = inOrder(listener);
        updates.verify(listener).onReturningToDockUpdated(device, true);
        updates.verify(listener).onReturningToDockUpdated(device, false);
    }

    @Test
    void ignoresMissingAndUnknownReturnToDockStates() throws DataParsingException {
        parser.handleMessage("onchargeinfo", """
                {"body":{"data":{"trigger":"app"}}}
                """);
        parser.handleMessage("onchargeinfo", """
                {"body":{"data":{"state":"unknown"}}}
                """);

        verifyNoInteractions(listener);
    }

    @Test
    void reportsMowerScheduledStateWithTaskType() throws DataParsingException {
        when(device.getDeviceType()).thenReturn(DeviceType.MOWER);
        parser.handleMessage("onscheduletaskinfo", """
                {"body":{"data":{"state":"clean","cleanState":{"motionState":"working","content":{"type":"border"}}}}}
                """);

        verify(listener).onMowerStateUpdated(device, CleanMode.EDGE, Optional.of("border"));
        verify(listener, never()).onCleaningModeUpdated(any(), any(), any());
    }

    @Test
    void reportsAnErrorWithoutPublishingStats() throws DataParsingException {
        parser.handleMessage("onerror", """
                {"body":{"data":{"code":[102]}}}
                """);

        verify(listener).onErrorReported(device, 102);
        verifyNoMoreInteractions(listener);
    }

    @Test
    void routesStatsByPresenceOfMowedArea() throws DataParsingException {
        parser.handleMessage("onstats", """
                {"body":{"data":{"area":125000,"mowedArea":0,"time":15}}}
                """);
        parser.handleMessage("onstats", """
                {"body":{"data":{"area":15,"time":45}}}
                """);

        verify(listener).onMowingStatsUpdated(device, 0, 15);
        verify(listener).onCleaningStatsUpdated(device, 15, 45);
        verifyNoMoreInteractions(listener);
    }

    @Test
    void handlesValidCompletionStatsForEachTaskType() throws DataParsingException {
        for (String task : new String[] { "auto", "schedule", "spotarea" }) {
            parser.handleMessage("onfwburypoint-bd_task-mow-" + task + "-stop", """
                    {"body":{"mowedArea":12.5,"time":180,"ts":"1700000000000"}}
                    """);
        }
        parser.handleMessage("onfwburypoint-bd_task-mow-border-stop", """
                {"body":{"cuttedArea":12.5,"time":180,"ts":"1700000000000"}}
                """);

        verify(listener, times(4)).onMowingSessionFinished(device, 1700000000L, 180, 125000);
    }

    @Test
    void incompleteCompletionDoesNotPublishZeroStats() throws DataParsingException {
        parser.handleMessage("onfwburypoint-bd_task-mow-schedule-stop", """
                {"body":{"mowedArea":12.5,"ts":"1700000000000"}}
                """);
        parser.handleMessage("onfwburypoint-bd_task-mow-auto-stop", """
                {"body":{"mowedArea":12.5,"time":null,"ts":"1700000000000"}}
                """);

        parser.handleMessage("onfwburypoint-bd_task-mow-spotarea-stop", """
                {"body":[]}
                """);

        verifyNoInteractions(listener);
    }
}
