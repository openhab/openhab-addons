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
package org.openhab.binding.xsense.internal.config;

import static org.junit.jupiter.api.Assertions.*;

import java.math.BigDecimal;
import java.util.Map;
import java.util.stream.Stream;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

/**
 * Tests for {@link XSenseBindingConfiguration}.
 *
 * @author Markus Michels - Initial contribution
 */
@NonNullByDefault
public class XSenseBindingConfigurationTest {

    static Stream<Arguments> refreshIntervals() {
        int defaultInterval = XSenseBindingConfiguration.DEFAULT_REFRESH_INTERVAL_SEC;
        return Stream.of(Arguments.of(null, defaultInterval), Arguments.of(Map.of(), defaultInterval),
                Arguments.of(Map.of("refreshInterval", new BigDecimal(120)), 120),
                Arguments.of(Map.of("refreshInterval", "600"), 600),
                Arguments.of(Map.of("refreshInterval", 5), XSenseBindingConfiguration.MIN_REFRESH_INTERVAL_SEC),
                Arguments.of(Map.of("refreshInterval", "not-a-number"), defaultInterval));
    }

    @ParameterizedTest
    @MethodSource("refreshIntervals")
    public void refreshIntervalIsReadFromTheConfiguration(@Nullable Map<String, Object> properties, int expected) {
        assertEquals(expected, XSenseBindingConfiguration.fromConfig(properties).refreshInterval);
    }
}
