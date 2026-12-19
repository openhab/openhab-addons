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
package org.openhab.persistence.mvstore.internal;

import java.util.Locale;
import java.util.Map;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.slf4j.Logger;

/**
 * Configuration for {@link MvStorePersistenceService}.
 *
 * @author Pauli Anttila - Initial contribution
 */
@NonNullByDefault
class MvStoreConfiguration {

    static final String CONFIG_COMMIT_INTERVAL = "commitInterval";
    static final String CONFIG_COMPRESSION = "compression";
    static final int DEFAULT_COMMIT_INTERVAL = 5;
    static final Compression DEFAULT_COMPRESSION = Compression.LZF;

    enum Compression {
        NONE,
        LZF,
        DEFLATE
    }

    final int commitInterval;
    final Compression compression;

    MvStoreConfiguration(int commitInterval, Compression compression) {
        this.commitInterval = commitInterval;
        this.compression = compression;
    }

    static MvStoreConfiguration from(@Nullable Map<String, Object> config, Logger logger) {
        if (config == null) {
            return new MvStoreConfiguration(DEFAULT_COMMIT_INTERVAL, DEFAULT_COMPRESSION);
        }
        int commitInterval = parseCommitInterval(config.get(CONFIG_COMMIT_INTERVAL), logger);
        Compression compression = parseCompression(config.get(CONFIG_COMPRESSION), logger);
        return new MvStoreConfiguration(commitInterval, compression);
    }

    private static int parseCommitInterval(@Nullable Object raw, Logger logger) {
        if (raw == null) {
            return DEFAULT_COMMIT_INTERVAL;
        }
        int parsed;
        if (raw instanceof Number number) {
            parsed = number.intValue();
        } else {
            try {
                parsed = Integer.parseInt(raw.toString().trim());
            } catch (NumberFormatException e) {
                logger.warn("Invalid {} value '{}', falling back to default {}", CONFIG_COMMIT_INTERVAL, raw,
                        DEFAULT_COMMIT_INTERVAL);
                return DEFAULT_COMMIT_INTERVAL;
            }
        }
        if (parsed < 0) {
            logger.warn("Negative {} value '{}', clamping to 0", CONFIG_COMMIT_INTERVAL, parsed);
            return 0;
        }
        return parsed;
    }

    private static Compression parseCompression(@Nullable Object raw, Logger logger) {
        if (raw == null) {
            return DEFAULT_COMPRESSION;
        }
        String value = raw.toString().trim().toUpperCase(Locale.ROOT);
        if (value.isEmpty()) {
            return DEFAULT_COMPRESSION;
        }
        try {
            return Compression.valueOf(value);
        } catch (IllegalArgumentException e) {
            logger.warn("Invalid {} value '{}', falling back to default {}", CONFIG_COMPRESSION, raw,
                    DEFAULT_COMPRESSION);
            return DEFAULT_COMPRESSION;
        }
    }
}
