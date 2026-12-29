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
 * Holds loaded native model instances, the configuration they were loaded with, and an active consumer count.
 *
 * @param settings settings the models were loaded with
 * @param asrModel active native ASR model instance
 * @param vadModel active native VAD model instance, or null if absent
 * @param consumers reference counter tracking active recognition consumers and preloaded cache retention
 *
 * @author Florian Hotze - Initial contribution
 */
@NonNullByDefault
public record LoadedModels(LoadSettings settings, ParakeetModel asrModel, @Nullable ParakeetModel vadModel,
        AtomicInteger consumers) implements AutoCloseable {

    /**
     * Checks whether these models can be used for the given configuration.
     *
     * @param config the configuration to compare against
     * @return whether the models were loaded with the same model parameters
     */
    public boolean matches(ParakeetSTTConfiguration config) {
        return settings.equals(LoadSettings.of(config));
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

    /**
     * The settings applied when loading models, which require reloading the models when changed.
     */
    public record LoadSettings(String modelName, String vadModelName, int backends, int threads) {
        static LoadSettings of(ParakeetSTTConfiguration config) {
            return new LoadSettings(config.modelName, config.vadModelName, config.backends, config.threads);
        }
    }
}
