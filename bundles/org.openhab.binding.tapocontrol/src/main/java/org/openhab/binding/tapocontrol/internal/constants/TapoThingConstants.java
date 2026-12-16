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
package org.openhab.binding.tapocontrol.internal.constants;

import static org.openhab.binding.tapocontrol.internal.constants.TapoBindingSettings.BINDING_ID;

import java.util.Collections;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.openhab.core.thing.ThingTypeUID;

/**
 * The {@link TapoThingConstants} class defines thing constants, which are
 * used across the whole binding.
 *
 * @author Christian Wild - Initial contribution
 ***/
@NonNullByDefault
public class TapoThingConstants {
    public static final String DEVICE_VENDOR = "Tapo";
    public static final String DEVICE_VENDOR_KASA = "Kasa";

    /*** LIST OF SUPPORTED DEVICE NAMES ***/
    public static final String DEVICE_BRIDGE = "bridge";
    public static final String DEVICE_EP10 = "EP10";
    public static final String DEVICE_EP40 = "EP40";
    public static final String DEVICE_H100 = "H100";
    public static final String DEVICE_HS200 = "HS200";
    public static final String DEVICE_HS220 = "HS220";
    public static final String DEVICE_KP405 = "KP405";
    public static final String DEVICE_P100 = "P100";
    public static final String DEVICE_P105 = "P105";
    public static final String DEVICE_P110 = "P110";
    public static final String DEVICE_P115 = "P115";
    public static final String DEVICE_P300 = "P300";
    public static final String DEVICE_L510 = "L510";
    public static final String DEVICE_L530 = "L530";
    public static final String DEVICE_L610 = "L610";
    public static final String DEVICE_L630 = "L630";
    public static final String DEVICE_L900 = "L900";
    public static final String DEVICE_L920 = "L920";
    public static final String DEVICE_L930 = "L930";
    public static final String DEVICE_T110 = "T110";
    public static final String DEVICE_T310 = "T310";
    public static final String DEVICE_T315 = "T315";
    public static final String DEVICE_S210 = "S210";
    public static final String DEVICE_S220 = "S220";
    public static final String DEVICE_S112 = "S112";
    public static final String DEVICE_S200B = "S200B";
    public static final String DEVICE_S200D = "S200D";
    public static final String DEVICE_UNIVERSAL = "Test_Device";
    public static final String DEVICE_CAMERA = "camera";

    /*** LIST OF SUPPORTED DEVICE DESCRIPTIONS ***/
    public static final String DEVICE_DESCRIPTION_BRIDGE = "TapoControl Cloud-Login";
    public static final String DEVICE_DESCRIPTION_HUB = "SmartHub";
    public static final String DEVICE_DESCRIPTION_SOCKET = "SmartPlug";
    public static final String DEVICE_DESCRIPTION_SOCKET_STRIP = "PowerStrip";
    public static final String DEVICE_DESCRIPTION_WHITE_BULB = "White-Light-Bulb";
    public static final String DEVICE_DESCRIPTION_COLOR_BULB = "Color-Light-Bulb";
    public static final String DEVICE_DESCRIPTION_LIGHTSTRIP = "LightStrip";
    public static final String DEVICE_DESCRIPTION_SMART_CONTACT = "Smart-Contact-Sensor";
    public static final String DEVICE_DESCRIPTION_MOTION_SENSOR = "Motion-Sensor";
    public static final String DEVICE_DESCRIPTION_TEMP_SENSOR = "Temperature-Sensor";
    public static final String DEVICE_DESCRIPTION_SMART_SWITCH = "Smart-Switch";
    public static final String DEVICE_DESCRIPTION_LIGHT_SWITCH = "Light-Switch";
    public static final String DEVICE_DESCRIPTION_DIMMER_PLUG = "Dimmer-Plug";
    public static final String DEVICE_DESCRIPTION_SMART_SWITCH_Module = "Smart-Switch-Module";
    public static final String DEVICE_DESCRIPTION_SMART_BUTTON = "Smart-Button";

    /*** LIST OF SUPPORTED THING UIDS ***/
    public static final ThingTypeUID BRIDGE_THING_TYPE = new ThingTypeUID(BINDING_ID, DEVICE_BRIDGE);
    public static final ThingTypeUID EP10_THING_TYPE = new ThingTypeUID(BINDING_ID, DEVICE_EP10);
    public static final ThingTypeUID EP40_THING_TYPE = new ThingTypeUID(BINDING_ID, DEVICE_EP40);
    public static final ThingTypeUID H100_THING_TYPE = new ThingTypeUID(BINDING_ID, DEVICE_H100);
    public static final ThingTypeUID HS200_THING_TYPE = new ThingTypeUID(BINDING_ID, DEVICE_HS200);
    public static final ThingTypeUID HS220_THING_TYPE = new ThingTypeUID(BINDING_ID, DEVICE_HS220);
    public static final ThingTypeUID KP405_THING_TYPE = new ThingTypeUID(BINDING_ID, DEVICE_KP405);
    public static final ThingTypeUID P100_THING_TYPE = new ThingTypeUID(BINDING_ID, DEVICE_P100);
    public static final ThingTypeUID P105_THING_TYPE = new ThingTypeUID(BINDING_ID, DEVICE_P105);
    public static final ThingTypeUID P110_THING_TYPE = new ThingTypeUID(BINDING_ID, DEVICE_P110);
    public static final ThingTypeUID P115_THING_TYPE = new ThingTypeUID(BINDING_ID, DEVICE_P115);
    public static final ThingTypeUID P300_THING_TYPE = new ThingTypeUID(BINDING_ID, DEVICE_P300);
    public static final ThingTypeUID L510_THING_TYPE = new ThingTypeUID(BINDING_ID, DEVICE_L510);
    public static final ThingTypeUID L530_THING_TYPE = new ThingTypeUID(BINDING_ID, DEVICE_L530);
    public static final ThingTypeUID L610_THING_TYPE = new ThingTypeUID(BINDING_ID, DEVICE_L610);
    public static final ThingTypeUID L630_THING_TYPE = new ThingTypeUID(BINDING_ID, DEVICE_L630);
    public static final ThingTypeUID L900_THING_TYPE = new ThingTypeUID(BINDING_ID, DEVICE_L900);
    public static final ThingTypeUID L920_THING_TYPE = new ThingTypeUID(BINDING_ID, DEVICE_L920);
    public static final ThingTypeUID L930_THING_TYPE = new ThingTypeUID(BINDING_ID, DEVICE_L930);
    public static final ThingTypeUID UNIVERSAL_THING_TYPE = new ThingTypeUID(BINDING_ID, DEVICE_UNIVERSAL);
    public static final ThingTypeUID CAMERA_THING_TYPE = new ThingTypeUID(BINDING_ID, DEVICE_CAMERA);
    public static final ThingTypeUID S112_THING_TYPE = new ThingTypeUID(BINDING_ID, DEVICE_S112);

    /*** LIST OF SUPPORTED HUB CHILD THING UIDS ***/
    public static final ThingTypeUID T110_THING_TYPE = new ThingTypeUID(BINDING_ID, DEVICE_T110);
    public static final ThingTypeUID T310_THING_TYPE = new ThingTypeUID(BINDING_ID, DEVICE_T310);
    public static final ThingTypeUID T315_THING_TYPE = new ThingTypeUID(BINDING_ID, DEVICE_T315);
    public static final ThingTypeUID S210_THING_TYPE = new ThingTypeUID(BINDING_ID, DEVICE_S210);
    public static final ThingTypeUID S220_THING_TYPE = new ThingTypeUID(BINDING_ID, DEVICE_S220);
    public static final ThingTypeUID S200B_THING_TYPE = new ThingTypeUID(BINDING_ID, DEVICE_S200B);
    public static final ThingTypeUID S200D_THING_TYPE = new ThingTypeUID(BINDING_ID, DEVICE_S200D);

    /*** SET OF SUPPORTED UIDS ***/
    public static final Set<ThingTypeUID> SUPPORTED_BRIDGE_UIDS = Set.of(BRIDGE_THING_TYPE);
    public static final Set<ThingTypeUID> SUPPORTED_HUB_UIDS = Set.of(H100_THING_TYPE);
    public static final Set<ThingTypeUID> SUPPORTED_SOCKET_UIDS = Set.of(P100_THING_TYPE, P105_THING_TYPE,
            P110_THING_TYPE, P115_THING_TYPE, EP10_THING_TYPE);
    public static final Set<ThingTypeUID> SUPPORTED_SOCKET_STRIP_UIDS = Set.of(P300_THING_TYPE, EP40_THING_TYPE);
    public static final Set<ThingTypeUID> SUPPORTED_WHITE_BULB_UIDS = Set.of(L510_THING_TYPE, L610_THING_TYPE);
    public static final Set<ThingTypeUID> SUPPORTED_COLOR_BULB_UIDS = Set.of(L530_THING_TYPE, L630_THING_TYPE);
    public static final Set<ThingTypeUID> SUPPORTED_LIGHT_STRIP_UIDS = Set.of(L900_THING_TYPE, L920_THING_TYPE,
            L930_THING_TYPE);
    public static final Set<ThingTypeUID> SUPPORTED_HUB_CHILD_TYPES_UIDS = Set.of(T110_THING_TYPE, T310_THING_TYPE,
            T315_THING_TYPE, S210_THING_TYPE, S220_THING_TYPE, S200B_THING_TYPE, S200D_THING_TYPE);
    public static final Set<ThingTypeUID> SUPPORTED_SMART_CONTACTS = Set.of(T110_THING_TYPE);
    public static final Set<ThingTypeUID> SUPPORTED_MOTION_SENSORS = Set.of();
    public static final Set<ThingTypeUID> SUPPORTED_WEATHER_SENSORS = Set.of(T310_THING_TYPE, T315_THING_TYPE);
    public static final Set<ThingTypeUID> SUPPORTED_SMART_SWITCHES = Set.of(S210_THING_TYPE, S220_THING_TYPE);
    public static final Set<ThingTypeUID> SUPPORTED_LIGHT_SWITCH_UIDS = Set.of(HS200_THING_TYPE, HS220_THING_TYPE,
            KP405_THING_TYPE);
    public static final Set<ThingTypeUID> SUPPORTED_DIMMER_SWITCH_UIDS = Set.of(HS220_THING_TYPE, KP405_THING_TYPE);
    public static final Set<ThingTypeUID> SUPPORTED_CAMERA_UIDS = Set.of(CAMERA_THING_TYPE);
    public static final Set<ThingTypeUID> KASA_DEVICE_UIDS = Set.of(HS200_THING_TYPE, HS220_THING_TYPE, EP10_THING_TYPE,
            EP40_THING_TYPE, KP405_THING_TYPE);
    public static final Set<ThingTypeUID> SUPPORTED_SMART_SWITCH_MODULES = Set.of(S112_THING_TYPE);
    public static final Set<ThingTypeUID> SUPPORTED_SMART_BUTTONS = Set.of(S200B_THING_TYPE, S200D_THING_TYPE);

    /*** SET OF ALL SUPPORTED THINGS ***/
    public static final Set<ThingTypeUID> SUPPORTED_THING_TYPES_UIDS = Collections.unmodifiableSet(Stream
            .of(SUPPORTED_BRIDGE_UIDS, SUPPORTED_HUB_UIDS, SUPPORTED_SOCKET_UIDS, SUPPORTED_SOCKET_STRIP_UIDS,
                    SUPPORTED_WHITE_BULB_UIDS, SUPPORTED_COLOR_BULB_UIDS, SUPPORTED_LIGHT_STRIP_UIDS,
                    SUPPORTED_SMART_CONTACTS, SUPPORTED_MOTION_SENSORS, SUPPORTED_WEATHER_SENSORS,
                    SUPPORTED_SMART_SWITCHES, SUPPORTED_LIGHT_SWITCH_UIDS, SUPPORTED_CAMERA_UIDS,
                    SUPPORTED_SMART_SWITCH_MODULES, SUPPORTED_SMART_BUTTONS)
            .flatMap(Set::stream).collect(Collectors.toSet()));

    /*** THINGS WITH ENERGY DATA ***/
    public static final Set<ThingTypeUID> SUPPORTED_ENERGY_DATA_UIDS = Set.of(P110_THING_TYPE, P115_THING_TYPE);

    /*** THINGS WITH CHANNEL GROUPS ***/
    public static final Set<ThingTypeUID> CHANNEL_GROUP_THING_SET = Collections.unmodifiableSet(Stream
            .of(SUPPORTED_BRIDGE_UIDS, SUPPORTED_HUB_UIDS, SUPPORTED_SOCKET_UIDS, SUPPORTED_SOCKET_STRIP_UIDS,
                    SUPPORTED_WHITE_BULB_UIDS, SUPPORTED_COLOR_BULB_UIDS, SUPPORTED_LIGHT_STRIP_UIDS,
                    SUPPORTED_SMART_CONTACTS, SUPPORTED_MOTION_SENSORS, SUPPORTED_WEATHER_SENSORS,
                    SUPPORTED_SMART_SWITCHES, SUPPORTED_LIGHT_SWITCH_UIDS, SUPPORTED_CAMERA_UIDS,
                    SUPPORTED_SMART_SWITCH_MODULES, SUPPORTED_SMART_BUTTONS)
            .flatMap(Set::stream).collect(Collectors.toSet()));

    /*** THINGS WITH Trigger Logs ***/
    public static final Set<String> SUPPORTED_TRIGGER_LOGS = Set.of(DEVICE_S200B, DEVICE_S200D);
    public static final Integer PAGE_SIZE_TRIGGER_LOGS = 5;

    public static final String CHILD_REPRESENTATION_PROPERTY = "serialNumber";

    /*** DEVICE SETTINGS ***/
    public static final Integer BULB_MIN_COLORTEMP_EXT = 2200;
    public static final Integer BULB_MIN_COLORTEMP = 2500;
    public static final Integer BULB_MAX_COLORTEMP = 6500;

    /*** CHANNEL LISTS ***/
    // channel group actuator
    public static final String CHANNEL_GROUP_ACTUATOR = "actuator";
    public static final String CHANNEL_BRIGHTNESS = "brightness";
    public static final String CHANNEL_COLOR = "color";
    public static final String CHANNEL_COLOR_TEMP = "colorTemperature";
    public static final String CHANNEL_MODE = "mode";
    public static final String CHANNEL_OUTPUT = "output";
    public static final String CHANNEL_SWITCH = "switch";
    public static final String CHANNEL_GROUP_SMART_SWITCH_MODULE = "smartSwitchModuleS112";
    public static final String CHANNEL_ROLLERSHUTTER = "rollershutter";
    // channel group device
    public static final String CHANNEL_GROUP_DEVICE = "device";
    public static final String CHANNEL_BATTERY_LOW = "batteryLow";
    public static final String CHANNEL_ONTIME = "onTime";
    public static final String CHANNEL_OVERHEAT = "overheated";
    public static final String CHANNEL_SIGNAL_STRENGTH = "signalStrength";
    public static final String CHANNEL_WIFI_STRENGTH = "wifiSignal";
    // channel group alarm
    public static final String CHANNEL_GROUP_ALARM = "alarm";
    public static final String CHANNEL_ALARM_ACTIVE = "alarmActive";
    public static final String CHANNEL_ALARM_SOURCE = "alarmSource";
    // channel group sensor
    public static final String CHANNEL_GROUP_SENSOR = "sensor";
    public static final String CHANNEL_IS_OPEN = "isOpen";
    public static final String CHANNEL_TEMPERATURE = "currentTemp";
    public static final String CHANNEL_HUMIDITY = "currentHumidity";
    // channel group buttons
    public static final String CHANNEL_GROUP_TRIGGER_EVENTS = "triggerEvents";
    // channel group energy monitor
    public static final String CHANNEL_GROUP_ENERGY = "energy";
    public static final String CHANNEL_NRG_POWER = "actualPower";
    public static final String CHANNEL_NRG_USAGE_TODAY = "todayEnergyUsage";
    public static final String CHANNEL_NRG_RUNTIME_TODAY = "todayRuntime";
    public static final String CHANNEL_NRG_USAGE_MONTH = "monthEnergyUsage";
    public static final String CHANNEL_NRG_RUNTIME_MONTH = "monthRuntime";
    // channel group effect
    public static final String CHANNEL_GROUP_EFFECTS = "effects";
    public static final String CHANNEL_FX_BRIGHTNESS = "fxBrightness";
    public static final String CHANNEL_FX_COLORS = "fxColors";
    public static final String CHANNEL_FX_NAME = "fxName";
    // camera channel groups
    public static final String CHANNEL_GROUP_CAMERA_ALARM = "alarm";
    public static final String CHANNEL_GROUP_CAMERA_PRIVACY = "privacy";
    public static final String CHANNEL_GROUP_CAMERA_MOTION = "motionDetection";
    public static final String CHANNEL_GROUP_CAMERA_PRESETS = "presets";
    public static final String CHANNEL_GROUP_CAMERA_SYSTEM = "system";
    // camera channels
    public static final String CHANNEL_MANUAL_ALARM = "manualAlarm";
    public static final String CHANNEL_ALARM_MODE = "alarmMode";
    public static final String CHANNEL_LAST_ALARM_TYPE = "lastAlarmType";
    public static final String CHANNEL_LAST_ALARM_TIME = "lastAlarmTime";
    public static final String CHANNEL_PRIVACY_MODE = "privacyMode";
    public static final String CHANNEL_MOTION_ENABLED = "enabled";
    public static final String CHANNEL_MOTION_SENSITIVITY = "sensitivity";
    public static final String CHANNEL_GOTO_PRESET = "gotoPreset";
    public static final String CHANNEL_LED_STATUS = "ledStatus";

    /*** LIST OF PROPERTY NAMES ***/
    public static final String PROPERTY_FAMILY = "deviceFamily";
    public static final String PROPERTY_ALIAS = "alias";
    public static final String PROPERTY_LOCATION = "location";
    public static final String PROPERTY_WIFI_LEVEL = "signal-strength";

    /*** EVENT LISTS ***/
    // hub child events
    public static final String EVENT_BATTERY_LOW = "batteryIsLow";
    public static final String EVENT_CONTACT_OPENED = "contactOpened";
    public static final String EVENT_CONTACT_CLOSED = "contactClosed";
    public static final String EVENT_STATE_BATTERY_LOW = "batteryLow";
    public static final String EVENT_STATE_OPENED = "open";
    public static final String EVENT_STATE_CLOSED = "closed";
    public static final String EVENT_SINGLE_CLICK = "singleClick";
    public static final String EVENT_DOUBLE_CLICK = "doubleClick";
    public static final String EVENT_ROTATION = "rotation";
    public static final String EVENT_ROTATE_RIGHT = "rotateRight";
    public static final String EVENT_ROTATE_LEFT = "rotateLeft";
}
