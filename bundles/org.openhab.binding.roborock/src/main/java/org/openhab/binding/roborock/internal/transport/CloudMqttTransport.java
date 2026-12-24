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
package org.openhab.binding.roborock.internal.transport;

import java.io.UnsupportedEncodingException;
import java.security.SecureRandom;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.openhab.binding.roborock.internal.RoborockAccountHandler;
import org.openhab.binding.roborock.internal.RoborockBindingConstants;
import org.openhab.binding.roborock.internal.util.RequestCorrelationTracker;

/**
 * Cloud-backed command transport using existing MQTT bridge behavior.
 *
 * @author Maciej Pham - Initial contribution
 * @author Leo Siepel - Use a fresh key for each map request
 */
@NonNullByDefault
public class CloudMqttTransport implements RoborockCommandTransport {

    private final RoborockAccountHandler accountHandler;
    private final String duid;
    private final RequestCorrelationTracker requestCorrelationTracker;
    private String localKey = "";
    private final boolean b01;
    private final boolean q7;
    private final boolean q10;
    private final SecureRandom secureRandom = new SecureRandom();

    public CloudMqttTransport(RoborockAccountHandler accountHandler, String duid,
            RequestCorrelationTracker requestCorrelationTracker, boolean b01, boolean q7, boolean q10) {
        this.accountHandler = accountHandler;
        this.duid = duid;
        this.requestCorrelationTracker = requestCorrelationTracker;
        this.b01 = b01;
        this.q7 = q7;
        this.q10 = q10;
    }

    @Override
    public int sendCommand(String method, String params, int requestId) throws UnsupportedEncodingException {
        if (b01 && q7) {
            return accountHandler.sendB01RPCCommand(method, params, duid, localKey, requestId);
        } else if (b01 && q10) {
            // q10 b01 vacuums don't use RPCCommands.
            return -1;
        }

        byte[] requestNonce = new byte[RoborockBindingConstants.AES_BLOCK_SIZE];
        secureRandom.nextBytes(requestNonce);

        // The V1 map response uses this nonce as its AES key and a protocol-defined zero IV.
        if (RoborockBindingConstants.COMMAND_GET_MAP.equals(method)
                && !requestCorrelationTracker.setMapKey(requestId, requestNonce)) {
            return -1;
        }

        return accountHandler.sendRPCCommand(method, params, duid, localKey, requestNonce, requestId);
    }

    @Override
    public void updateContext(@Nullable String localKey, @Nullable String localHost, int localPort,
            @Nullable String endpointPrefix) {
        this.localKey = localKey == null ? "" : localKey;
    }
}
