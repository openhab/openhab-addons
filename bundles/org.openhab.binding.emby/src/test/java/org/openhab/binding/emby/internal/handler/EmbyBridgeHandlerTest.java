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
package org.openhab.binding.emby.internal.handler;

import static java.util.Objects.requireNonNull;
import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.is;
import static org.hamcrest.Matchers.not;
import static org.hamcrest.Matchers.nullValue;
import static org.openhab.binding.emby.internal.EmbyBindingConstants.THING_TYPE_EMBY_CONTROLLER;

import java.util.Locale;
import java.util.Map;

import org.eclipse.jdt.annotation.Nullable;
import org.eclipse.jetty.client.HttpClient;
import org.eclipse.jetty.websocket.client.WebSocketClient;
import org.junit.jupiter.api.Test;
import org.openhab.binding.emby.internal.EmbyBridgeConfiguration;
import org.openhab.binding.emby.internal.protocol.EmbyConnection;
import org.openhab.binding.emby.internal.protocol.EmbyHTTPUtils;
import org.openhab.core.config.core.ConfigDescription;
import org.openhab.core.config.core.Configuration;
import org.openhab.core.i18n.TranslationProvider;
import org.openhab.core.thing.Bridge;
import org.openhab.core.thing.Channel;
import org.openhab.core.thing.ChannelGroupUID;
import org.openhab.core.thing.ChannelUID;
import org.openhab.core.thing.Thing;
import org.openhab.core.thing.ThingStatus;
import org.openhab.core.thing.ThingStatusInfo;
import org.openhab.core.thing.ThingTypeUID;
import org.openhab.core.thing.ThingUID;
import org.openhab.core.thing.binding.ThingHandlerCallback;
import org.openhab.core.thing.binding.builder.BridgeBuilder;
import org.openhab.core.thing.binding.builder.ChannelBuilder;
import org.openhab.core.thing.type.ChannelGroupTypeUID;
import org.openhab.core.thing.type.ChannelTypeUID;
import org.openhab.core.types.Command;
import org.openhab.core.types.State;
import org.openhab.core.types.TimeSeries;
import org.osgi.framework.Bundle;

/**
 * @author Zachary Christiansen - Initial contribution
 */
public class EmbyBridgeHandlerTest {

    @Test
    public void disposeWhileInitializationIsQueuedDoesNotLeaveAConnection() throws Exception {
        Bridge bridge = BridgeBuilder.create(THING_TYPE_EMBY_CONTROLLER, "test")
                .withConfiguration(new Configuration(
                        Map.of("api", "secret-key", "ipAddress", "127.0.0.1", "port", 8096, "refreshInterval", 10000)))
                .build();
        EmbyBridgeHandler handler = new EmbyBridgeHandler(bridge, new WebSocketClient(), new HttpClient(),
                silentI18n());
        handler.setCallback(new NoopCallback());

        handler.initialize();
        handler.dispose();
        Thread.sleep(250);

        assertThat(handler.connectionForTesting(), is(nullValue()));
        assertThat(handler.connectionCheckerForTesting(), is(nullValue()));
    }

    @Test
    public void supersededInitializerDoesNotPublishStaleRestSettings() throws Exception {
        Bridge bridge = BridgeBuilder.create(THING_TYPE_EMBY_CONTROLLER, "test").withConfiguration(new Configuration(
                Map.of("api", "secret-key", "ipAddress", "192.168.1.50", "port", 8096, "refreshInterval", 10000)))
                .build();
        EmbyBridgeHandler handler = new EmbyBridgeHandler(bridge, new WebSocketClient(), new HttpClient(),
                silentI18n());
        handler.setCallback(new NoopCallback());

        handler.initialize();

        EmbyBridgeConfiguration published = new EmbyBridgeConfiguration();
        published.api = "secret-key";
        published.ipAddress = "192.168.1.50";
        EmbyHTTPUtils publishedHttp = new EmbyHTTPUtils(new HttpClient(), 30, "secret-key", "192.168.1.50", 8096,
                false);
        EmbyConnection publishedConn = new EmbyConnection(handler, new WebSocketClient());
        assertThat(handler.installConnection(1, publishedConn, published, publishedHttp), is(true));

        handler.initialize();

        EmbyBridgeConfiguration stale = new EmbyBridgeConfiguration();
        stale.api = "old-key";
        stale.ipAddress = "10.0.0.1";
        EmbyHTTPUtils staleHttp = new EmbyHTTPUtils(new HttpClient(), 30, "old-key", "10.0.0.1", 8096, false);
        EmbyConnection staleConn = new EmbyConnection(handler, new WebSocketClient());
        assertThat(handler.installConnection(1, staleConn, stale, staleHttp), is(false));

        EmbyBridgeConfiguration cfg = requireNonNull(handler.configForTesting());
        EmbyHTTPUtils http = requireNonNull(handler.httpUtilsForTesting());
        assertThat(cfg.ipAddress, is("192.168.1.50"));
        assertThat(http, is(not(staleHttp)));
        handler.dispose();
        publishedConn.dispose();
        staleConn.dispose();
    }

    @Test
    public void checkerOfflineSerializesWithReconnectOnline() throws Exception {
        Bridge bridge = BridgeBuilder.create(THING_TYPE_EMBY_CONTROLLER, "test")
                .withConfiguration(new Configuration(
                        Map.of("api", "secret-key", "ipAddress", "127.0.0.1", "port", 8096, "refreshInterval", 10000)))
                .build();
        EmbyBridgeHandler handler = new EmbyBridgeHandler(bridge, new WebSocketClient(), new HttpClient(),
                silentI18n());
        NoopCallback callback = new NoopCallback();
        handler.setCallback(callback);

        handler.initialize();
        EmbyBridgeConfiguration cfg = new EmbyBridgeConfiguration();
        cfg.api = "secret-key";
        cfg.ipAddress = "127.0.0.1";
        EmbyHTTPUtils http = new EmbyHTTPUtils(new HttpClient(), 30, "secret-key", "127.0.0.1", 8096, false);
        EmbyConnection conn = new EmbyConnection(handler, new WebSocketClient());
        assertThat(handler.installConnection(1, conn, cfg, http), is(true));

        handler.updateConnectionState(true);
        assertThat(callback.lastStatus, is(ThingStatus.ONLINE));
        handler.recoverDisconnectedConnection(1, conn);
        assertThat(callback.lastStatus, is(ThingStatus.OFFLINE));
        handler.dispose();
        conn.dispose();
    }

    @Test
    public void checkerDoesNotMarkOfflineForASupersededConnection() throws Exception {
        Bridge bridge = BridgeBuilder.create(THING_TYPE_EMBY_CONTROLLER, "test")
                .withConfiguration(new Configuration(
                        Map.of("api", "secret-key", "ipAddress", "127.0.0.1", "port", 8096, "refreshInterval", 10000)))
                .build();
        EmbyBridgeHandler handler = new EmbyBridgeHandler(bridge, new WebSocketClient(), new HttpClient(),
                silentI18n());
        NoopCallback callback = new NoopCallback();
        handler.setCallback(callback);

        handler.initialize();
        EmbyBridgeConfiguration cfg = new EmbyBridgeConfiguration();
        cfg.api = "secret-key";
        cfg.ipAddress = "127.0.0.1";
        EmbyHTTPUtils http = new EmbyHTTPUtils(new HttpClient(), 30, "secret-key", "127.0.0.1", 8096, false);
        EmbyConnection conn = new EmbyConnection(handler, new WebSocketClient());
        assertThat(handler.installConnection(1, conn, cfg, http), is(true));

        handler.recoverDisconnectedConnection(1, conn);
        assertThat(callback.lastStatus, is(ThingStatus.OFFLINE));

        handler.initialize();
        assertThat(callback.lastStatus, is(ThingStatus.UNKNOWN));
        handler.recoverDisconnectedConnection(1, conn);
        assertThat(callback.lastStatus, is(ThingStatus.UNKNOWN));
        handler.dispose();
        conn.dispose();
    }

    private static TranslationProvider silentI18n() {
        return new TranslationProvider() {
            @Override
            public @Nullable String getText(@Nullable Bundle bundle, @Nullable String key, @Nullable String defaultText,
                    @Nullable Locale locale) {
                return defaultText;
            }

            @Override
            public @Nullable String getText(@Nullable Bundle bundle, @Nullable String key, @Nullable String defaultText,
                    @Nullable Locale locale, @Nullable Object @Nullable... arguments) {
                return defaultText;
            }
        };
    }

    private static final class NoopCallback implements ThingHandlerCallback {
        volatile @Nullable ThingStatus lastStatus;

        @Override
        public void stateUpdated(ChannelUID channelUID, State state) {
        }

        @Override
        public void postCommand(ChannelUID channelUID, Command command) {
        }

        @Override
        public void sendTimeSeries(ChannelUID channelUID, TimeSeries timeSeries) {
        }

        @Override
        public void statusUpdated(Thing thing, ThingStatusInfo thingStatus) {
            lastStatus = thingStatus.getStatus();
        }

        @Override
        public void thingUpdated(Thing thing) {
        }

        @Override
        public void validateConfigurationParameters(Thing thing, Map<String, Object> configurationParameters) {
        }

        @Override
        public void validateConfigurationParameters(Channel channel, Map<String, Object> configurationParameters) {
        }

        @Override
        public @Nullable ConfigDescription getConfigDescription(ChannelTypeUID channelTypeUID) {
            return null;
        }

        @Override
        public @Nullable ConfigDescription getConfigDescription(ThingTypeUID thingTypeUID) {
            return null;
        }

        @Override
        public void configurationUpdated(Thing thing) {
        }

        @Override
        public void migrateThingType(Thing thing, ThingTypeUID thingTypeUID, Configuration configuration) {
        }

        @Override
        public void channelTriggered(Thing thing, ChannelUID channelUID, String event) {
        }

        @Override
        public ChannelBuilder createChannelBuilder(ChannelUID channelUID, ChannelTypeUID channelTypeUID) {
            throw new UnsupportedOperationException();
        }

        @Override
        public ChannelBuilder editChannel(Thing thing, ChannelUID channelUID) {
            throw new UnsupportedOperationException();
        }

        @Override
        public java.util.List<ChannelBuilder> createChannelBuilders(ChannelGroupUID channelGroupUID,
                ChannelGroupTypeUID channelGroupTypeUID) {
            throw new UnsupportedOperationException();
        }

        @Override
        public boolean isChannelLinked(ChannelUID channelUID) {
            return false;
        }

        @Override
        public @Nullable Bridge getBridge(ThingUID bridgeUID) {
            return null;
        }
    }
}
