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
package org.openhab.binding.verisure.internal.handler;

import static org.openhab.binding.verisure.internal.VerisureBindingConstants.*;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.time.ZonedDateTime;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Set;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.openhab.binding.verisure.internal.VerisureThingConfiguration;
import org.openhab.binding.verisure.internal.dto.VerisureBaseThingDTO.Device;
import org.openhab.binding.verisure.internal.dto.VerisureBaseThingDTO.Gui;
import org.openhab.binding.verisure.internal.dto.VerisureEventLogDTO;
import org.openhab.binding.verisure.internal.dto.VerisureEventLogDTO.EventLog;
import org.openhab.binding.verisure.internal.dto.VerisureEventLogDTO.PagedList;
import org.openhab.binding.verisure.internal.session.VerisureSession;
import org.openhab.core.library.types.DecimalType;
import org.openhab.core.library.types.StringType;
import org.openhab.core.thing.Channel;
import org.openhab.core.thing.Thing;
import org.openhab.core.thing.ThingStatus;
import org.openhab.core.thing.ThingStatusInfo;
import org.openhab.core.thing.ThingTypeUID;
import org.openhab.core.types.State;
import org.openhab.core.types.UnDefType;

import com.google.gson.Gson;

/**
 * Handler for the Event Log thing type that Verisure provides.
 *
 * @author Jan Gustafsson - Initial contribution
 * @author Pauli Anttila - Date/ID parsing guards and Thing properties support
 */
@NonNullByDefault
public class VerisureEventLogThingHandler extends VerisureThingHandler<VerisureEventLogDTO> {

    public static final Set<ThingTypeUID> SUPPORTED_THING_TYPES = Set.of(THING_TYPE_EVENT_LOG);

    private final Gson gson = new Gson();
    private BigDecimal lastEventId = BigDecimal.ZERO;
    private long lastEventTime = 0;

    public VerisureEventLogThingHandler(Thing thing) {
        super(thing);
    }

    @Override
    public Class<VerisureEventLogDTO> getVerisureThingClass() {
        return VerisureEventLogDTO.class;
    }

    @Override
    public void update(VerisureEventLogDTO thing) {
        updateEventLogState(thing);
        updateCommonProperties(thing);
        updateStatus(ThingStatus.ONLINE);
    }

    @Override
    public void initialize() {
        logger.debug("initialize on thing: {}", thing.getUID());
        config = getConfigAs(VerisureThingConfiguration.class);
        applyNumberOfEvents();
        super.initialize();
    }

    @Override
    public void bridgeStatusChanged(ThingStatusInfo bridgeStatusInfo) {
        if (bridgeStatusInfo.getStatus() == ThingStatus.ONLINE) {
            applyNumberOfEvents();
        }
        super.bridgeStatusChanged(bridgeStatusInfo);
    }

    private void applyNumberOfEvents() {
        VerisureSession session = getSession();
        if (session != null) {
            logger.debug("Set number of events to fetch from API to {} for thing {}", config.getNumberOfEvents(),
                    thing.getUID());
            session.setNumberOfEvents(config.getNumberOfEvents());
        }
    }

    private void updateEventLogState(VerisureEventLogDTO eventLogJSON) {
        EventLog eventLog = eventLogJSON.getData().getInstallation().getEventLog();
        if (!eventLog.getPagedList().isEmpty()) {
            getThing().getChannels().stream().map(Channel::getUID)
                    .filter(channelUID -> isLinked(channelUID) && !CHANNEL_LAST_EVENT_TIME.equals(channelUID.getId())
                            && !CHANNEL_INSTALLATION_ID.equals(channelUID.getId())
                            && !CHANNEL_INSTALLATION_NAME.equals(channelUID.getId()))
                    .forEach(channelUID -> {
                        State state = getValue(channelUID.getId(), eventLogJSON, eventLog);
                        updateState(channelUID, state);
                    });
            updateInstallationChannels(eventLogJSON);
            if (lastEventTime != 0) {
                triggerEventChannels(eventLog);
            }
            String eventTime = eventLog.getPagedList().get(0).getEventTime();
            if (eventTime != null && !eventTime.isBlank()) {
                updateTimeStamp(eventTime, CHANNEL_LAST_EVENT_TIME);
                try {
                    lastEventTime = ZonedDateTime.parse(eventTime).toEpochSecond();
                } catch (DateTimeParseException e) {
                    logger.debug("Failed to parse event time '{}': {}", eventTime, e.getMessage());
                }
            }
        } else {
            logger.debug("Empty event log.");
        }
    }

    public State getValue(String channelId, VerisureEventLogDTO verisureEventLog, EventLog eventLog) {
        PagedList latest = eventLog.getPagedList().get(0);
        Device device = latest.getDevice();

        switch (channelId) {
            case CHANNEL_LAST_EVENT_LOCATION:
                return device != null && device.getArea() != null ? new StringType(device.getArea()) : UnDefType.NULL;
            case CHANNEL_LAST_EVENT_DEVICE_ID:
                return device != null && device.getDeviceLabel() != null ? new StringType(device.getDeviceLabel())
                        : UnDefType.NULL;
            case CHANNEL_LAST_EVENT_ID:
                String eventId = latest.getEventId();
                if (eventId != null && !eventId.isBlank()) {
                    try {
                        if (eventId.contains("-")) {
                            lastEventId = new BigDecimal(new BigInteger(eventId.replace("-", ""), 16));
                        } else {
                            lastEventId = new BigDecimal(eventId);
                        }
                        return new DecimalType(lastEventId);
                    } catch (NumberFormatException e) {
                        logger.debug("Non-numeric eventId '{}': {}", eventId, e.getMessage());
                        return UnDefType.UNDEF;
                    }
                }
                return UnDefType.NULL;
            case CHANNEL_LAST_EVENT_DEVICE_TYPE:
                Gui gui = device != null ? device.getGui() : null;
                String label = gui != null ? gui.getLabel() : null;
                return label != null ? new StringType(label) : UnDefType.NULL;
            case CHANNEL_LAST_EVENT_TYPE:
                String lastEventType = latest.getEventType();
                return lastEventType != null ? new StringType(lastEventType) : UnDefType.NULL;
            case CHANNEL_LAST_EVENT_CATEGORY:
                String lastEventCategory = latest.getEventCategory();
                return lastEventCategory != null ? new StringType(lastEventCategory) : UnDefType.NULL;
            case CHANNEL_LAST_EVENT_USER_NAME:
                String lastEventUserName = latest.getUserName();
                return lastEventUserName != null ? new StringType(lastEventUserName) : UnDefType.NULL;
            case CHANNEL_EVENT_LOG:
                return new StringType(gson.toJson(eventLog));
        }
        return UnDefType.UNDEF;
    }

    private void triggerEventChannels(EventLog eventLog) {
        List<PagedList> newEventList = new ArrayList<>(eventLog.getPagedList());
        Collections.reverse(newEventList);
        List<Event> events = new ArrayList<>();
        for (PagedList newEvent : newEventList) {
            String eventTimeString = newEvent.getEventTime();
            if (eventTimeString == null || eventTimeString.isBlank()) {
                continue;
            }
            long eventTime;
            try {
                eventTime = ZonedDateTime.parse(eventTimeString).toEpochSecond();
            } catch (DateTimeParseException e) {
                logger.debug("Skipping event with unparseable timestamp '{}': {}", eventTimeString, e.getMessage());
                continue;
            }
            if (eventTime > lastEventTime) {
                Device device = newEvent.getDevice();
                String deviceLabel = device != null ? device.getDeviceLabel() : "NA";
                events.add(new Event(deviceLabel, newEvent.getEventType(), newEvent.getEventCategory()));
            }
        }
        updateTriggerChannel(events);
    }

    @Override
    public void updateTriggerChannel(String event) {
    }
}
