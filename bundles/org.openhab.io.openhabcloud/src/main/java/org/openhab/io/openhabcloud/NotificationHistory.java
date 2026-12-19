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
package org.openhab.io.openhabcloud;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;

/**
 * Keeps a local copy of every notification sent through the openHAB Cloud connector, including the image attached
 * to it, so past notifications can be browsed without the cloud.
 *
 * @author Stamate Viorel - Initial contribution
 */
@NonNullByDefault
public interface NotificationHistory {

    /**
     * Records a notification that was deliberately not sent, for example because a do-not-disturb switch was on, so
     * it still shows up in the history.
     *
     * @param message the notification text
     * @param icon the icon, or null
     * @param tag the tag, or null
     * @param title the title, or null
     * @param mediaAttachmentUrl the media attachment ({@code item:Name} or an http(s) URL), or null
     * @param reason why it was not sent, shown next to the entry
     */
    void recordSuppressed(String message, @Nullable String icon, @Nullable String tag, @Nullable String title,
            @Nullable String mediaAttachmentUrl, @Nullable String reason);
}
