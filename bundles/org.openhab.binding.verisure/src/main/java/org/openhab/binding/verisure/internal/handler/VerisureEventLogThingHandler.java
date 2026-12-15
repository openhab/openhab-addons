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
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.openhab.binding.verisure.internal.VerisureSession;
import org.openhab.binding.verisure.internal.VerisureThingConfiguration;
import org.openhab.binding.verisure.internal.dto.VerisureBaseThingDTO.Device;
import org.openhab.binding.verisure.internal.dto.VerisureBaseThingDTO.Gui;
import org.openhab.binding.verisure.internal.dto.VerisureEventLogDTO;
import org.openhab.binding.verisure.internal.dto.VerisureEventLogDTO.EventLog;
import org.openhab.binding.verisure.internal.dto.VerisureEventLogDTO.PagedList;
import org.openhab.core.library.types.DecimalType;
import org.openhab.core.library.types.StringType;
import org.openhab.core.thing.Channel;
import org.openhab.core.thing.Thing;
import org.openhab.core.thing.ThingStatus;
import org.openhab.core.thing.ThingStatusInfo;
import org.openhab.core.thing.ThingTypeUID;
import org.openhab.core.types.State;
import org.openhab.core.types.UnDefType;

/**
 * Handler for the Event Log thing type that Verisure provides.
 *
 * @author Jan Gustafsson - Initial contribution
 *
 */
@NonNullByDefault
public class VerisureEventLogThingHandler extends VerisureThingHandler<VerisureEventLogDTO> {

    private BigDecimal lastEventId = BigDecimal.ZERO;
    private long lastEventTime = 0;

    public static final Set<ThingTypeUID> SUPPORTED_THING_TYPES = Set.of(THING_TYPE_EVENT_LOG);

    public VerisureEventLogThingHandler(Thing thing) {
        super(thing);
    }

    @Override
    public Class<VerisureEventLogDTO> getVerisureThingClass() {
        return VerisureEventLogDTO.class;
    }

    @Override
    public synchronized void update(VerisureEventLogDTO thing) {
        updateEventLogState(thing);
        updateStatus(ThingStatus.ONLINE);
    }

    @Override
    public void initialize() {
        logger.debug("initialize on thing: {}", thing);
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
                    thing);
            session.setNumberOfEvents(config.getNumberOfEvents());
        }
    }

    private void updateEventLogState(VerisureEventLogDTO eventLogJSON) {
        EventLog eventLog = eventLogJSON.getData().getInstallation().getEventLog();
        if (!eventLog.getPagedList().isEmpty()) {
            // The last-event-time channel is handled separately via updateTimeStamp(), so exclude it from the
            // generic loop to avoid setting it to UNDEF and then immediately overwriting it with the timestamp,
            // which would produce two state updates/events per refresh.
            getThing().getChannels().stream().map(Channel::getUID)
                    .filter(channelUID -> isLinked(channelUID) && !CHANNEL_LAST_EVENT_TIME.equals(channelUID.getId()))
                    .forEach(channelUID -> {
                        State state = getValue(channelUID.getId(), eventLogJSON, eventLog);
                        updateState(channelUID, state);
                    });
            updateInstallationChannels(eventLogJSON);
            // Trigger event channels before lastEventTime is updated below, so that events newer than the
            // previous refresh are detected. Skipped on the first refresh (lastEventTime == 0) to avoid
            // flooding trigger channels on startup.
            if (lastEventTime != 0) {
                triggerEventChannels(eventLog);
            }
            String eventTime = eventLogJSON.getData().getInstallation().getEventLog().getPagedList().get(0)
                    .getEventTime();
            if (eventTime != null) {
                updateTimeStamp(eventTime, CHANNEL_LAST_EVENT_TIME);
                lastEventTime = ZonedDateTime.parse(eventTime).toEpochSecond();
            }
        } else {
            logger.debug("Empty event log.");
        }
    }

    public State getValue(String channelId, VerisureEventLogDTO verisureEventLog, EventLog eventLog) {
        Device device = eventLog.getPagedList().get(0).getDevice();

        switch (channelId) {
            case CHANNEL_LAST_EVENT_LOCATION:
                return device != null && device.getArea() != null ? new StringType(device.getArea()) : UnDefType.NULL;
            case CHANNEL_LAST_EVENT_DEVICE_ID:
                return device != null && device.getDeviceLabel() != null ? new StringType(device.getDeviceLabel())
                        : UnDefType.NULL;
            case CHANNEL_LAST_EVENT_ID:
                String eventId = eventLog.getPagedList().get(0).getEventId();
                if (eventId != null) {
                    if (eventId.contains("-")) {
                        eventId = eventId.replace("-", "");
                        lastEventId = new BigDecimal(new BigInteger(eventId, 16));
                    } else {
                        lastEventId = new BigDecimal(eventId);
                    }
                    return new DecimalType(lastEventId);
                } else {
                    return UnDefType.NULL;
                }
            case CHANNEL_LAST_EVENT_DEVICE_TYPE:
                Gui gui = device != null ? device.getGui() : null;
                String label = gui != null ? gui.getLabel() : null;
                return label != null ? new StringType(label) : UnDefType.NULL;
            case CHANNEL_LAST_EVENT_TYPE:
                String lastEventType = eventLog.getPagedList().get(0).getEventType();
                return lastEventType != null ? new StringType(lastEventType) : UnDefType.NULL;
            case CHANNEL_LAST_EVENT_CATEGORY:
                String lastEventCategory = eventLog.getPagedList().get(0).getEventCategory();
                return lastEventCategory != null ? new StringType(lastEventCategory) : UnDefType.NULL;
            case CHANNEL_LAST_EVENT_USER_NAME:
                String lastEventUserName = eventLog.getPagedList().get(0).getUserName();
                return lastEventUserName != null ? new StringType(lastEventUserName) : UnDefType.NULL;
            case CHANNEL_EVENT_LOG:
                String eventLogJSON = gson.toJson(eventLog);
                return eventLogJSON != null ? new StringType(eventLogJSON) : UnDefType.NULL;
        }
        return UnDefType.UNDEF;
    }

    private void triggerEventChannels(EventLog eventLog) {
        List<PagedList> newEventList = eventLog.getPagedList().stream().collect(Collectors.toList());
        Collections.reverse(newEventList);
        ArrayList<Event> events = new ArrayList<>();
        for (PagedList newEvent : newEventList) {
            String eventTimeString = newEvent.getEventTime();
            if (eventTimeString == null) {
                logger.debug("Event-Time is null: {}", newEvent);
                continue;
            }
            long eventTime = ZonedDateTime.parse(eventTimeString).toEpochSecond();
            logger.trace("Event time: {} Last Event time: {}", eventTime, lastEventTime);
            if (eventTime > lastEventTime) {
                logger.debug("Create event {} for event time {}", newEvent.getEventType(), eventTime);
                Event event;
                Device device = newEvent.getDevice();
                if (device != null) {
                    event = new Event(device.getDeviceLabel(), newEvent.getEventType(), newEvent.getEventCategory());
                } else {
                    event = new Event("NA", newEvent.getEventType(), newEvent.getEventCategory());
                }
                events.add(event);
            }
        }
        updateTriggerChannel(events);
    }

    @Override
    public void updateTriggerChannel(String event) {
    }
}
