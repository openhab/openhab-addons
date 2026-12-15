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

import org.openhab.binding.lutron.internal.protocol.leap.AbstractMessageBody;

import com.google.gson.annotations.SerializedName;

/**
 * LEAP LEDStatus object
 *
 * @author Christopher Smith - Initial contribution
 */
public class LedStatus extends AbstractMessageBody {
    @SerializedName("href")
    public String href;
    @SerializedName("LED")
    public Href led = new Href();
    @SerializedName("State")
    public String state; // On or Off

    public int getLed() {
        return led == null ? 0 : hrefNumber(ButtonGroupExpanded.LED_HREF_PATTERN, led.href);
    }
}
