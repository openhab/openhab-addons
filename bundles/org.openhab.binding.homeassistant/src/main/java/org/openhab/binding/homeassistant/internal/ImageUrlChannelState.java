/*
 * Copyright (c) 2010-2027 Contributors to the openHAB project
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
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Future;
import java.util.concurrent.ScheduledExecutorService;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.openhab.binding.mqtt.generic.ChannelConfig;
import org.openhab.binding.mqtt.generic.ChannelStateUpdateListener;
import org.openhab.binding.mqtt.generic.values.Value;
import org.openhab.core.common.ThreadPoolManager;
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
    private final ImageDownload imageDownload;
    private final HomeAssistantPayloadCodec payloadCodec;

    private final Object downloadLock = new Object();
    private @Nullable Future<?> download;
    private @Nullable String downloadUrl;
    private boolean active;
    private long generation;

    ImageUrlChannelState(ChannelConfig config, ChannelUID channelUID, Value cachedValue,
            ChannelStateUpdateListener listener, @Nullable ChannelTransformation transformation,
            ImageDownload imageDownload, HomeAssistantPayloadCodec payloadCodec) {
        super(config, channelUID, cachedValue, listener, null, null, transformation, null, payloadCodec);
        this.imageDownload = imageDownload;
        this.payloadCodec = payloadCodec;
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
        String decoded = payloadCodec.decode(payload);
        if (decoded == null) {
            return;
        }
        String url = incomingTransformation.apply(decoded).orElse(null);
        URI uri = ImageDownload.parseUri(url);
        if (uri == null || !imageDownload.allows(uri)) {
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
                    .submit(() -> downloadImage(uri, currentGeneration));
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

    private void downloadImage(URI uri, long currentGeneration) {
        RawType image = imageDownload.download(uri);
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
}
