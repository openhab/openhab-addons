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
package org.openhab.binding.immich.internal.handler;

import static org.openhab.binding.immich.internal.ImmichBindingConstants.*;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.eclipse.jetty.client.HttpClient;
import org.openhab.binding.immich.internal.action.ImmichActions;
import org.openhab.binding.immich.internal.api.ImmichApiClient;
import org.openhab.binding.immich.internal.api.ImmichApiException;
import org.openhab.binding.immich.internal.api.dto.ImmichServerStatistics;
import org.openhab.binding.immich.internal.api.dto.ImmichServerStorage;
import org.openhab.binding.immich.internal.api.dto.ImmichServerVersionCheck;
import org.openhab.binding.immich.internal.config.ImmichDiskUnit;
import org.openhab.binding.immich.internal.config.ImmichServerConfiguration;
import org.openhab.binding.immich.internal.config.ImmichServerConnection;
import org.openhab.binding.immich.internal.discovery.ImmichAlbumDiscoveryService;
import org.openhab.binding.immich.internal.discovery.ImmichMemoriesDiscoveryService;
import org.openhab.core.config.core.Configuration;
import org.openhab.core.library.types.DecimalType;
import org.openhab.core.library.types.OnOffType;
import org.openhab.core.library.types.StringType;
import org.openhab.core.thing.Bridge;
import org.openhab.core.thing.ChannelUID;
import org.openhab.core.thing.Thing;
import org.openhab.core.thing.ThingStatus;
import org.openhab.core.thing.ThingStatusDetail;
import org.openhab.core.thing.binding.BaseBridgeHandler;
import org.openhab.core.thing.binding.ThingHandlerService;
import org.openhab.core.types.Command;
import org.openhab.core.types.RefreshType;
import org.openhab.core.types.UnDefType;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.google.gson.Gson;

/**
 * Bridge handler for an Immich server.
 *
 * @author Zachary Christiansen - Initial contribution
 */
@NonNullByDefault
public class ImmichServerHandler extends BaseBridgeHandler {

    private static final String[] STORAGE_CHANNELS = { CHANNEL_DISK_SIZE, CHANNEL_DISK_AVAILABLE, CHANNEL_DISK_USED,
            CHANNEL_DISK_USAGE };
    private static final String[] STATISTICS_CHANNELS = { CHANNEL_PHOTOS_COUNT, CHANNEL_VIDEOS_COUNT,
            CHANNEL_PHOTOS_DISK_USED, CHANNEL_VIDEOS_DISK_USED };
    private static final String[] VERSION_CHECK_CHANNELS = { CHANNEL_LATEST_VERSION, CHANNEL_UPDATE_AVAILABLE };

    private final Logger logger = LoggerFactory.getLogger(ImmichServerHandler.class);
    private final HttpClient httpClient;
    private final Gson gson = new Gson();
    private final AtomicBoolean disposed = new AtomicBoolean();

    private @Nullable ImmichApiClient apiClient;
    private @Nullable ScheduledFuture<?> pollingJob;
    private ImmichDiskUnit diskUnit = ImmichDiskUnit.GB;

    public ImmichServerHandler(Bridge bridge, HttpClient httpClient) {
        super(bridge);
        this.httpClient = httpClient;
    }

    @Override
    public void handleCommand(ChannelUID channelUID, Command command) {
        if (command instanceof RefreshType) {
            scheduler.execute(this::refreshConnection);
        }
    }

    @Override
    public void initialize() {
        disposed.set(false);
        cancelPolling();

        ImmichServerConfiguration config = getConfigAs(ImmichServerConfiguration.class);
        Optional<ImmichServerConnection> resolved = ImmichServerConnection.from(config);
        if (resolved.isEmpty()) {
            updateStatus(ThingStatusDetail.CONFIGURATION_ERROR, "@text/offline.host-required");
            return;
        }
        ImmichServerConnection connection = resolved.get();
        persistSplitConnection(config, connection);
        if (config.apiKey.isBlank()) {
            updateStatus(ThingStatusDetail.CONFIGURATION_ERROR, "@text/offline.api-key-required");
            return;
        }

        apiClient = new ImmichApiClient(httpClient, gson, connection.baseUrl(), config.apiKey);
        diskUnit = ImmichDiskUnit.fromConfig(config.diskUnit);
        updateStatus(ThingStatus.UNKNOWN);

        int refreshSeconds = Math.max(config.refreshInterval, 10);
        pollingJob = scheduler.scheduleWithFixedDelay(this::refreshConnection, 0, refreshSeconds, TimeUnit.SECONDS);
    }

    @Override
    public void dispose() {
        disposed.set(true);
        cancelPolling();
        apiClient = null;
    }

    public @Nullable ImmichApiClient getApiClient() {
        return apiClient;
    }

    private void persistSplitConnection(ImmichServerConfiguration config, ImmichServerConnection connection) {
        if (config.host.equals(connection.host()) && config.port == connection.port()
                && config.useHttps == connection.useHttps()) {
            return;
        }
        Configuration configuration = editConfiguration();
        configuration.put(CONFIG_HOST, connection.host());
        configuration.put(CONFIG_PORT, connection.port());
        configuration.put(CONFIG_USE_HTTPS, connection.useHttps());
        updateConfiguration(configuration);
    }

    @Override
    public Collection<Class<? extends ThingHandlerService>> getServices() {
        return List.of(ImmichMemoriesDiscoveryService.class, ImmichAlbumDiscoveryService.class, ImmichActions.class);
    }

    private void cancelPolling() {
        ScheduledFuture<?> job = pollingJob;
        if (job != null) {
            job.cancel(true);
            pollingJob = null;
        }
    }

    private void refreshConnection() {
        if (disposed.get()) {
            return;
        }
        ImmichApiClient client = apiClient;
        if (client == null) {
            return;
        }
        try {
            String version = client.getAboutVersion();
            if (disposed.get()) {
                return;
            }
            if (!version.isBlank()) {
                updateProperty(PROPERTY_SERVER_VERSION, version);
                updateProperty(Thing.PROPERTY_FIRMWARE_VERSION, version);
            }
            refreshStorage(client);
            refreshStatistics(client);
            refreshVersionCheck(client, version);
            if (disposed.get()) {
                return;
            }
            updateStatus(ThingStatus.ONLINE);
        } catch (ImmichApiException e) {
            if (disposed.get()) {
                return;
            }
            logger.debug("Immich server check failed: {}", e.getMessage());
            updateStatus(statusDetail(e), statusMessage(e));
        }
    }

    private void refreshStorage(ImmichApiClient client) {
        try {
            Optional<ImmichServerStorage> storage = client.getStorage();
            if (disposed.get()) {
                return;
            }
            if (storage.isEmpty()) {
                undef(STORAGE_CHANNELS);
                return;
            }
            ImmichServerStorage data = storage.get();
            updateByteState(CHANNEL_DISK_SIZE, data.diskSizeRaw);
            updateByteState(CHANNEL_DISK_AVAILABLE, data.diskAvailableRaw);
            updateByteState(CHANNEL_DISK_USED, data.diskUseRaw);
            updatePercentState(CHANNEL_DISK_USAGE, data.diskUsagePercentage);
        } catch (ImmichApiException e) {
            logger.debug("Immich storage is unavailable: {}", e.getMessage());
            if (!disposed.get()) {
                undef(STORAGE_CHANNELS);
            }
        }
    }

    private void refreshStatistics(ImmichApiClient client) {
        try {
            Optional<ImmichServerStatistics> statistics = client.getStatistics();
            if (disposed.get()) {
                return;
            }
            if (statistics.isEmpty()) {
                undef(STATISTICS_CHANNELS);
                return;
            }
            ImmichServerStatistics data = statistics.get();
            updateCountState(CHANNEL_PHOTOS_COUNT, data.photos);
            updateCountState(CHANNEL_VIDEOS_COUNT, data.videos);
            updateByteState(CHANNEL_PHOTOS_DISK_USED, data.usagePhotos);
            updateByteState(CHANNEL_VIDEOS_DISK_USED, data.usageVideos);
        } catch (ImmichApiException e) {
            logger.debug("Immich statistics are unavailable: {}", e.getMessage());
            if (!disposed.get()) {
                undef(STATISTICS_CHANNELS);
            }
        }
    }

    private void refreshVersionCheck(ImmichApiClient client, String aboutVersion) {
        try {
            Optional<ImmichServerVersionCheck> versionCheck = client.getVersionCheck();
            if (disposed.get()) {
                return;
            }
            if (versionCheck.isEmpty()) {
                undef(VERSION_CHECK_CHANNELS);
                return;
            }
            String latest = versionCheck.get().releaseVersion;
            if (latest == null || latest.isBlank()) {
                undef(VERSION_CHECK_CHANNELS);
                return;
            }
            updateState(CHANNEL_LATEST_VERSION, new StringType(latest));
            if (aboutVersion.isBlank()) {
                updateState(CHANNEL_UPDATE_AVAILABLE, UnDefType.UNDEF);
            } else {
                updateState(CHANNEL_UPDATE_AVAILABLE, OnOffType.from(!latest.equals(aboutVersion)));
            }
        } catch (ImmichApiException e) {
            logger.debug("Immich version-check is unavailable: {}", e.getMessage());
            if (!disposed.get()) {
                undef(VERSION_CHECK_CHANNELS);
            }
        }
    }

    private void updateByteState(String channelId, @Nullable Long bytes) {
        updateState(channelId, bytes == null ? UnDefType.UNDEF : diskUnit.ofBytes(bytes));
    }

    private void updatePercentState(String channelId, @Nullable Double percent) {
        updateState(channelId, percent == null ? UnDefType.UNDEF : new DecimalType(percent));
    }

    private void updateCountState(String channelId, @Nullable Integer count) {
        updateState(channelId, count == null ? UnDefType.UNDEF : new DecimalType(count));
    }

    private void undef(String[] channelIds) {
        for (String channelId : channelIds) {
            updateState(channelId, UnDefType.UNDEF);
        }
    }

    private static ThingStatusDetail statusDetail(ImmichApiException e) {
        return e.isConfigurationError() ? ThingStatusDetail.CONFIGURATION_ERROR : ThingStatusDetail.COMMUNICATION_ERROR;
    }

    private static String statusMessage(ImmichApiException e) {
        int httpStatus = e.getHttpStatus();
        if (httpStatus > 0) {
            return "@text/offline.http-error [\"" + httpStatus + "\"]";
        }
        return "@text/offline.communication-error";
    }
}
