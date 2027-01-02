/*
 * Copyright (c) 2010-2027 Contributors to the openHAB project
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

import java.util.concurrent.Future;
import java.util.function.BooleanSupplier;
import java.util.function.Function;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;

/**
 * The {@link MediaRendererSearch} searches for the MediaRenderer of a TV if only other devices of it were found. jUPnP
 * drops a device whose description cannot be read, and the TV may not announce it again for a long time.
 *
 * @author Martin Littkovsky - Initial contribution
 */
@NonNullByDefault
class MediaRendererSearch {

    private final Function<Runnable, Future<?>> afterAnnouncements;
    private final BooleanSupplier missing;
    private final Runnable search;
    private @Nullable Future<?> queuedSearch;
    private boolean cancelled;

    MediaRendererSearch(Function<Runnable, Future<?>> afterAnnouncements, BooleanSupplier missing, Runnable search) {
        this.afterAnnouncements = afterAnnouncements;
        this.missing = missing;
        this.search = search;
    }

    void devicesChecked() {
        if (missing.getAsBoolean()) {
            queueSearch();
        }
    }

    /**
     * Final, so that a check still running for a disposed handler cannot queue a search after a restart.
     */
    synchronized void cancel() {
        cancelled = true;
        Future<?> queuedSearch = this.queuedSearch;
        if (queuedSearch != null) {
            queuedSearch.cancel(false);
        }
    }

    private synchronized void queueSearch() {
        if (!cancelled && queuedSearch == null) {
            queuedSearch = afterAnnouncements.apply(this::searchIfStillMissing);
        }
    }

    private void searchIfStillMissing() {
        synchronized (this) {
            queuedSearch = null;
            if (cancelled) {
                return;
            }
        }
        if (missing.getAsBoolean()) {
            search.run();
        }
    }
}
