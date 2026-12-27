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
package org.openhab.binding.tplinksmarthome.internal;

import java.io.IOException;
import java.io.InterruptedIOException;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.LongSupplier;
import java.util.function.Supplier;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.eclipse.jetty.client.HttpClient;
import org.openhab.binding.tplinksmarthome.internal.KlapDiscovery.Device;
import org.openhab.binding.tplinksmarthome.internal.KlapDiscovery.Login;
import org.openhab.binding.tplinksmarthome.internal.klap.KlapTransport;
import org.openhab.binding.tplinksmarthome.internal.klap.TPLinkCredentials;
import org.openhab.binding.tplinksmarthome.internal.transport.DeviceTransport;
import org.openhab.binding.tplinksmarthome.internal.transport.TransportAuthenticationException;
import org.openhab.binding.tplinksmarthome.internal.transport.aes.AesTransport;
import org.openhab.binding.tplinksmarthome.internal.transport.tpap.TpapTransport;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.google.gson.JsonElement;
import com.google.gson.JsonParseException;
import com.google.gson.JsonParser;

/**
 * Connection to a device on firmware that secures the local protocol, which needs the TP-Link account.
 * <p>
 * Before the first command, and again after the device rejected the login, the connection asks the device on UDP
 * port 20002 which protocol it speaks. Kasa devices that speak the Kasa JSON use KLAP. Newer hardware revisions of
 * some Kasa models speak TP-Link's SMART JSON over KLAP, AES or TPAP, depending on firmware; their commands are
 * translated by {@link SmartCommands}. If the device doesn't answer the query, the connection uses the Kasa JSON over
 * KLAP, as most secured Kasa devices do.
 *
 * @author Christopher Smith - Initial contribution
 */
@NonNullByDefault
public class SecuredConnection extends Connection {

    /**
     * Devices set up in the Kasa app may hold a KLAP key derived from the account e-mail and this fixed password
     * instead of the account password.
     */
    static final String KASA_SETUP_PASSWORD = "kasaSetup";

    /**
     * Fixed credentials some devices hold instead of the account, as tried by python-kasa: the Kasa and Tapo
     * defaults, and blank credentials for a device that was never bound to a cloud account.
     */
    static final List<TPLinkCredentials> DEFAULT_CREDENTIALS = List.of(
            new TPLinkCredentials("kasa@tp-link.net", KASA_SETUP_PASSWORD),
            new TPLinkCredentials("test@tp-link.net", "test"), new TPLinkCredentials("", ""));

    /** The only fixed credentials that AES devices hold instead of the account, as tried by python-kasa. */
    static final TPLinkCredentials AES_DEFAULT_CREDENTIALS = new TPLinkCredentials("test@tp-link.net", "test");

    private static final int DEFAULT_HTTP_PORT = 80;
    /** How long to assume KLAP before asking a device again that didn't answer the query. */
    private static final long PROBE_RETRY_MS = TimeUnit.MINUTES.toMillis(1);
    /**
     * How long to wait after a rejected TPAP login. Every refused attempt counts towards the device's lockout after
     * failed logins, which also blocks the Kasa app.
     */
    static final long TPAP_REJECTION_BACKOFF_MS = TimeUnit.MINUTES.toMillis(10);

    /**
     * Asks a device which protocol it speaks.
     */
    @FunctionalInterface
    interface Prober {
        Optional<Device> probe(String host) throws IOException;
    }

    /**
     * Creates the transport for a login.
     */
    @FunctionalInterface
    interface TransportFactory {
        DeviceTransport create(Login login, String host, int loginVersion);
    }

    /**
     * @param login the login of the transport
     * @param probed whether the device answered the query, so the protocol is known rather than assumed
     */
    private record Session(DeviceTransport transport, Login login, boolean smart, boolean probed) {
    }

    private final Logger logger = LoggerFactory.getLogger(SecuredConnection.class);
    private final boolean smartSupported;
    private final Prober prober;
    private final TransportFactory transports;
    private final SmartCommands smartCommands = new SmartCommands();
    private final LongSupplier clock;

    private @Nullable String host;
    // Volatile so that close() can drop the session without waiting for a command in progress
    private volatile @Nullable Session session;
    // Incremented by close(), so a command in progress doesn't store a session that was opened before it
    private final AtomicInteger generation = new AtomicInteger();
    // Makes storing a session atomic with close(), which must not wait for this object's lock
    private final Object sessionLock = new Object();
    private long nextProbeAt;
    private long loginBlockedUntil;
    private String loginBlockedReason = "";

    /**
     * @param httpClient started HTTP client
     * @param ipAddress ip address of the device
     * @param credentials account credentials, fetched at every login
     * @param smartSupported whether the Thing type has hardware revisions that speak the SMART JSON
     */
    public SecuredConnection(HttpClient httpClient, @Nullable String ipAddress, Supplier<TPLinkCredentials> credentials,
            boolean smartSupported) {
        this(ipAddress, smartSupported, KlapDiscovery::query, transports(httpClient, credentials),
                System::currentTimeMillis);
    }

    private static TransportFactory transports(HttpClient httpClient, Supplier<TPLinkCredentials> credentials) {
        return (login, host, loginVersion) -> {
            final DeviceTransport transport;
            switch (login) {
                case AES:
                    transport = new AesTransport(httpClient, host, () -> aesCandidates(credentials.get()),
                            loginVersion);
                    break;
                case TPAP:
                    transport = new TpapTransport(httpClient, host, credentials);
                    break;
                default:
                    transport = new KlapTransport(httpClient, host, () -> candidates(credentials.get()));
                    break;
            }
            return transport;
        };
    }

    SecuredConnection(@Nullable String ipAddress, boolean smartSupported, Prober prober, TransportFactory transports,
            LongSupplier clock) {
        super(ipAddress);
        this.host = ipAddress;
        this.smartSupported = smartSupported;
        this.prober = prober;
        this.transports = transports;
        this.clock = clock;
    }

    /**
     * @return whether this connection translates commands for devices that speak the SMART JSON
     */
    public boolean supportsSmartProtocol() {
        return smartSupported;
    }

    /**
     * @return the credentials to try in order over KLAP, or none if the account has no credentials, so that a
     *         missing account isn't mistaken for a device that accepts the defaults
     */
    static List<TPLinkCredentials> candidates(TPLinkCredentials account) {
        if (!account.areSet()) {
            return List.of();
        }
        // The Kasa app derives the setup key from the e-mail as entered and trimmed and lowercased
        final Set<TPLinkCredentials> candidates = new LinkedHashSet<>();
        candidates.add(account);
        candidates.add(new TPLinkCredentials(account.username(), KASA_SETUP_PASSWORD));
        candidates.add(new TPLinkCredentials(account.username().trim().toLowerCase(Locale.ROOT), KASA_SETUP_PASSWORD));
        candidates.addAll(DEFAULT_CREDENTIALS);
        return new ArrayList<>(candidates);
    }

    /**
     * @return the credentials to try in order over AES, or none if the account has no credentials
     */
    static List<TPLinkCredentials> aesCandidates(TPLinkCredentials account) {
        return account.areSet() ? List.of(account, AES_DEFAULT_CREDENTIALS) : List.of();
    }

    @Override
    public synchronized void setIpAddress(String ipAddress) {
        super.setIpAddress(ipAddress);
        if (!ipAddress.equals(host)) {
            host = ipAddress;
            nextProbeAt = 0;
            close();
        }
    }

    @Override
    public synchronized String sendCommand(String command) throws IOException {
        logger.trace("Executing command over a secured protocol: {}", command);
        if (clock.getAsLong() < loginBlockedUntil) {
            throw new TransportAuthenticationException(loginBlockedReason);
        }
        final int openedIn = generation.get();
        Session active = session;
        if (active == null) {
            active = open();
            if (!store(openedIn, active)) {
                active.transport().close();
                throw new ConnectionClosedException();
            }
        }
        try {
            final String response;
            if (active.smart()) {
                response = smartCommands.send(command, active.transport()::exchange);
            } else {
                final String iotResponse = active.transport().exchange(command);
                if (isSmartProtocolResponse(iotResponse)) {
                    // The device didn't answer the query, but its answer shows that it speaks the SMART JSON
                    if (!smartSupported) {
                        throw unsupported();
                    }
                    active = new Session(active.transport(), active.login(), true, active.probed());
                    if (!store(openedIn, active)) {
                        // close() already closed the transport of this session
                        throw new ConnectionClosedException();
                    }
                    response = smartCommands.send(command, active.transport()::exchange);
                } else {
                    response = iotResponse;
                }
            }
            if (openedIn != generation.get()) {
                // The answer arrived after close(), so the Thing that sent the command may already be disposed
                throw new ConnectionClosedException();
            }
            logger.trace("Command response: {}", response);
            return response;
        } catch (ConnectionClosedException e) {
            throw e;
        } catch (TransportAuthenticationException e) {
            if (active.login() == Login.TPAP) {
                loginBlockedUntil = clock.getAsLong() + TPAP_REJECTION_BACKOFF_MS;
                loginBlockedReason = e.getMessage()
                        + ". To protect the device from locking out logins, the binding tries again in "
                        + TimeUnit.MILLISECONDS.toMinutes(TPAP_REJECTION_BACKOFF_MS) + " minutes.";
            }
            // A firmware update can change the login, so ask the device again before the next login
            close();
            throw e;
        } catch (UnsupportedProtocolException e) {
            close();
            throw e;
        } catch (InterruptedIOException e) {
            throw e;
        } catch (IOException e) {
            if (!active.probed()) {
                // The protocol was only assumed because the query got no answer, so ask again next time
                close();
            }
            throw e;
        }
    }

    /**
     * Stores the session, unless the connection was closed since the command started.
     *
     * @return whether the session was stored
     */
    private boolean store(int openedIn, Session active) {
        synchronized (sessionLock) {
            if (openedIn != generation.get()) {
                return false;
            }
            session = active;
            return true;
        }
    }

    private Session open() throws IOException {
        final String deviceHost = host;
        if (deviceHost == null || deviceHost.isBlank()) {
            throw new IOException("No device address configured");
        }
        Optional<Device> device = Optional.empty();
        final long now = clock.getAsLong();
        if (now >= nextProbeAt) {
            try {
                device = prober.probe(deviceHost);
            } catch (IOException e) {
                logger.debug("Failed to ask {} for its protocol: {}", deviceHost, e.getMessage());
            }
            // Each query waits for a reply, so don't repeat it for every retry of a device that doesn't answer
            nextProbeAt = device.isEmpty() ? now + PROBE_RETRY_MS : 0;
        }
        if (device.isEmpty() || !device.get().smart()) {
            return new Session(transports.create(Login.KLAP, deviceHost, 0), Login.KLAP, false, device.isPresent());
        }
        final Device smartDevice = device.get();
        if (!smartSupported) {
            throw unsupported();
        }
        logger.debug("Device {} speaks the SMART JSON over {}", deviceHost, smartDevice.login());
        final String address = smartDevice.httpPort() == DEFAULT_HTTP_PORT ? deviceHost
                : deviceHost + ":" + smartDevice.httpPort();
        return new Session(transports.create(smartDevice.login(), address, smartDevice.loginVersion()),
                smartDevice.login(), true, true);
    }

    private static UnsupportedProtocolException unsupported() {
        return new UnsupportedProtocolException(
                "The device uses TP-Link's newer SMART protocol, which this binding only supports for the EP25, HS200 and HS220. The Tapo Control binding may support the device.");
    }

    /**
     * Kasa JSON responses are keyed by module, such as {@code system}, with an {@code err_code} inside each module.
     * Devices on the SMART protocol answer a Kasa command with a top-level {@code error_code} instead.
     */
    static boolean isSmartProtocolResponse(String response) {
        try {
            JsonElement json = JsonParser.parseString(response);
            return json.isJsonObject() && json.getAsJsonObject().has("error_code");
        } catch (JsonParseException e) {
            return false;
        }
    }

    @Override
    public void close() {
        final Session active;
        synchronized (sessionLock) {
            generation.incrementAndGet();
            active = session;
            session = null;
        }
        if (active != null) {
            active.transport().close();
        }
    }
}
