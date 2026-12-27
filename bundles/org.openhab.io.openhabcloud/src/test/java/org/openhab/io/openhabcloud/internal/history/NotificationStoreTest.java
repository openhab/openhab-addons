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

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.json.JSONObject;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Tests for {@link NotificationStore}.
 *
 * @author Stamate Viorel - Initial contribution
 */
@NonNullByDefault
public class NotificationStoreTest {

    private static final long DAY = Duration.ofDays(1).toMillis();
    private static final long UNLIMITED = Long.MAX_VALUE;

    @TempDir
    @Nullable
    Path tempDir;

    private Path dir() {
        Path d = tempDir;
        assertNotNull(d);
        return d;
    }

    private NotificationStore open() throws IOException {
        NotificationStore store = new NotificationStore(dir());
        store.load();
        return store;
    }

    private NotificationRecord record(NotificationStore store, long ts, String message) {
        NotificationRecord r = new NotificationRecord();
        r.id = store.nextId(ts);
        r.timestamp = ts;
        r.message = message;
        return r;
    }

    private NotificationRecord add(NotificationStore store, long ts, String message, String tag) throws IOException {
        NotificationRecord r = record(store, ts, message);
        r.tag = tag;
        store.add(r, 5000, () -> true);
        return r;
    }

    private boolean withMedia(NotificationStore store, NotificationRecord r, int size, long maxBytes)
            throws IOException {
        Path part = store.getMediaDir().resolve(r.id + ".jpg" + NotificationStore.PART_SUFFIX);
        Files.write(part, new byte[size]);
        return store.commitMedia(r.id, part, r.id + ".jpg", "image/jpeg", size, maxBytes, () -> true);
    }

    private NotificationRecord get(NotificationStore store, String id) {
        NotificationRecord r = store.get(id);
        assertNotNull(r);
        return r;
    }

    @Test
    public void changesSurviveReloadAndKeepOrder() throws IOException {
        NotificationStore store = open();
        NotificationRecord a = add(store, 1000, "first", "Alarm");
        add(store, 1000, "second", "EV");
        store.failMedia(a.id, "no picture", () -> true);

        List<NotificationRecord> all = open().find(r -> true);
        assertEquals(2, all.size());
        assertEquals("second", all.get(0).message);
        assertEquals(NotificationRecord.MEDIA_FAILED, all.get(1).mediaStatus);
        assertNotEquals(all.get(0).id, all.get(1).id);
    }

    @Test
    public void aDeletionIsOnDiskBeforeItIsReported() throws IOException {
        NotificationStore store = open();
        NotificationRecord a = add(store, 1000, "a", "Alarm");
        add(store, 2000, "b", "Alarm");
        assertTrue(withMedia(store, a, 10, UNLIMITED));

        assertTrue(store.remove(a.id));

        assertEquals(List.of("b"), open().find(r -> true).stream().map(r -> r.message).toList());
        assertFalse(Files.exists(store.getMediaDir().resolve(a.id + ".jpg")));
        assertFalse(store.remove(a.id));
    }

    @Test
    public void aFailedDeletionKeepsTheRecord() throws IOException {
        NotificationStore store = open();
        NotificationRecord a = add(store, 1000, "a", "Alarm");
        Path file = dir().resolve(NotificationStore.FILE_NAME);
        Files.delete(file);
        Files.createDirectory(file);

        assertThrows(IOException.class, () -> store.remove(a.id));
        assertThrows(IOException.class, store::clear);
        assertNotNull(store.get(a.id));
    }

    @Test
    public void theEntryLimitHoldsOnEveryAdd() throws IOException {
        NotificationStore store = open();
        for (int i = 0; i < 4; i++) {
            NotificationRecord r = new NotificationRecord();
            r.id = store.nextId(1000 + i);
            r.timestamp = 1000 + i;
            r.message = "n" + i;
            store.add(r, 3, () -> true);
        }
        assertEquals(List.of("n3", "n2", "n1"), store.find(r -> true).stream().map(r -> r.message).toList());
        assertEquals(3, open().size());
    }

    @Test
    public void aFailedEvictionStillAddsTheNewRecord() throws IOException {
        AtomicBoolean failing = new AtomicBoolean();
        NotificationStore store = new NotificationStore(dir()) {
            @Override
            void appendLine(JSONObject line) throws IOException {
                if (failing.get() && line.has("deleted")) {
                    throw new IOException("disk full");
                }
                super.appendLine(line);
            }
        };
        store.load();
        NotificationRecord a = add(store, 1000, "a", "Alarm");
        NotificationRecord b = record(store, 2000, "b");
        b.mediaStatus = NotificationRecord.MEDIA_PENDING;

        failing.set(true);
        assertTrue(store.add(b, 1, () -> true));
        assertNotNull(store.get(a.id));
        assertTrue(withMedia(store, b, 10, UNLIMITED));
        assertEquals(NotificationRecord.MEDIA_STORED, get(store, b.id).mediaStatus);

        failing.set(false);
        assertTrue(store.add(record(store, 3000, "c"), 2, () -> true));
        assertEquals(List.of("c", "b"), open().find(r -> true).stream().map(r -> r.message).toList());
    }

    @Test
    public void aFailedPictureDoesNotStayPendingWhenTheWriteFails() throws IOException {
        NotificationStore store = open();
        NotificationRecord a = record(store, 1000, "a");
        a.mediaStatus = NotificationRecord.MEDIA_PENDING;
        store.add(a, 5000, () -> true);
        Path file = dir().resolve(NotificationStore.FILE_NAME);
        Files.delete(file);
        Files.createDirectory(file);

        assertThrows(IOException.class, () -> store.failMedia(a.id, "no picture", () -> true));

        assertEquals(NotificationRecord.MEDIA_FAILED, get(store, a.id).mediaStatus);
    }

    @Test
    public void nothingIsWrittenUntilTheFileCouldBeRead() throws IOException {
        NotificationStore before = open();
        NotificationRecord a = add(before, 1000, "a", "Alarm");
        assertTrue(withMedia(before, a, 10, UNLIMITED));
        Path file = dir().resolve(NotificationStore.FILE_NAME);
        Path aside = Files.move(file, dir().resolve("aside"));
        Files.createDirectory(file);

        NotificationStore store = new NotificationStore(dir());
        assertThrows(IOException.class, store::load);
        NotificationRecord lost = record(store, 2000, "lost");
        assertThrows(IOException.class, () -> store.add(lost, 5000, () -> true));
        assertThrows(IOException.class, store::clear);
        assertThrows(IOException.class, () -> store.prune(2000, Duration.ofDays(90), 100, Duration.ofDays(30), 1000));
        assertTrue(Files.exists(store.getMediaDir().resolve(a.id + ".jpg")));

        Files.delete(file);
        Files.move(aside, file);
        NotificationRecord b = add(store, 2000, "b", "Alarm");

        assertNotEquals(lost.id, b.id);
        assertEquals(List.of("b", "a"), open().find(r -> true).stream().map(r -> r.message).toList());
    }

    @Test
    public void theStorageLimitHoldsOnEveryPicture() throws IOException {
        NotificationStore store = open();
        NotificationRecord a = add(store, 1000, "a", "Cam");
        NotificationRecord b = add(store, 2000, "b", "Cam");
        NotificationRecord c = add(store, 3000, "c", "Cam");
        assertTrue(withMedia(store, a, 100, 250));
        assertTrue(withMedia(store, b, 100, 250));
        assertTrue(withMedia(store, c, 100, 250));
        NotificationRecord d = add(store, 4000, "d", "Cam");
        assertFalse(withMedia(store, d, 300, 250));
        assertEquals(NotificationRecord.MEDIA_FAILED, get(open(), d.id).mediaStatus);

        assertEquals(NotificationRecord.MEDIA_EXPIRED, get(store, a.id).mediaStatus);
        assertEquals(200, store.mediaBytes());
        try (var files = Files.list(store.getMediaDir())) {
            assertEquals(2, files.count());
        }
    }

    @Test
    public void aPictureOfARemovedRecordIsNotKept() throws IOException {
        NotificationStore store = open();
        NotificationRecord a = add(store, 1000, "a", "Cam");
        store.remove(a.id);
        assertFalse(withMedia(store, a, 10, UNLIMITED));
        try (var files = Files.list(store.getMediaDir())) {
            assertEquals(0, files.count());
        }
    }

    @Test
    public void aClosedStoreChangesNothing() throws IOException {
        NotificationStore store = open();
        NotificationRecord a = add(store, 1000, "a", "Cam");
        store.close();
        assertFalse(withMedia(store, a, 10, UNLIMITED));
        add(store, 2000, "late", "Cam");
        assertEquals(1, open().size());
    }

    @Test
    public void pruneDropsOldRecordsAndExpiresOldPictures() throws IOException {
        NotificationStore store = open();
        long now = 200 * DAY;
        NotificationRecord ancient = add(store, now - 100 * DAY, "ancient", "Alarm");
        NotificationRecord old = add(store, now - 40 * DAY, "old", "Alarm");
        NotificationRecord fresh = add(store, now - DAY, "fresh", "Alarm");
        for (NotificationRecord r : List.of(ancient, old, fresh)) {
            withMedia(store, r, 10, UNLIMITED);
        }
        Files.write(store.getMediaDir().resolve("stray.jpg"), new byte[1]);
        Files.write(store.getMediaDir().resolve("busy.jpg.part"), new byte[1]);

        store.prune(now, Duration.ofDays(90), 5000, Duration.ofDays(30), 1_000_000);

        assertNull(store.get(ancient.id));
        NotificationRecord o = get(store, old.id);
        assertEquals(NotificationRecord.MEDIA_EXPIRED, o.mediaStatus);
        assertNull(o.mediaFile);
        assertEquals(NotificationRecord.MEDIA_STORED, get(store, fresh.id).mediaStatus);
        try (var files = Files.list(store.getMediaDir())) {
            assertEquals(List.of(fresh.id + ".jpg", "busy.jpg.part"),
                    files.map(p -> p.getFileName().toString()).sorted().toList());
        }
        assertEquals(2, open().size());
    }

    @Test
    public void hideMarksOnlyMatchingRecords() throws IOException {
        NotificationStore store = open();
        NotificationRecord a = new NotificationRecord();
        a.id = store.nextId(1000);
        a.timestamp = 1000;
        a.tag = "Alarm";
        a.referenceId = "gate";
        store.add(a, 5000, () -> true);
        NotificationRecord b = add(store, 2000, "b", "Alarm");

        store.markHidden(r -> "gate".equals(r.referenceId), 5000, () -> true);

        assertEquals(5000, get(open(), a.id).hiddenAt);
        assertEquals(0, get(store, b.id).hiddenAt);
        assertEquals(Map.of("Alarm", 2), store.tagCounts());
    }

    @Test
    public void idsKeepTheirOrderWithinOneMillisecond() throws IOException {
        NotificationStore store = open();
        for (int i = 0; i < 12; i++) {
            add(store, 1000, "n" + i, "Burst");
        }
        assertEquals("n11", store.find(r -> true).get(0).message);
        assertTrue(store.find(r -> true).get(0).id.matches("[0-9]{13}-[0-9]{6}"));
    }

    @Test
    public void aLateDownloadDoesNotPushOutANewerPicture() throws IOException {
        NotificationStore store = open();
        NotificationRecord older = add(store, 1000, "older", "Cam");
        NotificationRecord newer = add(store, 2000, "newer", "Cam");
        assertTrue(withMedia(store, newer, 100, 150));

        assertFalse(withMedia(store, older, 100, 150));

        assertEquals(NotificationRecord.MEDIA_STORED, get(store, newer.id).mediaStatus);
        assertEquals(NotificationRecord.MEDIA_EXPIRED, get(store, older.id).mediaStatus);
    }

    @Test
    public void noRecordStaysPendingAfterARestart() throws IOException {
        NotificationStore store = open();
        NotificationRecord r = new NotificationRecord();
        r.id = store.nextId(1000);
        r.timestamp = 1000;
        r.mediaStatus = NotificationRecord.MEDIA_PENDING;
        store.add(r, 5000, () -> true);

        assertEquals(NotificationRecord.MEDIA_FAILED, get(open(), r.id).mediaStatus);
    }

    @Test
    public void nothingIsWrittenOnceNoLongerValid() throws IOException {
        NotificationStore store = open();
        NotificationRecord r = new NotificationRecord();
        r.id = store.nextId(1000);
        assertFalse(store.add(r, 5000, () -> false));
        assertEquals(0, open().size());
    }

    @Test
    public void idsAreNotReusedAfterARestartWithTheClockSetBack() throws IOException {
        NotificationStore store = open();
        NotificationRecord kept = add(store, 5000, "kept", "Clock");

        NotificationStore reopened = open();
        String next = reopened.nextId(1000);

        assertTrue(next.compareTo(kept.id) > 0);
        assertNotNull(reopened.get(kept.id));
    }

    @Test
    public void pendingPicturesGetAnEndState() throws IOException {
        NotificationStore store = open();
        NotificationRecord r = new NotificationRecord();
        r.id = store.nextId(1000);
        r.timestamp = 1000;
        r.mediaStatus = NotificationRecord.MEDIA_PENDING;
        store.add(r, 5000, () -> true);

        store.failPending("switched off");

        assertEquals(NotificationRecord.MEDIA_FAILED, get(store, r.id).mediaStatus);
        assertEquals("switched off", get(store, r.id).mediaError);
    }

    @Test
    public void anUnfinishedLineDoesNotTakeTheNextOneWithIt() throws IOException {
        NotificationStore store = open();
        NotificationRecord a = add(store, 1000, "a", "Alarm");
        add(store, 2000, "b", "Alarm");
        Path file = dir().resolve(NotificationStore.FILE_NAME);
        // cut off in the middle of a line, inside a character
        Files.write(file, new byte[] { '{', '"', 'm', '"', ':', '"', (byte) 0xf0, (byte) 0x9f },
                StandardOpenOption.APPEND);

        NotificationStore reopened = open();
        assertEquals(2, reopened.size());
        assertTrue(reopened.remove(a.id));
        add(reopened, 3000, "c", "Alarm");

        assertEquals(List.of("c", "b"), open().find(r -> true).stream().map(r -> r.message).toList());
    }

    @Test
    public void thePathOfAnOlderRecordIsDroppedWhenItIsRead() throws IOException {
        Files.writeString(dir().resolve(NotificationStore.FILE_NAME),
                "{\"id\":\"0000000001000-000000\",\"timestamp\":1000,\"message\":\"a\","
                        + "\"mediaUrl\":\"https://cam.example.org/private-token/snap.jpg\"}\n");

        assertEquals("https://cam.example.org", get(open(), "0000000001000-000000").mediaUrl);
    }

    @Test
    public void theSourceIsKeptOnlyAsAShortLabel() {
        assertEquals("item:Camera", NotificationRecord.sourceLabel("item:Camera"));
        assertEquals("data:image/png", NotificationRecord.sourceLabel("data:image/png;base64,iVBORw0KGgo="));
        assertEquals("https://cam.example.org", NotificationRecord
                .sourceLabel("https://user:secret@cam.example.org/private-token/snap.jpg?token=abc#x"));
        assertEquals("http://cam.example.org:8080",
                NotificationRecord.sourceLabel("HTTP://Cam.example.org:8080/private-token/snap.jpg"));
        assertNull(NotificationRecord.sourceLabel(" "));
    }
}
