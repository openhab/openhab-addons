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
package org.openhab.io.unifiedpush.internal.rest;

import org.openhab.io.unifiedpush.internal.push.PushResult;

/**
 * Result of a test notification. Only the outcome and the HTTP status of the push service are returned, never its
 * response body.
 *
 * @author Dominik Heidinger - Initial contribution
 */
public class TestResultDTO {

    public String outcome;
    /** HTTP status of the push service, 0 if no request was answered. */
    public int status;
    public String detail;

    public TestResultDTO(PushResult result) {
        outcome = result.outcome().name();
        status = result.status();
        detail = result.detail();
    }
}
