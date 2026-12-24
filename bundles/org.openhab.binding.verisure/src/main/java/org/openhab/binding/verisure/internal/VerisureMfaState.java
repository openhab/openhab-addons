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
package org.openhab.binding.verisure.internal;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;

/**
 * Progress of a multi-factor authentication. It is owned by the bridge handler, since a new session is created
 * when the user enters the verification code in the bridge configuration.
 *
 * @author Jan Gustafsson - Initial contribution
 */
@NonNullByDefault
public class VerisureMfaState {

    public enum Status {
        NOT_REQUIRED,
        CODE_REQUESTED,
        CODE_REJECTED,
        REQUEST_FAILED
    }

    private Status status = Status.NOT_REQUIRED;
    private String userName = "";
    private String destination = "";
    // A code that was configured before the current code was requested, or that was rejected
    private String usedCode = "";
    private boolean previousCodeRejected;

    public synchronized Status getStatus() {
        return status;
    }

    /**
     * @return the masked phone number or e-mail address the code was sent to
     */
    public synchronized String getDestination() {
        return destination;
    }

    /**
     * @return true if the current code was requested because the previous one was rejected
     */
    public synchronized boolean isPreviousCodeRejected() {
        return previousCodeRejected;
    }

    public synchronized boolean isCodeRequested(String userName) {
        return status == Status.CODE_REQUESTED && this.userName.equals(userName);
    }

    /**
     * @return true if the configured code was entered after the current code was requested
     */
    public synchronized boolean isNewCode(@Nullable String code) {
        return code != null && !code.isBlank() && !code.trim().equals(usedCode);
    }

    public synchronized void codeRequested(String userName, @Nullable String configuredCode, String destination) {
        this.previousCodeRejected = status == Status.CODE_REJECTED;
        this.status = Status.CODE_REQUESTED;
        this.userName = userName;
        this.destination = destination;
        this.usedCode = configuredCode == null ? "" : configuredCode.trim();
    }

    public synchronized void codeRejected(String code) {
        this.status = Status.CODE_REJECTED;
        this.usedCode = code.trim();
    }

    public synchronized void requestFailed() {
        this.status = Status.REQUEST_FAILED;
    }

    public synchronized void codeAccepted() {
        this.status = Status.NOT_REQUIRED;
        this.destination = "";
        this.previousCodeRejected = false;
    }

    /**
     * Makes the next login request a new code.
     */
    public synchronized void restart() {
        if (status == Status.CODE_REQUESTED) {
            status = Status.NOT_REQUIRED;
        }
    }
}
