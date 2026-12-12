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
 * A classified terminal outcome of a sign-in. Network errors and HTTP 5xx are not reported with this exception.
 *
 * @author Simon Spielmann - Initial contribution
 */
@NonNullByDefault
public class SignInException extends Exception {

    private static final long serialVersionUID = 1L;

    private final SignInFailure failure;
    private final @Nullable String detail;
    private final @Nullable LockReason lock;
    private final boolean temporary;

    /**
     * @param failure the classification
     * @param detail flow name or HTTP status, if the classification has one
     */
    public SignInException(SignInFailure failure, @Nullable String detail) {
        this(failure, detail, null, false);
    }

    /**
     * @param failure the classification
     * @param detail flow name or HTTP status, if the classification has one
     * @param lock the lock reason for {@link SignInFailure#CODE_LOCKED}
     * @param temporary {@code true} if the failure was a network error or HTTP 5xx
     */
    public SignInException(SignInFailure failure, @Nullable String detail, @Nullable LockReason lock,
            boolean temporary) {
        super(failure.name());
        this.failure = failure;
        this.detail = detail;
        this.lock = lock;
        this.temporary = temporary;
    }

    public SignInFailure getFailure() {
        return failure;
    }

    public @Nullable String getDetail() {
        return detail;
    }

    public @Nullable LockReason getLock() {
        return lock;
    }

    public boolean isTemporary() {
        return temporary;
    }
}
