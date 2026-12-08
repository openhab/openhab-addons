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
package org.openhab.binding.ojelectronics.internal;

import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.function.BiConsumer;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.eclipse.jetty.client.BufferingResponseListener;
import org.eclipse.jetty.client.HttpClient;
import org.eclipse.jetty.client.Request;
import org.eclipse.jetty.client.Response;
import org.eclipse.jetty.client.Result;
import org.eclipse.jetty.io.Content;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.openhab.binding.ojelectronics.internal.models.groups.GroupContentResponseModel;
import org.openhab.binding.ojelectronics.internal.services.RefreshService;
import org.openhab.core.config.core.Configuration;
import org.openhab.core.thing.Bridge;
import org.openhab.core.thing.ThingStatus;
import org.openhab.core.thing.ThingStatusDetail;
import org.openhab.core.thing.ThingStatusInfo;
import org.openhab.core.thing.ThingUID;
import org.openhab.core.thing.binding.ThingHandlerCallback;

/**
 * Tests how {@link OJCloudHandler} recovers from rejected sessions and error results.
 *
 * @author Arne Seime - Initial contribution
 */
@NonNullByDefault
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
public class OJCloudHandlerTest {

    // longer than the delay of a restart or of signing in again after a rejected session, see OJCloudHandler
    private static final long LONGER_THAN_A_RESTART_MS = 3000;

    private @Mock @NonNullByDefault({}) HttpClient httpClient;
    private @Mock @NonNullByDefault({}) Request signInRequest;
    private @Mock @NonNullByDefault({}) Bridge bridge;
    private @Mock @NonNullByDefault({}) ThingHandlerCallback callback;

    private final List<Response.CompleteListener> signInRequests = new ArrayList<>();
    private final List<RefreshService> refreshServices = new ArrayList<>();
    private @NonNullByDefault({}) OJCloudHandler handler;

    @BeforeEach
    public void setUp() {
        when(bridge.getUID()).thenReturn(new ThingUID("ojelectronics:ojcloud:test"));
        when(bridge.getConfiguration()).thenReturn(new Configuration());
        when(bridge.getThings()).thenReturn(List.of());
        when(httpClient.POST(anyString())).thenReturn(signInRequest);
        when(signInRequest.headers(any())).thenReturn(signInRequest);
        when(signInRequest.body(any(Request.Content.class))).thenReturn(signInRequest);
        when(signInRequest.timeout(anyLong(), any(TimeUnit.class))).thenReturn(signInRequest);
        doAnswer(invocation -> signInRequests.add(invocation.getArgument(0))).when(signInRequest)
                .send(any(Response.CompleteListener.class));

        handler = new OJCloudHandler(bridge, httpClient) {
            @Override
            RefreshService createRefreshService() {
                RefreshService refreshService = mock(RefreshService.class);
                refreshServices.add(refreshService);
                return refreshService;
            }
        };
        handler.setCallback(callback);
    }

    @AfterEach
    public void tearDown() {
        handler.dispose();
    }

    private void completeSignIn(int index, String sessionId) throws Exception {
        BufferingResponseListener listener = (BufferingResponseListener) signInRequests.get(index);
        Response response = mock(Response.class);
        when(response.getStatus()).thenReturn(200);
        listener.onContent(response,
                Content.Chunk.from(ByteBuffer.wrap(
                        ("{\"ErrorCode\":0,\"SessionId\":\"" + sessionId + "\"}").getBytes(StandardCharsets.UTF_8)),
                        false),
                () -> {
                });
        Result result = mock(Result.class);
        when(result.isFailed()).thenReturn(false);
        when(result.getResponse()).thenReturn(response);
        listener.onComplete(result);
    }

    private void signIn(String sessionId) throws Exception {
        handler.initialize();
        completeSignIn(signInRequests.size() - 1, sessionId);
    }

    @SuppressWarnings("unchecked")
    private BiConsumer<@Nullable GroupContentResponseModel, @Nullable String> initializationDoneOf(
            RefreshService refreshService) {
        ArgumentCaptor<BiConsumer<@Nullable GroupContentResponseModel, @Nullable String>> captor = ArgumentCaptor
                .forClass(BiConsumer.class);
        verify(refreshService, atLeastOnce()).start(anyString(), captor.capture(), any(), any(), any(), any());
        return captor.getValue();
    }

    private Runnable unauthorizedOf(RefreshService refreshService) {
        ArgumentCaptor<Runnable> captor = ArgumentCaptor.forClass(Runnable.class);
        verify(refreshService, atLeastOnce()).start(anyString(), any(), any(), any(), any(), captor.capture());
        return captor.getValue();
    }

    private void verifyCommunicationError(String description) {
        verify(callback).statusUpdated(eq(bridge),
                argThat((ThingStatusInfo info) -> info.getStatus() == ThingStatus.OFFLINE
                        && info.getStatusDetail() == ThingStatusDetail.COMMUNICATION_ERROR
                        && description.equals(info.getDescription())));
    }

    @Test
    public void rejectedSessionThatNeverWorkedTakesTheBridgeOffline() throws Exception {
        signIn("first");

        unauthorizedOf(refreshServices.get(0)).run();

        verifyCommunicationError("Session rejected");
        // signing in again waits for the delay of a lost connection
        verify(httpClient, after(LONGER_THAN_A_RESTART_MS).times(1)).POST(anyString());
    }

    @Test
    public void rejectedSessionThatHasWorkedSignsInAgainAtOnce() throws Exception {
        signIn("first");
        initializationDoneOf(refreshServices.get(0)).accept(new GroupContentResponseModel(), null);

        unauthorizedOf(refreshServices.get(0)).run();

        verify(httpClient, timeout(LONGER_THAN_A_RESTART_MS).times(2)).POST(anyString());
        verify(callback, never()).statusUpdated(eq(bridge),
                argThat((ThingStatusInfo info) -> info.getStatus() == ThingStatus.OFFLINE));
    }

    @Test
    public void errorResultOfTheGroupContentsIsHandledAsALostConnection() throws Exception {
        signIn("first");
        GroupContentResponseModel errorResult = new GroupContentResponseModel();
        errorResult.errorCode = 1;

        initializationDoneOf(refreshServices.get(0)).accept(errorResult, null);

        verifyCommunicationError("Wrong or no result model");
        verify(refreshServices.get(0)).stop();
    }

    @Test
    public void signInOfAnEarlierLifecycleIsIgnored() throws Exception {
        handler.initialize();
        handler.dispose();
        handler.initialize();

        completeSignIn(0, "first");

        verifyNoInteractions(callback);
        assertTrue(refreshServices.isEmpty());
    }
}
