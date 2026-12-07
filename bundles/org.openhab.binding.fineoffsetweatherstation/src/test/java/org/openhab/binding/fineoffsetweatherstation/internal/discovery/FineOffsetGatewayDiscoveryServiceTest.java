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
package org.openhab.binding.fineoffsetweatherstation.internal.discovery;

import static org.mockito.Mockito.mock;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

import org.assertj.core.api.Assertions;
import org.eclipse.jdt.annotation.NonNullByDefault;
import org.junit.jupiter.api.Test;
import org.openhab.binding.fineoffsetweatherstation.internal.FineOffsetWeatherStationBindingConstants;
import org.openhab.binding.fineoffsetweatherstation.internal.Utils;
import org.openhab.binding.fineoffsetweatherstation.internal.domain.SensorGatewayBinding;
import org.openhab.binding.fineoffsetweatherstation.internal.domain.response.SensorDevice;
import org.openhab.core.config.discovery.DiscoveryResult;
import org.openhab.core.i18n.LocaleProvider;
import org.openhab.core.i18n.TranslationProvider;
import org.openhab.core.io.net.http.HttpClientFactory;
import org.openhab.core.thing.ThingUID;
import org.openhab.core.util.HexUtils;

/**
 * Tests the parsing of the gateways' answers to the discovery broadcast.
 *
 * @author Christopher Smith - Initial contribution
 */
@NonNullByDefault
class FineOffsetGatewayDiscoveryServiceTest {

    // header, CMD_BROADCAST, size, MAC E8:DB:84:F2:B4:BB, IP 192.168.14.210, port 45000, name "GW1100B-WIFIB4BB"
    private static final String REPLY = "FFFF12" + "0027" + "E8DB84F2B4BB" + "C0A80ED2" + "AFC8" + "10"
            + "475731313030422D5749464942344242" + "00";

    @Test
    void replyIsParsed() {
        FineOffsetGatewayDiscoveryService.BroadcastReply reply = Objects
                .requireNonNull(FineOffsetGatewayDiscoveryService.parseBroadcastReply(HexUtils.hexToBytes(REPLY)));
        Assertions.assertThat(reply.ip()).isEqualTo("192.168.14.210");
        Assertions.assertThat(reply.port()).isEqualTo(45000);
        Assertions.assertThat(Utils.toHexString(reply.mac(), 6, ":")).isEqualTo("E8:DB:84:F2:B4:BB");
        Assertions.assertThat(reply.name()).isEqualTo("GW1100B-WIFIB4BB");
    }

    @Test
    void truncatedReplyIsCutAtTheEnd() {
        // the name length claims more bytes than were received
        byte[] truncated = HexUtils.hexToBytes(REPLY.substring(0, REPLY.length() - 12));
        FineOffsetGatewayDiscoveryService.BroadcastReply reply = Objects
                .requireNonNull(FineOffsetGatewayDiscoveryService.parseBroadcastReply(truncated));
        Assertions.assertThat(reply.name()).isEqualTo("GW1100B-WIF");
    }

    @Test
    void otherMessagesAreIgnored() {
        Assertions.assertThat(FineOffsetGatewayDiscoveryService.parseBroadcastReply(HexUtils.hexToBytes("FFFF12000E")))
                .isNull();
        Assertions.assertThat(FineOffsetGatewayDiscoveryService
                .parseBroadcastReply(HexUtils.hexToBytes(REPLY.replace("FFFF12", "FFFF27")))).isNull();
    }

    /** Records the withdrawn results instead of notifying an inbox. */
    private static class RecordingDiscoveryService extends FineOffsetGatewayDiscoveryService {
        final List<ThingUID> removed = new ArrayList<>();
        final List<DiscoveryResult> discovered = new ArrayList<>();

        RecordingDiscoveryService() {
            super(mock(TranslationProvider.class), mock(LocaleProvider.class), mock(HttpClientFactory.class));
        }

        @Override
        protected void thingRemoved(ThingUID thingUID) {
            removed.add(thingUID);
        }

        @Override
        protected void thingDiscovered(DiscoveryResult discoveryResult) {
            discovered.add(discoveryResult);
        }
    }

    private static final long TTL = 2700;

    private static SensorDevice sensor(SensorGatewayBinding binding) {
        return new SensorDevice(1, binding, binding.getBatteryStatus((byte) 0), 4);
    }

    @Test
    void onlyUnpairedSensorsAreWithdrawn() {
        ThingUID bridgeUID = new ThingUID(FineOffsetWeatherStationBindingConstants.THING_TYPE_GATEWAY, "gw");
        RecordingDiscoveryService service = new RecordingDiscoveryService();

        service.addSensors(bridgeUID,
                List.of(sensor(SensorGatewayBinding.WH51_CH1), sensor(SensorGatewayBinding.WH51_CH2)), TTL);
        // still paired sensors stay in the inbox on every read
        service.addSensors(bridgeUID,
                List.of(sensor(SensorGatewayBinding.WH51_CH1), sensor(SensorGatewayBinding.WH51_CH2)), TTL);
        Assertions.assertThat(service.removed).isEmpty();

        service.addSensors(bridgeUID, List.of(sensor(SensorGatewayBinding.WH51_CH1)), TTL);
        Assertions.assertThat(service.removed).containsExactly(
                new ThingUID(FineOffsetWeatherStationBindingConstants.THING_TYPE_SENSOR, bridgeUID, "WH51_CH2"));
    }

    @Test
    void sensorResultsExpireWhenNoLongerReported() {
        // the withdrawal only knows sensors reported since openHAB started; the TTL covers the others
        RecordingDiscoveryService service = new RecordingDiscoveryService();
        service.addSensors(new ThingUID(FineOffsetWeatherStationBindingConstants.THING_TYPE_GATEWAY, "gw"),
                List.of(sensor(SensorGatewayBinding.WH51_CH1)), TTL);
        Assertions.assertThat(service.discovered).extracting(DiscoveryResult::getTimeToLive).containsExactly(TTL);
    }

    @Test
    void userGivenSensorNameIsShownInTheLabel() {
        RecordingDiscoveryService service = new RecordingDiscoveryService();
        service.addSensors(new ThingUID(FineOffsetWeatherStationBindingConstants.THING_TYPE_GATEWAY, "gw"),
                List.of(sensor(SensorGatewayBinding.WH51_CH1).withName("Planter")), TTL);
        Assertions.assertThat(service.discovered).extracting(DiscoveryResult::getLabel)
                .allSatisfy(label -> Assertions.assertThat(label).startsWith("Planter ("));
    }
}
