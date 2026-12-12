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
import java.util.Objects;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.junit.jupiter.api.Test;
import org.openhab.binding.verisure.internal.dto.VerisureClimatesDTO;
import org.openhab.binding.verisure.internal.dto.VerisureGatewayDTO;
import org.openhab.binding.verisure.internal.dto.VerisureGatewayDTO.CommunicationState;
import org.openhab.core.thing.Thing;
import org.openhab.core.thing.ThingTypeUID;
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
        VerisureClimatesDTO dto = Objects.requireNonNull(gson.fromJson(json, VerisureClimatesDTO.class));

        Thing thing = ThingBuilder.create(THING_TYPE_SMOKEDETECTOR, new ThingUID(THING_TYPE_SMOKEDETECTOR, "sm1"))
                .build();
        VerisureClimateDeviceThingHandler handler = new VerisureClimateDeviceThingHandler(thing);

        assertEquals(UnDefType.UNDEF, handler.getValue(CHANNEL_HUMIDITY, dto));
    }

    @Test
    void climateDeviceRoutesTriggerChannelPerThingType() {
        assertClimateTriggerChannel(THING_TYPE_SMOKEDETECTOR, "smokeDetectorTriggerChannel");
        assertClimateTriggerChannel(THING_TYPE_WATERDETECTOR, "waterDetectorTriggerChannel");
        assertClimateTriggerChannel(THING_TYPE_SIREN, "sirenTriggerChannel");
        assertClimateTriggerChannel(THING_TYPE_NIGHT_CONTROL, "nightControlTriggerChannel");
    }

    private void assertClimateTriggerChannel(ThingTypeUID thingTypeUID, String expectedChannelId) {
        Thing thing = ThingBuilder.create(thingTypeUID, new ThingUID(thingTypeUID, "dev1")).build();
        final String[] triggered = new String[1];
        VerisureClimateDeviceThingHandler handler = new VerisureClimateDeviceThingHandler(thing) {
            @Override
            protected void triggerChannel(String channelID, String event) {
                triggered[0] = channelID + ":" + event;
            }
        };

        handler.updateTriggerChannel("TEST_EVENT");
        assertEquals(expectedChannelId + ":TEST_EVENT", triggered[0]);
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
        VerisureGatewayDTO dto = Objects.requireNonNull(gson.fromJson(json, VerisureGatewayDTO.class));
        List<CommunicationState> states = Objects
                .requireNonNull(dto.getData().getInstallation().getCommunicationState());

        CommunicationState gsmUdp = Objects
                .requireNonNull(VerisureGatewayThingHandler.findCarrier(states, "GSM", "UDP"));
        CommunicationState gsmSms = Objects
                .requireNonNull(VerisureGatewayThingHandler.findCarrier(states, "GSM", "SMS"));
        CommunicationState ethUdp = Objects
                .requireNonNull(VerisureGatewayThingHandler.findCarrier(states, "ETH", "UDP"));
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

    @Test
    void queuedEventTriggerIsDroppedAfterTargetReinitialization() {
        Thing eventLogThing = ThingBuilder.create(THING_TYPE_EVENT_LOG, new ThingUID(THING_TYPE_EVENT_LOG, "log1"))
                .build();
        Thing alarmThing = ThingBuilder.create(THING_TYPE_ALARM, new ThingUID(THING_TYPE_ALARM, "alarm1")).build();

        VerisureEventLogThingHandler eventLogHandler = new VerisureEventLogThingHandler(eventLogThing);
        final int[] triggerCount = new int[1];
        VerisureAlarmThingHandler alarmHandler = new VerisureAlarmThingHandler(alarmThing) {
            @Override
            protected void triggerChannel(String channelID, String event) {
                triggerCount[0]++;
            }
        };

        Runnable triggerWhileCurrent = Objects.requireNonNull(eventLogHandler.createEventTrigger(alarmHandler, "ARM"));
        triggerWhileCurrent.run();
        assertEquals(1, triggerCount[0]);

        Runnable staleTrigger = Objects.requireNonNull(eventLogHandler.createEventTrigger(alarmHandler, "DISARM"));
        alarmHandler.dispose();
        alarmHandler.initialize();
        staleTrigger.run();
        assertEquals(1, triggerCount[0]);
    }
}
