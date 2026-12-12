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
package org.openhab.binding.verisure.internal.api;

import static org.junit.jupiter.api.Assertions.*;

import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.junit.jupiter.api.Test;
import org.openhab.core.storage.Storage;

/**
 * Unit tests for {@link VerisureCookieStore}.
 *
 * @author Pauli Anttila - Initial contribution
 */
@NonNullByDefault
class VerisureCookieStoreTest {

    static class InMemoryStorage implements Storage<String> {
        final Map<String, String> map = new ConcurrentHashMap<>();

        @Override
        public @Nullable String put(String key, @Nullable String value) {
            if (value == null) {
                return map.remove(key);
            }
            return map.put(key, value);
        }

        @Override
        public @Nullable String remove(String key) {
            return map.remove(key);
        }

        @Override
        public boolean containsKey(String key) {
            return map.containsKey(key);
        }

        @Override
        public @Nullable String get(String key) {
            return map.get(key);
        }

        @Override
        public Collection<String> getKeys() {
            return map.keySet();
        }

        @Override
        public Collection<@Nullable String> getValues() {
            return new java.util.ArrayList<>(map.values());
        }
    }

    @Test
    void persistsOnlyLongLivedCookiesAndRestoresAcrossRestarts() {
        InMemoryStorage storage = new InMemoryStorage();
        VerisureCookieStore store1 = new VerisureCookieStore(storage, "verisure:bridge:home", "user@example.com");

        store1.updateFromSetCookieHeaders(List.of("vid=vid-1; Path=/", "vs-access=access-1; Path=/",
                "vs-refresh=refresh-1; Path=/", "vs-stepup=stepup-1; Path=/", "vs-trust-se=trust-1; Path=/"));

        assertTrue(store1.hasAccessToken());
        assertTrue(store1.hasRefreshCredentials());
        assertTrue(store1.hasTrustCookie());

        VerisureCookieStore store2 = new VerisureCookieStore(storage, "verisure:bridge:home", "user@example.com");
        assertEquals("vid-1", store2.getCookie("vid"));
        assertEquals("refresh-1", store2.getCookie("vs-refresh"));
        assertEquals("trust-1", store2.getCookie("vs-trust-se"));
        assertNull(store2.getCookie("vs-access"));
        assertNull(store2.getCookie("vs-stepup"));
    }

    @Test
    void clearsCookiesOnUsernameSwitchAndClearAll() {
        InMemoryStorage storage = new InMemoryStorage();
        VerisureCookieStore store = new VerisureCookieStore(storage, "verisure:bridge:home", "alice@example.com");
        store.setCookie("vid", "v1");
        store.setCookie("vs-trust", "t1");
        assertTrue(store.hasTrustCookie());

        store.switchUsername("bob@example.com");
        assertFalse(store.hasTrustCookie());
        assertNull(store.getCookie("vid"));

        store.setCookie("vs-trust", "t2");
        assertTrue(store.hasTrustCookie());

        store.clearAll();
        assertFalse(store.hasTrustCookie());
        assertTrue(storage.map.isEmpty());
    }

    @Test
    void buildsFilteredCookieHeaderWithTrustPrefix() {
        InMemoryStorage storage = new InMemoryStorage();
        VerisureCookieStore store = new VerisureCookieStore(storage, "verisure:bridge:home", "user@example.com");
        store.setCookie("vid", "v1");
        store.setCookie("vs-access", "a1");
        store.setCookie("vs-trust-abc", "t1");

        String header = store
                .buildCookieHeader(Set.of(VerisureCookieStore.COOKIE_VID, VerisureCookieStore.COOKIE_VS_TRUST_PREFIX));
        assertNotNull(header);
        assertTrue(header.contains("vid=v1"));
        assertTrue(header.contains("vs-trust-abc=t1"));
        assertFalse(header.contains("vs-access=a1"));
    }

    @Test
    void removesExpiredCookiesAndClearsAllEntriesForBridge() {
        InMemoryStorage storage = new InMemoryStorage();
        VerisureCookieStore store = new VerisureCookieStore(storage, "verisure:bridge:home", "user@example.com");
        store.updateFromSetCookieHeaders(List.of("vs-trust=tok1; Path=/", "vid=v1; Path=/"));
        assertTrue(store.hasTrustCookie());

        store.updateFromSetCookieHeaders(List.of("vs-trust=deleted; Max-Age=0; Path=/"));
        assertFalse(store.hasTrustCookie());
        assertEquals("v1", store.getCookie("vid"));

        VerisureCookieStore.clearAllForBridge(storage, "verisure:bridge:home");
        assertTrue(storage.map.isEmpty());
    }
}
