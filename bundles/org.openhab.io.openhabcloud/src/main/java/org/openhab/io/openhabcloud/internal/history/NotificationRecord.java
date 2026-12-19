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
package org.openhab.io.openhabcloud.internal.history;

import java.util.ArrayList;
import java.util.List;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.json.JSONArray;
import org.json.JSONObject;

/**
 * One recorded notification.
 *
 * @author Stamate Viorel - Initial contribution
 */
@NonNullByDefault
public class NotificationRecord {

    public static final String KIND_BROADCAST = "broadcast";
    public static final String KIND_USER = "user";
    public static final String KIND_LOG = "log";

    public static final String MEDIA_NONE = "none";
    public static final String MEDIA_PENDING = "pending";
    public static final String MEDIA_STORED = "stored";
    public static final String MEDIA_FAILED = "failed";
    public static final String MEDIA_EXPIRED = "expired";

    public String id = "";
    public long timestamp;
    public String kind = KIND_BROADCAST;
    public @Nullable String userId;
    public String message = "";
    public @Nullable String title;
    public @Nullable String icon;
    public @Nullable String tag;
    public @Nullable String referenceId;
    public @Nullable String onClickAction;
    public @Nullable String mediaUrl;
    public List<String> actionButtons = new ArrayList<>();
    /** false when it never left the house: cloud not connected, or suppressed by a rule */
    public boolean sent = true;
    public @Nullable String reason;
    public String mediaStatus = MEDIA_NONE;
    public @Nullable String mediaFile;
    public @Nullable String mediaType;
    public long mediaSize;
    public @Nullable String mediaError;
    public long hiddenAt;

    public JSONObject toJson() {
        JSONObject o = new JSONObject();
        o.put("id", id);
        o.put("timestamp", timestamp);
        o.put("kind", kind);
        o.putOpt("userId", userId);
        o.put("message", message);
        o.putOpt("title", title);
        o.putOpt("icon", icon);
        o.putOpt("tag", tag);
        o.putOpt("referenceId", referenceId);
        o.putOpt("onClickAction", onClickAction);
        o.putOpt("mediaUrl", mediaUrl);
        if (!actionButtons.isEmpty()) {
            o.put("actionButtons", new JSONArray(actionButtons));
        }
        o.put("sent", sent);
        o.putOpt("reason", reason);
        o.put("mediaStatus", mediaStatus);
        o.putOpt("mediaFile", mediaFile);
        o.putOpt("mediaType", mediaType);
        if (mediaSize > 0) {
            o.put("mediaSize", mediaSize);
        }
        o.putOpt("mediaError", mediaError);
        if (hiddenAt > 0) {
            o.put("hiddenAt", hiddenAt);
        }
        return o;
    }

    /** The form served over REST: no file names from the media folder. */
    public JSONObject toPublicJson() {
        JSONObject o = toJson();
        o.remove("mediaFile");
        return o;
    }

    public static NotificationRecord fromJson(JSONObject o) {
        NotificationRecord r = new NotificationRecord();
        r.id = o.getString("id");
        r.timestamp = o.getLong("timestamp");
        r.kind = o.optString("kind", KIND_BROADCAST);
        r.userId = opt(o, "userId");
        r.message = o.optString("message", "");
        r.title = opt(o, "title");
        r.icon = opt(o, "icon");
        r.tag = opt(o, "tag");
        r.referenceId = opt(o, "referenceId");
        r.onClickAction = opt(o, "onClickAction");
        r.mediaUrl = opt(o, "mediaUrl");
        JSONArray buttons = o.optJSONArray("actionButtons");
        if (buttons != null) {
            for (int i = 0; i < buttons.length(); i++) {
                r.actionButtons.add(buttons.getString(i));
            }
        }
        r.sent = o.optBoolean("sent", true);
        r.reason = opt(o, "reason");
        r.mediaStatus = o.optString("mediaStatus", MEDIA_NONE);
        r.mediaFile = opt(o, "mediaFile");
        r.mediaType = opt(o, "mediaType");
        r.mediaSize = o.optLong("mediaSize", 0);
        r.mediaError = opt(o, "mediaError");
        r.hiddenAt = o.optLong("hiddenAt", 0);
        return r;
    }

    private static @Nullable String opt(JSONObject o, String key) {
        return o.has(key) && !o.isNull(key) ? o.getString(key) : null;
    }
}
