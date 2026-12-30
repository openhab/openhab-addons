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
package org.openhab.binding.ambeo.internal;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static org.openhab.binding.ambeo.internal.AmbeoBindingConstants.*;
import static org.openhab.binding.ambeo.internal.api.AmbeoApiConstants.*;

import java.net.ConnectException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Future;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.eclipse.jetty.client.ContentResponse;
import org.eclipse.jetty.client.HttpClient;
import org.eclipse.jetty.client.Request;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;
import org.mockito.MockedConstruction;
import org.mockito.MockedStatic;
import org.openhab.binding.ambeo.internal.api.AmbeoEvent;
import org.openhab.binding.ambeo.internal.api.AmbeoEventQueue;
import org.openhab.binding.ambeo.internal.api.AmbeoModel;
import org.openhab.core.common.ThreadPoolManager;
import org.openhab.core.config.core.Configuration;
import org.openhab.core.library.types.OnOffType;
import org.openhab.core.library.types.PercentType;
import org.openhab.core.library.types.PlayPauseType;
import org.openhab.core.library.types.StringType;
import org.openhab.core.thing.ChannelUID;
import org.openhab.core.thing.Thing;
import org.openhab.core.thing.ThingStatus;
import org.openhab.core.thing.ThingStatusDetail;
import org.openhab.core.thing.ThingStatusInfo;
import org.openhab.core.thing.ThingUID;
import org.openhab.core.thing.binding.ThingHandlerCallback;
import org.openhab.core.thing.binding.builder.ChannelBuilder;
import org.openhab.core.thing.binding.builder.ThingBuilder;
import org.openhab.core.types.CommandOption;
import org.openhab.core.types.RefreshType;
import org.openhab.core.types.State;
import org.openhab.core.types.StateOption;

/**
 * Tests for {@link AmbeoHandler} against a simulated soundbar. The polling job runs only when a test runs it, so the
 * tests control the order of all steps.
 *
 * @author Alex Goll - Initial contribution
 */
@NonNullByDefault
class AmbeoHandlerTest {

    private static final String BASE_URL = "http://soundbar:80" + API_BASE_PATH;
    private static final ThingUID THING_UID = new ThingUID(THING_TYPE_SOUNDBAR, "test");

    private final HttpClient httpClient = mock(HttpClient.class);
    private final ScheduledExecutorService scheduler = mock(ScheduledExecutorService.class);
    private final ScheduledFuture<?> pollingJob = mock(ScheduledFuture.class);
    private final ThingHandlerCallback callback = mock(ThingHandlerCallback.class);
    private final AmbeoStateDescriptionProvider stateDescriptionProvider = mock(AmbeoStateDescriptionProvider.class);
    private final AmbeoCommandDescriptionProvider commandDescriptionProvider = mock(
            AmbeoCommandDescriptionProvider.class);

    /** Response bodies keyed by function and path; requests without one are answered with HTTP 404. */
    private final Map<String, String> responses = new HashMap<>();
    /** Actions to run while the soundbar handles a request, keyed like the responses. */
    private final Map<String, Runnable> requestHooks = new HashMap<>();
    private final List<Map<String, String>> sentRequests = new ArrayList<>();
    private final List<Runnable> submittedTasks = new ArrayList<>();
    private final Map<String, State> states = new HashMap<>();
    private final List<ThingStatusInfo> statuses = new ArrayList<>();
    private boolean reachable = true;
    private @Nullable Runnable poll;
    /** Runs once, right before the handler passes a volume state to the framework. */
    private @Nullable Runnable volumeUpdateHook;
    private final List<Thread> concurrentThreads = new ArrayList<>();

    @BeforeEach
    void setUp() {
        when(httpClient.newRequest(anyString())).thenAnswer(invocation -> createRequest(invocation.getArgument(0)));
        when(scheduler.scheduleWithFixedDelay(any(Runnable.class), anyLong(), anyLong(), any(TimeUnit.class)))
                .thenAnswer(invocation -> {
                    poll = invocation.getArgument(0);
                    return pollingJob;
                });
        when(scheduler.submit(any(Runnable.class))).thenAnswer(invocation -> {
            submittedTasks.add(invocation.getArgument(0));
            return mock(Future.class);
        });
        doAnswer(invocation -> statuses.add(invocation.getArgument(1))).when(callback).statusUpdated(any(), any());
        doAnswer(invocation -> states.put(invocation.<ChannelUID> getArgument(0).getId(), invocation.getArgument(1)))
                .when(callback).stateUpdated(any(), any());
    }

    @Test
    void missingHostnameIsConfigurationError() {
        createHandler(" ").initialize();

        assertStatus(ThingStatus.OFFLINE, ThingStatusDetail.CONFIGURATION_ERROR);
        assertNull(poll);
    }

    @Test
    void invalidHostnameIsConfigurationError() {
        createHandler("http://soundbar").initialize();

        assertStatus(ThingStatus.OFFLINE, ThingStatusDetail.CONFIGURATION_ERROR);
        assertEquals("@text/offline.invalid-hostname", statuses.getLast().getDescription());
        assertNull(poll);
    }

    @Test
    void unsupportedModelNameIsEscapedInStatus() {
        simulateMax();
        respond(PATH_PRODUCT_NAME, TYPE_STRING, "\"Bar \\\"X\\\"\"");
        createHandler("soundbar").initialize();

        runPoll();

        assertEquals("@text/offline.unsupported-model [\"Bar \\\"X\\\"\"]", statuses.getLast().getDescription());
    }

    @Test
    void unexpectedErrorDoesNotEndPolling() {
        simulateMax();
        requestHooks.put(key(FUNCTION_GET_DATA, PATH_VOLUME), () -> {
            throw new IllegalStateException("test");
        });
        createHandler("soundbar").initialize();

        assertDoesNotThrow(this::runPoll);
        assertStatus(ThingStatus.OFFLINE, ThingStatusDetail.COMMUNICATION_ERROR);
        assertEquals("@text/offline.unexpected-error", statuses.getLast().getDescription());

        requestHooks.clear();
        runPoll();
        assertStatus(ThingStatus.ONLINE, ThingStatusDetail.NONE);
    }

    @Test
    void eventIsNotOverwrittenByStateReadBefore() {
        simulateMax();
        createHandler("soundbar").initialize();
        Consumer<AmbeoEvent> events = runPollAndCaptureEventListener();
        // The mute state is read after the volume.
        requestHooks.put(key(FUNCTION_GET_DATA, PATH_MUTE), () -> events.accept(new AmbeoEvent.Volume(50)));

        runPoll();
        assertEquals(new PercentType(50), states.get(CHANNEL_VOLUME));

        requestHooks.clear();
        respond(PATH_VOLUME, TYPE_I32, "40");
        runPoll();
        assertEquals(new PercentType(40), states.get(CHANNEL_VOLUME));
    }

    @Test
    void lateEventIsIgnoredAfterDisposeAndReinitialization() {
        simulateMax();
        AmbeoHandler handler = createHandler("soundbar");
        handler.initialize();
        Consumer<AmbeoEvent> events = runPollAndCaptureEventListener();

        handler.dispose();
        events.accept(new AmbeoEvent.Volume(50));
        assertEquals(new PercentType(35), states.get(CHANNEL_VOLUME));

        handler.initialize();
        events.accept(new AmbeoEvent.Volume(50));
        assertEquals(new PercentType(35), states.get(CHANNEL_VOLUME));
    }

    @Test
    void disposeRemovesSourceOptions() {
        AmbeoHandler handler = createHandler("soundbar");
        handler.initialize();

        handler.dispose();

        verify(stateDescriptionProvider).removeStateOptions(channel(CHANNEL_SOURCE));
        verify(commandDescriptionProvider).removeCommandOptions(channel(CHANNEL_SOURCE));
    }

    @Test
    void streamingSourcesAreShownButNotOfferedAsCommands() {
        simulatePlus();
        createHandler("soundbar").initialize();

        runPoll();

        verify(stateDescriptionProvider).setStateOptions(eq(channel(CHANNEL_SOURCE)),
                argThat(options -> options.size() == 3 && options.contains(new StateOption("hdmiarc", "HDMI ARC"))
                        && options.contains(new StateOption("airplay", "AirPlay"))
                        && options.contains(new StateOption("googlecast", "Google Cast"))));
        verify(commandDescriptionProvider).setCommandOptions(channel(CHANNEL_SOURCE),
                List.of(new CommandOption("hdmiarc", "HDMI ARC")));
    }

    @Test
    void firstPollGoesOnlineAndUpdatesChannelsAndProperties() {
        simulateMax();
        AmbeoHandler handler = createHandler("soundbar");
        handler.initialize();
        assertStatus(ThingStatus.UNKNOWN, ThingStatusDetail.NONE);

        runPoll();

        assertStatus(ThingStatus.ONLINE, ThingStatusDetail.NONE);
        assertEquals(Map.of(CHANNEL_POWER, OnOffType.ON, CHANNEL_VOLUME, new PercentType(35), CHANNEL_MUTE,
                OnOffType.OFF, CHANNEL_SOURCE, new StringType("3"), CHANNEL_CONTROL, PlayPauseType.PLAY), states);
        Map<String, String> properties = handler.getThing().getProperties();
        assertEquals("AMBEO Soundbar Max", properties.get(Thing.PROPERTY_MODEL_ID));
        assertEquals("1234", properties.get(Thing.PROPERTY_SERIAL_NUMBER));
        verify(stateDescriptionProvider).setStateOptions(channel(CHANNEL_SOURCE), List.of(new StateOption("3", "TV")));
    }

    @Test
    void unsupportedModelIsConfigurationError() {
        simulateMax();
        respond(PATH_PRODUCT_NAME, TYPE_STRING, "\"Other Soundbar\"");
        createHandler("soundbar").initialize();

        runPoll();

        assertStatus(ThingStatus.OFFLINE, ThingStatusDetail.CONFIGURATION_ERROR);
        assertTrue(states.isEmpty());
        assertTrue(submittedTasks.isEmpty());
    }

    @Test
    void powerChannelIsKeptOnMax() {
        simulateMax();
        AmbeoHandler handler = createHandler("soundbar");
        handler.initialize();

        runPoll();

        assertNotNull(handler.getThing().getChannel(CHANNEL_POWER));
    }

    @Test
    void powerChannelIsKeptOnPlus() {
        simulatePlus();
        AmbeoHandler handler = createHandler("soundbar");
        handler.initialize();

        runPoll();

        assertNotNull(handler.getThing().getChannel(CHANNEL_POWER));
        assertEquals(OnOffType.ON, states.get(CHANNEL_POWER));
    }

    @Test
    void powerCommandPutsPlusIntoStandby() {
        simulatePlus();
        responses.put(key(FUNCTION_SET_DATA, PATH_POPCORN_POWER_TARGET_REQUEST), "null");
        AmbeoHandler handler = createHandler("soundbar");
        handler.initialize();
        runPoll();

        handler.handleCommand(channel(CHANNEL_POWER), OnOffType.OFF);

        assertEquals(PATH_POPCORN_POWER_TARGET_REQUEST, sentRequests.getLast().get(PARAM_PATH));
        assertStatus(ThingStatus.ONLINE, ThingStatusDetail.NONE);
    }

    @Test
    void powerChannelIsRemovedOnMini() {
        simulatePlus();
        respond(PATH_PRODUCT_NAME, TYPE_STRING, "\"AMBEO Soundbar Mini\"");
        AmbeoHandler handler = createHandler("soundbar");
        handler.initialize();

        runPoll();

        assertStatus(ThingStatus.ONLINE, ThingStatusDetail.NONE);
        assertNull(handler.getThing().getChannel(CHANNEL_POWER));
        assertEquals(4, handler.getThing().getChannels().size());
        assertFalse(states.containsKey(CHANNEL_POWER));
        assertEquals(new StringType("hdmiarc"), states.get(CHANNEL_SOURCE));
    }

    @Test
    void failedPollGoesOfflineAndNextPollRecovers() {
        simulateMax();
        createHandler("soundbar").initialize();
        runPoll();

        String volumeResponse = Objects.requireNonNull(responses.remove(key(FUNCTION_GET_DATA, PATH_VOLUME)));
        runPoll();
        assertStatus(ThingStatus.OFFLINE, ThingStatusDetail.COMMUNICATION_ERROR);

        responses.put(key(FUNCTION_GET_DATA, PATH_VOLUME), volumeResponse);
        runPoll();
        assertStatus(ThingStatus.ONLINE, ThingStatusDetail.NONE);
        assertEquals(1, submittedTasks.size(), "The running event queue must be kept");
    }

    @Test
    void unreachableSoundbarIsReportedAndNextPollRecovers() {
        simulateMax();
        reachable = false;
        createHandler("soundbar").initialize();

        runPoll();
        assertStatus(ThingStatus.OFFLINE, ThingStatusDetail.COMMUNICATION_ERROR);
        assertEquals("@text/offline.communication-error", statuses.getLast().getDescription());

        reachable = true;
        runPoll();
        assertStatus(ThingStatus.ONLINE, ThingStatusDetail.NONE);
    }

    @Test
    void commandToUnreachableSoundbarIsReported() {
        simulateMax();
        AmbeoHandler handler = createHandler("soundbar");
        handler.initialize();
        runPoll();

        reachable = false;
        handler.handleCommand(channel(CHANNEL_MUTE), OnOffType.ON);

        assertStatus(ThingStatus.OFFLINE, ThingStatusDetail.COMMUNICATION_ERROR);
        assertEquals("@text/offline.communication-error", statuses.getLast().getDescription());
    }

    @Test
    void malformedVolumeDoesNotEndPolling() {
        simulateMax();
        respond(PATH_VOLUME, TYPE_I32, "\"loud\"");
        createHandler("soundbar").initialize();

        // An exception escaping the polling job would make the scheduler cancel it.
        assertDoesNotThrow(this::runPoll);
        assertStatus(ThingStatus.OFFLINE, ThingStatusDetail.COMMUNICATION_ERROR);
        assertEquals("@text/offline.invalid-response", statuses.getLast().getDescription());

        respond(PATH_VOLUME, TYPE_I32, "20");
        runPoll();
        assertStatus(ThingStatus.ONLINE, ThingStatusDetail.NONE);
        assertEquals(new PercentType(20), states.get(CHANNEL_VOLUME));
    }

    @Test
    void commandIsSentToSoundbar() {
        simulateMax();
        responses.put(key(FUNCTION_SET_DATA, PATH_VOLUME), "{}");
        AmbeoHandler handler = createHandler("soundbar");
        handler.initialize();
        runPoll();

        handler.handleCommand(channel(CHANNEL_VOLUME), new PercentType(42));

        assertEquals("{\"type\":\"i32_\",\"i32_\":42}", sentRequests.getLast().get(PARAM_VALUE));
        assertStatus(ThingStatus.ONLINE, ThingStatusDetail.NONE);
    }

    @Test
    void failedCommandGoesOfflineAndNextPollRecovers() {
        simulateMax();
        AmbeoHandler handler = createHandler("soundbar");
        handler.initialize();
        runPoll();

        handler.handleCommand(channel(CHANNEL_MUTE), OnOffType.ON);
        assertStatus(ThingStatus.OFFLINE, ThingStatusDetail.COMMUNICATION_ERROR);

        runPoll();
        assertStatus(ThingStatus.ONLINE, ThingStatusDetail.NONE);
    }

    @Test
    void commandBeforeConnectingIsIgnored() {
        AmbeoHandler handler = createHandler("soundbar");
        handler.initialize();

        handler.handleCommand(channel(CHANNEL_MUTE), OnOffType.ON);

        assertTrue(sentRequests.isEmpty());
        assertStatus(ThingStatus.UNKNOWN, ThingStatusDetail.NONE);
    }

    @Test
    void disposeCancelsPolling() {
        simulateMax();
        AmbeoHandler handler = createHandler("soundbar");
        handler.initialize();
        runPoll();

        handler.dispose();
        verify(pollingJob).cancel(true);

        sentRequests.clear();
        runPoll();
        submittedTasks.forEach(Runnable::run);
        assertTrue(sentRequests.isEmpty());
    }

    @Test
    void disposeDuringPollPublishesNothing() {
        simulateMax();
        AmbeoHandler handler = createHandler("soundbar");
        handler.initialize();
        requestHooks.put(key(FUNCTION_GET_DATA, PATH_VOLUME), handler::dispose);

        runPoll();

        assertStatus(ThingStatus.UNKNOWN, ThingStatusDetail.NONE);
        assertTrue(states.isEmpty());
        assertTrue(submittedTasks.isEmpty());
    }

    @Test
    void disposeDuringFailingPollPublishesNothing() {
        simulateMax();
        responses.remove(key(FUNCTION_GET_DATA, PATH_VOLUME));
        AmbeoHandler handler = createHandler("soundbar");
        handler.initialize();
        requestHooks.put(key(FUNCTION_GET_DATA, PATH_VOLUME), handler::dispose);

        runPoll();

        assertStatus(ThingStatus.UNKNOWN, ThingStatusDetail.NONE);
    }

    @Test
    void disposeDuringConnectRemovesAllOptions() throws InterruptedException {
        simulateMax();
        AmbeoHandler handler = createHandler("soundbar");
        handler.initialize();
        doAnswer(invocation -> {
            runConcurrently(handler::dispose);
            return null;
        }).when(stateDescriptionProvider).setStateOptions(any(), any());

        runPoll();
        joinConcurrentThreads();

        InOrder order = inOrder(stateDescriptionProvider, commandDescriptionProvider);
        order.verify(stateDescriptionProvider).setStateOptions(any(), any());
        order.verify(commandDescriptionProvider).setCommandOptions(any(), any());
        order.verify(stateDescriptionProvider).removeStateOptions(channel(CHANNEL_SOURCE));
        order.verify(commandDescriptionProvider).removeCommandOptions(channel(CHANNEL_SOURCE));
        assertStatus(ThingStatus.UNKNOWN, ThingStatusDetail.NONE);
        assertTrue(states.isEmpty());
    }

    @Test
    void disposeWaitsForStatesBeingPublished() throws InterruptedException {
        simulateMax();
        AmbeoHandler handler = createHandler("soundbar");
        handler.initialize();
        volumeUpdateHook = () -> {
            runConcurrently(handler::dispose);
            verify(stateDescriptionProvider, never()).removeStateOptions(any());
        };

        runPoll();
        joinConcurrentThreads();

        verify(stateDescriptionProvider).removeStateOptions(channel(CHANNEL_SOURCE));
        // The event queue may have been started before the handler was disposed, but must be stopped by now.
        sentRequests.clear();
        submittedTasks.forEach(Runnable::run);
        assertTrue(sentRequests.isEmpty());
    }

    @Test
    void eventDuringPollUpdateIsNotOverwritten() throws InterruptedException {
        simulateMax();
        createHandler("soundbar").initialize();
        Consumer<AmbeoEvent> listener = runPollAndCaptureEventListener();
        volumeUpdateHook = () -> runConcurrently(() -> listener.accept(new AmbeoEvent.Volume(60)));

        runPoll();
        joinConcurrentThreads();

        assertEquals(new PercentType(60), states.get(CHANNEL_VOLUME));
    }

    @Test
    void eventDuringRefreshUpdateIsNotOverwritten() throws InterruptedException {
        simulateMax();
        AmbeoHandler handler = createHandler("soundbar");
        handler.initialize();
        Consumer<AmbeoEvent> listener = runPollAndCaptureEventListener();
        volumeUpdateHook = () -> runConcurrently(() -> listener.accept(new AmbeoEvent.Volume(60)));

        handler.handleCommand(channel(CHANNEL_VOLUME), RefreshType.REFRESH);
        joinConcurrentThreads();

        assertEquals(new PercentType(60), states.get(CHANNEL_VOLUME));
    }

    /**
     * Runs a task on another thread and returns once it has finished or waits for a lock.
     */
    private void runConcurrently(Runnable task) {
        Thread thread = new Thread(task);
        thread.setDaemon(true);
        concurrentThreads.add(thread);
        thread.start();
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
        while (thread.getState() != Thread.State.BLOCKED && thread.isAlive() && System.nanoTime() < deadline) {
            Thread.onSpinWait();
        }
    }

    private void joinConcurrentThreads() throws InterruptedException {
        assertFalse(concurrentThreads.isEmpty());
        for (Thread thread : concurrentThreads) {
            thread.join(TimeUnit.SECONDS.toMillis(10));
            assertFalse(thread.isAlive());
        }
    }

    private AmbeoHandler createHandler(String hostname) {
        Thing thing = ThingBuilder.create(THING_TYPE_SOUNDBAR, THING_UID)
                .withConfiguration(new Configuration(Map.of("hostname", hostname)))
                .withChannels(List.of(CHANNEL_POWER, CHANNEL_VOLUME, CHANNEL_MUTE, CHANNEL_SOURCE, CHANNEL_CONTROL)
                        .stream().map(id -> ChannelBuilder.create(channel(id)).build()).toList())
                .build();
        try (MockedStatic<ThreadPoolManager> pools = mockStatic(ThreadPoolManager.class)) {
            pools.when(() -> ThreadPoolManager.getScheduledPool(anyString())).thenReturn(scheduler);
            AmbeoHandler handler = new AmbeoHandler(thing, httpClient, stateDescriptionProvider,
                    commandDescriptionProvider) {
                @Override
                protected void updateState(ChannelUID channelUID, State state) {
                    Runnable hook = volumeUpdateHook;
                    if (hook != null && CHANNEL_VOLUME.equals(channelUID.getId())) {
                        volumeUpdateHook = null;
                        hook.run();
                    }
                    super.updateState(channelUID, state);
                }
            };
            handler.setCallback(callback);
            return handler;
        }
    }

    private void simulateMax() {
        simulateCommonState("AMBEO Soundbar Max");
        respond(PATH_MAX_AUDIO_INPUT, TYPE_I32, "3");
        responses.put(key(FUNCTION_GET_ROWS, PATH_MAX_INPUT_NAMES),
                "{\"rows\":[{\"title\":\"hdmiArc\",\"value\":{\"string_\":\"TV\"}}]}");
        responses.put(key(FUNCTION_GET_ROWS, PATH_MAX_INPUTS), "{\"rows\":[{\"title\":\"hdmiArc\"}]}");
    }

    private void simulatePlus() {
        simulateCommonState("AMBEO Soundbar Plus");
        respond(PATH_POPCORN_SELECTED_INPUT, TYPE_POPCORN_INPUT_ID, "\"hdmiarc\"");
        responses.put(key(FUNCTION_GET_ROWS, PATH_POPCORN_INPUTS),
                "{\"rows\":[{\"id\":\"hdmiarc\",\"title\":\"HDMI ARC\"}]}");
    }

    private void simulateCommonState(String productName) {
        respond(PATH_PRODUCT_NAME, TYPE_STRING, "\"" + productName + "\"");
        respond(PATH_DEVICE_NAME, TYPE_STRING, "\"Living Room\"");
        respond(PATH_SERIAL_NUMBER, TYPE_STRING, "\"1234\"");
        respond(PATH_FIRMWARE_VERSION, TYPE_STRING, "\"1.0\"");
        respond(PATH_VOLUME, TYPE_I32, "35");
        respond(PATH_MUTE, TYPE_BOOL, "false");
        respond(PATH_POWER_TARGET, TYPE_POWER_TARGET, "{\"target\":\"online\"}");
        respond(PATH_PLAYER_DATA, TYPE_PLAY_LOGIC_DATA, "{\"state\":\"playing\"}");
    }

    private void respond(String path, String type, String value) {
        responses.put(key(FUNCTION_GET_DATA, path), "{\"value\":{\"" + type + "\":" + value + "}}");
    }

    /**
     * Runs the first poll with a mocked event queue and returns the listener the handler registered with it.
     */
    private Consumer<AmbeoEvent> runPollAndCaptureEventListener() {
        List<Consumer<AmbeoEvent>> listeners = new ArrayList<>();
        try (MockedConstruction<AmbeoEventQueue> queues = mockConstruction(AmbeoEventQueue.class, (queue, context) -> {
            when(queue.getModel()).thenReturn(Objects.requireNonNull((AmbeoModel) context.arguments().get(1)));
            @SuppressWarnings("unchecked")
            @Nullable
            Consumer<AmbeoEvent> listener = (Consumer<AmbeoEvent>) context.arguments().get(3);
            listeners.add(Objects.requireNonNull(listener));
        })) {
            runPoll();
            assertEquals(1, queues.constructed().size());
        }
        return listeners.getFirst();
    }

    private void runPoll() {
        Objects.requireNonNull(poll).run();
    }

    private void assertStatus(ThingStatus status, ThingStatusDetail detail) {
        ThingStatusInfo info = statuses.getLast();
        assertEquals(status, info.getStatus());
        assertEquals(detail, info.getStatusDetail());
    }

    private static ChannelUID channel(String id) {
        return new ChannelUID(THING_UID, id);
    }

    private static String key(String function, @Nullable String path) {
        return function + " " + path;
    }

    private Request createRequest(String url) throws Exception {
        Map<String, String> params = new HashMap<>();
        Request request = mock(Request.class, RETURNS_SELF);
        when(request.param(anyString(), anyString())).thenAnswer(invocation -> {
            params.put(invocation.getArgument(0), invocation.getArgument(1));
            return request;
        });
        when(request.send()).thenAnswer(invocation -> {
            sentRequests.add(params);
            if (!reachable) {
                throw new ExecutionException(new ConnectException("Connection refused"));
            }
            String key = key(url.substring(BASE_URL.length()), params.get(PARAM_PATH));
            Runnable hook = requestHooks.get(key);
            if (hook != null) {
                hook.run();
            }
            String body = responses.get(key);
            ContentResponse response = mock(ContentResponse.class);
            when(response.getStatus()).thenReturn(body != null ? 200 : 404);
            when(response.getContentAsString()).thenReturn(body != null ? body : "");
            return response;
        });
        return request;
    }
}
