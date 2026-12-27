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
 * LEAP AwayStatus object, which reports the Smart Away mode of a Caseta bridge
 *
 * @author Christopher Smith - Initial contribution
 */
public class AwayStatus extends AbstractMessageBody {
    @SerializedName("href")
    public String href;

    @SerializedName("EnabledState")
    public String enabledState; // Enabled or Disabled

    @SerializedName("ActiveState")
    public String activeState; // Active or Inactive

    public AwayStatus() {
    }
}
