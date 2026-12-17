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
package org.openhab.binding.threedprinter.internal.config;

import static org.junit.jupiter.api.Assertions.*;

import java.time.Duration;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.openhab.binding.threedprinter.internal.config.KlipperConfiguration.ApiKeyConfiguration;
import org.openhab.binding.threedprinter.internal.config.KlipperConfiguration.CredentialsConfiguration;
import org.openhab.binding.threedprinter.internal.config.KlipperConfiguration.JwtConfiguration;
import org.openhab.binding.threedprinter.internal.config.KlipperConfiguration.TrustedConfiguration;

/**
 * @author Martin Grześlowski - Initial contribution
 */
class KlipperConfigurationTest {
    @Test
    void groupsFlatConfigurationAndPreservesProxyPrefix() {
        var config = new KlipperConfiguration();
        config.url = "https://[::1]:8443/printers/one%20two/";
        var groups = config.validate();
        assertInstanceOf(TrustedConfiguration.class, groups.authentication());
        assertEquals("wss://[::1]:8443/printers/one%20two/websocket", groups.connection().webSocketUrl().toString());
        assertEquals(Duration.ofSeconds(10), groups.connection().timeout());
        assertEquals(Duration.ofSeconds(30), groups.synchronization().refreshInterval());
        assertEquals(Duration.ofSeconds(10), groups.synchronization().reconnectInterval());
        assertEquals(Duration.ofSeconds(300), groups.synchronization().reconnectMaxInterval());
        assertEquals(32, groups.commands().maxPendingCommands());
    }

    @Test
    void acceptsExistingHostnameAndPortConfiguration() {
        var config = new KlipperConfiguration();
        config.hostname = "printer.local";
        assertEquals("http://printer.local:7125", config.validate().connection().url().toString());
        config.port = 7001;
        assertEquals("ws://printer.local:7001/websocket", config.validate().connection().webSocketUrl().toString());
        config.url = "https://printers.local/klipper";
        assertEquals("wss://printers.local/klipper/websocket",
                config.validate().connection().webSocketUrl().toString());
    }

    @ParameterizedTest
    @ValueSource(ints = { 0, -1 })
    void rejectsNonPositiveCommandQueueLimits(int limit) {
        var config = new KlipperConfiguration();
        config.url = "http://printer:7125";
        config.maxPendingCommands = limit;
        var failure = assertThrows(KlipperConfiguration.InvalidConfiguration.class, config::validate);
        assertEquals("@text/offline.configuration.maxPendingCommands", failure.getMessage());
    }

    @ParameterizedTest
    @ValueSource(strings = { "hostname", "ftp://hostname", "https://host:99999", "https://user:password@hostname",
            "https://hostname?token=secret", "https://hostname/#fragment" })
    void rejectsUnsupportedUrls(String url) {
        var config = new KlipperConfiguration();
        config.url = url;
        assertThrows(IllegalArgumentException.class, config::validate);
    }

    @Test
    void validatesExclusiveAuthenticationAndRedactsSecrets() {
        var config = new KlipperConfiguration();
        config.url = "http://printer:7125";
        config.apiKey = "secret_api_key";
        assertInstanceOf(ApiKeyConfiguration.class, config.validate().authentication());
        assertFalse(config.validate().toString().contains("secret_api_key"));
        config.refreshToken = "secret_refresh_token";
        assertThrows(IllegalArgumentException.class, config::validate);
        config.apiKey = null;
        assertThrows(IllegalArgumentException.class, config::validate);
        config.jwt = "secret_access_token";
        assertInstanceOf(JwtConfiguration.class, config.validate().authentication());
        assertFalse(config.validate().toString().contains("secret_"));
        config.jwt = null;
        config.refreshToken = null;
        config.username = "user";
        assertThrows(IllegalArgumentException.class, config::validate);
        config.password = "secret_password";
        assertInstanceOf(CredentialsConfiguration.class, config.validate().authentication());
        assertFalse(config.validate().toString().contains("secret_password"));
        config.reconnectMaxInterval = 9;
        assertThrows(IllegalArgumentException.class, config::validate);
    }
}
