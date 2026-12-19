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
import java.time.Duration;
import java.util.List;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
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

    @TempDir
    @Nullable
    Path tempDir;

    private Path dir() {
        Path d = tempDir;
        assertNotNull(d);
        return d;
    }

    private NotificationRecord add(NotificationStore store, long ts, String message, String tag) {
        NotificationRecord r = new NotificationRecord();
        r.id = store.nextId(ts);
        r.timestamp = ts;
        r.message = message;
        r.tag = tag;
        store.add(r);
        return r;
    }

    private NotificationRecord withMedia(NotificationStore store, NotificationRecord r, int size) throws IOException {
        r.mediaFile = r.id + ".jpg";
        Files.write(store.getMediaDir().resolve(r.mediaFile), new byte[size]);
        r.mediaStatus = NotificationRecord.MEDIA_STORED;
        r.mediaSize = size;
        store.update(r);
        return r;
    }

    @Test
    public void updatesSurviveReloadAndKeepOrder() throws IOException {
        NotificationStore store = new NotificationStore(dir());
        store.load();
        NotificationRecord a = add(store, 1000, "first", "Alarm");
        add(store, 1000, "second", "EV");
        a.mediaStatus = NotificationRecord.MEDIA_FAILED;
        store.update(a);

        NotificationStore reread = new NotificationStore(dir());
        reread.load();
        List<NotificationRecord> all = reread.find(r -> true);
        assertEquals(2, all.size());
        assertEquals("second", all.get(0).message);
        assertEquals(NotificationRecord.MEDIA_FAILED, all.get(1).mediaStatus);
        assertNotEquals(all.get(0).id, all.get(1).id);
    }

    @Test
    public void pruneDropsOldRecordsAndExpiresOldPictures() throws IOException {
        NotificationStore store = new NotificationStore(dir());
        store.load();
        long now = 200 * DAY;
        NotificationRecord ancient = withMedia(store, add(store, now - 100 * DAY, "ancient", "Alarm"), 10);
        NotificationRecord old = withMedia(store, add(store, now - 40 * DAY, "old", "Alarm"), 10);
        NotificationRecord fresh = withMedia(store, add(store, now - DAY, "fresh", "Alarm"), 10);
        Files.write(store.getMediaDir().resolve("stray.jpg"), new byte[1]);

        store.prune(now, Duration.ofDays(90), 5000, Duration.ofDays(30), 1_000_000);

        assertNull(store.get(ancient.id));
        NotificationRecord o = store.get(old.id);
        assertNotNull(o);
        assertEquals(NotificationRecord.MEDIA_EXPIRED, o.mediaStatus);
        assertNull(o.mediaFile);
        assertEquals(NotificationRecord.MEDIA_STORED, fresh.mediaStatus);
        try (var files = Files.list(store.getMediaDir())) {
            assertEquals(List.of(fresh.id + ".jpg"), files.map(p -> p.getFileName().toString()).toList());
        }
        NotificationStore reread = new NotificationStore(dir());
        reread.load();
        assertEquals(2, reread.size());
    }

    @Test
    public void pruneKeepsNewestWithinCaps() throws IOException {
        NotificationStore store = new NotificationStore(dir());
        store.load();
        long now = 10 * DAY;
        for (int i = 0; i < 5; i++) {
            withMedia(store, add(store, now - (5 - i) * 1000, "n" + i, "EV"), 100);
        }
        store.prune(now, Duration.ofDays(90), 3, Duration.ofDays(30), 250);
        List<NotificationRecord> left = store.find(r -> true);
        assertEquals(List.of("n4", "n3", "n2"), left.stream().map(r -> r.message).toList());
        assertEquals(NotificationRecord.MEDIA_STORED, left.get(0).mediaStatus);
        assertEquals(NotificationRecord.MEDIA_STORED, left.get(1).mediaStatus);
        assertEquals(NotificationRecord.MEDIA_EXPIRED, left.get(2).mediaStatus);
        assertEquals(200, store.mediaBytes());
    }

    @Test
    public void hideMarksOnlyMatchingRecords() throws IOException {
        NotificationStore store = new NotificationStore(dir());
        store.load();
        NotificationRecord a = add(store, 1000, "a", "Alarm");
        a.referenceId = "gate";
        NotificationRecord b = add(store, 2000, "b", "Alarm");
        store.markHidden(r -> "gate".equals(r.referenceId), 5000);
        assertEquals(5000, a.hiddenAt);
        assertEquals(0, b.hiddenAt);
        assertEquals(java.util.Map.of("Alarm", 2), store.tagCounts());
    }

    @Test
    public void typeIsSniffedWhenTheSourceDoesNotSay() {
        assertEquals("image/jpeg",
                NotificationHistoryService.cleanType(null, new byte[] { (byte) 0xff, (byte) 0xd8, 0, 0 }));
        assertEquals("image/png", NotificationHistoryService.cleanType("image/png; charset=x", new byte[1]));
        assertEquals("bin", NotificationHistoryService.extension("application/octet-stream"));
    }
}
