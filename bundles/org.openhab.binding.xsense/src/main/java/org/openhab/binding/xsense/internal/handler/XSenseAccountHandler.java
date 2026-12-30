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
package org.openhab.binding.xsense.internal.handler;

import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Supplier;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.eclipse.jetty.client.HttpClient;
import org.openhab.binding.xsense.internal.api.XSenseApiClient;
import org.openhab.binding.xsense.internal.api.XSenseApiException;
import org.openhab.binding.xsense.internal.api.XSenseDtoUtil;
import org.openhab.binding.xsense.internal.api.dto.XSenseApiDto.House;
import org.openhab.binding.xsense.internal.api.dto.XSenseApiDto.Station;
import org.openhab.binding.xsense.internal.api.dto.XSenseApiDto.StationList;
import org.openhab.binding.xsense.internal.config.XSenseAccountConfiguration;
import org.openhab.binding.xsense.internal.config.XSenseBindingConfiguration;
import org.openhab.binding.xsense.internal.discovery.XSenseCloudDiscoveryService;
import org.openhab.core.i18n.LocaleProvider;
import org.openhab.core.i18n.TranslationProvider;
import org.openhab.core.thing.Bridge;
import org.openhab.core.thing.ChannelUID;
import org.openhab.core.thing.Thing;
import org.openhab.core.thing.ThingStatus;
import org.openhab.core.thing.ThingStatusDetail;
import org.openhab.core.thing.binding.BaseBridgeHandler;
import org.openhab.core.thing.binding.ThingHandler;
import org.openhab.core.thing.binding.ThingHandlerService;
import org.openhab.core.types.Command;
import org.openhab.core.types.RefreshType;
import org.osgi.framework.Bundle;
import org.osgi.framework.FrameworkUtil;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The {@link XSenseAccountHandler} manages the connection to the X-Sense cloud account: it owns the
 * API client, performs the login and polls the house/station/device inventory.
 *
 * @author Markus Michels - Initial contribution
 */
@NonNullByDefault
public class XSenseAccountHandler extends BaseBridgeHandler {

    /**
     * Listener notified after each successful inventory refresh (used by the discovery service).
     */
    public interface CloudDataListener {
        void onCloudDataChanged();
    }

    /**
     * Immutable snapshot of the cloud inventory so that houses and stations are always consistent.
     */
    private static class Inventory {
        static final Inventory EMPTY = new Inventory(List.of(), Map.of());

        final List<House> houses;
        final Map<String, StationList> stationsByHouseId;

        Inventory(List<House> houses, Map<String, StationList> stationsByHouseId) {
            this.houses = houses;
            this.stationsByHouseId = stationsByHouseId;
        }
    }

    private static final String DEFAULT_LABEL = "X-Sense Account";
    private static final long RETRY_DELAY_MIN_SEC = 30;
    private static final long RETRY_DELAY_MAX_SEC = 900;

    private final Logger logger = LoggerFactory.getLogger(XSenseAccountHandler.class);
    private final Bundle bundle = FrameworkUtil.getBundle(XSenseAccountHandler.class);
    private final HttpClient httpClient;
    private final Supplier<XSenseBindingConfiguration> bindingConfig;
    private final TranslationProvider i18nProvider;
    private final LocaleProvider localeProvider;

    // Replaced on every initialization, so a session of the previous credentials is never reused
    private volatile XSenseApiClient apiClient;
    private volatile XSenseAccountConfiguration config = new XSenseAccountConfiguration();
    // Only accessed from the synchronized connect()/poll() methods
    private long retryDelay = RETRY_DELAY_MIN_SEC;

    private volatile boolean disposed;
    // Coalesces refresh requests, e.g. from many child things initializing at the same time
    private final AtomicBoolean refreshQueued = new AtomicBoolean();
    private volatile @Nullable ScheduledFuture<?> pollJob;
    private volatile @Nullable ScheduledFuture<?> reconnectJob;
    private volatile @Nullable CloudDataListener cloudDataListener;

    // Latest inventory snapshot, replaced atomically after each poll
    private volatile Inventory inventory = Inventory.EMPTY;

    public XSenseAccountHandler(Bridge bridge, HttpClient httpClient,
            Supplier<XSenseBindingConfiguration> bindingConfig, TranslationProvider i18nProvider,
            LocaleProvider localeProvider) {
        super(bridge);
        this.httpClient = httpClient;
        apiClient = new XSenseApiClient(httpClient);
        this.bindingConfig = bindingConfig;
        this.i18nProvider = i18nProvider;
        this.localeProvider = localeProvider;
    }

    @Override
    public void initialize() {
        disposed = false;
        config = getConfigAs(XSenseAccountConfiguration.class);
        apiClient = new XSenseApiClient(httpClient);
        if (config.email.isBlank() || config.password.isBlank()) {
            updateStatus(ThingStatusDetail.CONFIGURATION_ERROR, "@text/offline.config-error-credentials");
            return;
        }
        updateStatus(ThingStatus.UNKNOWN);
        applyLabel();
        scheduler.execute(this::connect);
    }

    /**
     * Extends the default thing label to "X-Sense Account (&lt;account id&gt;)" so the account is
     * identifiable in the UI without exposing the email address. A label set by the user is kept.
     */
    private void applyLabel() {
        Locale locale = localeProvider.getLocale();
        String currentLabel = getThing().getLabel();
        if (currentLabel != null && !currentLabel.isBlank() && !currentLabel.equals(DEFAULT_LABEL) && !currentLabel
                .equals(i18nProvider.getText(bundle, "thing-type.xsense.account.label", DEFAULT_LABEL, locale))) {
            return;
        }
        String accountId = getAccountId();
        String defaultLabel = DEFAULT_LABEL + " (" + accountId + ")";
        String label = i18nProvider.getText(bundle, "account.label", defaultLabel, locale, accountId);
        if (label == null) {
            label = defaultLabel;
        }
        updateThing(editThing().withLabel(label).build());
    }

    @Override
    public void dispose() {
        // Not synchronized, so disposal does not wait for an in-flight cloud request; jobs scheduled
        // concurrently re-check the disposed flag after scheduling and cancel themselves.
        disposed = true;
        stopJob(pollJob, true);
        pollJob = null;
        stopJob(reconnectJob, true);
        reconnectJob = null;
    }

    @Override
    public void handleCommand(ChannelUID channelUID, Command command) {
        if (command instanceof RefreshType) {
            requestRefresh();
        }
    }

    @Override
    public Collection<Class<? extends ThingHandlerService>> getServices() {
        return List.of(XSenseCloudDiscoveryService.class);
    }

    public void setCloudDataListener(@Nullable CloudDataListener listener) {
        cloudDataListener = listener;
    }

    /**
     * Returns the houses of the last successful inventory poll.
     */
    public List<House> getHouses() {
        return inventory.houses;
    }

    /**
     * Returns the stations (including attached devices) of the last successful poll, keyed by house id.
     */
    public Map<String, StationList> getStationsByHouseId() {
        return inventory.stationsByHouseId;
    }

    /**
     * Returns the id of this account used in path/unique ids and log prefixes: the account thing's
     * UID id segment (e.g. "a03c377df2"), not the email address, so neither the UI nor the log
     * expose the full account email.
     */
    public String getAccountId() {
        return thing.getUID().getId();
    }

    /**
     * Log line prefix ("xsense-&lt;id&gt;") so all messages for one account can be grepped together,
     * e.g. across the account, home and station handlers.
     */
    private String logId() {
        return "xsense-" + getAccountId();
    }

    /**
     * Triggers an inventory refresh in the background, e.g. on child initialization or for a
     * discovery scan. The {@link CloudDataListener} is notified when the refresh was successful.
     */
    public void requestRefresh() {
        if (refreshQueued.compareAndSet(false, true)) {
            scheduler.execute(this::poll);
        }
    }

    /**
     * Performs the Cognito login and, on success, starts inventory polling. On failure, either
     * gives up (bad credentials) or schedules a reconnect with exponential backoff.
     */
    private synchronized void connect() {
        if (disposed) {
            return;
        }
        String logId = logId();
        try {
            logger.debug("{}: logging in", logId);
            // The retry delay is reset by the first successful poll, the cloud may still reject the new session
            apiClient.login(config.email, config.password);
            startPolling();
        } catch (XSenseApiException e) {
            logger.debug("{}: login failed: {}", logId, e.getMessage());
            if (disposed) {
                return;
            }
            if (e.isAuthenticationFailure()) {
                updateStatus(ThingStatusDetail.CONFIGURATION_ERROR,
                        "@text/offline.config-error-login [\"" + statusArg(e) + "\"]");
                // No automatic retry: a new login only succeeds after a configuration change
                return;
            }
            updateStatus(ThingStatusDetail.COMMUNICATION_ERROR,
                    "@text/offline.communication-error [\"" + statusArg(e) + "\"]");
            scheduleReconnect();
        }
    }

    private void startPolling() {
        if (disposed) {
            return;
        }
        stopJob(pollJob, false);
        ScheduledFuture<?> job = scheduler.scheduleWithFixedDelay(this::poll, 0, effectiveRefreshInterval(),
                TimeUnit.SECONDS);
        pollJob = job;
        if (disposed) {
            stopJob(job, false);
        }
    }

    /**
     * Applies a changed default polling interval to the active polling. An interval configured for
     * the account takes precedence.
     */
    public void defaultRefreshIntervalChanged() {
        if (config.refreshInterval <= 0) {
            scheduler.execute(this::restartPolling);
        }
    }

    private synchronized void restartPolling() {
        // Without a job a login or reconnect is pending, which starts polling with the new interval
        if (pollJob != null) {
            startPolling();
        }
    }

    /**
     * Returns the polling interval: the thing configuration when set, otherwise the binding
     * configuration default.
     */
    private long effectiveRefreshInterval() {
        int thingInterval = config.refreshInterval;
        if (thingInterval > 0) {
            return Math.max(XSenseBindingConfiguration.MIN_REFRESH_INTERVAL_SEC, thingInterval);
        }
        return bindingConfig.get().refreshInterval;
    }

    /**
     * Fetches the current house/station inventory, replaces the snapshot atomically and notifies
     * home handlers and the discovery service. On an authentication failure, stops polling and
     * schedules a reconnect; other failures leave polling running for the next attempt.
     */
    private synchronized void poll() {
        refreshQueued.set(false);
        if (disposed || !apiClient.isLoggedIn()) {
            // Initial login still pending or session lost, connect()/reconnect handles this case
            return;
        }
        String logId = logId();
        try {
            List<House> newHouses = apiClient.getHouses();
            logger.debug("{}: fetched {} house(s): {}", logId, newHouses.size(),
                    newHouses.stream().map(h -> h.houseId).toList());
            Map<String, StationList> newStations = new HashMap<>();
            for (House house : newHouses) {
                String houseId = house.houseId;
                if (houseId != null) {
                    StationList stationList = apiClient.getStations(houseId);
                    List<Station> stations = stationList.stations;
                    logger.debug("{}: house {}: fetched {} station(s): {}", logId, houseId,
                            stations != null ? stations.size() : 0,
                            stations != null ? stations.stream().map(s -> s.stationSn).toList() : List.of());
                    newStations.put(houseId, stationList);
                }
            }
            if (disposed) {
                return;
            }
            inventory = new Inventory(List.copyOf(newHouses), Map.copyOf(newStations));
            retryDelay = RETRY_DELAY_MIN_SEC;
            updateStatus(ThingStatus.ONLINE);
            notifyHomeHandlers();
            CloudDataListener listener = cloudDataListener;
            if (listener != null) {
                listener.onCloudDataChanged();
            }
        } catch (XSenseApiException e) {
            logger.debug("{}: inventory poll failed: {}", logId, e.getMessage());
            if (disposed) {
                return;
            }
            if (e.isAuthenticationFailure()) {
                apiClient.logout();
                stopJob(pollJob, false);
                pollJob = null;
                updateStatus(ThingStatusDetail.COMMUNICATION_ERROR,
                        "@text/offline.communication-error-session [\"" + statusArg(e) + "\"]");
                scheduleReconnect();
            } else {
                updateStatus(ThingStatusDetail.COMMUNICATION_ERROR,
                        "@text/offline.communication-error [\"" + statusArg(e) + "\"]");
            }
        }
    }

    /**
     * Pushes the latest inventory snapshot to every home child handler, matched by houseId.
     */
    private void notifyHomeHandlers() {
        Inventory snapshot = inventory;
        for (Thing thing : getThing().getThings()) {
            ThingHandler handler = thing.getHandler();
            if (handler instanceof XSenseHomeHandler homeHandler) {
                String houseId = homeHandler.getHouseId();
                homeHandler.updateFromInventory(findHouse(snapshot.houses, houseId),
                        snapshot.stationsByHouseId.get(houseId), getAccountId());
            }
        }
    }

    private static @Nullable House findHouse(List<House> houses, String houseId) {
        for (House house : houses) {
            if (houseId.equals(house.houseId)) {
                return house;
            }
        }
        return null;
    }

    /**
     * Schedules the next {@link #connect()} attempt with exponential backoff, doubling the delay
     * up to {@link #RETRY_DELAY_MAX_SEC} on every consecutive failure.
     */
    private void scheduleReconnect() {
        if (disposed) {
            return;
        }
        stopJob(reconnectJob, false);
        ScheduledFuture<?> job = scheduler.schedule(this::connect, retryDelay, TimeUnit.SECONDS);
        reconnectJob = job;
        if (disposed) {
            stopJob(job, false);
        }
        retryDelay = Math.min(retryDelay * 2, RETRY_DELAY_MAX_SEC);
    }

    /**
     * Returns the exception message for use as a status description argument.
     */
    private static String statusArg(XSenseApiException e) {
        String message = e.getMessage();
        return message != null ? XSenseDtoUtil.toTextArgument(message) : "";
    }

    /**
     * Cancels a job. The poll and reconnect jobs also cancel themselves when they schedule their
     * successor, they must not interrupt their own thread then.
     */
    private static void stopJob(@Nullable ScheduledFuture<?> job, boolean interrupt) {
        if (job != null) {
            job.cancel(interrupt);
        }
    }
}
