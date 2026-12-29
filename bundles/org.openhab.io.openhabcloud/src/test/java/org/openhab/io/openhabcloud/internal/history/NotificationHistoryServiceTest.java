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

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ScheduledExecutorService;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.openhab.core.items.Item;
import org.openhab.core.items.ItemRegistry;
import org.openhab.core.library.types.RawType;
import org.openhab.core.storage.Storage;
import org.openhab.core.storage.StorageService;
import org.openhab.core.test.storage.VolatileStorage;
import org.openhab.core.types.State;
import org.openhab.core.types.UnDefType;

/**
 * Tests for {@link NotificationHistoryService}.
 *
 * @author Stamate Viorel - Initial contribution
 */
@NonNullByDefault
public class NotificationHistoryServiceTest {

    private static final byte[] JPEG = { (byte) 0xff, (byte) 0xd8, (byte) 0xff, 1, 2, 3 };
    private static final String INLINE = "data:image/jpeg;base64," + Base64.getEncoder().encodeToString(JPEG);
    private static final long DAY = 24 * 3600 * 1000L;

    @TempDir
    @Nullable
    Path tempDir;

    private final ItemRegistry itemRegistry = mock(ItemRegistry.class);
    private final StorageService storageService = mock(StorageService.class);
    private final ScheduledExecutorService executor = mock(ScheduledExecutorService.class);
    private final Storage<NotificationRecord> storage = new VolatileStorage<>();
    private final List<Runnable> queued = new ArrayList<>();

    @BeforeEach
    public void setUp() {
        doReturn(storage).when(storageService).getStorage(any(), any());
        doAnswer(i -> queued.add(i.getArgument(0))).when(executor).execute(any());
        doAnswer(i -> {
            queued.add(i.getArgument(0));
            return null;
        }).when(executor).schedule(any(Runnable.class), anyLong(), any());
    }

    private Path mediaDir() {
        Path dir = tempDir;
        assertNotNull(dir);
        return dir.resolve("media");
    }

    private NotificationHistoryService service(Map<String, Object> config) {
        return new NotificationHistoryService(itemRegistry, storageService, mediaDir(), executor, config);
    }

    private void runQueued() {
        while (!queued.isEmpty()) {
            queued.remove(0).run();
        }
    }

    private void send(NotificationHistoryService service, String message, @Nullable String media) {
        service.recordSent(NotificationRecord.KIND_BROADCAST, null, message, null, null, null, null, null, media, null,
                null, null, true);
    }

    private void stored(long timestamp, String message, int mediaSize) throws IOException {
        NotificationRecord r = new NotificationRecord();
        r.id = String.format("%013d", timestamp);
        r.timestamp = timestamp;
        r.message = message;
        if (mediaSize > 0) {
            r.mediaType = "image/jpeg";
            r.mediaSize = mediaSize;
            Files.createDirectories(mediaDir());
            Files.write(mediaDir().resolve(r.id + ".jpeg"), JPEG);
        }
        storage.put(r.id, r);
    }

    private void itemState(String name, State state) {
        Item item = mock(Item.class);
        when(item.getState()).thenReturn(state);
        when(itemRegistry.get(name)).thenReturn(item);
    }

    private static List<String> messages(NotificationHistoryService service) {
        return service.getAll().stream().map(r -> r.message).toList();
    }

    private int files() throws IOException {
        if (!Files.exists(mediaDir())) {
            return 0;
        }
        try (var list = Files.list(mediaDir())) {
            return (int) list.count();
        }
    }

    @Test
    public void keepsTheItemPictureAsItWasWhenSent() throws IOException {
        NotificationHistoryService service = service(Map.of());
        itemState("Camera", new RawType(JPEG, "image/png"));
        send(service, "Motion", "item:Camera");
        itemState("Camera", new RawType(new byte[] { 9 }, "image/png"));
        runQueued();

        NotificationRecord r = service.getAll().get(0);
        assertEquals("image/jpeg", r.mediaType);
        Path file = service.getMedia(r);
        assertNotNull(file);
        assertArrayEquals(JPEG, Files.readAllBytes(file));
    }

    @Test
    public void onlyLocalPicturesAreKept() throws IOException {
        NotificationHistoryService service = service(Map.of());
        itemState("Empty", UnDefType.NULL);
        send(service, "inline", INLINE);
        send(service, "web", "https://cdn.example.org/a.jpg");
        send(service, "empty item", "item:Empty");
        send(service, "unknown item", "item:Unknown");
        send(service, "invalid", "data:image/jpeg;base64,!!!");
        send(service, "too large",
                "data:image/jpeg;base64," + "A".repeat(NotificationHistoryService.MEDIA_MAX_BYTES * 2));
        runQueued();

        assertEquals(List.of("too large", "invalid", "unknown item", "empty item", "web", "inline"), messages(service));
        assertEquals(List.of("inline"),
                service.getAll().stream().filter(r -> r.mediaType != null).map(r -> r.message).toList());
        assertEquals(1, files());
    }

    @Test
    public void picturesWaitingAreBoundedAndTheRoomIsGivenBack() {
        NotificationHistoryService service = service(Map.of());
        itemState("Camera", new RawType(new byte[NotificationHistoryService.MEDIA_MAX_BYTES], "image/png"));
        for (int round = 1; round <= 2; round++) {
            for (int i = 0; i < 5; i++) {
                send(service, "Motion", "item:Camera");
            }
            runQueued();
            assertEquals(round * 3, service.getAll().stream().filter(r -> r.mediaType != null).count());
        }
    }

    @Test
    public void aDeletedNotificationTakesItsPictureWithIt() throws IOException {
        NotificationHistoryService service = service(Map.of());
        send(service, "saved", INLINE);
        runQueued();
        send(service, "still waiting", INLINE);
        for (NotificationRecord r : service.getAll()) {
            assertTrue(service.remove(r.id));
            assertFalse(service.remove(r.id));
        }
        runQueued();

        assertTrue(service.getAll().isEmpty());
        assertEquals(0, files());
    }

    @Test
    public void theLimitsDropTheOldestFirst() throws IOException {
        long now = System.currentTimeMillis();
        stored(now - 400 * DAY, "small but older", 1);
        stored(now - 3 * DAY, "over the size", 600 * 1024 * 1024);
        stored(now - 2 * DAY, "newest", 600 * 1024 * 1024);
        NotificationHistoryService service = service(Map.of());
        service.cleanup();

        assertEquals(List.of("newest", "over the size", "small but older"), messages(service));
        assertEquals(List.of("newest"),
                service.getAll().stream().filter(r -> r.mediaType != null).map(r -> r.message).toList());
        assertEquals(1, files());

        service.modified(Map.of(NotificationHistoryService.CFG_MAX_ENTRIES, 2));
        send(service, "latest", null);
        runQueued();
        assertEquals(List.of("latest", "newest"), messages(service));
    }

    @Test
    public void aBurstOfPicturesSharesOneCleanup() {
        NotificationHistoryService service = service(Map.of());
        for (int burst = 1; burst <= 2; burst++) {
            for (int i = 0; i < 5; i++) {
                send(service, "Motion", INLINE);
            }
            runQueued();
            verify(executor, times(burst)).schedule(any(Runnable.class), anyLong(), any());
        }
        assertEquals(10, service.getAll().stream().filter(r -> r.mediaType != null).count());
    }

    @Test
    public void sendersDoNotWaitForAScan() throws IOException {
        List<Boolean> locked = new ArrayList<>();
        List<NotificationHistoryService> services = new ArrayList<>();
        Storage<NotificationRecord> watched = new VolatileStorage<>() {
            @Override
            public @Nullable NotificationRecord get(String key) {
                locked.add(Thread.holdsLock(services.get(0)));
                return super.get(key);
            }
        };
        doReturn(watched).when(storageService).getStorage(any(), any());
        NotificationHistoryService service = service(Map.of());
        services.add(service);
        send(service, "Motion", null);

        service.cleanup();
        service.getAll();
        service.recordHiddenByTag(null, "other");
        runQueued();
        assertEquals(List.of(false, false, false), locked);
    }

    @Test
    public void idsContinueAfterTheHighestWhenTheClockWasSetBack() throws IOException {
        stored(System.currentTimeMillis() + DAY, "from the future", 0);
        NotificationHistoryService service = service(Map.of());
        send(service, "a", null);
        send(service, "b", null);

        assertEquals(List.of("b", "a", "from the future"), messages(service));
    }

    @Test
    public void nothingIsRecordedWhenSwitchedOffOrStopped() {
        NotificationHistoryService service = service(Map.of(NotificationHistoryService.CFG_ENABLED, false));
        send(service, "off", null);
        service.modified(Map.of());
        send(service, "on", INLINE);
        service.deactivate();
        send(service, "stopped", null);
        runQueued();

        assertEquals(List.of("on"), messages(service));
        assertNull(service.getAll().get(0).mediaType);
    }

    @Test
    public void hidingForOneUserLeavesTheOthersVisible() {
        NotificationHistoryService service = service(Map.of());
        for (String user : new @Nullable String[] { "a", "b", null }) {
            service.recordSent(NotificationRecord.KIND_USER, user, "to " + user, null, "Tag", null, "ref", null, null,
                    null, null, null, true);
        }
        service.recordSent(NotificationRecord.KIND_USER, "a", "not sent", null, "Tag", null, "ref", null, null, null,
                null, null, false);

        service.recordHiddenByTag("a", "Tag");
        service.recordSent(NotificationRecord.KIND_USER, "a", "sent after the hide", null, "Tag", null, "ref", null,
                null, null, null, null, true);
        runQueued();
        assertEquals(List.of("to a"), hidden(service));

        service.recordHiddenByReferenceId(null, "ref");
        runQueued();
        assertEquals(List.of("sent after the hide", "to null", "to b", "to a"), hidden(service));
    }

    private static List<String> hidden(NotificationHistoryService service) {
        return service.getAll().stream().filter(r -> r.hiddenAt != null).map(r -> r.message).toList();
    }

    @Test
    public void theTypeComesFromTheBytes() {
        assertEquals("image/jpeg", NotificationHistoryService.sniffType(JPEG));
        assertEquals("image/webp", NotificationHistoryService.sniffType("RIFFxxxxWEBP".getBytes()));
        assertEquals("application/octet-stream", NotificationHistoryService.sniffType("<svg></svg>".getBytes()));
        assertEquals("application/octet-stream", NotificationHistoryService.sniffType(new byte[] { 1 }));
    }
}
