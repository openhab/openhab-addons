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
package org.openhab.io.unifiedpush;

import java.time.Instant;
import java.util.Objects;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.openhab.core.model.script.engine.action.ActionDoc;
import org.openhab.io.unifiedpush.internal.UnifiedPushService;
import org.openhab.io.unifiedpush.internal.notification.Notification;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Rule actions to send UnifiedPush notifications. They are available in DSL rules as static methods and in script
 * languages as {@code actions.UnifiedPushAction}. The parameters have the same order and meaning as the
 * notification actions of the openHAB Cloud add-on; the recipient is an openHAB user name.
 * <p>
 * All actions return immediately; the notifications are sent in the background.
 *
 * @author Dominik Heidinger - Initial contribution
 */
@NonNullByDefault
public class UnifiedPushAction {

    private static final Logger LOGGER = LoggerFactory.getLogger(UnifiedPushAction.class);

    private static volatile @Nullable UnifiedPushService service;

    private UnifiedPushAction() {
    }

    public static synchronized void setService(UnifiedPushService service) {
        UnifiedPushAction.service = service;
    }

    /**
     * Clears the service, unless a newer instance has already been set.
     */
    @SuppressWarnings("PMD.CompareObjectsWithEquals")
    public static synchronized void unsetService(UnifiedPushService service) {
        if (UnifiedPushAction.service == service) {
            UnifiedPushAction.service = null;
        }
    }

    @ActionDoc(text = "Sends a UnifiedPush notification to the devices of an openHAB user")
    public static void sendUnifiedPushNotification(@Nullable String user, @Nullable String message) {
        sendUnifiedPushNotification(user, message, null, null);
    }

    @ActionDoc(text = "Sends a UnifiedPush notification to the devices of an openHAB user")
    public static void sendUnifiedPushNotification(@Nullable String user, @Nullable String message,
            @Nullable String icon, @Nullable String tag) {
        sendUnifiedPushNotification(user, message, icon, tag, null, null, null, null, null, null, null);
    }

    @ActionDoc(text = "Sends a UnifiedPush notification to the devices of an openHAB user")
    public static void sendUnifiedPushNotification(@Nullable String user, @Nullable String message,
            @Nullable String icon, @Nullable String tag, @Nullable String title, @Nullable String referenceId,
            @Nullable String onClickAction, @Nullable String mediaAttachmentUrl, @Nullable String actionButton1,
            @Nullable String actionButton2, @Nullable String actionButton3) {
        if (isMissing("sendUnifiedPushNotification", user)) {
            return;
        }
        dispatch("sendUnifiedPushNotification",
                Notification.notification(Instant.now(), user, Objects.requireNonNullElse(message, ""), icon, tag,
                        title, referenceId, onClickAction, mediaAttachmentUrl, actionButton1, actionButton2,
                        actionButton3));
    }

    @ActionDoc(text = "Sends a UnifiedPush notification to the devices of all users")
    public static void sendBroadcastUnifiedPushNotification(@Nullable String message) {
        sendBroadcastUnifiedPushNotification(message, null, null);
    }

    @ActionDoc(text = "Sends a UnifiedPush notification to the devices of all users")
    public static void sendBroadcastUnifiedPushNotification(@Nullable String message, @Nullable String icon,
            @Nullable String tag) {
        sendBroadcastUnifiedPushNotification(message, icon, tag, null, null, null, null, null, null, null);
    }

    @ActionDoc(text = "Sends a UnifiedPush notification to the devices of all users")
    public static void sendBroadcastUnifiedPushNotification(@Nullable String message, @Nullable String icon,
            @Nullable String tag, @Nullable String title, @Nullable String referenceId, @Nullable String onClickAction,
            @Nullable String mediaAttachmentUrl, @Nullable String actionButton1, @Nullable String actionButton2,
            @Nullable String actionButton3) {
        dispatch("sendBroadcastUnifiedPushNotification",
                Notification.notification(Instant.now(), null, Objects.requireNonNullElse(message, ""), icon, tag,
                        title, referenceId, onClickAction, mediaAttachmentUrl, actionButton1, actionButton2,
                        actionButton3));
    }

    @ActionDoc(text = "Adds a log notification to the history of all users, without a push")
    public static void sendUnifiedPushLogNotification(@Nullable String message) {
        sendUnifiedPushLogNotification(message, null, null);
    }

    @ActionDoc(text = "Adds a log notification to the history of all users, without a push")
    public static void sendUnifiedPushLogNotification(@Nullable String message, @Nullable String icon,
            @Nullable String tag) {
        dispatch("sendUnifiedPushLogNotification",
                Notification.log(Instant.now(), Objects.requireNonNullElse(message, ""), icon, tag));
    }

    @ActionDoc(text = "Hides the notifications with a reference id on the devices of an openHAB user")
    public static void hideUnifiedPushNotificationByReferenceId(@Nullable String user, String referenceId) {
        if (isMissing("hideUnifiedPushNotificationByReferenceId", user)) {
            return;
        }
        dispatch("hideUnifiedPushNotificationByReferenceId", Notification.hide(Instant.now(), user, referenceId, null));
    }

    @ActionDoc(text = "Hides the notifications with a reference id on the devices of all users")
    public static void hideBroadcastUnifiedPushNotificationByReferenceId(String referenceId) {
        dispatch("hideBroadcastUnifiedPushNotificationByReferenceId",
                Notification.hide(Instant.now(), null, referenceId, null));
    }

    @ActionDoc(text = "Hides the notifications with a tag on the devices of an openHAB user")
    public static void hideUnifiedPushNotificationByTag(@Nullable String user, String tag) {
        if (isMissing("hideUnifiedPushNotificationByTag", user)) {
            return;
        }
        dispatch("hideUnifiedPushNotificationByTag", Notification.hide(Instant.now(), user, null, tag));
    }

    @ActionDoc(text = "Hides the notifications with a tag on the devices of all users")
    public static void hideBroadcastUnifiedPushNotificationByTag(String tag) {
        dispatch("hideBroadcastUnifiedPushNotificationByTag", Notification.hide(Instant.now(), null, null, tag));
    }

    /**
     * A missing user must not turn into a broadcast, which {@code null} means for {@link Notification}.
     */
    private static boolean isMissing(String action, @Nullable String user) {
        if (user == null || user.isBlank()) {
            LOGGER.warn("Unable to execute {}() because no user is given", action);
            return true;
        }
        return false;
    }

    private static void dispatch(String action, Notification notification) {
        UnifiedPushService current = service;
        if (current != null) {
            current.dispatch(notification);
        } else {
            LOGGER.warn("Unable to execute {}() because the UnifiedPush service is not running", action);
        }
    }
}
