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
package org.openhab.binding.immich.internal.discovery;

import java.util.Objects;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.atomic.AtomicInteger;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;

/**
 * Creates daemon threads named {@code immich-discovery-N} for parallel Immich discovery.
 *
 * @author Zachary Christiansen - Initial contribution
 */
@NonNullByDefault
final class ImmichDiscoveryThreadFactory implements ThreadFactory {

    private final AtomicInteger sequence = new AtomicInteger(1);

    @Override
    public Thread newThread(@Nullable Runnable runnable) {
        Thread thread = new Thread(Objects.requireNonNull(runnable), "immich-discovery-" + sequence.getAndIncrement());
        thread.setDaemon(true);
        return thread;
    }
}
