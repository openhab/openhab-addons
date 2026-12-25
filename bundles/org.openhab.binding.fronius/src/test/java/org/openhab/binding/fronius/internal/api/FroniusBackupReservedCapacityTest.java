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
package org.openhab.binding.fronius.internal.api;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeoutException;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jetty.http.HttpMethod;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.openhab.core.thing.firmware.types.SemverVersion;

/**
 * Tests the bounds of the backup reserved capacity setting of {@link FroniusBatteryControl}.
 *
 * @author Abd Alrahman Qaroot - Initial contribution
 */
@NonNullByDefault
public class FroniusBackupReservedCapacityTest {
    private static final String WRITE_SUCCESS = "{\"writeSuccess\":[\"HYB_BACKUP_RESERVED\"]}";

    private final FroniusConfigApiClient client = mock(FroniusConfigApiClient.class);
    private final FroniusBatteryControl control = new FroniusBatteryControl(client, SemverVersion.fromString("1.43.7"),
            "http", "inverter", "user", "password");

    @BeforeEach
    public void setUp() throws Exception {
        when(client.executeRequest(any(), eq(HttpMethod.POST), any(), any())).thenReturn(WRITE_SUCCESS);
    }

    private void givenBatteriesResponse(String response) throws Exception {
        when(client.executeRequest(any(), eq(HttpMethod.GET), any(), isNull())).thenReturn(response);
    }

    private static String batteriesResponseWithBounds(int lower, int upper) {
        return """
                {"HYB_BACKUP_RESERVED":10,
                 "_HYB_BACKUP_RESERVED_meta":{"validators":{"default":{"ranges":{"default_range":
                 {"lowerBound":%d,"upperBound":%d}}}}}}
                """.formatted(lower, upper);
    }

    private void assertWritten(int percent) throws Exception {
        assertDoesNotThrow(() -> control.setBackupReservedCapacity(percent));
        verify(client).executeRequest(any(), eq(HttpMethod.POST), any(),
                eq("{\"HYB_BACKUP_RESERVED\":" + percent + "}"));
    }

    private void assertRejected(int percent) throws Exception {
        assertRejected(percent, 0);
    }

    private void assertRejected(int percent, int previousWrites) throws Exception {
        assertThrows(IllegalArgumentException.class, () -> control.setBackupReservedCapacity(percent));
        verify(client, times(previousWrites)).executeRequest(any(), eq(HttpMethod.POST), any(), any());
    }

    @ParameterizedTest
    @ValueSource(ints = { 5, 100 })
    public void acceptsBoundsPublishedByTheInverter(int percent) throws Exception {
        givenBatteriesResponse(batteriesResponseWithBounds(5, 100));
        assertWritten(percent);
    }

    @ParameterizedTest
    @ValueSource(ints = { 7, 96 })
    public void rejectsValuesOutsideBoundsPublishedByTheInverter(int percent) throws Exception {
        givenBatteriesResponse(batteriesResponseWithBounds(8, 95));
        assertRejected(percent);
    }

    @ParameterizedTest
    @ValueSource(strings = { "{}", "{\"_HYB_BACKUP_RESERVED_meta\":{\"validators\":{}}}",
            "{\"_HYB_BACKUP_RESERVED_meta\":\"unexpected\"}", "" })
    public void acceptsDefaultBoundsWithoutUsableMetadata(String response) throws Exception {
        givenBatteriesResponse(response);
        assertWritten(5);
        assertWritten(100);
    }

    @ParameterizedTest
    @ValueSource(ints = { 4, 101 })
    public void rejectsValuesOutsideDefaultBounds(int percent) throws Exception {
        givenBatteriesResponse("{}");
        assertRejected(percent);
    }

    private static List<String> invalidBounds() {
        return List.of(batteriesResponseWithBounds(95, 8), batteriesResponseWithBounds(-1, 100),
                batteriesResponseWithBounds(5, 101));
    }

    @ParameterizedTest
    @MethodSource("invalidBounds")
    public void acceptsDefaultBoundsWhenPublishedBoundsAreInvalid(String response) throws Exception {
        List<FroniusBatteryControl.CapacityBounds> notified = new ArrayList<>();
        control.setBackupReservedCapacityBoundsListener(notified::add);
        givenBatteriesResponse(response);
        assertWritten(5);
        assertWritten(100);
        assertRejected(4, 2);
        assertEquals(List.of(), notified);
    }

    @ParameterizedTest
    @MethodSource("invalidBounds")
    public void keepsBoundsAfterInvalidBoundsInALaterRead(String response) throws Exception {
        keepsBoundsAfterAnUnusableLaterRead(response);
    }

    private void verifyReads(int count) throws Exception {
        verify(client, times(count)).executeRequest(any(), eq(HttpMethod.GET), any(), isNull());
    }

    private void givenBatteriesReadFailure(Exception exception) throws Exception {
        when(client.executeRequest(any(), eq(HttpMethod.GET), any(), isNull())).thenThrow(exception);
    }

    @Test
    public void writesWithinDefaultBoundsWhenTheReadFails() throws Exception {
        givenBatteriesReadFailure(new FroniusCommunicationException("Unable to connect", new TimeoutException()));
        assertWritten(5);
        assertRejected(101, 1);
    }

    @Test
    public void reusesBoundsOfTheBatterySettingsRead() throws Exception {
        givenBatteriesResponse(batteriesResponseWithBounds(8, 95));
        assertThrows(FroniusCommunicationException.class, control::getBatterySettings);
        assertThrows(IllegalArgumentException.class, () -> control.setBackupReservedCapacity(96));
        assertWritten(95);
        verifyReads(1);
    }

    @Test
    public void reusesBoundsReadBySetter() throws Exception {
        givenBatteriesResponse(batteriesResponseWithBounds(8, 95));
        assertWritten(8);
        assertWritten(95);
        verifyReads(1);
    }

    @ParameterizedTest
    @ValueSource(strings = { "{}", "not json",
            "{\"_HYB_BACKUP_RESERVED_meta\":{\"validators\":{\"default\":{\"ranges\":{\"default_range\":{\"lowerBound\":1}}}}}}" })
    public void keepsBoundsAfterAnUnusableLaterRead(String response) throws Exception {
        givenBatteriesResponse(batteriesResponseWithBounds(8, 95));
        assertThrows(FroniusCommunicationException.class, control::getBatterySettings);
        givenBatteriesResponse(response);
        assertThrows(FroniusCommunicationException.class, control::getBatterySettings);
        assertThrows(IllegalArgumentException.class, () -> control.setBackupReservedCapacity(96));
        verifyReads(2);
    }

    @Test
    public void keepsBoundsAfterAFailedLaterRead() throws Exception {
        givenBatteriesResponse(batteriesResponseWithBounds(8, 95));
        assertThrows(FroniusCommunicationException.class, control::getBatterySettings);
        givenBatteriesReadFailure(new FroniusCommunicationException("Unable to connect"));
        assertThrows(FroniusCommunicationException.class, control::getBatterySettings);
        assertThrows(IllegalArgumentException.class, () -> control.setBackupReservedCapacity(96));
    }

    @Test
    public void notifiesListenerOfTheBoundsRead() throws Exception {
        List<FroniusBatteryControl.CapacityBounds> notified = new ArrayList<>();
        control.setBackupReservedCapacityBoundsListener(notified::add);
        givenBatteriesResponse(batteriesResponseWithBounds(8, 95));
        assertWritten(8);
        assertEquals(List.of(new FroniusBatteryControl.CapacityBounds(8, 95)), notified);
    }

    @Test
    public void passesOnAuthorizationErrors() throws Exception {
        givenBatteriesReadFailure(new FroniusUnauthorizedException("401"));
        assertThrows(FroniusUnauthorizedException.class, () -> control.setBackupReservedCapacity(50));
        verify(client, never()).executeRequest(any(), eq(HttpMethod.POST), any(), any());
    }

    @Test
    public void passesOnInterruptionAndKeepsTheInterruptFlag() throws Exception {
        when(client.executeRequest(any(), eq(HttpMethod.GET), any(), isNull())).thenAnswer(invocation -> {
            Thread.currentThread().interrupt();
            throw new FroniusCommunicationException("Interrupted", new InterruptedException());
        });
        try {
            assertThrows(FroniusCommunicationException.class, () -> control.setBackupReservedCapacity(50));
            assertTrue(Thread.currentThread().isInterrupted());
        } finally {
            Thread.interrupted();
        }
        verify(client, never()).executeRequest(any(), eq(HttpMethod.POST), any(), any());
    }
}
