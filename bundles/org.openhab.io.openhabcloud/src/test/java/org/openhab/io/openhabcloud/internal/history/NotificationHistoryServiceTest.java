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
package org.openhab.io.openhabcloud.internal.history;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.eclipse.jetty.client.HttpClient;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.openhab.core.items.ItemRegistry;
import org.openhab.core.library.items.ImageItem;
import org.openhab.core.library.types.RawType;

/**
 * Tests for {@link NotificationHistoryService}.
 *
 * @author Stamate Viorel - Initial contribution
 */
@NonNullByDefault
public class NotificationHistoryServiceTest {

    private static final byte[] JPEG = { (byte) 0xff, (byte) 0xd8, (byte) 0xff, 1, 2, 3 };

    @TempDir
    @Nullable
    Path tempDir;

    private final ItemRegistry itemRegistry = mock(ItemRegistry.class);
    private final HttpClient httpClient = mock(HttpClient.class);
    private final ScheduledExecutorService scheduler = mock(ScheduledExecutorService.class);

    private NotificationHistoryService service(Map<String, Object> config) {
        doAnswer(inv -> {
            ((Runnable) inv.getArgument(0)).run();
            return null;
        }).when(scheduler).execute(any(Runnable.class));
        doReturn(mock(ScheduledFuture.class)).when(scheduler).scheduleWithFixedDelay(any(Runnable.class), anyLong(),
                anyLong(), any());
        Path dir = tempDir;
        assertNotNull(dir);
        return new NotificationHistoryService(itemRegistry, httpClient, dir, scheduler, config);
    }

    @Test
    public void keepsTheItemPictureAsItWasWhenSent() throws Exception {
        ImageItem camera = new ImageItem("Camera");
        camera.setState(new RawType(JPEG, "image/jpeg"));
        when(itemRegistry.get("Camera")).thenReturn(camera);
        NotificationHistoryService service = service(Map.of());

        service.recordSent(NotificationRecord.KIND_BROADCAST, null, "Motion", "f7:camera", "Alarm", "Back door", "ref",
                null, "item:Camera", null, null, null, true);
        camera.setState(new RawType(new byte[] { (byte) 0xff, (byte) 0xd8, 9 }, "image/jpeg"));

        List<NotificationRecord> all = service.getStore().find(r -> true);
        assertEquals(1, all.size());
        NotificationRecord r = all.get(0);
        assertEquals(NotificationRecord.MEDIA_STORED, r.mediaStatus);
        assertEquals("image/jpeg", r.mediaType);
        String file = r.mediaFile;
        assertNotNull(file);
        assertArrayEquals(JPEG, Files.readAllBytes(service.getStore().getMediaDir().resolve(file)));
        assertTrue(r.sent);
        assertEquals("Back door", r.title);
    }

    @Test
    public void anItemWithoutPictureIsRecordedAsFailed() {
        ImageItem camera = new ImageItem("Camera");
        when(itemRegistry.get("Camera")).thenReturn(camera);
        NotificationHistoryService service = service(Map.of());

        service.recordSent(NotificationRecord.KIND_USER, "me@example.org", "Hello", null, null, null, null, null,
                "item:Camera", null, null, null, false);

        NotificationRecord r = service.getStore().find(x -> true).get(0);
        assertEquals(NotificationRecord.MEDIA_FAILED, r.mediaStatus);
        assertFalse(r.sent);
        assertEquals("me@example.org", r.userId);
        verifyNoInteractions(httpClient);
    }

    @Test
    public void suppressedNotificationsAreKeptAsNotSent() {
        NotificationHistoryService service = service(Map.of());

        service.recordSuppressed("Gate open", "f7:door", "Gate", null, null, "do not disturb");

        NotificationRecord r = service.getStore().find(x -> true).get(0);
        assertFalse(r.sent);
        assertEquals("do not disturb", r.reason);
        assertEquals(NotificationRecord.MEDIA_NONE, r.mediaStatus);
    }

    @Test
    public void nothingIsRecordedWhenSwitchedOff() {
        NotificationHistoryService service = service(Map.of(NotificationHistoryService.CFG_ENABLED, false));

        service.recordSuppressed("Gate open", null, null, null, null, null);
        service.recordSent(NotificationRecord.KIND_LOG, null, "Log", null, null, null, null, null, null, null, null,
                null, true);

        assertEquals(0, service.getStore().size());
    }

    @Test
    public void hidingByReferenceIdMarksTheNotification() {
        NotificationHistoryService service = service(Map.of());
        service.recordSent(NotificationRecord.KIND_BROADCAST, null, "Gate open", null, "Gate", null, "gate-1", null,
                null, null, null, null, true);

        service.recordHiddenByReferenceId("gate-1");

        assertTrue(service.getStore().find(x -> true).get(0).hiddenAt > 0);
    }
}
