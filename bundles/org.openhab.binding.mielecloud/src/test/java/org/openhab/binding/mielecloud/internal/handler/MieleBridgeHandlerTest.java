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
package org.openhab.binding.mielecloud.internal.handler;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

import java.util.Objects;
import java.util.concurrent.ScheduledExecutorService;
import java.util.function.Function;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.openhab.binding.mielecloud.internal.MieleCloudBindingConstants;
import org.openhab.binding.mielecloud.internal.MieleCloudBindingConstants.I18NKeys;
import org.openhab.binding.mielecloud.internal.MieleCloudBindingTestConstants;
import org.openhab.binding.mielecloud.internal.auth.OAuthException;
import org.openhab.binding.mielecloud.internal.auth.OAuthTokenRefresher;
import org.openhab.binding.mielecloud.internal.auth.TransientOAuthException;
import org.openhab.binding.mielecloud.internal.webservice.ConnectionError;
import org.openhab.binding.mielecloud.internal.webservice.MieleWebservice;
import org.openhab.binding.mielecloud.internal.webservice.language.CombiningLanguageProvider;
import org.openhab.core.config.core.Configuration;
import org.openhab.core.thing.Bridge;
import org.openhab.core.thing.ThingStatus;
import org.openhab.core.thing.ThingStatusDetail;
import org.openhab.core.thing.ThingStatusInfo;
import org.openhab.core.thing.ThingUID;
import org.openhab.core.thing.binding.ThingHandlerCallback;

/**
 * Tests how the {@link MieleBridgeHandler} reacts to authorization failures, token refresh results and dispose.
 *
 * @author Simon Spielmann - Initial contribution
 */
@NonNullByDefault
public class MieleBridgeHandlerTest {
    private static final String SERVICE_HANDLE = MieleCloudBindingTestConstants.SERVICE_HANDLE;
    private static final int THRESHOLD = 6;

    @Nullable
    private Bridge bridge;
    @Nullable
    private MieleWebservice webservice;
    @Nullable
    private OAuthTokenRefresher tokenRefresher;
    @Nullable
    private ThingHandlerCallback callback;
    @Nullable
    private MieleBridgeHandler handler;

    @BeforeEach
    @SuppressWarnings("unchecked")
    public void setUp() {
        Bridge bridge = mock(Bridge.class);
        when(bridge.getUID()).thenReturn(
                new ThingUID(MieleCloudBindingConstants.THING_TYPE_BRIDGE, MieleCloudBindingTestConstants.BRIDGE_ID));
        when(bridge.getConfiguration()).thenReturn(new Configuration());
        when(bridge.getStatus()).thenReturn(ThingStatus.ONLINE);
        this.bridge = bridge;

        MieleWebservice webservice = mock(MieleWebservice.class);
        this.webservice = webservice;
        Function<ScheduledExecutorService, MieleWebservice> factory = mock(Function.class);
        when(factory.apply(any())).thenReturn(webservice);

        OAuthTokenRefresher tokenRefresher = mock(OAuthTokenRefresher.class);
        this.tokenRefresher = tokenRefresher;

        ThingHandlerCallback callback = mock(ThingHandlerCallback.class);
        this.callback = callback;

        MieleBridgeHandler handler = new MieleBridgeHandler(bridge, factory, tokenRefresher,
                mock(CombiningLanguageProvider.class));
        handler.setCallback(callback);
        this.handler = handler;
    }

    private MieleBridgeHandler handler() {
        return Objects.requireNonNull(handler);
    }

    private MieleWebservice webservice() {
        return Objects.requireNonNull(webservice);
    }

    private OAuthTokenRefresher tokenRefresher() {
        return Objects.requireNonNull(tokenRefresher);
    }

    private ThingHandlerCallback callback() {
        return Objects.requireNonNull(callback);
    }

    private void setBridgeStatus(ThingStatus status) {
        when(Objects.requireNonNull(bridge).getStatus()).thenReturn(status);
    }

    private void initializeAndClearInteractions() {
        handler().initialize();
        clearInvocations(webservice(), callback());
    }

    private void failRefresh(OAuthException exception) {
        doThrow(exception).when(tokenRefresher()).refreshToken(any());
    }

    private ThingStatusInfo singleReportedStatus() {
        ArgumentCaptor<ThingStatusInfo> captor = ArgumentCaptor.forClass(ThingStatusInfo.class);
        verify(callback()).statusUpdated(any(), captor.capture());
        return captor.getValue();
    }

    @Test
    public void whenTheRefreshFailsTemporarilyThenTheSseConnectionIsKeptAndNoConfigurationErrorIsReported() {
        // given:
        initializeAndClearInteractions();
        failRefresh(new TransientOAuthException("Bad http response, http code 500"));

        // when:
        handler().onConnectionError(ConnectionError.AUTHORIZATION_FAILED, 0);

        // then:
        verify(webservice(), never()).disconnectSse();
        verify(webservice(), never()).connectSse();
        verify(callback(), never()).statusUpdated(any(), any());
    }

    @Test
    public void whenTheRefreshFailsTemporarilyAboveTheThresholdThenTheBridgeGoesOfflineWithTheTransientText() {
        // given:
        initializeAndClearInteractions();
        failRefresh(new TransientOAuthException("Bad http response, http code 500"));

        // when:
        handler().onConnectionError(ConnectionError.AUTHORIZATION_FAILED, THRESHOLD + 1);

        // then:
        ThingStatusInfo status = singleReportedStatus();
        assertEquals(ThingStatus.OFFLINE, status.getStatus());
        assertNotEquals(ThingStatusDetail.CONFIGURATION_ERROR, status.getStatusDetail());
        assertEquals(I18NKeys.BRIDGE_STATUS_DESCRIPTION_TRANSIENT_HTTP_ERROR, status.getDescription());
        verify(webservice(), never()).disconnectSse();
    }

    @Test
    public void whenTheRefreshFailsTemporarilyAtTheThresholdThenTheStatusIsNotUpdated() {
        // given:
        initializeAndClearInteractions();
        failRefresh(new TransientOAuthException("An I/O error"));

        // when:
        handler().onConnectionError(ConnectionError.AUTHORIZATION_FAILED, THRESHOLD);

        // then:
        verify(callback(), never()).statusUpdated(any(), any());
    }

    @Test
    public void whenTheRefreshFailsTemporarilyWhileTheBridgeIsUnknownThenTheBridgeGoesOfflineWithTheTransientText() {
        // given:
        initializeAndClearInteractions();
        setBridgeStatus(ThingStatus.UNKNOWN);
        failRefresh(new TransientOAuthException("An I/O error"));

        // when:
        handler().onConnectionError(ConnectionError.AUTHORIZATION_FAILED, 0);

        // then:
        ThingStatusInfo status = singleReportedStatus();
        assertEquals(ThingStatus.OFFLINE, status.getStatus());
        assertEquals(I18NKeys.BRIDGE_STATUS_DESCRIPTION_TRANSIENT_HTTP_ERROR, status.getDescription());
        verify(webservice(), never()).disconnectSse();
    }

    @Test
    public void whenTheRefreshIsRejectedThenTheSseConnectionIsDisconnectedAndAConfigurationErrorIsReported() {
        // given:
        initializeAndClearInteractions();
        failRefresh(new OAuthException("Miele cloud service returned an illegal response"));

        // when:
        handler().onConnectionError(ConnectionError.AUTHORIZATION_FAILED, 0);

        // then:
        verify(webservice()).disconnectSse();
        ThingStatusInfo status = singleReportedStatus();
        assertEquals(ThingStatus.OFFLINE, status.getStatus());
        assertEquals(ThingStatusDetail.CONFIGURATION_ERROR, status.getStatusDetail());
        assertEquals(I18NKeys.BRIDGE_STATUS_DESCRIPTION_ACCESS_TOKEN_REFRESH_FAILED, status.getDescription());
    }

    @Test
    public void whenTheCredentialsAreMissingThenTheSseConnectionIsDisconnectedAndAConfigurationErrorIsReportedWithoutRetry() {
        // given:
        initializeAndClearInteractions();
        failRefresh(new OAuthException("No refresh token is available. Please authorize the account again."));

        // when:
        handler().onConnectionError(ConnectionError.AUTHORIZATION_FAILED, 0);

        // then:
        verify(webservice()).disconnectSse();
        verify(webservice(), never()).connectSse();
        verify(tokenRefresher()).refreshToken(any());
        ThingStatusInfo status = singleReportedStatus();
        assertEquals(ThingStatus.OFFLINE, status.getStatus());
        assertEquals(ThingStatusDetail.CONFIGURATION_ERROR, status.getStatusDetail());
        assertEquals(I18NKeys.BRIDGE_STATUS_DESCRIPTION_ACCESS_TOKEN_REFRESH_FAILED, status.getDescription());
    }

    @Test
    public void whenTheRefreshSucceedsThenTheSseConnectionIsRestarted() {
        // given:
        initializeAndClearInteractions();

        // when:
        handler().onConnectionError(ConnectionError.AUTHORIZATION_FAILED, 0);

        // then:
        verify(tokenRefresher()).refreshToken(any());
        verify(webservice()).connectSse();
        verify(webservice(), never()).disconnectSse();
        verify(callback(), never()).statusUpdated(any(), any());
    }

    @Test
    public void whenANewAccessTokenIsDeliveredThenItIsSetAndTheSseConnectionIsStarted() {
        // given:
        initializeAndClearInteractions();

        // when:
        handler().onNewAccessToken("DE_token");

        // then:
        verify(webservice()).setAccessToken("DE_token");
        verify(webservice()).connectSse();
    }

    @Test
    public void whenTheHandlerIsDisposedThenTheSseConnectionIsDisconnectedAndTheRefreshListenerIsRemoved() {
        // given:
        initializeAndClearInteractions();

        // when:
        handler().dispose();

        // then: the disconnect deactivates the SseConnection, which then neither reports errors nor reconnects
        verify(webservice()).disconnectSse();
        verify(webservice()).removeConnectionStatusListener(handler());
        verify(tokenRefresher()).unsetRefreshListener(SERVICE_HANDLE);
        verify(tokenRefresher(), never()).refreshToken(any());
    }

    @Test
    public void whenANonAuthorizationErrorIsReportedThenNoRefreshIsRequested() {
        // given:
        initializeAndClearInteractions();

        // when:
        handler().onConnectionError(ConnectionError.SSE_STREAM_ENDED, THRESHOLD + 1);

        // then:
        verify(tokenRefresher(), never()).refreshToken(any());
        assertEquals(ThingStatusDetail.COMMUNICATION_ERROR, singleReportedStatus().getStatusDetail());
    }
}
