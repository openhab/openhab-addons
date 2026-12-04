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
package org.openhab.binding.bambulab.internal;

import static org.assertj.core.api.Assertions.assertThat;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.openhab.binding.bambulab.internal.BambuLabBindingConstants.AmsChannel;
import org.openhab.core.thing.ChannelUID;

/**
 * Every REFRESH of an AMS tray channel logged "Could not find AmsChannel for channel UUID": the lookup compared
 * the channel's id within its group ("ams-tray-time") with the group id ("ams-tray-4").
 *
 * @author Nanna Agesen - Initial contribution
 */
@NonNullByDefault
class AmsChannelTest {
    @Test
    @DisplayName("a tray channel UID is found by its id within the tray group")
    void findsTrayChannel() {
        var uid = new ChannelUID("bambulab:ams-device:p2s:ams1:ams-tray-4#ams-tray-time");
        assertThat(AmsChannel.findAmsChannel(uid)).contains(AmsChannel.CHANNEL_TRAY_TIME);
        var type = new ChannelUID("bambulab:ams-device:p2s:ams1:ams-tray-1#ams-tray-type");
        assertThat(AmsChannel.findAmsChannel(type)).contains(AmsChannel.CHANNEL_TRAY_TYPE);
    }

    @Test
    @DisplayName("an unknown channel in a tray group is not an AmsChannel")
    void notATrayChannel() {
        assertThat(AmsChannel.findAmsChannel(new ChannelUID("bambulab:ams-device:p2s:ams1:ams-tray-1#no-such-channel")))
                .isEmpty();
    }
}
