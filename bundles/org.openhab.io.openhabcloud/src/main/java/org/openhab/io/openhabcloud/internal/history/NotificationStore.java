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
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.function.BooleanSupplier;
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
 * when the file is read back, a deletion appends a line with {@code "deleted": true}. {@link #prune} rewrites the file
 * without the superseded lines. A change is only applied in memory once it is on disk, except for a picture that
 * failed: reading the file back gives the same state.
 *
 * @author Stamate Viorel - Initial contribution
 */
@NonNullByDefault
public class NotificationStore {

    static final String FILE_NAME = "notifications.jsonl";
    static final String MEDIA_DIR = "media";
    static final String PART_SUFFIX = ".part";
    private static final String DELETED = "deleted";
    private static final Duration STALE_PART = Duration.ofHours(1);

    private final Logger logger = LoggerFactory.getLogger(NotificationStore.class);

    private final Path dir;
    private final Path file;
    private final Path mediaDir;
    private final LinkedHashMap<String, NotificationRecord> records = new LinkedHashMap<>();
    private final Object idLock = new Object();
    private long lastTimestamp;
    private int sequence;
    private boolean closed;
    /** until the file was read, nothing may be written: a prune would replace it with what is in memory */
    private boolean loaded;
    /** the file ends in an unfinished line, which the next one must not be joined to */
    private boolean brokenTail;

    public NotificationStore(Path dir) {
        this.dir = dir;
        this.file = dir.resolve(FILE_NAME);
        this.mediaDir = dir.resolve(MEDIA_DIR);
    }

    public synchronized void load() throws IOException {
        loaded = false;
        Files.createDirectories(mediaDir);
        byte[] content;
        try {
            content = Files.readAllBytes(file);
        } catch (NoSuchFileException e) {
            content = new byte[0];
        }
        records.clear();
        brokenTail = content.length > 0 && content[content.length - 1] != '\n';
        int bad = 0;
        // decoded leniently: a line cut off inside a character must not make the whole file unreadable
        for (String line : new String(content, StandardCharsets.UTF_8).split("\n")) {
            if (line.isBlank()) {
                continue;
            }
            try {
                JSONObject o = new JSONObject(line);
                if (o.optBoolean(DELETED)) {
                    records.remove(o.getString("id"));
                } else {
                    NotificationRecord r = NotificationRecord.fromJson(o);
                    records.put(r.id, r);
                }
            } catch (JSONException e) {
                bad++;
            }
        }
        if (bad > 0) {
            logger.warn("Skipped {} unreadable lines in {}", bad, file);
        }
        // a picture still being saved when openHAB stopped is never finished
        for (NotificationRecord r : records.values()) {
            if (NotificationRecord.MEDIA_PENDING.equals(r.mediaStatus)) {
                r.mediaStatus = NotificationRecord.MEDIA_FAILED;
                r.mediaError = "not finished before openHAB stopped";
            }
        }
        // new ids continue after the highest kept one, also when the clock was set back
        String highest = records.keySet().stream().max(String::compareTo).orElse(null);
        if (highest != null) {
            int dash = highest.indexOf('-');
            try {
                long timestamp = Long.parseLong(highest.substring(0, dash));
                int number = Integer.parseInt(highest.substring(dash + 1));
                synchronized (idLock) {
                    // ids can already have been given out when an earlier read failed
                    if (timestamp > lastTimestamp || timestamp == lastTimestamp && number > sequence) {
                        lastTimestamp = timestamp;
                        sequence = number;
                    }
                }
            } catch (RuntimeException e) {
                logger.debug("Unexpected notification id {}", highest);
            }
        }
        loaded = true;
    }

    /** Reads the file now if that failed before. */
    private void ensureLoaded() throws IOException {
        if (!loaded) {
            load();
        }
    }

    /** Gives every picture still being saved an end state; the work behind it was dropped. */
    public synchronized void failPending(String error) throws IOException {
        if (closed) {
            return;
        }
        List<NotificationRecord> failed = new ArrayList<>();
        for (NotificationRecord r : records.values()) {
            if (NotificationRecord.MEDIA_PENDING.equals(r.mediaStatus)) {
                r.mediaStatus = NotificationRecord.MEDIA_FAILED;
                r.mediaError = error;
                failed.add(r);
            }
        }
        for (NotificationRecord r : failed) {
            appendLine(r.toJson());
        }
    }

    /** After this the store changes nothing on disk any more: work still queued from before is dropped. */
    public synchronized void close() {
        closed = true;
    }

    public Path getMediaDir() {
        return mediaDir;
    }

    /**
     * Ids sort by time as text, are unique within this store and are safe as file names. Uses its own lock, so a
     * sender never waits for a write or a prune.
     */
    public String nextId(long timestamp) {
        synchronized (idLock) {
            if (timestamp <= lastTimestamp) {
                sequence++;
            } else {
                lastTimestamp = timestamp;
                sequence = 0;
            }
            return String.format(Locale.ROOT, "%013d-%06d", lastTimestamp, sequence);
        }
    }

    /**
     * Adds a record, if {@code valid} still holds, and drops the oldest ones beyond {@code maxEntries}. When dropping
     * fails the record is still added; the next add or prune drops them.
     *
     * @return false when it was not added
     */
    public synchronized boolean add(NotificationRecord r, int maxEntries, BooleanSupplier valid) throws IOException {
        if (closed || !valid.getAsBoolean()) {
            return false;
        }
        ensureLoaded();
        appendLine(r.toJson());
        records.put(r.id, r);
        if (records.size() > maxEntries) {
            List<NotificationRecord> sorted = sortedNewestFirst();
            try {
                for (NotificationRecord old : sorted.subList(maxEntries, sorted.size())) {
                    appendLine(tombstone(old.id));
                    records.remove(old.id);
                    deleteMedia(old);
                }
            } catch (IOException e) {
                logger.warn("Could not drop the oldest notifications: {}", e.getMessage());
            }
        }
        return true;
    }

    public synchronized @Nullable NotificationRecord get(String id) {
        NotificationRecord r = lookup(id);
        return r == null ? null : r.copy();
    }

    /** @return false when there is no such record */
    public synchronized boolean remove(String id) throws IOException {
        if (closed) {
            return false;
        }
        ensureLoaded();
        NotificationRecord r = lookup(id);
        if (r == null) {
            return false;
        }
        appendLine(tombstone(id));
        records.remove(id);
        deleteMedia(r);
        return true;
    }

    public synchronized int clear() throws IOException {
        if (closed) {
            return 0;
        }
        ensureLoaded();
        writeAll(List.of());
        int n = records.size();
        records.values().forEach(this::deleteMedia);
        records.clear();
        return n;
    }

    /** Marks every visible record matching the filter as hidden on the phones. */
    public synchronized void markHidden(Predicate<NotificationRecord> filter, long when, BooleanSupplier valid)
            throws IOException {
        if (closed || !valid.getAsBoolean()) {
            return;
        }
        ensureLoaded();
        for (NotificationRecord r : records.values()) {
            if (r.hiddenAt == 0 && filter.test(r)) {
                NotificationRecord changed = r.copy();
                changed.hiddenAt = when;
                appendLine(changed.toJson());
                r.hiddenAt = when;
            }
        }
    }

    /**
     * Moves a finished {@code .part} file in place as the picture of record {@code id}, if the record still exists and
     * {@code valid} still holds, making room by expiring the oldest pictures beyond {@code maxBytes}. The move and the
     * record change happen under the lock {@link #prune} takes, so a picture is never seen without its record.
     *
     * @return false when the picture was not kept; the part file is then deleted
     */
    public synchronized boolean commitMedia(String id, Path part, String fileName, String type, long size,
            long maxBytes, BooleanSupplier valid) throws IOException {
        NotificationRecord r = lookup(id);
        if (closed || r == null || !valid.getAsBoolean()) {
            Files.deleteIfExists(part);
            return false;
        }
        if (size > maxBytes) {
            Files.deleteIfExists(part);
            NotificationRecord changed = r.copy();
            changed.mediaStatus = NotificationRecord.MEDIA_FAILED;
            changed.mediaError = "attachment larger than the storage limit";
            appendLine(changed.toJson());
            records.put(id, changed);
            return false;
        }
        // make room oldest first, the incoming picture in its place by age: a late download never pushes out a
        // newer picture
        long total = mediaBytes() + size;
        List<NotificationRecord> toExpire = new ArrayList<>();
        List<NotificationRecord> oldestFirst = sortedNewestFirst();
        Collections.reverse(oldestFirst);
        for (NotificationRecord old : oldestFirst) {
            if (total <= maxBytes) {
                break;
            }
            if (old.id.equals(id)) {
                Files.deleteIfExists(part);
                NotificationRecord changed = r.copy();
                changed.mediaStatus = NotificationRecord.MEDIA_EXPIRED;
                appendLine(changed.toJson());
                records.put(id, changed);
                return false;
            }
            if (NotificationRecord.MEDIA_STORED.equals(old.mediaStatus)) {
                total -= old.mediaSize;
                toExpire.add(old);
            }
        }
        for (NotificationRecord old : toExpire) {
            expire(old);
        }
        NotificationRecord changed = r.copy();
        changed.mediaStatus = NotificationRecord.MEDIA_STORED;
        changed.mediaFile = fileName;
        changed.mediaType = type;
        changed.mediaSize = size;
        changed.mediaError = null;
        Files.move(part, mediaDir.resolve(fileName), StandardCopyOption.REPLACE_EXISTING,
                StandardCopyOption.ATOMIC_MOVE);
        try {
            appendLine(changed.toJson());
        } catch (IOException e) {
            Files.deleteIfExists(mediaDir.resolve(fileName));
            throw e;
        }
        records.put(id, changed);
        return true;
    }

    /** Records why no picture was kept for record {@code id}. */
    public synchronized void failMedia(String id, String error, BooleanSupplier valid) throws IOException {
        NotificationRecord r = lookup(id);
        if (closed || r == null || !valid.getAsBoolean()) {
            return;
        }
        NotificationRecord changed = r.copy();
        changed.mediaStatus = NotificationRecord.MEDIA_FAILED;
        changed.mediaError = error;
        records.put(id, changed);
        appendLine(changed.toJson());
    }

    public synchronized List<NotificationRecord> find(Predicate<NotificationRecord> filter) {
        List<NotificationRecord> result = new ArrayList<>();
        for (NotificationRecord r : records.values()) {
            if (filter.test(r)) {
                result.add(r.copy());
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
     * Drops records older than {@code maxAge} or beyond {@code maxEntries}, expires pictures older than
     * {@code mediaMaxAge} or beyond {@code mediaMaxBytes} in total (oldest first, the record stays), rewrites the file
     * and only then deletes the files, including those in the media folder no record points to.
     */
    public synchronized void prune(long now, Duration maxAge, int maxEntries, Duration mediaMaxAge, long mediaMaxBytes)
            throws IOException {
        if (closed) {
            return;
        }
        ensureLoaded();
        long oldest = now - maxAge.toMillis();
        long mediaOldest = now - mediaMaxAge.toMillis();
        long mediaTotal = 0;
        LinkedHashMap<String, NotificationRecord> kept = new LinkedHashMap<>();
        List<NotificationRecord> dropped = new ArrayList<>();
        for (NotificationRecord r : sortedNewestFirst()) {
            if (r.timestamp < oldest || kept.size() >= maxEntries) {
                dropped.add(r);
                continue;
            }
            NotificationRecord k = r.copy();
            if (NotificationRecord.MEDIA_STORED.equals(k.mediaStatus)) {
                if (k.timestamp < mediaOldest || mediaTotal + k.mediaSize > mediaMaxBytes) {
                    dropped.add(r);
                    k.mediaStatus = NotificationRecord.MEDIA_EXPIRED;
                    k.mediaFile = null;
                } else {
                    mediaTotal += k.mediaSize;
                }
            }
            kept.put(k.id, k);
        }
        List<NotificationRecord> oldestFirst = new ArrayList<>(kept.values());
        Collections.reverse(oldestFirst);
        List<JSONObject> lines = new ArrayList<>();
        oldestFirst.forEach(r -> lines.add(r.toJson()));
        writeAll(lines);
        records.clear();
        oldestFirst.forEach(r -> records.put(r.id, r));
        dropped.forEach(this::deleteMedia);
        deleteOrphanMedia(now);
    }

    private void expire(NotificationRecord r) throws IOException {
        NotificationRecord changed = r.copy();
        changed.mediaStatus = NotificationRecord.MEDIA_EXPIRED;
        changed.mediaFile = null;
        appendLine(changed.toJson());
        records.put(r.id, changed);
        deleteMedia(r);
    }

    private @Nullable NotificationRecord lookup(String id) {
        return records.get(id);
    }

    private List<NotificationRecord> sortedNewestFirst() {
        List<NotificationRecord> sorted = new ArrayList<>(records.values());
        sorted.sort((a, b) -> b.id.compareTo(a.id));
        return sorted;
    }

    private void deleteOrphanMedia(long now) {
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
                if (known.contains(name)) {
                    continue;
                }
                // a capture still writing uses a .part name; one left over from a crash is cleaned up later
                if (!name.endsWith(PART_SUFFIX)
                        || Files.getLastModifiedTime(p).toMillis() < now - STALE_PART.toMillis()) {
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

    private static JSONObject tombstone(String id) {
        return new JSONObject().put("id", id).put(DELETED, true);
    }

    void appendLine(JSONObject line) throws IOException {
        try (BufferedWriter w = Files.newBufferedWriter(file, StandardCharsets.UTF_8, StandardOpenOption.CREATE,
                StandardOpenOption.APPEND)) {
            if (brokenTail) {
                w.write('\n');
            }
            brokenTail = true;
            w.write(line.toString());
            w.write('\n');
        }
        brokenTail = false;
    }

    private void writeAll(List<JSONObject> lines) throws IOException {
        Path tmp = dir.resolve(FILE_NAME + ".tmp");
        try (BufferedWriter w = Files.newBufferedWriter(tmp, StandardCharsets.UTF_8)) {
            for (JSONObject line : lines) {
                w.write(line.toString());
                w.write('\n');
            }
        }
        Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        brokenTail = false;
    }
}
