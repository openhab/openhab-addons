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
package org.openhab.binding.ambeo.internal.api;

import java.util.Map;

import org.eclipse.jdt.annotation.NonNullByDefault;

/**
 * The {@link AmbeoApiConstants} class defines the endpoints, parameters, data paths and value types of the local
 * HTTP API of AMBEO soundbars.
 *
 * @author Alex Goll - Initial contribution
 */
@NonNullByDefault
public final class AmbeoApiConstants {

    public static final int REQUEST_TIMEOUT_SECONDS = 5;

    // Endpoints, relative to http://<host>:<port>
    public static final String API_BASE_PATH = "/api/";
    public static final String FUNCTION_GET_DATA = "getData";
    public static final String FUNCTION_SET_DATA = "setData";
    public static final String FUNCTION_GET_ROWS = "getRows";
    public static final String FUNCTION_MODIFY_QUEUE = "event/modifyQueue";
    public static final String FUNCTION_POLL_QUEUE = "event/pollQueue";

    // Event queue
    /** Time the device holds a poll request open while no event arrives; the API expects it in seconds. */
    public static final int EVENT_POLL_TIMEOUT_SECONDS = 30;
    /** Margin on top of the poll timeout before the HTTP request itself times out. */
    public static final int EVENT_POLL_TIMEOUT_MARGIN_SECONDS = 10;
    /** Delay before creating a queue again after it could not be created or failed right away. */
    public static final int EVENT_QUEUE_RETRY_DELAY_SECONDS = 30;
    /** Delay before polling again if the device answered without events instead of holding the poll open. */
    public static final int EVENT_POLL_IDLE_DELAY_SECONDS = 1;
    public static final String SUBSCRIPTION_TYPE_ITEM_WITH_VALUE = "itemWithValue";
    public static final String ITEM_TYPE_UPDATE = "update";

    // Query parameters
    public static final String PARAM_PATH = "path";
    public static final String PARAM_ROLES = "roles";
    public static final String PARAM_VALUE = "value";
    public static final String PARAM_FROM = "from";
    public static final String PARAM_TO = "to";
    public static final String PARAM_NO_CACHE = "_nocache";
    public static final String PARAM_SUBSCRIBE = "subscribe";
    public static final String PARAM_QUEUE_ID = "queueId";
    public static final String PARAM_TIMEOUT = "timeout";

    public static final String ROLE_ALL = "@all";
    public static final String ROLE_VALUE = "value";
    public static final String ROLE_ACTIVATE = "activate";

    // JSON fields
    public static final String FIELD_VALUE = "value";
    public static final String FIELD_ROWS = "rows";
    public static final String FIELD_TYPE = "type";
    public static final String FIELD_ID = "id";
    public static final String FIELD_TITLE = "title";
    public static final String FIELD_PATH = "path";
    public static final String FIELD_CUSTOM_NAME = "customName";
    public static final String FIELD_TARGET = "target";
    public static final String FIELD_NEXT_TARGET = "nextTarget";
    public static final String FIELD_REASON = "reason";
    public static final String FIELD_STATE = "state";
    public static final String FIELD_CONTROL = "control";
    public static final String FIELD_ITEM_TYPE = "itemType";
    public static final String FIELD_ITEM_VALUE = "itemValue";

    // Value types
    public static final String TYPE_STRING = "string_";
    public static final String TYPE_BOOL = "bool_";
    public static final String TYPE_I32 = "i32_";
    public static final String TYPE_POWER_TARGET = "powerTarget";
    public static final String TYPE_PLAY_LOGIC_DATA = "playLogicData";
    public static final String TYPE_POPCORN_INPUT_ID = "popcornInputId";
    public static final String TYPE_POPCORN_INPUT_LIST = "popcornInputList";

    // Data paths shared by all models
    public static final String PATH_PRODUCT_NAME = "settings:/system/productName";
    public static final String PATH_MACHINE_NAME = "settings:/system/machineName";
    public static final String PATH_DEVICE_NAME = "systemmanager:/deviceName";
    public static final String PATH_SERIAL_NUMBER = "settings:/system/serialNumber";
    public static final String PATH_FIRMWARE_VERSION = "ui:settings/firmwareUpdate/currentVersion";
    public static final String PATH_VOLUME = "player:volume";
    public static final String PATH_MUTE = "settings:/mediaPlayer/mute";
    public static final String PATH_POWER_TARGET = "powermanager:target";
    public static final String PATH_PLAYER_DATA = "player:player/data/value";
    public static final String PATH_PLAYER_CONTROL = "player:player/control";

    // Data paths of the AMBEO Soundbar Max
    public static final String PATH_MAX_AUDIO_INPUT = "espresso:audioInputID";
    public static final String PATH_MAX_INPUT_NAMES = "settings:/espresso/inputNames";
    public static final String PATH_MAX_INPUTS = "espresso:";
    public static final String PATH_MAX_STANDBY = "espresso:appRequestedStandby";
    public static final String PATH_MAX_ONLINE = "espresso:appRequestedOnline";

    // Data paths of the AMBEO Soundbar Plus and Mini
    public static final String PATH_POPCORN_SELECTED_INPUT = "popcorn:inputChange/selected";
    public static final String PATH_POPCORN_INPUTS = "ui:/inputs";
    public static final String PATH_POPCORN_INPUT_PREFIX = "ui:/inputs/";
    public static final String PATH_POPCORN_INPUT_LIST = "settings:/popcorn/ui/input/inputList";
    public static final String PATH_POPCORN_POWER_TARGET_REQUEST = "powermanager:targetRequest";
    public static final String PATH_POPCORN_MULTI_PURPOSE_BUTTON = "popcorn:multiPurposeButtonActivate";

    public static final int MAX_INPUT_ROWS = 20;
    public static final int POPCORN_INPUT_ROWS = 10;

    // Values
    public static final String POWER_TARGET_STANDBY = "networkStandby";
    public static final String POWER_TARGET_ONLINE = "online";
    public static final String POWER_TARGET_NONE = "none";
    public static final String POWER_REASON_USER_ACTIVITY = "userActivity";
    public static final String PLAYER_STATE_PLAYING = "playing";
    public static final String PLAYER_STATE_PAUSED = "paused";
    public static final String PLAYER_STATE_STOPPED = "stopped";
    public static final String CONTROL_PLAY = "play";
    public static final String CONTROL_PAUSE = "pause";
    public static final String CONTROL_NEXT = "next";
    public static final String CONTROL_PREVIOUS = "previous";

    public static final String PRODUCT_NAME_MAX = "AMBEO Soundbar Max";
    public static final String PRODUCT_NAME_PLUS = "AMBEO Soundbar Plus";
    public static final String PRODUCT_NAME_MINI = "AMBEO Soundbar Mini";

    /** Chinese variant of the Max, which offers QPlay instead of the cast services. */
    public static final String MACHINE_NAME_MAX_CHINA = "stream810ambeobarcn";

    /** Input IDs of the Max, keyed by the lower case input title the device reports. */
    public static final Map<String, Integer> MAX_INPUT_IDS = Map.ofEntries(Map.entry("hdmi1", 0), Map.entry("hdmi2", 1),
            Map.entry("hdmi3", 2), Map.entry("hdmiarc", 3), Map.entry("bluetooth", 4), Map.entry("googlecast", 5),
            Map.entry("upnp", 6), Map.entry("optical", 7), Map.entry("aux", 8), Map.entry("spotify", 9),
            Map.entry("tidal", 14));
    public static final Map<String, Integer> MAX_CHINA_INPUT_IDS = Map.ofEntries(Map.entry("hdmi1", 0),
            Map.entry("hdmi2", 1), Map.entry("hdmi3", 2), Map.entry("hdmiarc", 3), Map.entry("bluetooth", 4),
            Map.entry("upnp", 6), Map.entry("optical", 7), Map.entry("aux", 8), Map.entry("qplay", 10));

    /** Streaming sources of the Plus and Mini which are reported as current input but cannot be selected. */
    public static final Map<String, String> POPCORN_STREAMING_SOURCES = Map.of("airplay", "AirPlay", "googlecast",
            "Google Cast");

    private AmbeoApiConstants() {
    }
}
