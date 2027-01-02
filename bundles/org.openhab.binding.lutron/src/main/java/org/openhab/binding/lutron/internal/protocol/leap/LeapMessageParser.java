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
package org.openhab.binding.lutron.internal.protocol.leap;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.Iterator;
import java.util.LinkedList;
import java.util.List;
import java.util.Map;
import java.util.Map.Entry;
import java.util.Objects;
import java.util.UUID;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.openhab.binding.lutron.internal.protocol.leap.dto.Area;
import org.openhab.binding.lutron.internal.protocol.leap.dto.AreaStatus;
import org.openhab.binding.lutron.internal.protocol.leap.dto.AwayStatus;
import org.openhab.binding.lutron.internal.protocol.leap.dto.ButtonGroup;
import org.openhab.binding.lutron.internal.protocol.leap.dto.ButtonGroupExpanded;
import org.openhab.binding.lutron.internal.protocol.leap.dto.ButtonStatus;
import org.openhab.binding.lutron.internal.protocol.leap.dto.Device;
import org.openhab.binding.lutron.internal.protocol.leap.dto.DeviceStatus;
import org.openhab.binding.lutron.internal.protocol.leap.dto.ExceptionDetail;
import org.openhab.binding.lutron.internal.protocol.leap.dto.Header;
import org.openhab.binding.lutron.internal.protocol.leap.dto.LedStatus;
import org.openhab.binding.lutron.internal.protocol.leap.dto.OccupancyGroup;
import org.openhab.binding.lutron.internal.protocol.leap.dto.OccupancyGroupStatus;
import org.openhab.binding.lutron.internal.protocol.leap.dto.Project;
import org.openhab.binding.lutron.internal.protocol.leap.dto.VirtualButton;
import org.openhab.binding.lutron.internal.protocol.leap.dto.Zone;
import org.openhab.binding.lutron.internal.protocol.leap.dto.ZoneExpanded;
import org.openhab.binding.lutron.internal.protocol.leap.dto.ZoneStatus;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import com.google.gson.JsonParser;
import com.google.gson.JsonSyntaxException;

/**
 * Class responsible for parsing incoming LEAP messages. Calls back to an object implementing the
 * LeapMessageParserCallbacks interface.
 *
 * Thanks to the authors of the pylutron-caseta Python API (github.com/gurumitts/pylutron-caseta), which I used as a
 * reference when first researching the LEAP protocol.
 *
 * @author Bob Adair - Initial contribution
 * @author Christopher Smith - Paged responses
 */
@NonNullByDefault
public class LeapMessageParser {
    private final Logger logger = LoggerFactory.getLogger(LeapMessageParser.class);

    // Stop requesting pages beyond this many objects, so a bridge that keeps returning continuation tokens
    // cannot make the parser buffer without limit.
    static final int MAX_PAGED_OBJECTS = 10_000;
    // Lists being paged at the same time; more means replies are not matched to their page requests
    static final int MAX_PAGED_LISTS = 16;
    // Dispatch the pages received so far if the next page has not arrived by then. Expiry is checked whenever a
    // message arrives, so a bridge that answers keepalives but not a page request cannot stall discovery.
    static final Duration PAGE_TIMEOUT = Duration.ofSeconds(30);

    private final Gson gson;
    private final LeapMessageParserCallbacks callback;
    private final Clock clock;

    static final String PAGE_TAG_PREFIX = "openhab-page-";
    private static final String MAX_RESULT_COUNT = "MaxResultCount";

    // Pages collected so far, keyed by the ClientTag of the request for the next page
    private final Map<String, PagedBody> pagedBodies = new HashMap<>();

    /**
     * LeapMessageParser Constructor
     *
     * @param callback Object implementing the LeapMessageParserCallbacks interface
     */
    public LeapMessageParser(LeapMessageParserCallbacks callback) {
        this(callback, Clock.systemUTC());
    }

    LeapMessageParser(LeapMessageParserCallbacks callback, Clock clock) {
        gson = new GsonBuilder().create();
        this.callback = callback;
        this.clock = clock;
    }

    /**
     * Discards pages collected for a previous connection.
     */
    public void reset() {
        pagedBodies.clear();
    }

    /**
     * Parse and process a LEAP protocol message
     *
     * @param msg String containing the LEAP message
     */
    public void handleMessage(String msg) {
        if ("".equals(msg.trim())) {
            return; // Ignore empty lines
        }
        logger.trace("Received message: {}", msg);
        dispatchExpiredPages();

        try {
            JsonObject message = (JsonObject) JsonParser.parseString(msg);

            if (!message.has("CommuniqueType")) {
                logger.debug("No CommuniqueType found in message: {}", msg);
                return;
            }

            String communiqueType = message.get("CommuniqueType").getAsString();
            // CommuniqueType type = CommuniqueType.valueOf(communiqueType);
            logger.debug("Received CommuniqueType: {}", communiqueType);
            callback.validMessageReceived(communiqueType);

            switch (communiqueType) {
                case "CreateResponse":
                    return;
                case "ReadResponse":
                    handleReadResponseMessage(message, true);
                    break;
                case "UpdateResponse":
                    handleReadResponseMessage(message, false);
                    break;
                case "SubscribeResponse":
                    // Subscribe responses can contain bodies with data
                    handleReadResponseMessage(message, false);
                    return;
                case "UnsubscribeResponse":
                    return;
                case "ExceptionResponse":
                    handleExceptionResponse(message);
                    return;
                default:
                    logger.debug("Unknown CommuniqueType received: {}", communiqueType);
                    break;
            }
        } catch (JsonParseException e) {
            logger.debug("Error parsing message: {}", e.getMessage());
            return;
        }
    }

    /**
     * Method called by handleMessage() to handle all LEAP ExceptionResponse messages.
     *
     * @param message LEAP message
     */
    private void handleExceptionResponse(JsonObject message) {
        String detailMessage = "";

        try {
            JsonObject header = message.get("Header").getAsJsonObject();
            Header headerObj = gson.fromJson(header, Header.class);

            if (MessageBodyType.ExceptionDetail.toString().equalsIgnoreCase(headerObj.messageBodyType)
                    && message.has("Body")) {
                JsonObject body = message.get("Body").getAsJsonObject();
                ExceptionDetail exceptionDetail = gson.fromJson(body, ExceptionDetail.class);
                if (exceptionDetail != null) {
                    detailMessage = exceptionDetail.message;
                }
            }
            logger.debug("Exception response received. Status: {} URL: {} Message: {}", headerObj.statusCode,
                    headerObj.url, detailMessage);

            String clientTag = headerObj.clientTag;
            PagedBody earlier = clientTag == null ? null : pagedBodies.remove(clientTag);
            if (earlier != null) {
                logger.debug("Request for the next page of {} failed; using the {} objects received", headerObj.url,
                        earlier.items().size());
                dispatchPages(earlier);
            }
        } catch (JsonParseException | IllegalStateException e) {
            logger.debug("Exception response received. Error parsing exception message: {}", e.getMessage());
            return;
        }
    }

    /**
     * Method called by handleMessage() to handle all LEAP ReadResponse and SubscribeResponse messages.
     *
     * @param message LEAP message
     * @param pageable true if the message answers a read request, which the bridge may split into pages
     */
    private void handleReadResponseMessage(JsonObject message, boolean pageable) {
        // Pages taken from pagedBodies and not yet merged, so that a malformed page does not lose them
        PagedBody earlier = null;
        try {
            JsonObject header = message.get("Header").getAsJsonObject();
            Header headerObj = gson.fromJson(header, Header.class);

            // 102 Processing is not final: the response follows later with the same ClientTag
            String statusCode = headerObj.statusCode;
            if (statusCode != null && statusCode.startsWith(Header.STATUS_PROCESSING_CODE)) {
                logger.trace("Bridge is still processing the request for {}", headerObj.url);
                return;
            }

            // A request sent on the command channel may carry a ClientTag of its own, so only the binding's tags count
            String clientTag = headerObj.clientTag;
            if (clientTag != null && clientTag.startsWith(PAGE_TAG_PREFIX)) {
                earlier = pagedBodies.remove(clientTag);
                if (earlier == null) {
                    logger.debug("Ignoring page of {} requested on an earlier connection", headerObj.url);
                    return;
                }
            }

            // An empty list comes as 204/NoContent without a body. The bridge handler waits for both of these lists
            boolean isButtonGroupList = Request.BUTTON_GROUP_URL.equals(headerObj.url);
            boolean isDeviceList = Request.DEVICE_URL.equals(headerObj.url)
                    || Request.OTHER_DEVICES_URL.equals(headerObj.url);
            if ((isButtonGroupList || isDeviceList)
                    && Header.STATUS_NO_CONTENT.equalsIgnoreCase(headerObj.statusCode)) {
                if (earlier != null) {
                    dispatchPages(earlier);
                } else if (isButtonGroupList) {
                    callback.handleEmptyButtonGroupDefinition();
                } else {
                    callback.handleMultipleDeviceDefinition(List.of());
                }
                return;
            }

            if (!header.has("MessageBodyType") || !message.has("Body")) {
                logger.debug("No MessageBodyType or Body found in message");
                if (earlier != null) {
                    dispatchPages(earlier);
                }
                return;
            }
            String messageBodyType = header.get("MessageBodyType").getAsString();
            logger.trace("MessageBodyType: {}", messageBodyType);
            JsonObject body = message.get("Body").getAsJsonObject();

            // The tag of the request that this response completes; later pages carry tags of the binding's own
            String requestTag = earlier != null ? earlier.requestTag() : clientTag;
            if (pageable) {
                PagedBody pages = earlier;
                earlier = null;
                JsonObject completeBody = collectPages(headerObj, messageBodyType, body, pages);
                if (completeBody == null) {
                    return;
                }
                body = completeBody;
            } else if (headerObj.paging != null) {
                logger.debug("Response for {} holds only the first page; further pages are not requested",
                        headerObj.url);
            }
            if ("MultipleDeviceDefinition".equals(messageBodyType) && Request.THIS_DEVICE_URL.equals(headerObj.url)) {
                // The bridge echoes the request URL, the only thing that tells this list from the full device list
                callback.handleThisDeviceDefinition(parseBodyMultiple(body, "Devices", Device.class));
                return;
            }
            dispatchBody(messageBodyType, body, requestTag);
        } catch (JsonParseException | IllegalStateException | UnsupportedOperationException e) {
            logger.debug("Error parsing message: {}", e.getMessage());
            if (earlier != null) {
                logger.debug("Using the {} objects received before the page that could not be read",
                        earlier.items().size());
                dispatchPages(earlier);
            }
        }
    }

    /**
     * @param requestTag the tag of the request that the body answers in full, or null if the body is a push, an
     *            untagged response or a part of a list
     */
    private void dispatchBody(String messageBodyType, JsonObject body, @Nullable String requestTag) {
        switch (messageBodyType) {
            case "OnePingResponse":
                parseOnePingResponse(body);
                break;
            case "OneZoneStatus":
                parseOneZoneStatus(body);
                break;
            case "OneProjectDefinition":
                parseOneProjectDefinition(body);
                break;
            case "OneDeviceDefinition":
                parseOneDeviceDefinition(body);
                break;
            case "OneButtonStatusEvent":
                parseOneButtonStatusEvent(body);
                break;
            case "OneAwayStatus":
                parseOneAwayStatus(body);
                break;
            case "OneDeviceStatus":
                parseOneDeviceStatus(body);
                break;
            case "MultipleDeviceStatus":
                parseMultipleDeviceStatus(body, requestTag);
                break;
            case "MultipleAreaDefinition":
                parseMultipleAreaDefinition(body);
                break;
            case "MultipleButtonGroupDefinition":
                parseMultipleButtonGroupDefinition(body);
                break;
            case "MultipleDeviceDefinition":
                parseMultipleDeviceDefinition(body);
                break;
            case "MultipleOccupancyGroupDefinition":
                parseMultipleOccupancyGroupDefinition(body);
                break;
            case "MultipleOccupancyGroupStatus":
                parseMultipleOccupancyGroupStatus(body);
                break;
            case "MultipleVirtualButtonDefinition":
                callback.handleMultipleVirtualButtonDefinition(
                        parseBodyMultiple(body, "VirtualButtons", VirtualButton.class));
                break;
            case "MultipleButtonGroupExpandedDefinition":
                callback.handleMultipleButtonGroupExpandedDefinition(
                        parseBodyMultiple(body, "ButtonGroupsExpanded", ButtonGroupExpanded.class));
                break;
            case "OneLEDStatus":
                LedStatus ledStatus = parseBodySingle(body, "LEDStatus", LedStatus.class);
                if (ledStatus != null) {
                    callback.handleLedStatus(ledStatus);
                }
                break;
            case "MultipleAreaStatus":
                for (AreaStatus status : parseBodyMultiple(body, "AreaStatuses", AreaStatus.class)) {
                    // Areas without occupancy sensors report Unknown, and a push may leave the status out
                    int area = status.getArea();
                    if (area > 0 && status.occupancyStatus != null) {
                        callback.handleGroupUpdate(area, status.occupancyStatus);
                    }
                }
                break;
            case "MultipleZoneDefinition":
                callback.handleMultipleZoneDefinition(parseBodyMultiple(body, "Zones", Zone.class));
                break;
            case "MultipleZoneStatus":
                parseMultipleZoneStatus(body);
                break;
            case "MultipleZoneExpandedStatus":
                parseMultipleZoneExpandedStatus(body);
                break;
            default:
                logger.debug("Unknown MessageBodyType received: {}", messageBodyType);
                break;
        }
    }

    /**
     * A bridge may split a long list over several responses (seen with more than 99 areas on HomeWorks QSX). It then
     * sets a Paging object in the header, and sending that object back in a new request returns the next page. The
     * callbacks replace their state with each list they receive, so all pages are merged before the body is
     * dispatched. If a later page cannot be read, the pages received so far are dispatched.
     *
     * @param earlier pages received before this one, or null if this is the first page
     * @return the complete body, or null if more pages were requested or the pages were already dispatched
     */
    private @Nullable JsonObject collectPages(Header header, String messageBodyType, JsonObject body,
            @Nullable PagedBody earlier) {
        Entry<String, JsonElement> list = body.size() == 1 ? body.entrySet().iterator().next() : null;
        if (earlier != null && (list == null || !list.getValue().isJsonArray()
                || !earlier.member().equals(list.getKey()) || !earlier.messageBodyType().equals(messageBodyType))) {
            logger.debug("Unexpected page of {}; using the {} objects received before it", header.url,
                    earlier.items().size());
            dispatchPages(earlier);
            return null;
        }
        if (list == null || !list.getValue().isJsonArray()) {
            return body;
        }

        JsonArray items = list.getValue().getAsJsonArray();
        int pageSize = Math.max(items.size(), earlier == null ? 0 : earlier.pageSize());
        if (earlier != null) {
            earlier.items().addAll(items);
            items = earlier.items();
            body.add(list.getKey(), items);
        }

        JsonElement paging = header.paging;
        String url = header.url;
        if (paging == null || !paging.isJsonObject() || paging.getAsJsonObject().size() == 0 || url == null) {
            return body;
        }
        if (items.size() >= MAX_PAGED_OBJECTS || pagedBodies.size() >= MAX_PAGED_LISTS) {
            logger.debug("Not requesting more pages of {} after {} objects", url, items.size());
            return body;
        }

        String nextTag = PAGE_TAG_PREFIX + UUID.randomUUID();
        String requestTag = earlier != null ? earlier.requestTag() : header.clientTag;
        pagedBodies.put(nextTag, new PagedBody(messageBodyType, list.getKey(), items, pageSize,
                clock.instant().plus(PAGE_TIMEOUT), requestTag));
        logger.trace("Requesting next page of {} after {} objects", url, items.size());
        JsonObject nextPaging = paging.getAsJsonObject().deepCopy();
        // Clients in captured traffic always send a page size beside the token
        if (!nextPaging.has(MAX_RESULT_COUNT) && pageSize > 0) {
            nextPaging.addProperty(MAX_RESULT_COUNT, pageSize);
        }
        callback.sendRequest(Request.nextPage(url, nextPaging, nextTag));
        return null;
    }

    private void dispatchExpiredPages() {
        Instant now = clock.instant();
        Iterator<PagedBody> iterator = pagedBodies.values().iterator();
        while (iterator.hasNext()) {
            PagedBody pages = iterator.next();
            if (now.isAfter(pages.deadline())) {
                iterator.remove();
                logger.debug("No reply to the request for the next page; using the {} objects received",
                        pages.items().size());
                dispatchPages(pages);
            }
        }
    }

    private void dispatchPages(PagedBody pages) {
        JsonObject body = new JsonObject();
        body.add(pages.member(), pages.items());
        // Only the pages received so far, so not the complete answer to the request
        dispatchBody(pages.messageBodyType(), body, null);
    }

    private record PagedBody(String messageBodyType, String member, JsonArray items, int pageSize, Instant deadline,
            @Nullable String requestTag) {
    }

    private @Nullable <T extends AbstractMessageBody> T parseBodySingle(JsonObject messageBody, String memberName,
            Class<T> type) {
        try {
            if (messageBody.has(memberName)) {
                JsonObject jsonObject = messageBody.get(memberName).getAsJsonObject();
                @Nullable
                T obj = gson.fromJson(jsonObject, type);
                return obj;
            } else {
                logger.debug("Member name {} not found in JSON message", memberName);
                return null;
            }
        } catch (IllegalStateException | JsonSyntaxException e) {
            logger.debug("Error parsing JSON message: {}", e.getMessage());
            return null;
        }
    }

    private <T extends AbstractMessageBody> List<T> parseBodyMultiple(JsonObject messageBody, String memberName,
            Class<T> type) {
        List<T> objList = new LinkedList<>();
        try {
            if (messageBody.has(memberName)) {
                JsonArray jsonArray = messageBody.get(memberName).getAsJsonArray();

                for (JsonElement element : jsonArray) {
                    JsonObject jsonObject = element.getAsJsonObject();
                    T obj = Objects.requireNonNull(gson.fromJson(jsonObject, type));
                    objList.add(obj);
                }
                return objList;
            } else {
                logger.debug("Member name {} not found in JSON message", memberName);
                return objList;
            }
        } catch (IllegalStateException | JsonSyntaxException e) {
            logger.debug("Error parsing JSON message: {}", e.getMessage());
            return objList;
        }
    }

    private void parseOnePingResponse(JsonObject messageBody) {
        logger.debug("Ping response received");
    }

    /**
     * Parses a OneZoneStatus message body. Calls handleZoneUpdate() to dispatch zone updates.
     */
    private void parseOneZoneStatus(JsonObject messageBody) {
        ZoneStatus zoneStatus = parseBodySingle(messageBody, "ZoneStatus", ZoneStatus.class);
        if (zoneStatus != null) {
            callback.handleZoneUpdate(zoneStatus);
        }
    }

    /**
     * Parses a OneButtonStatusEvent message body. Calls handleButtonStatusEvent() to dispatch button events.
     */
    private void parseOneButtonStatusEvent(JsonObject messageBody) {
        ButtonStatus buttonStatus = parseBodySingle(messageBody, "ButtonStatus", ButtonStatus.class);
        if (buttonStatus != null) {
            callback.handleButtonStatus(buttonStatus);
        }
    }

    private void parseOneAwayStatus(JsonObject messageBody) {
        AwayStatus awayStatus = parseBodySingle(messageBody, "AwayStatus", AwayStatus.class);
        if (awayStatus != null) {
            callback.handleAwayStatus(awayStatus);
        }
    }

    private void parseOneDeviceStatus(JsonObject messageBody) {
        DeviceStatus deviceStatus = parseBodySingle(messageBody, "DeviceStatus", DeviceStatus.class);
        if (deviceStatus != null) {
            callback.handleDeviceStatus(deviceStatus);
        }
    }

    private void parseMultipleDeviceStatus(JsonObject messageBody, @Nullable String requestTag) {
        List<DeviceStatus> statuses = parseBodyMultiple(messageBody, "DeviceStatuses", DeviceStatus.class);
        if (requestTag != null && requestTag.startsWith(Request.DEVICE_STATUS_TAG_PREFIX)) {
            callback.handleDeviceStatuses(statuses);
        } else {
            // A push lists only the devices that changed, so it says nothing about the devices it leaves out
            statuses.forEach(callback::handleDeviceStatus);
        }
    }

    /**
     * Parses a MultipleAreaDefinition message body.
     */
    private void parseMultipleAreaDefinition(JsonObject messageBody) {
        logger.trace("Parsing area list");
        List<Area> areaList = parseBodyMultiple(messageBody, "Areas", Area.class);
        callback.handleMultipleAreaDefinition(areaList);
    }

    /**
     * Parses a MultipleOccupancyGroupDefinition message body.
     */
    private void parseMultipleOccupancyGroupDefinition(JsonObject messageBody) {
        logger.trace("Parsing occupancy group list");
        List<OccupancyGroup> oGroupList = parseBodyMultiple(messageBody, "OccupancyGroups", OccupancyGroup.class);
        callback.handleMultipleOccupancyGroupDefinition(oGroupList);
    }

    /**
     * Parses a MultipleOccupancyGroupStatus message body and updates occupancy status.
     */
    private void parseMultipleOccupancyGroupStatus(JsonObject messageBody) {
        logger.trace("Parsing occupancy group status list");
        List<OccupancyGroupStatus> statusList = parseBodyMultiple(messageBody, "OccupancyGroupStatuses",
                OccupancyGroupStatus.class);
        for (OccupancyGroupStatus status : statusList) {
            int groupNumber = status.getOccupancyGroup();
            if (groupNumber > 0) {
                logger.debug("OccupancyGroup: {} Status: {}", groupNumber, status.occupancyStatus);
                callback.handleGroupUpdate(groupNumber, status.occupancyStatus);
            }
        }
    }

    private void parseMultipleZoneStatus(JsonObject messageBody) {
        List<ZoneStatus> statusList = parseBodyMultiple(messageBody, "ZoneStatuses", ZoneStatus.class);
        for (ZoneStatus status : statusList) {
            logger.debug("Setting zone {} to level: {}", status.href, status.level);
            callback.handleZoneUpdate(status);
        }
    }

    private void parseMultipleZoneExpandedStatus(JsonObject messageBody) {
        List<ZoneExpanded> zoneExpandedList = parseBodyMultiple(messageBody, "ZoneExpandedStatuses",
                ZoneExpanded.class);
        callback.handleMultipleZoneExpandedUpdate(zoneExpandedList);
    }

    /**
     * Parses a MultipleDeviceDefinition message body and loads the zoneToDevice and deviceToZone maps. Also passes the
     * device data on to the discovery service and calls setBridgeProperties() with the hub's device entry.
     */
    private void parseMultipleDeviceDefinition(JsonObject messageBody) {
        List<Device> deviceList = parseBodyMultiple(messageBody, "Devices", Device.class);
        callback.handleMultipleDeviceDefinition(deviceList);
    }

    /**
     * Parse a MultipleButtonGroupDefinition message body and load the results into deviceButtonMap.
     */
    private void parseMultipleButtonGroupDefinition(JsonObject messageBody) {
        List<ButtonGroup> buttonGroupList = parseBodyMultiple(messageBody, "ButtonGroups", ButtonGroup.class);
        callback.handleMultipleButtonGroupDefinition(buttonGroupList);
    }

    private void parseOneProjectDefinition(JsonObject messageBody) {
        Project project = parseBodySingle(messageBody, "Project", Project.class);
        if (project != null) {
            callback.handleProjectDefinition(project);
        }
    }

    private void parseOneDeviceDefinition(JsonObject messageBody) {
        Device device = parseBodySingle(messageBody, "Device", Device.class);
        if (device != null) {
            callback.handleDeviceDefinition(device);
        }
    }
}
