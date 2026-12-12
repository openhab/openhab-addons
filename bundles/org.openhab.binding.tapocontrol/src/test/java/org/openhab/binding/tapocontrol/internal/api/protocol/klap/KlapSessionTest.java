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
package org.openhab.binding.tapocontrol.internal.api.protocol.klap;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Arrays;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jetty.client.ContentResponse;
import org.eclipse.jetty.http.HttpFields;
import org.junit.jupiter.api.Test;
import org.openhab.binding.tapocontrol.internal.api.TapoConnectorInterface;
import org.openhab.binding.tapocontrol.internal.helpers.TapoErrorHandler;

/**
 * Tests the session lifetime that {@link KlapSession} takes from the handshake1 cookie.
 *
 * @author Christopher Smith - Initial contribution
 */
@NonNullByDefault
class KlapSessionTest {

    private static final long DAY_MS = 86_400_000L;

    private final KlapSession session;

    KlapSessionTest() {
        TapoConnectorInterface connector = mock(TapoConnectorInterface.class);
        when(connector.getThingUID()).thenReturn("tapocontrol:p100:test");
        session = new KlapSession(new KlapProtocol(connector));
    }

    @Test
    void sessionExpiresAfterCookieTimeoutInSeconds() throws Exception {
        long before = System.currentTimeMillis();
        session.setSession(handshake1Response("TP_SESSIONID=ABC123;TIMEOUT=86400"));
        long after = System.currentTimeMillis();

        assertTrue(session.expireAt() >= before + DAY_MS && session.expireAt() <= after + DAY_MS,
                "expireAt " + session.expireAt() + " is not one day after " + before);
        assertFalse(session.isExpired());
    }

    @Test
    void sessionShorterThanRenewMarginIsExpired() throws Exception {
        session.setSession(handshake1Response("TP_SESSIONID=ABC123;TIMEOUT=30"));

        assertTrue(session.isExpired());
    }

    private ContentResponse handshake1Response(String cookie) throws NoSuchAlgorithmException, TapoErrorHandler {
        byte[] remoteSeed = new byte[16];
        Arrays.fill(remoteSeed, (byte) 7);
        // no credentials are set, so the auth hash is empty
        MessageDigest sha256 = MessageDigest.getInstance("SHA-256");
        sha256.update(session.getLocalSeed());
        sha256.update(remoteSeed);
        byte[] serverHash = sha256.digest();

        byte[] content = new byte[remoteSeed.length + serverHash.length];
        System.arraycopy(remoteSeed, 0, content, 0, remoteSeed.length);
        System.arraycopy(serverHash, 0, content, remoteSeed.length, serverHash.length);

        ContentResponse response = mock(ContentResponse.class);
        when(response.getHeaders()).thenReturn(HttpFields.build().add("Set-Cookie", cookie));
        when(response.getContent()).thenReturn(content);
        return response;
    }
}
