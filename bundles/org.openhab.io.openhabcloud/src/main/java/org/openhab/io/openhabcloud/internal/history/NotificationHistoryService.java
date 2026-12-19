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
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardCopyOption;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.eclipse.jetty.client.CompletableResponseListener;
import org.eclipse.jetty.client.ContentResponse;
import org.eclipse.jetty.client.HttpClient;
import org.eclipse.jetty.client.Request;
import org.eclipse.jetty.http.HttpHeader;
import org.openhab.core.OpenHAB;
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
 * Records every notification the cloud connector sends, and copies the attached image at the moment of sending: an
 * {@code item:} attachment is resolved by the phone when the notification is opened, so without a copy the history
 * would show today's camera picture instead of the one that went with the alert.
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

    static final int DEFAULT_DAYS = 90;
    static final int DEFAULT_MAX_ENTRIES = 5000;
    static final int DEFAULT_MEDIA_DAYS = 30;
    static final int DEFAULT_MEDIA_MAX_MB = 1024;
    private static final int MEDIA_TIMEOUT_SECONDS = 15;
    private static final int MEDIA_MAX_BYTES = 10 * 1024 * 1024;
    private static final Duration HIDE_TAG_WINDOW = Duration.ofDays(1);

    private final Logger logger = LoggerFactory.getLogger(NotificationHistoryService.class);

    private final ItemRegistry itemRegistry;
    private final HttpClient httpClient;
    private final ScheduledExecutorService scheduler;
    private final NotificationStore store;

    private volatile boolean enabled = true;
    private volatile Duration maxAge = Duration.ofDays(DEFAULT_DAYS);
    private volatile int maxEntries = DEFAULT_MAX_ENTRIES;
    private volatile Duration mediaMaxAge = Duration.ofDays(DEFAULT_MEDIA_DAYS);
    private volatile long mediaMaxBytes = DEFAULT_MEDIA_MAX_MB * 1024L * 1024L;
    private @Nullable ScheduledFuture<?> pruneJob;

    @Activate
    public NotificationHistoryService(final @Reference ItemRegistry itemRegistry,
            final @Reference HttpClientFactory httpClientFactory, Map<String, Object> config) {
        this(itemRegistry, httpClientFactory.getCommonHttpClient(),
                Paths.get(OpenHAB.getUserDataFolder(), "openhabcloud", "history"),
                ThreadPoolManager.getScheduledPool("openhabcloud-history"), config);
    }

    NotificationHistoryService(ItemRegistry itemRegistry, HttpClient httpClient, Path folder,
            ScheduledExecutorService scheduler, Map<String, Object> config) {
        this.itemRegistry = itemRegistry;
        this.httpClient = httpClient;
        this.scheduler = scheduler;
        this.store = new NotificationStore(folder);
        applyConfig(config);
        try {
            store.load();
        } catch (IOException e) {
            logger.warn("Could not read the notification history: {}", e.getMessage());
        }
        pruneJob = scheduler.scheduleWithFixedDelay(this::prune, 1, 60, TimeUnit.MINUTES);
    }

    @Modified
    protected void modified(Map<String, Object> config) {
        applyConfig(config);
        scheduler.execute(this::prune);
    }

    @Deactivate
    protected void deactivate() {
        ScheduledFuture<?> job = pruneJob;
        if (job != null) {
            job.cancel(false);
        }
    }

    private void applyConfig(Map<String, Object> config) {
        enabled = !"false".equalsIgnoreCase(String.valueOf(config.getOrDefault(CFG_ENABLED, "true")));
        maxAge = Duration.ofDays(intValue(config.get(CFG_DAYS), DEFAULT_DAYS));
        maxEntries = intValue(config.get(CFG_MAX_ENTRIES), DEFAULT_MAX_ENTRIES);
        mediaMaxAge = Duration.ofDays(intValue(config.get(CFG_MEDIA_DAYS), DEFAULT_MEDIA_DAYS));
        mediaMaxBytes = intValue(config.get(CFG_MEDIA_MAX_SIZE), DEFAULT_MEDIA_MAX_MB) * 1024L * 1024L;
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

    public void recordHiddenByReferenceId(String referenceId) {
        if (enabled) {
            store.markHidden(r -> referenceId.equals(r.referenceId), System.currentTimeMillis());
        }
    }

    public void recordHiddenByTag(String tag) {
        if (enabled) {
            long now = System.currentTimeMillis();
            long since = now - HIDE_TAG_WINDOW.toMillis();
            store.markHidden(r -> tag.equals(r.tag) && r.timestamp >= since, now);
        }
    }

    private void record(String kind, @Nullable String userId, String message, @Nullable String icon,
            @Nullable String tag, @Nullable String title, @Nullable String referenceId, @Nullable String onClickAction,
            @Nullable String mediaAttachmentUrl, List<String> buttons, boolean sent, @Nullable String reason) {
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
            r.mediaUrl = mediaAttachmentUrl;
            r.actionButtons = buttons;
            r.sent = sent;
            r.reason = reason;
            String media = mediaAttachmentUrl == null || mediaAttachmentUrl.isBlank() ? null
                    : mediaAttachmentUrl.trim();
            boolean hasMedia = media != null;
            r.mediaStatus = hasMedia ? NotificationRecord.MEDIA_PENDING : NotificationRecord.MEDIA_NONE;
            // an item's picture can change right after the alert, so read it now, on the sender's thread
            @Nullable
            RawType itemImage = null;
            String itemUrl = null;
            if (media != null && media.startsWith("item:")) {
                State state = itemState(media.substring(5).trim());
                if (state instanceof RawType raw) {
                    itemImage = raw;
                } else if (state != null) {
                    itemUrl = state.toFullString();
                }
            }
            store.add(r);
            if (media != null) {
                RawType image = itemImage;
                String source = media.startsWith("item:") ? itemUrl : media;
                scheduler.execute(() -> captureMedia(r, image, source));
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

    private void captureMedia(NotificationRecord r, @Nullable RawType itemImage, @Nullable String source) {
        byte[] bytes = null;
        String type = null;
        String error = null;
        try {
            if (itemImage != null) {
                bytes = itemImage.getBytes();
                type = itemImage.getMimeType();
            } else if (source == null || source.isBlank() || "NULL".equals(source) || "UNDEF".equals(source)) {
                error = "item has no picture";
            } else if (source.startsWith("data:")) {
                RawType raw = RawType.valueOf(source);
                bytes = raw.getBytes();
                type = raw.getMimeType();
            } else if (source.startsWith("http://") || source.startsWith("https://")) {
                Request request = httpClient.newRequest(source).timeout(MEDIA_TIMEOUT_SECONDS, TimeUnit.SECONDS);
                ContentResponse response = new CompletableResponseListener(request, MEDIA_MAX_BYTES).send()
                        .get(MEDIA_TIMEOUT_SECONDS + 5, TimeUnit.SECONDS);
                if (response.getStatus() != 200) {
                    error = "HTTP " + response.getStatus();
                } else {
                    bytes = response.getContent();
                    type = response.getHeaders().get(HttpHeader.CONTENT_TYPE);
                }
            } else {
                error = "unsupported attachment";
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            error = "interrupted";
        } catch (Exception e) {
            error = e.getClass().getSimpleName() + (e.getMessage() == null ? "" : ": " + e.getMessage());
        }
        if (bytes != null && bytes.length == 0) {
            error = "empty attachment";
        } else if (bytes != null && bytes.length > MEDIA_MAX_BYTES) {
            error = "attachment larger than 10 MB";
        }
        String file = null;
        if (error == null && bytes != null) {
            String cleanType = cleanType(type, bytes);
            file = r.id + "." + extension(cleanType);
            Path dir = store.getMediaDir();
            Path part = dir.resolve(file + ".part");
            try {
                Files.write(part, bytes);
                Files.move(part, dir.resolve(file), StandardCopyOption.REPLACE_EXISTING,
                        StandardCopyOption.ATOMIC_MOVE);
                type = cleanType;
            } catch (IOException e) {
                error = "could not save: " + e.getMessage();
                file = null;
            }
        }
        synchronized (store) {
            if (store.get(r.id) == null) {
                // removed while capturing
                if (file != null) {
                    try {
                        Files.deleteIfExists(store.getMediaDir().resolve(file));
                    } catch (IOException e) {
                        logger.debug("Could not delete {}", file);
                    }
                }
                return;
            }
            if (error == null && bytes != null && file != null) {
                r.mediaStatus = NotificationRecord.MEDIA_STORED;
                r.mediaFile = file;
                r.mediaType = type;
                r.mediaSize = bytes.length;
            } else {
                r.mediaStatus = NotificationRecord.MEDIA_FAILED;
                r.mediaError = error;
                logger.debug("No picture kept for notification {}: {}", r.id, error);
            }
            store.update(r);
        }
    }

    static String cleanType(@Nullable String type, byte[] bytes) {
        if (type != null) {
            String t = type.split(";")[0].trim().toLowerCase(Locale.ROOT);
            if (t.startsWith("image/") || t.startsWith("video/")) {
                return t;
            }
        }
        if (bytes.length > 3 && (bytes[0] & 0xff) == 0xff && (bytes[1] & 0xff) == 0xd8) {
            return "image/jpeg";
        }
        if (bytes.length > 8 && (bytes[0] & 0xff) == 0x89 && bytes[1] == 'P' && bytes[2] == 'N' && bytes[3] == 'G') {
            return "image/png";
        }
        if (bytes.length > 6 && bytes[0] == 'G' && bytes[1] == 'I' && bytes[2] == 'F') {
            return "image/gif";
        }
        return "application/octet-stream";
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
        } catch (RuntimeException e) {
            logger.warn("Could not prune the notification history: {}", e.getMessage(), e);
        }
    }
}
