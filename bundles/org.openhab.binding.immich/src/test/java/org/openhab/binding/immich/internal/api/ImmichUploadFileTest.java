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
package org.openhab.binding.immich.internal.api;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.is;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.time.Instant;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Tests for {@link ImmichUploadFile} path validation.
 *
 * @author Zachary Christiansen - Initial contribution
 */
@NonNullByDefault
public class ImmichUploadFileTest {

    @TempDir
    public @NonNullByDefault({}) Path tempDir;

    @Test
    public void rejectsBlankPath() {
        assertThrows(IllegalArgumentException.class, () -> ImmichUploadFile.from(""));
        assertThrows(IllegalArgumentException.class, () -> ImmichUploadFile.from("   "));
    }

    @Test
    public void rejectsRelativePath() {
        assertThrows(IllegalArgumentException.class, () -> ImmichUploadFile.from("doorbell.jpg"));
    }

    @Test
    public void rejectsMissingFile() {
        Path missing = tempDir.resolve("missing.jpg");
        assertThrows(IllegalArgumentException.class, () -> ImmichUploadFile.from(missing.toString()));
    }

    @Test
    public void rejectsDirectory() {
        assertThrows(IllegalArgumentException.class, () -> ImmichUploadFile.from(tempDir.toString()));
    }

    @Test
    public void readsFilenameSizeAndUtcMtime() throws Exception {
        Path file = tempDir.resolve("doorbell.jpg");
        Files.writeString(file, "photo");
        Files.setLastModifiedTime(file, FileTime.from(Instant.parse("2006-01-02T15:04:05Z")));

        ImmichUploadFile upload = ImmichUploadFile.from(file.toAbsolutePath().toString());

        assertThat(upload.filename(), is("doorbell.jpg"));
        assertThat(upload.size(), is(5L));
        assertThat(upload.deviceAssetId(), is("doorbell.jpg-5"));
        assertThat(upload.isoTimestamp(), is("2006-01-02T15:04:05.000Z"));
    }
}
