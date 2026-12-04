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
package org.openhab.binding.mqtt.generic.internal.handler;

import static org.hamcrest.CoreMatchers.is;
import static org.hamcrest.CoreMatchers.nullValue;
import static org.hamcrest.MatcherAssert.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static org.openhab.binding.mqtt.generic.internal.MqttBindingConstants.GENERIC_MQTT_THING;
import static org.openhab.binding.mqtt.generic.internal.handler.ThingChannelConstants.*;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.openhab.binding.mqtt.generic.ChannelConfig;
import org.openhab.binding.mqtt.generic.ChannelConfigBuilder;
import org.openhab.binding.mqtt.generic.ChannelState;
import org.openhab.binding.mqtt.generic.MqttChannelStateDescriptionProvider;
import org.openhab.binding.mqtt.generic.ThingHandlerHelper;
import org.openhab.binding.mqtt.generic.values.OnOffValue;
import org.openhab.binding.mqtt.generic.values.TextValue;
import org.openhab.binding.mqtt.generic.values.ValueFactory;
import org.openhab.binding.mqtt.handler.AbstractBrokerHandler;
import org.openhab.core.config.core.Configuration;
import org.openhab.core.io.transport.mqtt.MqttBrokerConnection;
import org.openhab.core.io.transport.mqtt.MqttMessageSubscriber;
import org.openhab.core.library.types.StringType;
import org.openhab.core.thing.Channel;
import org.openhab.core.thing.ChannelUID;
import org.openhab.core.thing.Thing;
import org.openhab.core.thing.ThingStatus;
import org.openhab.core.thing.ThingStatusDetail;
import org.openhab.core.thing.ThingStatusInfo;
import org.openhab.core.thing.binding.ThingHandlerCallback;
import org.openhab.core.thing.binding.builder.ChannelBuilder;
import org.openhab.core.thing.type.ChannelKind;
import org.openhab.core.types.RefreshType;
import org.openhab.core.types.StateDescription;
import org.openhab.core.types.UnDefType;

/**
 * Tests cases for {@link GenericMQTTThingHandler}.
 *
 * @author David Graeff - Initial contribution
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
@NonNullByDefault
public class GenericThingHandlerTests {

    private @Mock @NonNullByDefault({}) ThingHandlerCallback callbackMock;
    private @Mock @NonNullByDefault({}) Thing thingMock;
    private @Mock @NonNullByDefault({}) AbstractBrokerHandler bridgeHandlerMock;
    private @Mock @NonNullByDefault({}) MqttBrokerConnection connectionMock;
    private @Mock @NonNullByDefault({}) MqttChannelStateDescriptionProvider stateDescProvider;

    private @NonNullByDefault({}) GenericMQTTThingHandler thingHandler;
    private volatile @NonNullByDefault({}) ThingStatusInfo bridgeStatus;

    @BeforeEach
    public void setUp() {
        ThingStatusInfo thingStatus = new ThingStatusInfo(ThingStatus.ONLINE, ThingStatusDetail.NONE, null);

        // Mock the thing: We need the thingUID and the bridgeUID
        when(thingMock.getThingTypeUID()).thenReturn(GENERIC_MQTT_THING);
        when(thingMock.getUID()).thenReturn(TEST_GENERIC_THING);
        when(thingMock.getChannels()).thenReturn(THING_CHANNEL_LIST);
        when(thingMock.getStatusInfo()).thenReturn(thingStatus);
        when(thingMock.getConfiguration()).thenReturn(new Configuration());

        // Return the mocked connection object if the bridge handler is asked for it
        when(bridgeHandlerMock.getConnectionAsync()).thenReturn(CompletableFuture.completedFuture(connectionMock));

        CompletableFuture<@Nullable Void> voidFutureComplete = new CompletableFuture<>();
        voidFutureComplete.complete(null);
        doReturn(voidFutureComplete).when(connectionMock).unsubscribeAll();
        doReturn(CompletableFuture.completedFuture(true)).when(connectionMock).subscribe(any(), any());
        doReturn(CompletableFuture.completedFuture(true)).when(connectionMock).unsubscribe(any(), any());
        doReturn(CompletableFuture.completedFuture(true)).when(connectionMock).publish(any(), any(), anyInt(),
                anyBoolean());

        thingHandler = spy(new GenericMQTTThingHandler(thingMock, stateDescProvider, 1500));
        thingHandler.setCallback(callbackMock);

        // Return the bridge handler if the thing handler asks for it
        doReturn(bridgeHandlerMock).when(thingHandler).getBridgeHandler();

        // The broker connection bridge is by default online
        bridgeStatus = thingStatus;
        doAnswer(invocation -> bridgeStatus).when(thingHandler).getBridgeStatus();
    }

    @Test
    public void initializeWithUnknownThingUID() {
        ChannelConfig config = textConfiguration().as(ChannelConfig.class);
        assertThrows(IllegalArgumentException.class,
                () -> thingHandler.createChannelState(config, new ChannelUID(TEST_GENERIC_THING, "test"),
                        ValueFactory.createValueState(config, UNKNOWN_CHANNEL.getId())));
    }

    @Test
    public void initialize() {
        thingHandler.initialize();
        verify(thingHandler).bridgeStatusChanged(any());
        verify(thingHandler).start(any(), anyInt());
        assertThat(thingHandler.getConnection(), is(connectionMock));

        ChannelState channelConfig = thingHandler.channelStateByChannelUID.get(TEXT_CHANNEL_UID);
        assertThat(channelConfig.getStateTopic(), is("test/state"));
        assertThat(channelConfig.getCommandTopic(), is("test/command"));

        verify(connectionMock).subscribe(eq(channelConfig.getStateTopic()), eq(channelConfig));

        verify(callbackMock).statusUpdated(eq(thingMock), argThat(arg -> ThingStatus.ONLINE.equals(arg.getStatus())
                && ThingStatusDetail.NONE.equals(arg.getStatusDetail())));
    }

    @Test
    public void thingIsUnknownUntilAvailabilityIsReceived() {
        configureAvailabilityTopic();
        thingHandler.initialize();
        assertThat(lastStatus().getStatus(), is(ThingStatus.UNKNOWN));

        availabilitySubscriber().processMessage(AVAILABILITY_TOPIC, "online".getBytes(StandardCharsets.UTF_8));
        assertThat(lastStatus().getStatus(), is(ThingStatus.ONLINE));

        availabilitySubscriber().processMessage(AVAILABILITY_TOPIC, "offline".getBytes(StandardCharsets.UTF_8));
        assertThat(lastStatus().getStatus(), is(ThingStatus.OFFLINE));
        assertThat(statuses().stream().filter(status -> status.getStatus() == ThingStatus.OFFLINE).count(), is(1L));
    }

    @Test
    public void repeatedBridgeOnlineKeepsAvailability() {
        configureAvailabilityTopic();
        thingHandler.initialize();
        availabilitySubscriber().processMessage(AVAILABILITY_TOPIC, "online".getBytes(StandardCharsets.UTF_8));
        int updates = statuses().size();

        // the framework reports the bridge status again after the thing was initialized
        bridgeGoes(ThingStatus.ONLINE);

        verify(connectionMock, never()).unsubscribe(eq(AVAILABILITY_TOPIC), any());
        verify(connectionMock, times(1)).subscribe(eq(AVAILABILITY_TOPIC), any());
        assertThat(statuses().subList(updates, statuses().size()).stream()
                .allMatch(status -> status.getStatus() == ThingStatus.ONLINE), is(true));
    }

    @Test
    public void availabilityIsSubscribedAgainAfterBridgeWasOffline() {
        configureAvailabilityTopic();
        thingHandler.initialize();
        bridgeGoes(ThingStatus.OFFLINE);
        bridgeGoes(ThingStatus.ONLINE);

        verify(connectionMock, times(2)).subscribe(eq(AVAILABILITY_TOPIC), any());
        assertThat(lastStatus().getStatus(), is(ThingStatus.UNKNOWN));
        availabilitySubscriber().processMessage(AVAILABILITY_TOPIC, "online".getBytes(StandardCharsets.UTF_8));
        assertThat(lastStatus().getStatus(), is(ThingStatus.ONLINE));
    }

    @Test
    public void bridgeOfflineIsNotOverriddenAfterMessageWasReceived() {
        thingHandler.initialize();
        ChannelState channelState = Objects.requireNonNull(thingHandler.channelStateByChannelUID.get(TEXT_CHANNEL_UID));
        channelState.processMessage("test/state", "hello".getBytes(StandardCharsets.UTF_8));

        bridgeGoes(ThingStatus.OFFLINE);

        assertThat(lastStatus().getStatus(), is(ThingStatus.OFFLINE));
        assertThat(lastStatus().getStatusDetail(), is(ThingStatusDetail.BRIDGE_OFFLINE));
    }

    @Test
    public void subscriptionCompletingAfterBridgeWentOfflineDoesNotUpdateStatus() {
        configureAvailabilityTopic();
        CompletableFuture<Boolean> availabilitySubscribed = new CompletableFuture<>();
        doReturn(availabilitySubscribed).when(connectionMock).subscribe(eq(AVAILABILITY_TOPIC), any());
        // the subscription is still outstanding when the subscribe timeout ends
        thingHandler.initialize();

        bridgeGoes(ThingStatus.OFFLINE);
        availabilitySubscribed.complete(true);

        assertThat(lastStatus().getStatus(), is(ThingStatus.OFFLINE));
        assertThat(lastStatus().getStatusDetail(), is(ThingStatusDetail.BRIDGE_OFFLINE));
    }

    @Test
    public void subscriptionFailingAfterBridgeWentOfflineDoesNotUpdateStatus() throws Exception {
        configureAvailabilityTopic();
        CompletableFuture<Boolean> availabilitySubscribed = new CompletableFuture<>();
        doReturn(availabilitySubscribed).when(connectionMock).subscribe(eq(AVAILABILITY_TOPIC), any());
        ExecutorService executor = Executors.newSingleThreadExecutor();
        try {
            // the bridge ONLINE call waits for the subscriptions
            Future<?> initialized = executor.submit(thingHandler::initialize);
            verify(connectionMock, timeout(5000)).subscribe(eq(AVAILABILITY_TOPIC), any());

            bridgeGoes(ThingStatus.OFFLINE);
            availabilitySubscribed.completeExceptionally(new IllegalStateException("subscription failed"));
            initialized.get(10, TimeUnit.SECONDS);

            assertThat(lastStatus().getStatus(), is(ThingStatus.OFFLINE));
            assertThat(lastStatus().getStatusDetail(), is(ThingStatusDetail.BRIDGE_OFFLINE));
        } finally {
            executor.shutdownNow();
        }
    }

    @Test
    public void bridgeGoingOfflineWhileWaitingForTheConnectionPreventsTheStart() throws Exception {
        CompletableFuture<MqttBrokerConnection> connectionFuture = new CompletableFuture<>();
        when(bridgeHandlerMock.getConnectionAsync()).thenReturn(connectionFuture);
        ExecutorService executor = Executors.newSingleThreadExecutor();
        try {
            // the bridge ONLINE call waits for the broker connection
            Future<?> initialized = executor.submit(thingHandler::initialize);
            verify(bridgeHandlerMock, timeout(5000)).getConnectionAsync();

            bridgeGoes(ThingStatus.OFFLINE);
            connectionFuture.complete(connectionMock);
            initialized.get(10, TimeUnit.SECONDS);

            verify(thingHandler, never()).start(any(), anyInt());
            assertThat(thingHandler.getConnection(), is(nullValue()));
            assertThat(lastStatus().getStatus(), is(ThingStatus.OFFLINE));
            assertThat(lastStatus().getStatusDetail(), is(ThingStatusDetail.BRIDGE_OFFLINE));
        } finally {
            executor.shutdownNow();
        }
    }

    @Test
    public void bridgeGoingOfflineWhileStartingRemovesTheAvailabilitySubscription() throws Exception {
        configureAvailabilityTopic();
        Thread[] offline = new Thread[1];
        doAnswer(invocation -> {
            // the start was validated; the bridge goes offline before the start subscribes
            offline[0] = new Thread(() -> bridgeGoes(ThingStatus.OFFLINE));
            offline[0].start();
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
            while (offline[0].isAlive() && offline[0].getState() != Thread.State.BLOCKED
                    && System.nanoTime() < deadline) {
                Thread.onSpinWait();
            }
            return invocation.callRealMethod();
        }).when(thingHandler).start(any(), anyInt());

        thingHandler.initialize();
        offline[0].join(TimeUnit.SECONDS.toMillis(10));

        assertThat(offline[0].isAlive(), is(false));
        InOrder inOrder = inOrder(connectionMock);
        inOrder.verify(connectionMock).subscribe(eq(AVAILABILITY_TOPIC), any());
        inOrder.verify(connectionMock).unsubscribe(eq(AVAILABILITY_TOPIC), any());
        assertThat(lastStatus().getStatus(), is(ThingStatus.OFFLINE));
        assertThat(lastStatus().getStatusDetail(), is(ThingStatusDetail.BRIDGE_OFFLINE));
    }

    @Test
    public void lateBridgeOfflineCallDoesNotStopTheThingOfANewerStart() {
        thingHandler.initialize();
        int updates = statuses().size();

        // the call for the bridge going offline runs after the bridge, and the thing, are online again
        thingHandler.bridgeStatusChanged(new ThingStatusInfo(ThingStatus.OFFLINE, ThingStatusDetail.NONE, null));

        verify(thingHandler, never()).stop();
        assertThat(thingHandler.getConnection(), is(connectionMock));
        assertThat(statuses().size(), is(updates));
    }

    @Test
    public void lateBridgeOnlineCallDoesNotStartTheThing() {
        thingHandler.initialize();
        bridgeStatus = new ThingStatusInfo(ThingStatus.OFFLINE, ThingStatusDetail.NONE, null);
        thingHandler.bridgeStatusChanged(bridgeStatus);

        // the call for the bridge going online runs after the bridge went offline again
        thingHandler.bridgeStatusChanged(new ThingStatusInfo(ThingStatus.ONLINE, ThingStatusDetail.NONE, null));

        verify(thingHandler, times(1)).start(any(), anyInt());
        assertThat(thingHandler.getConnection(), is(nullValue()));
        assertThat(lastStatus().getStatusDetail(), is(ThingStatusDetail.BRIDGE_OFFLINE));
    }

    @Test
    public void startStoppedWhileWaitingForTheConnectionRestartsWhenTheBridgeIsOnlineAgain() throws Exception {
        CompletableFuture<MqttBrokerConnection> connectionFuture = new CompletableFuture<>();
        when(bridgeHandlerMock.getConnectionAsync()).thenReturn(connectionFuture,
                CompletableFuture.completedFuture(connectionMock));
        ExecutorService executor = Executors.newSingleThreadExecutor();
        try {
            // the bridge ONLINE call waits for the broker connection
            Future<?> initialized = executor.submit(thingHandler::initialize);
            verify(bridgeHandlerMock, timeout(5000)).getConnectionAsync();

            // the bridge goes offline and online again; the call for going online ran before the offline one
            bridgeGoes(ThingStatus.OFFLINE);
            bridgeStatus = new ThingStatusInfo(ThingStatus.ONLINE, ThingStatusDetail.NONE, null);
            connectionFuture.complete(connectionMock);
            initialized.get(10, TimeUnit.SECONDS);

            verify(thingHandler, times(1)).start(any(), anyInt());
            assertThat(thingHandler.getConnection(), is(connectionMock));
            assertThat(lastStatus().getStatus(), is(ThingStatus.ONLINE));
        } finally {
            executor.shutdownNow();
        }
    }

    @Test
    public void retainedUnavailabilityDeliveredWhileSubscribingOnReconnectIsNotReportedOnline() {
        configureAvailabilityTopic();
        thingHandler.initialize();
        bridgeGoes(ThingStatus.OFFLINE);
        // another thing subscribed to the topic, so the connection delivers the retained message while subscribing
        doAnswer(invocation -> {
            MqttMessageSubscriber subscriber = invocation.getArgument(1);
            subscriber.processMessage(AVAILABILITY_TOPIC, "offline".getBytes(StandardCharsets.UTF_8));
            return CompletableFuture.completedFuture(true);
        }).when(connectionMock).subscribe(eq(AVAILABILITY_TOPIC), any());
        int updates = statuses().size();

        bridgeGoes(ThingStatus.ONLINE);

        List<ThingStatusInfo> afterReconnect = statuses().subList(updates, statuses().size());
        assertThat(afterReconnect.isEmpty(), is(false));
        assertThat(afterReconnect.stream().anyMatch(s -> s.getStatus() == ThingStatus.ONLINE), is(false));
        assertThat(lastStatus().getStatus(), is(ThingStatus.OFFLINE));
    }

    @Test
    public void disposeDoesNotUpdateStatusAfterMessageWasReceived() {
        thingHandler.initialize();
        ChannelState channelState = Objects.requireNonNull(thingHandler.channelStateByChannelUID.get(TEXT_CHANNEL_UID));
        channelState.processMessage("test/state", "hello".getBytes(StandardCharsets.UTF_8));
        int updates = statuses().size();

        thingHandler.dispose();

        assertThat(statuses().size(), is(updates));
    }

    private static final String AVAILABILITY_TOPIC = "test/availability";

    /**
     * The bridge changes its status, and the framework reports that.
     */
    private void bridgeGoes(ThingStatus status) {
        bridgeStatus = new ThingStatusInfo(status, ThingStatusDetail.NONE, null);
        thingHandler.bridgeStatusChanged(bridgeStatus);
    }

    private void configureAvailabilityTopic() {
        when(thingMock.getConfiguration()).thenReturn(new Configuration(Map.of("availabilityTopic", AVAILABILITY_TOPIC,
                "payloadAvailable", "online", "payloadNotAvailable", "offline")));
    }

    private MqttMessageSubscriber availabilitySubscriber() {
        ArgumentCaptor<MqttMessageSubscriber> captor = ArgumentCaptor.forClass(MqttMessageSubscriber.class);
        verify(connectionMock, atLeastOnce()).subscribe(eq(AVAILABILITY_TOPIC), captor.capture());
        return captor.getValue();
    }

    private List<ThingStatusInfo> statuses() {
        ArgumentCaptor<ThingStatusInfo> captor = ArgumentCaptor.forClass(ThingStatusInfo.class);
        verify(callbackMock, atLeast(0)).statusUpdated(eq(thingMock), captor.capture());
        return captor.getAllValues();
    }

    private ThingStatusInfo lastStatus() {
        List<ThingStatusInfo> statuses = statuses();
        assertThat(statuses.isEmpty(), is(false));
        return statuses.getLast();
    }

    @Test
    public void initializeWithStateOnlyChannel() {
        Channel channel = cb("stateOnly", "String", new Configuration(Map.of("stateTopic", "test/state")),
                TEXT_CHANNEL);
        when(thingMock.getChannels()).thenReturn(List.of(channel));

        thingHandler.initialize();

        assertThat(thingHandler.channelStateByChannelUID.containsKey(channel.getUID()), is(true));
        verify(connectionMock).subscribe(eq("test/state"), any());
    }

    @Test
    public void initializeWithCommandOnlyChannel() {
        Channel channel = cb("commandOnly", "String", new Configuration(Map.of("commandTopic", "test/command")),
                TEXT_CHANNEL);
        when(thingMock.getChannels()).thenReturn(List.of(channel));

        thingHandler.initialize();

        assertThat(thingHandler.channelStateByChannelUID.containsKey(channel.getUID()), is(true));
        verify(connectionMock, never()).subscribe(any(), any());
    }

    @Test
    public void initializeContactWithLegacyCommandTopicIsReadOnly() {
        Channel channel = cb("contact", "Contact",
                new Configuration(Map.of("stateTopic", "test/contact", "commandTopic", "test/command")),
                CONTACT_CHANNEL);
        when(thingMock.getChannels()).thenReturn(List.of(channel));

        thingHandler.initialize();

        ArgumentCaptor<StateDescription> descriptionCaptor = ArgumentCaptor.forClass(StateDescription.class);
        verify(stateDescProvider).setDescription(eq(channel.getUID()), descriptionCaptor.capture());
        assertThat(descriptionCaptor.getValue().isReadOnly(), is(true));
        verify(connectionMock).subscribe(eq("test/contact"), any());
    }

    @Test
    public void initializeRejectsContactWithOnlyCommandTopic() {
        Channel channel = cb("commandOnlyContact", "Contact", new Configuration(Map.of("commandTopic", "test/command")),
                CONTACT_CHANNEL);

        assertConfigurationError(channel);
    }

    @Test
    public void initializeRejectsChannelWithUnknownPropertiesInsteadOfTopics() {
        Channel channel = cb("invalid", "String",
                new Configuration(Map.of("status", "test/state", "trans", "JSONPATH:$.value")), TEXT_CHANNEL);

        assertConfigurationError(channel);
    }

    @Test
    public void initializeRejectsTypedTriggerWithoutStateTopic() {
        Channel channel = cb("invalidTypedTrigger", "String",
                new Configuration(Map.of("commandTopic", "test/command", "trigger", true)), TEXT_CHANNEL);

        assertConfigurationError(channel);
    }

    @Test
    public void initializeRejectsTriggerWithoutStateTopic() {
        ChannelUID channelUID = new ChannelUID(TEST_GENERIC_THING, "invalidTrigger");
        Channel channel = ChannelBuilder.create(channelUID).withType(TRIGGER_CHANNEL).withKind(ChannelKind.TRIGGER)
                .withConfiguration(new Configuration(Map.of("commandTopic", "test/command"))).build();

        assertConfigurationError(channel);
    }

    @Test
    public void initializeMarksReadOnlyTypedTriggerAsTriggerChannel() {
        Configuration configuration = new Configuration(Map.of("stateTopic", "test/state", "trigger", true));
        Channel triggerChannel = cb("onoff", "Switch", configuration, ON_OFF_CHANNEL);
        when(thingMock.getChannels()).thenReturn(List.of(triggerChannel));

        thingHandler.initialize();

        ArgumentCaptor<Thing> thingCaptor = ArgumentCaptor.forClass(Thing.class);
        verify(callbackMock).thingUpdated(thingCaptor.capture());
        Channel updatedChannel = thingCaptor.getValue().getChannel(triggerChannel.getUID());
        assertThat(updatedChannel.getKind(), is(ChannelKind.TRIGGER));
        assertThat(updatedChannel.getChannelTypeUID(), is(ON_OFF_CHANNEL));
        assertThat(updatedChannel.getAcceptedItemType(), is("Switch"));
    }

    @Test
    public void initializeMarksContactTriggerWithLegacyCommandTopicAsTriggerChannel() {
        Configuration configuration = new Configuration(
                Map.of("stateTopic", "test/contact", "commandTopic", "test/command", "trigger", true));
        Channel channel = cb("contact", "Contact", configuration, CONTACT_CHANNEL);
        when(thingMock.getChannels()).thenReturn(List.of(channel));

        thingHandler.initialize();

        ArgumentCaptor<Thing> thingCaptor = ArgumentCaptor.forClass(Thing.class);
        verify(callbackMock).thingUpdated(thingCaptor.capture());
        assertThat(thingCaptor.getValue().getChannel(channel.getUID()).getKind(), is(ChannelKind.TRIGGER));
    }

    @Test
    public void initializeKeepsNumberTriggerKindWhenUpdatingAcceptedItemType() {
        Configuration configuration = new Configuration(
                Map.of("stateTopic", "test/state", "trigger", true, "unit", "W"));
        Channel triggerChannel = ChannelBuilder.create(cb("number", "Number", configuration, NUMBER_CHANNEL))
                .withKind(ChannelKind.TRIGGER).build();
        ChannelBuilder replacementBuilder = ChannelBuilder.create(triggerChannel.getUID(), "Number")
                .withType(NUMBER_CHANNEL);
        when(callbackMock.createChannelBuilder(triggerChannel.getUID(), NUMBER_CHANNEL)).thenReturn(replacementBuilder);
        when(thingMock.getChannels()).thenReturn(List.of(triggerChannel));

        thingHandler.initialize();

        ArgumentCaptor<Thing> thingCaptor = ArgumentCaptor.forClass(Thing.class);
        verify(callbackMock).thingUpdated(thingCaptor.capture());
        Channel updatedChannel = thingCaptor.getValue().getChannel(triggerChannel.getUID());
        assertThat(updatedChannel.getKind(), is(ChannelKind.TRIGGER));
        assertThat(updatedChannel.getAcceptedItemType(), is("Number:Power"));
    }

    @Test
    public void initializeRestoresCommandCapableTypedTriggerAsStateChannel() {
        Configuration configuration = new Configuration(
                Map.of("stateTopic", "test/state", "commandTopic", "test/command", "trigger", true));
        Channel triggerChannel = ChannelBuilder.create(cb("onoff", "Switch", configuration, ON_OFF_CHANNEL))
                .withKind(ChannelKind.TRIGGER).build();
        when(thingMock.getChannels()).thenReturn(List.of(triggerChannel));

        thingHandler.initialize();

        ArgumentCaptor<Thing> thingCaptor = ArgumentCaptor.forClass(Thing.class);
        verify(callbackMock).thingUpdated(thingCaptor.capture());
        Channel updatedChannel = thingCaptor.getValue().getChannel(triggerChannel.getUID());
        assertThat(updatedChannel.getKind(), is(ChannelKind.STATE));
    }

    @Test
    public void initializeRestoresDisabledTypedTriggerAsStateChannel() {
        Configuration configuration = new Configuration(Map.of("stateTopic", "test/state"));
        Channel triggerChannel = ChannelBuilder.create(cb("onoff", "Switch", configuration, ON_OFF_CHANNEL))
                .withKind(ChannelKind.TRIGGER).build();
        when(thingMock.getChannels()).thenReturn(List.of(triggerChannel));

        thingHandler.initialize();

        ArgumentCaptor<Thing> thingCaptor = ArgumentCaptor.forClass(Thing.class);
        verify(callbackMock).thingUpdated(thingCaptor.capture());
        Channel updatedChannel = thingCaptor.getValue().getChannel(triggerChannel.getUID());
        assertThat(updatedChannel.getKind(), is(ChannelKind.STATE));
    }

    @Test
    public void initializeRestoresReadOnlyImageTriggerAsStateChannel() {
        Configuration configuration = new Configuration(Map.of("stateTopic", "test/state", "trigger", true));
        Channel imageChannel = ChannelBuilder.create(cb("image", "Image", configuration, IMAGE_CHANNEL))
                .withKind(ChannelKind.TRIGGER).build();
        when(thingMock.getChannels()).thenReturn(List.of(imageChannel));

        thingHandler.initialize();

        ArgumentCaptor<Thing> thingCaptor = ArgumentCaptor.forClass(Thing.class);
        verify(callbackMock).thingUpdated(thingCaptor.capture());
        Channel updatedChannel = thingCaptor.getValue().getChannel(imageChannel.getUID());
        assertThat(updatedChannel.getKind(), is(ChannelKind.STATE));
    }

    @Test
    public void initializeKeepsDedicatedTriggerChannelAsTriggerChannel() {
        Configuration configuration = new Configuration(Map.of("stateTopic", "test/state"));
        Channel triggerChannel = ChannelBuilder.create(cb("trigger", "String", configuration, TRIGGER_CHANNEL))
                .withKind(ChannelKind.TRIGGER).build();
        when(thingMock.getChannels()).thenReturn(List.of(triggerChannel));

        thingHandler.initialize();

        verify(callbackMock, never()).thingUpdated(any());
        assertThat(triggerChannel.getKind(), is(ChannelKind.TRIGGER));
    }

    @Test
    public void handleCommandRefresh() {
        TextValue value = spy(new TextValue());
        value.update(new StringType("DEMOVALUE"));

        ChannelState channelConfig = mock(ChannelState.class);
        doReturn(CompletableFuture.completedFuture(true)).when(channelConfig).start(any(), any(), anyInt());
        doReturn(CompletableFuture.completedFuture(true)).when(channelConfig).stop();
        doReturn(value).when(channelConfig).getCache();
        doReturn(channelConfig).when(thingHandler).createChannelState(any(), any(), any());
        thingHandler.initialize();

        ThingHandlerHelper.setConnection(thingHandler, connectionMock);

        thingHandler.handleCommand(TEXT_CHANNEL_UID, RefreshType.REFRESH);
        verify(callbackMock).stateUpdated(eq(TEXT_CHANNEL_UID), argThat(arg -> "DEMOVALUE".equals(arg.toString())));
    }

    @Test
    public void handleCommandUpdateString() {
        TextValue value = spy(new TextValue());
        ChannelState channelConfig = spy(
                new ChannelState(ChannelConfigBuilder.create("stateTopic", "commandTopic").build(), TEXT_CHANNEL_UID,
                        value, thingHandler));
        doReturn(channelConfig).when(thingHandler).createChannelState(any(), any(), any());
        thingHandler.initialize();
        ThingHandlerHelper.setConnection(thingHandler, connectionMock);

        StringType updateValue = new StringType("UPDATE");
        thingHandler.handleCommand(TEXT_CHANNEL_UID, updateValue);
        verify(value).parseCommand(eq(updateValue));
        // It didn't update the cached state
        assertThat(value.getChannelState(), is(UnDefType.NULL));
    }

    @Test
    public void handleCommandUpdateBoolean() {
        OnOffValue value = spy(new OnOffValue("ON", "OFF"));
        ChannelState channelConfig = spy(
                new ChannelState(ChannelConfigBuilder.create("stateTopic", "commandTopic").build(), TEXT_CHANNEL_UID,
                        value, thingHandler));
        doReturn(channelConfig).when(thingHandler).createChannelState(any(), any(), any());
        thingHandler.initialize();
        ThingHandlerHelper.setConnection(thingHandler, connectionMock);

        StringType updateValue = new StringType("ON");
        thingHandler.handleCommand(TEXT_CHANNEL_UID, updateValue);

        verify(value).parseCommand(eq(updateValue));
    }

    @Test
    public void processMessage() {
        TextValue textValue = new TextValue();
        ChannelState channelConfig = spy(
                new ChannelState(ChannelConfigBuilder.create("test/state", "test/state/set").build(), TEXT_CHANNEL_UID,
                        textValue, thingHandler));
        doReturn(channelConfig).when(thingHandler).createChannelState(any(), any(), any());
        thingHandler.initialize();
        byte[] payload = "UPDATE".getBytes(StandardCharsets.UTF_8);
        // Test process message
        channelConfig.processMessage("test/state", payload);

        verify(callbackMock, atLeastOnce()).statusUpdated(eq(thingMock),
                argThat(arg -> ThingStatus.ONLINE.equals(arg.getStatus())));

        verify(callbackMock).stateUpdated(eq(TEXT_CHANNEL_UID), argThat(arg -> "UPDATE".equals(arg.toString())));
        assertThat(textValue.getChannelState().toString(), is("UPDATE"));
    }

    @Test
    public void handleBridgeStatusChange() {
        Configuration config = new Configuration();
        config.put("availabilityTopic", "test/LWT");
        when(thingMock.getConfiguration()).thenReturn(config);
        thingHandler.initialize();
        bridgeGoes(ThingStatus.OFFLINE);
        bridgeGoes(ThingStatus.ONLINE);
        verify(connectionMock, times(2)).subscribe(eq("test/LWT"), any());
    }

    private void assertConfigurationError(Channel channel) {
        when(thingMock.getChannels()).thenReturn(List.of(channel));

        thingHandler.initialize();

        assertThat(thingHandler.channelStateByChannelUID.containsKey(channel.getUID()), is(false));
        verify(thingHandler, never()).start(any(), anyInt());
        verify(callbackMock).statusUpdated(eq(thingMock),
                argThat(arg -> ThingStatus.OFFLINE.equals(arg.getStatus())
                        && ThingStatusDetail.CONFIGURATION_ERROR.equals(arg.getStatusDetail())
                        && ("Invalid channel configuration: " + channel.getUID()).equals(arg.getDescription())));
    }
}
