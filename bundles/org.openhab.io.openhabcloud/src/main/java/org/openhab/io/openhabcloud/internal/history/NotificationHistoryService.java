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
import java.net.URI;
import java.net.URISyntaxException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.Executor;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.BooleanSupplier;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.eclipse.jetty.client.CompletableResponseListener;
import org.eclipse.jetty.client.ContentResponse;
import org.eclipse.jetty.client.HttpClient;
import org.eclipse.jetty.client.Request;
import org.eclipse.jetty.http.HttpHeader;
import org.openhab.core.OpenHAB;
import org.openhab.core.common.NamedThreadFactory;
import org.openhab.core.common.ThreadPoolManager;
import org.openhab.core.io.net.http.HttpClientFactory;
import org.openhab.core.items.Item;
import org.openhab.core.items.ItemRegistry;
import org.openhab.core.library.types.RawType;
import org.openhab.core.types.State;
import org.openhab.io.openhabcloud.NotificationHistory;
import org.osgi.service.component.annotations.Activate;
import org.osgi.service.component.annotations.Component;
import org.osgi.service.component.annotations.ConfigurationPolicy;
import org.osgi.service.component.annotations.Deactivate;
import org.osgi.service.component.annotations.Modified;
import org.osgi.service.component.annotations.Reference;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Records every notification the cloud connector sends, and copies the attached picture at the moment of sending: an
 * {@code item:} attachment is resolved by the phone when the notification is opened, so without a copy the history
 * would show today's camera picture instead of the one that went with the alert.
 *
 * <p>
 * The caller only builds the record in memory; writing it, and downloading or saving its picture, happens on the
 * history's own threads, with a bounded amount of work and picture bytes waiting.
 *
 * @author Stamate Viorel - Initial contribution
 */
@NonNullByDefault
@Component(service = { NotificationHistory.class,
        NotificationHistoryService.class }, configurationPid = NotificationHistoryService.PID, configurationPolicy = ConfigurationPolicy.OPTIONAL)
public class NotificationHistoryService implements NotificationHistory {

    /** Shared with the cloud connector, so the settings are on the add-on's configuration page. */
    public static final String PID = "org.openhab.openhabcloud";
    /** Configuration key, also published as service property: the REST resource only exists while it is not false. */
    public static final String CFG_ENABLED = "notificationHistory";
    static final String CFG_DAYS = "notificationHistoryDays";
    static final String CFG_MAX_ENTRIES = "notificationHistoryMaxEntries";
    static final String CFG_MEDIA_DAYS = "notificationHistoryMediaDays";
    static final String CFG_MEDIA_MAX_SIZE = "notificationHistoryMediaMaxSize";
    static final String CFG_MEDIA_ORIGINS = "notificationHistoryMediaOrigins";

    static final int DEFAULT_DAYS = 90;
    static final int DEFAULT_MAX_ENTRIES = 5000;
    static final int DEFAULT_MEDIA_DAYS = 30;
    static final int DEFAULT_MEDIA_MAX_MB = 1024;
    static final int MEDIA_MAX_BYTES = 10 * 1024 * 1024;
    static final long MAX_PENDING_BYTES = 32L * 1024 * 1024;
    private static final String TOO_LARGE = "attachment larger than 10 MB";
    private static final int MEDIA_TIMEOUT_SECONDS = 15;
    private static final int MAX_REDIRECTS = 3;
    private static final int WRITE_QUEUE = 500;
    private static final int FETCH_QUEUE = 16;
    private static final Duration HIDE_TAG_WINDOW = Duration.ofDays(1);

    /** Types shown in the browser; anything else is only offered as a download. */
    static final Set<String> INLINE_TYPES = Set.of("image/jpeg", "image/png", "image/gif", "image/webp", "video/mp4");
    static final String DOWNLOAD_TYPE = "application/octet-stream";

    private final Logger logger = LoggerFactory.getLogger(NotificationHistoryService.class);

    private final ItemRegistry itemRegistry;
    private final HttpClient httpClient;
    private final Executor writer;
    private final Executor fetcher;
    private final NotificationStore store;
    private final AtomicInteger generation = new AtomicInteger();
    private final AtomicLong pendingBytes = new AtomicLong();

    private volatile boolean enabled = true;
    private volatile Duration maxAge = Duration.ofDays(DEFAULT_DAYS);
    private volatile int maxEntries = DEFAULT_MAX_ENTRIES;
    private volatile Duration mediaMaxAge = Duration.ofDays(DEFAULT_MEDIA_DAYS);
    private volatile long mediaMaxBytes = DEFAULT_MEDIA_MAX_MB * 1024L * 1024L;
    private volatile Set<String> mediaOrigins = Set.of();
    private @Nullable ScheduledFuture<?> pruneJob;

    @Activate
    public NotificationHistoryService(final @Reference ItemRegistry itemRegistry,
            final @Reference HttpClientFactory httpClientFactory, Map<String, Object> config) {
        this(itemRegistry, httpClientFactory.getCommonHttpClient(),
                Paths.get(OpenHAB.getUserDataFolder(), "openhabcloud", "history"),
                ThreadPoolManager.getScheduledPool("openhabcloud-history"), boundedExecutor("write", WRITE_QUEUE),
                boundedExecutor("fetch", FETCH_QUEUE), config);
    }

    NotificationHistoryService(ItemRegistry itemRegistry, HttpClient httpClient, Path folder,
            ScheduledExecutorService scheduler, Executor writer, Executor fetcher, Map<String, Object> config) {
        this.itemRegistry = itemRegistry;
        this.httpClient = httpClient;
        this.writer = writer;
        this.fetcher = fetcher;
        this.store = new NotificationStore(folder);
        applyConfig(config);
        try {
            store.load();
        } catch (IOException e) {
            logger.warn("Could not read the notification history: {}", e.getMessage());
        }
        pruneJob = scheduler.scheduleWithFixedDelay(this::prune, 1, 60, TimeUnit.MINUTES);
    }

    private static ExecutorService boundedExecutor(String name, int queue) {
        return new ThreadPoolExecutor(1, 1, 0, TimeUnit.SECONDS, new ArrayBlockingQueue<>(queue),
                new NamedThreadFactory("openhabcloud-history-" + name));
    }

    @Modified
    protected void modified(Map<String, Object> config) {
        boolean wasEnabled = enabled;
        applyConfig(config);
        if (wasEnabled && !enabled) {
            synchronized (store) {
                invalidate();
                try {
                    store.failPending("history switched off while saving");
                } catch (IOException e) {
                    logger.warn("Could not write the notification history: {}", e.getMessage());
                }
            }
        }
        submit(writer, this::prune);
    }

    @Deactivate
    protected void deactivate() {
        invalidate();
        store.close();
        ScheduledFuture<?> job = pruneJob;
        if (job != null) {
            job.cancel(false);
        }
        for (Executor e : new Executor[] { writer, fetcher }) {
            if (e instanceof ExecutorService service) {
                service.shutdownNow();
            }
        }
    }

    /** Work queued before this never reaches the store: the store checks the generation under its own lock. */
    private void invalidate() {
        synchronized (store) {
            generation.incrementAndGet();
        }
    }

    /** Clears the history; notifications still queued from before are dropped too. */
    public int clear() throws IOException {
        synchronized (store) {
            int removed = store.clear();
            invalidate();
            return removed;
        }
    }

    private void applyConfig(Map<String, Object> config) {
        enabled = !"false".equalsIgnoreCase(String.valueOf(config.getOrDefault(CFG_ENABLED, "true")));
        maxAge = Duration.ofDays(intValue(config.get(CFG_DAYS), DEFAULT_DAYS));
        maxEntries = intValue(config.get(CFG_MAX_ENTRIES), DEFAULT_MAX_ENTRIES);
        mediaMaxAge = Duration.ofDays(intValue(config.get(CFG_MEDIA_DAYS), DEFAULT_MEDIA_DAYS));
        mediaMaxBytes = intValue(config.get(CFG_MEDIA_MAX_SIZE), DEFAULT_MEDIA_MAX_MB) * 1024L * 1024L;
        Set<String> origins = new HashSet<>();
        Object value = config.get(CFG_MEDIA_ORIGINS);
        if (value != null) {
            for (String entry : value.toString().split("[,\\s]+")) {
                if (!entry.isBlank()) {
                    String origin = configuredOrigin(entry);
                    if (origin != null) {
                        origins.add(origin);
                    } else {
                        logger.warn("Ignoring an entry of {} that is not an origin like https://cdn.example.com",
                                CFG_MEDIA_ORIGINS);
                    }
                }
            }
        }
        mediaOrigins = Set.copyOf(origins);
    }

    /** An entry with a path or credentials is refused, not shortened: it would allow more than what was written. */
    private static @Nullable String configuredOrigin(String entry) {
        try {
            URI uri = new URI(entry);
            String path = uri.getRawPath();
            boolean originOnly = (path == null || path.isEmpty() || "/".equals(path)) && uri.getRawUserInfo() == null
                    && uri.getRawQuery() == null && uri.getRawFragment() == null;
            return originOnly ? NotificationRecord.origin(uri) : null;
        } catch (URISyntaxException e) {
            return null;
        }
    }

    private static int intValue(@Nullable Object value, int fallback) {
        if (value == null) {
            return fallback;
        }
        try {
            int v = (int) Double.parseDouble(value.toString().trim());
            return v > 0 ? v : fallback;
        } catch (NumberFormatException e) {
            return fallback;
        }
    }

    public NotificationStore getStore() {
        return store;
    }

    public Duration getMaxAge() {
        return maxAge;
    }

    public Duration getMediaMaxAge() {
        return mediaMaxAge;
    }

    /** @param sent whether the cloud connector actually passed it on */
    public void recordSent(String kind, @Nullable String userId, String message, @Nullable String icon,
            @Nullable String tag, @Nullable String title, @Nullable String referenceId, @Nullable String onClickAction,
            @Nullable String mediaAttachmentUrl, @Nullable String actionButton1, @Nullable String actionButton2,
            @Nullable String actionButton3, boolean sent) {
        List<String> buttons = new ArrayList<>();
        for (String b : new @Nullable String[] { actionButton1, actionButton2, actionButton3 }) {
            if (b != null && !b.isBlank()) {
                buttons.add(b);
            }
        }
        record(kind, userId, message, icon, tag, title, referenceId, onClickAction, mediaAttachmentUrl, buttons, sent,
                sent ? null : "openHAB Cloud not connected");
    }

    @Override
    public void recordSuppressed(String message, @Nullable String icon, @Nullable String tag, @Nullable String title,
            @Nullable String mediaAttachmentUrl, @Nullable String reason) {
        record(NotificationRecord.KIND_BROADCAST, null, message, icon, tag, title, null, null, mediaAttachmentUrl,
                List.of(), false, reason == null || reason.isBlank() ? "suppressed" : reason);
    }

    /** @param userId the only recipient it was hidden for, or null when it was hidden for everyone */
    public void recordHiddenByReferenceId(@Nullable String userId, String referenceId) {
        int gen = generation.get();
        if (enabled) {
            long now = System.currentTimeMillis();
            persist(gen, valid -> store.markHidden(r -> referenceId.equals(r.referenceId) && hiddenFor(r, userId), now,
                    valid));
        }
    }

    /** @param userId the only recipient it was hidden for, or null when it was hidden for everyone */
    public void recordHiddenByTag(@Nullable String userId, String tag) {
        int gen = generation.get();
        if (enabled) {
            long now = System.currentTimeMillis();
            long since = now - HIDE_TAG_WINDOW.toMillis();
            persist(gen, valid -> store
                    .markHidden(r -> tag.equals(r.tag) && r.timestamp >= since && hiddenFor(r, userId), now, valid));
        }
    }

    /** A broadcast hidden for one user is still visible to the others, so it does not count as hidden. */
    private static boolean hiddenFor(NotificationRecord r, @Nullable String userId) {
        return r.sent && (userId == null || userId.equals(r.userId));
    }

    private void record(String kind, @Nullable String userId, String message, @Nullable String icon,
            @Nullable String tag, @Nullable String title, @Nullable String referenceId, @Nullable String onClickAction,
            @Nullable String mediaAttachmentUrl, List<String> buttons, boolean sent, @Nullable String reason) {
        // taken before the enabled check: a switch-off in between then invalidates this record
        int gen = generation.get();
        if (!enabled) {
            return;
        }
        try {
            long now = System.currentTimeMillis();
            NotificationRecord r = new NotificationRecord();
            r.id = store.nextId(now);
            r.timestamp = now;
            r.kind = kind;
            r.userId = userId;
            r.message = message;
            r.icon = icon;
            r.tag = tag;
            r.title = title;
            r.referenceId = referenceId;
            r.onClickAction = onClickAction;
            r.mediaUrl = NotificationRecord.sourceLabel(mediaAttachmentUrl);
            r.actionButtons = buttons;
            r.sent = sent;
            r.reason = reason;

            String media = mediaAttachmentUrl == null || mediaAttachmentUrl.isBlank() ? null
                    : mediaAttachmentUrl.trim();
            // an item's picture can change right after the alert, so take it now; this only reads memory
            byte[] bytes = null;
            String inline = null;
            String url = null;
            String error = null;
            long reserved = 0;
            if (media != null) {
                String source = media;
                if (media.regionMatches(true, 0, "item:", 0, 5)) {
                    State state = itemState(media.substring(5).trim());
                    if (state instanceof RawType raw) {
                        bytes = raw.getBytes();
                    } else if (state == null || state.toFullString().isBlank() || "NULL".equals(state.toString())
                            || "UNDEF".equals(state.toString())) {
                        error = "item has no picture";
                    }
                    source = state instanceof RawType || state == null ? "" : state.toFullString().trim();
                }
                if (bytes == null && error == null) {
                    if (source.regionMatches(true, 0, "data:", 0, 5)) {
                        inline = source;
                    } else if (source.regionMatches(true, 0, "http://", 0, 7)
                            || source.regionMatches(true, 0, "https://", 0, 8)) {
                        url = source;
                    } else {
                        error = "unsupported attachment";
                    }
                }
                if (bytes != null && bytes.length > MEDIA_MAX_BYTES
                        || inline != null && decodedSize(inline) > MEDIA_MAX_BYTES) {
                    error = TOO_LARGE;
                } else {
                    reserved = bytes != null ? bytes.length : inline != null ? inline.length() : 0;
                    if (!reserve(reserved)) {
                        reserved = 0;
                        error = "too many pictures waiting to be saved";
                    }
                }
            }
            r.mediaStatus = media == null ? NotificationRecord.MEDIA_NONE
                    : error != null ? NotificationRecord.MEDIA_FAILED : NotificationRecord.MEDIA_PENDING;
            r.mediaError = error;

            boolean rejected = error != null;
            byte[] image = rejected ? null : bytes;
            String inlineImage = rejected ? null : inline;
            String fetchUrl = url;
            long held = reserved;
            if (!submit(writer, () -> store(r, gen, image, inlineImage, fetchUrl, held))) {
                pendingBytes.addAndGet(-held);
            }
        } catch (RuntimeException e) {
            // the history must never stop a notification from going out
            logger.warn("Could not record notification: {}", e.getMessage(), e);
        }
    }

    private @Nullable State itemState(String itemName) {
        Item item = itemRegistry.get(itemName);
        return item == null ? null : item.getState();
    }

    /** At most what the base64 text of an inline picture decodes to, less its padding. */
    private static long decodedSize(String inline) {
        return (inline.length() - inline.indexOf(',') - 1) * 3L / 4 - 2;
    }

    private boolean reserve(long bytes) {
        if (pendingBytes.addAndGet(bytes) > MAX_PENDING_BYTES) {
            pendingBytes.addAndGet(-bytes);
            return false;
        }
        return true;
    }

    private boolean current(int gen) {
        return gen == generation.get();
    }

    private void store(NotificationRecord r, int gen, byte @Nullable [] image, @Nullable String inline,
            @Nullable String url, long reserved) {
        try {
            try {
                if (!store.add(r, maxEntries, () -> current(gen))) {
                    return;
                }
            } catch (IOException e) {
                logger.warn("Could not write the notification history: {}", e.getMessage());
                return;
            }
            if (image != null) {
                saveMedia(r.id, gen, image);
            } else if (inline != null) {
                byte[] decoded;
                try {
                    decoded = RawType.valueOf(inline).getBytes();
                } catch (RuntimeException e) {
                    // the message can repeat the whole input
                    failMedia(r.id, gen, "invalid inline picture");
                    return;
                }
                saveMedia(r.id, gen, decoded);
            } else if (url != null) {
                if (!submit(fetcher, () -> fetch(r.id, gen, url))) {
                    failMedia(r.id, gen, "too many pictures waiting to be downloaded");
                }
            }
        } finally {
            pendingBytes.addAndGet(-reserved);
        }
    }

    private void fetch(String id, int gen, String url) {
        if (!current(gen) || store.get(id) == null) {
            return;
        }
        if (!reserve(MEDIA_MAX_BYTES)) {
            failMedia(id, gen, "too many pictures waiting to be saved");
            return;
        }
        boolean handedOver = false;
        try {
            byte[] bytes = download(url);
            handedOver = submit(writer, () -> {
                try {
                    saveMedia(id, gen, bytes);
                } finally {
                    pendingBytes.addAndGet(-MEDIA_MAX_BYTES);
                }
            });
            if (!handedOver) {
                failMedia(id, gen, "too many pictures waiting to be saved");
            }
        } catch (MediaException e) {
            failMedia(id, gen, e.getMessage());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } finally {
            if (!handedOver) {
                pendingBytes.addAndGet(-MEDIA_MAX_BYTES);
            }
        }
    }

    /** Downloads from an allowed origin, checking every redirect against the allowed origins too. */
    byte[] download(String url) throws MediaException, InterruptedException {
        URI uri;
        try {
            uri = new URI(url);
        } catch (Exception e) {
            throw new MediaException("invalid address");
        }
        for (int hop = 0; hop <= MAX_REDIRECTS; hop++) {
            checkAllowed(uri);
            ContentResponse response;
            try {
                Request request = httpClient.newRequest(uri).followRedirects(false).timeout(MEDIA_TIMEOUT_SECONDS,
                        TimeUnit.SECONDS);
                response = new CompletableResponseListener(request, MEDIA_MAX_BYTES).send()
                        .get(MEDIA_TIMEOUT_SECONDS + 5, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                throw e;
            } catch (Exception e) {
                Throwable cause = e.getCause();
                // the message can repeat the request with its path
                throw new MediaException((cause == null ? e : cause).getClass().getSimpleName());
            }
            int status = response.getStatus();
            if (status >= 300 && status < 400) {
                String location = response.getHeaders().get(HttpHeader.LOCATION);
                if (location == null) {
                    throw new MediaException("HTTP " + status + " without location");
                }
                try {
                    uri = uri.resolve(location);
                } catch (IllegalArgumentException e) {
                    throw new MediaException("invalid redirect");
                }
                continue;
            }
            if (status != 200) {
                throw new MediaException("HTTP " + status);
            }
            return response.getContent();
        }
        throw new MediaException("too many redirects");
    }

    /**
     * Only origins the administrator listed: the address Jetty connects to is resolved by Jetty
     * itself, so a check on resolved addresses here would not cover it.
     */
    void checkAllowed(URI uri) throws MediaException {
        String origin = NotificationRecord.origin(uri);
        if (origin == null) {
            throw new MediaException("unsupported address");
        }
        if (!mediaOrigins.contains(origin)) {
            throw new MediaException(origin + " is not in the allowed attachment origins");
        }
    }

    private void saveMedia(String id, int gen, byte[] bytes) {
        if (bytes.length == 0) {
            failMedia(id, gen, "empty attachment");
            return;
        }
        if (bytes.length > MEDIA_MAX_BYTES) {
            failMedia(id, gen, TOO_LARGE);
            return;
        }
        String type = sniffType(bytes);
        String file = id + "." + extension(type);
        Path part = store.getMediaDir().resolve(file + NotificationStore.PART_SUFFIX);
        try {
            Files.write(part, bytes);
            if (!store.commitMedia(id, part, file, type, bytes.length, mediaMaxBytes, () -> current(gen))) {
                logger.debug("Picture of notification {} not kept", id);
            }
        } catch (IOException e) {
            try {
                Files.deleteIfExists(part);
            } catch (IOException ignored) {
                // pruning removes it later
            }
            failMedia(id, gen, "could not save: " + e.getMessage());
        }
    }

    /** Runs on the history's own threads, never queued, so a full queue cannot leave a picture pending. */
    private void failMedia(String id, int gen, @Nullable String error) {
        String reason = error == null ? "unknown error" : error;
        logger.debug("No picture kept for notification {}: {}", id, reason);
        try {
            store.failMedia(id, reason, () -> current(gen));
        } catch (IOException e) {
            logger.warn("Could not write the notification history: {}", e.getMessage());
        }
    }

    /** The type is taken from the bytes, never from what the source claims. */
    static String sniffType(byte[] b) {
        if (b.length > 3 && (b[0] & 0xff) == 0xff && (b[1] & 0xff) == 0xd8 && (b[2] & 0xff) == 0xff) {
            return "image/jpeg";
        }
        if (b.length > 8 && (b[0] & 0xff) == 0x89 && b[1] == 'P' && b[2] == 'N' && b[3] == 'G') {
            return "image/png";
        }
        if (b.length > 6 && b[0] == 'G' && b[1] == 'I' && b[2] == 'F' && b[3] == '8') {
            return "image/gif";
        }
        if (b.length > 12 && b[0] == 'R' && b[1] == 'I' && b[2] == 'F' && b[3] == 'F' && b[8] == 'W' && b[9] == 'E'
                && b[10] == 'B' && b[11] == 'P') {
            return "image/webp";
        }
        if (b.length > 12 && b[4] == 'f' && b[5] == 't' && b[6] == 'y' && b[7] == 'p') {
            return "video/mp4";
        }
        return DOWNLOAD_TYPE;
    }

    static String extension(String type) {
        return switch (type) {
            case "image/jpeg" -> "jpg";
            case "image/png" -> "png";
            case "image/gif" -> "gif";
            case "image/webp" -> "webp";
            case "video/mp4" -> "mp4";
            default -> "bin";
        };
    }

    private void prune() {
        try {
            store.prune(System.currentTimeMillis(), maxAge, maxEntries, mediaMaxAge, mediaMaxBytes);
        } catch (IOException | RuntimeException e) {
            logger.warn("Could not prune the notification history: {}", e.getMessage(), e);
        }
    }

    private void persist(int gen, IoTask task) {
        submit(writer, () -> {
            try {
                task.run(() -> current(gen));
            } catch (IOException e) {
                logger.warn("Could not write the notification history: {}", e.getMessage());
            }
        });
    }

    private boolean submit(Executor executor, Runnable task) {
        try {
            executor.execute(task);
            return true;
        } catch (RejectedExecutionException e) {
            logger.warn("Notification history is behind, a change was dropped");
            return false;
        }
    }

    @FunctionalInterface
    private interface IoTask {
        void run(BooleanSupplier valid) throws IOException;
    }

    static class MediaException extends Exception {
        private static final long serialVersionUID = 1L;

        MediaException(String message) {
            super(message);
        }
    }
}
