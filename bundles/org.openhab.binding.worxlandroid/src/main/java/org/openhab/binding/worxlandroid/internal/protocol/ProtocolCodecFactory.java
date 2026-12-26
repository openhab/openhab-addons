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
package org.openhab.binding.worxlandroid.internal.protocol;

import org.eclipse.jdt.annotation.NonNullByDefault;

/**
 * Factory selecting the appropriate {@link ProtocolCodec} for a Positec mower's protocol version.
 *
 * @author Pauli Anttila - Initial contribution
 */
@NonNullByDefault
public final class ProtocolCodecFactory {
    private static final Protocol0Codec PROTOCOL_0 = new Protocol0Codec();
    private static final Protocol1Codec PROTOCOL_1 = new Protocol1Codec();

    private ProtocolCodecFactory() {
    }

    public static ProtocolCodec forProtocol(int protocol) {
        return protocol == 0 ? PROTOCOL_0 : PROTOCOL_1;
    }
}
