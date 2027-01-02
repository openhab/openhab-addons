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

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;

/**
 * A notification, a hide command or a log entry, with the same fields as an openHAB Cloud notification.
 *
 * @param id unique id in MongoDB ObjectId format
 * @param created creation time, truncated to milliseconds
 * @param type kind of the entry
 * @param user recipient, {@code null} for broadcasts and log notifications
 * @param message the text, empty for hide commands
 * @param icon icon name
 * @param tag tag or severity; also used to hide notifications by tag
 * @param title title
 * @param referenceId reference id; notifications with the same reference id replace each other
 * @param onClickAction action when the notification is clicked
 * @param mediaAttachmentUrl URL or {@code item:<name>} of an image to show
 * @param actions action buttons
 *
 * @author Dominik Heidinger - Initial contribution
 */
@NonNullByDefault
public record Notification(String id, Instant created, Type type, @Nullable String user, String message,
        @Nullable String icon, @Nullable String tag, @Nullable String title, @Nullable String referenceId,
        @Nullable String onClickAction, @Nullable String mediaAttachmentUrl, List<Action> actions) {

    /**
     * Clients send the {@code created} value they received, which has millisecond precision, back as {@code since};
     * a finer stored time would make the newest entry match its own {@code since} again.
     */
    public Notification {
        created = created.truncatedTo(ChronoUnit.MILLIS);
    }

    public enum Type {
        /** A notification shown on the devices. */
        NOTIFICATION,
        /** A command to hide notifications by reference id or tag. */
        HIDE,
        /** An entry only in the history, visible to all users; it is not pushed. */
        LOG
    }

    /**
     * An action button.
     *
     * @param title label of the button
     * @param action e.g. {@code command:Item:ON}, {@code ui:/page/x} or {@code https://...}
     */
    public record Action(String title, String action) {

        /**
         * Parses a button in the format {@code Label=action}.
         *
         * @return the button, or {@code null} if the value is empty or has no {@code =}
         */
        public static @Nullable Action parse(@Nullable String value) {
            if (value == null) {
                return null;
            }
            String[] parts = value.split("=", 2);
            return parts.length == 2 && !parts[0].isBlank() && !parts[1].isBlank()
                    ? new Action(parts[0].strip(), parts[1].strip())
                    : null;
        }
    }

    public static Notification notification(Instant created, @Nullable String user, String message,
            @Nullable String icon, @Nullable String tag, @Nullable String title, @Nullable String referenceId,
            @Nullable String onClickAction, @Nullable String mediaAttachmentUrl, @Nullable String... actionButtons) {
        List<Action> actions = new ArrayList<>();
        for (String button : actionButtons) {
            Action action = Action.parse(button);
            if (action != null) {
                actions.add(action);
            }
        }
        return new Notification(NotificationIds.newId(created), created, Type.NOTIFICATION, user, message,
                emptyToNull(icon), emptyToNull(tag), emptyToNull(title), emptyToNull(referenceId),
                emptyToNull(onClickAction), emptyToNull(mediaAttachmentUrl), List.copyOf(actions));
    }

    public static Notification hide(Instant created, @Nullable String user, @Nullable String referenceId,
            @Nullable String tag) {
        return new Notification(NotificationIds.newId(created), created, Type.HIDE, user, "", null, emptyToNull(tag),
                null, emptyToNull(referenceId), null, null, List.of());
    }

    public static Notification log(Instant created, String message, @Nullable String icon, @Nullable String tag) {
        return new Notification(NotificationIds.newId(created), created, Type.LOG, null, message, emptyToNull(icon),
                emptyToNull(tag), null, null, null, null, List.of());
    }

    public boolean isBroadcast() {
        return user == null;
    }

    private static @Nullable String emptyToNull(@Nullable String value) {
        return value == null || value.isEmpty() ? null : value;
    }
}
