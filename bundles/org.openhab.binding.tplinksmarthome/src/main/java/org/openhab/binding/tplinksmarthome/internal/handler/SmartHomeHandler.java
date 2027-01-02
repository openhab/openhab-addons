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
package org.openhab.binding.tplinksmarthome.internal.handler;

import static org.openhab.binding.tplinksmarthome.internal.TPLinkSmartHomeBindingConstants.*;

import java.io.IOException;
import java.time.Duration;
import java.util.Collection;
import java.util.List;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.eclipse.jetty.client.HttpClient;
import org.eclipse.jetty.util.StringUtil;
import org.openhab.binding.tplinksmarthome.internal.Connection;
import org.openhab.binding.tplinksmarthome.internal.ConnectionClosedException;
import org.openhab.binding.tplinksmarthome.internal.SecuredConnection;
import org.openhab.binding.tplinksmarthome.internal.TPLinkIpAddressService;
import org.openhab.binding.tplinksmarthome.internal.TPLinkSmartHomeConfiguration;
import org.openhab.binding.tplinksmarthome.internal.TPLinkSmartHomeThingType;
import org.openhab.binding.tplinksmarthome.internal.TPLinkStateDescriptionProvider;
import org.openhab.binding.tplinksmarthome.internal.UnsupportedProtocolException;
import org.openhab.binding.tplinksmarthome.internal.device.BulbDevice;
import org.openhab.binding.tplinksmarthome.internal.device.DeviceState;
import org.openhab.binding.tplinksmarthome.internal.device.SmartHomeDevice;
import org.openhab.binding.tplinksmarthome.internal.klap.TPLinkCredentials;
import org.openhab.binding.tplinksmarthome.internal.transport.TransportAuthenticationException;
import org.openhab.core.cache.ExpiringCache;
import org.openhab.core.config.core.Configuration;
import org.openhab.core.library.types.QuantityType;
import org.openhab.core.library.unit.Units;
import org.openhab.core.thing.ChannelUID;
import org.openhab.core.thing.Thing;
import org.openhab.core.thing.ThingRegistry;
import org.openhab.core.thing.ThingStatus;
import org.openhab.core.thing.ThingStatusDetail;
import org.openhab.core.thing.ThingUID;
import org.openhab.core.thing.binding.BaseThingHandler;
import org.openhab.core.thing.binding.ThingHandlerService;
import org.openhab.core.types.Command;
import org.openhab.core.types.RefreshType;
import org.openhab.core.types.State;
import org.openhab.core.types.UnDefType;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Handler class for TP-Link Smart Home devices.
 *
 * @author Christian Fischer - Initial contribution
 * @author Hilbrand Bouwkamp - Rewrite to generic TP-Link Smart Home Handler
 * @author Christopher Smith - KLAP connection with the credentials of a shared TP-Link account
 */
@NonNullByDefault
public class SmartHomeHandler extends BaseThingHandler {

    private static final Duration ONE_SECOND = Duration.ofSeconds(1);
    private static final int CONNECTION_IO_RETRIES = 5;

    private final Logger logger = LoggerFactory.getLogger(SmartHomeHandler.class);

    private final SmartHomeDevice smartHomeDevice;
    private final TPLinkIpAddressService ipAddressService;
    private final int forceRefreshThreshold;
    private final boolean smartSupported;
    private final TPLinkStateDescriptionProvider stateDescriptionProvider;
    private final HttpClient httpClient;
    private final ThingRegistry thingRegistry;

    private @NonNullByDefault({}) TPLinkSmartHomeConfiguration configuration;
    private @NonNullByDefault({}) Connection connection;
    private @NonNullByDefault({}) ScheduledFuture<?> refreshJob;
    private @NonNullByDefault({}) ExpiringCache<@Nullable DeviceState> cache;
    /**
     * Cache to avoid refresh is called multiple time in 1 second.
     */
    private @NonNullByDefault({}) ExpiringCache<@Nullable DeviceState> fastCache;
    private @Nullable ThingUID accountUid;
    /**
     * After the device rejected the credentials or answered in a protocol this binding doesn't speak, refreshes don't
     * log in again before this time, so a poll or the REFRESH commands for several channels don't each send a failed
     * request to the device.
     */
    private volatile long loginRetryAt;

    /**
     * Constructor.
     *
     * @param thing The thing to handle
     * @param smartHomeDevice Specific Smart Home device handler
     * @param type The device type
     * @param ipAddressService Cache keeping track of ip addresses of tp link devices
     * @param stateDescriptionProvider
     * @param httpClient HTTP client for devices on secured firmware
     * @param thingRegistry registry to look up the TP-Link account Thing of devices on secured firmware
     */
    public SmartHomeHandler(final Thing thing, final SmartHomeDevice smartHomeDevice,
            final TPLinkSmartHomeThingType type, final TPLinkIpAddressService ipAddressService,
            final TPLinkStateDescriptionProvider stateDescriptionProvider, final HttpClient httpClient,
            final ThingRegistry thingRegistry) {
        super(thing);
        this.httpClient = httpClient;
        this.thingRegistry = thingRegistry;
        this.smartHomeDevice = smartHomeDevice;
        this.ipAddressService = ipAddressService;
        this.forceRefreshThreshold = switch (type.getDeviceType()) {
            case SWITCH, SWITCH_WITH_MOTION, DIMMER -> FORCED_REFRESH_BOUNDERY_SWITCHED_SECONDS;
            default -> FORCED_REFRESH_BOUNDERY_SECONDS;
        };
        this.stateDescriptionProvider = stateDescriptionProvider;
        this.smartSupported = type.supportsSmartProtocol();
    }

    @Override
    public Collection<Class<? extends ThingHandlerService>> getServices() {
        return List.of(TPLinkSmartHomeActions.class);
    }

    Connection getConnection() {
        return connection;
    }

    @Override
    public void handleCommand(final ChannelUID channelUid, final Command command) {
        final ExpiringCache<@Nullable DeviceState> localFastCache = fastCache;
        if (localFastCache == null) {
            // initialize() stopped early because of a configuration error
            return;
        }
        try {
            if (command instanceof RefreshType) {
                updateChannelState(channelUid, localFastCache.getValue());
            } else if (!isAccountAvailable()) {
                logger.debug("Command {} for channel {} ignored while the TP-Link account is unavailable", command,
                        channelUid.getId());
            } else if (isLoginPaused()) {
                logger.debug("Command {} for channel {} ignored until the next login attempt", command,
                        channelUid.getId());
            } else if (smartHomeDevice.handleCommand(channelUid, command)) {
                // After a command always refresh the cache to make sure the cache has the latest data
                final @Nullable DeviceState deviceState = forceCacheUpdate();
                updateChannelState(channelUid, deviceState);
                smartHomeDevice.getDependentChannels(channelUid)
                        .forEach(id -> updateChannelState(new ChannelUID(thing.getUID(), id), deviceState));
            } else {
                logger.debug("Command {} is not supported for channel: {}", command, channelUid.getId());
            }
        } catch (final TransportAuthenticationException | UnsupportedProtocolException e) {
            pauseLogins();
            updateStatus(ThingStatusDetail.CONFIGURATION_ERROR, e.getMessage());
        } catch (final IOException e) {
            if (!isCancelled(e)) {
                updateStatus(ThingStatusDetail.COMMUNICATION_ERROR, e.getMessage());
            }
        }
    }

    @Override
    public void dispose() {
        if (refreshJob != null && !refreshJob.isCancelled()) {
            refreshJob.cancel(true);
            refreshJob = null;
        }
        cache = null;
        fastCache = null;
        if (connection != null) {
            connection.close();
        }
    }

    @Override
    public void initialize() {
        configuration = getConfigAs(TPLinkSmartHomeConfiguration.class);
        if (StringUtil.isBlank(configuration.ipAddress) && StringUtil.isBlank(configuration.deviceId)) {
            updateStatus(ThingStatusDetail.CONFIGURATION_ERROR, "No ip address or the device id configured.");
            return;
        }
        accountUid = null;
        loginRetryAt = 0;
        if (usesAccount(configuration)) {
            // Only port 9999 discovery reports a device's address, and devices on secured firmware no longer answer it
            if (StringUtil.isBlank(configuration.ipAddress)) {
                updateStatus(ThingStatusDetail.CONFIGURATION_ERROR,
                        "Set the ip address of a device that uses a TP-Link account.");
                return;
            }
            try {
                accountUid = new ThingUID(configuration.account);
            } catch (final IllegalArgumentException e) {
                updateStatus(ThingStatusDetail.CONFIGURATION_ERROR,
                        String.format("The account '%s' isn't a Thing UID.", configuration.account));
                return;
            }
        }
        logger.debug("Initializing TP-Link Smart device on ip '{}' or deviceId '{}' ", configuration.ipAddress,
                configuration.deviceId);
        connection = createConnection(configuration);
        smartHomeDevice.initialize(connection, configuration);
        cache = new ExpiringCache<>(Duration.ofSeconds(configuration.refresh), this::refreshCache);
        // If refresh > threshold fast cache invalidates after 1 second, else it behaves just as the 'normal' cache
        fastCache = configuration.refresh > forceRefreshThreshold
                ? new ExpiringCache<>(ONE_SECOND, this::forceCacheUpdate)
                : cache;
        updateStatus(ThingStatus.UNKNOWN);
        if (smartHomeDevice instanceof BulbDevice bulb) {
            stateDescriptionProvider.setMinMaxKelvin(new ChannelUID(thing.getUID(), CHANNEL_COLOR_TEMPERATURE_ABS),
                    bulb.getColorTempMin(), bulb.getColorTempMax());
        }
        // While config.xml defines refresh as min 1, this check is used to run a test that doesn't start refresh.
        if (configuration.refresh > 0) {
            startAutomaticRefresh(configuration);
        }
    }

    /**
     * Creates new Connection. Methods makes mocking of the connection in tests possible.
     *
     * @param config configuration to be used by the connection
     * @return new Connection object
     */
    Connection createConnection(final TPLinkSmartHomeConfiguration config) {
        return usesAccount(config)
                ? new SecuredConnection(httpClient, config.ipAddress, this::accountCredentials, smartSupported)
                : new Connection(config.ipAddress);
    }

    /**
     * A device whose firmware secures the legacy protocol only speaks secured protocols, which need the TP-Link
     * account. Users signal this by setting the Thing's account. It isn't a parent bridge, because openHAB doesn't
     * initialize a Thing without a bridge when its type supports one, and most devices still use the legacy protocol.
     */
    private static boolean usesAccount(final TPLinkSmartHomeConfiguration config) {
        return !StringUtil.isBlank(config.account);
    }

    private @Nullable TPLinkAccountHandler account(final ThingUID uid) {
        final Thing accountThing = thingRegistry.get(uid);
        return accountThing != null && accountThing.getStatus() == ThingStatus.ONLINE
                && accountThing.getHandler() instanceof TPLinkAccountHandler account ? account : null;
    }

    /**
     * @return whether the Thing needs no account or its account is ONLINE. Sets a configuration error otherwise.
     */
    private boolean isAccountAvailable() {
        final ThingUID uid = accountUid;
        if (uid != null && account(uid) == null) {
            updateStatus(ThingStatusDetail.CONFIGURATION_ERROR,
                    String.format("The account '%s' isn't an ONLINE TP-Link Account Thing.", uid));
            return false;
        }
        return true;
    }

    private TPLinkCredentials accountCredentials() {
        final ThingUID uid = accountUid;
        final TPLinkAccountHandler account = uid == null ? null : account(uid);
        return account == null ? new TPLinkCredentials("", "") : account.getCredentials();
    }

    /**
     * Invalidates the cache to force an update. It returns the refreshed cached value.
     *
     * @return the refreshed value
     */
    private @Nullable DeviceState forceCacheUpdate() {
        final ExpiringCache<@Nullable DeviceState> localCache = cache;
        if (localCache == null) {
            return null;
        }
        localCache.invalidateValue();
        return localCache.getValue();
    }

    /**
     * After the device rejected the login, waits one refresh interval before the next login, for refreshes and
     * commands alike.
     */
    private void pauseLogins() {
        loginRetryAt = System.currentTimeMillis() + TimeUnit.SECONDS.toMillis(Math.max(1, configuration.refresh));
    }

    private boolean isLoginPaused() {
        return System.currentTimeMillis() < loginRetryAt;
    }

    /**
     * Whether dispose() cancelled the I/O. A socket read timeout is an InterruptedIOException too, but it doesn't set
     * the interrupt flag. A command thread isn't interrupted, but it gets a {@link ConnectionClosedException}.
     */
    private static boolean isCancelled(final IOException e) {
        return Thread.currentThread().isInterrupted() || e instanceof ConnectionClosedException;
    }

    private @Nullable DeviceState refreshCache() {
        // Polling goes on, so the Thing recovers once the account is ONLINE
        if (!isAccountAvailable() || isLoginPaused()) {
            return null;
        }
        int retry = 1;

        while (true) {
            try {
                updateIpAddress();
                final DeviceState deviceState = new DeviceState(
                        connection.sendCommand(smartHomeDevice.getUpdateCommand()));
                updateDeviceId(deviceState.getSysinfo().getDeviceId());
                smartHomeDevice.refreshedDeviceState(deviceState);
                if (getThing().getStatus() != ThingStatus.ONLINE) {
                    updateStatus(ThingStatus.ONLINE);
                }
                return deviceState;
            } catch (final TransportAuthenticationException | UnsupportedProtocolException e) {
                pauseLogins();
                updateStatus(ThingStatusDetail.CONFIGURATION_ERROR, e.getMessage());
                return null;
            } catch (final IOException e) {
                if (isCancelled(e)) {
                    // dispose() cancelled this refresh, so don't retry or change the status of the next initialization
                    return null;
                }
                // If there is a connection problem retry before throwing an exception
                if (retry < CONNECTION_IO_RETRIES) {
                    logger.trace("Communication error, retry {}", retry, e);
                    retry++;
                } else {
                    updateStatus(ThingStatusDetail.COMMUNICATION_ERROR, e.getMessage());
                    return null;
                }
            } catch (final RuntimeException e) {
                logger.debug("Obtaining new device data unexpectedly crashed. If this keeps happening please report: ",
                        e);
                updateStatus(ThingStatusDetail.COMMUNICATION_ERROR, e.getMessage());
                return null;
            }
        }
    }

    /**
     * Checks if the current configured ip addres is still the same as by which the device is registered on the network.
     * If there is a different ip address for this device it will update the configuration with this ip and start using
     * this ip address.
     */
    private void updateIpAddress() {
        if (configuration.deviceId == null) {
            // The device id is needed to get the ip address so if not known no need to continue.
            return;
        }
        final String lastKnownIpAddress = ipAddressService.getLastKnownIpAddress(configuration.deviceId);

        if (lastKnownIpAddress != null && !lastKnownIpAddress.equals(configuration.ipAddress)) {
            final Configuration editConfig = editConfiguration();
            editConfig.put(CONFIG_IP, lastKnownIpAddress);
            updateConfiguration(editConfig);
            configuration.ipAddress = lastKnownIpAddress;
            connection.setIpAddress(lastKnownIpAddress);
        }
    }

    /**
     * Updates the device id configuration if it's not set or throws an {@link IllegalArgumentException} if the
     * configured device id doesn't match with the id reported by the device.
     *
     * @param actualDeviceId The id of the device as actual returned by the device.
     * @throws IllegalArgumentException if the configured device id doesn't match with the id reported by the device
     *             itself.
     */
    private void updateDeviceId(final String actualDeviceId) {
        if (StringUtil.isBlank(configuration.deviceId)) {
            final Configuration editConfig = editConfiguration();
            editConfig.put(CONFIG_DEVICE_ID, actualDeviceId);
            updateConfiguration(editConfig);
            configuration.deviceId = actualDeviceId;
        } else if (!StringUtil.isBlank(actualDeviceId) && !actualDeviceId.equals(configuration.deviceId)) {
            throw new IllegalArgumentException(
                    String.format("The configured device '%s' doesn't match with the id the device reports: '%s'.",
                            configuration.deviceId, actualDeviceId));
        }
    }

    /**
     * Starts the background refresh thread.
     */
    private void startAutomaticRefresh(final TPLinkSmartHomeConfiguration config) {
        if (refreshJob == null || refreshJob.isCancelled()) {
            refreshJob = scheduler.scheduleWithFixedDelay(this::refreshChannels, config.refresh, config.refresh,
                    TimeUnit.SECONDS);
        }
    }

    void refreshChannels() {
        logger.trace("Update Channels for:{}", thing.getUID());
        final ExpiringCache<@Nullable DeviceState> localCache = cache;
        if (localCache == null) {
            return;
        }
        // Read once, as a failed refresh isn't cached and would otherwise be repeated for every channel
        final @Nullable DeviceState deviceState = localCache.getValue();
        getThing().getChannels().forEach(channel -> updateChannelState(channel.getUID(), deviceState));
    }

    /**
     * Updates the state from the device data for the channel given the data..
     *
     * @param channelUID channel to update
     * @param deviceState the state object containing the value to set of the channel
     *
     */
    private void updateChannelState(final ChannelUID channelUID, @Nullable final DeviceState deviceState) {
        if (!isLinked(channelUID)) {
            return;
        }
        final String channelId = channelUID.isInGroup() ? channelUID.getIdWithoutGroup() : channelUID.getId();
        final State state;

        if (deviceState == null) {
            state = UnDefType.UNDEF;
        } else if (CHANNEL_RSSI.equals(channelId)) {
            state = new QuantityType<>(deviceState.getSysinfo().getRssi(), Units.DECIBEL_MILLIWATTS);
        } else {
            state = smartHomeDevice.updateChannel(channelUID, deviceState);
        }
        updateState(channelUID, state);
    }
}
