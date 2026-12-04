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
package org.openhab.binding.bigassfan.internal.v3;

import static org.openhab.binding.bigassfan.internal.BigAssFanBindingConstants.*;

import java.util.List;
import java.util.function.Predicate;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.openhab.binding.bigassfan.internal.v3.BafProtocol.Property;
import org.openhab.core.thing.DefaultSystemChannelTypeProvider;
import org.openhab.core.thing.type.ChannelTypeUID;

/**
 * Channels of the {@code fan-v3} thing type and the device capabilities they depend on.
 *
 * @author Uli Joergens - Initial contribution
 */
@NonNullByDefault
final class BigAssFanV3Channels {

    static final String CHANNEL_FAN_SPEED_LEVEL = "fan-speed-level";
    static final String CHANNEL_FAN_ECO = "fan-eco";
    static final String CHANNEL_FAN_RPM = "fan-rpm";
    static final String CHANNEL_LIGHT_COLOR_TEMPERATURE = "light-color-temperature";
    static final String CHANNEL_LIGHT_DIM_TO_WARM = "light-dim-to-warm";
    static final String CHANNEL_LIGHT_TARGET = "light-target";
    static final String CHANNEL_LIGHT_UVC = "light-uvc";
    static final String CHANNEL_TEMPERATURE = "temperature";
    static final String CHANNEL_HUMIDITY = "humidity";

    static final String DIRECTION_FORWARD = "FWD";
    static final String DIRECTION_REVERSE = "REV";

    /** Values of the light target channel, indexed by their protocol value. */
    static final List<String> LIGHT_TARGETS = List.of("ALL", "DOWN", "UP");

    static final String PROPERTY_DEVICE_NAME = "deviceName";
    static final String PROPERTY_UUID = "uuid";
    static final String CONFIG_HOST = "host";

    /**
     * What the device reports in its capabilities message (property 17).
     */
    record Capabilities(boolean fan, boolean downlight, boolean uplight, boolean colorTemperature, boolean temperature,
            boolean humidity, boolean occupancy, boolean ecoMode, boolean uvc) {

        /**
         * Builds the capabilities from the fields of the capabilities message. The message omits flags that are
         * false, so a missing field means the capability is absent.
         */
        static Capabilities parse(List<Property> flags) {
            boolean[] set = new boolean[16];
            for (Property flag : flags) {
                if (flag.isNumeric() && flag.field() > 0 && flag.field() < set.length) {
                    set[flag.field()] = flag.value() != 0;
                }
            }
            boolean downlight = set[BafProperties.CAP_DOWNLIGHT];
            boolean uplight = set[BafProperties.CAP_UPLIGHT];
            boolean colorTemperature = set[BafProperties.CAP_COLOR_TEMPERATURE];
            // Some fans with a downlight report only color temperature control, not the light itself
            // (observed by homebridge-bigassfans-2).
            if (!downlight && !uplight && colorTemperature) {
                downlight = true;
            }
            return new Capabilities(set[BafProperties.CAP_FAN], downlight, uplight, colorTemperature,
                    set[BafProperties.CAP_TEMPERATURE], set[BafProperties.CAP_HUMIDITY],
                    set[BafProperties.CAP_OCCUPANCY], set[BafProperties.CAP_ECO_MODE], set[BafProperties.CAP_UVC]);
        }

        boolean light() {
            return downlight || uplight;
        }
    }

    record ChannelDefinition(String id, ChannelTypeUID type, Predicate<Capabilities> supportedBy) {
    }

    private static ChannelTypeUID local(String id) {
        return new ChannelTypeUID(BINDING_ID, id);
    }

    static final List<ChannelDefinition> CHANNELS = List.of(
            new ChannelDefinition(CHANNEL_FAN_POWER, local("fan-power"), Capabilities::fan),
            new ChannelDefinition(CHANNEL_FAN_SPEED, local("fan-speed"), Capabilities::fan),
            new ChannelDefinition(CHANNEL_FAN_SPEED_LEVEL, local("fan-speed-level"), Capabilities::fan),
            new ChannelDefinition(CHANNEL_FAN_DIRECTION, local("fan-direction-control"), Capabilities::fan),
            new ChannelDefinition(CHANNEL_FAN_AUTO, local("fan-auto"), Capabilities::fan),
            new ChannelDefinition(CHANNEL_FAN_WHOOSH, local("fan-whoosh"), Capabilities::fan),
            new ChannelDefinition(CHANNEL_FAN_ECO, local("fan-eco"), Capabilities::ecoMode),
            new ChannelDefinition(CHANNEL_FAN_RPM, local("fan-rpm"), Capabilities::fan),
            new ChannelDefinition(CHANNEL_LIGHT_POWER, local("light-power"), Capabilities::light),
            new ChannelDefinition(CHANNEL_LIGHT_LEVEL, local("light-level"), Capabilities::light),
            new ChannelDefinition(CHANNEL_LIGHT_AUTO, local("light-auto"), Capabilities::light),
            new ChannelDefinition(CHANNEL_LIGHT_COLOR_TEMPERATURE,
                    DefaultSystemChannelTypeProvider.SYSTEM_CHANNEL_TYPE_UID_COLOR_TEMPERATURE_ABS,
                    Capabilities::colorTemperature),
            new ChannelDefinition(CHANNEL_LIGHT_DIM_TO_WARM, local("light-dim-to-warm"), Capabilities::light),
            new ChannelDefinition(CHANNEL_LIGHT_TARGET, local("light-target"), c -> c.downlight() && c.uplight()),
            new ChannelDefinition(CHANNEL_LIGHT_UVC, local("light-uvc"), Capabilities::uvc),
            new ChannelDefinition(CHANNEL_MOTION, local("motion"), Capabilities::occupancy),
            new ChannelDefinition(CHANNEL_TEMPERATURE,
                    DefaultSystemChannelTypeProvider.SYSTEM_CHANNEL_TYPE_UID_INDOOR_TEMPERATURE,
                    Capabilities::temperature),
            new ChannelDefinition(CHANNEL_HUMIDITY,
                    DefaultSystemChannelTypeProvider.SYSTEM_CHANNEL_TYPE_UID_ATMOSPHERIC_HUMIDITY,
                    Capabilities::humidity));

    private BigAssFanV3Channels() {
    }
}
