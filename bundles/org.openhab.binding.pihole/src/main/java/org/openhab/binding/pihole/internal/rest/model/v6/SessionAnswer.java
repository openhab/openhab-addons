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
package org.openhab.binding.pihole.internal.rest.model.v6;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;

/**
 * @author Gaël L'hopital - Initial contribution
 */
@NonNullByDefault
public record SessionAnswer(@Nullable Session session, double took) {
    public record Session(boolean valid, boolean totp, @Nullable String sid, @Nullable String csrf, int validity,
            @Nullable String message) {
        public int cautiousValidity() {
            return validity / 3 * 2;
        }
    }
}
