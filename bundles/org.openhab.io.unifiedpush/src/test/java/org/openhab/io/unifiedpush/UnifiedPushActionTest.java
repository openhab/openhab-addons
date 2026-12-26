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
package org.openhab.io.unifiedpush;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

import java.util.List;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.openhab.io.unifiedpush.internal.UnifiedPushService;
import org.openhab.io.unifiedpush.internal.notification.Notification;
import org.openhab.io.unifiedpush.internal.notification.Notification.Action;
import org.openhab.io.unifiedpush.internal.notification.Notification.Type;

/**
 * Tests for {@link UnifiedPushAction}.
 *
 * @author Dominik Heidinger - Initial contribution
 */
@NonNullByDefault
class UnifiedPushActionTest {

    private final UnifiedPushService service = mock(UnifiedPushService.class);

    @BeforeEach
    void setUp() {
        UnifiedPushAction.setService(service);
    }

    @AfterEach
    void tearDown() {
        UnifiedPushAction.unsetService(service);
    }

    private Notification dispatched() {
        ArgumentCaptor<Notification> captor = ArgumentCaptor.forClass(Notification.class);
        verify(service).dispatch(captor.capture());
        return captor.getValue();
    }

    @Test
    void sendNotificationWithAllFields() {
        UnifiedPushAction.sendUnifiedPushNotification("alice", "Garage door open", "garage", "warning", "Garage",
                "garage-door", "ui:/page/garage", "item:Cam", "Close=command:GarageDoor:DOWN", null, null);

        Notification notification = dispatched();
        assertEquals(Type.NOTIFICATION, notification.type());
        assertEquals("alice", notification.user());
        assertEquals("Garage door open", notification.message());
        assertEquals("garage", notification.icon());
        assertEquals("warning", notification.tag());
        assertEquals("Garage", notification.title());
        assertEquals("garage-door", notification.referenceId());
        assertEquals("ui:/page/garage", notification.onClickAction());
        assertEquals("item:Cam", notification.mediaAttachmentUrl());
        assertEquals(List.of(new Action("Close", "command:GarageDoor:DOWN")), notification.actions());
    }

    @Test
    void shortFormsAndNullMessage() {
        UnifiedPushAction.sendBroadcastUnifiedPushNotification(null);

        Notification notification = dispatched();
        assertTrue(notification.isBroadcast());
        assertEquals("", notification.message());
        assertNull(notification.icon());
    }

    @Test
    void logNotification() {
        UnifiedPushAction.sendUnifiedPushLogNotification("Backup done", "info", "info");

        Notification notification = dispatched();
        assertEquals(Type.LOG, notification.type());
        assertTrue(notification.isBroadcast());
    }

    @Test
    void hideCommands() {
        UnifiedPushAction.hideUnifiedPushNotificationByReferenceId("alice", "garage-door");
        UnifiedPushAction.hideBroadcastUnifiedPushNotificationByTag("alarm");

        ArgumentCaptor<Notification> captor = ArgumentCaptor.forClass(Notification.class);
        verify(service, times(2)).dispatch(captor.capture());
        Notification byReference = captor.getAllValues().get(0);
        assertEquals(Type.HIDE, byReference.type());
        assertEquals("alice", byReference.user());
        assertEquals("garage-door", byReference.referenceId());
        Notification byTag = captor.getAllValues().get(1);
        assertTrue(byTag.isBroadcast());
        assertEquals("alarm", byTag.tag());
        assertNull(byTag.referenceId());
    }

    @Test
    void missingUserIsNotABroadcast() {
        UnifiedPushAction.sendUnifiedPushNotification(null, "Door code 1234");
        UnifiedPushAction.sendUnifiedPushNotification(" ", "Door code 1234");
        UnifiedPushAction.hideUnifiedPushNotificationByReferenceId(null, "door");
        UnifiedPushAction.hideUnifiedPushNotificationByTag(null, "alarm");

        verify(service, never()).dispatch(any());
    }

    @Test
    void noServiceDoesNotThrow() {
        UnifiedPushAction.unsetService(service);

        UnifiedPushAction.sendUnifiedPushNotification("alice", "Hello");

        verify(service, never()).dispatch(any());
    }

    @Test
    void unsetOfOldInstanceKeepsNewInstance() {
        UnifiedPushService newer = mock(UnifiedPushService.class);
        UnifiedPushAction.setService(newer);

        UnifiedPushAction.unsetService(service);
        UnifiedPushAction.sendUnifiedPushNotification("alice", "Hello");

        verify(newer).dispatch(any());
        UnifiedPushAction.unsetService(newer);
    }
}
