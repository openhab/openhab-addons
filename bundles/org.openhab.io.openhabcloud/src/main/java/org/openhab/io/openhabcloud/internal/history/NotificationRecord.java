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

import java.util.List;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;

/**
 * One recorded notification, as it is stored and as it is returned by the REST API.
 *
 * @author Stamate Viorel - Initial contribution
 */
@NonNullByDefault
public class NotificationRecord {

    public static final String KIND_BROADCAST = "broadcast";
    public static final String KIND_USER = "user";
    public static final String KIND_LOG = "log";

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
    public List<String> actionButtons = List.of();
    /** false when the cloud was not connected, or a rule held the notification back */
    public boolean sent;
    /** why a rule held it back */
    public @Nullable String reason;
    /** null when no picture is kept */
    public @Nullable String mediaType;
    public long mediaSize;
    public @Nullable Long hiddenAt;
}
