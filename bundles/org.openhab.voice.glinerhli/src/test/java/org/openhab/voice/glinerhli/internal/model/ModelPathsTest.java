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

import static org.junit.jupiter.api.Assertions.*;

import java.io.IOException;
import java.nio.file.Path;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.junit.jupiter.api.Test;

/**
 * Tests for {@link ModelPaths}.
 *
 * @author Florian Hotze - Initial contribution
 */
@NonNullByDefault
class ModelPathsTest {

    @Test
    void normalizesRelativePaths() throws IOException {
        assertEquals("onnx/model.onnx", ModelPaths.normalizeRelativePath(" onnx\\model.onnx "));
        assertThrows(IOException.class, () -> ModelPaths.normalizeRelativePath(""));
        assertThrows(IOException.class, () -> ModelPaths.normalizeRelativePath("/etc/passwd"));
        assertThrows(IOException.class, () -> ModelPaths.normalizeRelativePath("onnx/../../model.onnx"));
    }

    @Test
    void resolvesOnlyChildrenOfTheBaseDirectory() throws IOException {
        Path base = Path.of("models", "gliner");
        assertEquals(base.toAbsolutePath().normalize().resolve("onnx/model.onnx"),
                ModelPaths.resolveSafeChild(base, "onnx/model.onnx"));
        assertThrows(IOException.class, () -> ModelPaths.resolveSafeChild(base, "../embedding/model.onnx"));
    }
}
