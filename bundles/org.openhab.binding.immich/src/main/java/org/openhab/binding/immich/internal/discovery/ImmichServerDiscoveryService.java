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
package org.openhab.binding.immich.internal.discovery;

import static org.openhab.binding.immich.internal.ImmichBindingConstants.CONFIG_HOST;
import static org.openhab.binding.immich.internal.ImmichBindingConstants.CONFIG_PORT;
import static org.openhab.binding.immich.internal.ImmichBindingConstants.CONFIG_USE_HTTPS;
import static org.openhab.binding.immich.internal.ImmichBindingConstants.DEFAULT_SERVER_PORT;
import static org.openhab.binding.immich.internal.ImmichBindingConstants.THING_TYPE_SERVER;
import static org.openhab.binding.immich.internal.discovery.ImmichDiscovery.PING_PATH;
import static org.openhab.binding.immich.internal.discovery.ImmichDiscovery.WELL_KNOWN_PATH;

import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.URI;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.eclipse.jetty.client.ContentResponse;
import org.eclipse.jetty.client.HttpClient;
import org.eclipse.jetty.http.HttpHeader;
import org.eclipse.jetty.http.HttpMethod;
import org.eclipse.jetty.http.HttpStatus;
import org.openhab.binding.immich.internal.config.ImmichServerConnection;
import org.openhab.core.config.discovery.AbstractDiscoveryService;
import org.openhab.core.config.discovery.DiscoveryResultBuilder;
import org.openhab.core.config.discovery.DiscoveryService;
import org.openhab.core.io.net.http.HttpClientFactory;
import org.openhab.core.net.NetUtil;
import org.openhab.core.thing.ThingTypeUID;
import org.openhab.core.thing.ThingUID;
import org.osgi.service.component.annotations.Activate;
import org.osgi.service.component.annotations.Component;
import org.osgi.service.component.annotations.Reference;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Discovers Immich servers on the local network.
 * <p>
 * Immich does not advertise mDNS. Discovery scans local IPv4 ranges for the
 * default Immich port and confirms a candidate with the public
 * {@code /.well-known/immich} document. A hostname or URL can also be supplied
 * as scan input for reverse-proxied installs.
 *
 * @author Zachary Christiansen - Initial contribution
 */
@NonNullByDefault
@Component(service = DiscoveryService.class, configurationPid = "discovery.immich")
public class ImmichServerDiscoveryService extends AbstractDiscoveryService {

    private static final Set<ThingTypeUID> SUPPORTED_THING_TYPES = Set.of(THING_TYPE_SERVER);
    private static final int DISCOVERY_TIMEOUT_SECONDS = 60;
    private static final int CONNECT_TIMEOUT_MS = 200;
    private static final int HTTP_TIMEOUT_SECONDS = 2;
    private static final int SCAN_THREADS = 32;

    private final Logger logger = LoggerFactory.getLogger(ImmichServerDiscoveryService.class);
    private final HttpClient httpClient;
    private final AtomicBoolean scanAborted = new AtomicBoolean();
    private @Nullable ExecutorService workers;

    @Activate
    public ImmichServerDiscoveryService(final @Reference HttpClientFactory httpClientFactory) {
        super(SUPPORTED_THING_TYPES, DISCOVERY_TIMEOUT_SECONDS, false, "Server URL or hostname",
                "Optional Immich URL or hostname. Leave empty to scan the local network on port 2283.");
        this.httpClient = httpClientFactory.getCommonHttpClient();
    }

    @Override
    protected void startScan() {
        scanAborted.set(false);
        discoverFromNetwork();
    }

    @Override
    protected void startScan(String input) {
        scanAborted.set(false);
        if (input.isBlank()) {
            discoverFromNetwork();
            return;
        }
        logger.debug("Scanning Immich hint '{}'", input);
        for (String url : ImmichDiscovery.candidateUrlsForHint(input)) {
            if (scanAborted.get()) {
                return;
            }
            if (probeHttp(url)) {
                return;
            }
        }
    }

    @Override
    protected synchronized void stopScan() {
        scanAborted.set(true);
        ExecutorService localWorkers = workers;
        if (localWorkers != null) {
            localWorkers.shutdownNow();
            workers = null;
        }
        super.stopScan();
    }

    private void discoverFromNetwork() {
        List<InetAddress> addresses = NetUtil.getFullRangeOfAddressesToScan();
        logger.debug("Scanning {} address(es) for Immich on port {}", addresses.size(), DEFAULT_SERVER_PORT);
        if (addresses.isEmpty()) {
            return;
        }

        int threads = Math.min(SCAN_THREADS, addresses.size());
        ExecutorService localWorkers = Executors.newFixedThreadPool(threads, new ImmichDiscoveryThreadFactory());
        workers = localWorkers;
        try {
            List<Future<?>> futures = new ArrayList<>();
            for (InetAddress address : addresses) {
                futures.add(localWorkers.submit(() -> probeAddress(address)));
            }
            for (Future<?> future : futures) {
                if (scanAborted.get()) {
                    break;
                }
                try {
                    future.get();
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    break;
                } catch (ExecutionException e) {
                    logger.debug("Immich discovery probe failed: {}", e.getMessage());
                }
            }
        } finally {
            localWorkers.shutdownNow();
            workers = null;
        }
    }

    private void probeAddress(InetAddress address) {
        if (scanAborted.get() || !isPortOpen(address, DEFAULT_SERVER_PORT)) {
            return;
        }
        probeHttp("http://" + address.getHostAddress() + ":" + DEFAULT_SERVER_PORT);
    }

    private boolean isPortOpen(InetAddress address, int port) {
        try (Socket socket = new Socket()) {
            socket.connect(new InetSocketAddress(address, port), CONNECT_TIMEOUT_MS);
            return true;
        } catch (IOException e) {
            return false;
        }
    }

    private boolean probeHttp(String baseUrl) {
        if (scanAborted.get()) {
            return false;
        }
        String body = getBody(baseUrl + WELL_KNOWN_PATH);
        if (body != null && ImmichDiscovery.isWellKnownResponse(body)) {
            announce(baseUrl);
            return true;
        }
        body = getBody(baseUrl + PING_PATH);
        if (body != null && ImmichDiscovery.isPingResponse(body)) {
            announce(baseUrl);
            return true;
        }
        return false;
    }

    private @Nullable String getBody(String url) {
        try {
            ContentResponse response = httpClient.newRequest(URI.create(url)).method(HttpMethod.GET)
                    .timeout(HTTP_TIMEOUT_SECONDS, TimeUnit.SECONDS)
                    .headers(headers -> headers.put(HttpHeader.ACCEPT, "application/json")).send();
            if (response.getStatus() != HttpStatus.OK_200) {
                return null;
            }
            return response.getContentAsString();
        } catch (IllegalArgumentException | TimeoutException | ExecutionException e) {
            logger.trace("Immich HTTP probe failed for {}: {}", url, e.getMessage());
            return null;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return null;
        }
    }

    private void announce(String baseUrl) {
        String url = ImmichDiscovery.normalizeBaseUrl(baseUrl);
        Optional<ImmichServerConnection> connection = ImmichServerConnection.parse(url, DEFAULT_SERVER_PORT, false);
        if (connection.isEmpty()) {
            return;
        }
        ImmichServerConnection resolved = connection.get();
        ThingUID thingUID = new ThingUID(THING_TYPE_SERVER, ImmichDiscovery.thingIdFromUrl(url));
        logger.debug("Discovered Immich server at {}", resolved.baseUrl());
        thingDiscovered(DiscoveryResultBuilder.create(thingUID).withThingType(THING_TYPE_SERVER)
                .withProperty(CONFIG_HOST, resolved.host()).withProperty(CONFIG_PORT, resolved.port())
                .withProperty(CONFIG_USE_HTTPS, resolved.useHttps()).withRepresentationProperty(CONFIG_HOST)
                .withLabel(ImmichDiscovery.labelForUrl(url)).build());
    }
}
