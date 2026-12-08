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
package org.openhab.binding.verisure.internal.handler;

import static org.junit.jupiter.api.Assertions.*;
import static org.openhab.binding.verisure.internal.VerisureBindingConstants.*;

import java.util.List;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.junit.jupiter.api.Test;
import org.openhab.binding.verisure.internal.dto.VerisureClimatesDTO;
import org.openhab.binding.verisure.internal.dto.VerisureGatewayDTO;
import org.openhab.binding.verisure.internal.dto.VerisureGatewayDTO.CommunicationState;
import org.openhab.core.thing.Thing;
import org.openhab.core.thing.ThingUID;
import org.openhab.core.thing.binding.builder.ThingBuilder;
import org.openhab.core.types.UnDefType;

import com.google.gson.Gson;

/**
 * Unit tests for Verisure thing handlers.
 *
 * @author Pauli Anttila - Initial contribution
 */
@NonNullByDefault
class VerisureHandlersTest {

    private final Gson gson = new Gson();

    @Test
    void climateDeviceReturnsUndefForHumidityWhenHumidityDisabled() {
        String json = """
                {
                  "data": {
                    "installation": {
                      "climates": [{
                        "device": {"deviceLabel": "SM 1234", "area": "Hallway"},
                        "humidityEnabled": false,
                        "temperatureValue": 21.5,
                        "humidityValue": 0.0
                      }]
                    }
                  }
                }
                """;
        VerisureClimatesDTO dto = gson.fromJson(json, VerisureClimatesDTO.class);
        assertNotNull(dto);

        Thing thing = ThingBuilder.create(THING_TYPE_SMOKEDETECTOR, new ThingUID(THING_TYPE_SMOKEDETECTOR, "sm1"))
                .build();
        VerisureClimateDeviceThingHandler handler = new VerisureClimateDeviceThingHandler(thing);

        assertEquals(UnDefType.UNDEF, handler.getValue(CHANNEL_HUMIDITY, dto));
    }

    @Test
    void gatewayFindCarrierMatchesCarrierAndMediaType() {
        String json = """
                {
                  "data": {
                    "installation": {
                      "communicationState": [
                        {"hardwareCarrierType": "GSM", "mediaType": "UDP", "result": "OK", "testDate": "2026-01-01T10:00:00Z"},
                        {"hardwareCarrierType": "GSM", "mediaType": "SMS", "result": "FAIL", "testDate": "2026-01-01T10:01:00Z"},
                        {"hardwareCarrierType": "ETH", "mediaType": "UDP", "result": "OK", "testDate": "2026-01-01T10:02:00Z"}
                      ]
                    }
                  }
                }
                """;
        VerisureGatewayDTO dto = gson.fromJson(json, VerisureGatewayDTO.class);
        assertNotNull(dto);
        List<CommunicationState> states = dto.getData().getInstallation().getCommunicationState();
        assertNotNull(states);

        CommunicationState gsmUdp = VerisureGatewayThingHandler.findCarrier(states, "GSM", "UDP");
        CommunicationState gsmSms = VerisureGatewayThingHandler.findCarrier(states, "GSM", "SMS");
        CommunicationState ethUdp = VerisureGatewayThingHandler.findCarrier(states, "ETH", "UDP");
        assertNotNull(gsmUdp);
        assertNotNull(gsmSms);
        assertNotNull(ethUdp);
        assertEquals("OK", gsmUdp.getResult());
        assertEquals("FAIL", gsmSms.getResult());
        assertEquals("OK", ethUdp.getResult());
        assertNull(VerisureGatewayThingHandler.findCarrier(states, "GPRS", "UDP"));
    }

    @Test
    void alarmThingHandlerTriggersAlarmTriggerChannel() {
        Thing thing = ThingBuilder.create(THING_TYPE_ALARM, new ThingUID(THING_TYPE_ALARM, "alarm1")).build();
        final String[] triggeredChannel = new String[1];
        VerisureAlarmThingHandler handler = new VerisureAlarmThingHandler(thing) {
            @Override
            protected void triggerChannel(String channelID, String event) {
                triggeredChannel[0] = channelID + ":" + event;
            }
        };

        handler.updateTriggerChannel("ARM");
        assertEquals(CHANNEL_ALARM_TRIGGER_CHANNEL + ":ARM", triggeredChannel[0]);
    }

    @Test
    void thingHandlerUpdateTimeStampHandlesInvalidTimestamp() {
        Thing thing = ThingBuilder.create(THING_TYPE_ALARM, new ThingUID(THING_TYPE_ALARM, "alarm1")).build();
        VerisureAlarmThingHandler handler = new VerisureAlarmThingHandler(thing);

        assertDoesNotThrow(() -> handler.updateTimeStamp("invalid-timestamp"));
    }
}
