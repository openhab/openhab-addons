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
package org.openhab.voice.glinerhli.internal.model;

import java.io.IOException;
import java.nio.file.Path;

import org.eclipse.jdt.annotation.NonNullByDefault;

/**
 * Validation of model file paths taken from configuration or model metadata, which must stay inside their model
 * directory.
 *
 * @author Florian Hotze - Initial contribution
 */
@NonNullByDefault
public final class ModelPaths {

    private ModelPaths() {
    }

    /**
     * Normalizes a relative model path to forward slashes.
     *
     * @throws IOException if the path is empty, absolute, or contains {@code ..}
     */
    public static String normalizeRelativePath(String rawPath) throws IOException {
        String trimmed = rawPath.trim().replace('\\', '/');
        if (trimmed.isEmpty() || trimmed.startsWith("/") || trimmed.contains("..")) {
            throw new IOException("Invalid relative model path: " + rawPath);
        }
        return trimmed;
    }

    /**
     * Resolves a relative path against the base directory.
     *
     * @throws IOException if the resolved path is outside the base directory
     */
    public static Path resolveSafeChild(Path baseDir, String relativePath) throws IOException {
        Path normalizedBase = baseDir.toAbsolutePath().normalize();
        Path resolved = normalizedBase.resolve(relativePath).normalize();
        if (!resolved.startsWith(normalizedBase)) {
            throw new IOException("Resolved path escapes model directory: " + relativePath);
        }
        return resolved;
    }
}
