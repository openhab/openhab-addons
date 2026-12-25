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
package org.openhab.binding.samsungtv.internal.handler;

import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;

import org.eclipse.jdt.annotation.NonNullByDefault;

/**
 * The {@link MediaRendererSearch} asks a TV for its MediaRenderer if only other devices of the TV were found. jUPnP
 * drops a device whose description cannot be read, and the TV may not announce it again for a long time.
 *
 * @author Martin Littkovsky - Initial contribution
 */
@NonNullByDefault
class MediaRendererSearch {

    private final AtomicBoolean queued = new AtomicBoolean();
    private final Consumer<Runnable> afterAnnouncements;
    private final BooleanSupplier missing;
    private final Runnable search;

    MediaRendererSearch(Consumer<Runnable> afterAnnouncements, BooleanSupplier missing, Runnable search) {
        this.afterAnnouncements = afterAnnouncements;
        this.missing = missing;
        this.search = search;
    }

    void devicesChecked() {
        if (missing.getAsBoolean() && queued.compareAndSet(false, true)) {
            afterAnnouncements.accept(this::searchIfStillMissing);
        }
    }

    private void searchIfStillMissing() {
        queued.set(false);
        if (missing.getAsBoolean()) {
            search.run();
        }
    }
}
