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
package org.openhab.binding.matter.internal.util;

import java.math.BigInteger;
import java.time.Clock;
import java.time.DateTimeException;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeFormatterBuilder;
import java.time.temporal.ChronoField;
import java.time.zone.ZoneRules;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.LongSupplier;
import java.util.stream.Stream;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.openhab.binding.matter.internal.MatterBindingConstants;
import org.openhab.binding.matter.internal.client.MatterRequestException;
import org.openhab.binding.matter.internal.client.dto.cluster.gen.TimeSynchronizationCluster;
import org.openhab.binding.matter.internal.client.dto.cluster.gen.TimeSynchronizationCluster.DSTOffsetStruct;
import org.openhab.binding.matter.internal.client.dto.cluster.gen.TimeSynchronizationCluster.GranularityEnum;
import org.openhab.binding.matter.internal.client.dto.cluster.gen.TimeSynchronizationCluster.TimeZoneStruct;
import org.openhab.binding.matter.internal.controller.MatterControllerClient;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import com.google.gson.JsonPrimitive;

/**
 * Reads and sets a commissioned Matter node's clock via the Time Synchronization cluster.
 * The matter.js epoch-us codec expects UNIX epoch microseconds (1970), and converts
 * to the Matter epoch (2000) when encoding commands and attributes on the wire.
 *
 * @author Maciej Pham - Initial contribution
 */
@NonNullByDefault
public final class MatterTimeSynchronization {
    private static final int ROOT_ENDPOINT = 0;
    private static final BigInteger MICROS_PER_SECOND = BigInteger.valueOf(1_000_000);
    // matter.js TlvEpochUs expects UNIX epoch values; this is 2000-01-01T00:00:00Z in Unix microseconds,
    // which encodes as Matter epoch 0.
    private static final BigInteger MATTER_EPOCH_UNIX_MICROS = new BigInteger("946684800000000");

    private static final long SET_UTC_TIME_COMMAND_ID = 0x00;
    private static final long SET_TIME_ZONE_COMMAND_ID = 0x02;
    private static final long SET_DST_OFFSET_COMMAND_ID = 0x04;

    private static final long UTC_TIME_ATTRIBUTE_ID = 0x0000;
    private static final long GRANULARITY_ATTRIBUTE_ID = 0x0001;
    private static final long TIME_SOURCE_ATTRIBUTE_ID = 0x0002;
    private static final long TIME_ZONE_ATTRIBUTE_ID = 0x0005;
    private static final long DST_OFFSET_ATTRIBUTE_ID = 0x0006;
    private static final long LOCAL_TIME_ATTRIBUTE_ID = 0x0007;

    private static final List<DiagnosticAttribute> DIAGNOSTIC_ATTRIBUTES = List.of(
            new DiagnosticAttribute(TimeSynchronizationCluster.ATTRIBUTE_UTC_TIME, UTC_TIME_ATTRIBUTE_ID, true),
            new DiagnosticAttribute(TimeSynchronizationCluster.ATTRIBUTE_GRANULARITY, GRANULARITY_ATTRIBUTE_ID, true),
            new DiagnosticAttribute(TimeSynchronizationCluster.ATTRIBUTE_TIME_SOURCE, TIME_SOURCE_ATTRIBUTE_ID, false),
            new DiagnosticAttribute(TimeSynchronizationCluster.ATTRIBUTE_TIME_ZONE, TIME_ZONE_ATTRIBUTE_ID, false),
            new DiagnosticAttribute(TimeSynchronizationCluster.ATTRIBUTE_DST_OFFSET, DST_OFFSET_ATTRIBUTE_ID, false),
            new DiagnosticAttribute(TimeSynchronizationCluster.ATTRIBUTE_LOCAL_TIME, LOCAL_TIME_ATTRIBUTE_ID, false));

    // Device time is rendered from the device's own reported epoch-us value, so no host locale or zone affects it.
    private static final DateTimeFormatter UTC_DATE_TIME = DateTimeFormatter
            .ofPattern("uuuu-MM-dd HH:mm:ss.SSS 'UTC'", Locale.ROOT).withZone(ZoneOffset.UTC);
    // LocalTime is a UTC-based epoch-us value used as a wall clock, so it must not be labeled or shifted like an
    // instant. Subsecond digits are optional because devices report any granularity.
    private static final DateTimeFormatter WALL_CLOCK_DATE_TIME = new DateTimeFormatterBuilder()
            .appendPattern("uuuu-MM-dd HH:mm:ss").optionalStart().appendFraction(ChronoField.NANO_OF_SECOND, 0, 9, true)
            .optionalEnd().toFormatter(Locale.ROOT);

    private MatterTimeSynchronization() {
    }

    /**
     * Capabilities a node reported for its Time Synchronization cluster. An empty attribute list is incomplete
     * because the cluster has mandatory attributes.
     */
    public record Capabilities(boolean canSetUtcTime, boolean canSetTimeZone, @Nullable Boolean timeZoneFeature,
            @Nullable Set<Long> attributeIds) {
        /**
         * @return whether the attribute is supported, or {@code null} for a missing or empty attribute list
         */
        public @Nullable Boolean attributeSupport(long attributeId) {
            Set<Long> attributeIds = this.attributeIds;
            return attributeIds == null || attributeIds.isEmpty() ? null : attributeIds.contains(attributeId);
        }
    }

    public static Capabilities capabilities(@Nullable TimeSynchronizationCluster cluster) {
        if (cluster == null) {
            return new Capabilities(true, false, null, null);
        }
        Set<Long> acceptedCommandIds = cluster.acceptedCommandList == null ? null
                : Set.copyOf(cluster.acceptedCommandList);
        boolean canSetUtcTime = acceptedCommandIds == null || acceptedCommandIds.contains(SET_UTC_TIME_COMMAND_ID);
        Boolean timeZoneFeature = cluster.featureMap == null ? null : cluster.featureMap.timeZone;
        boolean canSetTimeZone = Boolean.TRUE.equals(timeZoneFeature)
                && (acceptedCommandIds == null || (acceptedCommandIds.contains(SET_TIME_ZONE_COMMAND_ID)
                        && acceptedCommandIds.contains(SET_DST_OFFSET_COMMAND_ID)));
        Set<Long> attributeIds = cluster.attributeList == null ? null : Set.copyOf(cluster.attributeList);
        return new Capabilities(canSetUtcTime, canSetTimeZone, timeZoneFeature, attributeIds);
    }

    /**
     * Returns the cached capabilities, reading the controller's cached cluster when the node data has not populated it
     * yet.
     */
    public static Capabilities capabilities(MatterControllerClient client, BigInteger nodeId,
            @Nullable TimeSynchronizationCluster cachedCluster, long deadlineNanos)
            throws InterruptedException, ExecutionException, TimeoutException {
        return capabilities(client, nodeId, cachedCluster, deadlineNanos, System::nanoTime);
    }

    static Capabilities capabilities(MatterControllerClient client, BigInteger nodeId,
            @Nullable TimeSynchronizationCluster cachedCluster, long deadlineNanos, LongSupplier nanoTime)
            throws InterruptedException, ExecutionException, TimeoutException {
        if (cachedCluster != null) {
            return capabilities(cachedCluster);
        }
        checkInterrupted();
        checkDeadline(deadlineNanos, nanoTime);
        TimeSynchronizationCluster cluster = await(client.readCluster(TimeSynchronizationCluster.class, nodeId,
                ROOT_ENDPOINT, TimeSynchronizationCluster.CLUSTER_ID), deadlineNanos, nanoTime);
        return capabilities(cluster);
    }

    /**
     * Synchronize a node, in order: time zone when supported, DST offset when required, then UTC. Each command waits
     * for the previous one, so a failure or timeout cannot leave a later command running in the background.
     *
     * The TimeZone offset is the standard offset and the DSTOffset entry carries only the current daylight saving
     * seconds. Both start at Matter epoch zero so the current local time is correct with a device that supports only
     * one DST entry. Setting the time zone first is also required by some devices before they accept UTC time.
     *
     * @param deadlineNanos the monotonic deadline shared by all commands
     */
    public static void synchronize(MatterControllerClient client, BigInteger nodeId, ZoneId zone, Clock clock,
            Capabilities capabilities, long deadlineNanos)
            throws InterruptedException, ExecutionException, TimeoutException {
        synchronize(client, nodeId, zone, clock, capabilities, deadlineNanos, System::nanoTime);
    }

    static void synchronize(MatterControllerClient client, BigInteger nodeId, ZoneId zone, Clock clock,
            Capabilities capabilities, long deadlineNanos, LongSupplier nanoTime)
            throws InterruptedException, ExecutionException, TimeoutException {
        checkInterrupted();
        checkDeadline(deadlineNanos, nanoTime);
        if (!capabilities.canSetUtcTime()) {
            throw new ExecutionException(
                    new MatterRequestException("The device does not accept the SetUtcTime command", null, true));
        }
        if (capabilities.canSetTimeZone()) {
            Instant offsetInstant = clock.instant();
            ZoneRules rules = zone.getRules();
            int standardOffset = rules.getStandardOffset(offsetInstant).getTotalSeconds();
            int daylightSavings = (int) rules.getDaylightSavings(offsetInstant).getSeconds();
            checkInterrupted();
            checkDeadline(deadlineNanos, nanoTime);
            JsonElement response = await(
                    client.clusterCommand(nodeId, ROOT_ENDPOINT, TimeSynchronizationCluster.CLUSTER_NAME,
                            TimeSynchronizationCluster.setTimeZone(List
                                    .of(new TimeZoneStruct(standardOffset, MATTER_EPOCH_UNIX_MICROS, zone.getId())))),
                    deadlineNanos, nanoTime);
            // Only an explicit false means the device has populated its own DST schedule.
            boolean deviceManagesDst = response instanceof JsonObject result
                    && new JsonPrimitive(false).equals(result.get("dstOffsetRequired"));
            if (!deviceManagesDst) {
                checkInterrupted();
                checkDeadline(deadlineNanos, nanoTime);
                await(client.clusterCommand(nodeId, ROOT_ENDPOINT, TimeSynchronizationCluster.CLUSTER_NAME,
                        TimeSynchronizationCluster.setDstOffset(
                                List.of(new DSTOffsetStruct(daylightSavings, MATTER_EPOCH_UNIX_MICROS, null)))),
                        deadlineNanos, nanoTime);
            }
        }
        // Read the clock immediately before the final command to avoid stale time.
        checkInterrupted();
        checkDeadline(deadlineNanos, nanoTime);
        Instant utcInstant = clock.instant();
        BigInteger unixMicros = BigInteger.valueOf(utcInstant.getEpochSecond()).multiply(MICROS_PER_SECOND)
                .add(BigInteger.valueOf(utcInstant.getNano() / 1_000));
        // The TimeSource field is optional. Some devices only accept the UTC time without it.
        // The field is matter.js TLV epoch-us (UNIX microseconds), but that encoding precision is not a guarantee
        // of clock accuracy. This transport and host clock cannot warrant sub-second accuracy.
        await(client.clusterCommand(nodeId, ROOT_ENDPOINT, TimeSynchronizationCluster.CLUSTER_NAME,
                TimeSynchronizationCluster.setUtcTime(unixMicros, GranularityEnum.SECONDS_GRANULARITY, null)),
                deadlineNanos, nanoTime);
    }

    /**
     * Reads the supported diagnostic attributes in one live interaction. The result keeps values the device reported,
     * including reported nulls, and lists attributes that were not reported, unsupported, or whose support could not
     * be determined.
     *
     * @param deadlineNanos the monotonic deadline shared with capability retrieval
     */
    public static JsonObject readTimeSynchronizationData(MatterControllerClient client, BigInteger nodeId,
            Capabilities capabilities, long deadlineNanos)
            throws InterruptedException, ExecutionException, TimeoutException {
        return readTimeSynchronizationData(client, nodeId, capabilities, deadlineNanos, System::nanoTime);
    }

    static JsonObject readTimeSynchronizationData(MatterControllerClient client, BigInteger nodeId,
            Capabilities capabilities, long deadlineNanos, LongSupplier nanoTime)
            throws InterruptedException, ExecutionException, TimeoutException {
        checkInterrupted();
        List<String> requested = new ArrayList<>();
        List<String> unsupported = new ArrayList<>();
        List<String> unknown = new ArrayList<>();
        for (DiagnosticAttribute attribute : DIAGNOSTIC_ATTRIBUTES) {
            Boolean support = capabilities.attributeSupport(attribute.id());
            if (attribute.mandatory() || Boolean.TRUE.equals(support)) {
                requested.add(attribute.name());
            } else if (support == null) {
                unknown.add(attribute.name());
            } else {
                unsupported.add(attribute.name());
            }
        }

        JsonObject attributes = new JsonObject();
        JsonObject statuses = new JsonObject();
        List<String> notReported = new ArrayList<>();
        checkInterrupted();
        checkDeadline(deadlineNanos, nanoTime);
        JsonElement result = await(client.clusterReadAttributesWithStatus(nodeId, ROOT_ENDPOINT,
                TimeSynchronizationCluster.CLUSTER_NAME, requested), deadlineNanos, nanoTime);
        if (!result.isJsonObject()) {
            throw new JsonParseException("Could not parse Time Synchronization attributes");
        }
        JsonObject response = result.getAsJsonObject();
        JsonObject values = response.get("values") instanceof JsonObject valueObject ? valueObject : response;
        JsonObject reportedStatuses = response.get("statuses") instanceof JsonObject statusObject ? statusObject
                : new JsonObject();
        for (String name : requested) {
            if (values.has(name)) {
                attributes.add(name, values.get(name));
            } else if (reportedStatuses.has(name)) {
                statuses.add(name, reportedStatuses.get(name));
            } else {
                notReported.add(name);
            }
        }

        JsonObject diagnostics = new JsonObject();
        Boolean timeZoneFeature = capabilities.timeZoneFeature();
        if (timeZoneFeature != null) {
            diagnostics.addProperty("timeZoneFeature", timeZoneFeature);
        }
        diagnostics.add("attributes", attributes);
        if (statuses.size() > 0) {
            diagnostics.add("statuses", statuses);
        }
        addIfNotEmpty(diagnostics, "notReported", notReported);
        addIfNotEmpty(diagnostics, "unsupported", unsupported);
        addIfNotEmpty(diagnostics, "unknown", unknown);
        return diagnostics;
    }

    private static void addIfNotEmpty(JsonObject object, String key, List<String> values) {
        if (!values.isEmpty()) {
            JsonArray array = new JsonArray();
            values.forEach(array::add);
            object.add(key, array);
        }
    }

    /**
     * Converts a Matter epoch-us value to an {@link Instant}. Values the protocol cannot represent, such as negative or
     * out-of-range numbers, yield an empty result instead of a substituted time.
     */
    public static Optional<Instant> epochMicrosToInstant(BigInteger epochMicros) {
        if (epochMicros.signum() < 0) {
            return Optional.empty();
        }
        BigInteger[] secondsAndMicros = epochMicros.divideAndRemainder(MICROS_PER_SECOND);
        BigInteger seconds = secondsAndMicros[0];
        if (seconds.compareTo(BigInteger.valueOf(Instant.MAX.getEpochSecond())) > 0) {
            return Optional.empty();
        }
        long epochSecond = seconds.longValueExact();
        int nano = secondsAndMicros[1].intValue() * 1_000;
        if (epochSecond == Instant.MAX.getEpochSecond() && nano > Instant.MAX.getNano()) {
            return Optional.empty();
        }
        return Optional.of(Instant.ofEpochSecond(epochSecond, nano));
    }

    /**
     * Formats an offset in seconds as a signed hour and minute value, for example {@code +05:30} or {@code -03:30}.
     * Matter allows any int32 for time zone and DST offsets, so the value is rendered directly rather than resolved to
     * a {@link ZoneOffset}, which would reject offsets the protocol permits.
     */
    public static String formatOffsetSeconds(int seconds) {
        return formatOffset(seconds);
    }

    /**
     * Derives labeled, human-readable values from the diagnostics of one read. The diagnostics are only read here, so
     * the action's output is limited to these readable values and no raw sample is exposed.
     *
     * @param diagnostics the result of {@link #readTimeSynchronizationData}
     * @param translations resolves a translation key, used for every phrase and state in the result
     */
    public static Map<String, Object> readableValues(JsonObject diagnostics, TranslationLookup translations) {
        JsonObject attributes = objectOrEmpty(diagnostics.get("attributes"));
        JsonObject statuses = objectOrEmpty(diagnostics.get("statuses"));
        List<String> notReported = strings(diagnostics.get("notReported"));
        List<String> unsupported = strings(diagnostics.get("unsupported"));
        List<String> unknown = strings(diagnostics.get("unknown"));

        AttributeState utcState = state(attributes, statuses, notReported, unsupported, unknown,
                TimeSynchronizationCluster.ATTRIBUTE_UTC_TIME);
        AttributeState localState = state(attributes, statuses, notReported, unsupported, unknown,
                TimeSynchronizationCluster.ATTRIBUTE_LOCAL_TIME);
        AttributeState zoneState = state(attributes, statuses, notReported, unsupported, unknown,
                TimeSynchronizationCluster.ATTRIBUTE_TIME_ZONE);
        AttributeState dstState = state(attributes, statuses, notReported, unsupported, unknown,
                TimeSynchronizationCluster.ATTRIBUTE_DST_OFFSET);

        Optional<BigInteger> utcMicros = micros(attributes, TimeSynchronizationCluster.ATTRIBUTE_UTC_TIME);
        Optional<BigInteger> deviceMicros = utcMicros.filter(value -> epochMicrosToInstant(value).isPresent());
        CurrentEntry timeZoneEntry = currentEntry(attributes.get(TimeSynchronizationCluster.ATTRIBUTE_TIME_ZONE),
                "validAt", null, deviceMicros);
        CurrentEntry dstEntry = currentEntry(attributes.get(TimeSynchronizationCluster.ATTRIBUTE_DST_OFFSET),
                "validStarting", "validUntil", deviceMicros);
        Optional<String> zoneName = timeZoneEntry.value().flatMap(entry -> stringMember(entry, "name"));
        Optional<OffsetValue> zoneOffset = timeZoneEntry.value().flatMap(MatterTimeSynchronization::offsetValue);
        Optional<OffsetValue> dstOffset = dstEntry.value().flatMap(MatterTimeSynchronization::offsetValue);

        Map<String, Object> values = new LinkedHashMap<>();
        values.put("utcDate", utcDate(utcState, utcMicros, statuses, translations));
        boolean dstOffsetKnown = dstState == AttributeState.VALUE && !dstEntry.applicabilityUnknown()
                && (dstEntry.entry() == null || dstOffset.isPresent());
        values.put("localDate", localDate(localState, attributes, zoneName, zoneOffset, dstOffset,
                timeZoneEntry.applicabilityUnknown(), dstOffsetKnown, statuses, translations));
        values.put("timeZone", timeZone(zoneState, zoneName, zoneOffset, timeZoneEntry.applicabilityUnknown(), statuses,
                translations));
        values.put("daylightSaving",
                daylightSaving(dstState, dstOffset, dstEntry.applicabilityUnknown(), statuses, translations));
        values.put("status", readStatus(utcState, localState, zoneState, dstState, translations));
        return values;
    }

    /**
     * The overall outcome. A read that the device answered but with per-attribute failures is not reported as a clean
     * success, so the summary never contradicts the individual fields. Only the attributes shown by this action are
     * counted, because a status for an attribute that is only part of the raw diagnostics must not fail the summary.
     */
    private static String readStatus(AttributeState utcState, AttributeState localState, AttributeState zoneState,
            AttributeState dstState, TranslationLookup translations) {
        long failed = Stream.of(utcState, localState, zoneState, dstState)
                .filter(state -> state == AttributeState.ERROR).count();
        return failed > 0
                ? translations.translate(
                        MatterBindingConstants.THING_ACTION_RESULT_DEVICE_TIME_READ_COMPLETED_WITH_ERRORS, failed)
                : translations.translate(MatterBindingConstants.THING_ACTION_RESULT_DEVICE_TIME_READ_COMPLETED);
    }

    private static String utcDate(AttributeState state, Optional<BigInteger> utcMicros, JsonObject statuses,
            TranslationLookup translations) {
        if (state != AttributeState.VALUE) {
            return stateText(state, statuses, TimeSynchronizationCluster.ATTRIBUTE_UTC_TIME, translations);
        }
        // A value can be present but not a number, so it is validated rather than assumed.
        Optional<Instant> instant = utcMicros.flatMap(MatterTimeSynchronization::epochMicrosToInstant);
        if (instant.isEmpty()) {
            return translations.translate(MatterBindingConstants.THING_ACTION_RESULT_DEVICE_TIME_INVALID_TIMESTAMP);
        }
        try {
            return UTC_DATE_TIME.format(instant.get().atZone(ZoneOffset.UTC));
        } catch (DateTimeException e) {
            return translations.translate(MatterBindingConstants.THING_ACTION_RESULT_DEVICE_TIME_INVALID_TIMESTAMP);
        }
    }

    private static String localDate(AttributeState state, JsonObject attributes, Optional<String> zoneName,
            Optional<OffsetValue> zoneOffset, Optional<OffsetValue> dstOffset, boolean timeZoneApplicabilityUnknown,
            boolean dstOffsetKnown, JsonObject statuses, TranslationLookup translations) {
        if (state != AttributeState.VALUE) {
            return stateText(state, statuses, TimeSynchronizationCluster.ATTRIBUTE_LOCAL_TIME, translations);
        }
        Optional<BigInteger> localMicros = micros(attributes, TimeSynchronizationCluster.ATTRIBUTE_LOCAL_TIME);
        if (localMicros.isEmpty()) {
            return translations.translate(MatterBindingConstants.THING_ACTION_RESULT_DEVICE_TIME_INVALID_TIMESTAMP);
        }
        Optional<LocalDateTime> wallTime = wallClock(localMicros.get());
        if (wallTime.isEmpty()) {
            return translations.translate(MatterBindingConstants.THING_ACTION_RESULT_DEVICE_TIME_INVALID_TIMESTAMP);
        }
        String formatted = WALL_CLOCK_DATE_TIME.format(wallTime.get());
        String zone = localZoneLabel(zoneName, zoneOffset, dstOffset, timeZoneApplicabilityUnknown, dstOffsetKnown,
                translations);
        return zone.isEmpty()
                ? translations.translate(MatterBindingConstants.THING_ACTION_RESULT_DEVICE_TIME_LOCAL_WALL_TIME,
                        formatted)
                : translations.translate(MatterBindingConstants.THING_ACTION_RESULT_DEVICE_TIME_LOCAL_WALL_TIME_ZONE,
                        formatted, zone);
    }

    private static String timeZone(AttributeState state, Optional<String> zoneName, Optional<OffsetValue> zoneOffset,
            boolean applicabilityUnknown, JsonObject statuses, TranslationLookup translations) {
        if (state == AttributeState.VALUE) {
            if (applicabilityUnknown) {
                return translations
                        .translate(MatterBindingConstants.THING_ACTION_RESULT_DEVICE_TIME_APPLICABILITY_UNKNOWN);
            }
            String label = zoneLabel(zoneName, zoneOffset);
            return label.isEmpty()
                    ? translations.translate(MatterBindingConstants.THING_ACTION_RESULT_DEVICE_TIME_NO_ENTRIES)
                    : label;
        }
        return stateText(state, statuses, TimeSynchronizationCluster.ATTRIBUTE_TIME_ZONE, translations);
    }

    private static String daylightSaving(AttributeState state, Optional<OffsetValue> dstOffset,
            boolean applicabilityUnknown, JsonObject statuses, TranslationLookup translations) {
        if (state != AttributeState.VALUE) {
            return stateText(state, statuses, TimeSynchronizationCluster.ATTRIBUTE_DST_OFFSET, translations);
        }
        if (applicabilityUnknown) {
            return translations.translate(MatterBindingConstants.THING_ACTION_RESULT_DEVICE_TIME_APPLICABILITY_UNKNOWN);
        }
        OffsetValue offset = dstOffset.orElse(null);
        if (offset == null) {
            return translations.translate(MatterBindingConstants.THING_ACTION_RESULT_DEVICE_TIME_NO_ENTRIES);
        }
        String formatted = formatOffsetSeconds(offset.seconds());
        return offset.seconds() == 0
                ? translations.translate(MatterBindingConstants.THING_ACTION_RESULT_DEVICE_TIME_DST_INACTIVE, formatted)
                : translations.translate(MatterBindingConstants.THING_ACTION_RESULT_DEVICE_TIME_DST_ACTIVE, formatted);
    }

    private static String stateText(AttributeState state, JsonObject statuses, String attributeName,
            TranslationLookup translations) {
        return switch (state) {
            case REPORTED_NULL ->
                translations.translate(MatterBindingConstants.THING_ACTION_RESULT_DEVICE_TIME_REPORTED_NULL);
            case ERROR -> readFailedText(statuses, attributeName, translations);
            case NOT_REPORTED ->
                translations.translate(MatterBindingConstants.THING_ACTION_RESULT_DEVICE_TIME_NOT_REPORTED);
            case UNSUPPORTED ->
                translations.translate(MatterBindingConstants.THING_ACTION_RESULT_DEVICE_TIME_UNSUPPORTED);
            case UNKNOWN -> translations.translate(MatterBindingConstants.THING_ACTION_RESULT_DEVICE_TIME_UNKNOWN);
            case ABSENT -> translations.translate(MatterBindingConstants.THING_ACTION_RESULT_DEVICE_TIME_NOT_REPORTED);
            case VALUE -> translations.translate(MatterBindingConstants.THING_ACTION_RESULT_DEVICE_TIME_NO_ENTRIES);
        };
    }

    private static String readFailedText(JsonObject statuses, String attributeName, TranslationLookup translations) {
        JsonElement status = statuses.get(attributeName);
        if (status instanceof JsonObject statusObject) {
            String statusCode = statusObject.has("status") ? statusObject.get("status").toString() : null;
            JsonElement clusterStatus = statusObject.get("clusterStatus");
            String clusterStatusCode = clusterStatus != null && !clusterStatus.isJsonNull() ? clusterStatus.toString()
                    : null;
            if (statusCode != null && clusterStatusCode != null) {
                return translations.translate(
                        MatterBindingConstants.THING_ACTION_RESULT_DEVICE_TIME_READ_FAILED_WITH_CLUSTER_STATUS,
                        statusCode, clusterStatusCode);
            }
            if (statusCode != null) {
                return translations.translate(MatterBindingConstants.THING_ACTION_RESULT_DEVICE_TIME_READ_FAILED,
                        statusCode);
            }
        }
        return translations.translate(MatterBindingConstants.THING_ACTION_RESULT_DEVICE_TIME_READ_FAILED,
                status == null ? "?" : status.toString());
    }

    private static AttributeState state(JsonObject attributes, JsonObject statuses, List<String> notReported,
            List<String> unsupported, List<String> unknown, String attributeName) {
        JsonElement value = attributes.get(attributeName);
        if (value != null) {
            return value.isJsonNull() ? AttributeState.REPORTED_NULL : AttributeState.VALUE;
        }
        if (statuses.has(attributeName)) {
            return AttributeState.ERROR;
        }
        if (notReported.contains(attributeName)) {
            return AttributeState.NOT_REPORTED;
        }
        if (unsupported.contains(attributeName)) {
            return AttributeState.UNSUPPORTED;
        }
        if (unknown.contains(attributeName)) {
            return AttributeState.UNKNOWN;
        }
        return AttributeState.ABSENT;
    }

    private static Optional<BigInteger> micros(JsonObject attributes, String attributeName) {
        JsonElement value = attributes.get(attributeName);
        if (value == null || !value.isJsonPrimitive()) {
            return Optional.empty();
        }
        try {
            return Optional.of(value.getAsBigInteger());
        } catch (NumberFormatException | UnsupportedOperationException e) {
            return Optional.empty();
        }
    }

    private static Optional<LocalDateTime> wallClock(BigInteger epochMicros) {
        Optional<Instant> instant = epochMicrosToInstant(epochMicros);
        if (instant.isEmpty()) {
            return Optional.empty();
        }
        try {
            return Optional.of(LocalDateTime.ofInstant(instant.get(), ZoneOffset.UTC));
        } catch (DateTimeException e) {
            return Optional.empty();
        }
    }

    private static Optional<OffsetValue> offsetValue(JsonObject entry) {
        JsonElement offset = entry.get("offset");
        if (offset == null || !offset.isJsonPrimitive()) {
            return Optional.empty();
        }
        try {
            return Optional.of(new OffsetValue(offset.getAsInt(), entry));
        } catch (NumberFormatException | UnsupportedOperationException e) {
            return Optional.empty();
        }
    }

    /**
     * Selects the entry in effect at the device time. Without a reported device time, an entry is used only when it is
     * the sole entry, starts at the protocol's zero point, and has no finite validity end. A scheduled replacement or a
     * finite validity period makes its current applicability depend on the unknown clock.
     */
    private static CurrentEntry currentEntry(@Nullable JsonElement attribute, String validFromField,
            @Nullable String validUntilField, Optional<BigInteger> deviceMicros) {
        if (!(attribute instanceof JsonArray entries) || entries.isEmpty()) {
            return CurrentEntry.NONE;
        }
        if (deviceMicros.isEmpty()) {
            return unanimousPermanentEntry(entries, validFromField, validUntilField);
        }
        JsonObject latest = null;
        BigInteger latestStart = null;
        BigInteger now = deviceMicros.get();
        for (JsonElement element : entries) {
            if (!(element instanceof JsonObject entry)) {
                continue;
            }
            BigInteger start = bigIntegerMember(entry, validFromField);
            if (start == null || start.compareTo(now) > 0 || ended(entry, validUntilField, now)) {
                continue;
            }
            if (latestStart == null || start.compareTo(latestStart) >= 0) {
                latest = entry;
                latestStart = start;
            }
        }
        return CurrentEntry.of(latest);
    }

    private static CurrentEntry unanimousPermanentEntry(JsonArray entries, String validFromField,
            @Nullable String validUntilField) {
        JsonObject entry = null;
        for (JsonElement element : entries) {
            if (!(element instanceof JsonObject candidate)) {
                continue;
            }
            if (entry != null) {
                return CurrentEntry.UNKNOWN;
            }
            entry = candidate;
        }
        if (entry == null) {
            return CurrentEntry.NONE;
        }
        BigInteger start = bigIntegerMember(entry, validFromField);
        if (start == null || !(start.equals(MATTER_EPOCH_UNIX_MICROS) || start.signum() == 0)) {
            return CurrentEntry.UNKNOWN;
        }
        if (validUntilField != null) {
            JsonElement validUntil = entry.get(validUntilField);
            if (validUntil != null && !validUntil.isJsonNull()) {
                return CurrentEntry.UNKNOWN;
            }
        }
        return CurrentEntry.of(entry);
    }

    /**
     * Whether a validity period ended before the device time. Only used when the device reported its own clock, because
     * an unknown clock cannot be compared against a validity window.
     */
    private static boolean ended(JsonObject entry, @Nullable String validUntilField, BigInteger now) {
        if (validUntilField == null) {
            return false;
        }
        BigInteger until = bigIntegerMember(entry, validUntilField);
        return until != null && until.compareTo(now) <= 0;
    }

    private static @Nullable BigInteger bigIntegerMember(JsonObject object, String name) {
        JsonElement element = object.get(name);
        if (element == null || !element.isJsonPrimitive()) {
            return null;
        }
        try {
            return element.getAsBigInteger();
        } catch (NumberFormatException | UnsupportedOperationException e) {
            return null;
        }
    }

    private static Optional<String> stringMember(JsonObject object, String name) {
        JsonElement element = object.get(name);
        return element != null && element.isJsonPrimitive() && element.getAsJsonPrimitive().isString()
                ? Optional.of(element.getAsString())
                : Optional.empty();
    }

    private static String localZoneLabel(Optional<String> zoneName, Optional<OffsetValue> zoneOffset,
            Optional<OffsetValue> dstOffset, boolean timeZoneApplicabilityUnknown, boolean dstOffsetKnown,
            TranslationLookup translations) {
        if (timeZoneApplicabilityUnknown) {
            return translations.translate(MatterBindingConstants.THING_ACTION_RESULT_DEVICE_TIME_APPLICABILITY_UNKNOWN);
        }
        OffsetValue zone = zoneOffset.orElse(null);
        if (zone == null || !dstOffsetKnown) {
            return zoneName.isPresent() ? zoneName.get() : "";
        }
        long effectiveSeconds = (long) zone.seconds() + dstOffset.map(OffsetValue::seconds).orElse(0);
        String formattedOffset = "UTC" + formatOffset(effectiveSeconds);
        return zoneName.isPresent() ? zoneName.get() + " (" + formattedOffset + ")" : formattedOffset;
    }

    private static String zoneLabel(Optional<String> zoneName, Optional<OffsetValue> zoneOffset) {
        if (zoneName.isPresent() && zoneOffset.isPresent()) {
            return zoneName.get() + " (UTC" + formatOffset(zoneOffset.get().seconds()) + ")";
        }
        if (zoneName.isPresent()) {
            return zoneName.get();
        }
        return zoneOffset.isPresent() ? "UTC" + formatOffset(zoneOffset.get().seconds()) : "";
    }

    private static String formatOffset(long seconds) {
        long absolute = Math.abs(seconds);
        long hours = absolute / 3_600;
        long minutes = (absolute % 3_600) / 60;
        long remainingSeconds = absolute % 60;
        String sign = seconds < 0 ? "-" : "+";
        return remainingSeconds == 0 ? String.format(Locale.ROOT, "%s%02d:%02d", sign, hours, minutes)
                : String.format(Locale.ROOT, "%s%02d:%02d:%02d", sign, hours, minutes, remainingSeconds);
    }

    private static JsonObject objectOrEmpty(@Nullable JsonElement element) {
        return element instanceof JsonObject object ? object : new JsonObject();
    }

    private static List<String> strings(@Nullable JsonElement element) {
        if (!(element instanceof JsonArray array)) {
            return List.of();
        }
        List<String> values = new ArrayList<>();
        for (JsonElement entry : array) {
            if (entry.isJsonPrimitive()) {
                values.add(entry.getAsString());
            }
        }
        return values;
    }

    private enum AttributeState {
        VALUE,
        REPORTED_NULL,
        ERROR,
        NOT_REPORTED,
        UNSUPPORTED,
        UNKNOWN,
        ABSENT
    }

    /**
     * Resolves translation keys, optionally with message arguments. The binding's {@code TranslationService} matches
     * this shape, and tests can supply deterministic text.
     */
    @FunctionalInterface
    public interface TranslationLookup {
        String translate(String key, Object... arguments);
    }

    private record OffsetValue(int seconds, JsonObject entry) {
    }

    private record CurrentEntry(@Nullable JsonObject entry, boolean applicabilityUnknown) {
        private static final CurrentEntry NONE = new CurrentEntry(null, false);
        private static final CurrentEntry UNKNOWN = new CurrentEntry(null, true);

        private static CurrentEntry of(@Nullable JsonObject entry) {
            return entry == null ? NONE : new CurrentEntry(entry, false);
        }

        private Optional<JsonObject> value() {
            return Optional.ofNullable(entry);
        }
    }

    private static void checkInterrupted() throws InterruptedException {
        if (Thread.currentThread().isInterrupted()) {
            throw new InterruptedException("Time synchronization interrupted");
        }
    }

    private static void checkDeadline(long deadlineNanos, LongSupplier nanoTime) throws TimeoutException {
        if (deadlineNanos - nanoTime.getAsLong() <= 0) {
            throw new TimeoutException("Time synchronization deadline exceeded");
        }
    }

    private static <T> T await(CompletableFuture<T> future, long deadlineNanos, LongSupplier nanoTime)
            throws InterruptedException, ExecutionException, TimeoutException {
        checkInterrupted();
        long remainingNanos = deadlineNanos - nanoTime.getAsLong();
        if (remainingNanos <= 0) {
            throw new TimeoutException("Time synchronization deadline exceeded");
        }
        T result = future.get(remainingNanos, TimeUnit.NANOSECONDS);
        checkInterrupted();
        checkDeadline(deadlineNanos, nanoTime);
        return result;
    }

    private record DiagnosticAttribute(String name, long id, boolean mandatory) {
    }
}
