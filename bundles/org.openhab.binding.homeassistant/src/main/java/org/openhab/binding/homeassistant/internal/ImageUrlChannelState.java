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
package org.openhab.binding.homeassistant.internal;

import java.net.URI;
import java.net.URISyntaxException;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Future;
import java.util.concurrent.ScheduledExecutorService;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.openhab.binding.mqtt.generic.ChannelConfig;
import org.openhab.binding.mqtt.generic.ChannelStateUpdateListener;
import org.openhab.binding.mqtt.generic.values.Value;
import org.openhab.core.common.ThreadPoolManager;
import org.openhab.core.io.net.http.HttpUtil;
import org.openhab.core.io.transport.mqtt.MqttBrokerConnection;
import org.openhab.core.library.types.RawType;
import org.openhab.core.thing.ChannelUID;
import org.openhab.core.thing.binding.generic.ChannelTransformation;

/**
 * Downloads the latest image URL received by a linked MQTT Image channel.
 *
 * @author Cody Cutrer - Initial contribution
 */
@NonNullByDefault
class ImageUrlChannelState extends HomeAssistantChannelState {
    private static final int DOWNLOAD_TIMEOUT_MS = 10_000;
    private static final int MAX_IMAGE_BYTES = 10 * 1024 * 1024;

    private final Object downloadLock = new Object();
    private @Nullable Future<?> download;
    private @Nullable String downloadUrl;
    private boolean active;
    private long generation;

    ImageUrlChannelState(ChannelConfig config, ChannelUID channelUID, Value cachedValue,
            ChannelStateUpdateListener listener, @Nullable ChannelTransformation transformation) {
        super(config, channelUID, cachedValue, listener, null, transformation, null);
    }

    @Override
    public CompletableFuture<@Nullable Void> start(MqttBrokerConnection connection, ScheduledExecutorService scheduler,
            int timeout) {
        synchronized (downloadLock) {
            if (!connection.equals(getConnection())) {
                cancelDownload();
            }
            active = true;
        }
        // The MQTT subscription is ready even while the server is still sending an image.
        return super.start(connection, scheduler, 0);
    }

    @Override
    public CompletableFuture<@Nullable Void> stop() {
        synchronized (downloadLock) {
            active = false;
            cancelDownload();
        }
        return super.stop();
    }

    @Override
    public void processMessage(String topic, byte[] payload) {
        String decoded = new String(payload, StandardCharsets.UTF_8);
        String url = incomingTransformation.apply(decoded).orElse(null);
        if (url == null || !isHttpUrl(url)) {
            return;
        }
        synchronized (downloadLock) {
            Future<?> pending = download;
            if (!active || url.equals(downloadUrl) && pending != null && !pending.isDone()) {
                return;
            }
            cancelDownload();
            long currentGeneration = generation;
            download = ThreadPoolManager.getPool("homeassistant-image")
                    .submit(() -> downloadImage(url, currentGeneration));
            downloadUrl = url;
        }
    }

    private void cancelDownload() {
        generation++;
        Future<?> pending = download;
        if (pending != null) {
            pending.cancel(true);
            download = null;
        }
        downloadUrl = null;
    }

    private void downloadImage(String url, long currentGeneration) {
        RawType image = HttpUtil.downloadImage(url, true, MAX_IMAGE_BYTES, DOWNLOAD_TIMEOUT_MS);
        synchronized (downloadLock) {
            if (generation != currentGeneration) {
                return;
            }
            download = null;
            downloadUrl = null;
            ChannelStateUpdateListener listener = getChannelStateUpdateListener();
            if (image == null || listener == null) {
                return;
            }
            // Publish before another message or stop() can invalidate this download.
            cachedValue.update(image);
            listener.updateChannelState(channelUID, image);
        }
    }

    private static boolean isHttpUrl(String url) {
        try {
            URI uri = new URI(url);
            return uri.getHost() != null && uri.getRawUserInfo() == null
                    && ("http".equalsIgnoreCase(uri.getScheme()) || "https".equalsIgnoreCase(uri.getScheme()));
        } catch (URISyntaxException e) {
            return false;
        }
    }
}
