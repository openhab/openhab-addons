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
package org.openhab.binding.homeassistant.internal;

import java.net.URI;
import java.net.URISyntaxException;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.eclipse.jetty.client.ContentResponse;
import org.eclipse.jetty.client.HttpClient;
import org.eclipse.jetty.http.HttpHeader;
import org.eclipse.jetty.http.HttpStatus;
import org.openhab.core.io.net.http.HttpClientFactory;
import org.openhab.core.io.net.http.HttpUtil;
import org.openhab.core.library.types.RawType;

/**
 * Downloads images only from the HTTP origins configured on a Thing.
 *
 * @author Cody Cutrer - Initial contribution
 */
@NonNullByDefault
public final class ImageDownload {
    private static final long DOWNLOAD_TIMEOUT_NANOS = TimeUnit.SECONDS.toNanos(10);
    private static final int MAX_REDIRECTS = 5;
    private static final int MAX_IMAGE_BYTES = 10 * 1024 * 1024;

    private final HttpClientFactory httpClientFactory;
    private final Set<Origin> allowedOrigins;

    public ImageDownload(HttpClientFactory httpClientFactory, List<String> allowedOrigins) {
        this.httpClientFactory = httpClientFactory;
        Set<Origin> origins = new HashSet<>();
        for (String entry : allowedOrigins) {
            URI uri = parseUri(entry.strip());
            Origin origin = uri == null ? null : Origin.from(uri);
            if (uri == null || origin == null || uri.getRawQuery() != null || uri.getRawFragment() != null
                    || !("".equals(uri.getRawPath()) || "/".equals(uri.getRawPath()))) {
                throw new IllegalArgumentException("Allowed origins must be HTTP or HTTPS origins");
            }
            origins.add(origin);
        }
        this.allowedOrigins = Set.copyOf(origins);
    }

    boolean allows(URI uri) {
        Origin origin = Origin.from(uri);
        return origin != null && allowedOrigins.contains(origin);
    }

    @Nullable
    RawType download(URI uri) {
        long deadline = System.nanoTime() + DOWNLOAD_TIMEOUT_NANOS;
        try {
            for (int redirects = 0; redirects <= MAX_REDIRECTS && allows(uri); redirects++) {
                long remaining = deadline - System.nanoTime();
                if (remaining <= 0 || Thread.currentThread().isInterrupted()) {
                    return null;
                }
                HttpClient client = httpClientFactory.getCommonHttpClient();
                ContentResponse response = client.newRequest(uri).followRedirects(false)
                        .timeout(remaining, TimeUnit.NANOSECONDS).send();
                if (response.getStatus() == HttpStatus.OK_200) {
                    return toImage(response);
                }
                switch (response.getStatus()) {
                    case 301, 302, 303, 307, 308 -> {
                        String location = response.getHeaders().get(HttpHeader.LOCATION);
                        if (location == null || location.isBlank()) {
                            return null;
                        }
                        uri = uri.resolve(location);
                    }
                    default -> {
                        return null;
                    }
                }
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (ExecutionException | TimeoutException | IllegalArgumentException e) {
            // A failed request or malformed redirect leaves the previous image in place.
        }
        return null;
    }

    private static @Nullable RawType toImage(ContentResponse response) {
        byte[] data = response.getContent();
        if (data.length == 0 || data.length > MAX_IMAGE_BYTES) {
            return null;
        }
        String contentType = response.getMediaType();
        if (contentType == null || contentType.isEmpty()) {
            contentType = HttpUtil.guessContentTypeFromData(data);
        }
        return contentType != null && contentType.toLowerCase(Locale.ROOT).startsWith("image/")
                ? new RawType(data, contentType)
                : null;
    }

    static @Nullable URI parseUri(@Nullable String value) {
        if (value == null) {
            return null;
        }
        try {
            return new URI(value);
        } catch (URISyntaxException e) {
            return null;
        }
    }

    private record Origin(String scheme, String host, int port) {
        static @Nullable Origin from(URI uri) {
            String scheme = uri.getScheme();
            String host = uri.getHost();
            int port = uri.getPort();
            if (scheme == null || host == null || uri.getRawUserInfo() != null || port == 0 || port > 65535) {
                return null;
            }
            scheme = scheme.toLowerCase(Locale.ROOT);
            if (!"http".equals(scheme) && !"https".equals(scheme)) {
                return null;
            }
            return new Origin(scheme, host.toLowerCase(Locale.ROOT),
                    port == -1 ? ("https".equals(scheme) ? 443 : 80) : port);
        }
    }
}
