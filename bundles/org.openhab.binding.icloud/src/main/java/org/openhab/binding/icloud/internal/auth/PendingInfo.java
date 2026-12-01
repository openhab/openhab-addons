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
package org.openhab.binding.icloud.internal.auth;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;

/**
 * Describes an open challenge for the status text.
 *
 * @param delivery where the code was delivered
 * @param maskedNumber the masked phone number as Apple reports it, only for {@link Delivery#SMS}
 * @param pushSkipped {@code true} if the push was skipped because the Java crypto policy does not allow AES-256
 *
 * @author Simon Spielmann - Initial contribution
 */
@NonNullByDefault
public record PendingInfo(Delivery delivery, @Nullable String maskedNumber, boolean pushSkipped) {

    public PendingInfo(Delivery delivery, @Nullable String maskedNumber) {
        this(delivery, maskedNumber, false);
    }
}
