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
package org.openhab.binding.net.internal;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;

/**
 * Immutable representation of a received data frame from any source bridge or rule action.
 *
 * @param rawBytes raw received bytes
 * @param payload decoded string representation of the payload
 * @param sourceAddress optional remote peer IP/host
 * @param sourceMetadata optional extra source info (e.g. HTTP request path)
 * @param protocol protocol identifier (UDP, TCP, HTTP, ACTION)
 *
 * @author Pauli Anttila - Initial contribution
 */
@NonNullByDefault
public record ReceivedFrame(byte[] rawBytes, String payload, @Nullable String sourceAddress,
        @Nullable String sourceMetadata, String protocol) {
}
