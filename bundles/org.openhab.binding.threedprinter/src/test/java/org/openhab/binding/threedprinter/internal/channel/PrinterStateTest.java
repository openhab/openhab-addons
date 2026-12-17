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
package org.openhab.binding.threedprinter.internal.channel;

import static org.junit.jupiter.api.Assertions.*;

import java.time.Instant;

import org.junit.jupiter.api.Test;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

/**
 * @author Martin Grześlowski - Initial contribution
 */
class PrinterStateTest {
    private static final Instant NOW = Instant.parse("2026-03-29T01:00:00Z");

    @Test
    void mergesNestedPatchesAndIgnoresStaleSnapshots() {
        var state = new PrinterState().merge(
                json("""
                        {"print_stats":{"filename":"cube.gcode","state":"printing","info":{"total_layer":100,"current_layer":3}}}
                        """),
                10, NOW);
        var next = state.merge(json("""
                {"print_stats":{"info":{"current_layer":4}}}
                """), 11, NOW);
        assertEquals(100, next.component("print_stats").getAsJsonObject("info").get("total_layer").getAsInt());
        assertEquals("cube.gcode", next.filename());
        assertEquals(4, next.component("print_stats").getAsJsonObject("info").get("current_layer").getAsInt());
        assertSame(next, next.merge(json("""
                {"print_stats":{"filename":"previous.gcode"}}
                """), 10, NOW));
        next.component("print_stats").remove("filename");
        assertEquals("cube.gcode", next.filename());
        assertNull(next.component("missing").get("temperature"));
    }

    @Test
    void distinguishesRestartedJobWithSameFilename() {
        var first = new PrinterState().merge(json("""
                {"print_stats":{"filename":"cube.gcode","state":"printing","total_duration":1800}}
                """), 1, NOW);
        var paused = first.merge(json("""
                {"print_stats":{"state":"paused","total_duration":1900}}
                """), 2, NOW);
        var resumed = paused.merge(json("""
                {"print_stats":{"state":"printing","total_duration":2000}}
                """), 3, NOW);
        var restarted = resumed.merge(json("""
                {"print_stats":{"state":"printing","total_duration":0}}
                """), 4, NOW);
        assertEquals(first.job(), resumed.job());
        assertNotEquals(first.job(), restarted.job());
        assertSame(restarted, restarted.withMetadata(json("{}"), first.job()));
    }

    @Test
    void authoritativeSnapshotRemovesMissingComponentsAndFields() {
        var state = new PrinterState().replaceSnapshot(json("""
                {"extruder":{"temperature":199,"target":200},"fan":{"speed":1}}
                """), 10, NOW);
        var changes = json("""
                {"extruder":{"temperature":null}}
                """);
        var delta = state.merge(changes, 11, NOW);
        assertTrue(delta.component("extruder").get("temperature").isJsonNull());
        assertTrue(delta.component("extruder").has("target"));
        assertTrue(delta.component("fan").has("speed"));
        var snapshot = delta.replaceSnapshot(changes, 12, NOW);
        assertFalse(snapshot.component("extruder").has("target"));
        assertFalse(snapshot.component("fan").has("speed"));
        assertSame(snapshot, snapshot.replaceSnapshot(json("{}"), 11, NOW));
        changes.getAsJsonObject("extruder").addProperty("temperature", 90);
        assertTrue(snapshot.component("extruder").get("temperature").isJsonNull());
    }

    static JsonObject json(String value) {
        return JsonParser.parseString(value).getAsJsonObject();
    }
}
