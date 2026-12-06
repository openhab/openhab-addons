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
package org.openhab.binding.fineoffsetweatherstation.internal.service;

import java.util.HashMap;
import java.util.Map;

import org.assertj.core.api.Assertions;
import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.junit.jupiter.api.Test;
import org.openhab.binding.fineoffsetweatherstation.internal.FineOffsetGatewayConfiguration;
import org.openhab.binding.fineoffsetweatherstation.internal.domain.SensorGatewayBinding;

/**
 * @author Christopher Smith - Initial contribution
 */
@NonNullByDefault
class EcowittHttpGatewayQueryServiceTest {

    private static final String WH51_PAGE = "[{\"type\":\"14\",\"id\":\"FBF08\",\"batt\":\"5\",\"signal\":\"4\",\"idst\":\"1\"}]";
    private static final String WH51_CH2_PAGE = "[{\"type\":\"15\",\"id\":\"FBF09\",\"batt\":\"5\",\"signal\":\"4\",\"idst\":\"1\"}]";

    @Test
    void failedUnadvertisedSecondPageEndsTheSensorList() {
        EcowittHttpGatewayQueryService service = service(
                Map.of("get_version", "{\"platform\":\"ecowitt\"}", "get_sensors_info?page=1", WH51_PAGE));
        Assertions.assertThat(service.getRegisteredSensors()).containsOnlyKeys(SensorGatewayBinding.WH51_CH1);
    }

    @Test
    void failedUnadvertisedPageThatWasReadBeforeFailsTheSensorList() {
        Map<String, String> responses = new HashMap<>(Map.of("get_version", "{\"platform\":\"ecowitt\"}",
                "get_sensors_info?page=1", WH51_PAGE, "get_sensors_info?page=2", WH51_CH2_PAGE));
        EcowittHttpGatewayQueryService service = service(responses);
        Assertions.assertThat(service.getRegisteredSensors()).containsOnlyKeys(SensorGatewayBinding.WH51_CH1,
                SensorGatewayBinding.WH51_CH2);

        responses.remove("get_sensors_info?page=2");
        // a page-1-only list would make the sensor on page 2 look unpaired
        Assertions.assertThat(service.getRegisteredSensors()).isNull();
    }

    @Test
    void failedAdvertisedPageFailsTheSensorList() {
        // a missing page that the gateway announced would make its sensors look unpaired
        EcowittHttpGatewayQueryService service = service(Map.of("get_version",
                "{\"platform\":\"ecowitt\",\"sensorid_page\":\"2\"}", "get_sensors_info?page=1", WH51_PAGE));
        Assertions.assertThat(service.getRegisteredSensors()).isNull();
    }

    private static EcowittHttpGatewayQueryService service(Map<String, String> responses) {
        return new EcowittHttpGatewayQueryService(new FineOffsetGatewayConfiguration(), null) {
            @Override
            @Nullable
            String get(String endpoint) {
                return responses.get(endpoint);
            }
        };
    }
}
