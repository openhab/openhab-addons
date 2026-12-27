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
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Executor;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.eclipse.jetty.client.HttpClient;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.openhab.core.items.ItemRegistry;
import org.openhab.core.library.items.ImageItem;
import org.openhab.core.library.items.StringItem;
import org.openhab.core.library.types.RawType;
import org.openhab.core.library.types.StringType;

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
    private final List<Runnable> queued = new ArrayList<>();
    private final Executor queue = queued::add;

    private NotificationHistoryService service(Map<String, Object> config) {
        doReturn(mock(ScheduledFuture.class)).when(scheduler).scheduleWithFixedDelay(any(Runnable.class), anyLong(),
                anyLong(), any());
        Path dir = tempDir;
        assertNotNull(dir);
        return new NotificationHistoryService(itemRegistry, httpClient, dir, scheduler, queue, queue, config);
    }

    private void runQueued() {
        while (!queued.isEmpty()) {
            queued.remove(0).run();
        }
    }

    private NotificationRecord only(NotificationHistoryService service) {
        List<NotificationRecord> all = service.getStore().find(r -> true);
        assertEquals(1, all.size());
        return all.get(0);
    }

    @Test
    public void keepsTheItemPictureAsItWasWhenSent() throws Exception {
        ImageItem camera = new ImageItem("Camera");
        camera.setState(new RawType(JPEG, "image/jpeg"));
        when(itemRegistry.get("Camera")).thenReturn(camera);
        NotificationHistoryService service = service(Map.of());

        service.recordSent(NotificationRecord.KIND_BROADCAST, null, "Motion", "f7:camera", "Alarm", "Back door", "ref",
                null, "item:Camera", null, null, null, true);
        camera.setState(new RawType(new byte[] { (byte) 0xff, (byte) 0xd8, (byte) 0xff, 9 }, "image/jpeg"));
        assertEquals(0, service.getStore().size(), "nothing is written on the sender's thread");
        runQueued();

        NotificationRecord r = only(service);
        assertEquals(NotificationRecord.MEDIA_STORED, r.mediaStatus);
        assertEquals("image/jpeg", r.mediaType);
        String file = r.mediaFile;
        assertNotNull(file);
        assertArrayEquals(JPEG, Files.readAllBytes(service.getStore().getMediaDir().resolve(file)));
        assertTrue(r.sent);
        assertEquals("Back door", r.title);
        assertEquals("item:Camera", r.mediaUrl);
    }

    @Test
    public void anItemWithoutPictureIsRecordedAsFailed() {
        when(itemRegistry.get("Camera")).thenReturn(new ImageItem("Camera"));
        NotificationHistoryService service = service(Map.of());

        service.recordSent(NotificationRecord.KIND_USER, "me@example.org", "Hello", null, null, null, null, null,
                "item:Camera", null, null, null, false);
        runQueued();

        NotificationRecord r = only(service);
        assertEquals(NotificationRecord.MEDIA_FAILED, r.mediaStatus);
        assertFalse(r.sent);
        assertEquals("me@example.org", r.userId);
        verifyNoInteractions(httpClient);
    }

    @Test
    public void aWebAddressIsNotDownloadedFromAHostThatIsNotAllowed() {
        StringItem url = new StringItem("Url");
        url.setState(new StringType("http://192.168.1.1/admin.jpg?token=secret"));
        when(itemRegistry.get("Url")).thenReturn(url);
        NotificationHistoryService service = service(
                Map.of(NotificationHistoryService.CFG_MEDIA_ORIGINS, "https://cdn.example.org"));

        service.recordSent(NotificationRecord.KIND_BROADCAST, null, "Hi", null, null, null, null, null, "item:Url",
                null, null, null, true);
        runQueued();

        NotificationRecord r = only(service);
        assertEquals(NotificationRecord.MEDIA_FAILED, r.mediaStatus);
        verifyNoInteractions(httpClient);
    }

    @Test
    public void onlyListedOriginsAreAllowed() throws Exception {
        NotificationHistoryService none = service(Map.of());
        assertNotAllowed(none, "https://cdn.example.org/a.jpg");

        NotificationHistoryService listed = service(Map.of(NotificationHistoryService.CFG_MEDIA_ORIGINS,
                "http://192.168.1.20:8081, https://CDN.example.org:443/, bare.example.org, https://path.example.org/x, *"));
        listed.checkAllowed(new URI("http://192.168.1.20:8081/snapshot.jpg"));
        listed.checkAllowed(new URI("https://cdn.example.org/a.jpg"));
        assertNotAllowed(listed, "http://192.168.1.20/snapshot.jpg");
        assertNotAllowed(listed, "https://192.168.1.20:8081/snapshot.jpg");
        assertNotAllowed(listed, "http://cdn.example.org/a.jpg");
        assertNotAllowed(listed, "https://cdn.example.org:8443/a.jpg");
        assertNotAllowed(listed, "https://bare.example.org/a.jpg");
        assertNotAllowed(listed, "https://path.example.org/x/a.jpg");
        assertNotAllowed(listed, "http://localhost:8080/rest/items");
        assertNotAllowed(listed, "file:///etc/passwd");
    }

    private static void assertNotAllowed(NotificationHistoryService service, String url) {
        assertThrows(NotificationHistoryService.MediaException.class, () -> service.checkAllowed(new URI(url)), url);
    }

    @Test
    public void anInvalidInlinePictureKeepsTheNotification() {
        NotificationHistoryService service = service(Map.of());

        service.recordSent(NotificationRecord.KIND_BROADCAST, null, "Hi", null, null, null, null, null,
                "data:image/png;base64,@@not-base64@@", null, null, null, true);
        runQueued();

        NotificationRecord r = only(service);
        assertEquals(NotificationRecord.MEDIA_FAILED, r.mediaStatus);
        assertEquals("invalid inline picture", r.mediaError);
    }

    @Test
    public void aTooLargeInlinePictureIsNotDecodedButTheNotificationIsKept() {
        NotificationHistoryService service = service(Map.of());
        // not valid base64, so decoding it would end in another error
        String large = "data:image/png;base64," + "@".repeat(NotificationHistoryService.MEDIA_MAX_BYTES / 3 * 4 + 100);

        service.recordSent(NotificationRecord.KIND_BROADCAST, null, "Hi", null, null, null, null, null, large, null,
                null, null, true);
        runQueued();

        NotificationRecord r = only(service);
        assertEquals(NotificationRecord.MEDIA_FAILED, r.mediaStatus);
        assertEquals("attachment larger than 10 MB", r.mediaError);
    }

    @Test
    public void inlinePicturesWaitingAreBoundedAndTheRoomIsGivenBack() {
        NotificationHistoryService service = service(Map.of());
        String large = "data:image/png;base64," + "A".repeat(12_000_000);

        for (int i = 0; i < 3; i++) {
            service.recordSent(NotificationRecord.KIND_BROADCAST, null, "n" + i, null, null, null, null, null, large,
                    null, null, null, true);
        }
        runQueued();
        service.recordSent(NotificationRecord.KIND_BROADCAST, null, "n3", null, null, null, null, null, large, null,
                null, null, true);
        runQueued();

        assertEquals(
                List.of(NotificationRecord.MEDIA_STORED, NotificationRecord.MEDIA_FAILED,
                        NotificationRecord.MEDIA_STORED, NotificationRecord.MEDIA_STORED),
                service.getStore().find(r -> true).stream().map(r -> r.mediaStatus).toList());
    }

    @Test
    public void anInlinePictureIsKeptButNotInTheList() {
        NotificationHistoryService service = service(Map.of());
        String svg = "data:image/svg+xml;base64," + java.util.Base64.getEncoder()
                .encodeToString("<svg onload=alert(1)/>".getBytes(StandardCharsets.UTF_8));

        service.recordSent(NotificationRecord.KIND_BROADCAST, null, "Hi", null, null, null, null, null, svg, null, null,
                null, true);
        runQueued();

        NotificationRecord r = only(service);
        assertEquals("data:image/svg+xml", r.mediaUrl);
        assertEquals(NotificationHistoryService.DOWNLOAD_TYPE, r.mediaType, "only offered as a download");
    }

    @Test
    public void queuedWorkIsDroppedOnceSwitchedOff() {
        ImageItem camera = new ImageItem("Camera");
        camera.setState(new RawType(JPEG, "image/jpeg"));
        when(itemRegistry.get("Camera")).thenReturn(camera);
        NotificationHistoryService service = service(Map.of());

        service.recordSent(NotificationRecord.KIND_BROADCAST, null, "Motion", null, null, null, null, null,
                "item:Camera", null, null, null, true);
        service.modified(Map.of(NotificationHistoryService.CFG_ENABLED, false));
        runQueued();

        assertEquals(0, service.getStore().size());
    }

    @Test
    public void aClearDropsNotificationsStillQueued() throws Exception {
        NotificationHistoryService service = service(Map.of());
        service.recordSent(NotificationRecord.KIND_BROADCAST, null, "Before clear", null, null, null, null, null, null,
                null, null, null, true);

        service.clear();
        runQueued();

        assertEquals(0, service.getStore().size());
    }

    @Test
    public void aFailedClearKeepsTheNotificationsStillQueued() throws Exception {
        NotificationHistoryService service = service(Map.of());
        service.recordSent(NotificationRecord.KIND_BROADCAST, null, "Before clear", null, null, null, null, null, null,
                null, null, null, true);
        Path dir = tempDir;
        assertNotNull(dir);
        Path file = Files.createDirectory(dir.resolve(NotificationStore.FILE_NAME));

        assertThrows(IOException.class, service::clear);
        Files.delete(file);
        runQueued();

        assertEquals("Before clear", only(service).message);
    }

    @Test
    public void aFailedReadAtStartupDoesNotLetThePruneEraseTheHistory() throws Exception {
        String picture = "data:image/jpeg;base64," + Base64.getEncoder().encodeToString(JPEG);
        NotificationHistoryService before = service(Map.of());
        before.recordSent(NotificationRecord.KIND_BROADCAST, null, "Kept", null, null, null, null, null, picture, null,
                null, null, true);
        runQueued();
        before.deactivate();
        Path dir = tempDir;
        assertNotNull(dir);
        Path file = dir.resolve(NotificationStore.FILE_NAME);
        Path aside = Files.move(file, dir.resolve("aside"));
        Files.createDirectory(file);

        NotificationHistoryService service = service(Map.of());
        assertEquals(0, service.getStore().size());
        Files.delete(file);
        Files.move(aside, file);
        service.modified(Map.of());
        runQueued();

        NotificationRecord r = only(service);
        assertEquals("Kept", r.message);
        String media = r.mediaFile;
        assertNotNull(media);
        assertTrue(Files.exists(service.getStore().getMediaDir().resolve(media)));
        assertEquals(1, Files.readAllLines(file).size());
    }

    @Test
    public void switchingOffEndsPicturesStillBeingSaved() {
        NotificationHistoryService service = service(
                Map.of(NotificationHistoryService.CFG_MEDIA_ORIGINS, "https://cdn.example.org"));
        service.recordSent(NotificationRecord.KIND_BROADCAST, null, "Hi", null, null, null, null, null,
                "https://cdn.example.org/a.jpg", null, null, null, true);
        queued.remove(0).run();
        assertEquals(NotificationRecord.MEDIA_PENDING, only(service).mediaStatus);

        service.modified(Map.of(NotificationHistoryService.CFG_ENABLED, false));

        assertEquals(NotificationRecord.MEDIA_FAILED, only(service).mediaStatus);
        verifyNoInteractions(httpClient);
    }

    @Test
    public void suppressedNotificationsAreKeptAsNotSent() {
        NotificationHistoryService service = service(Map.of());

        service.recordSuppressed("Gate open", "f7:door", "Gate", null, null, "do not disturb");
        runQueued();

        NotificationRecord r = only(service);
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
        runQueued();

        assertEquals(0, service.getStore().size());
    }

    @Test
    public void hidingByReferenceIdMarksTheNotification() {
        NotificationHistoryService service = service(Map.of());
        service.recordSent(NotificationRecord.KIND_BROADCAST, null, "Gate open", null, "Gate", null, "gate-1", null,
                null, null, null, null, true);
        service.recordHiddenByReferenceId(null, "gate-1");
        runQueued();

        assertTrue(only(service).hiddenAt > 0);
    }

    @Test
    public void hidingForOneUserLeavesTheOthersVisible() {
        NotificationHistoryService service = service(Map.of());
        sendToBothAndEveryone(service, "ref", true);
        sendToBothAndEveryone(service, "tag", true);
        sendToBothAndEveryone(service, "tag", false);

        service.recordHiddenByReferenceId("a@example.org", "ref-id");
        service.recordHiddenByTag("a@example.org", "tag-tag");
        runQueued();

        List<NotificationRecord> hidden = service.getStore().find(r -> r.hiddenAt > 0);
        assertEquals(List.of("tag", "ref"), hidden.stream().map(r -> r.message).toList());
        assertTrue(hidden.stream().allMatch(r -> r.sent && "a@example.org".equals(r.userId)));
    }

    private void sendToBothAndEveryone(NotificationHistoryService service, String name, boolean sent) {
        for (String user : new String[] { "a@example.org", "b@example.org" }) {
            service.recordSent(NotificationRecord.KIND_USER, user, name, null, name + "-tag", null, name + "-id", null,
                    null, null, null, null, sent);
        }
        service.recordSent(NotificationRecord.KIND_BROADCAST, null, name, null, name + "-tag", null, name + "-id", null,
                null, null, null, null, sent);
    }

    @Test
    public void theTypeComesFromTheBytes() {
        assertEquals("image/jpeg", NotificationHistoryService.sniffType(JPEG));
        assertEquals(NotificationHistoryService.DOWNLOAD_TYPE,
                NotificationHistoryService.sniffType("<svg/>xxxxxxxxxx".getBytes(StandardCharsets.UTF_8)));
        assertEquals("bin", NotificationHistoryService.extension(NotificationHistoryService.DOWNLOAD_TYPE));
    }
}
