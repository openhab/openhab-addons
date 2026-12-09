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
package org.openhab.binding.lutron.internal.protocol.leap.dto;

import java.util.regex.Pattern;

import org.openhab.binding.lutron.internal.protocol.leap.AbstractMessageBody;

import com.google.gson.annotations.SerializedName;

/**
 * LEAP VirtualButton object. A programmed virtual button is a scene.
 *
 * @author Christopher Smith - Initial contribution
 */
public class VirtualButton extends AbstractMessageBody {
    public static final Pattern VIRTUALBUTTON_HREF_PATTERN = Pattern.compile("/virtualbutton/([0-9]+)");

    @SerializedName("href")
    public String href;
    @SerializedName("Name")
    public String name; // missing on the virtual buttons of scene Picos
    @SerializedName("IsProgrammed")
    public boolean isProgrammed;

    public int getButton() {
        return hrefNumber(VIRTUALBUTTON_HREF_PATTERN, href);
    }
}
