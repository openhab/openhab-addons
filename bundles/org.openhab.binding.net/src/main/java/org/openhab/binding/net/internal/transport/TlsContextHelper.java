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
package org.openhab.binding.net.internal.transport;

import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.security.GeneralSecurityException;
import java.security.KeyStore;
import java.security.SecureRandom;
import java.security.cert.X509Certificate;
import java.util.Locale;

import javax.net.ssl.KeyManagerFactory;
import javax.net.ssl.SSLContext;
import javax.net.ssl.TrustManager;
import javax.net.ssl.X509TrustManager;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;

/**
 * Helper for creating server and client {@link SSLContext} instances without external dependencies.
 *
 * @author Pauli Anttila - Initial contribution
 */
@NonNullByDefault
public final class TlsContextHelper {

    private TlsContextHelper() {
    }

    /**
     * Creates a server {@link SSLContext} from a PKCS12 or JKS keystore file.
     */
    public static SSLContext createServerContext(@Nullable String keystorePath, @Nullable String keystorePassword)
            throws IOException, GeneralSecurityException {
        if (keystorePath == null || keystorePath.isBlank()) {
            throw new IllegalArgumentException("keystorePath must be configured when TLS is enabled");
        }
        char[] password = keystorePassword != null ? keystorePassword.toCharArray() : new char[0];
        String type = keystorePath.toLowerCase(Locale.ROOT).endsWith(".jks") ? "JKS" : "PKCS12";

        KeyStore keyStore = KeyStore.getInstance(type);
        try (InputStream is = new FileInputStream(keystorePath)) {
            keyStore.load(is, password);
        }

        KeyManagerFactory kmf = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm());
        kmf.init(keyStore, password);

        SSLContext sslContext = SSLContext.getInstance("TLS");
        sslContext.init(kmf.getKeyManagers(), null, new SecureRandom());
        return sslContext;
    }

    /**
     * Creates a client {@link SSLContext}, optionally trusting all certificates for local/self-signed peers.
     */
    public static SSLContext createClientContext(boolean trustAllCertificates) throws GeneralSecurityException {
        if (!trustAllCertificates) {
            return SSLContext.getDefault();
        }
        TrustManager[] trustAll = new TrustManager[] { new X509TrustManager() {
            @Override
            public void checkClientTrusted(X509Certificate @Nullable [] chain, @Nullable String authType) {
            }

            @Override
            public void checkServerTrusted(X509Certificate @Nullable [] chain, @Nullable String authType) {
            }

            @Override
            public X509Certificate[] getAcceptedIssuers() {
                return new X509Certificate[0];
            }
        } };
        SSLContext sslContext = SSLContext.getInstance("TLS");
        sslContext.init(null, trustAll, new SecureRandom());
        return sslContext;
    }
}
