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
package org.openhab.binding.lutron.internal.protocol.leap;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.openhab.binding.lutron.internal.protocol.leap.dto.Area;
import org.openhab.binding.lutron.internal.protocol.leap.dto.AwayStatus;
import org.openhab.binding.lutron.internal.protocol.leap.dto.DeviceStatus;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

/**
 * Tests how {@link LeapMessageParser} collects paged responses and dispatches status messages.
 *
 * @author Christopher Smith - Initial contribution
 */
@NonNullByDefault
class LeapMessageParserTest {
    private static final String TOKEN = "eyJPYmplY3RJRCI6MzIwNTcsIk9iamVjdFR5cGUiOjJ9";

    private final LeapMessageParserCallbacks callback = mock(LeapMessageParserCallbacks.class);
    private final MutableClock clock = new MutableClock();
    private final LeapMessageParser parser = new LeapMessageParser(callback, clock);

    private static class MutableClock extends Clock {
        private Instant now = Instant.parse("2026-12-10T00:00:00Z");

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(@Nullable ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return now;
        }
    }

    @Test
    void awayStatusIsDispatched() {
        parser.handleMessage("""
                {"CommuniqueType":"SubscribeResponse","Header":{"MessageBodyType":"OneAwayStatus",\
                "StatusCode":"200 OK","Url":"/system/away/1/status"},"Body":{"AwayStatus":\
                {"href":"/system/away/1/status","EnabledState":"Enabled","ActiveState":"Active"}}}""");

        ArgumentCaptor<AwayStatus> captor = ArgumentCaptor.forClass(AwayStatus.class);
        verify(callback).handleAwayStatus(captor.capture());
        assertEquals("Enabled", captor.getValue().enabledState);
    }

    @Test
    void taggedDeviceStatusReadIsDispatchedAsTheCompleteList() {
        parser.handleMessage("""
                {"CommuniqueType":"ReadResponse","Header":{"MessageBodyType":"MultipleDeviceStatus",\
                "StatusCode":"200 OK","Url":"/device/status","ClientTag":"%s1"},"Body":{"DeviceStatuses":[\
                {"href":"/device/1/status","Device":{"href":"/device/1"},"FailedTransfers":{"Count":0}},\
                {"href":"/device/3/status","Device":{"href":"/device/3"},"BatteryStatus":{"LevelState":"Good"}}]}}"""
                .formatted(Request.DEVICE_STATUS_TAG_PREFIX));

        @SuppressWarnings("unchecked")
        ArgumentCaptor<List<DeviceStatus>> captor = ArgumentCaptor.forClass(List.class);
        verify(callback).handleDeviceStatuses(captor.capture());
        List<DeviceStatus> statuses = captor.getValue();
        assertEquals(2, statuses.size());
        assertEquals(1, statuses.get(0).getDevice());
        assertNull(statuses.get(0).batteryStatus);
        assertEquals(3, statuses.get(1).getDevice());
        assertEquals("Good", statuses.get(1).batteryStatus.levelState);
    }

    @ParameterizedTest
    @ValueSource(strings = { "SubscribeResponse", "ReadResponse" })
    void untaggedDeviceStatusListIsDispatchedOneDeviceAtATime(String communiqueType) {
        // Pushes for the subscription look like this and hold only the devices that changed
        parser.handleMessage("""
                {"CommuniqueType":"%s","Header":{"MessageBodyType":"MultipleDeviceStatus",\
                "StatusCode":"200 OK","Url":"/device/status"},"Body":{"DeviceStatuses":[\
                {"href":"/device/3/status","Device":{"href":"/device/3"},"BatteryStatus":{"LevelState":"Good"}}]}}"""
                .formatted(communiqueType));

        ArgumentCaptor<DeviceStatus> captor = ArgumentCaptor.forClass(DeviceStatus.class);
        verify(callback).handleDeviceStatus(captor.capture());
        assertEquals(3, captor.getValue().getDevice());
        verify(callback, never()).handleDeviceStatuses(any());
    }

    @Test
    void pagedDeviceStatusReadIsCompleteOnlyAfterTheLastPage() {
        String firstPage = """
                {"CommuniqueType":"ReadResponse","Header":{"MessageBodyType":"MultipleDeviceStatus",\
                "StatusCode":"200 OK","Url":"/device/status","ClientTag":"%s",%s},"Body":{"DeviceStatuses":[\
                {"href":"/device/%d/status","Device":{"href":"/device/%d"},"BatteryStatus":{"LevelState":"Good"}}]}}""";
        parser.handleMessage(firstPage.formatted(Request.DEVICE_STATUS_TAG_PREFIX + "1",
                "\"Paging\":{\"ContinuationToken\":\"" + TOKEN + "\"}", 3, 3));
        String tag = nextPageRequestHeader().get("ClientTag").getAsString();
        parser.handleMessage(firstPage.formatted(tag, "\"Paging\":{}", 4, 4));

        @SuppressWarnings("unchecked")
        ArgumentCaptor<List<DeviceStatus>> captor = ArgumentCaptor.forClass(List.class);
        verify(callback).handleDeviceStatuses(captor.capture());
        assertEquals(2, captor.getValue().size());
    }

    @Test
    void partOfAPagedDeviceStatusReadIsNotTheCompleteList() {
        parser.handleMessage("""
                {"CommuniqueType":"ReadResponse","Header":{"MessageBodyType":"MultipleDeviceStatus",\
                "StatusCode":"200 OK","Url":"/device/status","ClientTag":"%s1","Paging":{"ContinuationToken":"%s"}},\
                "Body":{"DeviceStatuses":[\
                {"href":"/device/3/status","Device":{"href":"/device/3"},"BatteryStatus":{"LevelState":"Good"}}]}}"""
                .formatted(Request.DEVICE_STATUS_TAG_PREFIX, TOKEN));
        String tag = nextPageRequestHeader().get("ClientTag").getAsString();

        parser.handleMessage("""
                {"CommuniqueType":"ExceptionResponse","Header":{"MessageBodyType":"ExceptionDetail",\
                "StatusCode":"500 InternalServerError","Url":"/device/status","ClientTag":"%s"},\
                "Body":{"Message":"failed"}}""".formatted(tag));

        verify(callback).handleDeviceStatus(any());
        verify(callback, never()).handleDeviceStatuses(any());
    }

    @Test
    void singleDeviceStatusIsDispatched() {
        parser.handleMessage("""
                {"CommuniqueType":"ReadResponse","Header":{"MessageBodyType":"OneDeviceStatus",\
                "StatusCode":"200 OK","Url":"/device/3/status"},"Body":{"DeviceStatus":\
                {"href":"/device/3/status","Device":{"href":"/device/3"},"BatteryStatus":{"LevelState":"Low"}}}}""");

        ArgumentCaptor<DeviceStatus> captor = ArgumentCaptor.forClass(DeviceStatus.class);
        verify(callback).handleDeviceStatus(captor.capture());
        assertEquals("Low", captor.getValue().batteryStatus.levelState);
    }

    @Test
    void pagesAreMergedBeforeDispatch() {
        parser.handleMessage(areas(null, TOKEN, 1, 2));

        verify(callback, never()).handleMultipleAreaDefinition(any());
        JsonObject header = nextPageRequestHeader();
        assertEquals("/area", header.get("Url").getAsString());
        assertEquals(TOKEN, header.getAsJsonObject("Paging").get("ContinuationToken").getAsString());

        parser.handleMessage(areas(header.get("ClientTag").getAsString(), null, 3));

        assertEquals(List.of("/area/1", "/area/2", "/area/3"), dispatchedAreas());
    }

    @Test
    void processingReplyToAPageRequestKeepsWaitingForThePage() {
        parser.handleMessage(areas(null, TOKEN, 1));
        String tag = nextPageRequestHeader().get("ClientTag").getAsString();

        parser.handleMessage("""
                {"CommuniqueType":"ReadResponse","Header":{"StatusCode":"102 Processing","Url":"/area",\
                "ClientTag":"%s"}}""".formatted(tag));
        verify(callback, never()).handleMultipleAreaDefinition(any());

        parser.handleMessage(areas(tag, null, 2));
        assertEquals(List.of("/area/1", "/area/2"), dispatchedAreas());
    }

    @Test
    void pageRequestSendsThePageSizeBesideTheToken() {
        parser.handleMessage(areas(null, TOKEN, 1, 2));
        JsonObject paging = nextPageRequestHeader().getAsJsonObject("Paging");
        assertEquals(TOKEN, paging.get("ContinuationToken").getAsString());
        assertEquals(2, paging.get("MaxResultCount").getAsInt());
    }

    @Test
    void shortPageDoesNotShrinkThePageSize() {
        parser.handleMessage(areas(null, TOKEN, 1, 2));
        String tag = nextPageRequestHeader().get("ClientTag").getAsString();

        parser.handleMessage(areas(tag, TOKEN, 3));
        assertEquals(2, nextPageRequestHeader().getAsJsonObject("Paging").get("MaxResultCount").getAsInt());
    }

    @Test
    void pageSizeFromTheBridgeIsSentBack() {
        parser.handleMessage("""
                {"CommuniqueType":"ReadResponse","Header":{"MessageBodyType":"MultipleAreaDefinition",\
                "StatusCode":"200 OK","Url":"/area","Paging":{"MaxResultCount":5,"ContinuationToken":"%s"}},\
                "Body":{"Areas":[{"href":"/area/1","Name":"Area 1"}]}}""".formatted(TOKEN));

        assertEquals(5, nextPageRequestHeader().getAsJsonObject("Paging").get("MaxResultCount").getAsInt());
    }

    @Test
    void everyPageIsRequestedUntilTheLast() {
        parser.handleMessage(areas(null, TOKEN, 1));
        parser.handleMessage(areas(nextPageRequestHeader().get("ClientTag").getAsString(), TOKEN, 2));
        parser.handleMessage(areas(nextPageRequestHeader().get("ClientTag").getAsString(), null, 3));

        assertEquals(List.of("/area/1", "/area/2", "/area/3"), dispatchedAreas());
    }

    @Test
    void untaggedResponseIsNotMergedWithPendingPages() {
        parser.handleMessage(areas(null, TOKEN, 1));
        String tag = nextPageRequestHeader().get("ClientTag").getAsString();

        parser.handleMessage(areas(null, null, 7));
        assertEquals(List.of("/area/7"), dispatchedAreas());

        clearInvocations(callback);
        parser.handleMessage(areas(tag, null, 2));
        assertEquals(List.of("/area/1", "/area/2"), dispatchedAreas());
    }

    @Test
    void failedPageRequestDispatchesEarlierPages() {
        parser.handleMessage(areas(null, TOKEN, 1));
        String tag = nextPageRequestHeader().get("ClientTag").getAsString();

        parser.handleMessage("""
                {"CommuniqueType":"ExceptionResponse","Header":{"StatusCode":"400 BadRequest","Url":"/area",\
                "ClientTag":"%s"}}""".formatted(tag));
        assertEquals(List.of("/area/1"), dispatchedAreas());
    }

    @Test
    void unansweredPageRequestDispatchesEarlierPagesAfterTimeout() {
        parser.handleMessage(areas(null, TOKEN, 1));
        String tag = nextPageRequestHeader().get("ClientTag").getAsString();

        clock.now = clock.now.plus(LeapMessageParser.PAGE_TIMEOUT);
        parser.handleMessage(PING_RESPONSE);
        verify(callback, never()).handleMultipleAreaDefinition(any());

        clock.now = clock.now.plusSeconds(1);
        parser.handleMessage(PING_RESPONSE);
        assertEquals(List.of("/area/1"), dispatchedAreas());

        // A page that arrives after the timeout is ignored
        clearInvocations(callback);
        parser.handleMessage(areas(tag, null, 2));
        verify(callback, never()).handleMultipleAreaDefinition(any());
    }

    @Test
    void malformedPageDispatchesEarlierPages() {
        for (String body : List.of("null", "[]", "\"Areas\"")) {
            clearInvocations(callback);
            parser.handleMessage(areas(null, TOKEN, 1));
            String tag = nextPageRequestHeader().get("ClientTag").getAsString();

            parser.handleMessage("""
                    {"CommuniqueType":"ReadResponse","Header":{"MessageBodyType":"MultipleAreaDefinition",\
                    "StatusCode":"200 OK","Url":"/area","ClientTag":"%s"},"Body":%s}""".formatted(tag, body));
            assertEquals(List.of("/area/1"), dispatchedAreas(), body);
        }
    }

    @Test
    void pageWithoutABodyTypeDispatchesEarlierPages() {
        parser.handleMessage(areas(null, TOKEN, 1));
        String tag = nextPageRequestHeader().get("ClientTag").getAsString();

        parser.handleMessage("""
                {"CommuniqueType":"ReadResponse","Header":{"MessageBodyType":null,"StatusCode":"200 OK",\
                "Url":"/area","ClientTag":"%s"},"Body":{"Areas":[]}}""".formatted(tag));
        assertEquals(List.of("/area/1"), dispatchedAreas());
    }

    private static final String PING_RESPONSE = """
            {"CommuniqueType":"ReadResponse","Header":{"MessageBodyType":"OnePingResponse","StatusCode":"200 OK",\
            "Url":"/server/1/status/ping"},"Body":{"PingResponse":{"LEAPVersion":1.115}}}""";

    @Test
    void responseWithAClientTagOfTheUserIsDispatched() {
        // A raw request on the command channel may set its own ClientTag
        parser.handleMessage(areas("my-tag", null, 4));

        assertEquals(List.of("/area/4"), dispatchedAreas());
    }

    @Test
    void resetDiscardsPagesOfPreviousConnection() {
        parser.handleMessage(areas(null, TOKEN, 1));
        String tag = nextPageRequestHeader().get("ClientTag").getAsString();

        parser.reset();
        parser.handleMessage(areas(tag, null, 2));

        verify(callback, never()).handleMultipleAreaDefinition(any());
    }

    @Test
    void stopsRequestingPagesAtLimit() {
        int[] ids = new int[LeapMessageParser.MAX_PAGED_OBJECTS];
        for (int i = 0; i < ids.length; i++) {
            ids[i] = i + 1;
        }

        parser.handleMessage(areas(null, TOKEN, ids));

        verify(callback, never()).sendRequest(any());
        assertEquals(LeapMessageParser.MAX_PAGED_OBJECTS, dispatchedAreas().size());
    }

    @Test
    void emptyLastPageDispatchesEarlierPages() {
        parser.handleMessage("""
                {"CommuniqueType":"ReadResponse","Header":{"MessageBodyType":"MultipleButtonGroupDefinition",\
                "StatusCode":"200 OK","Url":"/buttongroup","Paging":{"ContinuationToken":"%s"}},\
                "Body":{"ButtonGroups":[{"href":"/buttongroup/1","Parent":{"href":"/device/2"},\
                "Buttons":[{"href":"/button/5"}]}]}}""".formatted(TOKEN));
        String tag = nextPageRequestHeader().get("ClientTag").getAsString();

        parser.handleMessage("""
                {"CommuniqueType":"ReadResponse","Header":{"StatusCode":"204 NoContent","Url":"/buttongroup",\
                "ClientTag":"%s"}}""".formatted(tag));

        verify(callback, never()).handleEmptyButtonGroupDefinition();
        verify(callback).handleMultipleButtonGroupDefinition(argThat(groups -> groups.size() == 1));
    }

    @Test
    void unexpectedPageDispatchesEarlierPages() {
        parser.handleMessage(areas(null, TOKEN, 1));
        String tag = nextPageRequestHeader().get("ClientTag").getAsString();

        parser.handleMessage("""
                {"CommuniqueType":"ReadResponse","Header":{"MessageBodyType":"MultipleAreaDefinition",\
                "StatusCode":"200 OK","Url":"/area","ClientTag":"%s"},"Body":{"Other":[{"href":"/area/2"}]}}"""
                .formatted(tag));

        assertEquals(List.of("/area/1"), dispatchedAreas());
    }

    @Test
    void stopsPagingWhenRepliesAreNotMatched() {
        for (int i = 0; i < LeapMessageParser.MAX_PAGED_LISTS + 1; i++) {
            parser.handleMessage(areas(null, TOKEN, i + 1));
        }

        verify(callback, times(LeapMessageParser.MAX_PAGED_LISTS)).sendRequest(any());
    }

    @Test
    void nonObjectPagingIsIgnored() {
        parser.handleMessage("""
                {"CommuniqueType":"ReadResponse","Header":{"MessageBodyType":"MultipleAreaDefinition",\
                "StatusCode":"200 OK","Url":"/area","Paging":""},\
                "Body":{"Areas":[{"href":"/area/1","Name":"Area 1"}]}}""");

        verify(callback, never()).sendRequest(any());
        assertEquals(List.of("/area/1"), dispatchedAreas());
    }

    @Test
    void emptyPagingMarksTheLastPage() {
        parser.handleMessage("""
                {"CommuniqueType":"ReadResponse","Header":{"MessageBodyType":"MultipleAreaDefinition",\
                "StatusCode":"200 OK","Url":"/area","Paging":{}},\
                "Body":{"Areas":[{"href":"/area/1","Name":"Area 1"}]}}""");

        verify(callback, never()).sendRequest(any());
        assertEquals(List.of("/area/1"), dispatchedAreas());
    }

    @Test
    void subscribeResponseWithPagingIsDispatchedAsIs() {
        parser.handleMessage("""
                {"CommuniqueType":"SubscribeResponse","Header":{"MessageBodyType":"MultipleAreaDefinition",\
                "StatusCode":"200 OK","Url":"/area","Paging":{"ContinuationToken":"%s"}},\
                "Body":{"Areas":[{"href":"/area/1","Name":"Area 1"}]}}""".formatted(TOKEN));

        verify(callback, never()).sendRequest(any());
        assertEquals(List.of("/area/1"), dispatchedAreas());
    }

    private JsonObject nextPageRequestHeader() {
        ArgumentCaptor<String> request = ArgumentCaptor.forClass(String.class);
        verify(callback, atLeastOnce()).sendRequest(request.capture());
        clearInvocations(callback);
        JsonObject message = JsonParser.parseString(request.getValue()).getAsJsonObject();
        assertEquals("ReadRequest", message.get("CommuniqueType").getAsString());
        return message.getAsJsonObject("Header");
    }

    private List<String> dispatchedAreas() {
        @SuppressWarnings("unchecked")
        ArgumentCaptor<List<Area>> areas = ArgumentCaptor.forClass(List.class);
        verify(callback).handleMultipleAreaDefinition(areas.capture());
        return areas.getValue().stream().map(area -> area.href).toList();
    }

    private static String areas(@Nullable String clientTag, @Nullable String continuationToken, int... ids) {
        JsonObject header = new JsonObject();
        header.addProperty("MessageBodyType", "MultipleAreaDefinition");
        header.addProperty("StatusCode", "200 OK");
        header.addProperty("Url", "/area");
        if (clientTag != null) {
            header.addProperty("ClientTag", clientTag);
        }
        if (continuationToken != null) {
            JsonObject paging = new JsonObject();
            paging.addProperty("ContinuationToken", continuationToken);
            header.add("Paging", paging);
        }
        StringBuilder areas = new StringBuilder();
        for (int id : ids) {
            areas.append(areas.isEmpty() ? "" : ",").append("{\"href\":\"/area/").append(id)
                    .append("\",\"Name\":\"Area ").append(id).append("\"}");
        }
        return """
                {"CommuniqueType":"ReadResponse","Header":%s,"Body":{"Areas":[%s]}}""".formatted(header, areas);
    }
}
