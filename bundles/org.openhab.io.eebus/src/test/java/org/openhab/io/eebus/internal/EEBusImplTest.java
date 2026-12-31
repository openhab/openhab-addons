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
package org.openhab.io.eebus.internal;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.io.IOException;
import java.util.Dictionary;
import java.util.Hashtable;
import java.util.Map;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.openhab.core.events.EventPublisher;
import org.openhab.core.items.ItemRegistry;
import org.openhab.core.items.MetadataRegistry;
import org.openhab.core.service.ReadyService;
import org.openhab.core.storage.StorageService;
import org.osgi.service.cm.Configuration;
import org.osgi.service.cm.ConfigurationAdmin;

/**
 * Tests for {@link EEBusImpl}.
 *
 * @author Stamate Viorel - Initial contribution
 */
@NonNullByDefault
class EEBusImplTest {

    private static final String QR_CODE = "SHIP;SKI:5555;ID:a;ENDSHIP;";

    private final ConfigurationAdmin configurationAdmin = mock(ConfigurationAdmin.class);
    private final Configuration configuration = mock(Configuration.class);
    private final EEBusImpl eebus = new EEBusImpl(mock(StorageService.class), mock(ItemRegistry.class),
            mock(MetadataRegistry.class), mock(EventPublisher.class), mock(ReadyService.class), configurationAdmin,
            Map.of());

    @BeforeEach
    void setUp() throws IOException {
        when(configurationAdmin.getConfiguration(EEBusSettings.CONFIG_PID, null)).thenReturn(configuration);
    }

    @Test
    void qrCodeIsAddedToTheStoredSettings() throws IOException {
        when(configuration.getProperties()).thenReturn(new Hashtable<>(Map.of("trustedSkis", "4d5a3c")));

        eebus.publishQrCode(QR_CODE);

        verify(configuration).updateIfDifferent(dictionary(Map.of("trustedSkis", "4d5a3c", "qrCode", QR_CODE)));
    }

    @Test
    void qrCodeIsStoredWhenNothingWasConfiguredYet() throws IOException {
        when(configuration.getProperties()).thenReturn(null);

        eebus.publishQrCode(QR_CODE);

        verify(configuration).updateIfDifferent(dictionary(Map.of("qrCode", QR_CODE)));
    }

    @Test
    void failureToStoreTheQrCodeIsNotPassedOn() {
        when(configuration.getProperties()).thenThrow(new IllegalStateException("deleted"));

        assertDoesNotThrow(() -> eebus.publishQrCode(QR_CODE));
    }

    private static Dictionary<String, Object> dictionary(Map<String, Object> values) {
        return new Hashtable<>(values);
    }
}
