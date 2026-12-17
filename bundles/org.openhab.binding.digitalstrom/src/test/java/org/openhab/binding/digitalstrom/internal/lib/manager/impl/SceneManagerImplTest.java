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
package org.openhab.binding.digitalstrom.internal.lib.manager.impl;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.junit.jupiter.api.Test;
import org.openhab.binding.digitalstrom.internal.lib.event.constants.EventNames;
import org.openhab.binding.digitalstrom.internal.lib.event.constants.EventResponseEnum;
import org.openhab.binding.digitalstrom.internal.lib.event.types.EventItem;
import org.openhab.binding.digitalstrom.internal.lib.manager.ConnectionManager;
import org.openhab.binding.digitalstrom.internal.lib.manager.StructureManager;

/**
 * Tests the echo suppression of {@link SceneManagerImpl}.
 * <p>
 * After openHAB has sent a scene call itself, it registers an echo with {@code addEcho}, so that the event which the
 * digitalSTROM server reports for this call is not processed a second time. Such an echo may never arrive. An echo
 * entry must therefore expire, otherwise it swallows a later real event, e.g. from a wall switch, and the items in
 * openHAB keep a wrong state.
 * <p>
 * The tests use their own clock, so no test has to wait. An event counts as processed if it reaches
 * {@code callInternalScene} or {@code callDeviceScene}, which are overridden to record the call.
 *
 * @author Alexander Friese - Initial contribution
 */
@NonNullByDefault
public class SceneManagerImplTest {

    private static final String SCENE_ID = "1-2-0";
    private static final String DSID = "3504175fe000000000000001";

    /**
     * Current time of the injected clock in nanoseconds, only changed by {@link #advanceSeconds(long)}.
     */
    private long nanoTime;
    /**
     * IDs of the processed events. An event which was ignored as echo does not show up here.
     */
    private final List<String> calledScenes = new ArrayList<>();

    private final SceneManagerImpl sceneManager = new SceneManagerImpl(mock(ConnectionManager.class),
            mock(StructureManager.class), () -> nanoTime) {
        @Override
        public void callInternalScene(@Nullable String sceneID) {
            calledScenes.add(String.valueOf(sceneID));
        }

        @Override
        public void callDeviceScene(@Nullable String dSID, @Nullable Short sceneID) {
            calledScenes.add(dSID + "-" + sceneID);
        }
    };

    /**
     * Tests the normal case: the echo arrives right after the own command.
     * <p>
     * Expected: the first event is ignored. The echo entry is used up by that, so a second identical event is a real
     * one and is processed. One entry must never ignore more than one event.
     */
    @Test
    public void freshEchoIsIgnoredOnce() {
        sceneManager.addEcho(SCENE_ID);

        sceneManager.handleEvent(zoneSceneEvent());
        assertEquals(List.of(), calledScenes);

        sceneManager.handleEvent(zoneSceneEvent());
        assertEquals(List.of(SCENE_ID), calledScenes);
    }

    /**
     * Tests the reported bug: the echo never arrived and a real event with the same ID occurs much later (60 s).
     * <p>
     * Expected: the outdated entry is discarded and the event is processed.
     */
    @Test
    public void expiredEchoDoesNotSwallowEvent() {
        sceneManager.addEcho(SCENE_ID);
        advanceSeconds(60);

        sceneManager.handleEvent(zoneSceneEvent());

        assertEquals(List.of(SCENE_ID), calledScenes);
    }

    /**
     * Tests an outdated and a fresh entry for the same ID, i.e. the echo of an earlier command got lost and the same
     * command was sent again.
     * <p>
     * Expected: of two events exactly one is ignored (the echo of the second command) and one is processed. The
     * outdated entry must neither ignore an event itself nor remove the fresh entry along with it.
     */
    @Test
    public void onlyTheFreshOfTwoEchoesIgnoresAnEvent() {
        sceneManager.addEcho(SCENE_ID);
        advanceSeconds(60);
        sceneManager.addEcho(SCENE_ID);

        sceneManager.handleEvent(zoneSceneEvent());
        sceneManager.handleEvent(zoneSceneEvent());

        assertEquals(List.of(SCENE_ID), calledScenes);
    }

    /**
     * Tests device calls. They use another ID format ({@code dsid-scene} instead of {@code zone-group-scene}) and
     * another branch of {@code handleEvent}, so they are covered separately.
     * <p>
     * Expected: a fresh echo is ignored, an echo which is 60 s old does not ignore the event.
     */
    @Test
    public void deviceEchoIsIgnoredOnceAndExpires() {
        sceneManager.addEcho(DSID, (short) 14);
        sceneManager.handleEvent(deviceSceneEvent());
        assertEquals(List.of(), calledScenes);

        sceneManager.addEcho(DSID, (short) 14);
        advanceSeconds(60);
        sceneManager.handleEvent(deviceSceneEvent());
        assertEquals(List.of(DSID + "-14"), calledScenes);
    }

    private void advanceSeconds(long seconds) {
        nanoTime += TimeUnit.SECONDS.toNanos(seconds);
    }

    private static EventItem zoneSceneEvent() {
        return event(Map.of(EventResponseEnum.ZONEID, "1", EventResponseEnum.GROUPID, "2"), "0");
    }

    private static EventItem deviceSceneEvent() {
        return event(Map.of(EventResponseEnum.IS_DEVICE, "true", EventResponseEnum.DSID, DSID), "14");
    }

    private static EventItem event(Map<EventResponseEnum, String> source, String sceneId) {
        EventItem eventItem = mock(EventItem.class);
        when(eventItem.getName()).thenReturn(EventNames.CALL_SCENE);
        when(eventItem.getProperties()).thenReturn(Map.of(EventResponseEnum.SCENEID, sceneId));
        when(eventItem.getSource()).thenReturn(source);
        return eventItem;
    }
}
