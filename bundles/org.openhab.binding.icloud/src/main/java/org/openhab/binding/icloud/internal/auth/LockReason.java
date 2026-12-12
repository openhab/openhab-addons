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

/**
 * Why Apple locked code delivery or code entry.
 *
 * @author Simon Spielmann - Initial contribution
 */
@NonNullByDefault
public enum LockReason {
    TOO_MANY_CODES_SENT,
    CODE_ENTRY_LOCKED,
    TOO_MANY_CODES_VALIDATED
}
