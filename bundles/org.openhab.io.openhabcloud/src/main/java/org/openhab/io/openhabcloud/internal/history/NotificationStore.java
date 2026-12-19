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

import java.io.BufferedWriter;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.function.Predicate;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.json.JSONException;
import org.json.JSONObject;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * File-backed list of {@link NotificationRecord}s.
 *
 * <p>
 * Records are appended to a JSON-lines file; an update appends the record again and the last line with an id wins
 * when the file is read back. {@link #prune} rewrites the file without the superseded lines.
 *
 * @author Stamate Viorel - Initial contribution
 */
@NonNullByDefault
public class NotificationStore {

    static final String FILE_NAME = "notifications.jsonl";
    static final String MEDIA_DIR = "media";

    private final Logger logger = LoggerFactory.getLogger(NotificationStore.class);

    private final Path dir;
    private final Path file;
    private final Path mediaDir;
    private final LinkedHashMap<String, NotificationRecord> records = new LinkedHashMap<>();
    private long lastTimestamp;
    private int sequence;

    public NotificationStore(Path dir) {
        this.dir = dir;
        this.file = dir.resolve(FILE_NAME);
        this.mediaDir = dir.resolve(MEDIA_DIR);
    }

    public synchronized void load() throws IOException {
        Files.createDirectories(mediaDir);
        records.clear();
        if (!Files.exists(file)) {
            return;
        }
        int bad = 0;
        for (String line : Files.readAllLines(file, StandardCharsets.UTF_8)) {
            if (line.isBlank()) {
                continue;
            }
            try {
                NotificationRecord r = NotificationRecord.fromJson(new JSONObject(line));
                records.put(r.id, r);
            } catch (JSONException e) {
                bad++;
            }
        }
        if (bad > 0) {
            logger.warn("Skipped {} unreadable lines in {}", bad, file);
        }
    }

    public Path getMediaDir() {
        return mediaDir;
    }

    /** Ids sort by time, are unique within this store and are safe as file names. */
    public synchronized String nextId(long timestamp) {
        if (timestamp == lastTimestamp) {
            sequence++;
        } else {
            lastTimestamp = timestamp;
            sequence = 0;
        }
        return String.format(Locale.ROOT, "%013d-%d", timestamp, sequence);
    }

    public synchronized void add(NotificationRecord r) {
        records.put(r.id, r);
        appendLine(r);
    }

    /** Persists a change made to a record already in the store. */
    public synchronized void update(NotificationRecord r) {
        if (records.containsKey(r.id)) {
            appendLine(r);
        }
    }

    public synchronized @Nullable NotificationRecord get(String id) {
        return records.get(id);
    }

    public synchronized boolean remove(String id) {
        NotificationRecord r = records.remove(id);
        if (r == null) {
            return false;
        }
        deleteMedia(r);
        rewrite();
        return true;
    }

    public synchronized int clear() {
        int n = records.size();
        records.values().forEach(this::deleteMedia);
        records.clear();
        rewrite();
        return n;
    }

    /** Marks every visible record matching the filter as hidden on the phones. */
    public synchronized void markHidden(Predicate<NotificationRecord> filter, long when) {
        for (NotificationRecord r : records.values()) {
            if (r.hiddenAt == 0 && filter.test(r)) {
                r.hiddenAt = when;
                appendLine(r);
            }
        }
    }

    public synchronized List<NotificationRecord> find(Predicate<NotificationRecord> filter) {
        List<NotificationRecord> result = new ArrayList<>();
        for (NotificationRecord r : records.values()) {
            if (filter.test(r)) {
                result.add(r);
            }
        }
        result.sort((a, b) -> b.id.compareTo(a.id));
        return result;
    }

    /** Tag to number of records, over the whole history. */
    public synchronized Map<String, Integer> tagCounts() {
        Map<String, Integer> counts = new TreeMap<>();
        for (NotificationRecord r : records.values()) {
            String tag = r.tag;
            if (tag != null && !tag.isBlank()) {
                counts.merge(tag, 1, Integer::sum);
            }
        }
        return counts;
    }

    public synchronized int size() {
        return records.size();
    }

    public synchronized long mediaBytes() {
        long total = 0;
        for (NotificationRecord r : records.values()) {
            if (NotificationRecord.MEDIA_STORED.equals(r.mediaStatus)) {
                total += r.mediaSize;
            }
        }
        return total;
    }

    /**
     * Drops records older than {@code maxAge} or beyond {@code maxEntries}, deletes images older than
     * {@code mediaMaxAge} or beyond {@code mediaMaxBytes} in total (oldest first, the record stays), removes files in
     * the media folder that no record points to, and rewrites the file.
     */
    public synchronized void prune(long now, Duration maxAge, int maxEntries, Duration mediaMaxAge,
            long mediaMaxBytes) {
        long oldest = now - maxAge.toMillis();
        List<NotificationRecord> sorted = new ArrayList<>(records.values());
        sorted.sort((a, b) -> b.id.compareTo(a.id));
        long mediaOldest = now - mediaMaxAge.toMillis();
        long mediaTotal = 0;
        int kept = 0;
        for (NotificationRecord r : sorted) {
            if (r.timestamp < oldest || kept >= maxEntries) {
                records.remove(r.id);
                deleteMedia(r);
                continue;
            }
            kept++;
            if (NotificationRecord.MEDIA_STORED.equals(r.mediaStatus)) {
                if (r.timestamp < mediaOldest || mediaTotal + r.mediaSize > mediaMaxBytes) {
                    deleteMedia(r);
                    r.mediaStatus = NotificationRecord.MEDIA_EXPIRED;
                    r.mediaFile = null;
                } else {
                    mediaTotal += r.mediaSize;
                }
            }
        }
        deleteOrphanMedia();
        rewrite();
    }

    private void deleteOrphanMedia() {
        Set<String> known = new HashSet<>();
        for (NotificationRecord r : records.values()) {
            String f = r.mediaFile;
            if (f != null) {
                known.add(f);
            }
        }
        try (DirectoryStream<Path> files = Files.newDirectoryStream(mediaDir)) {
            for (Path p : files) {
                String name = p.getFileName().toString();
                // a capture still writing uses a .part name
                if (!known.contains(name) && !name.endsWith(".part")) {
                    Files.deleteIfExists(p);
                }
            }
        } catch (IOException e) {
            logger.debug("Could not clean {}: {}", mediaDir, e.getMessage());
        }
    }

    private void deleteMedia(NotificationRecord r) {
        String f = r.mediaFile;
        if (f != null) {
            try {
                Files.deleteIfExists(mediaDir.resolve(f));
            } catch (IOException e) {
                logger.debug("Could not delete {}: {}", f, e.getMessage());
            }
        }
    }

    private void appendLine(NotificationRecord r) {
        try (BufferedWriter w = Files.newBufferedWriter(file, StandardCharsets.UTF_8, StandardOpenOption.CREATE,
                StandardOpenOption.APPEND)) {
            w.write(r.toJson().toString());
            w.write('\n');
        } catch (IOException e) {
            logger.warn("Could not write notification history {}: {}", file, e.getMessage());
        }
    }

    private void rewrite() {
        Path tmp = dir.resolve(FILE_NAME + ".tmp");
        try (BufferedWriter w = Files.newBufferedWriter(tmp, StandardCharsets.UTF_8)) {
            for (NotificationRecord r : records.values()) {
                w.write(r.toJson().toString());
                w.write('\n');
            }
        } catch (IOException e) {
            logger.warn("Could not write notification history {}: {}", tmp, e.getMessage());
            return;
        }
        try {
            Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } catch (IOException e) {
            logger.warn("Could not replace notification history {}: {}", file, e.getMessage());
        }
    }
}
