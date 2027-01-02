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

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.Iterator;
import java.util.LinkedList;
import java.util.List;
import java.util.Map;
import java.util.Map.Entry;
import java.util.UUID;
import java.util.function.Supplier;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.openhab.binding.lutron.internal.protocol.leap.dto.Area;
import org.openhab.binding.lutron.internal.protocol.leap.dto.AwayStatus;
import org.openhab.binding.lutron.internal.protocol.leap.dto.ButtonGroup;
import org.openhab.binding.lutron.internal.protocol.leap.dto.ButtonStatus;
import org.openhab.binding.lutron.internal.protocol.leap.dto.Device;
import org.openhab.binding.lutron.internal.protocol.leap.dto.DeviceStatus;
import org.openhab.binding.lutron.internal.protocol.leap.dto.ExceptionDetail;
import org.openhab.binding.lutron.internal.protocol.leap.dto.Header;
import org.openhab.binding.lutron.internal.protocol.leap.dto.OccupancyGroup;
import org.openhab.binding.lutron.internal.protocol.leap.dto.OccupancyGroupStatus;
import org.openhab.binding.lutron.internal.protocol.leap.dto.Project;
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
            JsonElement root = JsonParser.parseString(msg);
            if (!root.isJsonObject()) {
                logger.debug("Ignoring message that is not a JSON object: {}", msg);
                return;
            }
            JsonObject message = root.getAsJsonObject();

            String communiqueType = stringMember(message, "CommuniqueType");
            if (communiqueType == null) {
                logger.debug("No CommuniqueType found in message: {}", msg);
                return;
            }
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
            JsonObject header = objectMember(message, "Header");
            if (header == null) {
                logger.debug("Exception response received without a header");
                return;
            }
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
            JsonObject header = objectMember(message, "Header");
            if (header == null) {
                logger.debug("No Header found in message");
                return;
            }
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

            String messageBodyType = stringMember(header, "MessageBodyType");
            JsonObject body = objectMember(message, "Body");
            if (messageBodyType == null || body == null) {
                logger.debug("No MessageBodyType or Body found in message");
                if (earlier != null) {
                    dispatchPages(earlier);
                } else if (pageable && !(Request.AREA_URL.equals(headerObj.url)
                        && Header.STATUS_NO_CONTENT.equalsIgnoreCase(statusCode))) { // no areas, not unreadable ones
                    reportUnreadableResponse(headerObj.url, messageBodyType);
                }
                return;
            }
            logger.trace("MessageBodyType: {}", messageBodyType);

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
                List<Device> thisDevice = parseBodyMultiple(body, "Devices", Device.class);
                if (thisDevice != null) {
                    callback.handleThisDeviceDefinition(thisDevice);
                }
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
     * Reports a final response without a usable body like one whose content cannot be read, because the bridge handler
     * waits for some of them.
     */
    private void reportUnreadableResponse(@Nullable String url, @Nullable String messageBodyType) {
        if (Request.THIS_DEVICE_URL.equals(url)) {
            return; // not the full device list
        }
        if (Request.PROJECT_URL.equals(url) || "OneProjectDefinition".equals(messageBodyType)) {
            callback.handleUnreadableProjectDefinition();
        } else if (Request.DEVICE_URL.equals(url) || Request.OTHER_DEVICES_URL.equals(url)
                || "MultipleDeviceDefinition".equals(messageBodyType)) {
            callback.handleUnreadableDeviceDefinition();
        } else if (Request.BUTTON_GROUP_URL.equals(url) || "MultipleButtonGroupDefinition".equals(messageBodyType)) {
            callback.handleUnreadableButtonGroupDefinition();
        } else if (Request.AREA_URL.equals(url) || "MultipleAreaDefinition".equals(messageBodyType)) {
            callback.handleUnreadableAreaDefinition();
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

    private static @Nullable String stringMember(JsonObject object, String memberName) {
        JsonElement element = object.get(memberName);
        if (element != null && element.isJsonPrimitive() && element.getAsJsonPrimitive().isString()) {
            return element.getAsString();
        }
        return null;
    }

    private static @Nullable JsonObject objectMember(JsonObject object, String memberName) {
        JsonElement element = object.get(memberName);
        return element != null && element.isJsonObject() ? element.getAsJsonObject() : null;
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

    /**
     * Parses the objects of a list member. An entry that cannot be read is skipped, or replaced by
     * {@code placeholder} if one is given, so that it does not lose the entries after it.
     *
     * @return the objects, or null if the member is missing, is not a list, or has entries but none that can be read
     */
    private <T extends AbstractMessageBody> @Nullable List<T> parseBodyMultiple(JsonObject messageBody,
            String memberName, Class<T> type, @Nullable Supplier<T> placeholder) {
        JsonElement member = messageBody.get(memberName);
        if (member == null || !member.isJsonArray()) {
            logger.debug("Member {} missing or not a list in JSON message", memberName);
            return null;
        }
        List<T> objList = new LinkedList<>();
        for (JsonElement element : member.getAsJsonArray()) {
            @Nullable
            T obj = null;
            if (element.isJsonObject()) {
                try {
                    obj = gson.fromJson(element, type);
                } catch (JsonParseException | IllegalStateException e) {
                    logger.debug("Error parsing JSON message: {}", e.getMessage());
                }
            }
            if (obj == null && placeholder != null) {
                obj = placeholder.get();
            }
            if (obj == null) {
                logger.debug("Ignoring unreadable entry in {}: {}", memberName, element);
            } else {
                objList.add(obj);
            }
        }
        if (objList.isEmpty() && !member.getAsJsonArray().isEmpty()) {
            logger.debug("No entry of {} could be read", memberName);
            return null;
        }
        return objList;
    }

    private <T extends AbstractMessageBody> @Nullable List<T> parseBodyMultiple(JsonObject messageBody,
            String memberName, Class<T> type) {
        return parseBodyMultiple(messageBody, memberName, type, null);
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
        if (statuses == null) {
            return;
        }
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
        if (areaList != null) {
            callback.handleMultipleAreaDefinition(areaList);
        } else {
            callback.handleUnreadableAreaDefinition();
        }
    }

    /**
     * Parses a MultipleOccupancyGroupDefinition message body.
     */
    private void parseMultipleOccupancyGroupDefinition(JsonObject messageBody) {
        logger.trace("Parsing occupancy group list");
        List<OccupancyGroup> oGroupList = parseBodyMultiple(messageBody, "OccupancyGroups", OccupancyGroup.class);
        if (oGroupList != null) {
            callback.handleMultipleOccupancyGroupDefinition(oGroupList);
        }
    }

    /**
     * Parses a MultipleOccupancyGroupStatus message body and updates occupancy status.
     */
    private void parseMultipleOccupancyGroupStatus(JsonObject messageBody) {
        logger.trace("Parsing occupancy group status list");
        List<OccupancyGroupStatus> statusList = parseBodyMultiple(messageBody, "OccupancyGroupStatuses",
                OccupancyGroupStatus.class);
        if (statusList == null) {
            return;
        }
        for (OccupancyGroupStatus status : statusList) {
            int groupNumber = status.getOccupancyGroup();
            String occupancyStatus = status.occupancyStatus;
            if (groupNumber > 0 && occupancyStatus != null) {
                logger.debug("OccupancyGroup: {} Status: {}", groupNumber, occupancyStatus);
                callback.handleGroupUpdate(groupNumber, occupancyStatus);
            } else {
                logger.debug("Ignoring occupancy group status without a group or status: {}", status.href);
            }
        }
    }

    private void parseMultipleZoneStatus(JsonObject messageBody) {
        List<ZoneStatus> statusList = parseBodyMultiple(messageBody, "ZoneStatuses", ZoneStatus.class);
        if (statusList == null) {
            return;
        }
        for (ZoneStatus status : statusList) {
            logger.debug("Setting zone {} to level: {}", status.href, status.level);
            callback.handleZoneUpdate(status);
        }
    }

    private void parseMultipleZoneExpandedStatus(JsonObject messageBody) {
        List<ZoneExpanded> zoneExpandedList = parseBodyMultiple(messageBody, "ZoneExpandedStatuses",
                ZoneExpanded.class);
        if (zoneExpandedList != null) {
            callback.handleMultipleZoneExpandedUpdate(zoneExpandedList);
        }
    }

    /**
     * Parses a MultipleDeviceDefinition message body and loads the zoneToDevice and deviceToZone maps. Also passes the
     * device data on to the discovery service and calls setBridgeProperties() with the hub's device entry.
     */
    private void parseMultipleDeviceDefinition(JsonObject messageBody) {
        List<Device> deviceList = parseBodyMultiple(messageBody, "Devices", Device.class);
        // Entries without a device number, such as {}, tell no more than unreadable ones
        if (deviceList != null
                && (deviceList.isEmpty() || deviceList.stream().anyMatch(device -> device.getDevice() > 0))) {
            callback.handleMultipleDeviceDefinition(deviceList);
        } else {
            callback.handleUnreadableDeviceDefinition();
        }
    }

    /**
     * Parse a MultipleButtonGroupDefinition message body and load the results into deviceButtonMap. A group that
     * cannot be read is passed on as a group with no parent device and no buttons, so that the button numbering it
     * may affect is not trusted.
     */
    private void parseMultipleButtonGroupDefinition(JsonObject messageBody) {
        List<ButtonGroup> buttonGroupList = parseBodyMultiple(messageBody, "ButtonGroups", ButtonGroup.class,
                ButtonGroup::new);
        if (buttonGroupList != null) {
            callback.handleMultipleButtonGroupDefinition(buttonGroupList);
        } else {
            callback.handleUnreadableButtonGroupDefinition();
        }
    }

    private void parseOneProjectDefinition(JsonObject messageBody) {
        Project project = parseBodySingle(messageBody, "Project", Project.class);
        if (project != null) {
            callback.handleProjectDefinition(project);
        } else {
            callback.handleUnreadableProjectDefinition();
        }
    }

    private void parseOneDeviceDefinition(JsonObject messageBody) {
        Device device = parseBodySingle(messageBody, "Device", Device.class);
        if (device != null) {
            callback.handleDeviceDefinition(device);
        }
    }
}
