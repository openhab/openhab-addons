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

import java.util.ArrayList;
import java.util.List;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.openhab.binding.lutron.internal.KeypadComponent;
import org.openhab.binding.lutron.internal.discovery.project.ComponentType;
import org.openhab.binding.lutron.internal.handler.LeapBridgeHandler.KeypadButton;
import org.openhab.binding.lutron.internal.protocol.DeviceCommand;
import org.openhab.binding.lutron.internal.protocol.lip.LutronCommandType;
import org.openhab.binding.lutron.internal.protocol.lip.TargetType;
import org.openhab.core.thing.Thing;
import org.openhab.core.thing.ThingStatus;
import org.openhab.core.thing.ThingStatusDetail;

/**
 * Handler for a keypad of a RadioRA 3, HomeWorks QSX or Athena processor. Its buttons and LEDs come from the
 * expanded button groups that the processor reports, so it needs no model. Button N is the N-th button in the order
 * of the processor's button numbers, and LED N belongs to button N.
 *
 * @author Christopher Smith - Initial contribution
 */
@NonNullByDefault
public class LeapKeypadHandler extends BaseKeypadHandler {
    /** LED components are numbered from this offset plus the index of their button */
    public static final int LED_COMPONENT_OFFSET = 100;

    private record Component(int id, String channel, String description,
            ComponentType type) implements KeypadComponent {
    }

    public LeapKeypadHandler(Thing thing) {
        super(thing);
        commandTargetType = TargetType.LEAPKEYPAD;
    }

    @Override
    public void initialize() {
        // The bridge files the handler under this ID, and finds it there when the buttons arrive
        if (getThing().getConfiguration().get("integrationId") instanceof Number id) {
            integrationId = id.intValue();
        }
        if (needsProcessor()) {
            return;
        }
        if (awaitingButtons()) {
            // Keep the channels until the processor has reported the keypad's buttons, which calls buttonsChanged()
            updateStatus(ThingStatus.UNKNOWN, "Awaiting the keypad's buttons from the bridge");
            return;
        }
        super.initialize();
    }

    @Override
    public void initDeviceState() {
        if (needsProcessor()) {
            return;
        }
        if (awaitingButtons()) {
            updateStatus(ThingStatus.UNKNOWN, "Awaiting the keypad's buttons from the bridge");
            return;
        }
        super.initDeviceState();
    }

    /**
     * Sets the status and returns true if the bridge is a Caseta or RA2 Select bridge, which reports no keypad buttons.
     */
    private boolean needsProcessor() {
        if (getBridgeHandler() instanceof LeapBridgeHandler leapBridge && leapBridge.isKnownNonProcessor()) {
            updateStatus(ThingStatus.OFFLINE, ThingStatusDetail.CONFIGURATION_ERROR,
                    "@text/offline.config-error-needs-processor");
            return true;
        }
        return false;
    }

    private boolean awaitingButtons() {
        return getBridgeHandler() instanceof LeapBridgeHandler leapBridge
                && getThing().getConfiguration().get("integrationId") instanceof Number id
                && leapBridge.getKeypadButtons(id.intValue()).isEmpty();
    }

    @Override
    protected void configureComponents(@Nullable String model) {
        List<KeypadButton> buttons = getBridgeHandler() instanceof LeapBridgeHandler leapBridge
                ? leapBridge.getKeypadButtons(integrationId)
                : List.of();
        List<KeypadComponent> newButtons = new ArrayList<>();
        List<KeypadComponent> newLeds = new ArrayList<>();
        for (int index = 1; index <= buttons.size(); index++) {
            KeypadButton button = buttons.get(index - 1);
            newButtons.add(new Component(index, "button" + index, button.label(), ComponentType.BUTTON));
            if (button.led() > 0) {
                newLeds.add(new Component(LED_COMPONENT_OFFSET + index, "led" + index, button.label() + " LED",
                        ComponentType.LED));
            }
        }
        buttonList = newButtons;
        ledList = newLeds;
    }

    @Override
    protected boolean isLed(int id) {
        return id > LED_COMPONENT_OFFSET;
    }

    @Override
    protected boolean isButton(int id) {
        return id >= 1 && id <= LED_COMPONENT_OFFSET;
    }

    @Override
    protected boolean isCCI(int id) {
        return false;
    }

    /**
     * Called by the bridge when it has read the keypad's buttons, which can happen after the handler initialized.
     */
    /**
     * Called on the bridge's reader thread when the processor reports new buttons for the keypad.
     */
    void buttonsChanged() {
        // Rebuild the channels on the handler's own thread, so the reader thread does not call framework code
        scheduler.execute(() -> {
            if (isInitialized()) {
                initialize();
            }
        });
    }

    @Override
    public void handleUpdate(LutronCommandType type, String... parameters) {
        // The bridge reports an LED by the index of its button
        if (type == LutronCommandType.DEVICE && parameters.length >= 3
                && DeviceCommand.ACTION_LED_STATE.toString().equals(parameters[1])) {
            try {
                int led = LED_COMPONENT_OFFSET + Integer.parseInt(parameters[0]);
                super.handleUpdate(type, String.valueOf(led), parameters[1], parameters[2]);
            } catch (NumberFormatException e) {
                return;
            }
        } else {
            super.handleUpdate(type, parameters);
        }
    }
}
