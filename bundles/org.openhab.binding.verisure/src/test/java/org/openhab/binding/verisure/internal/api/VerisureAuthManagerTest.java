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
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.junit.jupiter.api.Test;
import org.openhab.binding.verisure.internal.api.VerisureApiClient.AuthLoginResult;
import org.openhab.binding.verisure.internal.api.VerisureAuthManager.AuthState;
import org.openhab.binding.verisure.internal.api.VerisureCookieStoreTest.InMemoryStorage;
import org.openhab.binding.verisure.internal.api.exception.VerisureMfaRequiredException;

/**
 * Unit tests for {@link VerisureAuthManager}.
 *
 * @author Pauli Anttila - Initial contribution
 */
@NonNullByDefault
class VerisureAuthManagerTest {

    @Test
    void completesMfaFlowAndGuardsAgainstRepeatedLoginTriggers() throws Exception {
        VerisureApiClient apiClient = mock(VerisureApiClient.class);
        VerisureCookieStore cookieStore = new VerisureCookieStore(new InMemoryStorage(), "verisure:bridge:1",
                "user@example.com");
        VerisureAuthManager authManager = new VerisureAuthManager(apiClient, cookieStore);
        authManager.setCredentials("user@example.com", "secret");

        when(apiClient.postAuthLogin("user@example.com", "secret"))
                .thenReturn(new AuthLoginResult(false, true, "stepup-xyz"));

        assertThrows(VerisureMfaRequiredException.class, authManager::ensureAuthenticated);
        assertEquals(AuthState.MFA_PENDING, authManager.getAuthState());

        // One-shot guard: second call must NOT invoke postAuthLogin again
        assertThrows(VerisureMfaRequiredException.class, authManager::ensureAuthenticated);
        verify(apiClient, times(1)).postAuthLogin("user@example.com", "secret");

        // Request MFA code
        authManager.requestMfa("phone");
        assertEquals(AuthState.MFA_AWAITING_CODE, authManager.getAuthState());
        verify(apiClient).postRequestMfa("phone", "stepup-xyz");

        // Validate MFA code + trust device
        doAnswer(inv -> {
            cookieStore.setCookie("vs-access", "access-1");
            cookieStore.setCookie("vs-refresh", "refresh-1");
            cookieStore.setCookie("vid", "vid-1");
            return null;
        }).when(apiClient).postValidateMfa("123456", "stepup-xyz");

        doAnswer(inv -> {
            cookieStore.setCookie("vs-trust", "trust-1");
            return null;
        }).when(apiClient).postTrustDevice();

        authManager.validateMfa("123456");
        assertEquals(AuthState.AUTHENTICATED, authManager.getAuthState());
        assertTrue(cookieStore.hasTrustCookie());
        verify(apiClient).postTrustDevice();
    }

    @Test
    void prefersSilentRefreshWhenRefreshCookiesExist() throws Exception {
        VerisureApiClient apiClient = mock(VerisureApiClient.class);
        VerisureCookieStore cookieStore = new VerisureCookieStore(new InMemoryStorage(), "verisure:bridge:1",
                "user@example.com");
        cookieStore.setCookie("vid", "vid-1");
        cookieStore.setCookie("vs-refresh", "refresh-1");

        when(apiClient.getAuthToken()).thenAnswer(inv -> {
            cookieStore.setCookie("vs-access", "fresh-access");
            return true;
        });

        VerisureAuthManager authManager = new VerisureAuthManager(apiClient, cookieStore);
        authManager.setCredentials("user@example.com", "secret");
        authManager.ensureAuthenticated();

        assertEquals(AuthState.AUTHENTICATED, authManager.getAuthState());
        verify(apiClient).getAuthToken();
        verify(apiClient, never()).postAuthLogin(anyString(), anyString());
    }

    @Test
    void resetAuthClearsCookiesAndState() {
        VerisureApiClient apiClient = mock(VerisureApiClient.class);
        VerisureCookieStore cookieStore = new VerisureCookieStore(new InMemoryStorage(), "verisure:bridge:1",
                "user@example.com");
        cookieStore.setCookie("vs-trust", "t1");

        VerisureAuthManager authManager = new VerisureAuthManager(apiClient, cookieStore);
        authManager.resetAuth();

        assertEquals(AuthState.UNAUTHENTICATED, authManager.getAuthState());
        assertFalse(cookieStore.hasTrustCookie());
    }

    @Test
    void autoMfaMethodFallsBackFromPhoneToEmail() throws Exception {
        VerisureApiClient apiClient = mock(VerisureApiClient.class);
        VerisureCookieStore cookieStore = new VerisureCookieStore(new InMemoryStorage(), "verisure:bridge:1",
                "user@example.com");
        VerisureAuthManager authManager = new VerisureAuthManager(apiClient, cookieStore);
        authManager.setCredentials("user@example.com", "secret");

        when(apiClient.postAuthLogin("user@example.com", "secret"))
                .thenReturn(new AuthLoginResult(false, true, "stepup-auto"));
        doThrow(new org.openhab.binding.verisure.internal.api.exception.VerisureApiException("SMS unavailable"))
                .when(apiClient).postRequestMfa("phone", "stepup-auto");

        authManager.requestMfa("auto");

        assertEquals(AuthState.MFA_AWAITING_CODE, authManager.getAuthState());
        verify(apiClient).postRequestMfa("phone", "stepup-auto");
        verify(apiClient).postRequestMfa("email", "stepup-auto");
    }

    @Test
    void rateLimitAppliesExponentialBackoff() throws Exception {
        VerisureApiClient apiClient = mock(VerisureApiClient.class);
        VerisureCookieStore cookieStore = new VerisureCookieStore(new InMemoryStorage(), "verisure:bridge:1",
                "user@example.com");
        VerisureAuthManager authManager = new VerisureAuthManager(apiClient, cookieStore);
        authManager.setCredentials("user@example.com", "secret");

        when(apiClient.postAuthLogin("user@example.com", "secret")).thenThrow(
                new org.openhab.binding.verisure.internal.api.exception.VerisureRateLimitException("rate limit", 429,
                        "AUT_00021", 60));

        assertThrows(org.openhab.binding.verisure.internal.api.exception.VerisureRateLimitException.class,
                authManager::ensureAuthenticated);
        assertTrue(authManager.getRateLimitRemainingSeconds() >= 295L);
    }
}
