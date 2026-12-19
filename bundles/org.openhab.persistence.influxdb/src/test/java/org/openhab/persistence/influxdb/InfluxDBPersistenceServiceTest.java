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
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.stream.IntStream;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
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
 * @author Thomas Leber - Tests for batches and overload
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
    @Timeout(10)
    public void deactivateWaitsForRunningCommit() throws Exception {
        CountDownLatch writing = new CountDownLatch(1);
        CountDownLatch finishWrite = new CountDownLatch(1);
        when(influxDBRepositoryMock.write(any())).thenAnswer(invocation -> {
            writing.countDown();
            finishWrite.await();
            return WriteResult.retryAfter("overloaded", Duration.ofMinutes(1));
        }).thenReturn(WriteResult.SUCCESS);
        InfluxDBPersistenceService instance = getServiceWithManualCommit();
        storeNumbers(instance, 1);

        Thread commit = new Thread(instance::commit);
        Thread deactivate = new Thread(instance::deactivate);
        try {
            commit.start();
            assertTrue(writing.await(5, TimeUnit.SECONDS));
            deactivate.start();
            while (deactivate.isAlive() && deactivate.getState() != Thread.State.WAITING) {
                Thread.onSpinWait();
            }
            verify(influxDBRepositoryMock, never()).disconnect();
        } finally {
            finishWrite.countDown();
        }
        commit.join();
        deactivate.join();

        // the last commit writes the point that the running one put back
        InOrder inOrder = inOrder(influxDBRepositoryMock);
        inOrder.verify(influxDBRepositoryMock, times(2)).write(argThat(points -> points.size() == 1));
        inOrder.verify(influxDBRepositoryMock).disconnect();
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
    public void failedBatchIsRetriedFirst() throws UnexpectedConditionException {
        int batchSize = InfluxDBPersistenceService.MAX_BATCH_SIZE;
        int total = 2 * batchSize + 500;
        InfluxDBPersistenceService instance = getServiceWithManualCommit();
        List<List<InfluxPoint>> batches = captureWrites(WriteResult.SUCCESS, WriteResult.retry("connection refused"));
        storeNumbers(instance, total);

        instance.commit();
        assertThat(batches.stream().map(List::size).toList(), is(List.of(batchSize, batchSize)));
        verify(influxDBRepositoryMock).disconnect();

        instance.commit();
        assertThat(batches.stream().map(List::size).toList(), is(List.of(batchSize, batchSize, batchSize, 500)));
        // without the failed second batch every point is written once and in order
        batches.remove(1);
        assertThat(itemNames(batches), is(numberNames(0, total)));
    }

    @Test
    public void tooLargeBatchIsSplitAndOnlyTooLargePointIsDropped() throws UnexpectedConditionException {
        InfluxDBPersistenceService instance = getServiceWithManualCommit();
        List<List<InfluxPoint>> written = new ArrayList<>();
        when(influxDBRepositoryMock.write(any())).thenAnswer(invocation -> {
            List<InfluxPoint> points = invocation.getArgument(0);
            if (itemNames(List.of(points)).contains("number700")) {
                return WriteResult.tooLarge("Request Entity Too Large");
            }
            written.add(points);
            return WriteResult.SUCCESS;
        });
        storeNumbers(instance, 1500);

        instance.commit();

        List<String> expected = new ArrayList<>(numberNames(0, 1500));
        expected.remove("number700");
        assertThat(itemNames(written), is(expected));
        verify(influxDBRepositoryMock, never()).disconnect();
    }

    @Test
    public void overloadedServerDelaysNextWriteAndKeepsConnection() throws UnexpectedConditionException {
        InfluxDBPersistenceService instance = getServiceWithManualCommit();
        List<List<InfluxPoint>> batches = captureWrites(
                WriteResult.retryAfter("too many requests", Duration.ofHours(1)));
        storeNumbers(instance, 1);

        instance.commit();
        instance.commit();
        assertThat(batches.size(), is(1));
        verify(influxDBRepositoryMock, never()).disconnect();

        // the last write on shutdown does not wait
        instance.deactivate();
        assertThat(batches.size(), is(2));
    }

    /**
     * Let the repository return the given results, then only successes.
     *
     * @return the batches passed to the repository
     */
    private List<List<InfluxPoint>> captureWrites(WriteResult... results) {
        List<List<InfluxPoint>> batches = new ArrayList<>();
        Iterator<WriteResult> iterator = List.of(results).iterator();
        when(influxDBRepositoryMock.write(any())).thenAnswer(invocation -> {
            batches.add(invocation.getArgument(0));
            return iterator.hasNext() ? iterator.next() : WriteResult.SUCCESS;
        });
        return batches;
    }

    private static void storeNumbers(InfluxDBPersistenceService instance, int count)
            throws UnexpectedConditionException {
        for (int i = 0; i < count; i++) {
            instance.store(ItemTestHelper.createNumberItem("number" + i, i));
        }
    }

    private static List<String> numberNames(int start, int end) {
        return IntStream.range(start, end).mapToObj(i -> "number" + i).toList();
    }

    private static List<String> itemNames(List<List<InfluxPoint>> batches) {
        return batches.stream().flatMap(List::stream).map(point -> String.valueOf(point.getTags().get("item")))
                .toList();
    }

    private InfluxDBPersistenceService getService(Map<String, Object> config) {
        return new InfluxDBPersistenceService(mock(ItemRegistry.class), influxDBMetadataService, config) {
            @Override
            protected InfluxDBRepository createInfluxDBRepository() {
                return influxDBRepositoryMock;
            }
        };
    }

    /**
     * Get a connected service without the store job, the test calls {@link InfluxDBPersistenceService#commit()}.
     */
    private InfluxDBPersistenceService getServiceWithManualCommit() {
        when(influxDBRepositoryMock.isConnected()).thenReturn(true);
        return new InfluxDBPersistenceService(mock(ItemRegistry.class), influxDBMetadataService,
                VALID_V2_CONFIGURATION) {
            @Override
            protected InfluxDBRepository createInfluxDBRepository() {
                return influxDBRepositoryMock;
            }

            @Override
            protected ScheduledFuture<?> scheduleStoreJob() {
                return mock(ScheduledFuture.class);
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
