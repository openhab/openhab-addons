/*
 * Copyright (c) 2010-2027 Contributors to the openHAB project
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
package org.openhab.binding.mielecloud.internal.webservice;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static org.openhab.binding.mielecloud.internal.util.ReflectionUtil.getPrivate;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Consumer;
import java.util.function.Supplier;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.eclipse.jetty.client.ContentResponse;
import org.eclipse.jetty.client.Request;
import org.eclipse.jetty.http.HttpFields;
import org.junit.jupiter.api.Test;
import org.mockito.stubbing.Answer;
import org.openhab.binding.mielecloud.internal.MieleCloudBindingTestConstants;
import org.openhab.binding.mielecloud.internal.auth.OAuthTokenRefresher;
import org.openhab.binding.mielecloud.internal.util.MockUtil;
import org.openhab.binding.mielecloud.internal.webservice.api.json.ActionsCollection;
import org.openhab.binding.mielecloud.internal.webservice.api.json.ProcessAction;
import org.openhab.binding.mielecloud.internal.webservice.exception.AuthorizationFailedException;
import org.openhab.binding.mielecloud.internal.webservice.exception.MieleWebserviceException;
import org.openhab.binding.mielecloud.internal.webservice.exception.MieleWebserviceTransientException;
import org.openhab.binding.mielecloud.internal.webservice.exception.RequestBudgetExhaustedException;
import org.openhab.binding.mielecloud.internal.webservice.exception.TooManyRequestsException;
import org.openhab.binding.mielecloud.internal.webservice.language.LanguageProvider;
import org.openhab.binding.mielecloud.internal.webservice.request.RequestFactory;
import org.openhab.binding.mielecloud.internal.webservice.retry.AuthorizationFailedRetryStrategy;
import org.openhab.binding.mielecloud.internal.webservice.retry.NTimesRetryStrategy;
import org.openhab.binding.mielecloud.internal.webservice.retry.RetryStrategy;
import org.openhab.binding.mielecloud.internal.webservice.retry.RetryStrategyCombiner;
import org.openhab.binding.mielecloud.internal.webservice.sse.ServerSentEvent;
import org.openhab.core.io.net.http.HttpClientFactory;

/**
 * @author Björn Lange - Initial contribution
 * @author Lukas Brinias - Add tests for request budget and action fetching
 */
@NonNullByDefault
public class DefaultMieleWebserviceTest {
    private static final String MESSAGE_INTERNAL_SERVER_ERROR = "{\"message\": \"Internal Server Error\"}";
    private static final String MESSAGE_SERVICE_UNAVAILABLE = "{\"message\": \"unavailable\"}";
    private static final String MESSAGE_INVALID_JSON = "{\"abc123: \"äfgh\"}";

    private static final String DEVICE_IDENTIFIER = "000124430016";

    private static final String SERVER_ADDRESS = "https://api.mcs3.miele.com";
    private static final String ENDPOINT_DEVICES = SERVER_ADDRESS + "/v1/devices/";
    private static final String ENDPOINT_EXTENSION_ACTIONS = "/actions";
    private static final String ENDPOINT_ACTIONS = ENDPOINT_DEVICES + DEVICE_IDENTIFIER + ENDPOINT_EXTENSION_ACTIONS;
    private static final String ENDPOINT_LOGOUT = SERVER_ADDRESS + "/thirdparty/logout";

    private static final String ACCESS_TOKEN = "DE_0123456789abcdef0123456789abcdef";

    private final RetryStrategy retryStrategy = new UncatchedRetryStrategy();
    private final Request request = mock(Request.class);

    @Test
    public void testDefaultRetryStrategyIsCombinationOfOneTimeRetryStrategyAndAuthorizationFailedStrategy()
            throws Exception {
        // given:
        HttpClientFactory httpClientFactory = mock(HttpClientFactory.class);
        when(httpClientFactory.createHttpClient(anyString())).thenReturn(MockUtil.mockHttpClient());
        LanguageProvider languageProvider = mock(LanguageProvider.class);
        OAuthTokenRefresher tokenRefresher = mock(OAuthTokenRefresher.class);
        ScheduledExecutorService scheduler = mock(ScheduledExecutorService.class);

        // when:
        DefaultMieleWebservice webservice = new DefaultMieleWebservice(MieleWebserviceConfiguration.builder()
                .withHttpClientFactory(httpClientFactory).withLanguageProvider(languageProvider)
                .withTokenRefresher(tokenRefresher).withServiceHandle(MieleCloudBindingTestConstants.SERVICE_HANDLE)
                .withScheduler(scheduler).build());

        // then:
        RetryStrategy retryStrategy = getPrivate(webservice, "retryStrategy");
        assertTrue(retryStrategy instanceof RetryStrategyCombiner);

        RetryStrategy first = getPrivate(retryStrategy, "first");
        assertTrue(first instanceof NTimesRetryStrategy);
        int numberOfRetries = getPrivate(first, "numberOfRetries");
        assertEquals(1, numberOfRetries);

        RetryStrategy second = getPrivate(retryStrategy, "second");
        assertTrue(second instanceof AuthorizationFailedRetryStrategy);
        OAuthTokenRefresher internalTokenRefresher = getPrivate(second, "tokenRefresher");
        assertEquals(tokenRefresher, internalTokenRefresher);
    }

    private ContentResponse createContentResponseMock(int errorCode, String content) {
        ContentResponse response = mock(ContentResponse.class);
        when(response.getStatus()).thenReturn(errorCode);
        when(response.getContentAsString()).thenReturn(content);
        return response;
    }

    private void performFetchActions() throws Exception {
        RequestFactory requestFactory = mock(RequestFactory.class);
        when(requestFactory.createGetRequest(ENDPOINT_ACTIONS, ACCESS_TOKEN)).thenReturn(request);

        ScheduledExecutorService scheduler = mock(ScheduledExecutorService.class);

        try (DefaultMieleWebservice webservice = new DefaultMieleWebservice(requestFactory, retryStrategy,
                new DeviceStateDispatcher(), scheduler)) {
            webservice.setAccessToken(ACCESS_TOKEN);

            webservice.fetchActions(DEVICE_IDENTIFIER);
        }
    }

    private void performFetchActionsExpectingFailure(ConnectionError expectedError) throws Exception {
        try {
            performFetchActions();
        } catch (MieleWebserviceException e) {
            assertEquals(expectedError, e.getConnectionError());
            throw e;
        } catch (MieleWebserviceTransientException e) {
            assertEquals(expectedError, e.getConnectionError());
            throw e;
        }
    }

    @Test
    public void testTimeoutExceptionWhilePerformingFetchActionsRequest() throws Exception {
        // given:
        when(request.send()).thenThrow(TimeoutException.class);

        // when:
        assertThrows(MieleWebserviceTransientException.class, () -> {
            performFetchActionsExpectingFailure(ConnectionError.TIMEOUT);
        });
    }

    @Test
    public void test500InternalServerErrorWhilePerformingFetchActionsRequest() throws Exception {
        // given:
        ContentResponse contentResponse = createContentResponseMock(500, MESSAGE_INTERNAL_SERVER_ERROR);
        when(request.send()).thenReturn(contentResponse);

        // when:
        assertThrows(MieleWebserviceTransientException.class, () -> {
            performFetchActionsExpectingFailure(ConnectionError.SERVER_ERROR);
        });
    }

    @Test
    public void test503ServiceUnavailableWhilePerformingFetchActionsRequest() throws Exception {
        // given:
        ContentResponse contentResponse = createContentResponseMock(503, MESSAGE_SERVICE_UNAVAILABLE);
        when(request.send()).thenReturn(contentResponse);

        // when:
        assertThrows(MieleWebserviceException.class, () -> {
            performFetchActionsExpectingFailure(ConnectionError.SERVICE_UNAVAILABLE);
        });
    }

    @Test
    public void testInvalidJsonWhilePerformingFetchActionsRequest() throws Exception {
        // given:
        ContentResponse contentResponse = createContentResponseMock(200, MESSAGE_INVALID_JSON);
        when(request.send()).thenReturn(contentResponse);

        // when:
        assertThrows(MieleWebserviceTransientException.class, () -> {
            performFetchActionsExpectingFailure(ConnectionError.RESPONSE_MALFORMED);
        });
    }

    @Test
    public void testInterruptedExceptionWhilePerformingFetchActionsRequest() throws Exception {
        // given:
        when(request.send()).thenThrow(InterruptedException.class);

        // when:
        assertThrows(MieleWebserviceException.class, () -> {
            performFetchActionsExpectingFailure(ConnectionError.REQUEST_INTERRUPTED);
        });
    }

    @Test
    public void testExecutionExceptionWhilePerformingFetchActionsRequest() throws Exception {
        // given:
        when(request.send()).thenThrow(ExecutionException.class);

        // when:
        assertThrows(MieleWebserviceException.class, () -> {
            performFetchActionsExpectingFailure(ConnectionError.REQUEST_EXECUTION_FAILED);
        });
    }

    @Test
    public void test400BadRequestWhilePerformingFetchActionsRequest() throws Exception {
        // given:
        ContentResponse response = createContentResponseMock(400, "{\"message\": \"grant_type is invalid\"}");
        when(request.send()).thenReturn(response);

        // when:
        assertThrows(MieleWebserviceException.class, () -> {
            performFetchActionsExpectingFailure(ConnectionError.OTHER_HTTP_ERROR);
        });
    }

    @Test
    public void test401UnauthorizedWhilePerformingFetchActionsRequest() throws Exception {
        // given:
        ContentResponse response = createContentResponseMock(401, "{\"message\": \"Unauthorized\"}");
        when(request.send()).thenReturn(response);

        // when:
        assertThrows(AuthorizationFailedException.class, () -> {
            performFetchActions();
        });
    }

    @Test
    public void test404NotFoundWhilePerformingFetchActionsRequest() throws Exception {
        // given:
        ContentResponse response = createContentResponseMock(404, "{\"message\": \"Not found\"}");
        when(request.send()).thenReturn(response);

        // when:
        assertThrows(MieleWebserviceException.class, () -> {
            performFetchActionsExpectingFailure(ConnectionError.OTHER_HTTP_ERROR);
        });
    }

    @Test
    public void test405MethodNotAllowedWhilePerformingFetchActionsRequest() throws Exception {
        // given:
        ContentResponse response = createContentResponseMock(405, "{\"message\": \"HTTP 405 Method Not Allowed\"}");
        when(request.send()).thenReturn(response);

        // when:
        assertThrows(MieleWebserviceException.class, () -> {
            performFetchActionsExpectingFailure(ConnectionError.OTHER_HTTP_ERROR);
        });
    }

    @Test
    public void test429TooManyRequestsWhilePerformingFetchActionsRequest() throws Exception {
        // given:
        HttpFields headerFields = mock(HttpFields.class);
        when(headerFields.contains(anyString())).thenReturn(false);

        ContentResponse response = createContentResponseMock(429, "{\"message\": \"Too Many Requests\"}");
        when(response.getHeaders()).thenReturn(headerFields);

        when(request.send()).thenReturn(response);

        // when:
        assertThrows(TooManyRequestsException.class, () -> {
            performFetchActions();
        });
    }

    @Test
    public void test502BadGatewayWhilePerforminggFetchActionsRequest() throws Exception {
        // given:
        ContentResponse response = createContentResponseMock(502, "{\"message\": \"Bad Gateway\"}");
        when(request.send()).thenReturn(response);

        // when:
        assertThrows(MieleWebserviceException.class, () -> {
            performFetchActionsExpectingFailure(ConnectionError.OTHER_HTTP_ERROR);
        });
    }

    @Test
    public void testMalformatedBodyWhilePerforminggFetchActionsRequest() throws Exception {
        // given:
        ContentResponse response = createContentResponseMock(502, "{\"message \"Bad Gateway\"}");
        when(request.send()).thenReturn(response);

        // when:
        assertThrows(MieleWebserviceException.class, () -> {
            performFetchActionsExpectingFailure(ConnectionError.OTHER_HTTP_ERROR);
        });
    }

    private void fillRequestMockWithDefaultContent() throws InterruptedException, TimeoutException, ExecutionException {
        ContentResponse response = createContentResponseMock(200,
                "{\"000124430016\":{\"ident\": {\"deviceName\": \"MyFancyHood\", \"deviceIdentLabel\": {\"fabNumber\": \"000124430016\"}}}}");
        when(request.send()).thenReturn(response);
    }

    @Test
    public void testAddDeviceStateListenerIsDelegatedToDeviceStateDispatcher() throws Exception {
        // given:
        RequestFactory requestFactory = mock(RequestFactory.class);
        DeviceStateDispatcher dispatcher = mock(DeviceStateDispatcher.class);
        ScheduledExecutorService scheduler = mock(ScheduledExecutorService.class);

        try (DefaultMieleWebservice webservice = new DefaultMieleWebservice(requestFactory, new NTimesRetryStrategy(0),
                dispatcher, scheduler)) {
            DeviceStateListener listener = mock(DeviceStateListener.class);

            // when:
            webservice.addDeviceStateListener(listener);

            // then:
            verify(dispatcher).addListener(listener);
            verifyNoMoreInteractions(dispatcher);
        }
    }

    @Test
    public void testFetchActionsDelegatesDeviceStateListenerDispatchingToDeviceStateDispatcher() throws Exception {
        // given:
        fillRequestMockWithDefaultContent();

        RequestFactory requestFactory = mock(RequestFactory.class);
        when(requestFactory.createGetRequest(ENDPOINT_ACTIONS, ACCESS_TOKEN)).thenReturn(request);

        DeviceStateDispatcher dispatcher = mock(DeviceStateDispatcher.class);

        ScheduledExecutorService scheduler = mock(ScheduledExecutorService.class);

        try (DefaultMieleWebservice webservice = new DefaultMieleWebservice(requestFactory, retryStrategy, dispatcher,
                scheduler)) {
            webservice.setAccessToken(ACCESS_TOKEN);

            // when:
            webservice.fetchActions(DEVICE_IDENTIFIER);

            // then:
            verify(dispatcher).dispatchActionStateUpdates(any(), any());
            verifyNoMoreInteractions(dispatcher);
        }
    }

    @Test
    public void testFetchActionsThrowsMieleWebserviceTransientExceptionWhenRequestContentIsMalformatted()
            throws Exception {
        // given:
        ContentResponse response = createContentResponseMock(200, "{\"}");
        when(request.send()).thenReturn(response);

        RequestFactory requestFactory = mock(RequestFactory.class);
        when(requestFactory.createGetRequest(ENDPOINT_ACTIONS, ACCESS_TOKEN)).thenReturn(request);

        ScheduledExecutorService scheduler = mock(ScheduledExecutorService.class);

        try (DefaultMieleWebservice webservice = new DefaultMieleWebservice(requestFactory, retryStrategy,
                new DeviceStateDispatcher(), scheduler)) {
            webservice.setAccessToken(ACCESS_TOKEN);

            // when:
            assertThrows(MieleWebserviceTransientException.class, () -> {
                webservice.fetchActions(DEVICE_IDENTIFIER);
            });
        }
    }

    @Test
    public void testPutProcessActionSendsRequestWithCorrectJsonContent() throws Exception {
        // given:
        ContentResponse response = createContentResponseMock(204, "");
        when(request.send()).thenReturn(response);

        RequestFactory requestFactory = mock(RequestFactory.class);
        when(requestFactory.createPutRequest(ENDPOINT_ACTIONS, ACCESS_TOKEN, "{\"processAction\":1}"))
                .thenReturn(request);

        ScheduledExecutorService scheduler = mock(ScheduledExecutorService.class);

        try (DefaultMieleWebservice webservice = new DefaultMieleWebservice(requestFactory, new NTimesRetryStrategy(0),
                new DeviceStateDispatcher(), scheduler)) {
            webservice.setAccessToken(ACCESS_TOKEN);

            // when:
            webservice.putProcessAction(DEVICE_IDENTIFIER, ProcessAction.START);

            // then:
            verify(request).send();
            verifyNoMoreInteractions(request);
        }
    }

    @Test
    public void testPutProcessActionThrowsIllegalArgumentExceptionWhenProcessActionIsUnknown() throws Exception {
        // given:
        RequestFactory requestFactory = mock(RequestFactory.class);

        ScheduledExecutorService scheduler = mock(ScheduledExecutorService.class);

        try (DefaultMieleWebservice webservice = new DefaultMieleWebservice(requestFactory, retryStrategy,
                new DeviceStateDispatcher(), scheduler)) {
            // when:
            assertThrows(IllegalArgumentException.class, () -> {
                webservice.putProcessAction(DEVICE_IDENTIFIER, ProcessAction.UNKNOWN);
            });
        }
    }

    @Test
    public void testPutProcessActionThrowsTooManyRequestsExceptionWhenHttpResponseCodeIs429() throws Exception {
        // given:
        HttpFields responseHeaders = mock(HttpFields.class);
        when(responseHeaders.contains(anyString())).thenReturn(false);

        ContentResponse response = createContentResponseMock(429, "{\"message\":\"Too many requests\"}");
        when(response.getHeaders()).thenReturn(responseHeaders);

        when(request.send()).thenReturn(response);

        RequestFactory requestFactory = mock(RequestFactory.class);
        when(requestFactory.createPutRequest(ENDPOINT_ACTIONS, ACCESS_TOKEN, "{\"processAction\":1}"))
                .thenReturn(request);

        ScheduledExecutorService scheduler = mock(ScheduledExecutorService.class);

        try (DefaultMieleWebservice webservice = new DefaultMieleWebservice(requestFactory, new NTimesRetryStrategy(0),
                new DeviceStateDispatcher(), scheduler)) {
            webservice.setAccessToken(ACCESS_TOKEN);

            // when:
            assertThrows(TooManyRequestsException.class, () -> {
                webservice.putProcessAction(DEVICE_IDENTIFIER, ProcessAction.START);
            });
        }
    }

    @Test
    public void testPutLightSendsRequestWithCorrectJsonContentWhenTurningTheLightOn() throws Exception {
        // given:
        ContentResponse response = createContentResponseMock(204, "");
        when(request.send()).thenReturn(response);

        RequestFactory requestFactory = mock(RequestFactory.class);
        when(requestFactory.createPutRequest(ENDPOINT_ACTIONS, ACCESS_TOKEN, "{\"light\":1}")).thenReturn(request);

        ScheduledExecutorService scheduler = mock(ScheduledExecutorService.class);

        try (DefaultMieleWebservice webservice = new DefaultMieleWebservice(requestFactory, new NTimesRetryStrategy(0),
                new DeviceStateDispatcher(), scheduler)) {
            webservice.setAccessToken(ACCESS_TOKEN);

            // when:
            webservice.putLight(DEVICE_IDENTIFIER, true);

            // then:
            verify(request).send();
            verifyNoMoreInteractions(request);
        }
    }

    @Test
    public void testPutLightSendsRequestWithCorrectJsonContentWhenTurningTheLightOff() throws Exception {
        // given:
        ContentResponse response = createContentResponseMock(204, "");
        when(request.send()).thenReturn(response);

        RequestFactory requestFactory = mock(RequestFactory.class);
        when(requestFactory.createPutRequest(ENDPOINT_ACTIONS, ACCESS_TOKEN, "{\"light\":2}")).thenReturn(request);

        ScheduledExecutorService scheduler = mock(ScheduledExecutorService.class);

        try (DefaultMieleWebservice webservice = new DefaultMieleWebservice(requestFactory, new NTimesRetryStrategy(0),
                new DeviceStateDispatcher(), scheduler)) {
            webservice.setAccessToken(ACCESS_TOKEN);

            // when:
            webservice.putLight(DEVICE_IDENTIFIER, false);

            // then:
            verify(request).send();
            verifyNoMoreInteractions(request);
        }
    }

    @Test
    public void testPutLightThrowsTooManyRequestsExceptionWhenHttpResponseCodeIs429() throws Exception {
        // given:
        HttpFields responseHeaders = mock(HttpFields.class);
        when(responseHeaders.contains(anyString())).thenReturn(false);

        ContentResponse response = createContentResponseMock(429, "{\"message\":\"Too many requests\"}");
        when(response.getHeaders()).thenReturn(responseHeaders);

        when(request.send()).thenReturn(response);

        RequestFactory requestFactory = mock(RequestFactory.class);
        when(requestFactory.createPutRequest(ENDPOINT_ACTIONS, ACCESS_TOKEN, "{\"light\":2}")).thenReturn(request);

        ScheduledExecutorService scheduler = mock(ScheduledExecutorService.class);

        try (DefaultMieleWebservice webservice = new DefaultMieleWebservice(requestFactory, new NTimesRetryStrategy(0),
                new DeviceStateDispatcher(), scheduler)) {
            webservice.setAccessToken(ACCESS_TOKEN);

            // when:
            assertThrows(TooManyRequestsException.class, () -> {
                webservice.putLight(DEVICE_IDENTIFIER, false);
            });
        }
    }

    @Test
    public void testLogoutInvalidatesAccessTokenOnSuccess() throws Exception {
        // given:
        ContentResponse response = createContentResponseMock(204, "");
        when(request.send()).thenReturn(response);

        RequestFactory requestFactory = mock(RequestFactory.class);
        when(requestFactory.createPostRequest(ENDPOINT_LOGOUT, ACCESS_TOKEN)).thenReturn(request);

        ScheduledExecutorService scheduler = mock(ScheduledExecutorService.class);

        try (DefaultMieleWebservice webservice = new DefaultMieleWebservice(requestFactory, retryStrategy,
                new DeviceStateDispatcher(), scheduler)) {
            webservice.setAccessToken(ACCESS_TOKEN);

            // when:
            webservice.logout();

            // then:
            assertFalse(webservice.hasAccessToken());
            verify(request).send();
            verifyNoMoreInteractions(request);
        }
    }

    @Test
    public void testLogoutThrowsMieleWebserviceExceptionWhenMieleWebserviceTransientExceptionIsThrownInternally()
            throws Exception {
        // given:
        when(request.send()).thenThrow(TimeoutException.class);

        RequestFactory requestFactory = mock(RequestFactory.class);
        when(requestFactory.createPostRequest(ENDPOINT_LOGOUT, ACCESS_TOKEN)).thenReturn(request);

        ScheduledExecutorService scheduler = mock(ScheduledExecutorService.class);

        try (DefaultMieleWebservice webservice = new DefaultMieleWebservice(requestFactory, retryStrategy,
                new DeviceStateDispatcher(), scheduler)) {
            webservice.setAccessToken(ACCESS_TOKEN);

            // when:
            assertThrows(MieleWebserviceException.class, () -> {
                webservice.logout();
            });
        }
    }

    @Test
    public void testLogoutInvalidatesAccessTokenWhenOperationFails() throws Exception {
        // given:
        when(request.send()).thenThrow(TimeoutException.class);

        RequestFactory requestFactory = mock(RequestFactory.class);
        when(requestFactory.createPostRequest(ENDPOINT_LOGOUT, ACCESS_TOKEN)).thenReturn(request);

        ScheduledExecutorService scheduler = mock(ScheduledExecutorService.class);

        try (DefaultMieleWebservice webservice = new DefaultMieleWebservice(requestFactory, retryStrategy,
                new DeviceStateDispatcher(), scheduler)) {
            webservice.setAccessToken(ACCESS_TOKEN);

            // when:
            try {
                webservice.logout();
            } catch (MieleWebserviceException e) {
            }

            // then:
            assertFalse(webservice.hasAccessToken());
        }
    }

    @Test
    public void testRemoveDeviceStateListenerIsDelegatedToDeviceStateDispatcher() throws Exception {
        // given:
        RequestFactory requestFactory = mock(RequestFactory.class);

        DeviceStateDispatcher dispatcher = mock(DeviceStateDispatcher.class);

        ScheduledExecutorService scheduler = mock(ScheduledExecutorService.class);

        try (DefaultMieleWebservice webservice = new DefaultMieleWebservice(requestFactory, new NTimesRetryStrategy(0),
                dispatcher, scheduler)) {
            DeviceStateListener listener = mock(DeviceStateListener.class);
            webservice.addDeviceStateListener(listener);

            // when:
            webservice.removeDeviceStateListener(listener);

            // then:
            verify(dispatcher).addListener(listener);
            verify(dispatcher).removeListener(listener);
            verifyNoMoreInteractions(dispatcher);
        }
    }

    @Test
    public void testPutPowerStateSendsRequestWithCorrectJsonContentWhenSwitchingTheDeviceOn() throws Exception {
        // given:
        ContentResponse response = createContentResponseMock(204, "");
        when(request.send()).thenReturn(response);

        RequestFactory requestFactory = mock(RequestFactory.class);
        when(requestFactory.createPutRequest(ENDPOINT_ACTIONS, ACCESS_TOKEN, "{\"powerOn\":true}")).thenReturn(request);

        ScheduledExecutorService scheduler = mock(ScheduledExecutorService.class);

        try (DefaultMieleWebservice webservice = new DefaultMieleWebservice(requestFactory, new NTimesRetryStrategy(0),
                new DeviceStateDispatcher(), scheduler)) {
            webservice.setAccessToken(ACCESS_TOKEN);

            // when:
            webservice.putPowerState(DEVICE_IDENTIFIER, true);

            // then:
            verify(request).send();
            verifyNoMoreInteractions(request);
        }
    }

    @Test
    public void testPutPowerStateSendsRequestWithCorrectJsonContentWhenDeviceIsSwitchedOff() throws Exception {
        // given:
        ContentResponse response = createContentResponseMock(204, "");
        when(request.send()).thenReturn(response);

        RequestFactory requestFactory = mock(RequestFactory.class);
        when(requestFactory.createPutRequest(ENDPOINT_ACTIONS, ACCESS_TOKEN, "{\"powerOff\":true}"))
                .thenReturn(request);

        ScheduledExecutorService scheduler = mock(ScheduledExecutorService.class);

        try (DefaultMieleWebservice webservice = new DefaultMieleWebservice(requestFactory, new NTimesRetryStrategy(0),
                new DeviceStateDispatcher(), scheduler)) {
            webservice.setAccessToken(ACCESS_TOKEN);

            // when:
            webservice.putPowerState(DEVICE_IDENTIFIER, false);

            // then:
            verify(request).send();
            verifyNoMoreInteractions(request);
        }
    }

    @Test
    public void testPutPowerStateThrowsTooManyRequestsExceptionWhenHttpResponseCodeIs429() throws Exception {
        // given:
        HttpFields responseHeaders = mock(HttpFields.class);
        when(responseHeaders.contains(anyString())).thenReturn(false);

        ContentResponse response = createContentResponseMock(429, "{\"message\":\"Too many requests\"}");
        when(response.getHeaders()).thenReturn(responseHeaders);

        when(request.send()).thenReturn(response);

        RequestFactory requestFactory = mock(RequestFactory.class);
        when(requestFactory.createPutRequest(ENDPOINT_ACTIONS, ACCESS_TOKEN, "{\"powerOff\":true}"))
                .thenReturn(request);

        ScheduledExecutorService scheduler = mock(ScheduledExecutorService.class);

        try (DefaultMieleWebservice webservice = new DefaultMieleWebservice(requestFactory, new NTimesRetryStrategy(0),
                new DeviceStateDispatcher(), scheduler)) {
            webservice.setAccessToken(ACCESS_TOKEN);

            // when:
            assertThrows(TooManyRequestsException.class, () -> {
                webservice.putPowerState(DEVICE_IDENTIFIER, false);
            });
        }
    }

    @Test
    public void testPutProgramResultsInARequestWithCorrectJson() throws Exception {
        // given:
        ContentResponse response = createContentResponseMock(204, "");
        when(request.send()).thenReturn(response);
        RequestFactory requestFactory = mock(RequestFactory.class);
        when(requestFactory.createPutRequest(ENDPOINT_ACTIONS, ACCESS_TOKEN, "{\"programId\":1}")).thenReturn(request);

        ScheduledExecutorService scheduler = mock(ScheduledExecutorService.class);

        try (DefaultMieleWebservice webservice = new DefaultMieleWebservice(requestFactory, new NTimesRetryStrategy(0),
                new DeviceStateDispatcher(), scheduler)) {
            webservice.setAccessToken(ACCESS_TOKEN);

            // when:
            webservice.putProgram(DEVICE_IDENTIFIER, 1);

            // then:
            verify(request).send();
            verifyNoMoreInteractions(request);
        }
    }

    @Test
    public void testDispatchDeviceStateIsDelegatedToDeviceStateDispatcher() throws Exception {
        // given:
        RequestFactory requestFactory = mock(RequestFactory.class);
        DeviceStateDispatcher dispatcher = mock(DeviceStateDispatcher.class);
        ScheduledExecutorService scheduler = mock(ScheduledExecutorService.class);

        try (DefaultMieleWebservice webservice = new DefaultMieleWebservice(requestFactory, new NTimesRetryStrategy(0),
                dispatcher, scheduler)) {
            // when:
            webservice.dispatchDeviceState(DEVICE_IDENTIFIER);

            // then:
            verify(dispatcher).dispatchDeviceState(DEVICE_IDENTIFIER);
            verifyNoMoreInteractions(dispatcher);
        }
    }

    @Test
    public void receivingSseActionsEventNotifiesConnectionAlive() throws Exception {
        // given:
        var requestFactory = mock(RequestFactory.class);
        var dispatcher = mock(DeviceStateDispatcher.class);
        var scheduler = mock(ScheduledExecutorService.class);

        var connectionStatusListener = mock(ConnectionStatusListener.class);

        try (var webservice = new DefaultMieleWebservice(requestFactory, new NTimesRetryStrategy(0), dispatcher,
                scheduler)) {
            webservice.addConnectionStatusListener(connectionStatusListener);

            var actionsEvent = new ServerSentEvent(DefaultMieleWebservice.SSE_EVENT_TYPE_ACTIONS, "{}");

            // when:
            webservice.onServerSentEvent(actionsEvent);

            // then:
            verify(connectionStatusListener).onConnectionAlive();
        }
    }

    @Test
    public void receivingSseActionsEventWithNonJsonPayloadDoesNothing() throws Exception {
        // given:
        var requestFactory = mock(RequestFactory.class);
        var dispatcher = mock(DeviceStateDispatcher.class);
        var scheduler = mock(ScheduledExecutorService.class);

        try (var webservice = new DefaultMieleWebservice(requestFactory, new NTimesRetryStrategy(0), dispatcher,
                scheduler)) {
            webservice.setAccessToken(ACCESS_TOKEN);

            var actionsEvent = new ServerSentEvent(DefaultMieleWebservice.SSE_EVENT_TYPE_ACTIONS,
                    "{\"" + DEVICE_IDENTIFIER + "\": {}");

            // when:
            webservice.onServerSentEvent(actionsEvent);

            // then:
            verifyNoMoreInteractions(dispatcher);
        }
    }

    @Test
    public void receivingSseActionsEventUsesThePayloadByDefaultAndSendsNoRequest() throws Exception {
        // given:
        var payload = "{\"" + DEVICE_IDENTIFIER + "\": {\"processAction\": [1, 2], \"powerOn\": true}}";
        var requestFactory = mock(RequestFactory.class);
        var dispatcher = mock(DeviceStateDispatcher.class);
        var scheduler = mock(ScheduledExecutorService.class);

        try (var webservice = new DefaultMieleWebservice(requestFactory, new NTimesRetryStrategy(0), dispatcher,
                scheduler)) {
            webservice.setAccessToken(ACCESS_TOKEN);

            var actionsEvent = new ServerSentEvent(DefaultMieleWebservice.SSE_EVENT_TYPE_ACTIONS, payload);

            // when:
            webservice.onServerSentEvent(actionsEvent);

            // then:
            verify(dispatcher).dispatchActionStateUpdates(DEVICE_IDENTIFIER,
                    ActionsCollection.fromJson(payload).getActions(DEVICE_IDENTIFIER));
            verifyNoMoreInteractions(dispatcher);
            verifyNoInteractions(requestFactory);
        }
    }

    @Test
    public void aServiceUnavailableAnswerIsNotRetriedAtOnceAndPausesFurtherRequests() throws Exception {
        // given:
        var requestFactory = mock(RequestFactory.class);
        when(requestFactory.createGetRequest(ENDPOINT_ACTIONS, ACCESS_TOKEN)).thenReturn(request);
        var response = createContentResponseMock(503, MESSAGE_SERVICE_UNAVAILABLE);
        when(request.send()).thenReturn(response);
        var scheduler = mock(ScheduledExecutorService.class);

        try (var webservice = new DefaultMieleWebservice(requestFactory, new NTimesRetryStrategy(1),
                new DeviceStateDispatcher(), scheduler, new RequestBudget(5))) {
            webservice.setAccessToken(ACCESS_TOKEN);

            // when:
            assertThrows(MieleWebserviceException.class, () -> webservice.fetchActions(DEVICE_IDENTIFIER));

            // then: the default retry would have sent a second request
            verify(request, times(1)).send();

            // and: while the pause runs, further fetches are dropped without a request
            webservice.fetchActions(DEVICE_IDENTIFIER);
            verify(request, times(1)).send();
        }
    }

    @Test
    public void fetchesBeyondTheBudgetAreDroppedWithoutRequestOrError() throws Exception {
        // given:
        var requestFactory = mock(RequestFactory.class);
        when(requestFactory.createGetRequest(ENDPOINT_ACTIONS, ACCESS_TOKEN)).thenReturn(request);
        var response = createContentResponseMock(200, "{}");
        when(request.send()).thenReturn(response);
        var dispatcher = mock(DeviceStateDispatcher.class);
        var scheduler = mock(ScheduledExecutorService.class);

        try (var webservice = new DefaultMieleWebservice(requestFactory, retryStrategy, dispatcher, scheduler,
                new RequestBudget(3))) {
            webservice.setAccessToken(ACCESS_TOKEN);

            // when:
            webservice.fetchActions(DEVICE_IDENTIFIER);
            webservice.fetchActions(DEVICE_IDENTIFIER);
            webservice.fetchActions(DEVICE_IDENTIFIER);

            // then:
            verify(request, times(2)).send();
            verify(dispatcher, times(2)).dispatchActionStateUpdates(eq(DEVICE_IDENTIFIER), any());
        }
    }

    @Test
    public void aCommandTheBudgetRefusesIsNotWaitedForAndSendsNothing() throws Exception {
        // given: the only slot of the budget is taken
        var requestFactory = mock(RequestFactory.class);
        var scheduler = mock(ScheduledExecutorService.class);
        var budget = new RequestBudget(1);
        assertTrue(budget.tryAcquire());

        try (var webservice = new DefaultMieleWebservice(requestFactory, retryStrategy, new DeviceStateDispatcher(),
                scheduler, budget)) {
            webservice.setAccessToken(ACCESS_TOKEN);

            // when:
            var refusal = assertThrows(RequestBudgetExhaustedException.class,
                    () -> webservice.putLight(DEVICE_IDENTIFIER, true));

            // then:
            assertTrue(refusal.getWait().toSeconds() >= 50);
            verifyNoInteractions(requestFactory);
        }
    }

    @Test
    public void aCommandIsRefusedWhileTheBudgetIsPausedAndSendsNothing() throws Exception {
        // given:
        var requestFactory = mock(RequestFactory.class);
        var scheduler = mock(ScheduledExecutorService.class);
        var budget = new RequestBudget(5);
        budget.rateLimited();

        try (var webservice = new DefaultMieleWebservice(requestFactory, retryStrategy, new DeviceStateDispatcher(),
                scheduler, budget)) {
            webservice.setAccessToken(ACCESS_TOKEN);

            // when:
            assertThrows(RequestBudgetExhaustedException.class, () -> webservice.putLight(DEVICE_IDENTIFIER, true));

            // then:
            verify(requestFactory, never()).createPutRequest(anyString(), anyString(), anyString());
        }
    }

    private static ServerSentEvent actionsEvent(int processAction) {
        return new ServerSentEvent(DefaultMieleWebservice.SSE_EVENT_TYPE_ACTIONS,
                "{\"" + DEVICE_IDENTIFIER + "\": {\"processAction\": [" + processAction + "]}}");
    }

    private static String devicesJson(String deviceIdentifier, int status, int temperature, int remainingMinutes) {
        return "{\"" + deviceIdentifier + "\": {\"ident\": {}, \"state\": {\"status\": {\"value_raw\": " + status
                + "}, \"remainingTime\": [0, " + remainingMinutes + "], \"temperature\": [{\"value_raw\": "
                + temperature + ", \"unit\": \"Celsius\"}]}}}";
    }

    /**
     * Records what the webservice schedules instead of running it.
     */
    private static class RecordingScheduler {
        final List<Runnable> tasks = new ArrayList<>();
        final List<Long> delays = new ArrayList<>();
        final List<ScheduledFuture<?>> futures = new ArrayList<>();
        final ScheduledExecutorService scheduler = mock(ScheduledExecutorService.class);
        Runnable whileScheduling = () -> {
        };

        RecordingScheduler() {
            when(scheduler.schedule(any(Runnable.class), anyLong(), any(TimeUnit.class))).thenAnswer(invocation -> {
                tasks.add(invocation.getArgument(0));
                delays.add(invocation.getArgument(1));
                ScheduledFuture<?> future = mock(ScheduledFuture.class);
                futures.add(future);
                whileScheduling.run();
                return future;
            });
        }
    }

    private ServerSentEvent devicesEvent(int status, int temperature, int remainingMinutes) {
        return new ServerSentEvent("devices", devicesJson(DEVICE_IDENTIFIER, status, temperature, remainingMinutes));
    }

    @Test
    public void aDeviceThatIsFetchedIgnoresTheActionsAnnouncement() throws Exception {
        // given:
        var requestFactory = mock(RequestFactory.class);
        var dispatcher = mock(DeviceStateDispatcher.class);
        var scheduler = new RecordingScheduler();

        try (var webservice = new DefaultMieleWebservice(requestFactory, new NTimesRetryStrategy(0), dispatcher,
                scheduler.scheduler)) {
            webservice.setAccessToken(ACCESS_TOKEN);
            webservice.setFetchActionsPolicy(deviceId -> true);

            var actionsEvent = new ServerSentEvent(DefaultMieleWebservice.SSE_EVENT_TYPE_ACTIONS,
                    "{\"" + DEVICE_IDENTIFIER + "\": {\"processAction\": [1, 2]}}");

            // when:
            webservice.onServerSentEvent(actionsEvent);

            // then: neither the stale payload is used nor a request sent nor a fetch scheduled
            verifyNoInteractions(requestFactory);
            verifyNoInteractions(dispatcher);
            assertTrue(scheduler.tasks.isEmpty());
        }
    }

    @Test
    public void aDeviceSeenForTheFirstTimeIsFetchedAfterTheDelayAndTheFetchDispatchesItsActions() throws Exception {
        // given:
        var requestFactory = mock(RequestFactory.class);
        when(requestFactory.createGetRequest(ENDPOINT_ACTIONS, ACCESS_TOKEN)).thenReturn(request);
        var response = createContentResponseMock(200, "{}");
        when(request.send()).thenReturn(response);
        var dispatcher = mock(DeviceStateDispatcher.class);
        var scheduler = new RecordingScheduler();

        try (var webservice = new DefaultMieleWebservice(requestFactory, new NTimesRetryStrategy(0), dispatcher,
                scheduler.scheduler)) {
            webservice.setAccessToken(ACCESS_TOKEN);
            webservice.setFetchActionsPolicy(deviceId -> true);

            // when:
            webservice.onServerSentEvent(devicesEvent(5, 100, 20));

            // then: nothing is sent before the delay has passed
            assertEquals(List.of(2L), scheduler.delays);
            verifyNoInteractions(requestFactory);

            // and when the delay has passed:
            scheduler.tasks.get(0).run();

            // then:
            verify(request, times(1)).send();
            verify(dispatcher).dispatchActionStateUpdates(eq(DEVICE_IDENTIFIER), any());
        }
    }

    @Test
    public void aDeviceWithoutTheOptInIsNotFetchedAfterAStateChange() throws Exception {
        // given:
        var requestFactory = mock(RequestFactory.class);
        var scheduler = new RecordingScheduler();

        try (var webservice = new DefaultMieleWebservice(requestFactory, new NTimesRetryStrategy(0),
                new DeviceStateDispatcher(), scheduler.scheduler)) {
            // when:
            webservice.onServerSentEvent(devicesEvent(5, 100, 20));
            webservice.onServerSentEvent(devicesEvent(7, 100, 20));

            // then:
            assertTrue(scheduler.tasks.isEmpty());
        }
    }

    @Test
    public void aChangeOfOnlyTheTemperatureAndTheRemainingTimeDoesNotScheduleAFetch() throws Exception {
        // given:
        var requestFactory = mock(RequestFactory.class);
        var scheduler = new RecordingScheduler();

        try (var webservice = new DefaultMieleWebservice(requestFactory, new NTimesRetryStrategy(0),
                new DeviceStateDispatcher(), scheduler.scheduler)) {
            webservice.setFetchActionsPolicy(deviceId -> true);
            webservice.onServerSentEvent(devicesEvent(5, 100, 20));
            assertEquals(1, scheduler.tasks.size());

            // when:
            webservice.onServerSentEvent(devicesEvent(5, 101, 19));
            webservice.onServerSentEvent(devicesEvent(5, 102, 19));

            // then:
            assertEquals(1, scheduler.tasks.size());
        }
    }

    @Test
    public void aHandlerThatIsInitializedAgainGetsTheActionsWithoutAStateChange() throws Exception {
        // given: a device whose state and actions are known
        var requestFactory = mock(RequestFactory.class);
        when(requestFactory.createGetRequest(ENDPOINT_ACTIONS, ACCESS_TOKEN)).thenReturn(request);
        var response = createContentResponseMock(200, "{}");
        when(request.send()).thenReturn(response);
        var listener = mock(DeviceStateListener.class);
        var scheduler = new RecordingScheduler();

        try (var webservice = new DefaultMieleWebservice(requestFactory, new NTimesRetryStrategy(0),
                new DeviceStateDispatcher(), scheduler.scheduler)) {
            webservice.setAccessToken(ACCESS_TOKEN);
            webservice.setFetchActionsPolicy(deviceId -> true);
            webservice.addDeviceStateListener(listener);
            webservice.dispatchDeviceState(DEVICE_IDENTIFIER);
            assertTrue(scheduler.tasks.isEmpty(), "Fetched before the device is known");
            webservice.onServerSentEvent(devicesEvent(5, 100, 20));
            scheduler.tasks.get(0).run();

            // when:
            webservice.dispatchDeviceState(DEVICE_IDENTIFIER);
            scheduler.tasks.get(1).run();

            // then:
            verify(listener, times(2)).onProcessActionUpdated(any());
        }
    }

    @Test
    public void theCountdownToADelayedStartDoesNotScheduleAFetch() throws Exception {
        // given:
        var requestFactory = mock(RequestFactory.class);
        var scheduler = new RecordingScheduler();
        String waiting = "{\"" + DEVICE_IDENTIFIER
                + "\": {\"ident\": {}, \"state\": {\"status\": {\"value_raw\": 4}, \"startTime\": [0, %d]}}}";

        try (var webservice = new DefaultMieleWebservice(requestFactory, new NTimesRetryStrategy(0),
                new DeviceStateDispatcher(), scheduler.scheduler)) {
            webservice.setFetchActionsPolicy(deviceId -> true);
            webservice.onServerSentEvent(new ServerSentEvent("devices", waiting.formatted(55)));
            assertEquals(1, scheduler.tasks.size());

            // when:
            webservice.onServerSentEvent(new ServerSentEvent("devices", waiting.formatted(54)));

            // then:
            assertEquals(1, scheduler.tasks.size());
        }
    }

    @Test
    public void aChangeOfTheStatusSchedulesAFetchAndANewerChangeReplacesAPendingOne() throws Exception {
        // given:
        var requestFactory = mock(RequestFactory.class);
        var scheduler = new RecordingScheduler();

        try (var webservice = new DefaultMieleWebservice(requestFactory, new NTimesRetryStrategy(0),
                new DeviceStateDispatcher(), scheduler.scheduler)) {
            webservice.setFetchActionsPolicy(deviceId -> true);
            webservice.onServerSentEvent(devicesEvent(5, 100, 20));

            // when:
            webservice.onServerSentEvent(devicesEvent(7, 100, 20));

            // then:
            assertEquals(2, scheduler.tasks.size());
            verify(scheduler.futures.get(0)).cancel(false);
            verify(scheduler.futures.get(1), never()).cancel(anyBoolean());
        }
    }

    @Test
    public void aFetchTheBudgetRefusesStaysQueuedUntilASlotIsFree() throws Exception {
        // given: the only slot of the budget is taken
        var requestFactory = mock(RequestFactory.class);
        when(requestFactory.createGetRequest(ENDPOINT_ACTIONS, ACCESS_TOKEN)).thenReturn(request);
        var response = createContentResponseMock(200, "{}");
        when(request.send()).thenReturn(response);
        var dispatcher = mock(DeviceStateDispatcher.class);
        var scheduler = new RecordingScheduler();
        var now = new AtomicLong();
        var budget = new RequestBudget(now::get, 1, Duration.ofMinutes(1));
        assertTrue(budget.tryAcquire());

        try (var webservice = new DefaultMieleWebservice(requestFactory, new NTimesRetryStrategy(0), dispatcher,
                scheduler.scheduler, budget)) {
            webservice.setAccessToken(ACCESS_TOKEN);
            webservice.setFetchActionsPolicy(deviceId -> true);
            webservice.onServerSentEvent(devicesEvent(5, 100, 20));

            // when: refused more often than a fetch may send requests
            for (int task = 0; task < 5; task++) {
                scheduler.tasks.get(task).run();
            }
            verifyNoInteractions(requestFactory);

            // and the slot frees up
            now.set(61_000);
            scheduler.tasks.get(5).run();

            // then:
            verify(dispatcher).dispatchActionStateUpdates(eq(DEVICE_IDENTIFIER), any());
            assertEquals(6, scheduler.tasks.size());
        }
    }

    @Test
    public void aFetchThatFailsUnexpectedlyIsNotServedAgain() throws Exception {
        // given:
        var requestFactory = mock(RequestFactory.class);
        when(requestFactory.createGetRequest(ENDPOINT_ACTIONS, ACCESS_TOKEN)).thenThrow(new IllegalStateException());
        var scheduler = new RecordingScheduler();

        try (var webservice = new DefaultMieleWebservice(requestFactory, new NTimesRetryStrategy(0),
                new DeviceStateDispatcher(), scheduler.scheduler)) {
            webservice.setAccessToken(ACCESS_TOKEN);
            webservice.setFetchActionsPolicy(deviceId -> true);
            webservice.onServerSentEvent(devicesEvent(5, 100, 20));

            // when:
            scheduler.tasks.get(0).run();

            // then:
            assertEquals(1, scheduler.tasks.size());
        }
    }

    @Test
    public void aFetchSendsAtMostThreeRequests() throws Exception {
        // given: every request times out
        var requestFactory = mock(RequestFactory.class);
        when(requestFactory.createGetRequest(ENDPOINT_ACTIONS, ACCESS_TOKEN)).thenReturn(request);
        when(request.send()).thenThrow(new TimeoutException());
        var scheduler = new RecordingScheduler();

        try (var webservice = new DefaultMieleWebservice(requestFactory, new NTimesRetryStrategy(1),
                new DeviceStateDispatcher(), scheduler.scheduler)) {
            webservice.setAccessToken(ACCESS_TOKEN);
            webservice.setFetchActionsPolicy(deviceId -> true);
            webservice.onServerSentEvent(devicesEvent(5, 100, 20));

            // when:
            int task = 0;
            while (!scheduler.delays.contains(60L)) {
                scheduler.tasks.get(task++).run();
            }

            // then:
            verify(request, times(3)).send();

            // and when the later fetch fails as well:
            while (task < scheduler.tasks.size()) {
                scheduler.tasks.get(task++).run();
            }

            // then: nothing more follows
            verify(request, times(6)).send();
        }
    }

    @Test
    public void staleActionsAreFetchedAgainWhenAChangedAnnouncementDisagrees() throws Exception {
        // given: the fetch is answered with the actions the announcement had before
        var requestFactory = mock(RequestFactory.class);
        when(requestFactory.createGetRequest(ENDPOINT_ACTIONS, ACCESS_TOKEN)).thenReturn(request);
        var stale = createContentResponseMock(200, "{\"processAction\": [2]}");
        var fresh = createContentResponseMock(200, "{\"processAction\": [1]}");
        when(request.send()).thenReturn(stale).thenReturn(fresh);
        var scheduler = new RecordingScheduler();

        try (var webservice = new DefaultMieleWebservice(requestFactory, new NTimesRetryStrategy(0),
                new DeviceStateDispatcher(), scheduler.scheduler)) {
            webservice.setAccessToken(ACCESS_TOKEN);
            webservice.setFetchActionsPolicy(deviceId -> true);
            webservice.onServerSentEvent(actionsEvent(2));
            webservice.onServerSentEvent(devicesEvent(5, 100, 20));
            scheduler.tasks.get(0).run();

            // when: the same announcement again, then a changed one
            webservice.onServerSentEvent(actionsEvent(2));
            assertEquals(1, scheduler.tasks.size());
            webservice.onServerSentEvent(actionsEvent(1));
            verify(request, times(1)).send();
            scheduler.tasks.get(1).run();

            // then:
            verify(request, times(2)).send();
        }
    }

    @Test
    public void aFetchThatIsGivenUpIsFollowedByALaterOne() throws Exception {
        // given: three timeouts, during which the announcement changes, then an answer
        var requestFactory = mock(RequestFactory.class);
        when(requestFactory.createGetRequest(ENDPOINT_ACTIONS, ACCESS_TOKEN)).thenReturn(request);
        var response = createContentResponseMock(200, "{}");
        when(request.send()).thenThrow(new TimeoutException()).thenThrow(new TimeoutException())
                .thenThrow(new TimeoutException()).thenReturn(response);
        var dispatcher = mock(DeviceStateDispatcher.class);
        var scheduler = new RecordingScheduler();

        try (var webservice = new DefaultMieleWebservice(requestFactory, new NTimesRetryStrategy(0), dispatcher,
                scheduler.scheduler)) {
            webservice.setAccessToken(ACCESS_TOKEN);
            webservice.setFetchActionsPolicy(deviceId -> true);
            webservice.onServerSentEvent(actionsEvent(2));
            webservice.onServerSentEvent(devicesEvent(5, 100, 20));
            webservice.onServerSentEvent(actionsEvent(1));

            // when:
            for (int task = 0; task < scheduler.tasks.size(); task++) {
                scheduler.tasks.get(task).run();
            }

            // then:
            assertEquals(List.of(2L, 3L, 3L, 60L), scheduler.delays);
            verify(dispatcher).dispatchActionStateUpdates(eq(DEVICE_IDENTIFIER), any());
        }
    }

    @Test
    public void theActionsAreFetchedOnceMoreSomeTimeAfterAStateChange() throws Exception {
        // given: a state change whose fetch has been answered
        var requestFactory = mock(RequestFactory.class);
        when(requestFactory.createGetRequest(ENDPOINT_ACTIONS, ACCESS_TOKEN)).thenReturn(request);
        var response = createContentResponseMock(200, "{}");
        when(request.send()).thenReturn(response);
        var scheduler = new RecordingScheduler();

        try (var webservice = new DefaultMieleWebservice(requestFactory, new NTimesRetryStrategy(0),
                new DeviceStateDispatcher(), scheduler.scheduler)) {
            webservice.setAccessToken(ACCESS_TOKEN);
            webservice.setFetchActionsPolicy(deviceId -> true);
            webservice.onServerSentEvent(devicesEvent(5, 100, 20));
            scheduler.tasks.get(0).run();
            webservice.onServerSentEvent(devicesEvent(7, 100, 20));
            scheduler.tasks.get(1).run();

            // when:
            assertEquals(List.of(2L, 2L, 60L), scheduler.delays);
            scheduler.tasks.get(2).run();

            // then: once, not again and again
            verify(request, times(3)).send();
            assertEquals(3, scheduler.tasks.size());
        }
    }

    @Test
    public void anAnnouncementThatChangesWhileAFetchIsUnderWayIsChecked() throws Exception {
        // given:
        var requestFactory = mock(RequestFactory.class);
        when(requestFactory.createGetRequest(ENDPOINT_ACTIONS, ACCESS_TOKEN)).thenReturn(request);
        var response = createContentResponseMock(200, "{\"processAction\": [2]}");
        var scheduler = new RecordingScheduler();

        try (var webservice = new DefaultMieleWebservice(requestFactory, new NTimesRetryStrategy(0),
                new DeviceStateDispatcher(), scheduler.scheduler)) {
            webservice.setAccessToken(ACCESS_TOKEN);
            webservice.setFetchActionsPolicy(deviceId -> true);
            webservice.onServerSentEvent(actionsEvent(2));
            when(request.send()).thenAnswer(invocation -> {
                webservice.onServerSentEvent(actionsEvent(1));
                return response;
            });
            webservice.onServerSentEvent(devicesEvent(5, 100, 20));

            // when:
            scheduler.tasks.get(0).run();
            scheduler.tasks.get(1).run();

            // then:
            verify(request, times(2)).send();
        }
    }

    @Test
    public void aResponseThatANewerStateChangeHasOvertakenIsNotDispatched() throws Exception {
        // given: the state changes again while the first request is in flight
        var requestFactory = mock(RequestFactory.class);
        when(requestFactory.createGetRequest(ENDPOINT_ACTIONS, ACCESS_TOKEN)).thenReturn(request);
        var response = createContentResponseMock(200, "{}");
        var dispatcher = mock(DeviceStateDispatcher.class);
        var scheduler = new RecordingScheduler();

        try (var webservice = new DefaultMieleWebservice(requestFactory, new NTimesRetryStrategy(0), dispatcher,
                scheduler.scheduler)) {
            webservice.setAccessToken(ACCESS_TOKEN);
            webservice.setFetchActionsPolicy(deviceId -> true);
            var changed = new AtomicBoolean();
            when(request.send()).thenAnswer(invocation -> {
                if (!changed.getAndSet(true)) {
                    webservice.onServerSentEvent(devicesEvent(7, 100, 20));
                    // its delay passes while the first request is still in flight
                    scheduler.tasks.get(1).run();
                    verify(request, times(1)).send();
                }
                return response;
            });
            webservice.onServerSentEvent(devicesEvent(5, 100, 20));

            // when:
            scheduler.tasks.get(0).run();

            // then: the first response is dropped
            verify(dispatcher, never()).dispatchActionStateUpdates(anyString(), any());

            // and when the queue is served again:
            scheduler.tasks.get(2).run();

            // then:
            verify(request, times(2)).send();
            verify(dispatcher, times(1)).dispatchActionStateUpdates(eq(DEVICE_IDENTIFIER), any());
        }
    }

    @Test
    public void whenTheFetchAfterAStateChangeFailsThenNothingIsDispatched() throws Exception {
        // given:
        var requestFactory = mock(RequestFactory.class);
        when(requestFactory.createGetRequest(ENDPOINT_ACTIONS, ACCESS_TOKEN)).thenReturn(request);
        var response = createContentResponseMock(405, "{\"message\": \"HTTP 405 Method Not Allowed\"}");
        when(request.send()).thenReturn(response);
        var dispatcher = mock(DeviceStateDispatcher.class);
        var scheduler = new RecordingScheduler();

        try (var webservice = new DefaultMieleWebservice(requestFactory, new NTimesRetryStrategy(0), dispatcher,
                scheduler.scheduler)) {
            webservice.setAccessToken(ACCESS_TOKEN);
            webservice.setFetchActionsPolicy(deviceId -> true);
            webservice.onServerSentEvent(devicesEvent(5, 100, 20));

            // when:
            scheduler.tasks.get(0).run();

            // then: an error that stays is not tried again
            verify(dispatcher, never()).dispatchActionStateUpdates(anyString(), any());
            assertEquals(1, scheduler.tasks.size());
        }
    }

    @Test
    public void aFetchThatTimesOutIsTriedAgainAndThatAttemptDispatchesTheActions() throws Exception {
        // given: the request and the immediate retry both time out, the next one succeeds
        var requestFactory = mock(RequestFactory.class);
        when(requestFactory.createGetRequest(ENDPOINT_ACTIONS, ACCESS_TOKEN)).thenReturn(request);
        var response = createContentResponseMock(200, "{}");
        when(request.send()).thenThrow(new TimeoutException()).thenThrow(new TimeoutException()).thenReturn(response);
        var dispatcher = mock(DeviceStateDispatcher.class);
        var scheduler = new RecordingScheduler();

        try (var webservice = new DefaultMieleWebservice(requestFactory, new NTimesRetryStrategy(1), dispatcher,
                scheduler.scheduler, new RequestBudget(5))) {
            webservice.setAccessToken(ACCESS_TOKEN);
            webservice.setFetchActionsPolicy(deviceId -> true);
            webservice.onServerSentEvent(devicesEvent(5, 100, 20));

            // when:
            scheduler.tasks.get(0).run();

            // then: nothing dispatched yet, but the next attempt is scheduled
            verify(dispatcher, never()).dispatchActionStateUpdates(anyString(), any());
            assertEquals(List.of(2L, 3L), scheduler.delays);

            // and when that attempt runs:
            scheduler.tasks.get(1).run();

            // then:
            verify(request, times(3)).send();
            verify(dispatcher).dispatchActionStateUpdates(eq(DEVICE_IDENTIFIER), any());
            assertEquals(2, scheduler.tasks.size());
        }
    }

    @Test
    public void aFetchAnsweredWithServiceUnavailableIsTriedAgainAfterThePause() throws Exception {
        // given:
        var requestFactory = mock(RequestFactory.class);
        when(requestFactory.createGetRequest(ENDPOINT_ACTIONS, ACCESS_TOKEN)).thenReturn(request);
        var unavailable = createContentResponseMock(503, MESSAGE_SERVICE_UNAVAILABLE);
        var success = createContentResponseMock(200, "{}");
        when(request.send()).thenReturn(unavailable).thenReturn(success);
        var dispatcher = mock(DeviceStateDispatcher.class);
        var scheduler = new RecordingScheduler();
        var now = new AtomicLong();

        try (var webservice = new DefaultMieleWebservice(requestFactory, new NTimesRetryStrategy(1), dispatcher,
                scheduler.scheduler, new RequestBudget(now::get, 5, Duration.ofMinutes(1)))) {
            webservice.setAccessToken(ACCESS_TOKEN);
            webservice.setFetchActionsPolicy(deviceId -> true);
            webservice.onServerSentEvent(devicesEvent(5, 100, 20));

            // when:
            scheduler.tasks.get(0).run();

            // then: one request, and the next attempt only after the pause of one minute
            verify(request, times(1)).send();
            assertEquals(List.of(2L, 61L), scheduler.delays);

            // and when the pause has passed:
            now.set(61_000);
            scheduler.tasks.get(1).run();

            // then:
            verify(request, times(2)).send();
            verify(dispatcher).dispatchActionStateUpdates(eq(DEVICE_IDENTIFIER), any());
        }
    }

    @Test
    public void aFetchAnsweredWithAServerErrorIsTriedAgain() throws Exception {
        var response = createContentResponseMock(500, MESSAGE_INTERNAL_SERVER_ERROR);

        assertFetchIsTriedAgain(invocation -> response);
    }

    @Test
    public void aFetchWhoseRequestCannotBeExecutedIsTriedAgain() throws Exception {
        assertFetchIsTriedAgain(invocation -> {
            throw new ExecutionException(new java.io.IOException("Connection reset"));
        });
    }

    @Test
    public void aFetchWithAMalformedAnswerIsTriedAgain() throws Exception {
        var response = createContentResponseMock(200, MESSAGE_INVALID_JSON);

        assertFetchIsTriedAgain(invocation -> response);
    }

    private void assertFetchIsTriedAgain(Answer<ContentResponse> answer) throws Exception {
        var requestFactory = mock(RequestFactory.class);
        when(requestFactory.createGetRequest(ENDPOINT_ACTIONS, ACCESS_TOKEN)).thenReturn(request);
        when(request.send()).thenAnswer(answer);
        var scheduler = new RecordingScheduler();

        try (var webservice = new DefaultMieleWebservice(requestFactory, new NTimesRetryStrategy(0),
                new DeviceStateDispatcher(), scheduler.scheduler)) {
            webservice.setAccessToken(ACCESS_TOKEN);
            webservice.setFetchActionsPolicy(deviceId -> true);
            webservice.onServerSentEvent(devicesEvent(5, 100, 20));

            scheduler.tasks.get(0).run();

            assertEquals(2, scheduler.tasks.size());
        }
    }

    @Test
    public void aFetchThatKeepsFailingIsGivenUpAfterThreeAttempts() throws Exception {
        // given:
        var requestFactory = mock(RequestFactory.class);
        when(requestFactory.createGetRequest(ENDPOINT_ACTIONS, ACCESS_TOKEN)).thenReturn(request);
        when(request.send()).thenThrow(new TimeoutException());
        var scheduler = new RecordingScheduler();

        try (var webservice = new DefaultMieleWebservice(requestFactory, new NTimesRetryStrategy(0),
                new DeviceStateDispatcher(), scheduler.scheduler)) {
            webservice.setAccessToken(ACCESS_TOKEN);
            webservice.setFetchActionsPolicy(deviceId -> true);
            webservice.onServerSentEvent(devicesEvent(5, 100, 20));

            // when:
            scheduler.tasks.get(0).run();
            scheduler.tasks.get(1).run();
            scheduler.tasks.get(2).run();

            // then:
            verify(request, times(3)).send();
            assertEquals(List.of(2L, 3L, 3L, 60L), scheduler.delays);
        }
    }

    @Test
    public void theRetryOfAFailedFetchDoesNotReplaceTheFetchOfANewerStateChange() throws Exception {
        // given: the state changes again while the request is under way, then the request times out
        var requestFactory = mock(RequestFactory.class);
        when(requestFactory.createGetRequest(ENDPOINT_ACTIONS, ACCESS_TOKEN)).thenReturn(request);
        var scheduler = new RecordingScheduler();

        try (var webservice = new DefaultMieleWebservice(requestFactory, new NTimesRetryStrategy(0),
                new DeviceStateDispatcher(), scheduler.scheduler)) {
            webservice.setAccessToken(ACCESS_TOKEN);
            webservice.setFetchActionsPolicy(deviceId -> true);
            webservice.onServerSentEvent(devicesEvent(5, 100, 20));
            when(request.send()).thenAnswer(invocation -> {
                webservice.onServerSentEvent(devicesEvent(7, 100, 20));
                throw new TimeoutException();
            });

            // when:
            scheduler.tasks.get(0).run();

            // then: only the fetch of the newer change is pending
            assertEquals(List.of(2L, 2L), scheduler.delays);
            verify(scheduler.futures.get(1), never()).cancel(anyBoolean());
        }
    }

    @Test
    public void aFetchThatFailsWhileTheWebserviceIsClosedIsNotTriedAgain() throws Exception {
        // given: the webservice is closed while the request is under way, then the request times out
        var requestFactory = mock(RequestFactory.class);
        when(requestFactory.createGetRequest(ENDPOINT_ACTIONS, ACCESS_TOKEN)).thenReturn(request);
        var scheduler = new RecordingScheduler();

        try (var webservice = new DefaultMieleWebservice(requestFactory, new NTimesRetryStrategy(0),
                new DeviceStateDispatcher(), scheduler.scheduler)) {
            webservice.setAccessToken(ACCESS_TOKEN);
            webservice.setFetchActionsPolicy(deviceId -> true);
            webservice.onServerSentEvent(devicesEvent(5, 100, 20));
            when(request.send()).thenAnswer(invocation -> {
                webservice.close();
                throw new TimeoutException();
            });

            // when:
            scheduler.tasks.get(0).run();

            // then:
            assertEquals(1, scheduler.tasks.size());
        }
    }

    @Test
    public void aPendingRetryIsNotSentOnceTheDeviceIsNotFetchedAnymore() throws Exception {
        // given: a fetch timed out and its retry is pending
        var requestFactory = mock(RequestFactory.class);
        when(requestFactory.createGetRequest(ENDPOINT_ACTIONS, ACCESS_TOKEN)).thenReturn(request);
        when(request.send()).thenThrow(new TimeoutException());
        var scheduler = new RecordingScheduler();
        var fetched = new AtomicBoolean(true);

        try (var webservice = new DefaultMieleWebservice(requestFactory, new NTimesRetryStrategy(0),
                new DeviceStateDispatcher(), scheduler.scheduler)) {
            webservice.setAccessToken(ACCESS_TOKEN);
            webservice.setFetchActionsPolicy(deviceId -> fetched.get());
            webservice.onServerSentEvent(devicesEvent(5, 100, 20));
            scheduler.tasks.get(0).run();

            // when:
            fetched.set(false);
            scheduler.tasks.get(1).run();

            // then:
            verify(request, times(1)).send();
            assertEquals(2, scheduler.tasks.size());
        }
    }

    @Test
    public void aFetchDroppedBecauseTheDeviceWasNotFetchedIsScheduledAgainByTheNextEvent() throws Exception {
        // given: the device is not fetched at the moment its pending fetch is due
        var requestFactory = mock(RequestFactory.class);
        var scheduler = new RecordingScheduler();
        var fetched = new AtomicBoolean(true);

        try (var webservice = new DefaultMieleWebservice(requestFactory, new NTimesRetryStrategy(0),
                new DeviceStateDispatcher(), scheduler.scheduler)) {
            webservice.setFetchActionsPolicy(deviceId -> fetched.get());
            webservice.onServerSentEvent(devicesEvent(5, 100, 20));
            fetched.set(false);
            scheduler.tasks.get(0).run();

            // when: it is fetched again and an event brings the same state
            fetched.set(true);
            webservice.onServerSentEvent(devicesEvent(5, 100, 20));

            // then:
            assertEquals(2, scheduler.tasks.size());
        }
    }

    @Test
    public void aDeviceThatStartsToBeFetchedIsFetchedByTheNextEventEvenIfNothingChanged() throws Exception {
        // given: an event arrived while the device was not fetched
        var requestFactory = mock(RequestFactory.class);
        var scheduler = new RecordingScheduler();
        var fetched = new AtomicBoolean(false);

        try (var webservice = new DefaultMieleWebservice(requestFactory, new NTimesRetryStrategy(0),
                new DeviceStateDispatcher(), scheduler.scheduler)) {
            webservice.setFetchActionsPolicy(deviceId -> fetched.get());
            webservice.onServerSentEvent(devicesEvent(5, 100, 20));

            // when:
            fetched.set(true);
            webservice.onServerSentEvent(devicesEvent(5, 100, 20));

            // then:
            assertEquals(1, scheduler.tasks.size());
        }
    }

    @Test
    public void aStateChangeAfterCloseSchedulesNoFetch() throws Exception {
        // given:
        var requestFactory = mock(RequestFactory.class);
        var scheduler = new RecordingScheduler();

        try (var webservice = new DefaultMieleWebservice(requestFactory, new NTimesRetryStrategy(0),
                new DeviceStateDispatcher(), scheduler.scheduler)) {
            webservice.setFetchActionsPolicy(deviceId -> true);
            webservice.close();

            // when:
            webservice.onServerSentEvent(devicesEvent(5, 100, 20));

            // then:
            assertTrue(scheduler.tasks.isEmpty());
        }
    }

    @Test
    public void aFetchThatStartsAfterCloseSendsNothing() throws Exception {
        // given:
        var requestFactory = mock(RequestFactory.class);
        var scheduler = new RecordingScheduler();

        try (var webservice = new DefaultMieleWebservice(requestFactory, new NTimesRetryStrategy(0),
                new DeviceStateDispatcher(), scheduler.scheduler)) {
            webservice.setAccessToken(ACCESS_TOKEN);
            webservice.setFetchActionsPolicy(deviceId -> true);
            webservice.onServerSentEvent(devicesEvent(5, 100, 20));
            webservice.close();

            // when: the task had started already, so cancelling did not stop it
            scheduler.tasks.get(0).run();

            // then:
            verify(requestFactory, never()).createGetRequest(anyString(), anyString());
        }
    }

    @Test
    public void aReplacedFetchThatStartsAnywaySendsNothingAndLeavesTheNewerOnePending() throws Exception {
        // given:
        var requestFactory = mock(RequestFactory.class);
        var scheduler = new RecordingScheduler();

        try (var webservice = new DefaultMieleWebservice(requestFactory, new NTimesRetryStrategy(0),
                new DeviceStateDispatcher(), scheduler.scheduler)) {
            webservice.setAccessToken(ACCESS_TOKEN);
            webservice.setFetchActionsPolicy(deviceId -> true);
            webservice.onServerSentEvent(devicesEvent(5, 100, 20));
            webservice.onServerSentEvent(devicesEvent(7, 100, 20));

            // when: the replaced task had started already, so cancelling did not stop it
            scheduler.tasks.get(0).run();

            // then: nothing is sent, and close() still finds the newer fetch
            verify(requestFactory, never()).createGetRequest(anyString(), anyString());
            webservice.close();
            verify(scheduler.futures.get(1)).cancel(false);
        }
    }

    @Test
    public void closeCancelsAFetchThatIsJustBeingScheduled() throws Exception {
        // given: another thread calls close() while a fetch is being scheduled
        var requestFactory = mock(RequestFactory.class);
        var scheduler = new RecordingScheduler();

        try (var webservice = new DefaultMieleWebservice(requestFactory, new NTimesRetryStrategy(0),
                new DeviceStateDispatcher(), scheduler.scheduler)) {
            webservice.setFetchActionsPolicy(deviceId -> true);
            var closing = new Thread(() -> assertDoesNotThrow(webservice::close));
            scheduler.whileScheduling = () -> {
                closing.start();
                awaitBlockedOrTerminated(closing);
            };

            // when:
            webservice.onServerSentEvent(devicesEvent(5, 100, 20));
            closing.join(TimeUnit.SECONDS.toMillis(5));

            // then:
            assertFalse(closing.isAlive());
            verify(scheduler.futures.get(0)).cancel(false);
        }
    }

    private static void awaitBlockedOrTerminated(Thread thread) {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        while (thread.getState() != Thread.State.BLOCKED && thread.getState() != Thread.State.TERMINATED
                && System.nanoTime() < deadline) {
            Thread.onSpinWait();
        }
    }

    @Test
    public void aFetchAnsweredWithTooManyRequestsIsFollowedByOneLaterFetch() throws Exception {
        // given: every request is answered with HTTP 429
        var requestFactory = mock(RequestFactory.class);
        when(requestFactory.createGetRequest(ENDPOINT_ACTIONS, ACCESS_TOKEN)).thenReturn(request);
        var response = createContentResponseMock(429, "{\"message\": \"Too Many Requests\"}");
        when(request.send()).thenReturn(response);
        var headerFields = mock(HttpFields.class);
        when(headerFields.contains(anyString())).thenReturn(true);
        when(headerFields.get(anyString())).thenReturn("90");
        when(response.getHeaders()).thenReturn(headerFields);
        var dispatcher = mock(DeviceStateDispatcher.class);
        var scheduler = new RecordingScheduler();

        try (var webservice = new DefaultMieleWebservice(requestFactory, new NTimesRetryStrategy(0), dispatcher,
                scheduler.scheduler)) {
            webservice.setAccessToken(ACCESS_TOKEN);
            webservice.setFetchActionsPolicy(deviceId -> true);
            webservice.onServerSentEvent(devicesEvent(5, 100, 20));

            // when:
            for (int task = 0; task < scheduler.tasks.size(); task++) {
                scheduler.tasks.get(task).run();
            }

            // then:
            assertEquals(List.of(2L, 90L), scheduler.delays);
            verify(dispatcher, never()).dispatchActionStateUpdates(anyString(), any());
        }
    }

    @Test
    public void whenTheFetchAfterAStateChangeFailsBecauseOfAuthorizationFailedThenThisIsNotifiedToListeners()
            throws Exception {
        // given:
        var requestFactory = mock(RequestFactory.class);
        when(requestFactory.createGetRequest(ENDPOINT_ACTIONS, ACCESS_TOKEN)).thenReturn(request);
        var response = createContentResponseMock(401, "{\"message\": \"Unauthorized\"}");
        when(request.send()).thenReturn(response);
        var dispatcher = mock(DeviceStateDispatcher.class);
        var scheduler = new RecordingScheduler();
        var connectionStatusListener = mock(ConnectionStatusListener.class);

        try (var webservice = new DefaultMieleWebservice(requestFactory, new NTimesRetryStrategy(0), dispatcher,
                scheduler.scheduler)) {
            webservice.addConnectionStatusListener(connectionStatusListener);
            webservice.setAccessToken(ACCESS_TOKEN);
            webservice.setFetchActionsPolicy(deviceId -> true);
            webservice.onServerSentEvent(devicesEvent(5, 100, 20));

            // when:
            scheduler.tasks.get(0).run();

            // then:
            verify(dispatcher, never()).dispatchActionStateUpdates(anyString(), any());
            verify(connectionStatusListener).onConnectionError(ConnectionError.AUTHORIZATION_FAILED, 0);
            assertEquals(1, scheduler.tasks.size());
        }
    }

    @Test
    public void aFetchLeavesTheLastSlotOfTheBudgetForACommand() throws Exception {
        // given:
        var putRequest = mock(Request.class);
        var putResponse = createContentResponseMock(204, "");
        when(putRequest.send()).thenReturn(putResponse);
        var requestFactory = mock(RequestFactory.class);
        when(requestFactory.createGetRequest(ENDPOINT_ACTIONS, ACCESS_TOKEN)).thenReturn(request);
        when(requestFactory.createPutRequest(eq(ENDPOINT_ACTIONS), eq(ACCESS_TOKEN), anyString()))
                .thenReturn(putRequest);
        var getResponse = createContentResponseMock(200, "{}");
        when(request.send()).thenReturn(getResponse);
        var scheduler = mock(ScheduledExecutorService.class);

        try (var webservice = new DefaultMieleWebservice(requestFactory, retryStrategy, new DeviceStateDispatcher(),
                scheduler, new RequestBudget(2))) {
            webservice.setAccessToken(ACCESS_TOKEN);

            // when: the budget would allow two requests
            webservice.fetchActions(DEVICE_IDENTIFIER);
            webservice.fetchActions(DEVICE_IDENTIFIER);
            webservice.putLight(DEVICE_IDENTIFIER, true);

            // then: the second fetch was dropped, the command went out at once
            verify(request, times(1)).send();
            verify(putRequest, times(1)).send();
        }
    }

    /**
     * {@link RetryStrategy} for testing purposes. No exceptions will be catched.
     *
     * @author Roland Edelhoff - Initial contribution.
     */
    private static class UncatchedRetryStrategy implements RetryStrategy {

        @Override
        public <@Nullable T> T performRetryableOperation(Supplier<T> operation,
                Consumer<Exception> onTransientException) {
            return operation.get();
        }

        @Override
        public void performRetryableOperation(Runnable operation, Consumer<Exception> onTransientException) {
            operation.run();
        }
    }
}
