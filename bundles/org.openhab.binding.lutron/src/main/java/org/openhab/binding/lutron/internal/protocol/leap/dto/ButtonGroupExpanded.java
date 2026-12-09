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
 * LEAP ButtonGroupExpanded object, read from /device/&lt;id&gt;/buttongroup/expanded on processors. Unlike a
 * {@link ButtonGroup}, it holds the buttons themselves with their engraving and LED.
 *
 * @author Christopher Smith - Initial contribution
 */
public class ButtonGroupExpanded extends AbstractMessageBody {
    public static final Pattern LED_HREF_PATTERN = Pattern.compile("/led/([0-9]+)");

    @SerializedName("href")
    public String href;
    @SerializedName("Parent") // device href
    public Href parent = new Href();
    @SerializedName("Buttons")
    public Button[] buttons;

    public int getParentDevice() {
        return parent == null ? 0 : hrefNumber(Device.DEVICE_HREF_PATTERN, parent.href);
    }

    public static class Button extends AbstractMessageBody {
        @SerializedName("href")
        public String href;
        @SerializedName("ButtonNumber")
        public int buttonNumber; // RA3 Picos count from 0, keypads from 1
        @SerializedName("Name")
        public String name;
        @SerializedName("Engraving")
        public Engraving engraving;
        @SerializedName("AssociatedLED")
        public Href associatedLed;

        public int getButton() {
            return hrefNumber(ButtonGroup.BUTTON_HREF_PATTERN, href);
        }

        /** Returns the ID of the button's LED, or 0 if it has none. */
        public int getLed() {
            return associatedLed == null ? 0 : hrefNumber(LED_HREF_PATTERN, associatedLed.href);
        }

        /** Returns the engraving, or the name if the button has no engraving. */
        public String getLabel() {
            Engraving engraving = this.engraving;
            if (engraving != null && engraving.text != null && !engraving.text.isBlank()) {
                return engraving.text;
            }
            return name == null ? "" : name;
        }
    }

    public static class Engraving {
        @SerializedName("Text")
        public String text;
    }
}
