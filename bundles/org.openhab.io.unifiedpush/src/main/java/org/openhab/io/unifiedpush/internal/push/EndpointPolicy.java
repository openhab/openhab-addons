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
package org.openhab.io.unifiedpush.internal.push;

import java.net.Inet6Address;
import java.net.InetAddress;
import java.net.URI;
import java.net.UnknownHostException;
import java.util.Locale;

import org.eclipse.jdt.annotation.NonNullByDefault;

/**
 * Decides whether the server may send requests to a push endpoint. Endpoints are supplied by clients, so without
 * this check any user could make openHAB send requests into its local network (SSRF, R-11).
 * <p>
 * The address check resolves the host right before sending. Jetty resolves it again when connecting, so a DNS
 * server that answers differently within that short window is not covered.
 *
 * @author Dominik Heidinger - Initial contribution
 */
@NonNullByDefault
public class EndpointPolicy {

    /**
     * Resolves a host name to its addresses.
     */
    @FunctionalInterface
    public interface HostResolver {
        InetAddress[] resolve(String host) throws UnknownHostException;
    }

    private final HostResolver resolver;

    public EndpointPolicy() {
        this(InetAddress::getAllByName);
    }

    EndpointPolicy(HostResolver resolver) {
        this.resolver = resolver;
    }

    /**
     * Checks scheme and syntax of an endpoint, without network access.
     *
     * @throws EndpointNotAllowedException if the endpoint must not be used
     */
    public void checkSyntax(URI endpoint, boolean allowHttp) throws EndpointNotAllowedException {
        String scheme = endpoint.getScheme();
        if (scheme == null || endpoint.getHost() == null || endpoint.isOpaque()) {
            throw new EndpointNotAllowedException("endpoint is not an absolute URL with a host");
        }
        scheme = scheme.toLowerCase(Locale.ROOT);
        if (!"https".equals(scheme) && !("http".equals(scheme) && allowHttp)) {
            throw new EndpointNotAllowedException("endpoint scheme '" + scheme + "' is not allowed");
        }
        if (endpoint.getRawUserInfo() != null) {
            throw new EndpointNotAllowedException("endpoint must not contain user info");
        }
    }

    /**
     * Checks scheme and syntax, then resolves the host and checks that none of its addresses is in a local
     * network, unless private endpoints are allowed. This may block on DNS resolution.
     *
     * @throws EndpointNotAllowedException if the endpoint must not be used
     * @throws UnknownHostException if the host cannot be resolved
     */
    public void check(URI endpoint, boolean allowHttp, boolean allowPrivate)
            throws EndpointNotAllowedException, UnknownHostException {
        checkSyntax(endpoint, allowHttp);
        if (allowPrivate) {
            return;
        }
        String host = endpoint.getHost();
        // URI keeps the brackets of IPv6 literals, InetAddress does not accept them
        if (host.startsWith("[") && host.endsWith("]")) {
            host = host.substring(1, host.length() - 1);
        }
        for (InetAddress address : resolver.resolve(host)) {
            if (isLocal(address)) {
                throw new EndpointNotAllowedException("endpoint resolves to a local network address");
            }
        }
    }

    static boolean isLocal(InetAddress address) {
        return address.isLoopbackAddress() || address.isAnyLocalAddress() || address.isLinkLocalAddress()
                || address.isSiteLocalAddress() || address.isMulticastAddress() || isUniqueLocal(address)
                || isSharedAddressSpace(address);
    }

    /**
     * IPv6 unique local addresses fc00::/7 (RFC 4193); {@link InetAddress#isSiteLocalAddress()} does not cover them.
     */
    private static boolean isUniqueLocal(InetAddress address) {
        return address instanceof Inet6Address && (address.getAddress()[0] & 0xfe) == 0xfc;
    }

    /** IPv4 shared address space 100.64.0.0/10 (RFC 6598), used for carrier-grade NAT and VPNs like Tailscale. */
    private static boolean isSharedAddressSpace(InetAddress address) {
        byte[] bytes = address.getAddress();
        return bytes.length == 4 && (bytes[0] & 0xff) == 100 && (bytes[1] & 0xc0) == 64;
    }

    /**
     * Thrown when an endpoint must not be used. The message contains no URL, so it can be logged and stored.
     */
    public static class EndpointNotAllowedException extends Exception {
        private static final long serialVersionUID = 1L;

        public EndpointNotAllowedException(String message) {
            super(message);
        }
    }
}
