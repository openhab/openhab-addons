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
package org.openhab.binding.lutron.internal.handler;

import static org.openhab.binding.lutron.internal.LutronBindingConstants.CHANNEL_LOW_BATTERY;

import java.util.List;
import java.util.Map.Entry;
import java.util.stream.Collectors;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.openhab.binding.lutron.internal.discovery.project.ComponentType;
import org.openhab.binding.lutron.internal.keypadconfig.KeypadConfigPico;
import org.openhab.core.library.types.OnOffType;
import org.openhab.core.thing.Channel;
import org.openhab.core.thing.ChannelUID;
import org.openhab.core.thing.DefaultSystemChannelTypeProvider;
import org.openhab.core.thing.Thing;
import org.openhab.core.thing.binding.builder.ChannelBuilder;
import org.openhab.core.types.Command;
import org.openhab.core.types.RefreshType;
import org.openhab.core.types.State;
import org.openhab.core.types.UnDefType;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Handler responsible for communicating with Lutron Pico keypads
 *
 * @author Bob Adair - Initial contribution
 * @author Christopher Smith - Battery status
 */
@NonNullByDefault
public class PicoKeypadHandler extends BaseKeypadHandler {

    private final Logger logger = LoggerFactory.getLogger(PicoKeypadHandler.class);

    public PicoKeypadHandler(Thing thing) {
        super(thing);
        kp = new KeypadConfigPico();
        triggerChannelTypeId = "picoButtonTrigger"; // Picos only report press and release
    }

    @Override
    protected void configureComponents(@Nullable String model) {
        String mod = model == null ? "Generic" : model;
        logger.debug("Configuring components for keypad model {}", mod);

        switch (mod) {
            case "2B":
                buttonList = kp.getComponents(mod, ComponentType.BUTTON);
                leapButtonMap = KeypadConfigPico.LEAPBUTTONS_2B;
                break;
            case "2BRL":
                buttonList = kp.getComponents(mod, ComponentType.BUTTON);
                leapButtonMap = KeypadConfigPico.LEAPBUTTONS_2BRL;
                break;
            case "3B":
                buttonList = kp.getComponents(mod, ComponentType.BUTTON);
                leapButtonMap = KeypadConfigPico.LEAPBUTTONS_3B;
                break;
            case "4B":
                buttonList = kp.getComponents(mod, ComponentType.BUTTON);
                leapButtonMap = KeypadConfigPico.LEAPBUTTONS_4B;
                break;
            default:
                logger.warn("No valid keypad model defined ({}). Assuming model 3BRL.", mod);
                // fall through
            case "Generic":
            case "3BRL":
                buttonList = kp.getComponents("3BRL", ComponentType.BUTTON);
                leapButtonMap = KeypadConfigPico.LEAPBUTTONS_3BRL;
                break;
        }
        // The handler is reinitialized when the Pico moves to another bridge, so clear a map from a LEAP bridge
        if (getBridgeHandler() instanceof LeapBridgeHandler) {
            leapButtonInverseMap = leapButtonMap.entrySet().stream()
                    .collect(Collectors.toMap(Entry::getValue, Entry::getKey));
        } else {
            leapButtonInverseMap = null;
        }
    }

    /**
     * Only a Caseta LEAP bridge reports the battery of a Pico, so the channel exists only there. Until the bridge
     * knows its system type, the channel stays as it is.
     */
    @Override
    protected List<Channel> extraChannels() {
        if (!(getBridgeHandler() instanceof LeapBridgeHandler leapBridge)) {
            return List.of();
        }
        Boolean reports = leapBridge.reportsBatteryLevels();
        if (!(reports != null ? reports : hasLowBatteryChannel())) {
            return List.of();
        }
        ChannelUID channelUID = new ChannelUID(getThing().getUID(), CHANNEL_LOW_BATTERY);
        return List.of(ChannelBuilder.create(channelUID, "Switch")
                .withType(DefaultSystemChannelTypeProvider.SYSTEM_CHANNEL_LOW_BATTERY.getUID()).build());
    }

    @Override
    public void initDeviceState() {
        if (getBridgeHandler() instanceof LeapBridgeHandler leapBridge) {
            Boolean reports = leapBridge.reportsBatteryLevels();
            if (reports != null && reports != hasLowBatteryChannel()) {
                reconfigureChannels();
            }
        }
        super.initDeviceState();
        refreshBatteryLevel();
    }

    @Override
    public void handleCommand(ChannelUID channelUID, Command command) {
        if (CHANNEL_LOW_BATTERY.equals(channelUID.getId())) {
            if (command instanceof RefreshType) {
                refreshBatteryLevel();
            }
            return;
        }
        super.handleCommand(channelUID, command);
    }

    @Override
    public void channelLinked(ChannelUID channelUID) {
        if (CHANNEL_LOW_BATTERY.equals(channelUID.getId())) {
            refreshBatteryLevel();
            return;
        }
        super.channelLinked(channelUID);
    }

    private boolean hasLowBatteryChannel() {
        return getThing().getChannel(CHANNEL_LOW_BATTERY) != null;
    }

    private void refreshBatteryLevel() {
        if (getBridgeHandler() instanceof LeapBridgeHandler leapBridge) {
            String level = leapBridge.getBatteryLevel(integrationId);
            if (level != null) {
                handleBatteryLevel(level);
            }
        }
    }

    /**
     * Updates the low battery channel from a LEAP battery level: Low, Good or Unknown.
     */
    void handleBatteryLevel(String level) {
        State state = switch (level) {
            case "Low" -> OnOffType.ON;
            case "Good" -> OnOffType.OFF;
            default -> UnDefType.UNDEF;
        };
        updateState(CHANNEL_LOW_BATTERY, state);
    }
}
