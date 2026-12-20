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
package org.openhab.io.unifiedpush.internal.crypto;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.*;

import java.security.GeneralSecurityException;
import java.security.KeyPair;
import java.util.HashMap;
import java.util.Map;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.openhab.core.storage.Storage;

/**
 * Tests for {@link VapidKeyStorage}.
 *
 * @author Dominik Heidinger - Initial contribution
 */
@NonNullByDefault
class VapidKeyStorageTest {

    private final Map<String, String> data = new HashMap<>();
    @SuppressWarnings("unchecked")
    private final Storage<String> storage = mock(Storage.class);

    @BeforeEach
    void setUp() {
        when(storage.get(anyString())).thenAnswer(invocation -> data.get(invocation.getArgument(0)));
        when(storage.put(anyString(), anyString()))
                .thenAnswer(invocation -> data.put(invocation.getArgument(0), invocation.getArgument(1)));
    }

    @Test
    void keyPairIsGeneratedOnceAndReloaded() throws GeneralSecurityException {
        KeyPair created = new VapidKeyStorage(storage).getOrCreateKeyPair();
        assertNotNull(data.get(VapidKeyStorage.KEY_PRIVATE));
        assertNotNull(data.get(VapidKeyStorage.KEY_PUBLIC));

        // a new instance (e.g. after a restart) must return the same key pair
        KeyPair reloaded = new VapidKeyStorage(storage).getOrCreateKeyPair();
        assertArrayEquals(created.getPublic().getEncoded(), reloaded.getPublic().getEncoded());
        assertArrayEquals(created.getPrivate().getEncoded(), reloaded.getPrivate().getEncoded());
        verify(storage, times(2)).put(anyString(), anyString());
    }

    @Test
    void unreadableKeyPairIsReplaced() throws GeneralSecurityException {
        data.put(VapidKeyStorage.KEY_PRIVATE, "not base64!");
        data.put(VapidKeyStorage.KEY_PUBLIC, "AAAA");

        KeyPair keyPair = new VapidKeyStorage(storage).getOrCreateKeyPair();

        assertNotEquals("not base64!", data.get(VapidKeyStorage.KEY_PRIVATE));
        KeyPair reloaded = new VapidKeyStorage(storage).getOrCreateKeyPair();
        assertArrayEquals(keyPair.getPublic().getEncoded(), reloaded.getPublic().getEncoded());
    }
}
