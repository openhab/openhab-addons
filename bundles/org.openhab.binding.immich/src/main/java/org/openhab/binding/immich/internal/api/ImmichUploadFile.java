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

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;

import org.eclipse.jdt.annotation.NonNullByDefault;

/**
 * A local regular file that can be uploaded to Immich.
 *
 * @author Zachary Christiansen - Initial contribution
 */
@NonNullByDefault
public record ImmichUploadFile(Path path, String filename, long size, Instant modifiedAt) {

    private static final DateTimeFormatter IMMICH_TIMESTAMP = DateTimeFormatter
            .ofPattern("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'").withZone(ZoneOffset.UTC);

    public static ImmichUploadFile from(String path) {
        if (path.isBlank()) {
            throw new IllegalArgumentException("Upload path is required");
        }
        Path file = Path.of(path);
        if (!file.isAbsolute()) {
            throw new IllegalArgumentException("Upload path must be absolute: " + path);
        }
        if (!Files.exists(file)) {
            throw new IllegalArgumentException("Upload file does not exist: " + file);
        }
        if (!Files.isRegularFile(file)) {
            throw new IllegalArgumentException("Upload path is not a regular file: " + file);
        }
        if (!Files.isReadable(file)) {
            throw new IllegalArgumentException("Upload file is not readable: " + file);
        }
        Path fileName = file.getFileName();
        if (fileName == null) {
            throw new IllegalArgumentException("Upload path is not a regular file: " + file);
        }
        try {
            return new ImmichUploadFile(file, fileName.toString(), Files.size(file),
                    Files.getLastModifiedTime(file).toInstant());
        } catch (IOException e) {
            throw new IllegalArgumentException("Upload file is not readable: " + file, e);
        }
    }

    public String deviceAssetId() {
        return filename + "-" + size;
    }

    public String isoTimestamp() {
        return IMMICH_TIMESTAMP.format(modifiedAt);
    }
}
