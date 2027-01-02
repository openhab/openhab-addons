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
package org.openhab.binding.immich.internal;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.openhab.core.thing.ThingTypeUID;

/**
 * The {@link ImmichBindingConstants} class defines common constants, which are
 * used across the whole binding.
 *
 * @author Zachary Christiansen - Initial contribution
 */
@NonNullByDefault
public class ImmichBindingConstants {

    public static final String BINDING_ID = "immich";

    public static final ThingTypeUID THING_TYPE_SERVER = new ThingTypeUID(BINDING_ID, "server");
    public static final ThingTypeUID THING_TYPE_MEMORIES = new ThingTypeUID(BINDING_ID, "memories");
    public static final ThingTypeUID THING_TYPE_ALBUM = new ThingTypeUID(BINDING_ID, "album");

    public static final String CHANNEL_IMAGE = "image";
    public static final String CHANNEL_ASSET_ID = "assetId";
    public static final String CHANNEL_YEARS_AGO = "yearsAgo";
    public static final String CHANNEL_POOL_SIZE = "poolSize";
    public static final String CHANNEL_CONTROL = "control";

    public static final String CHANNEL_DISK_SIZE = "diskSize";
    public static final String CHANNEL_DISK_AVAILABLE = "diskAvailable";
    public static final String CHANNEL_DISK_USED = "diskUsed";
    public static final String CHANNEL_DISK_USAGE = "diskUsage";
    public static final String CHANNEL_PHOTOS_COUNT = "photosCount";
    public static final String CHANNEL_VIDEOS_COUNT = "videosCount";
    public static final String CHANNEL_PHOTOS_DISK_USED = "photosDiskUsed";
    public static final String CHANNEL_VIDEOS_DISK_USED = "videosDiskUsed";
    public static final String CHANNEL_LATEST_VERSION = "latestVersion";
    public static final String CHANNEL_UPDATE_AVAILABLE = "updateAvailable";

    public static final String COMMAND_NEXT = "NEXT";
    public static final String COMMAND_PREVIOUS = "PREVIOUS";
    public static final String COMMAND_REFRESH = "REFRESH";

    public static final String CONFIG_HOST = "host";
    public static final String CONFIG_PORT = "port";
    public static final String CONFIG_USE_HTTPS = "useHttps";
    public static final String CONFIG_ALBUM_ID = "albumId";

    public static final String PROPERTY_SERVER_VERSION = "serverVersion";

    public static final int DEFAULT_SERVER_PORT = 2283;
    public static final String MEMORIES_THING_ID = "onThisDay";
}
