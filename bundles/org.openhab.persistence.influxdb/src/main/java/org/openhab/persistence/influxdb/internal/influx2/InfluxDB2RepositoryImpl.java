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

import static org.openhab.persistence.influxdb.internal.InfluxDBConstants.*;

import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZonedDateTime;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.stream.Stream;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.influxdb.InfluxDBIOException;
import org.openhab.core.persistence.FilterCriteria;
import org.openhab.persistence.influxdb.internal.FilterCriteriaQueryCreator;
import org.openhab.persistence.influxdb.internal.InfluxDBConfiguration;
import org.openhab.persistence.influxdb.internal.InfluxDBConstants;
import org.openhab.persistence.influxdb.internal.InfluxDBMetadataService;
import org.openhab.persistence.influxdb.internal.InfluxDBRepository;
import org.openhab.persistence.influxdb.internal.InfluxPoint;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.influxdb.client.InfluxDBClient;
import com.influxdb.client.InfluxDBClientFactory;
import com.influxdb.client.InfluxDBClientOptions;
import com.influxdb.client.domain.Ready;
import com.influxdb.client.domain.WritePrecision;
import com.influxdb.client.write.Point;
import com.influxdb.exceptions.InfluxException;
import com.influxdb.query.FluxTable;

/**
 * Implementation of {@link InfluxDBRepository} for InfluxDB 2.0
 *
 * @author Joan Pujol Espinar - Initial contribution
 */
@NonNullByDefault
public class InfluxDB2RepositoryImpl implements InfluxDBRepository {
    // Wait time if the server is overloaded (429/503), unless it sends a Retry-After header
    private static final Duration DEFAULT_RETRY_AFTER = Duration.ofSeconds(30);
    private static final Duration MAX_RETRY_AFTER = Duration.ofMinutes(5);

    private final Logger logger = LoggerFactory.getLogger(InfluxDB2RepositoryImpl.class);
    private final InfluxDBConfiguration configuration;
    private final InfluxDBMetadataService influxDBMetadataService;
    private final FilterCriteriaQueryCreator queryCreator;

    private volatile @Nullable InfluxDBClient client;

    public InfluxDB2RepositoryImpl(InfluxDBConfiguration configuration,
            InfluxDBMetadataService influxDBMetadataService) {
        this.configuration = configuration;
        this.influxDBMetadataService = influxDBMetadataService;
        this.queryCreator = new InfluxDB2FilterCriteriaQueryCreatorImpl(configuration, influxDBMetadataService);
    }

    @Override
    public boolean isConnected() {
        // No active ping here: it ran before every commit. A lost connection is detected by the failing write, which
        // disconnects and triggers a reconnect, like the v1 and v3 repositories.
        return client != null;
    }

    @Override
    public boolean connect() {
        InfluxDBClientOptions.Builder optionsBuilder = InfluxDBClientOptions.builder().url(configuration.getUrl())
                .org(configuration.getDatabaseName()).bucket(configuration.getRetentionPolicy());
        char[] token = configuration.getToken().toCharArray();
        if (token.length > 0) {
            optionsBuilder.authenticateToken(token);
        } else {
            optionsBuilder.authenticate(configuration.getUser(), configuration.getPassword().toCharArray());
        }
        InfluxDBClientOptions clientOptions = optionsBuilder.build();

        final InfluxDBClient createdClient = InfluxDBClientFactory.create(clientOptions);
        if (!isReady(createdClient)) {
            createdClient.close();
            return false;
        }
        // Commits and queries can reconnect at the same time, the first one wins. The check above is not locked, it
        // can take until the network timeout.
        synchronized (this) {
            if (client == null) {
                client = createdClient;
                return true;
            }
        }
        createdClient.close();
        return true;
    }

    @Override
    public void disconnect() {
        final InfluxDBClient currentClient;
        synchronized (this) {
            currentClient = client;
            client = null;
        }
        if (currentClient != null) {
            currentClient.close();
        }
    }

    @Override
    public boolean checkConnectionStatus() {
        final InfluxDBClient currentClient = client;
        if (currentClient != null) {
            return isReady(currentClient);
        } else {
            logger.warn("checkConnection: database is not connected");
            return false;
        }
    }

    private boolean isReady(InfluxDBClient client) {
        boolean isUp = false;
        Ready ready = client.ready();
        if (ready != null) {
            isUp = ready.getStatus() == Ready.StatusEnum.READY;
        } else {
            logger.debug(
                    "Failure resolving database readiness. Falling back to ping check. This is normal when using InfluxDB Cloud Serverless.");
            isUp = client.ping();
        }

        if (isUp) {
            logger.debug("database status is OK");
        } else {
            logger.warn("database not ready");
        }
        return isUp;
    }

    @Override
    public WriteResult write(List<InfluxPoint> influxPoints) {
        final InfluxDBClient currentClient = client;
        if (currentClient == null) {
            return WriteResult.retry("database is not connected");
        }
        // The blocking write sends the batch synchronously, so a lost connection throws here instead of silently
        // buffering the points. The outcome is classified below: a content error (400/422) rejects the batch,
        // everything else is retried so the points are re-queued, like the v1 and v3 repositories.
        try {
            List<Point> clientPoints = influxPoints.stream().map(this::convertPointToClientFormat)
                    .filter(Optional::isPresent).map(Optional::get).toList();
            currentClient.getWriteApiBlocking().writePoints(clientPoints);
        } catch (InfluxException e) {
            logger.debug("Writing to database failed", e);
            String message = String.valueOf(e.getMessage());
            if (e.status() == 429 || e.status() == 503) {
                return WriteResult.retryAfter(message, getRetryAfter(e));
            }
            // InfluxDB 2 answers malformed line protocol with 400, and field type conflicts and points outside the
            // retention period with 422. Other statuses (authentication, missing bucket, limits) can be fixed on
            // the server, so the points are kept.
            return e.status() == 400 || e.status() == 422 ? WriteResult.rejected(message) : WriteResult.retry(message);
        } catch (InfluxDBIOException e) {
            logger.debug("Writing to database failed", e);
            return WriteResult.retry(String.valueOf(e.getMessage()));
        }
        return WriteResult.SUCCESS;
    }

    private Duration getRetryAfter(InfluxException e) {
        for (Map.Entry<String, String> header : e.headers().entrySet()) {
            if ("Retry-After".equalsIgnoreCase(header.getKey())) {
                try {
                    long seconds = Long.parseLong(header.getValue().trim());
                    return Duration.ofSeconds(Math.clamp(seconds, 0, MAX_RETRY_AFTER.toSeconds()));
                } catch (NumberFormatException ex) {
                    logger.debug("Unsupported Retry-After header '{}'", header.getValue());
                }
            }
        }
        return DEFAULT_RETRY_AFTER;
    }

    @Override
    public boolean remove(FilterCriteria filter) {
        final InfluxDBClient currentClient = client;
        if (currentClient == null) {
            return false;
        }

        if (filter.getState() != null) {
            logger.warn("Deleting by value is not supported in InfluxDB v2.");
            return false;
        }
        OffsetDateTime start = Objects.requireNonNullElse(filter.getBeginDate(), ZonedDateTime.now().minusYears(100))
                .toOffsetDateTime();
        OffsetDateTime stop = Objects.requireNonNullElse(filter.getEndDate(), ZonedDateTime.now().plusYears(100))
                .toOffsetDateTime();

        // create predicate
        String predicate = "";
        String itemName = filter.getItemName();
        if (itemName != null) {
            String name = influxDBMetadataService.getMeasurementNameOrDefault(itemName);
            String measurementName = configuration.isReplaceUnderscore() ? name.replace('_', '.') : name;
            predicate = "(_measurement=\"" + measurementName + "\")";
        }

        try {
            currentClient.getDeleteApi().delete(start, stop, predicate, configuration.getRetentionPolicy(),
                    configuration.getDatabaseName());
        } catch (InfluxException | InfluxDBIOException e) {
            logger.debug("Deleting from database failed", e);
            return false;
        }

        return true;
    }

    private Optional<Point> convertPointToClientFormat(InfluxPoint point) {
        Point clientPoint = Point.measurement(point.getMeasurementName()).time(point.getTime(), WritePrecision.MS);
        @Nullable
        Object value = point.getValue();
        if (value instanceof String string) {
            clientPoint.addField(FIELD_VALUE_NAME, string);
        } else if (value instanceof Number number) {
            clientPoint.addField(FIELD_VALUE_NAME, number);
        } else if (value instanceof Boolean boolean1) {
            clientPoint.addField(FIELD_VALUE_NAME, boolean1);
        } else if (value == null) {
            clientPoint.addField(FIELD_VALUE_NAME, (String) null);
        } else {
            logger.warn("Could not convert {}, discarding this datapoint)", clientPoint);
            return Optional.empty();
        }
        point.getTags().forEach(clientPoint::addTag);
        return Optional.of(clientPoint);
    }

    @Override
    public List<InfluxRow> query(FilterCriteria filter, String retentionPolicy, @Nullable String alias) {
        try {
            final InfluxDBClient currentClient = client;
            if (currentClient != null) {
                String query = queryCreator.createQuery(filter, retentionPolicy, alias);
                logger.trace("Query {}", query);
                List<FluxTable> clientResult = currentClient.getQueryApi().query(query);
                return clientResult.stream().flatMap(this::mapRawResultToHistoric).toList();
            } else {
                throw new InfluxException("API not present");
            }
        } catch (InfluxException | InfluxDBIOException e) {
            logger.warn("Failed to execute query '{}': {}", filter, e.getMessage());
            return List.of();
        }
    }

    private Stream<InfluxRow> mapRawResultToHistoric(FluxTable rawRow) {
        return rawRow.getRecords().stream().map(r -> {
            String itemName = (String) r.getValueByKey(InfluxDBConstants.TAG_ITEM_NAME);
            if (itemName == null) {
                itemName = r.getMeasurement();
            }
            Object value = r.getValueByKey(COLUMN_VALUE_NAME_V2);
            Instant time = (Instant) r.getValueByKey(COLUMN_TIME_NAME_V2);
            return new InfluxRow(time, itemName, value);
        });
    }

    @Override
    public Map<String, Integer> getStoredItemsCount() {
        final InfluxDBClient currentClient = client;

        if (currentClient != null) {
            Map<String, Integer> result = new LinkedHashMap<>();
            // Query wrote by hand https://github.com/influxdata/influxdb-client-java/issues/75
            String query = "from(bucket: \"" + configuration.getRetentionPolicy() + "\")\n"
                    + "  |> range(start:-365d)\n" + "  |> filter(fn: (r) => exists r." + TAG_ITEM_NAME + " )\n"
                    + "  |> group(columns: [\"" + TAG_ITEM_NAME + "\"], mode:\"by\")\n" + "  |> count()\n"
                    + "  |> group()";

            List<FluxTable> queryResult;
            try {
                queryResult = currentClient.getQueryApi().query(query);
            } catch (InfluxException | InfluxDBIOException e) {
                logger.warn("Failed to query the stored items: {}", e.getMessage());
                return Map.of();
            }
            Objects.requireNonNull(queryResult.stream().findFirst().orElse(new FluxTable())).getRecords()
                    .forEach(row -> {
                        result.put((String) row.getValueByKey(TAG_ITEM_NAME), ((Number) row.getValue()).intValue());
                    });
            return result;
        } else {
            logger.warn("Returning empty result  because the database is not connected");
            return Collections.emptyMap();
        }
    }
}
