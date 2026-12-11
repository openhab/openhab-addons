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

import java.io.IOException;
import java.io.InterruptedIOException;
import java.nio.file.DirectoryIteratorException;
import java.nio.file.DirectoryStream;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.util.UUID;

import org.eclipse.jdt.annotation.NonNullByDefault;

/**
 * Keeps downloaded Ring recordings outside the HTML directory served by openHAB.
 *
 * @author Leo Siepel - Initial contribution
 */
@NonNullByDefault
final class RingVideoStorage {
    private static final Path RING_VIDEO = Path.of("ring", "video");

    private final Path publicDirectory;
    private final Path legacyDirectory;
    private final Path defaultDirectory;

    RingVideoStorage(Path configDirectory, Path userDataDirectory) {
        publicDirectory = configDirectory.resolve("html").toAbsolutePath().normalize();
        legacyDirectory = publicDirectory.resolve(RING_VIDEO);
        defaultDirectory = userDataDirectory.resolve(RING_VIDEO).toAbsolutePath().normalize();
    }

    Path resolve(String configuredPath) throws IOException {
        Path directory = configuredPath.isBlank() ? defaultDirectory
                : Path.of(configuredPath).toAbsolutePath().normalize();
        if (legacyDirectory.equals(directory)) {
            directory = defaultDirectory;
        }

        Path resolved = resolveExistingParents(directory);
        if (directory.startsWith(publicDirectory) || resolved.startsWith(resolveExistingParents(publicDirectory))) {
            throw new IOException("Move Ring recordings to a directory outside openHAB's public HTML folder");
        }
        if (Files.exists(resolved) && !Files.isDirectory(resolved)) {
            throw new IOException("Ring recording storage is not a directory: " + directory);
        }
        return resolved;
    }

    void migrateDefaultRecordings() throws IOException {
        if (Files.notExists(legacyDirectory)) {
            return;
        }
        Path expectedLegacyDirectory = resolveExistingParents(publicDirectory).resolve(RING_VIDEO);
        if (!legacyDirectory.toRealPath().equals(expectedLegacyDirectory)) {
            throw new IOException("Move Ring recordings manually and remove the public link: " + legacyDirectory);
        }
        Path target = resolve("");
        Files.createDirectories(target);

        try (DirectoryStream<Path> recordings = Files.newDirectoryStream(legacyDirectory, "*.mp4")) {
            for (Path recording : recordings) {
                if (Thread.currentThread().isInterrupted()) {
                    throw new InterruptedIOException();
                }
                if (!Files.isRegularFile(recording, LinkOption.NOFOLLOW_LINKS)) {
                    continue;
                }
                String filename = recording.getFileName().toString();
                try {
                    Files.move(recording, target.resolve(filename));
                } catch (FileAlreadyExistsException e) {
                    String name = filename.substring(0, filename.length() - ".mp4".length());
                    Files.move(recording, target.resolve(name + "-migrated-" + UUID.randomUUID() + ".mp4"));
                }
            }
        } catch (DirectoryIteratorException e) {
            throw new IOException("Unable to read the legacy recording directory: " + legacyDirectory, e);
        }
    }

    private static Path resolveExistingParents(Path path) throws IOException {
        try {
            return path.toRealPath();
        } catch (NoSuchFileException e) {
            Path parent = path.getParent();
            if (parent == null) {
                throw e;
            }
            return resolveExistingParents(parent).resolve(path.getFileName());
        }
    }
}
