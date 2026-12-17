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
package org.openhab.binding.mielecloud.internal.auth;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

import java.io.IOException;
import java.time.Instant;
import java.util.Map;
import java.util.Objects;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.junit.jupiter.api.Test;
import org.mockito.invocation.InvocationOnMock;
import org.mockito.stubbing.Answer;
import org.openhab.binding.mielecloud.internal.MieleCloudBindingTestConstants;
import org.openhab.binding.mielecloud.internal.util.ReflectionUtil;
import org.openhab.core.auth.client.oauth2.AccessTokenRefreshListener;
import org.openhab.core.auth.client.oauth2.AccessTokenResponse;
import org.openhab.core.auth.client.oauth2.OAuthClientService;
import org.openhab.core.auth.client.oauth2.OAuthFactory;
import org.openhab.core.auth.client.oauth2.OAuthResponseException;

/**
 * @author Björn Lange - Initial contribution
 */
@NonNullByDefault
public class OpenHabOAuthTokenRefresherTest {
    private static final String ACCESS_TOKEN = "DE_0123456789abcdef0123456789abcdef";
    private static final String REFRESH_TOKEN = "DE_fedcba9876543210fedcba9876543210";

    private AccessTokenResponse storedResponseWithRefreshToken() {
        AccessTokenResponse response = new AccessTokenResponse();
        response.setAccessToken(ACCESS_TOKEN);
        response.setRefreshToken(REFRESH_TOKEN);
        return response;
    }

    private OpenHabOAuthTokenRefresher createRefresher(OAuthClientService oauthClientService) {
        OAuthFactory oauthFactory = mock(OAuthFactory.class);
        when(oauthFactory.getOAuthClientService(MieleCloudBindingTestConstants.SERVICE_HANDLE))
                .thenReturn(oauthClientService);
        OpenHabOAuthTokenRefresher refresher = new OpenHabOAuthTokenRefresher(oauthFactory);
        refresher.setRefreshListener(mock(OAuthTokenRefreshListener.class),
                MieleCloudBindingTestConstants.SERVICE_HANDLE);
        return refresher;
    }

    private boolean hasAccessTokenRefreshListenerForServiceHandle(OpenHabOAuthTokenRefresher refresher,
            String serviceHandle)
            throws IllegalArgumentException, IllegalAccessException, NoSuchFieldException, SecurityException {
        return ReflectionUtil
                .<Map<String, @Nullable AccessTokenRefreshListener>> getPrivate(refresher, "listenerByServiceHandle")
                .get(MieleCloudBindingTestConstants.SERVICE_HANDLE) != null;
    }

    private AccessTokenRefreshListener getAccessTokenRefreshListenerByServiceHandle(
            OpenHabOAuthTokenRefresher refresher, String serviceHandle)
            throws IllegalArgumentException, IllegalAccessException, NoSuchFieldException, SecurityException {
        AccessTokenRefreshListener listener = ReflectionUtil
                .<Map<String, @Nullable AccessTokenRefreshListener>> getPrivate(refresher, "listenerByServiceHandle")
                .get(MieleCloudBindingTestConstants.SERVICE_HANDLE);
        assertNotNull(listener);
        return Objects.requireNonNull(listener);
    }

    @Test
    public void whenTheAccountWasNotConfiguredPriorToTheThingInitializingThenNoRefreshListenerCanBeRegistered() {
        // given:
        OAuthFactory oauthFactory = mock(OAuthFactory.class);
        OpenHabOAuthTokenRefresher refresher = new OpenHabOAuthTokenRefresher(oauthFactory);
        OAuthTokenRefreshListener listener = mock(OAuthTokenRefreshListener.class);

        // when:
        assertThrows(OAuthException.class, () -> {
            refresher.setRefreshListener(listener, MieleCloudBindingTestConstants.SERVICE_HANDLE);
        });
    }

    @Test
    public void whenARefreshListenerIsRegisteredThenAListenerIsRegisteredAtTheClientService()
            throws IllegalArgumentException, IllegalAccessException, NoSuchFieldException, SecurityException {
        // given:
        OAuthClientService oauthClientService = mock(OAuthClientService.class);

        OAuthFactory oauthFactory = mock(OAuthFactory.class);
        when(oauthFactory.getOAuthClientService(MieleCloudBindingTestConstants.SERVICE_HANDLE))
                .thenReturn(oauthClientService);

        OpenHabOAuthTokenRefresher refresher = new OpenHabOAuthTokenRefresher(oauthFactory);

        OAuthTokenRefreshListener listener = mock(OAuthTokenRefreshListener.class);

        // when:
        refresher.setRefreshListener(listener, MieleCloudBindingTestConstants.SERVICE_HANDLE);

        // then:
        verify(oauthClientService).addAccessTokenRefreshListener(any());
        assertNotNull(
                getAccessTokenRefreshListenerByServiceHandle(refresher, MieleCloudBindingTestConstants.SERVICE_HANDLE));
    }

    @Test
    public void whenTokenIsRefreshedThenTheListenerIsCalledWithTheNewAccessToken()
            throws org.openhab.core.auth.client.oauth2.OAuthException, IOException, OAuthResponseException {
        // given:
        AccessTokenResponse accessTokenResponse = new AccessTokenResponse();
        accessTokenResponse.setAccessToken(ACCESS_TOKEN);

        OAuthClientService oauthClientService = mock(OAuthClientService.class);

        OAuthFactory oauthFactory = mock(OAuthFactory.class);
        when(oauthFactory.getOAuthClientService(MieleCloudBindingTestConstants.SERVICE_HANDLE))
                .thenReturn(oauthClientService);

        OpenHabOAuthTokenRefresher refresher = new OpenHabOAuthTokenRefresher(oauthFactory);
        when(oauthClientService.getAccessTokenResponse()).thenReturn(storedResponseWithRefreshToken());
        when(oauthClientService.refreshToken()).thenAnswer(new Answer<@Nullable AccessTokenResponse>() {
            @Override
            @Nullable
            public AccessTokenResponse answer(@Nullable InvocationOnMock invocation) throws Throwable {
                getAccessTokenRefreshListenerByServiceHandle(refresher, MieleCloudBindingTestConstants.SERVICE_HANDLE)
                        .onAccessTokenResponse(accessTokenResponse);
                return accessTokenResponse;
            }
        });

        OAuthTokenRefreshListener listener = mock(OAuthTokenRefreshListener.class);
        refresher.setRefreshListener(listener, MieleCloudBindingTestConstants.SERVICE_HANDLE);

        // when:
        refresher.refreshToken(MieleCloudBindingTestConstants.SERVICE_HANDLE);

        // then:
        verify(listener).onNewAccessToken(ACCESS_TOKEN);
    }

    @Test
    public void whenTokenIsRefreshedAndNoAccessTokenIsProvidedThenTheListenerIsNotNotified()
            throws org.openhab.core.auth.client.oauth2.OAuthException, IOException, OAuthResponseException {
        // given:
        AccessTokenResponse accessTokenResponse = new AccessTokenResponse();

        OAuthClientService oauthClientService = mock(OAuthClientService.class);

        OAuthFactory oauthFactory = mock(OAuthFactory.class);
        when(oauthFactory.getOAuthClientService(MieleCloudBindingTestConstants.SERVICE_HANDLE))
                .thenReturn(oauthClientService);

        OpenHabOAuthTokenRefresher refresher = new OpenHabOAuthTokenRefresher(oauthFactory);
        when(oauthClientService.getAccessTokenResponse()).thenReturn(storedResponseWithRefreshToken());
        when(oauthClientService.refreshToken()).thenAnswer(new Answer<@Nullable AccessTokenResponse>() {
            @Override
            @Nullable
            public AccessTokenResponse answer(@Nullable InvocationOnMock invocation) throws Throwable {
                getAccessTokenRefreshListenerByServiceHandle(refresher, MieleCloudBindingTestConstants.SERVICE_HANDLE)
                        .onAccessTokenResponse(accessTokenResponse);
                return accessTokenResponse;
            }
        });

        OAuthTokenRefreshListener listener = mock(OAuthTokenRefreshListener.class);
        refresher.setRefreshListener(listener, MieleCloudBindingTestConstants.SERVICE_HANDLE);

        // when:
        assertThrows(TransientOAuthException.class, () -> {
            try {
                refresher.refreshToken(MieleCloudBindingTestConstants.SERVICE_HANDLE);
            } catch (TransientOAuthException e) {
                verifyNoInteractions(listener);
                throw e;
            }
        });
    }

    @Test
    public void whenTokenRefreshFailsWithOAuthExceptionThenTheListenerIsNotNotified()
            throws org.openhab.core.auth.client.oauth2.OAuthException, IOException, OAuthResponseException {
        // given:
        OAuthClientService oauthClientService = mock(OAuthClientService.class);
        when(oauthClientService.getAccessTokenResponse()).thenReturn(storedResponseWithRefreshToken());
        when(oauthClientService.refreshToken()).thenThrow(new org.openhab.core.auth.client.oauth2.OAuthException());

        OAuthFactory oauthFactory = mock(OAuthFactory.class);
        when(oauthFactory.getOAuthClientService(MieleCloudBindingTestConstants.SERVICE_HANDLE))
                .thenReturn(oauthClientService);

        OpenHabOAuthTokenRefresher refresher = new OpenHabOAuthTokenRefresher(oauthFactory);

        OAuthTokenRefreshListener listener = mock(OAuthTokenRefreshListener.class);
        refresher.setRefreshListener(listener, MieleCloudBindingTestConstants.SERVICE_HANDLE);

        // when:
        assertThrows(TransientOAuthException.class, () -> {
            try {
                refresher.refreshToken(MieleCloudBindingTestConstants.SERVICE_HANDLE);
            } catch (TransientOAuthException e) {
                verifyNoInteractions(listener);
                throw e;
            }
        });
    }

    @Test
    public void whenTokenRefreshFailsDueToNetworkErrorThenTheListenerIsNotNotified()
            throws org.openhab.core.auth.client.oauth2.OAuthException, IOException, OAuthResponseException {
        // given:
        OAuthClientService oauthClientService = mock(OAuthClientService.class);
        when(oauthClientService.getAccessTokenResponse()).thenReturn(storedResponseWithRefreshToken());
        when(oauthClientService.refreshToken()).thenThrow(new IOException());

        OAuthFactory oauthFactory = mock(OAuthFactory.class);
        when(oauthFactory.getOAuthClientService(MieleCloudBindingTestConstants.SERVICE_HANDLE))
                .thenReturn(oauthClientService);

        OpenHabOAuthTokenRefresher refresher = new OpenHabOAuthTokenRefresher(oauthFactory);

        OAuthTokenRefreshListener listener = mock(OAuthTokenRefreshListener.class);
        refresher.setRefreshListener(listener, MieleCloudBindingTestConstants.SERVICE_HANDLE);

        // when:
        assertThrows(TransientOAuthException.class, () -> {
            try {
                refresher.refreshToken(MieleCloudBindingTestConstants.SERVICE_HANDLE);
            } catch (TransientOAuthException e) {
                verifyNoInteractions(listener);
                throw e;
            }
        });
    }

    @Test
    public void whenTokenRefreshFailsDueToAnIllegalResponseThenTheListenerIsNotNotified()
            throws org.openhab.core.auth.client.oauth2.OAuthException, IOException, OAuthResponseException {
        // given:
        OAuthClientService oauthClientService = mock(OAuthClientService.class);
        when(oauthClientService.getAccessTokenResponse()).thenReturn(storedResponseWithRefreshToken());
        when(oauthClientService.refreshToken()).thenThrow(new OAuthResponseException());

        OAuthFactory oauthFactory = mock(OAuthFactory.class);
        when(oauthFactory.getOAuthClientService(MieleCloudBindingTestConstants.SERVICE_HANDLE))
                .thenReturn(oauthClientService);

        OpenHabOAuthTokenRefresher refresher = new OpenHabOAuthTokenRefresher(oauthFactory);

        OAuthTokenRefreshListener listener = mock(OAuthTokenRefreshListener.class);
        refresher.setRefreshListener(listener, MieleCloudBindingTestConstants.SERVICE_HANDLE);

        // when:
        OAuthException exception = assertThrows(OAuthException.class, () -> {
            refresher.refreshToken(MieleCloudBindingTestConstants.SERVICE_HANDLE);
        });

        // then:
        assertFalse(exception instanceof TransientOAuthException);
        verifyNoInteractions(listener);
    }

    @Test
    public void whenTheRefreshListenerIsUnsetAndWasNotRegisteredBeforeThenNothingHappens()
            throws IllegalArgumentException, IllegalAccessException, NoSuchFieldException, SecurityException {
        // given:
        OAuthFactory oauthFactory = mock(OAuthFactory.class);
        OpenHabOAuthTokenRefresher refresher = new OpenHabOAuthTokenRefresher(oauthFactory);

        // when:
        refresher.unsetRefreshListener(MieleCloudBindingTestConstants.SERVICE_HANDLE);

        // then:
        assertFalse(hasAccessTokenRefreshListenerForServiceHandle(refresher,
                MieleCloudBindingTestConstants.SERVICE_HANDLE));
    }

    @Test
    public void whenTheRefreshListenerIsUnsetAndTheClientServiceIsNotAvailableThenTheListenerIsCleared()
            throws IllegalArgumentException, IllegalAccessException, NoSuchFieldException, SecurityException {
        // given:
        OAuthClientService oauthClientService = mock(OAuthClientService.class);

        OAuthFactory oauthFactory = mock(OAuthFactory.class);
        when(oauthFactory.getOAuthClientService(MieleCloudBindingTestConstants.SERVICE_HANDLE))
                .thenReturn(oauthClientService);

        OpenHabOAuthTokenRefresher refresher = new OpenHabOAuthTokenRefresher(oauthFactory);

        OAuthTokenRefreshListener listener = mock(OAuthTokenRefreshListener.class);

        refresher.setRefreshListener(listener, MieleCloudBindingTestConstants.SERVICE_HANDLE);

        // when:
        refresher.unsetRefreshListener(MieleCloudBindingTestConstants.SERVICE_HANDLE);

        // then:
        assertFalse(hasAccessTokenRefreshListenerForServiceHandle(refresher,
                MieleCloudBindingTestConstants.SERVICE_HANDLE));
    }

    @Test
    public void whenTheRefreshListenerIsUnsetThenTheListenerIsClearedAndRemovedFromTheClientService()
            throws IllegalArgumentException, IllegalAccessException, NoSuchFieldException, SecurityException {
        // given:
        OAuthClientService oauthClientService = mock(OAuthClientService.class);

        OAuthFactory oauthFactory = mock(OAuthFactory.class);
        when(oauthFactory.getOAuthClientService(MieleCloudBindingTestConstants.SERVICE_HANDLE))
                .thenReturn(oauthClientService);

        OpenHabOAuthTokenRefresher refresher = new OpenHabOAuthTokenRefresher(oauthFactory);

        OAuthTokenRefreshListener listener = mock(OAuthTokenRefreshListener.class);

        refresher.setRefreshListener(listener, MieleCloudBindingTestConstants.SERVICE_HANDLE);

        // when:
        refresher.unsetRefreshListener(MieleCloudBindingTestConstants.SERVICE_HANDLE);

        // then:
        verify(oauthClientService).removeAccessTokenRefreshListener(any());
        assertFalse(hasAccessTokenRefreshListenerForServiceHandle(refresher,
                MieleCloudBindingTestConstants.SERVICE_HANDLE));
    }

    @Test
    public void whenTokensAreRemovedThenTheRuntimeIsRequestedToDeleteServiceAndAccessToken()
            throws org.openhab.core.auth.client.oauth2.OAuthException, IOException, OAuthResponseException {
        // given:
        OAuthClientService oauthClientService = mock(OAuthClientService.class);

        OAuthFactory oauthFactory = mock(OAuthFactory.class);
        when(oauthFactory.getOAuthClientService(MieleCloudBindingTestConstants.SERVICE_HANDLE))
                .thenReturn(oauthClientService);

        OpenHabOAuthTokenRefresher refresher = new OpenHabOAuthTokenRefresher(oauthFactory);

        OAuthTokenRefreshListener listener = mock(OAuthTokenRefreshListener.class);
        refresher.setRefreshListener(listener, MieleCloudBindingTestConstants.SERVICE_HANDLE);

        // when:
        refresher.removeTokensFromStorage(MieleCloudBindingTestConstants.SERVICE_HANDLE);

        // then:
        verify(oauthFactory).deleteServiceAndAccessToken(MieleCloudBindingTestConstants.SERVICE_HANDLE);
    }

    @Test
    public void whenTokenRefreshFailsTransientlyThenTheExceptionCanBeCaughtAsOAuthException()
            throws org.openhab.core.auth.client.oauth2.OAuthException, IOException, OAuthResponseException {
        // given:
        OAuthClientService oauthClientService = mock(OAuthClientService.class);
        when(oauthClientService.getAccessTokenResponse()).thenReturn(storedResponseWithRefreshToken());
        when(oauthClientService.refreshToken()).thenThrow(new IOException());

        OAuthFactory oauthFactory = mock(OAuthFactory.class);
        when(oauthFactory.getOAuthClientService(MieleCloudBindingTestConstants.SERVICE_HANDLE))
                .thenReturn(oauthClientService);

        OpenHabOAuthTokenRefresher refresher = new OpenHabOAuthTokenRefresher(oauthFactory);
        refresher.setRefreshListener(mock(OAuthTokenRefreshListener.class),
                MieleCloudBindingTestConstants.SERVICE_HANDLE);

        // when:
        boolean caught = false;
        try {
            refresher.refreshToken(MieleCloudBindingTestConstants.SERVICE_HANDLE);
        } catch (OAuthException e) {
            caught = true;
        }

        // then:
        assertTrue(caught);
    }

    @Test
    public void whenTokenRefreshIsRequestedAndTheClientServiceIsNoLongerAvailableThenThePlainExceptionIsThrown()
            throws org.openhab.core.auth.client.oauth2.OAuthException, IOException, OAuthResponseException {
        // given:
        OAuthClientService oauthClientService = mock(OAuthClientService.class);

        OAuthFactory oauthFactory = mock(OAuthFactory.class);
        when(oauthFactory.getOAuthClientService(MieleCloudBindingTestConstants.SERVICE_HANDLE))
                .thenReturn(oauthClientService).thenReturn(null);

        OpenHabOAuthTokenRefresher refresher = new OpenHabOAuthTokenRefresher(oauthFactory);
        refresher.setRefreshListener(mock(OAuthTokenRefreshListener.class),
                MieleCloudBindingTestConstants.SERVICE_HANDLE);

        // when:
        OAuthException exception = assertThrows(OAuthException.class,
                () -> refresher.refreshToken(MieleCloudBindingTestConstants.SERVICE_HANDLE));

        // then:
        assertFalse(exception instanceof TransientOAuthException);
    }

    @Test
    public void whenNoTokenResponseIsStoredThenTheRefreshFailsPermanentlyWithoutRequestingARefresh()
            throws org.openhab.core.auth.client.oauth2.OAuthException, IOException, OAuthResponseException {
        // given:
        OAuthClientService oauthClientService = mock(OAuthClientService.class);
        when(oauthClientService.getAccessTokenResponse()).thenReturn(null);
        OpenHabOAuthTokenRefresher refresher = createRefresher(oauthClientService);

        // when:
        OAuthException exception = assertThrows(OAuthException.class,
                () -> refresher.refreshToken(MieleCloudBindingTestConstants.SERVICE_HANDLE));

        // then:
        assertFalse(exception instanceof TransientOAuthException);
        verify(oauthClientService, never()).refreshToken();
    }

    @Test
    public void whenTheStoredTokenResponseHasNoRefreshTokenThenTheRefreshFailsPermanentlyWithoutRequestingARefresh()
            throws org.openhab.core.auth.client.oauth2.OAuthException, IOException, OAuthResponseException {
        // given:
        AccessTokenResponse storedResponse = new AccessTokenResponse();
        storedResponse.setAccessToken(ACCESS_TOKEN);
        OAuthClientService oauthClientService = mock(OAuthClientService.class);
        when(oauthClientService.getAccessTokenResponse()).thenReturn(storedResponse);
        OpenHabOAuthTokenRefresher refresher = createRefresher(oauthClientService);

        // when:
        OAuthException exception = assertThrows(OAuthException.class,
                () -> refresher.refreshToken(MieleCloudBindingTestConstants.SERVICE_HANDLE));

        // then:
        assertFalse(exception instanceof TransientOAuthException);
        verify(oauthClientService, never()).refreshToken();
    }

    @Test
    public void whenReadingTheStoredTokenResponseIsRejectedThenTheRefreshFailsPermanently()
            throws org.openhab.core.auth.client.oauth2.OAuthException, IOException, OAuthResponseException {
        // given:
        OAuthClientService oauthClientService = mock(OAuthClientService.class);
        when(oauthClientService.getAccessTokenResponse()).thenThrow(new OAuthResponseException());
        OpenHabOAuthTokenRefresher refresher = createRefresher(oauthClientService);

        // when:
        OAuthException exception = assertThrows(OAuthException.class,
                () -> refresher.refreshToken(MieleCloudBindingTestConstants.SERVICE_HANDLE));

        // then:
        assertFalse(exception instanceof TransientOAuthException);
        verify(oauthClientService, never()).refreshToken();
    }

    @Test
    public void whenReadingTheStoredTokenResponseFailsWithACoreErrorThenTheRefreshFailsTemporarily()
            throws org.openhab.core.auth.client.oauth2.OAuthException, IOException, OAuthResponseException {
        // given:
        OAuthClientService oauthClientService = mock(OAuthClientService.class);
        when(oauthClientService.getAccessTokenResponse())
                .thenThrow(new org.openhab.core.auth.client.oauth2.OAuthException("Bad http response, http code 500"));
        OpenHabOAuthTokenRefresher refresher = createRefresher(oauthClientService);

        // when:
        assertThrows(TransientOAuthException.class,
                () -> refresher.refreshToken(MieleCloudBindingTestConstants.SERVICE_HANDLE));

        // then:
        verify(oauthClientService, never()).refreshToken();
    }

    @Test
    public void whenReadingTheStoredTokenResponseFailsWithANetworkErrorThenTheRefreshFailsTemporarily()
            throws org.openhab.core.auth.client.oauth2.OAuthException, IOException, OAuthResponseException {
        // given:
        OAuthClientService oauthClientService = mock(OAuthClientService.class);
        when(oauthClientService.getAccessTokenResponse()).thenThrow(new IOException());
        OpenHabOAuthTokenRefresher refresher = createRefresher(oauthClientService);

        // when:
        assertThrows(TransientOAuthException.class,
                () -> refresher.refreshToken(MieleCloudBindingTestConstants.SERVICE_HANDLE));

        // then:
        verify(oauthClientService, never()).refreshToken();
    }

    @Test
    public void whenTheForcedRefreshFailsWithAHttp500CoreErrorThenTheRefreshFailsTemporarily()
            throws org.openhab.core.auth.client.oauth2.OAuthException, IOException, OAuthResponseException {
        // given:
        OAuthClientService oauthClientService = mock(OAuthClientService.class);
        when(oauthClientService.getAccessTokenResponse()).thenReturn(storedResponseWithRefreshToken());
        when(oauthClientService.refreshToken())
                .thenThrow(new org.openhab.core.auth.client.oauth2.OAuthException("Bad http response, http code 500"));
        OpenHabOAuthTokenRefresher refresher = createRefresher(oauthClientService);

        // when:
        OAuthException exception = assertThrows(OAuthException.class,
                () -> refresher.refreshToken(MieleCloudBindingTestConstants.SERVICE_HANDLE));

        // then:
        assertTrue(exception instanceof TransientOAuthException);
    }

    @Test
    public void whenAStoredRefreshTokenExistsThenTheRefreshIsRequestedAndSucceeds()
            throws org.openhab.core.auth.client.oauth2.OAuthException, IOException, OAuthResponseException {
        // given:
        AccessTokenResponse refreshedResponse = new AccessTokenResponse();
        refreshedResponse.setAccessToken(ACCESS_TOKEN);
        OAuthClientService oauthClientService = mock(OAuthClientService.class);
        when(oauthClientService.getAccessTokenResponse()).thenReturn(storedResponseWithRefreshToken());
        when(oauthClientService.refreshToken()).thenReturn(refreshedResponse);
        OpenHabOAuthTokenRefresher refresher = createRefresher(oauthClientService);

        // when:
        refresher.refreshToken(MieleCloudBindingTestConstants.SERVICE_HANDLE);

        // then:
        verify(oauthClientService).refreshToken();
    }

    @Test
    public void whenTheLookupRenewsAnExpiredTokenThenNoSecondRefreshIsRequested()
            throws org.openhab.core.auth.client.oauth2.OAuthException, IOException, OAuthResponseException {
        // given:
        OAuthClientService oauthClientService = mock(OAuthClientService.class);
        when(oauthClientService.getAccessTokenResponse()).thenAnswer(invocation -> {
            AccessTokenResponse renewedResponse = storedResponseWithRefreshToken();
            renewedResponse.setCreatedOn(Instant.now());
            return renewedResponse;
        });
        OpenHabOAuthTokenRefresher refresher = createRefresher(oauthClientService);

        // when:
        refresher.refreshToken(MieleCloudBindingTestConstants.SERVICE_HANDLE);

        // then:
        verify(oauthClientService).getAccessTokenResponse();
        verify(oauthClientService, never()).refreshToken();
    }

    @Test
    public void whenTheStoredTokenWasCreatedBeforeTheLookupThenARefreshIsRequested()
            throws org.openhab.core.auth.client.oauth2.OAuthException, IOException, OAuthResponseException {
        // given:
        AccessTokenResponse storedResponse = storedResponseWithRefreshToken();
        storedResponse.setCreatedOn(Instant.now().minusSeconds(60));
        AccessTokenResponse refreshedResponse = new AccessTokenResponse();
        refreshedResponse.setAccessToken(ACCESS_TOKEN);
        OAuthClientService oauthClientService = mock(OAuthClientService.class);
        when(oauthClientService.getAccessTokenResponse()).thenReturn(storedResponse);
        when(oauthClientService.refreshToken()).thenReturn(refreshedResponse);
        OpenHabOAuthTokenRefresher refresher = createRefresher(oauthClientService);

        // when:
        refresher.refreshToken(MieleCloudBindingTestConstants.SERVICE_HANDLE);

        // then:
        verify(oauthClientService).refreshToken();
    }
}
