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
package org.openhab.binding.tplinksmarthome.internal.transport;

import java.io.IOException;
import java.io.InterruptedIOException;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeoutException;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jetty.client.ContentResponse;
import org.eclipse.jetty.client.Request;
import org.openhab.binding.tplinksmarthome.internal.ConnectionClosedException;

/**
 * Sends the HTTP requests of a transport, and stops them for good when the transport is closed.
 * <p>
 * The closed check and the registration of a request happen under one lock. {@link #close()} sets the closed flag
 * and takes the registered requests under the same lock, then aborts them. So no request is dispatched after
 * {@link #close()} returns: a later request fails the check, and an earlier one is aborted, which Jetty honors before
 * it dispatches the request. A request already on its way is aborted too, so its reply is dropped. {@link #close()}
 * doesn't wait for a request in progress.
 *
 * @author Christopher Smith - Initial contribution
 */
@NonNullByDefault
public class RequestGate {

    private final Set<Request> inFlight = new HashSet<>();
    private boolean closed;

    /**
     * Sends the request and waits for the response.
     *
     * @throws ConnectionClosedException if the gate was closed before or while the request was sent
     * @throws InterruptedIOException if the thread was interrupted, with the interrupt flag restored
     * @throws IOException if the request failed or timed out
     */
    public ContentResponse send(Request request) throws IOException {
        synchronized (inFlight) {
            if (closed) {
                throw new ConnectionClosedException();
            }
            inFlight.add(request);
        }
        try {
            return request.send();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new InterruptedIOException("Interrupted while waiting for the device");
        } catch (TimeoutException e) {
            throw new IOException("Timeout waiting for the device", e);
        } catch (ExecutionException e) {
            if (request.getAbortCause() instanceof ConnectionClosedException) {
                throw new ConnectionClosedException();
            }
            final Throwable cause = e.getCause();
            throw new IOException(cause != null ? cause.getMessage() : e.getMessage(), e);
        } finally {
            synchronized (inFlight) {
                inFlight.remove(request);
            }
        }
    }

    /**
     * Refuses all later requests and aborts the ones in progress.
     */
    public void close() {
        final List<Request> aborted;
        synchronized (inFlight) {
            closed = true;
            aborted = List.copyOf(inFlight);
            inFlight.clear();
        }
        // Each of these was registered before closing. Jetty doesn't dispatch a request that was aborted before it
        // was processed, so it doesn't matter whether its send() was already called.
        aborted.forEach(request -> request.abort(new ConnectionClosedException()));
    }
}
