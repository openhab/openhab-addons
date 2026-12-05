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
package org.openhab.persistence.influxdb.internal.influx2;

import static org.hamcrest.CoreMatchers.is;
import static org.hamcrest.MatcherAssert.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.io.IOException;
import java.time.Instant;
import java.util.List;

import org.eclipse.jdt.annotation.DefaultLocation;
import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.openhab.core.items.MetadataRegistry;
import org.openhab.persistence.influxdb.internal.FakeInfluxDBServer;
import org.openhab.persistence.influxdb.internal.InfluxDBConfiguration;
import org.openhab.persistence.influxdb.internal.InfluxDBMetadataService;
import org.openhab.persistence.influxdb.internal.InfluxDBRepository.WriteResult;
import org.openhab.persistence.influxdb.internal.InfluxPoint;

/**
 * Tests how {@link InfluxDB2RepositoryImpl} handles write results, in particular that a lost connection is retried
 * instead of being silently buffered by the client.
 *
 * @author Thomas Leber - Initial contribution
 */
@ExtendWith(MockitoExtension.class)
@NonNullByDefault({ DefaultLocation.RETURN_TYPE, DefaultLocation.PARAMETER })
public class InfluxDB2RepositoryImplTest {
    private static final Instant TIME = Instant.ofEpochMilli(1700000000000L);

    private static final List<InfluxPoint> POINTS = List
            .of(InfluxPoint.newBuilder("sampleItem").withTime(TIME).withValue("120,50,80").build());

    private @Mock InfluxDBConfiguration configuration;

    private InfluxDB2RepositoryImpl repository;
    private @Nullable FakeInfluxDBServer server;

    @BeforeEach
    public void before() {
        InfluxDBMetadataService metadataService = new InfluxDBMetadataService(mock(MetadataRegistry.class));
        repository = new InfluxDB2RepositoryImpl(configuration, metadataService);
    }

    @AfterEach
    public void after() {
        repository.disconnect();
        FakeInfluxDBServer currentServer = server;
        if (currentServer != null) {
            currentServer.close();
        }
    }

    private FakeInfluxDBServer connectToFakeServer() throws IOException {
        FakeInfluxDBServer currentServer = new FakeInfluxDBServer("/api/v2/write");
        server = currentServer;
        when(configuration.getUrl()).thenReturn(currentServer.getUrl());
        when(configuration.getToken()).thenReturn("token");
        when(configuration.getDatabaseName()).thenReturn("openhab");
        when(configuration.getRetentionPolicy()).thenReturn("autogen");
        assertThat(repository.connect(), is(true));
        return currentServer;
    }

    @Test
    public void successfulWrite() throws IOException {
        FakeInfluxDBServer currentServer = connectToFakeServer();
        assertThat(repository.write(POINTS), is(WriteResult.SUCCESS));
        assertThat(currentServer.getWriteBodies().isEmpty(), is(false));
    }

    @Test
    public void unreachableServerIsRetried() throws IOException {
        // The blocking write must throw on a lost connection so the points are re-queued, not buffered and dropped.
        connectToFakeServer().close();
        assertThat(repository.write(POINTS).outcome(), is(WriteResult.Outcome.RETRY));
    }

    @Test
    public void disconnectedRepositoryIsRetried() {
        assertThat(repository.write(POINTS).outcome(), is(WriteResult.Outcome.RETRY));
    }
}
