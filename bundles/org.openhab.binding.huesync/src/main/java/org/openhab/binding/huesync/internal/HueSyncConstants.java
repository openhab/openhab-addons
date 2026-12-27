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
package org.openhab.binding.huesync.internal;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.openhab.core.thing.ThingTypeUID;

/**
 * The {@link HueSyncConstants} class defines common constants, which are
 * used across the whole binding.
 *
 * @author Patrik Gfeller - Initial contribution
 * @author Rouven Weiler - Added device information, command, intensity, and background lighting channel support
 */
@NonNullByDefault
public class HueSyncConstants {

    public static class ENDPOINTS {
        public static final String DEVICE = "device";
        public static final String REGISTRATIONS = "registrations";
        public static final String HDMI = "hdmi";
        public static final String EXECUTION = "execution";
        public static final String WIFI = "wifi";

        public static class DATA {
            public static final String MODE = "mode";
            public static final String SYNCACTIVE = "syncActive";
            public static final String HDMIACTIVE = "hdmiActive";
            public static final String HDMISOURCE = "hdmiSource";
            public static final String BRIGHTNESS = "brightness";
            public static final String INTENSITY = "intensity";

            public static class GAME {
                public static final String ROOT = "game";
                public static final String INTENSITY = "intensity";
                public static final String BACKGROUNDLIGHTING = "backgroundLighting";
            }

            public static class MUSIC {
                public static final String ROOT = "music";
                public static final String INTENSITY = "intensity";
                public static final String PALETTE = "palette";
            }

            public static class VIDEO {
                public static final String ROOT = "video";
                public static final String INTENSITY = "intensity";
                public static final String BACKGROUNDLIGHTING = "backgroundLighting";
            }

            public static class WIFI {
                public static final String ROOT = "wifi";
                public static final String SSID = "ssid";
                public static final String STRENGTH = "strength";
            }
        }
    }

    public static class CHANNELS {
        public static class DEVICE {
            public static class INFORMATION {
                public static final String APILEVEL = "device-information#apilevel";
                public static final String FIRMWARE = "device-firmware#firmware";
                public static final String FIRMWARE_AVAILABLE = "device-firmware#available-firmware";
                public static final String IPADDRESS = "device-information#ipaddress";
                public static final String NAME = "device-information#name";
                public static final String TYPE = "device-information#type";
                public static final String UNIQUEID = "device-information#uniqueid";
                public static final String WIFISTATE = "device-information#wifistate";

                public static class WIFI {
                    public static final String STRENGTH = "device-information#wifi-strength";
                }
            }
        }

        public static class COMMANDS {
            public static final String MODE = "device-commands#mode";
            public static final String SYNCACTIVE = "device-commands#sync-active";
            public static final String HDMIACTIVE = "device-commands#hdmi-active";
            public static final String HDMISOURCE = "device-commands#hdmi-source";
            public static final String BRIGHTNESS = "device-commands#brightness";
            public static final String POWER = "device-commands#power";
            public static final String INTENSITY = "device-commands#intensity";
            public static final String BRIGHTNESS_DIMMER = "device-commands#brightness-dimmer";

            public static class GAME {
                public static final String INTENSITY = "device-commands#game-intensity";
                public static final String BACKGROUNDLIGHTING = "device-commands#game-backgroundlighting";
            }

            public static class MUSIC {
                public static final String INTENSITY = "device-commands#music-intensity";
                public static final String PALETTE = "device-commands#music-palette";
            }

            public static class VIDEO {
                public static final String INTENSITY = "device-commands#video-intensity";
                public static final String BACKGROUNDLIGHTING = "device-commands#video-backgroundlighting";
            }
        }

        public static class HDMI {
            public static final HdmiChannels IN_1 = new HdmiChannels("device-hdmi-in-1#name", "device-hdmi-in-1#type",
                    "device-hdmi-in-1#mode", "device-hdmi-in-1#status");
            public static final HdmiChannels IN_2 = new HdmiChannels("device-hdmi-in-2#name", "device-hdmi-in-2#type",
                    "device-hdmi-in-2#mode", "device-hdmi-in-2#status");
            public static final HdmiChannels IN_3 = new HdmiChannels("device-hdmi-in-3#name", "device-hdmi-in-3#type",
                    "device-hdmi-in-3#mode", "device-hdmi-in-3#status");
            public static final HdmiChannels IN_4 = new HdmiChannels("device-hdmi-in-4#name", "device-hdmi-in-4#type",
                    "device-hdmi-in-4#mode", "device-hdmi-in-4#status");

            public static final HdmiChannels OUT = new HdmiChannels("device-hdmi-out#name", "device-hdmi-out#type",
                    "device-hdmi-out#mode", "device-hdmi-out#status");
        }
    }

    public static final String APPLICATION_NAME = "openHAB";

    /** Minimal API Version required. Only apiLevel >= 7 is supported. */
    public static final Integer MINIMAL_API_VERSION = 7;

    public static final String BINDING_ID = "huesync";
    public static final String THING_TYPE_ID = "box";
    public static final ThingTypeUID THING_TYPE_UID = new ThingTypeUID(BINDING_ID, THING_TYPE_ID);

    public static final String PARAMETER_HOST = "host";
    public static final String PARAMETER_PORT = "port";

    public static final String REGISTRATION_ID = "registrationId";
    public static final String API_TOKEN = "apiAccessToken";
}
