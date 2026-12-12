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
package org.openhab.binding.nadavr.internal.handler;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.empty;
import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.is;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.openhab.binding.nadavr.internal.NadAvrBindingConstants.*;

import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.openhab.binding.nadavr.internal.connector.FakeNadConnector;
import org.openhab.binding.nadavr.internal.connector.NadConnector;
import org.openhab.binding.nadavr.internal.nadcp.NadMessage;
import org.openhab.binding.nadavr.internal.state.NadAvrStateDescriptionProvider;
import org.openhab.core.config.core.Configuration;
import org.openhab.core.library.types.DecimalType;
import org.openhab.core.library.types.OnOffType;
import org.openhab.core.library.types.StringType;
import org.openhab.core.thing.Channel;
import org.openhab.core.thing.ChannelGroupUID;
import org.openhab.core.thing.ChannelUID;
import org.openhab.core.thing.Thing;
import org.openhab.core.thing.ThingStatus;
import org.openhab.core.thing.ThingStatusDetail;
import org.openhab.core.thing.ThingStatusInfo;
import org.openhab.core.thing.ThingTypeUID;
import org.openhab.core.thing.binding.ThingHandlerCallback;
import org.openhab.core.thing.binding.builder.ChannelBuilder;
import org.openhab.core.thing.binding.builder.ThingBuilder;
import org.openhab.core.types.State;
import org.openhab.core.types.StateOption;
import org.openhab.core.types.UnDefType;

/**
 * Tests {@link NadAvrHandler} with a {@link FakeNadConnector} in place of the network connection.
 *
 * @author Dave J Schoepel - Initial contribution
 */
@NonNullByDefault
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class NadAvrHandlerTest {

    private static final long WAIT_MS = 5000;

    private @Mock @NonNullByDefault({}) ThingHandlerCallback callback;
    private @Mock @NonNullByDefault({}) NadAvrStateDescriptionProvider stateDescriptionProvider;

    private final FakeNadConnector connector = new FakeNadConnector();
    private @Nullable NadAvrHandler handler;

    @AfterEach
    void disposeHandler() {
        NadAvrHandler handler = this.handler;
        if (handler != null) {
            handler.dispose();
        }
    }

    private static Thing thing(String thingTypeId, int zoneCount, boolean tuner, Channel... channels) {
        Configuration configuration = new Configuration(
                Map.of("ipAddress", "192.0.2.1", "zoneCount", zoneCount, "enableTunerSupport", tuner));
        return ThingBuilder.create(new ThingTypeUID("nadavr", thingTypeId), "test").withConfiguration(configuration)
                .withChannels(channels).build();
    }

    private static Channel channel(Thing thing, String id) {
        return ChannelBuilder.create(new ChannelUID(thing.getUID(), id), "Switch").build();
    }

    private NadAvrHandler start(Thing thing) {
        return start(thing, connector);
    }

    private NadAvrHandler start(Thing thing, NadConnector connector) {
        NadAvrHandler handler = new NadAvrHandler(thing, stateDescriptionProvider) {
            @Override
            protected NadConnector createConnector() {
                return connector;
            }
        };
        when(callback.isChannelLinked(any())).thenReturn(true);
        handler.setCallback(callback);
        this.handler = handler;
        handler.initialize();
        return handler;
    }

    private static void waitFor(BooleanSupplier condition) throws InterruptedException {
        long end = System.currentTimeMillis() + WAIT_MS;
        while (!condition.getAsBoolean()) {
            if (System.currentTimeMillis() > end) {
                throw new AssertionError("Condition not met within " + WAIT_MS + " ms");
            }
            TimeUnit.MILLISECONDS.sleep(20);
        }
    }

    private void verifyStatus(ThingStatus status, @Nullable ThingStatusDetail detail, @Nullable String description) {
        verify(callback, timeout(WAIT_MS).atLeastOnce()).statusUpdated(any(Thing.class),
                argThat((ThingStatusInfo info) -> info.getStatus() == status
                        && (detail == null || info.getStatusDetail() == detail)
                        && (description == null || String.valueOf(info.getDescription()).startsWith(description))));
    }

    private void verifyState(Thing thing, String channelId, State state) {
        verify(callback, timeout(WAIT_MS)).stateUpdated(new ChannelUID(thing.getUID(), channelId), state);
    }

    private static NadMessage message(String prefix, String variable, String value) {
        return new NadMessage.MessageBuilder().prefix(prefix).variable(variable).operator("=").value(value).build();
    }

    private void connectAs(String model) throws InterruptedException {
        waitFor(() -> connector.sent().contains("Main.Model?"));
        connector.reply("Main.Model=" + model);
    }

    @Test
    void onlyTheModelIsQueriedBeforeTheDeviceAnswers() throws InterruptedException {
        Thing thing = thing("c427", 1, false);
        NadAvrHandler handler = start(thing);
        waitFor(() -> connector.sent().contains("Main.Model?"));

        handler.handleCommand(new ChannelUID(thing.getUID(), "zone1#power"), OnOffType.ON);

        assertThat(connector.sent(), contains("Main.Model?"));
    }

    @Test
    void expectedModelGetsOnlineAndRefreshed() throws InterruptedException {
        Thing thing = thing("c427", 1, false);
        NadAvrHandler handler = start(thing);

        connectAs("C427");

        verifyStatus(ThingStatus.ONLINE, null, null);
        waitFor(() -> connector.sent().contains("Main.Power?"));
        handler.handleCommand(new ChannelUID(thing.getUID(), "zone1#power"), OnOffType.ON);
        assertThat(connector.sent(), hasItem("Main.Power=On"));
    }

    @Test
    void otherModelIsNeverSentAnythingElse() throws InterruptedException {
        Thing thing = thing("c427", 1, false);
        NadAvrHandler handler = start(thing);

        connectAs("T778");

        verifyStatus(ThingStatus.OFFLINE, ThingStatusDetail.CONFIGURATION_ERROR,
                "@text/offline.conf-error-wrong-model");
        handler.handleCommand(new ChannelUID(thing.getUID(), "zone1#power"), OnOffType.ON);
        // Longer than a connection check: the connection must not be opened again
        TimeUnit.SECONDS.sleep(6);
        assertThat(connector.sent(), contains("Main.Model?"));
        assertThat(connector.opens(), is(1));
        assertThat(connector.isConnected(), is(false));
    }

    @Test
    void genericThingTypeAcceptsAnyModel() throws InterruptedException {
        start(thing("avr", 1, false));

        connectAs("T758");

        verifyStatus(ThingStatus.ONLINE, null, null);
    }

    @Test
    void nothingIsSentAfterDispose() throws InterruptedException {
        NadAvrHandler handler = start(thing("c427", 1, true));
        connectAs("C427");
        verifyStatus(ThingStatus.ONLINE, null, null);
        connector.reply("Main.Power=On");
        connector.reply("Tuner.Band=FM");

        handler.dispose();
        this.handler = null;
        int sentAtDispose = connector.sent().size();
        // Longer than the tuner poll and the connection check
        TimeUnit.SECONDS.sleep(6);

        assertThat(connector.sent().size(), is(sentAtDispose));
        assertThat(connector.opens(), is(1));
        assertThat(connector.isConnected(), is(false));
        verify(stateDescriptionProvider).removeOptions(any());
    }

    @Test
    void messagesArrivingDuringDisposeAreIgnored() throws InterruptedException {
        Thing thing = thing("c427", 1, true);
        NadAvrHandler handler = start(thing);
        handler.dispose();
        this.handler = null;
        clearInvocations(callback);
        int sentAtDispose = connector.sent().size();

        // Messages the reader thread was still dispatching while the connection closed
        handler.receivedMessage(message("Main", "Model", "C427"));
        handler.receivedMessage(message("Main", "Power", "On"));
        TimeUnit.SECONDS.sleep(4);

        verify(callback, never()).statusUpdated(any(), any());
        verify(callback, never()).stateUpdated(any(), any());
        assertThat(connector.sent().size(), is(sentAtDispose));
    }

    @Test
    void connectionOpenedDuringDisposeIsClosed() throws InterruptedException {
        CountDownLatch opening = new CountDownLatch(1);
        CountDownLatch disposed = new CountDownLatch(1);
        // Like a socket connect, the open finishes even though dispose() interrupts it
        FakeNadConnector slowConnector = new FakeNadConnector() {
            @Override
            public void open() {
                opening.countDown();
                try {
                    disposed.await(WAIT_MS, TimeUnit.MILLISECONDS);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
                super.open();
            }
        };
        NadAvrHandler handler = start(thing("c427", 1, false), slowConnector);
        assertThat(opening.await(WAIT_MS, TimeUnit.MILLISECONDS), is(true));

        handler.dispose();
        this.handler = null;
        disposed.countDown();
        waitFor(() -> slowConnector.opens() == 1);
        // Longer than a connection check
        TimeUnit.SECONDS.sleep(6);

        assertThat(slowConnector.isConnected(), is(false));
        assertThat(slowConnector.sent(), is(empty()));
        assertThat(slowConnector.opens(), is(1));
    }

    @Test
    void sourceStateIsTheInputNumberOfItsOption() throws InterruptedException {
        Thing thing = thing("t778", 2, false);
        start(thing);
        connectAs("T778");
        verifyStatus(ThingStatus.ONLINE, null, null);

        connector.reply("Source3.Name=Radio");
        connector.reply("Main.Source=3");
        connector.reply("Zone2.Source=11");

        verifyState(thing, CHANNEL_MAIN_SOURCE, new StringType("3"));
        // The T 778 has 9 inputs, so Local is input 10, in the state and in the options
        verifyState(thing, CHANNEL_ZONE2_SOURCE, new StringType("10"));
        verify(stateDescriptionProvider, timeout(WAIT_MS)).setStateOptions(
                eq(new ChannelUID(thing.getUID(), CHANNEL_ZONE2_SOURCE)),
                argThat((List<StateOption> options) -> options.stream()
                        .anyMatch(o -> "10".equals(o.getValue()) && LOCAL.equals(o.getLabel()))
                        && options.stream().anyMatch(o -> "3".equals(o.getValue()) && "Radio".equals(o.getLabel()))));
    }

    @Test
    void xmChannelTakesNumbersAndText() throws InterruptedException {
        Thing thing = thing("t787", 1, true);
        NadAvrHandler handler = start(thing);
        connectAs("T787");
        verifyStatus(ThingStatus.ONLINE, null, null);

        handler.handleCommand(new ChannelUID(thing.getUID(), CHANNEL_TUNER_XM_CHANNEL), new StringType("23"));
        handler.handleCommand(new ChannelUID(thing.getUID(), CHANNEL_TUNER_XM_CHANNEL), new DecimalType(24));
        connector.reply("Tuner.XM.Channel=24");

        assertThat(connector.sent(), hasItem("Tuner.XM.Channel=23"));
        assertThat(connector.sent(), hasItem("Tuner.XM.Channel=24"));
        verifyState(thing, CHANNEL_TUNER_XM_CHANNEL, new DecimalType(24));
        connector.reply("Tuner.XM.Channel=None");
        verifyState(thing, CHANNEL_TUNER_XM_CHANNEL, UnDefType.UNDEF);
    }

    @Test
    void presetDetailIsUndefWithoutPresetFile() throws InterruptedException {
        Thing thing = thing("c427", 1, true);
        start(thing);
        connectAs("C427");
        verifyStatus(ThingStatus.ONLINE, null, null);

        connector.reply("Tuner.Preset=5");

        verifyState(thing, "tuner#preset", new StringType("5"));
        // Without a preset file there is no detail: the state stays undefined instead of showing a marker text
        verify(callback, never()).stateUpdated(eq(new ChannelUID(thing.getUID(), CHANNEL_TUNER_PRESET_DETAIL)),
                any(StringType.class));
    }

    @Test
    void lostConnectionGetsOffline() throws InterruptedException {
        start(thing("c427", 1, false));
        connectAs("C427");
        verifyStatus(ThingStatus.ONLINE, null, null);

        connector.handleIncomingMessage(NadConnector.READ_ERROR);

        verifyStatus(ThingStatus.OFFLINE, ThingStatusDetail.COMMUNICATION_ERROR,
                "@text/offline.comm-error-connection-lost");
        assertThat(connector.isConnected(), is(false));
    }

    @Test
    void zonesAboveTheZoneCountAreRemoved() {
        Thing thing = thing("t778", 1, false);
        thing = ThingBuilder.create(thing.getThingTypeUID(), thing.getUID()).withConfiguration(thing.getConfiguration())
                .withChannels(channel(thing, "zone1#power"), channel(thing, "zone2#power")).build();

        start(thing);

        verify(callback).thingUpdated(argThat(updated -> updated.getChannels().size() == 1
                && updated.getChannel("zone2#power") == null && updated.getChannel("zone1#power") != null));
    }

    @Test
    void zonesUpToTheZoneCountAreAddedAgain() {
        Thing thing = thing("t778", 2, false);
        thing = ThingBuilder.create(thing.getThingTypeUID(), thing.getUID()).withConfiguration(thing.getConfiguration())
                .withChannels(channel(thing, "zone1#power")).build();
        ChannelUID zone2Power = new ChannelUID(thing.getUID(), "zone2#power");
        when(callback.createChannelBuilders(new ChannelGroupUID(thing.getUID(), "zone2"), ZONE_GROUP_TYPE))
                .thenReturn(List.of(ChannelBuilder.create(zone2Power, "Switch")));

        start(thing);

        verify(callback).thingUpdated(argThat(updated -> updated.getChannel(zone2Power) != null));
    }
}
