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
package org.openhab.binding.ecovacs.internal.api.commands;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;

/**
 * Starts a standalone border mowing task on a GOAT mower.
 *
 * @author Stefan Höhn - Initial contribution
 */
@NonNullByDefault
public class StartEdgeCutCommand extends MowerCleanCommand {
    public StartEdgeCutCommand() {
        this(false, null);
    }

    public StartEdgeCutCommand(boolean v2, @Nullable String mapId) {
        super("start", v2, "border", mapId != null ? "mid:" + mapId : null);
    }
}
