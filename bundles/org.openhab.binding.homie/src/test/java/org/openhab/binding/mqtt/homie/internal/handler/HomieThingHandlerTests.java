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
package org.openhab.binding.homie.internal.handler;

import static org.eclipse.jdt.annotation.Checks.requireNonNull;
import static org.hamcrest.CoreMatchers.is;
import static org.hamcrest.MatcherAssert.assertThat;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static org.openhab.binding.homie.internal.handler.ThingChannelConstants.TEST_HOMIE_THING;

import java.lang.reflect.Field;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.invocation.InvocationOnMock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.openhab.binding.homie.ChannelStateHelper;
import org.openhab.binding.homie.ThingHandlerHelper;
import org.openhab.binding.homie.internal.HomieBindingConstants;
import org.openhab.binding.homie.internal.homie300.Device;
import org.openhab.binding.homie.internal.homie300.DeviceAttributes;
import org.openhab.binding.homie.internal.homie300.DeviceAttributes.ReadyState;
import org.openhab.binding.homie.internal.homie300.Node;
import org.openhab.binding.homie.internal.homie300.NodeAttributes;
import org.openhab.binding.homie.internal.homie300.Property;
import org.openhab.binding.homie.internal.homie300.PropertyAttributes;
import org.openhab.binding.homie.internal.homie300.PropertyAttributes.DataTypeEnum;
import org.openhab.binding.mqtt.generic.ChannelState;
import org.openhab.binding.mqtt.generic.MqttChannelStateDescriptionProvider;
import org.openhab.binding.mqtt.generic.MqttChannelTypeProvider;
import org.openhab.binding.mqtt.generic.mapping.AbstractMqttAttributeClass;
import org.openhab.binding.mqtt.generic.mapping.SubscribeFieldToMQTTtopic;
import org.openhab.binding.mqtt.generic.tools.ChildMap;
import org.openhab.binding.mqtt.generic.tools.DelayedBatchProcessing;
import org.openhab.binding.mqtt.handler.AbstractBrokerHandler;
import org.openhab.core.config.core.Configuration;
import org.openhab.core.i18n.TranslationProvider;
import org.openhab.core.io.transport.mqtt.MqttBrokerConnection;
import org.openhab.core.io.transport.mqtt.MqttMessageSubscriber;
import org.openhab.core.library.types.StringType;
import org.openhab.core.test.storage.VolatileStorageService;
import org.openhab.core.thing.Channel;
import org.openhab.core.thing.ChannelUID;
import org.openhab.core.thing.Thing;
import org.openhab.core.thing.ThingStatus;
import org.openhab.core.thing.ThingStatusDetail;
import org.openhab.core.thing.ThingStatusInfo;
import org.openhab.core.thing.ThingTypeUID;
import org.openhab.core.thing.binding.ThingHandlerCallback;
import org.openhab.core.thing.binding.builder.ChannelBuilder;
import org.openhab.core.thing.binding.builder.ThingBuilder;
import org.openhab.core.thing.type.ChannelKind;
import org.openhab.core.thing.type.ChannelType;
import org.openhab.core.thing.type.ChannelTypeRegistry;
import org.openhab.core.thing.type.ChannelTypeUID;
import org.openhab.core.thing.type.ThingTypeBuilder;
import org.openhab.core.thing.type.ThingTypeRegistry;
import org.openhab.core.types.RefreshType;
import org.openhab.core.util.BundleResolver;

/**
 * Tests cases for {@link HomieThingHandler}.
 *
 * @author David Graeff - Initial contribution
 * @author Cody Cutrer - Restored channel metadata regression tests
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
@NonNullByDefault
public class HomieThingHandlerTests {

    private @Mock @NonNullByDefault({}) AbstractBrokerHandler bridgeHandlerMock;
    private @Mock @NonNullByDefault({}) ThingHandlerCallback callbackMock;
    private @Mock @NonNullByDefault({}) MqttBrokerConnection connectionMock;
    private @Mock @NonNullByDefault({}) ScheduledExecutorService schedulerMock;
    private @Mock @NonNullByDefault({}) ScheduledFuture<?> scheduledFutureMock;
    private @Mock @NonNullByDefault({}) ThingTypeRegistry thingTypeRegistryMock;
    private @Mock @NonNullByDefault({}) ChannelTypeRegistry channelTypeRegistryMock;
    private @Mock @NonNullByDefault({}) ChannelType channelTypeMock;
    private @Mock @NonNullByDefault({}) BundleResolver bundleResolver;
    private @Mock @NonNullByDefault({}) TranslationProvider translationProvider;

    private @NonNullByDefault({}) Thing thing;
    private @NonNullByDefault({}) HomieThingHandler thingHandler;

    private final MqttChannelTypeProvider channelTypeProvider = spy(
            new MqttChannelTypeProvider(thingTypeRegistryMock, new VolatileStorageService()));
    private final MqttChannelStateDescriptionProvider stateDescriptionProvider = new MqttChannelStateDescriptionProvider(
            translationProvider, bundleResolver);

    private final String deviceID = ThingChannelConstants.TEST_HOMIE_THING.getId();
    private final String deviceTopic = "homie/" + deviceID;

    // A completed future is returned for a subscribe call to the attributes
    private CompletableFuture<@Nullable Void> future = CompletableFuture.completedFuture(null);

    @BeforeEach
    public void setUp() {
        final ThingStatusInfo thingStatus = new ThingStatusInfo(ThingStatus.ONLINE, ThingStatusDetail.NONE, null);

        final Configuration config = new Configuration();
        config.put("basetopic", "homie");
        config.put("deviceid", deviceID);

        ThingTypeUID type = new ThingTypeUID(HomieBindingConstants.BINDING_ID,
                HomieBindingConstants.HOMIE_DEVICE_THING.getId() + "_dynamic");
        doAnswer(i -> ThingTypeBuilder.instance(type, "Homie Thing")).when(channelTypeProvider).derive(any(), any());

        thing = ThingBuilder.create(type, TEST_HOMIE_THING.getId()).withConfiguration(config).build();
        thing.setStatusInfo(thingStatus);

        // Return the mocked connection object if the bridge handler is asked for it
        when(bridgeHandlerMock.getConnectionAsync()).thenReturn(CompletableFuture.completedFuture(connectionMock));

        doReturn(CompletableFuture.completedFuture(true)).when(connectionMock).subscribe(any(), any());
        doReturn(CompletableFuture.completedFuture(true)).when(connectionMock).unsubscribe(any(), any());
        doReturn(CompletableFuture.completedFuture(true)).when(connectionMock).unsubscribeAll();
        doReturn(CompletableFuture.completedFuture(true)).when(connectionMock).publish(any(), any(), anyInt(),
                anyBoolean());

        doReturn(false).when(scheduledFutureMock).isDone();
        doReturn(scheduledFutureMock).when(schedulerMock).schedule(any(Runnable.class), anyLong(), any(TimeUnit.class));

        final HomieThingHandler handler = new HomieThingHandler(thing, channelTypeProvider, stateDescriptionProvider,
                channelTypeRegistryMock, 1000, 30, 5);
        thingHandler = spy(handler);
        thingHandler.setCallback(callbackMock);
        final Device device = new Device(thing.getUID(), thingHandler, spy(new DeviceAttributes()),
                spy(new ChildMap<>()));
        thingHandler.setInternalObjects(spy(device),
                spy(new DelayedBatchProcessing<>(500, thingHandler, schedulerMock)));

        // Return the bridge handler if the thing handler asks for it
        doReturn(bridgeHandlerMock).when(thingHandler).getBridgeHandler();

        // We are by default online
        doReturn(thingStatus).when(thingHandler).getBridgeStatus();
    }

    @Test
    public void initialize() {
        assertThat(thingHandler.device.isInitialized(), is(false));
        // // A completed future is returned for a subscribe call to the attributes
        doReturn(future).when(thingHandler.device.attributes).subscribeAndReceive(any(), any(), anyString(), any(),
                anyInt());
        doReturn(future).when(thingHandler.device.attributes).unsubscribe();
        // Prevent a call to accept, that would update our thing.
        doNothing().when(thingHandler).accept(any());
        // Pretend that a device state change arrived.
        thingHandler.device.attributes.state = ReadyState.ready;

        verify(callbackMock, times(0)).statusUpdated(eq(thing), any());

        thingHandler.initialize();

        // Expect a call to the bridge status changed, the start, the propertiesChanged method
        verify(thingHandler).bridgeStatusChanged(any());
        verify(thingHandler).start(any());
        verify(thingHandler).readyStateChanged(any());
        verify(thingHandler.device.attributes).subscribeAndReceive(any(), any(),
                argThat(arg -> deviceTopic.equals(arg)), any(), anyInt());

        assertThat(thingHandler.device.isInitialized(), is(true));

        verify(callbackMock).statusUpdated(eq(thing), argThat(arg -> ThingStatus.ONLINE.equals(arg.getStatus())
                && ThingStatusDetail.NONE.equals(arg.getStatusDetail())));
    }

    @Test
    public void thingIsUnknownUntilReadyStateIsReceived() {
        doReturn(future).when(thingHandler.device.attributes).subscribeAndReceive(any(), any(), anyString(), any(),
                anyInt());
        doReturn(future).when(thingHandler.device.attributes).unsubscribe();
        doNothing().when(thingHandler).accept(any());
        thingHandler.device.attributes.state = ReadyState.ready;

        thingHandler.initialize();

        ArgumentCaptor<ThingStatusInfo> statuses = ArgumentCaptor.forClass(ThingStatusInfo.class);
        verify(callbackMock, atLeastOnce()).statusUpdated(eq(thing), statuses.capture());
        // the test does not complete the subscriptions of the nodes, which ends in a timeout afterwards
        assertThat(statuses.getAllValues().stream().map(ThingStatusInfo::getStatus).limit(2).toList(),
                is(List.of(ThingStatus.UNKNOWN, ThingStatus.ONLINE)));
    }

    @Test
    public void initializeGeneralTimeout() throws InterruptedException {
        // A non completed future is returned for a subscribe call to the attributes
        doReturn(future).when(thingHandler.device.attributes).subscribeAndReceive(any(), any(), anyString(), any(),
                anyInt());
        doReturn(future).when(thingHandler.device.attributes).unsubscribe();

        // Prevent a call to accept, that would update our thing.
        doNothing().when(thingHandler).accept(any());

        thingHandler.initialize();

        verify(callbackMock).statusUpdated(eq(thing), argThat(arg -> ThingStatus.OFFLINE.equals(arg.getStatus())
                && ThingStatusDetail.COMMUNICATION_ERROR.equals(arg.getStatusDetail())));
    }

    @Test
    public void initializeNoStateReceived() throws InterruptedException {
        // A completed future is returned for a subscribe call to the attributes
        doReturn(future).when(thingHandler.device.attributes).subscribeAndReceive(any(), any(), anyString(), any(),
                anyInt());
        doReturn(future).when(thingHandler.device.attributes).unsubscribe();

        // Prevent a call to accept, that would update our thing.
        doNothing().when(thingHandler).accept(any());

        thingHandler.initialize();
        assertThat(thingHandler.device.isInitialized(), is(true));

        verify(callbackMock).statusUpdated(eq(thing), argThat(arg -> ThingStatus.OFFLINE.equals(arg.getStatus())
                && ThingStatusDetail.GONE.equals(arg.getStatusDetail())));
    }

    @SuppressWarnings("null")
    @Test
    public void handleCommandRefresh() {
        // Create mocked homie device tree with one node and one read-only property
        Node node = thingHandler.device.createNode("node", spy(new NodeAttributes()));
        doReturn(future).when(node.attributes).subscribeAndReceive(any(), any(), anyString(), any(), anyInt());
        doReturn(future).when(node.attributes).unsubscribe();
        node.attributes.name = "testnode";

        Property property = node.createProperty("property", spy(new PropertyAttributes()));
        doReturn(future).when(property.attributes).subscribeAndReceive(any(), any(), anyString(), any(), anyInt());
        doReturn(future).when(property.attributes).unsubscribe();
        property.attributes.name = "testprop";
        property.attributes.datatype = DataTypeEnum.string_;
        property.attributes.settable = false;
        property.attributesReceived();
        node.properties.put(property.propertyID, property);
        thingHandler.device.nodes.put(node.nodeID, node);

        ThingHandlerHelper.setConnection(thingHandler, connectionMock);
        // we need to set a channel value first, undefined values ignored on REFRESH
        property.getChannelState().getCache().update(new StringType("testString"));

        thingHandler.handleCommand(property.channelUID, RefreshType.REFRESH);
        verify(callbackMock).stateUpdated(argThat(arg -> property.channelUID.equals(arg)),
                argThat(arg -> property.getChannelState().getCache().getChannelState().equals(arg)));
    }

    @SuppressWarnings("null")
    @Test
    public void handleCommandUpdate() {
        // Create mocked homie device tree with one node and one writable property
        Node node = thingHandler.device.createNode("node", spy(new NodeAttributes()));
        doReturn(future).when(node.attributes).subscribeAndReceive(any(), any(), anyString(), any(), anyInt());
        doReturn(future).when(node.attributes).unsubscribe();
        node.attributes.name = "testnode";

        Property property = node.createProperty("property", spy(new PropertyAttributes()));
        doReturn(future).when(property.attributes).subscribeAndReceive(any(), any(), anyString(), any(), anyInt());
        doReturn(future).when(property.attributes).unsubscribe();
        property.attributes.name = "testprop";
        property.attributes.datatype = DataTypeEnum.string_;
        property.attributes.settable = true;
        property.attributesReceived();
        node.properties.put(property.propertyID, property);
        thingHandler.device.nodes.put(node.nodeID, node);

        ChannelState channelState = requireNonNull(property.getChannelState());
        assertNotNull(channelState);
        ChannelStateHelper.setConnection(channelState, connectionMock);// Pretend we called start()
        ThingHandlerHelper.setConnection(thingHandler, connectionMock);

        StringType updateValue = new StringType("UPDATE");
        thingHandler.handleCommand(property.channelUID, updateValue);
        verify(connectionMock, times(1)).publish(any(), any(), anyInt(), anyBoolean());

        // Check non writable property
        property.attributes.settable = false;
        property.attributesReceived();
        // Assign old value
        property.getChannelState().getCache().update(new StringType("OLDVALUE"));
        // Try to update with new value
        updateValue = new StringType("SOMETHINGNEW");
        thingHandler.handleCommand(property.channelUID, updateValue);
        // Expect old value and no MQTT publish
        assertThat(property.getChannelState().getCache().getChannelState().toString(), is("OLDVALUE"));
        verify(connectionMock, times(1)).publish(any(), any(), anyInt(), anyBoolean());
    }

    @ParameterizedTest
    @ValueSource(booleans = { false, true })
    public void restoredNodeReceivesNewProperties(boolean addedWhileOffline) throws Exception {
        Map<String, String> retained = new HashMap<>();
        retained.put(deviceTopic + "/$homie", "4.0.0");
        retained.put(deviceTopic + "/$name", "device");
        retained.put(deviceTopic + "/$state", "ready");
        retained.put(deviceTopic + "/$nodes", "telemetry");
        retained.put(deviceTopic + "/telemetry/$name", "Telemetry");
        retained.put(deviceTopic + "/telemetry/$type", "telemetry");
        retained.put(deviceTopic + "/telemetry/$properties", addedWhileOffline ? "status,lastUpdate" : "status");
        for (String property : List.of("status", "lastUpdate")) {
            String topic = deviceTopic + "/telemetry/" + property;
            retained.put(topic + "/$name", property);
            retained.put(topic + "/$datatype", "lastUpdate".equals(property) ? "datetime" : "string");
            retained.put(topic + "/$settable", "false");
            retained.put(topic + "/$retained", "true");
            retained.put(topic + "/$unit", "none");
            retained.put(topic + "/$format", "none");
        }
        Map<String, MqttMessageSubscriber> subscribers = new HashMap<>();
        doAnswer(i -> {
            String topic = i.getArgument(0);
            MqttMessageSubscriber subscriber = i.getArgument(1);
            subscribers.put(topic, subscriber);
            String payload = retained.get(topic);
            if (payload != null) {
                subscriber.processMessage(topic, payload.getBytes(StandardCharsets.UTF_8));
            }
            return CompletableFuture.completedFuture(true);
        }).when(connectionMock).subscribe(anyString(), any());

        doReturn("String").when(channelTypeMock).getItemType();
        doReturn(ChannelKind.STATE).when(channelTypeMock).getKind();
        doReturn(channelTypeMock).when(channelTypeRegistryMock).getChannelType(any());
        ThingHandlerHelper.setConnection(thingHandler, connectionMock);
        Channel restored = ChannelBuilder.create(new ChannelUID(thing.getUID(), "telemetry", "status"), "String")
                .withType(new ChannelTypeUID(HomieBindingConstants.BINDING_ID, "string")).withLabel("Old status")
                .build();
        thingHandler.device.initialize("homie", deviceID, List.of(restored));
        thingHandler.device.subscribe(connectionMock, schedulerMock, 500).get(5, TimeUnit.SECONDS);
        thingHandler.delayedProcessing.forceProcessNow();

        String propertiesTopic = deviceTopic + "/telemetry/$properties";
        MqttMessageSubscriber subscriber = subscribers.get(propertiesTopic);
        assertNotNull(subscriber, "Restored nodes must subscribe to changes in $properties");
        assertEquals("status", thingHandler.getThing().getChannels().getFirst().getLabel());
        if (!addedWhileOffline) {
            subscriber.processMessage(propertiesTopic, "status,lastUpdate".getBytes(StandardCharsets.UTF_8));
            thingHandler.delayedProcessing.forceProcessNow();
        }

        ChannelUID newChannelUID = new ChannelUID(thing.getUID(), "telemetry", "lastUpdate");
        Channel newChannel = thingHandler.getThing().getChannel(newChannelUID);
        assertNotNull(newChannel);
        assertEquals(new ChannelTypeUID(HomieBindingConstants.BINDING_ID, "datetime"), newChannel.getChannelTypeUID());
        assertEquals(2, thingHandler.getThing().getChannels().size());
        verify(connectionMock).subscribe(eq(deviceTopic + "/telemetry/lastUpdate"), any());
        verify(connectionMock, times(1)).subscribe(eq(propertiesTopic), any());
        verify(connectionMock, times(1)).subscribe(eq(deviceTopic + "/telemetry/status/$name"), any());

        thingHandler.device.stop().get(5, TimeUnit.SECONDS);
        verify(connectionMock).unsubscribe(eq(propertiesTopic), any());
        verify(connectionMock).unsubscribe(eq(deviceTopic + "/telemetry/status/$name"), any());
        retained.put(propertiesTopic, "status");
        thingHandler.device.subscribe(connectionMock, schedulerMock, 500).get(5, TimeUnit.SECONDS);
        thingHandler.delayedProcessing.forceProcessNow();
        assertEquals(1, thingHandler.getThing().getChannels().size());
        verify(connectionMock, times(1)).subscribe(eq(deviceTopic + "/telemetry/lastUpdate/$name"), any());
        verify(connectionMock, times(2)).subscribe(eq(propertiesTopic), any());
        verify(connectionMock, times(2)).subscribe(eq(deviceTopic + "/telemetry/status/$name"), any());
        thingHandler.device.stop().get(5, TimeUnit.SECONDS);
    }

    @ParameterizedTest
    @ValueSource(strings = { "none", "device", "node" })
    public void reinitializeUnsubscribesOldChannel(String delayedUnsubscribe) throws Exception {
        thingHandler.device.initialize("homie", deviceID, List.of());
        Node node = thingHandler.device.createNode("node", spy(new NodeAttributes()));
        doReturn(future).when(node.attributes).unsubscribe();
        Property property = node.createProperty("property", spy(new PropertyAttributes()));
        doReturn(future).when(property.attributes).unsubscribe();
        property.attributes.name = "Property";
        property.attributes.datatype = DataTypeEnum.string_;
        property.attributesReceived();
        ChannelState channelState = property.getChannelState();
        assertNotNull(channelState);
        ChannelStateHelper.setConnection(channelState, connectionMock);
        node.properties.put(property.propertyID, property);
        thingHandler.device.nodes.put(node.nodeID, node);

        CompletableFuture<@Nullable Void> unsubscribe = new CompletableFuture<>();
        doReturn("device".equals(delayedUnsubscribe) ? unsubscribe : future).when(thingHandler.device.attributes)
                .unsubscribe();
        doReturn("node".equals(delayedUnsubscribe) ? unsubscribe : future).when(node.attributes).unsubscribe();
        CompletableFuture<@Nullable Void> stopped = thingHandler.device.stop();
        assertEquals("none".equals(delayedUnsubscribe), stopped.isDone());
        // Handler initialization rebuilds the device tree while asynchronous shutdown may still be pending.
        thingHandler.device.initialize("homie", deviceID, List.of());
        node.properties.clear();
        unsubscribe.complete(null);
        stopped.get(5, TimeUnit.SECONDS);

        verify(connectionMock).unsubscribe(eq(deviceTopic + "/node/property"), same(channelState));
    }

    @Test
    public void startupReconcilesMetadataAfterAnEarlyBatchWasProcessed() throws Exception {
        thingHandler.device.initialize("homie", deviceID, List.of());
        CompletableFuture<@Nullable Void> subscribed = new CompletableFuture<>();
        AtomicBoolean ready = new AtomicBoolean();
        doAnswer(invocation -> ready.get()).when(thingHandler.device).isInitialized();
        doReturn(subscribed).when(thingHandler.device).subscribe(any(), any(), anyInt());
        doReturn("String").when(channelTypeMock).getItemType();
        doReturn(ChannelKind.STATE).when(channelTypeMock).getKind();
        doReturn(channelTypeMock).when(channelTypeRegistryMock).getChannelType(any());
        Node node = thingHandler.device.createNode("node");
        node.attributes.name = "Node";
        Property property = spy(node.createProperty("new-property"));
        property.attributes.name = "New property";
        property.attributes.datatype = DataTypeEnum.string_;
        property.attributesReceived();
        doReturn(CompletableFuture.completedFuture(null)).when(property).startChannel(any(), any(), anyInt());
        node.properties.put("new-property", property);
        thingHandler.device.nodes.put("node", node);
        CompletableFuture<@Nullable Void> start = thingHandler.start(connectionMock);
        thingHandler.delayedProcessing.forceProcessNow();
        assertTrue(thingHandler.getThing().getChannels().isEmpty());
        ready.set(true);
        subscribed.complete(null);
        start.get(5, TimeUnit.SECONDS);
        assertNotNull(thingHandler.getThing().getChannel(property.channelUID));
    }

    public Object createSubscriberAnswer(InvocationOnMock invocation) {
        final AbstractMqttAttributeClass attributes = (AbstractMqttAttributeClass) invocation.getMock();
        final ScheduledExecutorService scheduler = (ScheduledExecutorService) invocation.getArguments()[0];
        final Field field = (Field) invocation.getArguments()[1];
        final String topic = (String) invocation.getArguments()[2];
        final boolean mandatory = (boolean) invocation.getArguments()[3];
        final SubscribeFieldToMQTTtopic s = spy(
                new SubscribeFieldToMQTTtopic(scheduler, field, attributes, topic, mandatory));
        doReturn(CompletableFuture.completedFuture(true)).when(s).subscribeAndReceive(any(), anyInt());
        return s;
    }

    public Property createSpyProperty(String propertyID, Node node) {
        // Create a property with the same ID and insert it instead
        Property property = spy(node.createProperty(propertyID, spy(new PropertyAttributes())));
        doAnswer(this::createSubscriberAnswer).when(property.attributes).createSubscriber(any(), any(), any(),
                anyBoolean());
        property.attributes.name = "testprop";
        property.attributes.datatype = DataTypeEnum.string_;

        return property;
    }

    public Node createSpyNode(String propertyID, Device device) {
        // Create the node
        Node node = spy(device.createNode("node", spy(new NodeAttributes())));
        doReturn(future).when(node.attributes).subscribeAndReceive(any(), any(), anyString(), any(), anyInt());
        doReturn(future).when(node.attributes).unsubscribe();
        node.attributes.name = "testnode";
        node.attributes.properties = new String[] { "property" };
        doAnswer(this::createSubscriberAnswer).when(node.attributes).createSubscriber(any(), any(), any(),
                anyBoolean());

        // Intercept creating a property in the next call and inject a spy'ed property.
        doAnswer(i -> createSpyProperty("property", node)).when(node).createProperty(any());

        return node;
    }

    @Test
    public void propertiesChanged() throws InterruptedException, ExecutionException {
        thingHandler.device.initialize("homie", "device", new ArrayList<>());
        ThingHandlerHelper.setConnection(thingHandler, connectionMock);

        doReturn("String").when(channelTypeMock).getItemType();
        doReturn(ChannelKind.STATE).when(channelTypeMock).getKind();
        doReturn(channelTypeMock).when(channelTypeRegistryMock).getChannelType(any());

        // Create mocked homie device tree with one node and one property
        doAnswer(this::createSubscriberAnswer).when(thingHandler.device.attributes).createSubscriber(any(), any(),
                any(), anyBoolean());

        thingHandler.device.attributes.state = ReadyState.ready;
        thingHandler.device.attributes.name = "device";
        thingHandler.device.attributes.homie = "3.0";
        thingHandler.device.attributes.nodes = new String[] { "node" };

        // Intercept creating a node in initialize()->start() and inject a spy'ed node.
        doAnswer(i -> createSpyNode("node", thingHandler.device)).when(thingHandler.device).createNode(any());

        verify(thingHandler, times(0)).nodeAddedOrChanged(any());
        verify(thingHandler, times(0)).propertyAddedOrChanged(any());

        thingHandler.initialize();

        assertThat(thingHandler.device.isInitialized(), is(true));

        verify(thingHandler).propertyAddedOrChanged(any());
        verify(thingHandler).nodeAddedOrChanged(any());

        verify(thingHandler.device).subscribe(any(), any(), anyInt());

        assertNotNull(thingHandler.device.nodes.get("node").properties.get("property"));

        assertTrue(thingHandler.delayedProcessing.isArmed());

        // Simulate waiting for the delayed processor
        thingHandler.delayedProcessing.forceProcessNow();

        // Called for the updated property + for the new channels
        verify(callbackMock, atLeast(2)).thingUpdated(any());

        final List<Channel> channels = thingHandler.getThing().getChannels();
        assertThat(channels.size(), is(1));
        assertThat(channels.get(0).getLabel(), is("testprop"));
        assertThat(channels.get(0).getKind(), is(ChannelKind.STATE));

        final Map<String, String> properties = thingHandler.getThing().getProperties();
        assertThat(properties.get(HomieBindingConstants.HOMIE_PROPERTY_VERSION), is("3.0"));
        assertThat(properties.size(), is(1));
    }
}
