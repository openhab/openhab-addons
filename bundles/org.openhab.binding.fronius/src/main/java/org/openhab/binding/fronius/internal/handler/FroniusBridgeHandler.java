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
package org.openhab.binding.fronius.internal.handler;

import static org.openhab.binding.fronius.internal.FroniusBindingConstants.API_TIMEOUT;

import java.io.IOException;
import java.security.cert.CertificateException;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArraySet;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.eclipse.jetty.client.HttpClient;
import org.eclipse.jetty.http.HttpMethod;
import org.openhab.binding.fronius.internal.FroniusBridgeConfiguration;
import org.openhab.binding.fronius.internal.api.FroniusCommunicationException;
import org.openhab.binding.fronius.internal.api.FroniusConfigApiClient;
import org.openhab.binding.fronius.internal.api.FroniusHttpUtil;
import org.openhab.binding.fronius.internal.api.FroniusPollingSkipException;
import org.openhab.binding.fronius.internal.api.FroniusTlsTrustManagerProvider;
import org.openhab.core.io.net.http.TlsTrustManagerProvider;
import org.openhab.core.thing.Bridge;
import org.openhab.core.thing.ChannelUID;
import org.openhab.core.thing.Thing;
import org.openhab.core.thing.ThingStatus;
import org.openhab.core.thing.ThingStatusDetail;
import org.openhab.core.thing.binding.BaseBridgeHandler;
import org.openhab.core.thing.binding.ThingHandler;
import org.openhab.core.types.Command;
import org.osgi.framework.BundleContext;
import org.osgi.framework.FrameworkUtil;
import org.osgi.framework.ServiceRegistration;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Bridge for Fronius devices.
 *
 * @author Gerrit Beine - Initial contribution
 * @author Thomas Rokohl - Refactoring to merge the concepts.
 *         Check if host is reachable.
 * @author Jimmy Tanagra - Refactor the child services registration
 *         Refactor host online check
 */
@NonNullByDefault
public class FroniusBridgeHandler extends BaseBridgeHandler {

    private final Logger logger = LoggerFactory.getLogger(FroniusBridgeHandler.class);
    private final FroniusHttpUtil httpUtil = new FroniusHttpUtil();
    private final FroniusConfigApiClient configApiClient;
    private final Set<FroniusBaseThingHandler> services = new CopyOnWriteArraySet<>();
    private @Nullable ScheduledFuture<?> refreshJob;
    private @Nullable ServiceRegistration<?> tlsProviderService;

    public FroniusBridgeHandler(Bridge bridge, HttpClient httpClient) {
        super(bridge);
        this.configApiClient = new FroniusConfigApiClient(httpUtil, httpClient);
    }

    private void setupTlsTrustManager(String host) throws CertificateException, IOException {
        FroniusTlsTrustManagerProvider trustManagerProvider = new FroniusTlsTrustManagerProvider(host);
        BundleContext context = FrameworkUtil.getBundle(getClass()).getBundleContext();
        this.tlsProviderService = context.registerService(TlsTrustManagerProvider.class.getName(), trustManagerProvider,
                null);
    }

    private void unregisterTlsTrustManager() {
        ServiceRegistration<?> tlsProviderService = this.tlsProviderService;
        if (tlsProviderService != null) {
            tlsProviderService.unregister();
            this.tlsProviderService = null;
        }
    }

    @Override
    public void handleCommand(ChannelUID channelUID, Command command) {
    }

    @Override
    public void initialize() {
        final FroniusBridgeConfiguration config = getConfigAs(FroniusBridgeConfiguration.class);

        boolean validConfig = true;
        String errorMsg = null;

        String hostname = config.hostname;
        if (hostname.isBlank()) {
            errorMsg = "Parameter 'hostname' is mandatory and must be configured";
            validConfig = false;
        }

        if (config.refreshInterval <= 0) {
            errorMsg = "Parameter 'refresh' must be at least 1 second";
            validConfig = false;
        }

        if (validConfig) {
            if ("https".equals(config.scheme)) {
                try {
                    setupTlsTrustManager(hostname);
                } catch (CertificateException | IOException e) {
                    logger.error("Error setting up TLS trust manager for host '{}': {}", hostname, e.getMessage());
                }
            }
            startAutomaticRefresh();
        } else {
            updateStatus(ThingStatusDetail.CONFIGURATION_ERROR, errorMsg);
        }
    }

    @Override
    public void dispose() {
        ScheduledFuture<?> localRefreshJob = refreshJob;
        if (localRefreshJob != null) {
            localRefreshJob.cancel(true);
            refreshJob = null;
        }
        unregisterTlsTrustManager();
    }

    /**
     * Returns the bridge configuration with variables such as {@code ${ENV:NAME}} resolved.
     */
    FroniusBridgeConfiguration getBridgeConfiguration() {
        return getConfigAs(FroniusBridgeConfiguration.class);
    }

    FroniusHttpUtil getHttpUtil() {
        return httpUtil;
    }

    FroniusConfigApiClient getConfigApiClient() {
        return configApiClient;
    }

    @Override
    public void handleConfigurationUpdate(Map<String, Object> configurationParameters) {
        super.handleConfigurationUpdate(configurationParameters);

        for (FroniusBaseThingHandler service : services) {
            service.handleBridgeConfigurationUpdate(configurationParameters);
        }
    }

    @Override
    public void childHandlerInitialized(ThingHandler childHandler, Thing childThing) {
        if (childHandler instanceof FroniusBaseThingHandler handler) {
            this.services.add(handler);
            restartAutomaticRefresh();
        } else {
            logger.debug("Child handler {} not added because it is not an instance of FroniusBaseThingHandler",
                    childThing.getUID().getId());
        }
    }

    @Override
    public void childHandlerDisposed(ThingHandler childHandler, Thing childThing) {
        this.services.remove((FroniusBaseThingHandler) childHandler);
    }

    private void restartAutomaticRefresh() {
        ScheduledFuture<?> localRefreshJob = refreshJob;
        if (localRefreshJob != null) { // refreshJob should be null if the config isn't valid
            localRefreshJob.cancel(false);
            startAutomaticRefresh();
        }
    }

    /**
     * Start the job refreshing the data
     */
    private void startAutomaticRefresh() {
        ScheduledFuture<?> localRefreshJob = refreshJob;
        if (localRefreshJob == null || localRefreshJob.isCancelled()) {
            final FroniusBridgeConfiguration config = getConfigAs(FroniusBridgeConfiguration.class);
            Runnable runnable = () -> {
                try {
                    checkBridgeOnline(config);
                    if (getThing().getStatus() != ThingStatus.ONLINE) {
                        updateStatus(ThingStatus.ONLINE);
                    }
                    for (FroniusBaseThingHandler service : services) {
                        service.refresh(config);
                    }
                } catch (FroniusPollingSkipException e) {
                    logger.debug("Skipping refresh for bridge '{}' because another request is still in progress.",
                            getThing().getUID().getId());
                } catch (FroniusCommunicationException e) {
                    updateStatus(ThingStatusDetail.OFFLINE.COMMUNICATION_ERROR, e.getMessage());
                }
            };

            refreshJob = scheduler.scheduleWithFixedDelay(runnable, 1, config.refreshInterval, TimeUnit.SECONDS);
        }
    }

    private void checkBridgeOnline(FroniusBridgeConfiguration config) throws FroniusCommunicationException {
        httpUtil.executePollingUrl(HttpMethod.GET, config.scheme + "://" + config.hostname, API_TIMEOUT);
    }
}
