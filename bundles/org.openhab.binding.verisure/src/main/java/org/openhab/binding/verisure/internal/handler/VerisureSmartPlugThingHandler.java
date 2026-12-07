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

import java.util.List;
import java.util.Set;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.openhab.binding.verisure.internal.api.VerisureGraphQL;
import org.openhab.binding.verisure.internal.dto.VerisureSmartPlugsDTO;
import org.openhab.binding.verisure.internal.dto.VerisureSmartPlugsDTO.Smartplug;
import org.openhab.binding.verisure.internal.session.VerisureSession;
import org.openhab.core.library.types.OnOffType;
import org.openhab.core.library.types.StringType;
import org.openhab.core.thing.Channel;
import org.openhab.core.thing.ChannelUID;
import org.openhab.core.thing.Thing;
import org.openhab.core.thing.ThingStatus;
import org.openhab.core.thing.ThingTypeUID;
import org.openhab.core.types.Command;
import org.openhab.core.types.RefreshType;
import org.openhab.core.types.State;
import org.openhab.core.types.UnDefType;

/**
 * Handler for the Smart Plug Device thing type that Verisure provides.
 *
 * @author Jan Gustafsson - Initial contribution
 * @author Pauli Anttila - Raw deviceLabel mutations and Thing properties support
 */
@NonNullByDefault
public class VerisureSmartPlugThingHandler extends VerisureThingHandler<VerisureSmartPlugsDTO> {

    public static final Set<ThingTypeUID> SUPPORTED_THING_TYPES = Set.of(THING_TYPE_SMARTPLUG);

    private static final int REFRESH_DELAY_SECONDS = 10;

    public VerisureSmartPlugThingHandler(Thing thing) {
        super(thing);
    }

    @Override
    public void handleCommand(ChannelUID channelUID, Command command) {
        logger.debug("handleCommand, channel: {}, command: {}", channelUID, command);
        if (command instanceof RefreshType) {
            super.handleCommand(channelUID, command);
        } else if (CHANNEL_SMARTPLUG_STATUS.equals(channelUID.getId())) {
            scheduler.execute(() -> handleSmartPlugState(command));
        } else {
            logger.warn("Unknown command! {}", command);
        }
    }

    private void handleSmartPlugState(Command command) {
        boolean targetState;
        if (command == OnOffType.ON) {
            targetState = true;
        } else if (command == OnOffType.OFF) {
            targetState = false;
        } else {
            logger.debug("Unknown command! {}", command);
            return;
        }
        VerisureSession session = getSession();
        if (session == null) {
            return;
        }
        VerisureSmartPlugsDTO smartPlug = session.getVerisureThing(config.getDeviceId(), getVerisureThingClass());
        if (smartPlug == null) {
            return;
        }
        String deviceLabel = resolveDeviceLabel(smartPlug);
        boolean ok = session.executeMutation(
                VerisureGraphQL.smartPlugState(smartPlug.getSiteId().toString(), deviceLabel, targetState));
        if (ok) {
            scheduleImmediateRefresh(REFRESH_DELAY_SECONDS);
        }
    }

    private String resolveDeviceLabel(VerisureSmartPlugsDTO smartPlug) {
        String raw = smartPlug.getRawDeviceLabel();
        if (raw != null && !raw.isBlank()) {
            return raw;
        }
        List<Smartplug> plugs = smartPlug.getData().getInstallation().getSmartplugs();
        if (plugs != null && !plugs.isEmpty()) {
            String label = plugs.get(0).getDevice().getDeviceLabel();
            if (label != null && !label.isBlank()) {
                return label;
            }
        }
        return config.getDeviceId();
    }

    @Override
    public Class<VerisureSmartPlugsDTO> getVerisureThingClass() {
        return VerisureSmartPlugsDTO.class;
    }

    @Override
    public synchronized void update(VerisureSmartPlugsDTO thing) {
        updateSmartPlugState(thing);
        updateCommonProperties(thing);
        updateStatus(ThingStatus.ONLINE);
    }

    private void updateSmartPlugState(VerisureSmartPlugsDTO smartPlugJSON) {
        List<Smartplug> smartPlugList = smartPlugJSON.getData().getInstallation().getSmartplugs();
        if (smartPlugList != null && !smartPlugList.isEmpty()) {
            Smartplug smartplug = smartPlugList.get(0);
            String smartPlugStatus = smartplug.getCurrentState();
            if (smartPlugStatus != null) {
                getThing().getChannels().stream().map(Channel::getUID)
                        .filter(channelUID -> isLinked(channelUID) && !CHANNEL_TIMESTAMP.equals(channelUID.getId())
                                && !CHANNEL_INSTALLATION_ID.equals(channelUID.getId())
                                && !CHANNEL_INSTALLATION_NAME.equals(channelUID.getId()))
                        .forEach(channelUID -> {
                            State state = getValue(channelUID.getId(), smartplug, smartPlugStatus);
                            updateState(channelUID, state);
                        });
                updateInstallationChannels(smartPlugJSON);
            }
        } else {
            logger.debug("SmartPlugList is empty!");
        }
    }

    public State getValue(String channelId, Smartplug smartplug, String smartPlugStatus) {
        switch (channelId) {
            case CHANNEL_SMARTPLUG_STATUS:
                if ("ON".equals(smartPlugStatus)) {
                    return OnOffType.ON;
                } else if ("OFF".equals(smartPlugStatus)) {
                    return OnOffType.OFF;
                } else if ("PENDING".equals(smartPlugStatus)) {
                    logger.debug("Issuing another immediate refresh since SmartPlug status is still PENDING");
                    this.scheduleImmediateRefresh(REFRESH_DELAY_SECONDS);
                }
                break;
            case CHANNEL_LOCATION:
                String location = smartplug.getDevice().getArea();
                return location != null ? new StringType(location) : UnDefType.NULL;
            case CHANNEL_HAZARDOUS:
                return OnOffType.from(smartplug.isHazardous());
        }
        return UnDefType.UNDEF;
    }

    @Override
    public void updateTriggerChannel(String event) {
        logger.debug("SmartPlugThingHandler trigger event {}", event);
        triggerChannel(CHANNEL_SMARTPLUG_TRIGGER_CHANNEL, event);
    }
}
