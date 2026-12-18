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
package org.openhab.binding.nadavr.internal.xml;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.*;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.Objects;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.openhab.binding.nadavr.internal.NadException;
import org.openhab.core.OpenHAB;

/**
 * Tests for {@link NadTunerPresets}.
 *
 * @author Dave J Schoepel - Initial contribution
 */
@NonNullByDefault
class NadTunerPresetsTest {

    private @TempDir @Nullable Path tempDir;

    private Path dir() {
        Path dir = tempDir;
        if (dir == null) {
            throw new IllegalStateException("No temporary directory");
        }
        return dir;
    }

    private Path write(String content) throws IOException {
        return Files.writeString(dir().resolve("presets.xml"), content, StandardCharsets.UTF_8);
    }

    @Test
    void readsAllPresetsKeyedByTwoDigitNumber() throws IOException, NadException {
        Path file = write("""
                <?xml version="1.0" encoding="UTF-8"?>
                <presets>
                  <preset id="01"><band>FM</band><frequency>106.7</frequency><name>WKRU</name></preset>
                  <preset id="2"><band>AM</band><frequency>1080</frequency><name>WTIC</name></preset>
                </presets>
                """);

        Map<String, NadPreset> presets = NadTunerPresets.load(file);

        assertThat(presets.keySet(), containsInAnyOrder("01", "02"));
        assertThat(Objects.requireNonNull(presets.get("01")).getName(), is("WKRU"));
        assertThat(Objects.requireNonNull(presets.get("02")).getFrequency(), is("1080"));
    }

    @Test
    void missingFileIsReported() {
        NadException e = assertThrows(NadException.class,
                () -> NadTunerPresets.load(dir().resolve("does-not-exist.xml")));
        assertThat(e.getMessage(), containsString("was not found"));
    }

    @Test
    void emptyValueMakesFileInvalid() throws IOException {
        Path file = write("""
                <presets><preset id="01"><band>FM</band><frequency>106.7</frequency><name></name></preset></presets>
                """);

        NadException e = assertThrows(NadException.class, () -> NadTunerPresets.load(file));
        assertThat(e.getMessage(), containsString("Preset 01"));
    }

    @Test
    void externalEntityIsNotRead() throws IOException {
        Path secret = Files.writeString(dir().resolve("secret.txt"), "SECRET", StandardCharsets.UTF_8);
        Path file = write("""
                <?xml version="1.0"?>
                <!DOCTYPE presets [<!ENTITY xxe SYSTEM "%s">]>
                <presets><preset id="01"><band>FM</band><frequency>1</frequency><name>&xxe;</name></preset></presets>
                """.formatted(secret.toUri()));

        try {
            Map<String, NadPreset> presets = NadTunerPresets.load(file);
            assertThat(presets.values().stream().map(NadPreset::getName).toList(), not(hasItem("SECRET")));
        } catch (NadException e) {
            // Rejecting the file is fine too, as long as the entity is not read
            assertThat(e.getMessage(), not(containsString("SECRET")));
        }
    }

    @Test
    void relativePathIsResolvedInConfigFolder() {
        String previous = System.getProperty(OpenHAB.CONFIG_DIR_PROG_ARGUMENT);
        System.setProperty(OpenHAB.CONFIG_DIR_PROG_ARGUMENT, dir().toString());
        try {
            assertThat(NadTunerPresets.resolve("misc/presets.xml"), is(dir().resolve("misc/presets.xml")));
            Path absolute = dir().resolve("x.xml").toAbsolutePath();
            assertThat(NadTunerPresets.resolve(absolute.toString()), is(absolute));
        } finally {
            if (previous == null) {
                System.clearProperty(OpenHAB.CONFIG_DIR_PROG_ARGUMENT);
            } else {
                System.setProperty(OpenHAB.CONFIG_DIR_PROG_ARGUMENT, previous);
            }
        }
    }
}
