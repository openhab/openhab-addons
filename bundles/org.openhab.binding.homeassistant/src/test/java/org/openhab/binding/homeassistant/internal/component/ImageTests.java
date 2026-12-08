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
package org.openhab.binding.homeassistant.internal.component;

import static org.hamcrest.CoreMatchers.is;
import static org.hamcrest.MatcherAssert.assertThat;
import static org.mockito.Mockito.*;

import java.net.URI;
import java.util.Base64;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.FutureTask;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jetty.client.ContentResponse;
import org.eclipse.jetty.client.HttpClient;
import org.eclipse.jetty.client.Request;
import org.junit.jupiter.api.Test;
import org.openhab.binding.homeassistant.internal.HaID;
import org.openhab.binding.homeassistant.internal.HomeAssistantChannelLinkageChecker;
import org.openhab.binding.mqtt.generic.AvailabilityTracker;
import org.openhab.binding.mqtt.generic.ChannelStateUpdateListener;
import org.openhab.binding.mqtt.generic.values.ImageValue;
import org.openhab.binding.mqtt.generic.values.TextValue;
import org.openhab.core.io.net.http.HttpClientFactory;
import org.openhab.core.io.net.http.HttpUtil;
import org.openhab.core.library.types.RawType;
import org.openhab.core.library.types.StringType;
import org.openhab.core.thing.ThingUID;
import org.openhab.core.types.UnDefType;

import com.google.gson.Gson;

/**
 * Tests for {@link Image}.
 *
 * @author Cody Cutrer - Initial contribution
 */
@NonNullByDefault
class ImageTests extends AbstractComponentTests {
    private static final String CONFIG_TOPIC = "image/car";
    private static final String STATE_TOPIC = "car/picture";

    @Test
    void rawPayloadUsesDefaultContentType() {
        var component = discoverComponent(configTopicToMqtt(CONFIG_TOPIC), """
                {"image_topic":"car/picture"}
                """);

        assertChannel(component, Image.IMAGE_CHANNEL_ID, STATE_TOPIC, "", "MQTT Image", ImageValue.class);
        linkAllChannels(component);
        byte[] image = getResourceAsByteArray("component/image.png");
        assertThat(publishMessage(STATE_TOPIC, image), is(true));
        assertState(component, Image.IMAGE_CHANNEL_ID, new RawType(image, "image/jpeg"));
    }

    @Test
    void base64PayloadUsesConfiguredContentType() {
        var component = discoverComponent(configTopicToMqtt(CONFIG_TOPIC), """
                {"img_t":"car/picture","img_e":"b64","content_type":"image/png"}
                """);

        linkAllChannels(component);
        assertThat(publishMessage(STATE_TOPIC, "A"), is(true));
        assertState(component, Image.IMAGE_CHANNEL_ID, UnDefType.UNDEF);

        byte[] image = getResourceAsByteArray("component/image.png");
        assertThat(publishMessage(STATE_TOPIC, Base64.getMimeEncoder().encode(image)), is(true));
        assertState(component, Image.IMAGE_CHANNEL_ID, new RawType(image, "image/png"));
    }

    @Test
    void repeatedUrlSharesPendingDownloadAndPublicationFinishesBeforeStop() throws Exception {
        var component = discoverComponent(configTopicToMqtt(CONFIG_TOPIC), """
                {"url_t":"car/picture","url_tpl":"{{ value_json.url }}"}
                """);

        assertChannel(component, Image.URL_CHANNEL_ID, STATE_TOPIC, "", "Image URL", TextValue.class);
        assertChannel(component, Image.IMAGE_CHANNEL_ID, STATE_TOPIC, "", "Image", ImageValue.class);
        assertThat(Objects.requireNonNull(component.getChannel(Image.URL_CHANNEL_ID).getChannel().getChannelTypeUID())
                .getId(), is("string-advanced"));

        String url = "https://example.org/café.png";
        byte[] image = getResourceAsByteArray("component/image.png");
        HttpClientFactory factory = mock(HttpClientFactory.class);
        HttpClient client = mock(HttpClient.class);
        Request request = mock(Request.class, RETURNS_SELF);
        ContentResponse response = mock(ContentResponse.class);
        var downloading = new CountDownLatch(1);
        var allowResponse = new CountDownLatch(1);
        when(factory.getCommonHttpClient()).thenReturn(client);
        when(client.newRequest(URI.create(url))).thenReturn(request);
        when(request.send()).thenAnswer(invocation -> {
            downloading.countDown();
            assertThat(allowResponse.await(15, TimeUnit.SECONDS), is(true));
            return response;
        });
        when(response.getStatus()).thenReturn(200);
        when(response.getContent()).thenReturn(image);
        when(response.getMediaType()).thenReturn("image/png");

        var httpUtil = new TestHttpUtil();
        var publishing = new CountDownLatch(1);
        var allowPublication = new CountDownLatch(1);
        httpUtil.setFactory(factory);
        try {
            linkAllChannels(component);
            var state = Objects.requireNonNull(component.getChannel(Image.IMAGE_CHANNEL_ID)).getState();
            var expectedImage = new RawType(image, "image/png");
            var listener = mock(ChannelStateUpdateListener.class);
            doAnswer(invocation -> {
                publishing.countDown();
                assertThat(allowPublication.await(15, TimeUnit.SECONDS), is(true));
                return null;
            }).when(listener).updateChannelState(state.channelUID(), expectedImage);
            state.setChannelStateUpdateListener(listener);

            String payload = """
                    {"url":"%s"}
                    """.formatted(url);
            assertThat(publishMessage(STATE_TOPIC, payload), is(true));
            assertState(component, Image.URL_CHANNEL_ID, new StringType(url));
            assertThat(downloading.await(5, TimeUnit.SECONDS), is(true));
            assertThat(publishMessage(STATE_TOPIC, payload), is(true));
            allowResponse.countDown();
            assertThat(publishing.await(5, TimeUnit.SECONDS), is(true));
            assertState(component, Image.IMAGE_CHANNEL_ID, expectedImage);
            verify(request).send();

            var stop = new FutureTask<>(() -> state.stop().get(5, TimeUnit.SECONDS));
            Thread stopping = Thread.ofPlatform().daemon().start(stop);
            waitForAssert(() -> assertThat(stopping.getState(), is(Thread.State.BLOCKED)), 5000, 20);
            allowPublication.countDown();
            stop.get(5, TimeUnit.SECONDS);
            assertState(component, Image.IMAGE_CHANNEL_ID, UnDefType.NULL);
        } finally {
            allowResponse.countDown();
            allowPublication.countDown();
            httpUtil.unsetFactory(factory);
        }
    }

    @Test
    void disabledDownloadsKeepOnlyStandardUrlChannel() {
        var component = ComponentFactory.createComponent(new ThingUID("homeassistant:device:car"),
                new HaID(configTopicToMqtt(CONFIG_TOPIC)), """
                        {"url_topic":"car/picture"}
                        """, mock(ChannelStateUpdateListener.class), mock(HomeAssistantChannelLinkageChecker.class),
                mock(AvailabilityTracker.class), mock(ScheduledExecutorService.class), new Gson(), PYTHON, unitProvider,
                false).getFirst();

        assertThat(component.getChannels().size(), is(1));
        assertChannel(component, Image.URL_CHANNEL_ID, STATE_TOPIC, "", "Image URL", TextValue.class);
        assertThat(Objects.requireNonNull(component.getChannel(Image.URL_CHANNEL_ID).getChannel().getChannelTypeUID())
                .getId(), is("string"));
    }

    @Override
    protected Set<String> getConfigTopics() {
        return Set.of(CONFIG_TOPIC);
    }

    private static class TestHttpUtil extends HttpUtil {
        void setFactory(HttpClientFactory factory) {
            setHttpClientFactory(factory);
        }

        void unsetFactory(HttpClientFactory factory) {
            unsetHttpClientFactory(factory);
        }
    }
}
