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
package org.openhab.binding.tplinksmarthome.internal.device;

import static org.openhab.binding.tplinksmarthome.internal.TPLinkSmartHomeBindingConstants.*;

import java.io.IOException;
import java.time.Duration;
import java.time.Instant;
import java.time.InstantSource;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.openhab.binding.tplinksmarthome.internal.Commands;
import org.openhab.core.library.types.DecimalType;
import org.openhab.core.library.types.OnOffType;
import org.openhab.core.thing.ChannelUID;
import org.openhab.core.types.Command;
import org.openhab.core.types.State;
import org.openhab.core.types.UnDefType;

/**
 * TP-Link Smart Home Switch device that also has a motion sensor and an ambient light sensor.
 *
 * @author Christopher Smith - Initial contribution
 */
@NonNullByDefault
public class MotionSwitchDevice extends SwitchDevice {

    /**
     * The sensor value swings through its middle during motion, so a single reading without motion doesn't mean that
     * the motion ended.
     */
    static final Duration MOTION_HOLD_TIME = Duration.ofSeconds(10);

    private final InstantSource clock;
    private volatile Instant lastMotion = Instant.MIN;

    public MotionSwitchDevice() {
        this(InstantSource.system());
    }

    MotionSwitchDevice(final InstantSource clock) {
        this.clock = clock;
    }

    @Override
    public String getUpdateCommand() {
        return Commands.getSensorsAndSysinfo();
    }

    @Override
    public boolean handleCommand(ChannelUID channelUid, Command command) throws IOException {
        if (CHANNEL_MOTION_ENABLED.equals(channelUid.getId()) && command instanceof OnOffType onOff) {
            checkErrors(commands
                    .setMotionSensorEnabledResponse(connection.sendCommand(commands.setMotionSensorEnabled(onOff))));
            return true;
        }
        return super.handleCommand(channelUid, command);
    }

    @Override
    public void refreshedDeviceState(@Nullable DeviceState deviceState) {
        if (deviceState == null) {
            return;
        }
        if (Boolean.TRUE.equals(deviceState.getSensors().isMotionDetected())) {
            lastMotion = clock.instant();
        } else if (Boolean.FALSE.equals(deviceState.getSensors().isMotionSensorEnabled())) {
            lastMotion = Instant.MIN;
        }
    }

    /**
     * A last motion in the future means that the system clock was set back, so its age is unknown.
     */
    private boolean isMotionHeld() {
        final Instant now = clock.instant();
        final Instant motion = lastMotion;
        return !now.isBefore(motion) && now.isBefore(motion.plus(MOTION_HOLD_TIME));
    }

    @Override
    public State updateChannel(ChannelUID channelUid, DeviceState deviceState) {
        return switch (channelUid.getId()) {
            case CHANNEL_MOTION -> {
                final Boolean motion = deviceState.getSensors().isMotionDetected();
                yield motion == null ? UnDefType.UNDEF : OnOffType.from(motion || isMotionHeld());
            }
            case CHANNEL_MOTION_ENABLED -> {
                final Boolean enabled = deviceState.getSensors().isMotionSensorEnabled();
                yield enabled == null ? UnDefType.UNDEF : OnOffType.from(enabled);
            }
            case CHANNEL_LIGHT_LEVEL -> {
                final Integer lightLevel = deviceState.getSensors().getLightLevel();
                yield lightLevel == null ? UnDefType.UNDEF : new DecimalType(lightLevel);
            }
            default -> super.updateChannel(channelUid, deviceState);
        };
    }
}
