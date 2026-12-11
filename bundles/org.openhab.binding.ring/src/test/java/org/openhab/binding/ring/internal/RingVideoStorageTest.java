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
package org.openhab.binding.ring.internal;

import static org.junit.jupiter.api.Assertions.*;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.stream.Stream;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Tests the private Ring recording path and migration from the old public default.
 *
 * @author Leo Siepel - Initial contribution
 */
@NonNullByDefault
class RingVideoStorageTest {
    @Test
    void movesExistingRecordingsOutOfPublicStorage(@TempDir Path temp) throws IOException {
        Path legacy = Files.createDirectories(temp.resolve("conf/html/ring/video"));
        Path original = Files.writeString(legacy.resolve("doorbell.mp4"), "legacy recording");
        Path unrelated = Files.writeString(legacy.resolve("notes.txt"), "keep");
        RingVideoStorage storage = new RingVideoStorage(temp.resolve("conf"), temp.resolve("userdata"));

        storage.migrateDefaultRecordings();
        storage.migrateDefaultRecordings();

        Path destination = storage.resolve("");
        assertEquals(temp.toRealPath().resolve("userdata/ring/video"), destination);
        assertEquals(destination, storage.resolve(legacy.toString()));
        assertEquals("legacy recording", Files.readString(destination.resolve("doorbell.mp4")));
        assertFalse(Files.exists(original));
        assertTrue(Files.exists(unrelated));
    }

    @Test
    void retainsBothRecordingsWhenFilenamesCollide(@TempDir Path temp) throws IOException {
        Path legacy = Files.createDirectories(temp.resolve("conf/html/ring/video"));
        Path original = Files.writeString(legacy.resolve("doorbell.mp4"), "legacy recording");
        RingVideoStorage storage = new RingVideoStorage(temp.resolve("conf"), temp.resolve("userdata"));
        Path destination = Files.createDirectories(storage.resolve(""));
        Path existing = Files.writeString(destination.resolve("doorbell.mp4"), "new recording");

        storage.migrateDefaultRecordings();

        assertFalse(Files.exists(original));
        assertEquals("new recording", Files.readString(existing));
        List<Path> migrated;
        try (Stream<Path> children = Files.list(destination)) {
            migrated = children.filter(path -> !path.equals(existing)).toList();
        }
        assertEquals(1, migrated.size());
        assertEquals("legacy recording", Files.readString(migrated.getFirst()));
    }

    @Test
    void rejectsConfiguredPublicDirectoriesAndKeepsPrivatePaths(@TempDir Path temp) throws IOException {
        RingVideoStorage storage = new RingVideoStorage(temp.resolve("conf"), temp.resolve("userdata"));

        assertThrows(IOException.class, () -> storage.resolve(temp.resolve("conf/html/custom").toString()));
        assertEquals(temp.toRealPath().resolve("private"), storage.resolve(temp.resolve("private").toString()));
    }
}
