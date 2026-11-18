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
import java.nio.FloatBuffer;
import java.util.ArrayList;
import java.util.List;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.junit.jupiter.api.Test;
import org.openhab.voice.glinerhli.internal.model.OnnxRuntimeSupport.ContextClassLoaderScope;
import org.slf4j.LoggerFactory;

import ai.onnxruntime.OnnxTensor;
import ai.onnxruntime.OrtEnvironment;
import ai.onnxruntime.OrtException;

/**
 * Tests for {@link OnnxRuntimeSupport}.
 *
 * @author Florian Hotze - Initial contribution
 */
@NonNullByDefault
class OnnxRuntimeSupportTest {

    @Test
    void setsAndRestoresContextClassLoader() {
        Thread thread = Thread.currentThread();
        ClassLoader previous = thread.getContextClassLoader();
        ClassLoader other = new ClassLoader(null) {
        };
        thread.setContextClassLoader(other);
        try {
            ContextClassLoaderScope scope = OnnxRuntimeSupport.useBundleClassLoader(OnnxRuntimeSupport.class);
            assertSame(OnnxRuntimeSupport.class.getClassLoader(), thread.getContextClassLoader());
            scope.restore();
            assertSame(other, thread.getContextClassLoader());
        } finally {
            thread.setContextClassLoader(previous);
        }
    }

    @Test
    void readsFloatTensor() throws OrtException {
        try (OnnxTensor tensor = OnnxTensor.createTensor(OrtEnvironment.getEnvironment(),
                FloatBuffer.wrap(new float[] { 1.0f, -2.5f, 3.0f }), new long[] { 1, 3 })) {
            assertArrayEquals(new float[] { 1.0f, -2.5f, 3.0f }, OnnxRuntimeSupport.readFloats(tensor));
        }
    }

    @Test
    void closesAllResourcesOnFailureAndSuppressesTheirExceptions() {
        List<String> closed = new ArrayList<>();
        IOException closeFailure = new IOException("close");
        AutoCloseable failing = () -> {
            closed.add("failing");
            throw closeFailure;
        };
        AutoCloseable working = () -> closed.add("working");
        IllegalStateException failure = new IllegalStateException("load");

        OnnxRuntimeSupport.closeOnFailure(failure, failing, null, working);

        assertEquals(List.of("failing", "working"), closed);
        Throwable[] suppressed = failure.getSuppressed();
        assertEquals(1, suppressed.length);
        assertSame(closeFailure, suppressed[0]);
    }

    @Test
    void closesAllResourcesQuietly() {
        List<String> closed = new ArrayList<>();
        AutoCloseable failing = () -> {
            closed.add("failing");
            throw new IOException("close");
        };
        AutoCloseable working = () -> closed.add("working");

        OnnxRuntimeSupport.closeQuietly(LoggerFactory.getLogger(OnnxRuntimeSupportTest.class), failing, null, working);

        assertEquals(List.of("failing", "working"), closed);
    }
}
