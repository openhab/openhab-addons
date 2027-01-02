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
package org.openhab.voice.parakeetstt.internal;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;

/**
 * Creates GGUF model files containing only header metadata for tests.
 *
 * @author Florian Hotze - Initial contribution
 */
@NonNullByDefault
final class GgufTestFiles {
    private GgufTestFiles() {
    }

    /**
     * Creates a GGUF file with the given metadata in the given directory.
     */
    static Path create(Path dir, String filename, @Nullable String name, @Nullable String architecture,
            @Nullable List<String> languages) throws IOException {
        ByteBuffer buf = ByteBuffer.allocate(8192).order(ByteOrder.LITTLE_ENDIAN);
        buf.putInt(0x46554747); // "GGUF"
        buf.putInt(3); // version
        buf.putLong(0L); // tensor count
        int kvCount = (name != null ? 1 : 0) + (architecture != null ? 1 : 0) + (languages != null ? 1 : 0);
        buf.putLong(kvCount);

        if (architecture != null) {
            writeStringKv(buf, "general.architecture", architecture);
        }
        if (name != null) {
            writeStringKv(buf, "general.name", name);
        }
        if (languages != null) {
            byte[] keyBytes = "general.languages".getBytes(StandardCharsets.UTF_8);
            buf.putLong(keyBytes.length);
            buf.put(keyBytes);
            buf.putInt(9); // ARRAY
            buf.putInt(8); // TYPE_STRING
            buf.putLong(languages.size());
            for (String lang : languages) {
                byte[] langBytes = lang.getBytes(StandardCharsets.UTF_8);
                buf.putLong(langBytes.length);
                buf.put(langBytes);
            }
        }
        byte[] bytes = new byte[buf.position()];
        buf.flip();
        buf.get(bytes);
        Path path = dir.resolve(filename);
        Files.write(path, bytes);
        return path;
    }

    private static void writeStringKv(ByteBuffer buf, String key, String value) {
        byte[] keyBytes = key.getBytes(StandardCharsets.UTF_8);
        buf.putLong(keyBytes.length);
        buf.put(keyBytes);
        buf.putInt(8); // STRING
        byte[] valBytes = value.getBytes(StandardCharsets.UTF_8);
        buf.putLong(valBytes.length);
        buf.put(valBytes);
    }
}
