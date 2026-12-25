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
package org.openhab.binding.emby.internal.handler;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.is;
import static org.hamcrest.Matchers.nullValue;
import static org.openhab.binding.emby.internal.EmbyBindingConstants.*;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.junit.jupiter.api.Test;
import org.openhab.core.library.types.NextPreviousType;
import org.openhab.core.library.types.OnOffType;
import org.openhab.core.library.types.PlayPauseType;
import org.openhab.core.library.types.RewindFastforwardType;
import org.openhab.core.types.RefreshType;

/**
 * @author Zachary Christiansen - Initial contribution
 */
@NonNullByDefault
public class EmbyDeviceHandlerTest {

    @Test
    public void playingPathsMatchEmbyPlaystateCommands() {
        assertThat(CONTROL_PLAY, is("/Playing/Unpause"));
        assertThat(CONTROL_PAUSE, is("/Playing/Pause"));
        assertThat(CONTROL_NEXT, is("/Playing/NextTrack"));
        assertThat(CONTROL_PREVIOUS, is("/Playing/PreviousTrack"));
        assertThat(CONTROL_FASTFORWARD, is("/Playing/FastForward"));
        assertThat(CONTROL_REWIND, is("/Playing/Rewind"));
    }

    @Test
    public void playPauseMapToUnpauseAndPause() {
        assertThat(EmbyDeviceHandler.playingPathFor(PlayPauseType.PLAY), is(CONTROL_PLAY));
        assertThat(EmbyDeviceHandler.playingPathFor(PlayPauseType.PAUSE), is(CONTROL_PAUSE));
    }

    @Test
    public void nextPreviousMapToTrackCommands() {
        assertThat(EmbyDeviceHandler.playingPathFor(NextPreviousType.NEXT), is(CONTROL_NEXT));
        assertThat(EmbyDeviceHandler.playingPathFor(NextPreviousType.PREVIOUS), is(CONTROL_PREVIOUS));
    }

    @Test
    public void rewindFastforwardMapToPlaystateCommands() {
        assertThat(EmbyDeviceHandler.playingPathFor(RewindFastforwardType.FASTFORWARD), is(CONTROL_FASTFORWARD));
        assertThat(EmbyDeviceHandler.playingPathFor(RewindFastforwardType.REWIND), is(CONTROL_REWIND));
    }

    @Test
    public void otherCommandsHaveNoPlayingPath() {
        assertThat(EmbyDeviceHandler.playingPathFor(OnOffType.ON), is(nullValue()));
        assertThat(EmbyDeviceHandler.playingPathFor(RefreshType.REFRESH), is(nullValue()));
    }
}
