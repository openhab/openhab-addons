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
package org.openhab.binding.homeconnectdirect.internal.service.websocket;

import static org.openhab.binding.homeconnectdirect.internal.HomeConnectDirectBindingConstants.BINDING_NATIVE_LIBS_PATH;

import java.io.IOException;
import java.lang.management.ManagementFactory;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Configures where and how Conscrypt extracts its native library.
 * <p>
 * By default, Conscrypt extracts the library to {@code java.io.tmpdir}, loads it and deletes the file right away. The
 * JVM keeps the deleted file mapped, which tools like needrestart (Ubuntu) report as a library replaced by an update,
 * so openHAB gets restarted after every apt run.
 * <p>
 * Instead, the library is extracted to the binding's userdata folder and kept while openHAB is running. Conscrypt
 * removes it on a regular JVM exit (deleteOnExit); files left behind by a crash are removed on the next start.
 * <p>
 * {@link #prepare()} must be called before the first Conscrypt class is initialized. Properties set by the user
 * (-D...) are respected.
 *
 * @author Jonas Brüstel - Initial contribution
 */
@NonNullByDefault
final class ConscryptNativeLibrarySetup {

    private static final String WORK_DIR_PROPERTY = "org.conscrypt.native.workdir";
    private static final String DELETE_LIB_PROPERTY = "org.conscrypt.native.deleteLibAfterLoading";
    private static final String LIBRARY_GLOB = "*conscrypt*";

    private ConscryptNativeLibrarySetup() {
    }

    static void prepare() {
        Logger logger = LoggerFactory.getLogger(ConscryptNativeLibrarySetup.class);
        try {
            if (System.getProperty(WORK_DIR_PROPERTY) == null) {
                Path workDir = Path.of(BINDING_NATIVE_LIBS_PATH);
                Files.createDirectories(workDir);
                deleteStaleLibraries(workDir, logger);
                System.setProperty(WORK_DIR_PROPERTY, workDir.toAbsolutePath().toString());
            }
            if (System.getProperty(DELETE_LIB_PROPERTY) == null) {
                System.setProperty(DELETE_LIB_PROPERTY, Boolean.FALSE.toString());
            }
        } catch (IOException | RuntimeException e) {
            // Conscrypt falls back to its defaults
            logger.warn("Could not prepare Conscrypt native library folder: {}", e.getMessage());
        }
    }

    /**
     * Deletes libraries extracted before this JVM was started. The library loaded by the running JVM (e.g. when only
     * the binding is restarted) is newer and therefore never touched.
     */
    private static void deleteStaleLibraries(Path workDir, Logger logger) throws IOException {
        long jvmStartTime = ManagementFactory.getRuntimeMXBean().getStartTime();
        try (DirectoryStream<Path> libraries = Files.newDirectoryStream(workDir, LIBRARY_GLOB)) {
            for (Path library : libraries) {
                try {
                    if (Files.isRegularFile(library) && Files.getLastModifiedTime(library).toMillis() < jvmStartTime) {
                        Files.delete(library);
                        logger.debug("Deleted stale Conscrypt native library {}", library);
                    }
                } catch (IOException e) {
                    logger.debug("Could not delete stale Conscrypt native library {}: {}", library, e.getMessage());
                }
            }
        }
    }
}
