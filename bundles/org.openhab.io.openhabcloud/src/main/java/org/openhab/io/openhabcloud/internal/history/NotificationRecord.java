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

import java.net.URI;
import java.net.URISyntaxException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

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
    /** Where the picture came from, for display only: never a full web address or the picture itself. */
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

    public NotificationRecord copy() {
        return fromJson(toJson());
    }

    /**
     * A short label for a media attachment source: an item name, the type of an inline picture, or the origin of
     * a web address, as its path can carry an access token too.
     */
    public static @Nullable String sourceLabel(@Nullable String source) {
        if (source == null || source.isBlank()) {
            return null;
        }
        String s = source.trim();
        // only the start: an inline picture can be megabytes long
        String lower = s.substring(0, Math.min(s.length(), 8)).toLowerCase(Locale.ROOT);
        if (lower.startsWith("item:")) {
            return cap(s, 200);
        }
        if (lower.startsWith("data:")) {
            int end = s.length();
            for (char c : new char[] { ';', ',' }) {
                int i = s.indexOf(c);
                if (i > 0 && i < end) {
                    end = i;
                }
            }
            return cap(s.substring(0, end), 60);
        }
        if (lower.startsWith("http://") || lower.startsWith("https://")) {
            try {
                String origin = origin(new URI(s));
                if (origin != null) {
                    return cap(origin, 200);
                }
            } catch (URISyntaxException e) {
                // fall through
            }
            return s.substring(0, s.indexOf("://") + 3) + "…";
        }
        int colon = s.indexOf(':');
        return colon > 0 ? cap(s.substring(0, colon + 1), 20) + "…" : null;
    }

    /** Scheme, host and port of a web address in lower case, without the default port; null for anything else. */
    static @Nullable String origin(URI uri) {
        String scheme = uri.getScheme();
        String host = uri.getHost();
        if (scheme == null || host == null) {
            return null;
        }
        scheme = scheme.toLowerCase(Locale.ROOT);
        int defaultPort = "http".equals(scheme) ? 80 : "https".equals(scheme) ? 443 : -1;
        if (defaultPort < 0) {
            return null;
        }
        int port = uri.getPort();
        return scheme + "://" + host.toLowerCase(Locale.ROOT) + (port < 0 || port == defaultPort ? "" : ":" + port);
    }

    private static String cap(String s, int max) {
        return s.length() <= max ? s : s.substring(0, max) + "…";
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
        r.mediaUrl = sourceLabel(opt(o, "mediaUrl"));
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
