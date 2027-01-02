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
package org.openhab.io.unifiedpush.internal.notification;

import java.nio.charset.StandardCharsets;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.openhab.io.unifiedpush.internal.notification.Notification.Action;
import org.openhab.io.unifiedpush.internal.notification.Notification.Type;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;

/**
 * Serializes notifications in the format of an entry of openHAB Cloud's notification list, which is used both as
 * push payload and in the history.
 * <p>
 * A push payload must fit into a single WebPush record. If the full entry is too large, the action buttons and the
 * media attachment are dropped first, then the message is shortened, and as a last resort only the essential fields
 * are kept. Such an entry is marked {@code "truncated": true}, so that the client can fetch the full entry from the
 * history.
 *
 * @author Dominik Heidinger - Initial contribution
 */
@NonNullByDefault
public final class NotificationJson {

    static final String ELLIPSIS = "…";

    private NotificationJson() {
    }

    /**
     * Returns the complete entry.
     */
    public static JsonObject toJson(Notification notification) {
        return build(notification, notification.message(), Detail.FULL);
    }

    /**
     * Returns the entry as UTF-8 JSON of at most {@code maxBytes}, shortened if necessary.
     */
    public static byte[] toPayload(Notification notification, int maxBytes) {
        byte[] full = bytes(build(notification, notification.message(), Detail.FULL));
        if (full.length <= maxBytes) {
            return full;
        }
        byte[] reduced = bytes(build(notification, notification.message(), Detail.REDUCED));
        if (reduced.length <= maxBytes) {
            return reduced;
        }
        byte[] shortened = shortenMessage(notification, Detail.REDUCED, maxBytes);
        if (shortened.length > 0) {
            return shortened;
        }
        shortened = shortenMessage(notification, Detail.MINIMAL, maxBytes);
        return shortened.length > 0 ? shortened : bytes(build(notification, "", Detail.MINIMAL));
    }

    private enum Detail {
        FULL,
        /** Without action buttons and media attachment. */
        REDUCED,
        /** Only id, time, type and message. */
        MINIMAL
    }

    /**
     * Finds the longest prefix of the message, counted in code points, for which the entry fits. A shortened
     * message ends with an ellipsis.
     *
     * @return the entry, or an empty array if it does not fit even with an empty message
     */
    private static byte[] shortenMessage(Notification notification, Detail detail, int maxBytes) {
        String message = notification.message();
        int codePoints = message.codePointCount(0, message.length());
        int low = 0;
        int high = codePoints;
        byte[] best = new byte[0];
        while (low <= high) {
            int length = (low + high) >>> 1;
            String prefix = length == codePoints ? message
                    : message.substring(0, message.offsetByCodePoints(0, length)) + ELLIPSIS;
            byte[] candidate = bytes(build(notification, prefix, detail));
            if (candidate.length <= maxBytes) {
                best = candidate;
                low = length + 1;
            } else {
                high = length - 1;
            }
        }
        return best;
    }

    private static JsonObject build(Notification notification, String message, Detail detail) {
        boolean shortened = detail != Detail.FULL || !message.equals(notification.message());
        JsonObject json = new JsonObject();
        json.addProperty("_id", notification.id());
        json.addProperty("created", NotificationIds.formatCreated(notification.created()));
        if (notification.type() != Type.HIDE) {
            json.addProperty("message", message);
            if (detail != Detail.MINIMAL) {
                addIfSet(json, "icon", notification.icon());
                addIfSet(json, "severity", notification.tag());
            }
        }
        if (notification.isBroadcast()) {
            json.addProperty("broadcast", true);
        }
        if (shortened) {
            json.addProperty("truncated", true);
        }
        if (notification.type() == Type.LOG) {
            return json;
        }

        JsonObject payload = new JsonObject();
        if (notification.type() == Type.HIDE) {
            payload.addProperty("type", "hideNotification");
            addIfSet(payload, "reference-id", notification.referenceId());
            addIfSet(payload, "tag", notification.tag());
        } else {
            payload.addProperty("type", "notification");
            payload.addProperty("message", message);
            if (detail != Detail.MINIMAL) {
                addIfSet(payload, "title", notification.title());
                addIfSet(payload, "icon", notification.icon());
                addIfSet(payload, "tag", notification.tag());
                addIfSet(payload, "reference-id", notification.referenceId());
                addIfSet(payload, "on-click", notification.onClickAction());
            }
            if (detail == Detail.FULL) {
                addIfSet(payload, "media-attachment-url", notification.mediaAttachmentUrl());
                if (!notification.actions().isEmpty()) {
                    JsonArray actions = new JsonArray();
                    for (Action action : notification.actions()) {
                        JsonObject button = new JsonObject();
                        button.addProperty("title", action.title());
                        button.addProperty("action", action.action());
                        actions.add(button);
                    }
                    payload.add("actions", actions);
                }
            }
        }
        json.add("payload", payload);
        return json;
    }

    private static void addIfSet(JsonObject json, String name, @Nullable String value) {
        if (value != null) {
            json.addProperty(name, value);
        }
    }

    private static byte[] bytes(JsonObject json) {
        return json.toString().getBytes(StandardCharsets.UTF_8);
    }
}
