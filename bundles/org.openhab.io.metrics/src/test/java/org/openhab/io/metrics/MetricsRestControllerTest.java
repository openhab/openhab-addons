/*
 * Copyright (c) 2010-2027 Contributors to the openHAB project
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
package org.openhab.io.metrics;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import java.util.Map;
import java.util.Set;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.openhab.core.io.monitor.MeterRegistryProvider;

import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.composite.CompositeMeterRegistry;

/**
 * Tests that {@link MetricsRestController} does not leave registries behind in the shared composite registry.
 *
 * @author Holger Friedrich - Initial contribution
 */
@NonNullByDefault
public class MetricsRestControllerTest {

    private final CompositeMeterRegistry composite = new CompositeMeterRegistry();
    private final MeterRegistryProvider provider = mock(MeterRegistryProvider.class);
    private final MetricsRestController controller = new MetricsRestController();

    @BeforeEach
    public void setUp() {
        when(provider.getOHMeterRegistry()).thenReturn(composite);
        controller.setMeterRegistryProvider(provider);
    }

    @AfterEach
    public void tearDown() {
        controller.deactivate();
        composite.close();
    }

    @ParameterizedTest
    @ValueSource(strings = { "influxMetricsEnabled", "jmxMetricsEnabled" })
    public void togglingExporterDoesNotLeakRegistries(String enabledKey) {
        controller.activate(Map.of());
        Set<MeterRegistry> initial = Set.copyOf(composite.getRegistries());
        assertEquals(1, initial.size());

        for (int i = 0; i < 2; i++) {
            controller.modified(Map.of(enabledKey, true));
            assertEquals(2, composite.getRegistries().size());

            controller.modified(Map.of(enabledKey, false));
            assertEquals(initial, composite.getRegistries());
        }
    }

    @Test
    public void deactivateRemovesAllRegistries() {
        controller.activate(Map.of("influxMetricsEnabled", true, "jmxMetricsEnabled", true));
        assertEquals(3, composite.getRegistries().size());

        controller.deactivate();

        assertTrue(composite.getRegistries().isEmpty());
    }

    @Test
    public void failedActivationRemovesAllRegistries() {
        Map<String, @Nullable Object> invalidConfig = Map.of("influxMetricsEnabled", true,
                "influxUpdateIntervalInSeconds", 0, "jmxMetricsEnabled", true);

        assertThrows(RuntimeException.class, () -> controller.activate(invalidConfig));

        assertTrue(composite.getRegistries().isEmpty());
    }
}
