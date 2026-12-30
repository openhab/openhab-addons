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
package org.openhab.binding.mielecloud.internal.handler;

import org.eclipse.jdt.annotation.NonNullByDefault;

/**
 * {@link RuntimeException} indicating that a command was not sent because its deadline passed while it waited.
 *
 * @author Lukas Brinias - Initial contribution
 */
@NonNullByDefault
final class CommandExpiredException extends RuntimeException {
    private static final long serialVersionUID = 1L;

    CommandExpiredException(String message) {
        super(message);
    }
}
