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
package org.openhab.persistence.influxdb;

import static org.hamcrest.CoreMatchers.is;
import static org.hamcrest.MatcherAssert.assertThat;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;
import static org.openhab.persistence.influxdb.internal.InfluxDBConfiguration.DATABASE_PARAM;
import static org.openhab.persistence.influxdb.internal.InfluxDBConfiguration.PASSWORD_PARAM;
import static org.openhab.persistence.influxdb.internal.InfluxDBConfiguration.RETENTION_POLICY_PARAM;
import static org.openhab.persistence.influxdb.internal.InfluxDBConfiguration.TOKEN_PARAM;
import static org.openhab.persistence.influxdb.internal.InfluxDBConfiguration.URL_PARAM;
import static org.openhab.persistence.influxdb.internal.InfluxDBConfiguration.USER_PARAM;
import static org.openhab.persistence.influxdb.internal.InfluxDBConfiguration.VERSION_PARAM;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.stream.Stream;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.openhab.core.items.Item;
import org.openhab.core.items.ItemRegistry;
import org.openhab.core.items.MetadataRegistry;
import org.openhab.core.persistence.FilterCriteria;
import org.openhab.core.types.State;
import org.openhab.persistence.influxdb.internal.InfluxDBMetadataService;
import org.openhab.persistence.influxdb.internal.InfluxDBRepository;
import org.openhab.persistence.influxdb.internal.InfluxDBRepository.WriteResult;
import org.openhab.persistence.influxdb.internal.InfluxDBVersion;
import org.openhab.persistence.influxdb.internal.InfluxPoint;
import org.openhab.persistence.influxdb.internal.ItemTestHelper;
import org.openhab.persistence.influxdb.internal.UnexpectedConditionException;

/**
 * @author Joan Pujol Espinar - Initial contribution
 * @author Eugen Freiter - Tests for retried and rejected writes
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
@NonNullByDefault
public class InfluxDBPersistenceServiceTest {
    private static final Map<String, Object> VALID_V1_CONFIGURATION = Map.of( //
            URL_PARAM, "http://localhost:8086", //
            VERSION_PARAM, InfluxDBVersion.V1.name(), //
            USER_PARAM, "user", PASSWORD_PARAM, "password", //
            DATABASE_PARAM, "openhab", //
            RETENTION_POLICY_PARAM, "default");

    private static final Map<String, Object> VALID_V2_CONFIGURATION = Map.of( //
            URL_PARAM, "http://localhost:8086", //
            VERSION_PARAM, InfluxDBVersion.V2.name(), //
            TOKEN_PARAM, "sampletoken", //
            DATABASE_PARAM, "openhab", //
            RETENTION_POLICY_PARAM, "default");

    private static final Map<String, Object> INVALID_V1_CONFIGURATION = Map.of(//
            URL_PARAM, "http://localhost:8086", //
            VERSION_PARAM, InfluxDBVersion.V1.name(), //
            USER_PARAM, "user", //
            DATABASE_PARAM, "openhab", //
            RETENTION_POLICY_PARAM, "default");

    private static final Map<String, Object> INVALID_V2_CONFIGURATION = Map.of( //
            URL_PARAM, "http://localhost:8086", //
            VERSION_PARAM, InfluxDBVersion.V2.name(), //
            DATABASE_PARAM, "openhab", //
            RETENTION_POLICY_PARAM, "default");

    private static final Map<String, Object> VALID_V3_CONFIGURATION = Map.of( //
            URL_PARAM, "http://localhost:8181", //
            VERSION_PARAM, InfluxDBVersion.V3.name(), //
            TOKEN_PARAM, "sampletoken", //
            DATABASE_PARAM, "openhab", //
            RETENTION_POLICY_PARAM, "default");

    private static final Map<String, Object> INVALID_V3_CONFIGURATION = Map.of( //
            URL_PARAM, "http://localhost:8181", //
            VERSION_PARAM, InfluxDBVersion.V3.name(), //
            DATABASE_PARAM, "openhab", //
            RETENTION_POLICY_PARAM, "default");

    private static final Map<String, Object> VALID_V3_CONFIGURATION_WITHOUT_RETENTION_POLICY = Map.of( //
            URL_PARAM, "http://localhost:8181", //
            VERSION_PARAM, InfluxDBVersion.V3.name(), //
            TOKEN_PARAM, "sampletoken", //
            DATABASE_PARAM, "openhab", //
            RETENTION_POLICY_PARAM, "");

    private @Mock @NonNullByDefault({}) InfluxDBRepository influxDBRepositoryMock;

    private final InfluxDBMetadataService influxDBMetadataService = new InfluxDBMetadataService(
            mock(MetadataRegistry.class));

    @BeforeEach
    public void before() {
        when(influxDBRepositoryMock.write(any())).thenReturn(WriteResult.SUCCESS);
    }

    @Test
    public void activateWithValidV1ConfigShouldConnectRepository() {
        getService(VALID_V1_CONFIGURATION);
        verify(influxDBRepositoryMock).connect();
    }

    @Test
    public void activateWithValidV2ConfigShouldConnectRepository() {
        getService(VALID_V2_CONFIGURATION);
        verify(influxDBRepositoryMock).connect();
    }

    @Test
    public void activateWithValidV3ConfigShouldConnectRepository() {
        getService(VALID_V3_CONFIGURATION);
        verify(influxDBRepositoryMock).connect();
    }

    @Test
    public void activateWithValidV3ConfigWithoutRetentionPolicyShouldConnectRepository() {
        // InfluxDB 3 databases have no retention-policy concept, so an explicitly empty value must still be valid.
        getService(VALID_V3_CONFIGURATION_WITHOUT_RETENTION_POLICY);
        verify(influxDBRepositoryMock).connect();
    }

    @Test
    public void activateWithInvalidV1ConfigShouldNotConnectRepository() {
        getService(INVALID_V1_CONFIGURATION);
        verify(influxDBRepositoryMock, never()).connect();
    }

    @Test
    public void activateWithInvalidV2ShouldNotConnectRepository() {
        getService(INVALID_V2_CONFIGURATION);
        verify(influxDBRepositoryMock, never()).connect();
    }

    @Test
    public void activateWithInvalidV3ShouldNotConnectRepository() {
        getService(INVALID_V3_CONFIGURATION);
        verify(influxDBRepositoryMock, never()).connect();
    }

    @Test
    public void serviceWithInvalidConfigRejectsAllOperations() {
        InfluxDBPersistenceService instance = getService(INVALID_V2_CONFIGURATION);
        FilterCriteria filter = new FilterCriteria().setItemName("number");

        instance.store(ItemTestHelper.createNumberItem("number", 5));

        assertFalse(instance.query(filter).iterator().hasNext());
        assertFalse(instance.remove(filter));
        assertTrue(instance.getItemInfo().isEmpty());
        instance.deactivate();
        verifyNoInteractions(influxDBRepositoryMock);
    }

    @Test
    public void deactivateShouldDisconnectRepository() {
        InfluxDBPersistenceService instance = getService(VALID_V2_CONFIGURATION);
        instance.deactivate();
        verify(influxDBRepositoryMock).disconnect();
    }

    @Test
    public void storeItemWithConnectedRepository() throws UnexpectedConditionException {
        InfluxDBPersistenceService instance = getService(VALID_V2_CONFIGURATION);
        when(influxDBRepositoryMock.isConnected()).thenReturn(true);
        instance.store(ItemTestHelper.createNumberItem("number", 5));
        verify(influxDBRepositoryMock, timeout(5000)).write(any());
    }

    @Test
    public void storeItemWithDisconnectedRepositoryIsIgnored() throws UnexpectedConditionException {
        InfluxDBPersistenceService instance = getService(VALID_V2_CONFIGURATION);
        when(influxDBRepositoryMock.isConnected()).thenReturn(false);
        instance.store(ItemTestHelper.createNumberItem("number", 5));
        verify(influxDBRepositoryMock, never()).write(any());
    }

    @Test
    @SuppressWarnings("unchecked")
    public void failedWriteIsRetried() throws UnexpectedConditionException {
        InfluxDBPersistenceService instance = getService(VALID_V2_CONFIGURATION);
        when(influxDBRepositoryMock.isConnected()).thenReturn(true);
        when(influxDBRepositoryMock.write(any())).thenReturn(WriteResult.retry("connection refused"),
                WriteResult.SUCCESS);

        instance.store(ItemTestHelper.createNumberItem("number", 5));

        ArgumentCaptor<List<InfluxPoint>> captor = ArgumentCaptor.forClass(List.class);
        verify(influxDBRepositoryMock, timeout(10000).times(2)).write(captor.capture());
        assertThat(captor.getAllValues().get(1).size(), is(1));
        assertThat(captor.getAllValues().get(1).get(0), is(captor.getAllValues().get(0).get(0)));
        verify(influxDBRepositoryMock).disconnect();
        instance.deactivate();
    }

    @Test
    @SuppressWarnings("unchecked")
    public void rejectedWriteIsNotRetried() throws UnexpectedConditionException {
        InfluxDBPersistenceService instance = getService(VALID_V2_CONFIGURATION);
        when(influxDBRepositoryMock.isConnected()).thenReturn(true);
        when(influxDBRepositoryMock.write(any())).thenReturn(WriteResult.rejected("field type conflict"),
                WriteResult.SUCCESS);

        instance.store(ItemTestHelper.createNumberItem("rejected", 5));
        verify(influxDBRepositoryMock, timeout(10000)).write(any());
        instance.store(ItemTestHelper.createNumberItem("accepted", 6));

        ArgumentCaptor<List<InfluxPoint>> captor = ArgumentCaptor.forClass(List.class);
        verify(influxDBRepositoryMock, timeout(10000).times(2)).write(captor.capture());
        List<InfluxPoint> secondBatch = captor.getAllValues().get(1);
        assertThat(secondBatch.size(), is(1));
        assertThat(secondBatch.get(0).getTags().get("item"), is("accepted"));
        verify(influxDBRepositoryMock, never()).disconnect();
        instance.deactivate();
    }

    @Test
    @SuppressWarnings("unchecked")
    public void backlogIsWrittenInBatchesAndOnlyFailedBatchIsRetried() throws UnexpectedConditionException {
        int batchSize = InfluxDBPersistenceService.MAX_BATCH_SIZE;
        int total = 2 * batchSize + 500;
        InfluxDBPersistenceService instance = getService(VALID_V2_CONFIGURATION);
        when(influxDBRepositoryMock.write(any())).thenReturn(WriteResult.SUCCESS,
                WriteResult.retry("connection refused"), WriteResult.SUCCESS);

        // not connected yet, so the points pile up in the queue
        for (int i = 0; i < total; i++) {
            instance.store(ItemTestHelper.createNumberItem("number" + i, i));
        }
        when(influxDBRepositoryMock.isConnected()).thenReturn(true);

        ArgumentCaptor<List<InfluxPoint>> captor = ArgumentCaptor.forClass(List.class);
        verify(influxDBRepositoryMock, timeout(15000).times(4)).write(captor.capture());
        List<List<InfluxPoint>> batches = captor.getAllValues();
        assertThat(batches.stream().map(List::size).toList(), is(List.of(batchSize, batchSize, batchSize, 500)));
        // the second batch failed, the others contain every point exactly once
        List<String> written = Stream.of(batches.get(0), batches.get(2), batches.get(3)).flatMap(List::stream)
                .map(point -> String.valueOf(point.getTags().get("item"))).toList();
        assertThat(written.size(), is(total));
        assertThat(Set.copyOf(written).size(), is(total));
        verify(influxDBRepositoryMock).disconnect();
        instance.deactivate();
    }

    @Test
    public void overloadedServerDelaysNextWriteAndKeepsConnection() throws UnexpectedConditionException {
        InfluxDBPersistenceService instance = getService(VALID_V2_CONFIGURATION);
        when(influxDBRepositoryMock.isConnected()).thenReturn(true);
        when(influxDBRepositoryMock.write(any()))
                .thenReturn(WriteResult.retryAfter("too many requests", Duration.ofMinutes(1)), WriteResult.SUCCESS);

        instance.store(ItemTestHelper.createNumberItem("number", 5));

        verify(influxDBRepositoryMock, timeout(10000)).write(any());
        verify(influxDBRepositoryMock, after(4000)).write(any());
        verify(influxDBRepositoryMock, never()).disconnect();
        // the last write on shutdown does not wait
        instance.deactivate();
        verify(influxDBRepositoryMock, times(2)).write(any());
    }

    @Test
    @SuppressWarnings("unchecked")
    public void queueIsLimited() throws UnexpectedConditionException {
        int batches = InfluxDBPersistenceService.MAX_QUEUE_SIZE / InfluxDBPersistenceService.MAX_BATCH_SIZE;
        InfluxDBPersistenceService instance = getService(VALID_V2_CONFIGURATION);
        when(influxDBRepositoryMock.write(any())).thenReturn(WriteResult.retry("unauthorized"), WriteResult.SUCCESS);

        // not connected yet, so the points pile up in the queue
        Item item = ItemTestHelper.createNumberItem("number", 5);
        for (int i = 0; i < InfluxDBPersistenceService.MAX_QUEUE_SIZE + 10; i++) {
            instance.store(item);
        }
        when(influxDBRepositoryMock.isConnected()).thenReturn(true);

        ArgumentCaptor<List<InfluxPoint>> captor = ArgumentCaptor.forClass(List.class);
        verify(influxDBRepositoryMock, timeout(15000).times(1 + batches)).write(captor.capture());
        int written = captor.getAllValues().stream().skip(1).mapToInt(List::size).sum();
        assertThat(written, is(InfluxDBPersistenceService.MAX_QUEUE_SIZE));
        instance.deactivate();
    }

    private InfluxDBPersistenceService getService(Map<String, Object> config) {
        return new InfluxDBPersistenceService(mock(ItemRegistry.class), influxDBMetadataService, config) {
            @Override
            protected InfluxDBRepository createInfluxDBRepository() {
                return influxDBRepositoryMock;
            }

            @Override
            CompletableFuture<@Nullable InfluxPoint> convert(Item item, State state, Instant timeStamp,
                    @Nullable String storeAlias) {
                // wait for the conversion, so the point is queued when store() returns
                return CompletableFuture.completedFuture(super.convert(item, state, timeStamp, storeAlias).join());
            }
        };
    }
}
