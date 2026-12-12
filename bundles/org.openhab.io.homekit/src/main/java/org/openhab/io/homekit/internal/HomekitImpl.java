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
package org.openhab.io.homekit.internal;

import java.io.IOException;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.UnknownHostException;
import java.security.InvalidAlgorithmParameterException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Dictionary;
import java.util.Hashtable;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import javax.jmdns.JmDNS;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.openhab.core.common.ThreadPoolManager;
import org.openhab.core.config.core.ConfigurableService;
import org.openhab.core.config.core.Configuration;
import org.openhab.core.io.transport.mdns.MDNSClient;
import org.openhab.core.items.ItemRegistry;
import org.openhab.core.items.MetadataRegistry;
import org.openhab.core.net.CidrAddress;
import org.openhab.core.net.NetUtil;
import org.openhab.core.net.NetworkAddressChangeListener;
import org.openhab.core.net.NetworkAddressService;
import org.openhab.core.service.ReadyMarker;
import org.openhab.core.service.ReadyMarkerFilter;
import org.openhab.core.service.ReadyService;
import org.openhab.core.service.StartLevelService;
import org.openhab.core.storage.Storage;
import org.openhab.core.storage.StorageService;
import org.openhab.io.homekit.Homekit;
import org.osgi.framework.Constants;
import org.osgi.framework.FrameworkUtil;
import org.osgi.service.cm.ConfigurationAdmin;
import org.osgi.service.component.annotations.Activate;
import org.osgi.service.component.annotations.Component;
import org.osgi.service.component.annotations.Deactivate;
import org.osgi.service.component.annotations.Modified;
import org.osgi.service.component.annotations.Reference;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import io.github.hapjava.accessories.HomekitAccessory;
import io.github.hapjava.server.HomekitAccessoryCategories;
import io.github.hapjava.server.impl.HomekitRoot;
import io.github.hapjava.server.impl.HomekitServer;
import io.github.hapjava.server.impl.crypto.HAPSetupCodeUtils;

/**
 * Provides access to openHAB items via the HomeKit API
 *
 * @author Andy Lintner - Initial contribution
 * @author Eugen Freiter - Recover the bridge after network changes
 * @author Leo Siepel - Handle asynchronous bridge startup failures
 */
@Component(service = { Homekit.class }, configurationPid = HomekitSettings.CONFIG_PID, property = {
        Constants.SERVICE_PID + "=org.openhab.homekit", "port:Integer=9123" })
@ConfigurableService(category = "io", label = "HomeKit Integration", description_uri = "io:homekit")
@NonNullByDefault
public class HomekitImpl implements Homekit, NetworkAddressChangeListener, ReadyService.ReadyTracker {
    private static final int STARTUP_TIMEOUT_SECONDS = 30;
    private static final int RETRY_DELAY_SECONDS = 30;

    private final Logger logger = LoggerFactory.getLogger(HomekitImpl.class);

    private final StorageService storageService;
    private final NetworkAddressService networkAddressService;
    private final ConfigurationAdmin configAdmin;
    private final ItemRegistry itemRegistry;
    private final MetadataRegistry metadataRegistry;
    private final ReadyService readyService;

    private final List<HomekitAuthInfoImpl> authInfos = new ArrayList<>();
    private HomekitSettings settings;
    private @Nullable InetAddress networkInterface;
    private final List<HomekitServer> homekitServers = new ArrayList<>();
    private final List<HomekitRoot> bridges = new ArrayList<>();
    private MDNSClient mdnsClient;
    private boolean started = false;
    private boolean disposed;
    private @Nullable Startup pendingStartup;
    private boolean creatingInstances;
    private @Nullable ScheduledFuture<?> retryTask;
    private long retryGeneration;

    private final List<HomekitChangeListener> changeListeners = new ArrayList<>();

    private final ScheduledExecutorService scheduler = ThreadPoolManager
            .getScheduledPool(ThreadPoolManager.THREAD_POOL_NAME_COMMON);

    private final ExecutorService startupExecutor = ThreadPoolManager.getPool("io-homekit");

    private record HomekitInstance(HomekitServer server, HomekitRoot bridge, HomekitChangeListener listener,
            HomekitAuthInfoImpl authInfo) {
        private void stop() {
            listener.stop();
            try {
                bridge.stop();
            } finally {
                server.stop();
            }
        }
    }

    private static final class Startup {
        private final List<HomekitInstance> instances = new ArrayList<>();
        private int remaining;
        private @Nullable ScheduledFuture<?> timeout;

        private Startup(int remaining) {
            this.remaining = remaining;
        }
    }

    @Activate
    public HomekitImpl(@Reference StorageService storageService, @Reference ItemRegistry itemRegistry,
            @Reference NetworkAddressService networkAddressService, @Reference MetadataRegistry metadataRegistry,
            @Reference ConfigurationAdmin configAdmin, @Reference MDNSClient mdnsClient,
            @Reference ReadyService readyService, Map<String, Object> properties) {
        this.storageService = storageService;
        this.networkAddressService = networkAddressService;
        this.configAdmin = configAdmin;
        this.settings = processConfig(properties);
        this.mdnsClient = mdnsClient;
        this.itemRegistry = itemRegistry;
        this.metadataRegistry = metadataRegistry;
        this.readyService = readyService;
        networkAddressService.addNetworkAddressChangeListener(this);
        readyService.registerTracker(this, new ReadyMarkerFilter().withType(StartLevelService.STARTLEVEL_MARKER_TYPE)
                .withIdentifier(Integer.toString(StartLevelService.STARTLEVEL_STATES)));
    }

    private HomekitSettings processConfig(Map<String, Object> properties) {
        HomekitSettings settings = (new Configuration(properties)).as(HomekitSettings.class);
        org.osgi.service.cm.Configuration config = null;
        Dictionary<String, Object> props = null;
        try {
            config = configAdmin.getConfiguration(HomekitSettings.CONFIG_PID);
            props = config.getProperties();
        } catch (IOException e) {
            logger.warn("cannot retrieve config admin {}", e.getMessage());
        }

        if (props == null) { // if null, the configuration is new
            props = new Hashtable<>();
        }

        if (settings.setupId == null) { // generate setupId very first time
            settings.setupId = HAPSetupCodeUtils.generateSetupId();
            props.put("setupId", settings.setupId);
        }

        // QR Code setup URI is always generated from PIN, setup ID and accessory category (1 = bridge)
        String setupURI = HAPSetupCodeUtils.getSetupURI(settings.pin.replaceAll("-", ""), settings.setupId, 1);
        if ((settings.qrCode == null) || (!settings.qrCode.equals(setupURI))) { // QR code was changed
            settings.qrCode = setupURI;
            props.put("qrCode", settings.qrCode);
        }

        if (config != null) {
            try {
                config.updateIfDifferent(props);
            } catch (IOException e) {
                logger.warn("cannot update configuration {}", e.getMessage());
            }
        }
        return settings;
    }

    @Modified
    protected synchronized void modified(Map<String, Object> config) {
        if (disposed) {
            return;
        }
        try {
            HomekitSettings oldSettings = settings;
            settings = processConfig(config);
            if ((oldSettings == null) || (settings == null)) {
                return;
            }
            if (!oldSettings.name.equals(settings.name) || !oldSettings.pin.equals(settings.pin)
                    || !oldSettings.setupId.equals(settings.setupId)
                    || (oldSettings.networkInterface != null
                            && !oldSettings.networkInterface.equals(settings.networkInterface))
                    || oldSettings.port != settings.port || oldSettings.useOHmDNS != settings.useOHmDNS) {
                // the HomeKit server settings changed. we do a complete re-init
                networkInterface = null;

                // Clear out pairing info for instances that have been removed
                for (int i = oldSettings.instances - 1; i >= settings.instances; --i) {
                    clearStorage(i);
                }
                stopHomekitServer();
                if (started) {
                    startHomekitServer();
                }
            } else {
                if (settings.instances != oldSettings.instances) {
                    cancelRetry();
                    cancelPendingStartup();
                }
                // Stop removed instances
                for (int i = oldSettings.instances - 1; i >= settings.instances; --i) {
                    clearStorage(i);
                    stopHomekitServer(i);
                }
                // Start up new instances; if the bridge is not running yet, it starts all instances later
                InetAddress localNetworkInterface = networkInterface;
                if (localNetworkInterface != null && !homekitServers.isEmpty()) {
                    startHomekitInstances(homekitServers.size(), localNetworkInterface);
                } else if (started && pendingStartup == null) {
                    startHomekitServer();
                }
                // Notify remaining instances of the change
                for (HomekitChangeListener changeListener : changeListeners) {
                    changeListener.updateSettings(settings);
                }
                Startup startup = pendingStartup;
                if (startup != null) {
                    for (HomekitInstance instance : startup.instances) {
                        instance.listener().updateSettings(settings);
                        instance.authInfo().setBlockUserDeletion(settings.blockUserDeletion);
                    }
                }
                if (settings.blockUserDeletion != oldSettings.blockUserDeletion) {
                    for (HomekitAuthInfoImpl authInfo : authInfos) {
                        authInfo.setBlockUserDeletion(settings.blockUserDeletion);
                    }
                }
            }
        } catch (UnknownHostException e) {
            logger.warn("could not initialize HomeKit bridge: {}", e.getMessage());
        }
    }

    @Override
    public synchronized void onReadyMarkerAdded(ReadyMarker readyMarker) {
        if (disposed) {
            return;
        }
        try {
            started = true;
            startHomekitServer();
        } catch (UnknownHostException e) {
            logger.warn("could not initialize HomeKit bridge: {}", e.getMessage());
        }
    }

    @Override
    public synchronized void onReadyMarkerRemoved(ReadyMarker readyMarker) {
        if (disposed) {
            return;
        }
        started = false;
        stopHomekitServer();
    }

    private HomekitRoot createBridge(HomekitServer homekitServer, HomekitAuthInfoImpl authInfo,
            HomekitChangeListener changeListener, String name, int instance) throws IOException {
        if (instance != 1) {
            name += " (" + instance + ")";
        }
        final HomekitRoot bridge = homekitServer.createBridge(authInfo, name, HomekitAccessoryCategories.BRIDGES,
                HomekitSettings.MANUFACTURER, HomekitSettings.MODEL, HomekitSettings.SERIAL_NUMBER,
                FrameworkUtil.getBundle(getClass()).getVersion().toString(), HomekitSettings.HARDWARE_REVISION);
        changeListener.setBridge(bridge);
        bridge.setConfigurationIndex(changeListener.getConfigurationRevision());
        return bridge;
    }

    private HomekitInstance createInstance(int instance, InetAddress localNetworkInterface, HomekitSettings settings)
            throws IOException, InvalidAlgorithmParameterException {
        logger.trace("starting HomeKit bridge instance {}", instance + 1);

        String storageKey = HomekitAuthInfoImpl.STORAGE_KEY;
        if (instance != 0) {
            storageKey += instance;
        }
        Storage<Object> storage = storageService.getStorage(storageKey);
        HomekitAuthInfoImpl authInfo = new HomekitAuthInfoImpl(storage, settings.pin, settings.setupId,
                settings.blockUserDeletion);

        @Nullable
        HomekitServer homekitServer = null;
        if (settings.useOHmDNS) {
            for (JmDNS mdns : mdnsClient.getClientInstances()) {
                if (mdns.getInetAddress().equals(localNetworkInterface)) {
                    logger.trace("suitable mDNS client for IP {} found and will be used for HomeKit",
                            localNetworkInterface);
                    homekitServer = new HomekitServer(mdns, settings.port + instance);
                }
            }
        }
        if (homekitServer == null) {
            if (settings.useOHmDNS) {
                logger.trace("no suitable mDNS server for IP {} found", localNetworkInterface);
            }
            logger.trace("create HomeKit server with dedicated mDNS server");
            homekitServer = new HomekitServer(localNetworkInterface, settings.port + instance);
        }
        HomekitChangeListener changeListener = null;
        HomekitRoot bridge = null;
        try {
            changeListener = new HomekitChangeListener(itemRegistry, settings, metadataRegistry, storage, instance + 1);
            bridge = createBridge(homekitServer, authInfo, changeListener, settings.name, instance + 1);
            return new HomekitInstance(homekitServer, bridge, changeListener, authInfo);
        } catch (IOException | RuntimeException e) {
            if (bridge != null) {
                bridge.stop();
            }
            if (changeListener != null) {
                changeListener.stop();
            }
            homekitServer.stop();
            throw e;
        }
    }

    private void startHomekitServer() throws UnknownHostException {
        startHomekitServer(List.of());
    }

    private void startHomekitServer(List<CidrAddress> addedAddresses) throws UnknownHostException {
        if (!homekitServers.isEmpty() || pendingStartup != null) {
            return;
        }
        cancelRetry();
        try {
            InetAddress localNetworkInterface = ensureNetworkInterface(addedAddresses);
            if (localNetworkInterface == null) {
                logger.debug("no network address available, HomeKit bridge will start once the network is up");
                scheduleRetry();
                return;
            }
            startHomekitInstances(0, localNetworkInterface);
        } catch (UnknownHostException | RuntimeException e) {
            scheduleRetry();
            throw e;
        }
    }

    private void startHomekitInstances(int firstInstance, InetAddress localNetworkInterface) {
        HomekitSettings startupSettings = settings;
        if (pendingStartup != null || firstInstance >= startupSettings.instances) {
            return;
        }
        // Let cancelled setup finish before opening the same port or accessing the same pairing storage.
        if (creatingInstances) {
            scheduleRetry();
            return;
        }
        cancelRetry();
        Startup startup = new Startup(startupSettings.instances - firstInstance);
        pendingStartup = startup;
        startup.timeout = scheduler.schedule(
                () -> startupFailed(startup, new TimeoutException("HomeKit startup timed out")),
                STARTUP_TIMEOUT_SECONDS, TimeUnit.SECONDS);
        startupExecutor
                .execute(() -> createAndStartInstances(startup, firstInstance, localNetworkInterface, startupSettings));
    }

    private void createAndStartInstances(Startup startup, int firstInstance, InetAddress localNetworkInterface,
            HomekitSettings startupSettings) {
        synchronized (this) {
            if (!startup.equals(pendingStartup)) {
                return;
            }
            creatingInstances = true;
        }
        try {
            for (int i = firstInstance; i < startupSettings.instances && isPending(startup); ++i) {
                HomekitInstance instance = createInstance(i, localNetworkInterface, startupSettings);
                if (!isPending(startup)) {
                    stopPendingInstance(instance);
                    return;
                }
                CompletableFuture<@Nullable Void> completion;
                try {
                    completion = instance.bridge().startAsync();
                } catch (RuntimeException e) {
                    stopPendingInstance(instance);
                    throw e;
                }
                if (!registerPendingInstance(startup, instance)) {
                    stopPendingInstance(instance);
                }
                completion.whenCompleteAsync((ignored, error) -> instanceStarted(startup, instance, error), scheduler);
            }
        } catch (IOException | InvalidAlgorithmParameterException | RuntimeException e) {
            startupFailed(startup, e);
        } finally {
            synchronized (this) {
                creatingInstances = false;
            }
        }
    }

    private synchronized boolean isPending(Startup startup) {
        return startup.equals(pendingStartup);
    }

    private synchronized boolean registerPendingInstance(Startup startup, HomekitInstance instance) {
        if (!startup.equals(pendingStartup)) {
            return false;
        }
        startup.instances.add(instance);
        instance.listener().updateSettings(settings);
        instance.authInfo().setBlockUserDeletion(settings.blockUserDeletion);
        return true;
    }

    private synchronized void instanceStarted(Startup startup, HomekitInstance instance, @Nullable Throwable error) {
        if (!startup.equals(pendingStartup)) {
            if (!bridges.contains(instance.bridge())) {
                stopPendingInstance(instance);
            }
            return;
        }
        if (error != null) {
            startupFailed(startup, error);
            return;
        }
        if (--startup.remaining != 0) {
            return;
        }
        pendingStartup = null;
        ScheduledFuture<?> timeout = startup.timeout;
        if (timeout != null) {
            timeout.cancel(false);
        }
        for (HomekitInstance completed : startup.instances) {
            homekitServers.add(completed.server());
            bridges.add(completed.bridge());
            changeListeners.add(completed.listener());
            authInfos.add(completed.authInfo());
        }
    }

    private synchronized void startupFailed(Startup startup, Throwable error) {
        if (!startup.equals(pendingStartup)) {
            return;
        }
        cancelPendingStartup();
        if (homekitServers.isEmpty()) {
            networkInterface = null;
        }
        logger.warn("could not initialize HomeKit bridge: {}", error.getMessage());
        scheduleRetry();
    }

    private void cancelPendingStartup() {
        Startup startup = pendingStartup;
        pendingStartup = null;
        if (startup != null) {
            ScheduledFuture<?> timeout = startup.timeout;
            if (timeout != null) {
                timeout.cancel(false);
            }
            for (HomekitInstance instance : startup.instances) {
                stopPendingInstance(instance);
            }
        }
    }

    private void stopPendingInstance(HomekitInstance instance) {
        try {
            instance.stop();
        } catch (RuntimeException e) {
            logger.warn("could not stop pending HomeKit bridge: {}", e.getMessage());
        }
    }

    private void cancelRetry() {
        retryGeneration++;
        ScheduledFuture<?> task = retryTask;
        retryTask = null;
        if (task != null) {
            task.cancel(false);
        }
    }

    private void scheduleRetry() {
        if (started && retryTask == null) {
            long generation = retryGeneration;
            retryTask = scheduler.schedule(() -> retryStartup(generation), RETRY_DELAY_SECONDS, TimeUnit.SECONDS);
        }
    }

    private synchronized void retryStartup(long generation) {
        if (generation != retryGeneration) {
            return;
        }
        retryTask = null;
        if (started) {
            try {
                InetAddress localNetworkInterface = ensureNetworkInterface(List.of());
                if (localNetworkInterface == null) {
                    scheduleRetry();
                } else {
                    startHomekitInstances(homekitServers.size(), localNetworkInterface);
                }
            } catch (UnknownHostException | RuntimeException e) {
                logger.warn("could not initialize HomeKit bridge: {}", e.getMessage());
                scheduleRetry();
            }
        }
    }

    private @Nullable InetAddress ensureNetworkInterface(List<CidrAddress> addedAddresses) throws UnknownHostException {
        InetAddress localNetworkInterface = networkInterface;
        if (localNetworkInterface != null) {
            return localNetworkInterface;
        }

        String interfaceName = ((settings.networkInterface != null) && (!settings.networkInterface.isEmpty()))
                ? settings.networkInterface
                : networkAddressService.getPrimaryIpv4HostAddress();
        if (interfaceName == null) {
            // openHAB core determines its primary address only once, so it stays empty if the network was down
            // at startup. Use an address that just came up, or else any address the host currently has.
            InetAddress address = firstUsableAddress(addedAddresses);
            return (networkInterface = address != null ? address
                    : firstUsableAddress(NetUtil.getAllInterfaceAddresses()));
        }
        try {
            return (networkInterface = Objects.requireNonNull(InetAddress.getByName(interfaceName)));
        } catch (UnknownHostException e) {
            logger.warn("cannot resolve the IPv4 address / hostname {}.", interfaceName);
            throw e;
        }
    }

    private static @Nullable InetAddress firstUsableAddress(Collection<CidrAddress> addresses) {
        return addresses.stream().map(CidrAddress::getAddress).filter(address -> address instanceof Inet4Address
                && !address.isLoopbackAddress() && !address.isLinkLocalAddress()).findFirst().orElse(null);
    }

    private void stopHomekitServer() {
        logger.trace("stopping HomeKit bridge");
        cancelRetry();
        cancelPendingStartup();
        changeListeners.parallelStream().forEach(HomekitChangeListener::stop);
        bridges.parallelStream().forEach(HomekitRoot::stop);
        homekitServers.parallelStream().forEach(HomekitServer::stop);
        homekitServers.clear();
        bridges.clear();
        changeListeners.clear();
        authInfos.clear();
        // resolve the address again on the next start, it may have changed while the bridge was down
        networkInterface = null;
    }

    private void stopHomekitServer(int instance) {
        if (instance >= homekitServers.size()) {
            return;
        }
        logger.trace("stopping HomeKit bridge instance {}", instance + 1);
        changeListeners.get(instance).stop();
        bridges.get(instance).stop();
        homekitServers.get(instance).stop();
        changeListeners.remove(instance);
        bridges.remove(instance);
        homekitServers.remove(instance);
        authInfos.remove(instance);
    }

    private void clearStorage(int index) {
        String storageKey = HomekitAuthInfoImpl.STORAGE_KEY;
        if (index != 0) {
            storageKey += index;
        }
        Storage<Object> storage = storageService.getStorage(storageKey);
        storage.getKeys().forEach(k -> storage.remove(k));
    }

    @Deactivate
    protected void deactivate() {
        try {
            synchronized (this) {
                disposed = true;
                started = false;
                stopHomekitServer();
            }
        } finally {
            // ReadyService invokes trackers under its own lock, including during unregistration.
            try {
                readyService.unregisterTracker(this);
            } finally {
                networkAddressService.removeNetworkAddressChangeListener(this);
            }
        }
    }

    @Override
    public synchronized void refreshAuthInfo() throws IOException {
        for (HomekitRoot bridge : bridges) {
            bridge.refreshAuthInfo();
        }
    }

    @Override
    public synchronized void allowUnauthenticatedRequests(boolean allow) {
        for (HomekitRoot bridge : bridges) {
            bridge.allowUnauthenticatedRequests(allow);
        }
    }

    @Override
    public synchronized Collection<HomekitAccessory> getAccessories() {
        List<HomekitAccessory> accessories = new ArrayList<>();
        for (HomekitChangeListener changeListener : changeListeners) {
            accessories.addAll(changeListener.getAccessories().values());
        }
        return accessories;
    }

    @Override
    public synchronized Collection<HomekitAccessory> getAccessories(int instance) {
        if (instance < 1 || instance > changeListeners.size()) {
            logger.warn("Instance {} is out of range 1..{}.", instance, changeListeners.size());
            return List.of();
        }

        return changeListeners.get(instance - 1).getAccessories().values();
    }

    @Override
    public synchronized void clearHomekitPairings() {
        for (int i = 1; i <= authInfos.size(); ++i) {
            clearHomekitPairings(i);
        }
    }

    @Override
    public synchronized void clearHomekitPairings(int instance) {
        if (instance < 1 || instance > authInfos.size()) {
            logger.warn("Instance {} is out of range 1..{}.", instance, authInfos.size());
            return;
        }

        try {
            authInfos.get(instance - 1).clear();
            bridges.get(instance - 1).refreshAuthInfo();
        } catch (Exception e) {
            logger.warn("could not clear HomeKit pairings", e);
        }
    }

    @Override
    public synchronized void pruneDummyAccessories() {
        for (HomekitChangeListener changeListener : changeListeners) {
            changeListener.pruneDummyAccessories();
        }
    }

    @Override
    public synchronized void pruneDummyAccessories(int instance) {
        if (instance < 1 || instance > authInfos.size()) {
            logger.warn("Instance {} is out of range 1..{}.", instance, authInfos.size());
            return;
        }

        changeListeners.get(instance - 1).pruneDummyAccessories();
    }

    @Override
    public synchronized int getInstanceCount() {
        return homekitServers.size();
    }

    @Override
    public synchronized void onChanged(final List<CidrAddress> added, final List<CidrAddress> removed) {
        logger.trace("HomeKit bridge reacting on network interface changes.");
        if (!started) {
            return;
        }
        removed.forEach(i -> {
            logger.trace("removed interface {}", i.getAddress().toString());
            if (i.getAddress().equals(networkInterface)) {
                stopHomekitServer();
            }
        });
        if (bridges.isEmpty() && !added.isEmpty()) {
            try {
                startHomekitServer(added);
            } catch (UnknownHostException e) {
                logger.warn("could not initialize HomeKit bridge: {}", e.getMessage());
            }
        }
    }
}
