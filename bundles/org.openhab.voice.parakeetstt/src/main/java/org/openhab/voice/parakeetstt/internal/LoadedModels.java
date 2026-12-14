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

import java.util.concurrent.atomic.AtomicInteger;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;

import io.github.jvoiceproject.parakeet.ParakeetModel;

/**
 * Holds loaded native model instances, their configuration signature, and an active consumer count.
 *
 * @param modelName name of the loaded ASR model
 * @param vadModelName name of the loaded VAD model, if configured separately
 * @param backends number of execution backends configured
 * @param threads number of worker threads configured
 * @param asrModel active native ASR model instance
 * @param vadModel active native VAD model instance, or null if absent
 * @param consumers reference counter tracking active recognition consumers and preloaded cache retention
 *
 * @author Florian Hotze - Initial contribution
 */
@NonNullByDefault
record LoadedModels(String modelName, String vadModelName, int backends, int threads, ParakeetModel asrModel,
        @Nullable ParakeetModel vadModel, AtomicInteger consumers) implements AutoCloseable {

    /**
     * Checks whether these loaded models match the given configuration and remain open.
     *
     * @param cfg the configuration to compare against
     * @return true if this model instance matches the configuration and is open, false otherwise
     */
    boolean matches(ParakeetSTTConfiguration cfg) {
        ParakeetModel localVadModel = vadModel;
        return modelName.equals(cfg.modelName) && vadModelName.equals(cfg.vadModelName) && backends == cfg.backends
                && threads == cfg.threads && !asrModel.isClosed()
                && (localVadModel == null || !localVadModel.isClosed());
    }

    @Override
    public void close() {
        ParakeetModel localVadModel = vadModel;
        try {
            if (localVadModel != null) {
                localVadModel.close();
            }
        } finally {
            asrModel.close();
        }
    }
}
