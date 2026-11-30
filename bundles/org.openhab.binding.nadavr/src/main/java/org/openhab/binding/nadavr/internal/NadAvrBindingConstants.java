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
package org.openhab.binding.nadavr.internal;

import java.math.BigDecimal;
import java.util.Arrays;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.openhab.core.library.types.StringType;
import org.openhab.core.thing.ThingTypeUID;
import org.openhab.core.thing.type.ChannelGroupTypeUID;

/**
 * The {@link NadAvrBindingConstants} class defines common constants, which are
 * used across the whole binding.
 *
 * @author Dave J. Schoepel - Initial contribution
 */
@NonNullByDefault
public class NadAvrBindingConstants {

    public static final String BINDING_ID = "nadavr";

    // Thing type of NAD models without their own thing type
    public static final ThingTypeUID THING_TYPE_AVR = new ThingTypeUID(BINDING_ID, "avr");

    public static final Set<ThingTypeUID> SUPPORTED_THING_TYPE_UIDS = Stream
            .concat(Stream.of(THING_TYPE_AVR), Arrays.stream(NadModel.values()).map(NadModel::getThingTypeUID))
            .collect(Collectors.toUnmodifiableSet());

    // Channel group type of zones 2 to 4
    public static final ChannelGroupTypeUID ZONE_GROUP_TYPE = new ChannelGroupTypeUID(BINDING_ID, "zone");

    // List of thing Parameter names
    public static final String PARAMETER_HOST = "hostname";
    public static final String PARAMETER_IP_ADDRESS = "ipAddress";
    public static final String PARAMETER_MAX_ZONES = "maximumZones";
    public static final String PARAMETER_ZONE_COUNT = "zoneCount";
    public static final String PARAMETER_ENABLE_TUNER_SUPPORT = "enableTunerSupport";

    // List of all Channel ids

    public static final String CHANNEL_TUNER_BAND = "tuner#band";
    public static final String CHANNEL_TUNER_PRESET = "tuner#preset";
    public static final String CHANNEL_TUNER_PRESET_DETAIL = "tuner#preset-detail";
    public static final String CHANNEL_TUNER_AM_FREQUENCY = "tuner#am-frequency";
    public static final String CHANNEL_TUNER_FM_FREQUENCY = "tuner#fm-frequency";
    public static final String CHANNEL_TUNER_FM_MUTE = "tuner#fm-mute";
    public static final String CHANNEL_TUNER_FM_RDS_TEXT = "tuner#fm-rds-text";
    public static final String CHANNEL_TUNER_FM_RDS_NAME = "tuner#fm-rds-name";
    public static final String CHANNEL_TUNER_FM_BLEND = "tuner#fm-blend";
    public static final String CHANNEL_TUNER_XM_CHANNEL = "tuner#xm-channel";
    public static final String CHANNEL_TUNER_XM_CHANNEL_NAME = "tuner#xm-channel-name";
    public static final String CHANNEL_TUNER_XM_NAME = "tuner#xm-artist";
    public static final String CHANNEL_TUNER_XM_SONG_TITLE = "tuner#xm-song-title";
    public static final String CHANNEL_TUNER_DAB_DLS_TEXT = "tuner#dab-dls-text";
    public static final String CHANNEL_TUNER_DAB_SERVICE_NAME = "tuner#dab-service-name";

    public static final String CHANNEL_MAIN_POWER = "zone1#power";
    public static final String CHANNEL_MAIN_LISTENING_MODE = "zone1#listening-mode";
    public static final String CHANNEL_MAIN_VOLUME = "zone1#volume";
    public static final String CHANNEL_MAIN_VOLUME_DB = "zone1#volume-db";
    public static final String CHANNEL_MAIN_MUTE = "zone1#mute";
    public static final String CHANNEL_MAIN_SOURCE = "zone1#source";
    public static final String CHANNEL_MAIN_MODEL = "zone1#model";
    public static final String CHANNEL_MAIN_SLEEP = "zone1#sleep";

    public static final String CHANNEL_ZONE2_POWER = "zone2#power";
    public static final String CHANNEL_ZONE2_VOLUME = "zone2#volume";
    public static final String CHANNEL_ZONE2_VOLUME_DB = "zone2#volume-db";
    public static final String CHANNEL_ZONE2_MUTE = "zone2#mute";
    public static final String CHANNEL_ZONE2_SOURCE = "zone2#source";
    public static final String CHANNEL_ZONE2_VOLUME_FIXED_DB = "zone2#volume-fixed-db";
    public static final String CHANNEL_ZONE2_VOLUME_FIXED = "zone2#volume-fixed";
    public static final String CHANNEL_ZONE2_VOLUME_CONTROL = "zone2#volume-control";

    public static final String CHANNEL_ZONE3_VOLUME = "zone3#volume";
    public static final String CHANNEL_ZONE3_POWER = "zone3#power";
    public static final String CHANNEL_ZONE3_VOLUME_DB = "zone3#volume-db";
    public static final String CHANNEL_ZONE3_MUTE = "zone3#mute";
    public static final String CHANNEL_ZONE3_SOURCE = "zone3#source";
    public static final String CHANNEL_ZONE3_VOLUME_FIXED_DB = "zone3#volume-fixed-db";
    public static final String CHANNEL_ZONE3_VOLUME_FIXED = "zone3#volume-fixed";
    public static final String CHANNEL_ZONE3_VOLUME_CONTROL = "zone3#volume-control";

    public static final String CHANNEL_ZONE4_POWER = "zone4#power";
    public static final String CHANNEL_ZONE4_VOLUME = "zone4#volume";
    public static final String CHANNEL_ZONE4_VOLUME_DB = "zone4#volume-db";
    public static final String CHANNEL_ZONE4_MUTE = "zone4#mute";
    public static final String CHANNEL_ZONE4_SOURCE = "zone4#source";
    public static final String CHANNEL_ZONE4_VOLUME_FIXED_DB = "zone4#volume-fixed-db";
    public static final String CHANNEL_ZONE4_VOLUME_FIXED = "zone4#volume-fixed";
    public static final String CHANNEL_ZONE4_VOLUME_CONTROL = "zone4#volume-control";

    // Used to calculate Volume percentage from dB (range is -99 to 19)
    public static final BigDecimal VOLUME_DB_MIN = new BigDecimal("-99");
    public static final BigDecimal VOLUME_DB_RANGE = new BigDecimal("118");
    public static final BigDecimal ONE_HUNDRED = new BigDecimal("100");
    public static final BigDecimal VOLUME_TO_INITIALIZE_STATE = new BigDecimal("-9999");

    // NAD protocol command elements
    public static final String NAD_PREFIX_SOURCE = "Source";
    public static final String NAD_VARIABLE_NAME = "Name";
    public static final String TUNER = "Tuner";
    public static final String C427 = "C427";
    public static final StringType FM = StringType.valueOf("FM");
    public static final StringType XM = StringType.valueOf("XM");
    public static final StringType DAB = StringType.valueOf("DAB");
    public static final String NOT_SET = "Not Set";
    public static final String NAD_EQUALS_OPERATOR = "=";
    public static final String NAD_QUERY = "?";
    public static final String ZONE1 = "Main";
    public static final String ZONE2 = "Zone2";
    public static final String ZONE3 = "Zone3";
    public static final String ZONE4 = "Zone4";
    public static final String LOCAL = "Local";
    public static final String NAD_ON = "On";
    public static final String NAD_PRESET = "Preset";
}
