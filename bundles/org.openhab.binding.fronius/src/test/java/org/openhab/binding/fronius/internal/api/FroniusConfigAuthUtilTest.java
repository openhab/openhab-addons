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
package org.openhab.binding.fronius.internal.api;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.RETURNS_SELF;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.net.URI;
import java.util.concurrent.atomic.AtomicBoolean;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jetty.client.HttpClient;
import org.eclipse.jetty.client.Request;
import org.eclipse.jetty.client.Response;
import org.eclipse.jetty.client.Result;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

/**
 * Tests that {@link FroniusConfigAuthUtil} does not swallow the interruption of a login.
 *
 * @author Abd Alrahman Qaroot - Initial contribution
 */
@NonNullByDefault
public class FroniusConfigAuthUtilTest {

    @Test
    @Timeout(30)
    public void interruptedLoginKeepsTheInterruptFlag() {
        HttpClient httpClient = mock(HttpClient.class);
        Request request = mock(Request.class, RETURNS_SELF);
        when(httpClient.newRequest(any(URI.class))).thenReturn(request);
        AtomicBoolean interrupted = new AtomicBoolean();
        doAnswer(invocation -> {
            if (interrupted.compareAndSet(false, true)) {
                Thread.currentThread().interrupt();
            } else {
                Response.CompleteListener listener = invocation.getArgument(0);
                listener.onComplete(mock(Result.class));
            }
            return null;
        }).when(request).send(any());
        FroniusConfigApiEndpoint endpoint = new FroniusConfigApiEndpoint(URI.create("http://inverter"), "SHA-256",
                "user", "password");

        try {
            assertThrows(FroniusCommunicationException.class,
                    () -> FroniusConfigAuthUtil.login(httpClient, endpoint, 1000));
            assertTrue(Thread.currentThread().isInterrupted());
        } finally {
            Thread.interrupted();
        }
    }
}
