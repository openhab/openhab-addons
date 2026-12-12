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
package org.openhab.binding.icloud.internal;

import java.util.ArrayList;
import java.util.List;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.openhab.binding.icloud.internal.utilities.StoredCookie;

/**
 * Data of an iCloud session that is persisted as {@code SESSION_DATA}. Plain Gson target. Data written by an older
 * binding version has only the first five fields.
 *
 * @author Simon Spielmann - Initial contribution
 */
@NonNullByDefault
class ICloudSessionData {

    /** Format written by this binding version. Absent or 0 means data of the previous version. */
    static final int CURRENT_VERSION = 2;

    @Nullable
    String scnt;

    @Nullable
    String sessionId;

    @Nullable
    String sessionToken;

    @Nullable
    String trustToken;

    @Nullable
    String accountCountry;

    @Nullable
    String authAttributes;

    @Nullable
    String clientId;

    @Nullable
    String accountHash;

    @Nullable
    List<StoredCookie> cookies;

    int version;

    List<StoredCookie> cookieList() {
        List<StoredCookie> local = cookies;
        return local == null ? new ArrayList<>() : local;
    }
}
