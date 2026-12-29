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

import java.io.IOException;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Consumer;
import java.util.function.Predicate;
import java.util.function.Supplier;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.openhab.core.OpenHAB;
import org.openhab.core.common.NamedThreadFactory;
import org.openhab.core.items.Item;
import org.openhab.core.items.ItemRegistry;
import org.openhab.core.library.types.RawType;
import org.openhab.core.storage.Storage;
import org.openhab.core.storage.StorageService;
import org.openhab.core.types.State;
import org.osgi.service.component.annotations.Activate;
import org.osgi.service.component.annotations.Component;
import org.osgi.service.component.annotations.ConfigurationPolicy;
import org.osgi.service.component.annotations.Deactivate;
import org.osgi.service.component.annotations.Modified;
import org.osgi.service.component.annotations.Reference;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Keeps a local copy of the notifications sent through the cloud connector.
 *
 * <p>
 * The picture of an {@code item:} attachment is copied when the notification is sent: the app loads it from the item
 * when the notification is opened, so an old alert would otherwise show the current camera picture. Nothing is
 * downloaded for the history.
 *
 * @author Stamate Viorel - Initial contribution
 */
@NonNullByDefault
@Component(service = NotificationHistoryService.class, configurationPid = NotificationHistoryService.PID, configurationPolicy = ConfigurationPolicy.OPTIONAL)
public class NotificationHistoryService {

    /** Shared with the cloud connector, so the settings are on the add-on's configuration page. */
    public static final String PID = "org.openhab.openhabcloud";
    /** Also published as service property: the REST resource only exists while it is not false. */
    public static final String CFG_ENABLED = "notificationHistory";
    static final String CFG_MAX_ENTRIES = "notificationHistoryMaxEntries";

    static final String STORAGE_NAME = "org.openhab.openhabcloud.notifications";
    static final int MEDIA_MAX_BYTES = 10 * 1024 * 1024;
    /** of all pictures together: a camera snapshot is about 1 MB, too much to keep one for every notification */
    static final long MEDIA_TOTAL_MAX_BYTES = 1024L * 1024 * 1024;
    static final long MAX_PENDING_BYTES = 32L * 1024 * 1024;
    static final String DOWNLOAD_TYPE = "application/octet-stream";
    private static final Duration HIDE_TAG_WINDOW = Duration.ofDays(1);

    private final Logger logger = LoggerFactory.getLogger(NotificationHistoryService.class);

    private final ItemRegistry itemRegistry;
    private final Storage<NotificationRecord> storage;
    private final Path mediaDir;
    /** a single thread: a cleanup never sees the file of a picture that is still being added */
    private final ScheduledExecutorService executor;
    private final AtomicLong pendingBytes = new AtomicLong();
    private final AtomicBoolean cleanupWaiting = new AtomicBoolean();
    private long lastId;
    private volatile boolean closed;

    private volatile boolean enabled = true;
    private volatile int maxEntries;

    @Activate
    public NotificationHistoryService(final @Reference ItemRegistry itemRegistry,
            final @Reference StorageService storageService, Map<String, Object> config) {
        this(itemRegistry, storageService, Paths.get(OpenHAB.getUserDataFolder(), "openhabcloud", "media"),
                Executors.newSingleThreadScheduledExecutor(new NamedThreadFactory("openhabcloud-history")), config);
    }

    NotificationHistoryService(ItemRegistry itemRegistry, StorageService storageService, Path mediaDir,
            ScheduledExecutorService executor, Map<String, Object> config) {
        this.itemRegistry = itemRegistry;
        this.mediaDir = mediaDir;
        this.executor = executor;
        this.storage = storageService.getStorage(STORAGE_NAME, NotificationRecord.class.getClassLoader());
        // new ids continue after the highest kept one, also when the clock was set back
        storage.getKeys().stream().max(Comparator.naturalOrder()).ifPresent(id -> lastId = Long.parseLong(id));
        applyConfig(config);
        executor.scheduleWithFixedDelay(this::cleanup, 1, 60, TimeUnit.MINUTES);
    }

    @Modified
    protected void modified(Map<String, Object> config) {
        applyConfig(config);
        requestCleanup();
    }

    @Deactivate
    protected void deactivate() {
        // the next instance gets its own storage for the same file, so this one must not write any more
        synchronized (this) {
            closed = true;
        }
        executor.shutdownNow();
    }

    private void applyConfig(Map<String, Object> config) {
        enabled = !"false".equalsIgnoreCase(String.valueOf(config.get(CFG_ENABLED)));
        maxEntries = intValue(config.get(CFG_MAX_ENTRIES), 5000);
    }

    private static int intValue(@Nullable Object value, int fallback) {
        try {
            int v = value == null ? 0 : (int) Double.parseDouble(value.toString().trim());
            return v > 0 ? v : fallback;
        } catch (NumberFormatException e) {
            return fallback;
        }
    }

    /**
     * Reads without the lock, a rule that sends a notification must not wait for it.
     *
     * @return the newest notifications first
     */
    public List<NotificationRecord> getAll() {
        return storage.getKeys().stream().sorted(Comparator.reverseOrder()).map(storage::get).filter(Objects::nonNull)
                .toList();
    }

    public synchronized @Nullable NotificationRecord get(String id) {
        return storage.get(id);
    }

    /** @return false when there is no such notification */
    public synchronized boolean remove(String id) {
        NotificationRecord r = closed ? null : storage.remove(id);
        if (r == null) {
            return false;
        }
        requestCleanup();
        return true;
    }

    public @Nullable Path getMedia(NotificationRecord r) {
        String type = r.mediaType;
        return type == null ? null : mediaDir.resolve(r.id + extension(type));
    }

    /** @param sent whether the cloud connector actually passed it on */
    public void recordSent(String kind, @Nullable String userId, String message, @Nullable String icon,
            @Nullable String tag, @Nullable String title, @Nullable String referenceId, @Nullable String onClickAction,
            @Nullable String mediaAttachmentUrl, @Nullable String actionButton1, @Nullable String actionButton2,
            @Nullable String actionButton3, boolean sent) {
        if (!enabled) {
            return;
        }
        List<String> buttons = new ArrayList<>();
        for (String button : new @Nullable String[] { actionButton1, actionButton2, actionButton3 }) {
            if (button != null && !button.isBlank()) {
                buttons.add(button);
            }
        }
        try {
            NotificationRecord r = new NotificationRecord();
            r.kind = kind;
            r.userId = userId;
            r.message = message;
            r.icon = icon;
            r.tag = tag;
            r.title = title;
            r.referenceId = referenceId;
            r.onClickAction = onClickAction;
            r.actionButtons = buttons;
            r.sent = sent;
            synchronized (this) {
                if (closed) {
                    return;
                }
                r.timestamp = System.currentTimeMillis();
                lastId = Math.max(r.timestamp, lastId + 1);
                r.id = String.format(Locale.ROOT, "%013d", lastId);
                storage.put(r.id, r);
                if (storage.getKeys().size() > maxEntries) {
                    requestCleanup();
                }
            }
            if (mediaAttachmentUrl != null) {
                keepPicture(r.id, mediaAttachmentUrl.trim());
            }
        } catch (RuntimeException e) {
            // the history must never stop a notification from going out
            logger.warn("Could not record notification: {}", e.getMessage());
        }
    }

    private void keepPicture(String id, String attachment) {
        String source = attachment;
        if (attachment.regionMatches(true, 0, "item:", 0, 5)) {
            Item item = itemRegistry.get(attachment.substring(5).trim());
            State state = item == null ? null : item.getState();
            if (state instanceof RawType raw) {
                // the item can already have another picture when it is written
                byte[] bytes = raw.getBytes();
                submitPicture(id, bytes.length, bytes.length, () -> bytes);
                return;
            }
            source = state == null ? "" : state.toFullString().trim();
        }
        if (source.regionMatches(true, 0, "data:", 0, 5)) {
            String inline = source;
            submitPicture(id, inline.length() * 3L / 4, inline.length(), () -> RawType.valueOf(inline).getBytes());
        }
    }

    private void submitPicture(String id, long size, long held, Supplier<byte[]> picture) {
        if (size > MEDIA_MAX_BYTES) {
            logger.debug("Picture of notification {} is larger than 10 MB, not kept", id);
            return;
        }
        if (pendingBytes.addAndGet(held) > MAX_PENDING_BYTES || !submit(() -> {
            try {
                savePicture(id, picture);
            } finally {
                pendingBytes.addAndGet(-held);
            }
        })) {
            pendingBytes.addAndGet(-held);
            logger.debug("Too many pictures waiting, the one of notification {} is not kept", id);
        }
    }

    private void savePicture(String id, Supplier<byte[]> picture) {
        try {
            byte[] bytes = picture.get();
            if (bytes.length == 0) {
                return;
            }
            String type = sniffType(bytes);
            Files.createDirectories(mediaDir);
            Files.write(mediaDir.resolve(id + extension(type)), bytes);
            update(id, r -> {
                r.mediaType = type;
                r.mediaSize = bytes.length;
            });
        } catch (IOException | RuntimeException e) {
            // the message can repeat a whole inline picture
            logger.warn("Could not keep the picture of notification {}: {}", id, e.getClass().getSimpleName());
        }
        requestCleanup();
    }

    /** @param userId the only recipient it was hidden for, or null when it was hidden for everyone */
    public void recordHiddenByReferenceId(@Nullable String userId, String referenceId) {
        markHidden(userId, r -> referenceId.equals(r.referenceId));
    }

    /** @param userId the only recipient it was hidden for, or null when it was hidden for everyone */
    public void recordHiddenByTag(@Nullable String userId, String tag) {
        long since = System.currentTimeMillis() - HIDE_TAG_WINDOW.toMillis();
        markHidden(userId, r -> tag.equals(r.tag) && r.timestamp >= since);
    }

    private void markHidden(@Nullable String userId, Predicate<NotificationRecord> filter) {
        long now = System.currentTimeMillis();
        String lastSent;
        synchronized (this) {
            lastSent = String.format(Locale.ROOT, "%013d", lastId);
        }
        submit(() -> {
            for (NotificationRecord r : getAll()) {
                // a broadcast hidden for one user is still visible to the others
                if (r.sent && r.hiddenAt == null && r.id.compareTo(lastSent) <= 0
                        && (userId == null || userId.equals(r.userId)) && filter.test(r)) {
                    update(r.id, kept -> kept.hiddenAt = now);
                }
            }
        });
    }

    /** Changes a notification unless it was deleted in the meantime. */
    private synchronized void update(String id, Consumer<NotificationRecord> change) {
        NotificationRecord r = closed ? null : storage.get(id);
        if (r != null) {
            change.accept(r);
            storage.put(id, r);
        }
    }

    /** A cleanup reads the whole history, so a burst of notifications shares one. */
    private void requestCleanup() {
        if (cleanupWaiting.compareAndSet(false, true)) {
            try {
                executor.schedule(() -> {
                    cleanupWaiting.set(false);
                    cleanup();
                }, 1, TimeUnit.MINUTES);
            } catch (RejectedExecutionException e) {
                // stopped, the next start cleans up
            }
        }
    }

    /**
     * Applies the limits, oldest first, and deletes the files that no notification refers to. Only the changes take
     * the lock, a rule that sends a notification must not wait for the scan.
     */
    void cleanup() {
        if (closed) {
            return;
        }
        try {
            long mediaBytes = 0;
            int count = 0;
            Set<String> withPicture = new HashSet<>();
            for (String id : storage.getKeys().stream().sorted(Comparator.reverseOrder()).toList()) {
                NotificationRecord r = storage.get(id);
                if (r == null) {
                    // could not be read, which is no reason to delete anything
                    withPicture.add(id);
                    continue;
                }
                if (++count > maxEntries) {
                    drop(id);
                } else if (r.mediaType != null) {
                    mediaBytes += r.mediaSize;
                    if (mediaBytes > MEDIA_TOTAL_MAX_BYTES) {
                        update(id, kept -> {
                            kept.mediaType = null;
                            kept.mediaSize = 0;
                        });
                    } else {
                        withPicture.add(id);
                    }
                }
            }
            if (Files.isDirectory(mediaDir)) {
                try (DirectoryStream<Path> files = Files.newDirectoryStream(mediaDir)) {
                    for (Path file : files) {
                        if (!withPicture.contains(file.getFileName().toString().split("\\.")[0])) {
                            deleteFile(file);
                        }
                    }
                }
            }
        } catch (IOException | RuntimeException e) {
            logger.warn("Could not clean up the notification history: {}", e.getMessage());
        }
    }

    private synchronized void drop(String id) {
        if (!closed) {
            storage.remove(id);
        }
    }

    private synchronized void deleteFile(Path file) throws IOException {
        // after a restart it can be a picture of the next instance
        if (!closed) {
            Files.deleteIfExists(file);
        }
    }

    private boolean submit(Runnable task) {
        try {
            executor.execute(task);
            return true;
        } catch (RejectedExecutionException e) {
            return false;
        }
    }

    /** The type is taken from the bytes, never from what the source claims. */
    static String sniffType(byte[] b) {
        if (startsWith(b, 0, "\u00ff\u00d8\u00ff")) {
            return "image/jpeg";
        }
        if (startsWith(b, 0, "\u0089PNG")) {
            return "image/png";
        }
        if (startsWith(b, 0, "GIF8")) {
            return "image/gif";
        }
        if (startsWith(b, 0, "RIFF") && startsWith(b, 8, "WEBP")) {
            return "image/webp";
        }
        return DOWNLOAD_TYPE;
    }

    private static boolean startsWith(byte[] b, int offset, String magic) {
        for (int i = 0; i < magic.length(); i++) {
            if (offset + i >= b.length || (b[offset + i] & 0xff) != magic.charAt(i)) {
                return false;
            }
        }
        return true;
    }

    private static String extension(String type) {
        return DOWNLOAD_TYPE.equals(type) ? ".bin" : type.replace("image/", ".");
    }
}
