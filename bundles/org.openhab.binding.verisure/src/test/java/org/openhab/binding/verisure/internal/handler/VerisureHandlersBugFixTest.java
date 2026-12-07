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
import org.openhab.binding.verisure.internal.discovery.VerisureThingDiscoveryService;
import org.openhab.binding.verisure.internal.dto.VerisureClimatesDTO;
import org.openhab.binding.verisure.internal.dto.VerisureGatewayDTO;
import org.openhab.binding.verisure.internal.dto.VerisureGatewayDTO.CommunicationState;
import org.openhab.binding.verisure.internal.dto.VerisureInstallationsDTO;
import org.openhab.binding.verisure.internal.dto.VerisureSmartLocksDTO;
import org.openhab.binding.verisure.internal.dto.VerisureSmartLocksDTO.Doorlock;
import org.openhab.core.library.types.OnOffType;
import org.openhab.core.thing.Thing;
import org.openhab.core.thing.ThingUID;
import org.openhab.core.thing.binding.builder.ThingBuilder;
import org.openhab.core.types.UnDefType;

import com.google.gson.Gson;

/**
 * Regression tests covering handler bug fixes and new GraphQL DTO schemas.
 *
 * @author Pauli Anttila - Initial contribution
 */
@NonNullByDefault
class VerisureHandlersBugFixTest {

    private final Gson gson = new Gson();

    @Test
    void climateDeviceDoesNotFallThroughWhenHumidityDisabled() {
        String json = """
                {
                  "data": {
                    "installation": {
                      "climates": [{
                        "device": {"deviceLabel": "SM 1234", "area": "Hallway"},
                        "humidityEnabled": false,
                        "humidityValue": 0.0,
                        "temperatureValue": 21.5
                      }]
                    }
                  }
                }
                """;
        VerisureClimatesDTO dto = gson.fromJson(json, VerisureClimatesDTO.class);
        assertNotNull(dto);

        Thing thing = ThingBuilder.create(THING_TYPE_SMOKEDETECTOR, new ThingUID("verisure:smokeDetector:b:sm1234"))
                .build();
        VerisureClimateDeviceThingHandler handler = new VerisureClimateDeviceThingHandler(thing);

        // Previously fell through to CHANNEL_HUMIDITY_ENABLED and returned OnOffType.OFF!
        assertEquals(UnDefType.UNDEF, handler.getValue(CHANNEL_HUMIDITY, dto));
        assertEquals(OnOffType.OFF, handler.getValue(CHANNEL_HUMIDITY_ENABLED, dto));
    }

    @Test
    void climateDeviceResolvesCorrectTriggerChannelPerThingType() {
        assertEquals("smokeDetectorTriggerChannel",
                VerisureClimateDeviceThingHandler.resolveTriggerChannelId(THING_TYPE_SMOKEDETECTOR));
        assertEquals("waterDetectorTriggerChannel",
                VerisureClimateDeviceThingHandler.resolveTriggerChannelId(THING_TYPE_WATERDETECTOR));
        assertEquals(CHANNEL_SIREN_TRIGGER_CHANNEL,
                VerisureClimateDeviceThingHandler.resolveTriggerChannelId(THING_TYPE_SIREN));
        assertEquals(CHANNEL_NIGHT_CONTROL_TRIGGER_CHANNEL,
                VerisureClimateDeviceThingHandler.resolveTriggerChannelId(THING_TYPE_NIGHT_CONTROL));
    }

    @Test
    void gatewayMatchesExactCarrierAndMediaType() {
        String json = """
                {
                  "data": {
                    "installation": {
                      "communicationState": [
                        {"hardwareCarrierType": "ETH", "mediaType": "UDP", "result": "OK"},
                        {"hardwareCarrierType": "GSM", "mediaType": "SMS", "result": "FAIL"},
                        {"hardwareCarrierType": "GSM", "mediaType": "UDP", "result": "OK"}
                      ]
                    }
                  }
                }
                """;
        VerisureGatewayDTO dto = gson.fromJson(json, VerisureGatewayDTO.class);
        assertNotNull(dto);
        List<CommunicationState> states = dto.getData().getInstallation().getCommunicationState();
        assertNotNull(states);

        CommunicationState ethUdp = VerisureGatewayThingHandler.findCarrier(states, "ETH", "UDP");
        CommunicationState gsmSms = VerisureGatewayThingHandler.findCarrier(states, "GSM", "SMS");
        CommunicationState gsmUdp = VerisureGatewayThingHandler.findCarrier(states, "GSM", "UDP");
        CommunicationState gprsUdp = VerisureGatewayThingHandler.findCarrier(states, "GPRS", "UDP");

        assertNotNull(ethUdp);
        assertEquals("OK", ethUdp.getResult());
        assertNotNull(gsmSms);
        assertEquals("FAIL", gsmSms.getResult());
        assertNotNull(gsmUdp);
        assertEquals("OK", gsmUdp.getResult());
        assertNull(gprsUdp);
    }

    @Test
    void deserializesNewSmartLockAndFetchAllInstallationsSchemas() {
        String lockJson = """
                {
                  "data": {
                    "installation": {
                      "smartLocks": [{
                        "device": {"deviceLabel": "LOCK 1234", "area": "Front Door"},
                        "lockStatus": "LOCKED",
                        "lockMethod": "APP",
                        "secureMode": true,
                        "user": {"name": "Alice"},
                        "eventTime": "2026-01-01T12:00:00.000Z"
                      }]
                    }
                  }
                }
                """;
        VerisureSmartLocksDTO lockDto = gson.fromJson(lockJson, VerisureSmartLocksDTO.class);
        assertNotNull(lockDto);
        List<Doorlock> locks = lockDto.getData().getInstallation().getDoorlocks();
        assertNotNull(locks);
        assertEquals(1, locks.size());
        assertEquals("LOCKED", locks.get(0).getCurrentLockState());
        assertEquals("APP", locks.get(0).getMethod());
        assertEquals("Alice", locks.get(0).getUserString());
        assertTrue(locks.get(0).getSecureModeActive());
        assertNull(locks.get(0).getMotorJam());

        String instJson = """
                {
                  "data": {
                    "account": {
                      "installations": [{
                        "giid": "1234567890",
                        "alias": "Summer House",
                        "customerType": "RESIDENTIAL",
                        "subsidiary": "SE",
                        "locale": "sv_SE",
                        "pinCodeLength": 4,
                        "address": {"street": "Main St 1", "postalCode": "11122", "city": "Stockholm"}
                      }]
                    }
                  }
                }
                """;
        VerisureInstallationsDTO instDto = gson.fromJson(instJson, VerisureInstallationsDTO.class);
        assertNotNull(instDto);
        assertEquals(1, instDto.getData().getAccount().getInstallations().size());
        var inst = instDto.getData().getAccount().getInstallations().get(0);
        assertEquals("RESIDENTIAL", inst.getType());
        assertEquals(4, inst.getPinCodeLength());
        var address = inst.getAddress();
        assertNotNull(address);
        assertEquals("Main St 1, 11122 Stockholm", address.formatAddress());
    }

    @Test
    void buildsHumanReadableDiscoveryLabels() {
        assertEquals("Verisure SmartLock - Front Door (Home)", VerisureThingDiscoveryService
                .buildDiscoveryLabel(THING_TYPE_SMARTLOCK, "Front Door", "Home", "lock1234"));
        assertEquals("Verisure Alarm - Home",
                VerisureThingDiscoveryService.buildDiscoveryLabel(THING_TYPE_ALARM, null, "Home", "alarm123"));
    }

    @Test
    void alarmHandlerTriggersAlarmChannelNotSmartLockChannel() {
        Thing thing = ThingBuilder.create(THING_TYPE_ALARM, new ThingUID("verisure:alarm:b:alarm123")).build();
        VerisureAlarmThingHandler handler = new VerisureAlarmThingHandler(thing);
        var callback = org.mockito.Mockito.mock(org.openhab.core.thing.binding.ThingHandlerCallback.class);
        handler.setCallback(callback);

        handler.updateTriggerChannel(TRIGGER_EVENT_ARM);

        org.mockito.Mockito.verify(callback).channelTriggered(org.mockito.Mockito.eq(thing),
                org.mockito.Mockito
                        .eq(new org.openhab.core.thing.ChannelUID(thing.getUID(), CHANNEL_ALARM_TRIGGER_CHANNEL)),
                org.mockito.Mockito.eq(TRIGGER_EVENT_ARM));
    }

    @Test
    void eventLogHandlerHandlesMalformedTimestampAndEventIdGracefully() {
        String json = """
                {
                  "data": {
                    "installation": {
                      "eventLog": {
                        "pagedList": [{
                          "eventId": "not-a-number",
                          "eventTime": "invalid-timestamp",
                          "eventType": "LM",
                          "eventCategory": "LOCK"
                        }]
                      }
                    }
                  }
                }
                """;
        var dto = gson.fromJson(json, org.openhab.binding.verisure.internal.dto.VerisureEventLogDTO.class);
        assertNotNull(dto);
        Thing thing = ThingBuilder.create(THING_TYPE_EVENT_LOG, new ThingUID("verisure:eventLog:b:el123")).build();
        VerisureEventLogThingHandler handler = new VerisureEventLogThingHandler(thing);
        var callback = org.mockito.Mockito.mock(org.openhab.core.thing.binding.ThingHandlerCallback.class);
        handler.setCallback(callback);

        assertEquals(UnDefType.UNDEF,
                handler.getValue(CHANNEL_LAST_EVENT_ID, dto, dto.getData().getInstallation().getEventLog()));
        assertDoesNotThrow(() -> handler.update(dto));
    }
}
