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
package org.openhab.binding.ambeo.internal.api;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.*;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jetty.client.ContentResponse;
import org.eclipse.jetty.client.HttpClient;
import org.eclipse.jetty.client.Request;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.google.gson.JsonElement;
import com.google.gson.JsonParser;

/**
 * Tests for {@link AmbeoApiClient}.
 *
 * @author Alex Goll - Initial contribution
 */
@NonNullByDefault
class AmbeoApiClientTest {

    private static final String BASE_URL = "http://soundbar:80/api/";

    private final HttpClient httpClient = mock(HttpClient.class);
    private final Map<String, String> responses = new HashMap<>();
    private final List<Map<String, String>> sentRequests = new ArrayList<>();
    private final AmbeoApiClient client = new AmbeoApiClient(httpClient, "soundbar", 80);

    @BeforeEach
    void setUp() {
        when(httpClient.newRequest(anyString())).thenAnswer(invocation -> createRequest(invocation.getArgument(0)));
    }

    @Test
    void getVolumeReadsTypedValue() throws AmbeoApiException {
        respond("getData", "player:volume", "{\"type\":\"i32_\",\"i32_\":35}");

        assertEquals(35, client.getVolume());
        Map<String, String> request = sentRequests.getFirst();
        assertEquals(BASE_URL + "getData", request.get("url"));
        assertEquals("@all", request.get("roles"));
        assertNotNull(request.get("_nocache"));
    }

    @Test
    void setVolumeSendsTypedValue() throws AmbeoApiException {
        responses.put("setData player:volume", "{}");

        client.setVolume(42);

        Map<String, String> request = sentRequests.getFirst();
        assertEquals(BASE_URL + "setData", request.get("url"));
        assertEquals("value", request.get("roles"));
        assertEquals("{\"type\":\"i32_\",\"i32_\":42}", request.get("value"));
    }

    @Test
    void httpErrorThrows() {
        assertThrows(AmbeoApiException.class, client::getVolume);
    }

    @Test
    void missingValueThrows() {
        responses.put("getData player:volume", "{\"value\":{\"type\":\"bool_\",\"bool_\":true}}");

        assertThrows(AmbeoApiException.class, client::getVolume);
    }

    @Test
    void nonNumericVolumeThrows() {
        respond("getData", "player:volume", "{\"type\":\"i32_\",\"i32_\":\"loud\"}");

        assertThrows(AmbeoApiException.class, client::getVolume);
    }

    @Test
    void invalidHostIsRejected() {
        for (String host : List.of("", "http://soundbar", "my soundbar", "soundbar/path", "soundbar?a=b", "soundbar#a",
                "user@soundbar", "soundbar:81")) {
            assertThrows(IllegalArgumentException.class, () -> new AmbeoApiClient(httpClient, host, 80), host);
        }
    }

    @Test
    void hostNamesAndAddressesAreAccepted() {
        for (String host : List.of("soundbar", "ambeo.local", "192.168.1.50", "fe80::1", "[fe80::1]")) {
            assertDoesNotThrow(() -> new AmbeoApiClient(httpClient, host, 80), host);
        }
    }

    @Test
    void redirectsAreNotFollowed() {
        Request request = mock(Request.class, RETURNS_SELF);
        when(httpClient.newRequest(anyString())).thenReturn(request);

        client.pollEventQueue(AmbeoModel.PLUS, "{queue-1}");

        verify(request).followRedirects(false);
    }

    @Test
    void unlistedPopcornSourceCannotLeadToAnotherPath() {
        for (String id : List.of("../settings/reset", "a/b", "", "a b")) {
            assertThrows(IllegalArgumentException.class,
                    () -> client.selectSource(AmbeoModel.PLUS, new AmbeoSource(id, id, null, true)), id);
        }
        assertTrue(sentRequests.isEmpty());
    }

    @Test
    void invalidJsonThrows() {
        responses.put("getData player:volume", "<html>");

        assertThrows(AmbeoApiException.class, client::getVolume);
    }

    @Test
    void standbyIsReadFromPowerTarget() throws AmbeoApiException {
        respond("getData", "powermanager:target",
                "{\"type\":\"powerTarget\",\"powerTarget\":{\"target\":\"networkStandby\"}}");
        assertTrue(client.isInStandby());

        respond("getData", "powermanager:target", "{\"type\":\"powerTarget\",\"powerTarget\":{\"target\":\"online\"}}");
        assertFalse(client.isInStandby());
    }

    @Test
    void maxStandbyAndWakeUseEspressoPaths() throws AmbeoApiException {
        responses.put("setData espresso:appRequestedStandby", "{}");
        responses.put("setData espresso:appRequestedOnline", "{}");

        client.standby(AmbeoModel.MAX);
        client.wake(AmbeoModel.MAX);

        assertEquals(List.of("espresso:appRequestedStandby", "espresso:appRequestedOnline"),
                sentRequests.stream().map(request -> request.get("path")).toList());
    }

    @Test
    void plusStandbyAndWakeRequestPowerTarget() throws AmbeoApiException {
        responses.put("setData powermanager:targetRequest", "null");

        respondPowerTarget("online", "none");
        client.standby(AmbeoModel.PLUS);
        assertEquals("activate", sentRequests.getLast().get("roles"));
        assertEquals("{\"target\":\"networkStandby\",\"reason\":\"userActivity\"}",
                sentRequests.getLast().get("value"));

        respondPowerTarget("networkStandby", "none");
        client.wake(AmbeoModel.PLUS);
        assertEquals("{\"target\":\"online\",\"reason\":\"userActivity\"}", sentRequests.getLast().get("value"));
    }

    @Test
    void plusPowerTargetIsNotRequestedWhilePendingOrAlreadyReached() throws AmbeoApiException {
        respondPowerTarget("online", "networkStandby");
        client.standby(AmbeoModel.PLUS);
        client.wake(AmbeoModel.PLUS);

        respondPowerTarget("online", "none");
        client.wake(AmbeoModel.PLUS);

        assertEquals(3, sentRequests.size());
        assertTrue(sentRequests.stream().allMatch(request -> "powermanager:target".equals(request.get("path"))));
    }

    @Test
    void maxSourcesUseCustomLabelsOfAvailableInputs() throws AmbeoApiException {
        responses.put("getRows settings:/espresso/inputNames", """
                {"rows":[
                  {"title":"HDMI1","value":{"type":"string_","string_":"TV"}},
                  {"title":"HDMI2","value":{"type":"string_","string_":"Console"}},
                  {"title":"Optical","value":{"type":"string_","string_":"Optical"}},
                  {"title":"Unknown","value":{"type":"string_","string_":"Unknown"}}
                ]}""");
        responses.put("getRows espresso:", """
                {"rows":[{"title":"hdmi1"},{"title":"optical"},{"title":"unknown"}]}""");

        List<AmbeoSource> sources = client.getSources(AmbeoModel.MAX);

        assertEquals(List.of(new AmbeoSource("0", "TV", null, true), new AmbeoSource("7", "Optical", null, true)),
                sources);
    }

    @Test
    void maxSourceIsSelectedByInputId() throws AmbeoApiException {
        responses.put("setData espresso:audioInputID", "{}");

        client.selectSource(AmbeoModel.MAX, new AmbeoSource("7", "Optical", null, true));

        assertEquals("{\"type\":\"i32_\",\"i32_\":7}", sentRequests.getFirst().get("value"));
    }

    @Test
    void popcornSourcesUseCustomNamesAndAddStreamingSources() throws AmbeoApiException {
        responses.put("getRows ui:/inputs", """
                {"rows":[
                  {"id":"hdmiarc","title":"HDMI eARC","path":"ui:/inputs/hdmiarc"},
                  {"id":"spdif","title":"Optical","path":"ui:/inputs/optical"}
                ]}""");
        respond("getData", "settings:/popcorn/ui/input/inputList",
                "{\"type\":\"popcornInputList\",\"popcornInputList\":[{\"id\":\"hdmiarc\",\"customName\":\"TV\"}]}");

        List<AmbeoSource> sources = client.getSources(AmbeoModel.PLUS);

        assertEquals(new AmbeoSource("hdmiarc", "TV", "ui:/inputs/hdmiarc", true), sources.get(0));
        assertEquals(new AmbeoSource("spdif", "Optical", "ui:/inputs/optical", true), sources.get(1));
        assertTrue(sources.stream().filter(source -> "airplay".equals(source.id())).noneMatch(AmbeoSource::selectable));
    }

    @Test
    void popcornSourceIsActivatedByItsPath() throws AmbeoApiException {
        responses.put("setData ui:/inputs/optical", "{}");

        client.selectSource(AmbeoModel.MINI, new AmbeoSource("spdif", "Optical", "ui:/inputs/optical", true));

        Map<String, String> request = sentRequests.getFirst();
        assertEquals("activate", request.get("roles"));
        assertEquals("{\"type\":\"bool_\",\"bool_\":true}", request.get("value"));
    }

    @Test
    void streamingSourceCannotBeSelected() {
        assertThrows(IllegalArgumentException.class,
                () -> client.selectSource(AmbeoModel.PLUS, new AmbeoSource("airplay", "AirPlay", null, false)));
        assertTrue(sentRequests.isEmpty());
    }

    @Test
    void maxResumesPausedStreamWithPauseControl() throws AmbeoApiException {
        respond("getData", "player:player/data/value",
                "{\"type\":\"playLogicData\",\"playLogicData\":{\"state\":\"paused\"}}");
        responses.put("setData player:player/control", "{}");

        client.play(AmbeoModel.MAX);

        assertEquals("{\"control\":\"pause\"}", sentRequests.get(1).get("value"));
    }

    @Test
    void popcornPausesWithMultiPurposeButtonOnlyWhilePlaying() throws AmbeoApiException {
        respond("getData", "player:player/data/value",
                "{\"type\":\"playLogicData\",\"playLogicData\":{\"state\":\"playing\"}}");
        responses.put("setData popcorn:multiPurposeButtonActivate", "{}");

        client.pause(AmbeoModel.PLUS);
        assertEquals("popcorn:multiPurposeButtonActivate", sentRequests.get(1).get("path"));

        sentRequests.clear();
        respond("getData", "player:player/data/value",
                "{\"type\":\"playLogicData\",\"playLogicData\":{\"state\":\"stopped\"}}");
        client.pause(AmbeoModel.PLUS);
        assertEquals(1, sentRequests.size());
    }

    @Test
    void pauseIsIgnoredWhileNothingIsLoaded() throws AmbeoApiException {
        respond("getData", "player:player/data/value", "{\"type\":\"playLogicData\",\"playLogicData\":{}}");

        for (AmbeoModel model : AmbeoModel.values()) {
            sentRequests.clear();
            client.pause(model);
            assertEquals(1, sentRequests.size());
        }
    }

    @Test
    void createEventQueueSubscribesModelPaths() throws AmbeoApiException {
        responses.put("event/modifyQueue null", "\"{queue-1}\"");

        assertEquals("{queue-1}", client.createEventQueue(AmbeoModel.MAX));

        Map<String, String> request = sentRequests.getFirst();
        assertEquals(BASE_URL + "event/modifyQueue", request.get("url"));
        String subscribe = request.get("subscribe");
        assertNotNull(subscribe);
        assertTrue(subscribe.contains("{\"path\":\"player:volume\",\"type\":\"itemWithValue\"}"));
        assertTrue(subscribe.contains("{\"path\":\"espresso:audioInputID\",\"type\":\"itemWithValue\"}"));
    }

    @Test
    void createEventQueueWithoutQueueIdThrows() {
        responses.put("event/modifyQueue null", "{}");

        assertThrows(AmbeoApiException.class, () -> client.createEventQueue(AmbeoModel.PLUS));
    }

    @Test
    void eventPollTimeoutIsSentInSecondsAndEndsBeforeTheRequestTimeout() {
        Request request = mock(Request.class, RETURNS_SELF);
        when(httpClient.newRequest(BASE_URL + "event/pollQueue")).thenReturn(request);

        client.pollEventQueue(AmbeoModel.PLUS, "{queue-1}");

        verify(request).param("queueId", "{queue-1}");
        verify(request).param("timeout", "30");
        verify(request).timeout(40, TimeUnit.SECONDS);
    }

    @Test
    void updateEventsAreParsed() throws AmbeoApiException {
        JsonElement events = JsonParser.parseString(
                """
                        [
                          {"itemType":"update","path":"player:volume","itemValue":{"i32_":3}},
                          {"itemType":"update","path":"settings:/mediaPlayer/mute","itemValue":{"bool_":true}},
                          {"itemType":"update","path":"powermanager:target","itemValue":{"powerTarget":{"target":"networkStandby"}}},
                          {"itemType":"update","path":"player:player/data/value","itemValue":{"playLogicData":{"state":"playing"}}},
                          {"itemType":"update","path":"popcorn:inputChange/selected","itemValue":{"popcornInputId":"hdmiarc"}},
                          {"itemType":"add","path":"player:volume","itemValue":{"i32_":9}},
                          {"itemType":"update","path":"player:volume","itemValue":{"i32_":"loud"}},
                          {"itemType":"update","path":"settings:/unknown","itemValue":{"i32_":1}}
                        ]""");

        assertEquals(
                List.of(new AmbeoEvent.Volume(3), new AmbeoEvent.Mute(true), new AmbeoEvent.Standby(true),
                        new AmbeoEvent.PlayerState("playing"), new AmbeoEvent.Source("hdmiarc")),
                client.parseEvents(AmbeoModel.PLUS, events));
    }

    @Test
    void sourceEventUsesPathOfModel() throws AmbeoApiException {
        JsonElement events = JsonParser.parseString("""
                [{"itemType":"update","path":"espresso:audioInputID","itemValue":{"i32_":7}}]""");

        assertEquals(List.of(new AmbeoEvent.Source("7")), client.parseEvents(AmbeoModel.MAX, events));
        assertEquals(List.of(), client.parseEvents(AmbeoModel.PLUS, events));
    }

    @Test
    void eventResponseWithoutListThrows() {
        assertThrows(AmbeoApiException.class,
                () -> client.parseEvents(AmbeoModel.MAX, JsonParser.parseString("{\"error\":\"unknown queue\"}")));
    }

    private void respondPowerTarget(String target, String nextTarget) {
        respond("getData", "powermanager:target", "{\"type\":\"powerTarget\",\"powerTarget\":{\"target\":\"" + target
                + "\",\"nextTarget\":\"" + nextTarget + "\"}}");
    }

    private void respond(String function, String path, String value) {
        responses.put(function + " " + path, "{\"value\":" + value + "}");
    }

    private Request createRequest(String url) throws Exception {
        Map<String, String> params = new HashMap<>();
        params.put("url", url);
        Request request = mock(Request.class, RETURNS_SELF);
        when(request.param(anyString(), anyString())).thenAnswer(invocation -> {
            params.put(invocation.getArgument(0), invocation.getArgument(1));
            return request;
        });
        when(request.send()).thenAnswer(invocation -> {
            sentRequests.add(params);
            String function = url.substring(BASE_URL.length());
            String body = responses.get(function + " " + params.get("path"));
            ContentResponse response = mock(ContentResponse.class);
            when(response.getStatus()).thenReturn(body != null ? 200 : 404);
            when(response.getContentAsString()).thenReturn(body != null ? body : "");
            return response;
        });
        return request;
    }
}
