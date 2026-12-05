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
package org.openhab.binding.solarman.internal.sunsynk;

import java.io.IOException;
import java.io.InputStream;
import java.math.BigDecimal;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.TreeMap;
import java.util.TreeSet;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.openhab.binding.solarman.internal.SolarmanBindingConstants;
import org.openhab.binding.solarman.internal.defmodel.Request;
import org.openhab.core.library.types.QuantityType;
import org.openhab.core.types.State;
import org.openhab.core.types.UnDefType;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * Loads complete resolved profiles and plans contiguous reads independently of channel links.
 *
 * @author Ricardo Costa - Initial contribution
 */
@NonNullByDefault
public final class SunsynkProfile {
    private final Map<String, SunsynkSensor> sensors = new LinkedHashMap<>();

    public SunsynkProfile(String name) throws IOException {
        if (!SolarmanBindingConstants.SUNSYNK_INVERTER_TYPES.containsValue(name)) {
            throw new IllegalArgumentException("Unknown Sunsynk profile");
        }
        boolean variant = "single_phase_16kw".equals(name);
        String baseName = variant ? "single_phase" : name;
        try (InputStream stream = Objects.requireNonNull(
                SunsynkProfile.class.getResourceAsStream("/sunsynk/" + baseName + ".json"),
                "Missing profile resource")) {
            loadSensors(stream, false);
        }
        if (variant) {
            try (InputStream stream = Objects.requireNonNull(
                    SunsynkProfile.class.getResourceAsStream("/sunsynk/" + name + ".json"),
                    "Missing profile resource")) {
                loadSensors(stream, true);
            }
        }
        Optional<InputStream> metadata = Optional
                .ofNullable(SunsynkProfile.class.getResourceAsStream("/sunsynk/metadata/" + name + ".json"));
        if (metadata.isPresent()) {
            try (InputStream stream = metadata.orElseThrow()) {
                loadSensors(stream, false);
            }
        }
    }

    private void loadSensors(InputStream stream, boolean overrides) throws IOException {
        JsonNode array = Objects.requireNonNull(new ObjectMapper().readTree(stream));
        var ids = new HashSet<String>();
        for (JsonNode item : array) {
            SunsynkSensor sensor = new SunsynkSensor(item);
            if (!ids.add(sensor.id()) || (!overrides && sensors.containsKey(sensor.id()))) {
                throw new IOException("Duplicate Sunsynk channel ID: " + sensor.id());
            }
            if (overrides && !sensors.containsKey(sensor.id())) {
                throw new IOException("Unknown Sunsynk override ID: " + sensor.id());
            }
            sensors.put(sensor.id(), sensor);
        }
    }

    public List<SunsynkSensor> sensors() {
        return List.copyOf(sensors.values());
    }

    public List<Request> readPlan() {
        TreeSet<Integer> addresses = new TreeSet<>();
        for (int i = 0; i < 8; i++) {
            addresses.add(i);
        }
        sensors.values().forEach(s -> addresses.addAll(s.registers()));
        TreeMap<Integer, Integer> ranges = new TreeMap<>();
        addresses.forEach(address -> ranges.put(address, address));
        sensors.values().stream().filter(sensor -> !sensor.registers().isEmpty()).forEach(sensor -> {
            int first = sensor.registers().stream().mapToInt(Integer::intValue).min().orElseThrow();
            int last = sensor.registers().stream().mapToInt(Integer::intValue).max().orElseThrow();
            ranges.merge(first, last, Math::max);
        });
        // Overlapping sensor ranges must stay together, including non-adjacent low/high power words.
        List<Request> groups = new ArrayList<>();
        ranges.forEach((first, last) -> {
            if (first < 0 || last > 65535) {
                throw new IllegalArgumentException("Register address is outside Modbus range");
            }
            if (!groups.isEmpty() && first <= groups.getLast().getEnd()) {
                Request previous = groups.getLast();
                previous.setEnd(Math.max(previous.getEnd(), last));
            } else {
                groups.add(new Request(3, first, last));
            }
            if (groups.getLast().getEnd() - groups.getLast().getStart() >= 125) {
                throw new IllegalArgumentException("Overlapping sensor registers exceed the Modbus read limit");
            }
        });
        List<Request> plan = new ArrayList<>();
        int start = -1;
        int end = -1;
        for (Request group : groups) {
            if (start < 0 || group.getEnd() - start >= 125) {
                if (start >= 0) {
                    plan.add(new Request(3, start, end));
                }
                start = group.getStart();
            }
            end = group.getEnd();
        }
        plan.add(new Request(3, start, end));
        for (Request block : plan) {
            if (block.getStart().equals(block.getEnd())) {
                int previous = groups.stream().filter(group -> group.getEnd() < block.getStart())
                        .mapToInt(Request::getStart).max().orElse(-1);
                int next = groups.stream().filter(group -> group.getStart() > block.getEnd()).mapToInt(Request::getEnd)
                        .min().orElse(65536);
                if (previous >= 0 && block.getStart() - previous < 125) {
                    block.setStart(previous);
                } else if (next <= 65535 && next - block.getStart() < 125) {
                    block.setEnd(next);
                } else {
                    throw new IllegalArgumentException("Profile contains an isolated unsupported read window");
                }
            }
        }
        return plan;
    }

    public Map<String, State> decode(Map<Integer, byte[]> snapshot, ZoneId zone) {
        Map<String, State> result = new LinkedHashMap<>();
        for (SunsynkSensor sensor : sensors.values()) {
            if (!"PVDynamicTotalSensor".equals(sensor.kind())) {
                try {
                    result.put(sensor.id(), sensor.decode(snapshot, zone));
                } catch (IllegalArgumentException | java.time.DateTimeException e) {
                    result.put(sensor.id(), UnDefType.UNDEF);
                }
            }
        }
        for (SunsynkSensor sensor : sensors.values()) {
            if ("PVDynamicTotalSensor".equals(sensor.kind())) {
                BigDecimal total = BigDecimal.ZERO;
                boolean complete = true;
                boolean found = false;
                for (JsonNode source : sensor.definition().path("source_ids")) {
                    if (sensors.containsKey(source.asText())) {
                        found = true;
                        State value = result.get(source.asText());
                        if (value instanceof QuantityType<?> quantity) {
                            total = total.add(quantity.toBigDecimal());
                        } else {
                            complete = false;
                        }
                    }
                }
                result.put(sensor.id(), complete && found ? sensor.numeric(total) : UnDefType.UNDEF);
            }
        }
        return result;
    }
}
