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
package org.openhab.binding.homekit.internal.handler;

import static org.openhab.binding.homekit.internal.HomekitBindingConstants.*;

import java.io.IOException;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.NoSuchAlgorithmException;
import java.security.NoSuchProviderException;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.Callable;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Future;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.stream.Collectors;

import org.bouncycastle.crypto.InvalidCipherTextException;
import org.bouncycastle.crypto.params.Ed25519PublicKeyParameters;
import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.openhab.binding.homekit.internal.action.HomekitPairingActions;
import org.openhab.binding.homekit.internal.discovery.HomekitEndpoint;
import org.openhab.binding.homekit.internal.discovery.HomekitMdnsDiscoveryParticipant;
import org.openhab.binding.homekit.internal.dto.Accessories;
import org.openhab.binding.homekit.internal.dto.Accessory;
import org.openhab.binding.homekit.internal.dto.Characteristic;
import org.openhab.binding.homekit.internal.dto.ImageResourceDescription;
import org.openhab.binding.homekit.internal.dto.Service;
import org.openhab.binding.homekit.internal.enums.ServiceType;
import org.openhab.binding.homekit.internal.hapservices.CharacteristicReadWriteClient;
import org.openhab.binding.homekit.internal.hapservices.PairRemoveClient;
import org.openhab.binding.homekit.internal.hapservices.PairSetupClient;
import org.openhab.binding.homekit.internal.hapservices.PairVerifyClient;
import org.openhab.binding.homekit.internal.persistence.HomekitKeyStore;
import org.openhab.binding.homekit.internal.persistence.HomekitTypeProvider;
import org.openhab.binding.homekit.internal.session.EventListener;
import org.openhab.binding.homekit.internal.transport.IpTransport;
import org.openhab.core.config.core.Configuration;
import org.openhab.core.i18n.TranslationProvider;
import org.openhab.core.io.net.mac.MacResolver;
import org.openhab.core.library.types.RawType;
import org.openhab.core.thing.Bridge;
import org.openhab.core.thing.Channel;
import org.openhab.core.thing.Thing;
import org.openhab.core.thing.ThingStatus;
import org.openhab.core.thing.ThingStatusDetail;
import org.openhab.core.thing.binding.BaseThingHandler;
import org.openhab.core.thing.binding.ThingHandlerService;
import org.openhab.core.types.UnDefType;
import org.osgi.framework.Bundle;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.google.gson.Gson;

/**
 * Handles I/O with HomeKit server devices -- either simply accessories, bridge accessories or bridged
 * accessories. If the handler is for a HomeKit bridge or a HomeKit accessory it performs the pairing
 * and secure session setup. If the handler is for a HomeKit bridged accessory, it depends upon the
 * pairing and session of the bridge accessory handler.
 *
 * @author Andrew Fiddian-Green - Initial contribution
 * @author Arne Seime - Follow the accessory's mDNS announced address
 */
@NonNullByDefault
public abstract class HomekitBaseAccessoryHandler extends BaseThingHandler implements EventListener {

    private static final int MIN_CONNECTION_ATTEMPT_DELAY_SECONDS = 2;
    private static final int MAX_CONNECTION_ATTEMPT_DELAY_SECONDS = 600;
    private static final int MANUAL_REFRESH_DELAY_SECONDS = 3;

    private final Logger logger = LoggerFactory.getLogger(HomekitBaseAccessoryHandler.class);
    private final Map<Long, Accessory> accessories = new ConcurrentHashMap<>();
    private final HomekitKeyStore keyStore;
    private final AtomicBoolean sessionUpgradeInProgress = new AtomicBoolean(false);

    protected final HomekitMdnsDiscoveryParticipant discoveryParticipant;

    private boolean isConfigured = false;
    private int connectionAttemptDelay = MIN_CONNECTION_ATTEMPT_DELAY_SECONDS;

    private volatile @Nullable ScheduledFuture<?> connectionAttemptTask;
    private volatile @Nullable CharacteristicReadWriteClient rwService;
    private volatile @Nullable IpTransport ipTransport;
    private volatile @Nullable ScheduledFuture<?> refreshTask;
    private volatile @Nullable Future<?> manualRefreshTask;
    private volatile @Nullable Future<?> snapshotRefreshTask;

    private @NonNullByDefault({}) Long accessoryId;

    protected static final Gson GSON = new Gson();
    protected static final String THING_STATUS_FMT = "@text/%s [\"%s\"]";

    /**
     * Maps of evented and polled Characteristics.
     * The maps are keyed on the unique "aid,iid" combination to prevent duplicate entries.
     */
    protected static final String AID_IID_FORMAT = "%s,%s";
    protected final Map<String, Characteristic> eventedCharacteristics = new ConcurrentHashMap<>();
    protected final Map<String, Characteristic> polledCharacteristics = new ConcurrentHashMap<>();

    // Set of things that depend on this thing and are not yet ready for processing
    protected final Set<Thing> notReadyThings = ConcurrentHashMap.newKeySet();

    protected final HomekitTypeProvider typeProvider;
    protected final TranslationProvider i18nProvider;
    protected final Bundle bundle;
    private final MacResolver macResolver;

    protected boolean isBridgedAccessory = false;
    protected final Throttler throttler = new Throttler();

    private final AtomicReference<@Nullable String> ipPendingMacResolve = new AtomicReference<>();

    private final Consumer<HomekitEndpoint> endpointListener = this::onEndpointAnnounced;
    /*
     * Guards the connection state below, so that mDNS announcements, connection attempts, pairing and dispose() see
     * and change it consistently. Never held while doing network I/O.
     */
    private final Object connectionLock = new Object();
    private volatile @Nullable String endpointListenerUniqueId;
    private volatile @Nullable HomekitEndpoint transportEndpoint;
    private volatile boolean connectionAttemptRunning;
    private volatile boolean pairingInProgress;
    private volatile boolean endpointChangeDeferred;
    private volatile boolean connectionAttemptDeferred; // skipped during a session upgrade; run when it finishes
    private volatile boolean active;
    private volatile int lifecycle; // incremented by dispose(), so that work started before can tell it is stale
    /*
     * Serializes connection attempts and pairing. It is a dedicated lock rather than the handler's monitor, because
     * both do blocking network I/O, which must not hold up dispose() or other users of the handler's monitor.
     */
    private final Object connectionWorkLock = new Object();
    private int attemptLifecycle; // the lifecycle of the running connection attempt or pairing; guarded by
                                  // connectionWorkLock
    // the endpoint of the last failed attempt; only written with connectionWorkLock held
    private volatile @Nullable HomekitEndpoint failedEndpoint;
    // the configured endpoint, if it failed; the endpoints announced via mDNS are then tried until each of them failed
    // too; only written with connectionWorkLock held
    private volatile @Nullable HomekitEndpoint failedConfiguredEndpoint;
    // the announced endpoints that failed since the configured endpoint did; guarded by connectionWorkLock
    private final Set<HomekitEndpoint> failedAnnouncedEndpoints = new HashSet<>();
    // the lifecycle that the endpoint failures above belong to; guarded by connectionWorkLock
    private int endpointFailuresLifecycle = -1;
    // incremented whenever the session is torn down, so that a request that fails on a replaced session does not
    // report its failure against the current one; only written with connectionLock held
    private volatile int sessionGeneration;
    private @Nullable ScheduledFuture<?> fetchAfterUpgradeTask;

    /**
     * A helper class that runs a {@link Callable} and enforces a minimum delay between calls.
     * This is to avoid overwhelming accessories with too many requests in a short time.
     */
    private class Throttler {
        private static final Duration MIN_INTERVAL = Duration.ofSeconds(2);
        private @Nullable Instant notBeforeInstant = null;

        /**
         * Calls the given task. The method is synchronized to ensure that only one HTTP call is
         * executed at a time. It calculates the required delay based on the last call time and
         * sleeps if necessary. And it updates the notBeforeInstant after each call to enforce the
         * delay. It initializes notBeforeInstant if required.
         *
         * @param task the task to be called
         * @return the String result of the task
         * @throws Exception the compiler us to handle any exception, but will actually be more specific
         */
        public synchronized String call(Callable<String> task) throws Exception {
            try {
                Instant next = notBeforeInstant;
                if (next == null) {
                    notBeforeInstant = next = Instant.now().plus(MIN_INTERVAL);
                }
                Duration delay = Duration.between(Instant.now(), next);
                if (delay.isPositive()) {
                    Duration sleepDuration = delay.compareTo(MIN_INTERVAL) < 0 ? delay : MIN_INTERVAL;
                    logger.trace("{} throttling call for {} to respect minimum interval", thing.getUID(),
                            sleepDuration);
                    Thread.sleep(sleepDuration);
                }
                return task.call();
            } finally {
                notBeforeInstant = Instant.now().plus(MIN_INTERVAL);
            }
        }

        public void reset() {
            notBeforeInstant = null;
        }
    }

    public HomekitBaseAccessoryHandler(Thing thing, HomekitTypeProvider typeProvider, HomekitKeyStore keyStore,
            TranslationProvider translationProvider, Bundle bundle,
            HomekitMdnsDiscoveryParticipant discoveryParticipant, MacResolver macResolver) {
        super(thing);
        this.typeProvider = typeProvider;
        this.keyStore = keyStore;
        this.i18nProvider = translationProvider;
        this.bundle = bundle;
        this.discoveryParticipant = discoveryParticipant;
        this.macResolver = macResolver;
    }

    @Override
    public void dispose() {
        unregisterEndpointListener();
        ipPendingMacResolve.set(null);
        notReadyThings.clear();
        eventedCharacteristics.clear();
        polledCharacteristics.clear();
        accessories.clear();
        cancelRefreshTasks();
        if (!isBridgedAccessory) {
            try {
                enableEventsOrThrow(false);
            } catch (Exception e) {
                // closing; ignore
            }
        }
        ScheduledFuture<?> attemptTask;
        ScheduledFuture<?> fetchTask;
        IpTransport transport;
        synchronized (connectionLock) {
            attemptTask = connectionAttemptTask;
            connectionAttemptTask = null;
            fetchTask = fetchAfterUpgradeTask;
            fetchAfterUpgradeTask = null;
            transport = ipTransport;
            ipTransport = null;
            transportEndpoint = null;
            sessionGeneration++;
            endpointChangeDeferred = false;
            connectionAttemptDeferred = false;
        }
        if (attemptTask != null) {
            attemptTask.cancel(true);
        }
        if (fetchTask != null) {
            fetchTask.cancel(true);
        }
        if (transport != null) {
            transport.close();
        }

        // see https://github.com/openhab/openhab-addons/issues/19979 => ensure the state is fully reset
        // on dispose() in case initialize() is subsequently called again on the same handler instance
        accessoryId = null;
        rwService = null;
        isConfigured = false;
        connectionAttemptDelay = MIN_CONNECTION_ATTEMPT_DELAY_SECONDS;
        throttler.reset();
        sessionUpgradeInProgress.set(false);

        super.dispose();
    }

    /**
     * Fetches accessories after a secure session upgrade has completed and completes the session's readiness work,
     * ensuring that the sessionUpgradeInProgress flag is reset afterwards. The readiness work runs in this task, so
     * that a reconnect announced meanwhile is only processed once it has finished, and it is skipped if the session
     * was replaced or the handler disposed meanwhile.
     */
    private void fetchAccessoriesAfterUpgrade(int upgradeLifecycle, IpTransport upgradedTransport) {
        if (upgradeLifecycle != lifecycle) {
            return; // disposed since the upgrade; the flag belongs to a newer session now
        }
        try {
            if (fetchAccessories(upgradedTransport) && isCurrentSession(upgradeLifecycle, upgradedTransport)) {
                onConnectedThingAccessoriesLoaded();
            }
        } finally {
            finishSessionUpgrade(upgradeLifecycle);
        }
    }

    /**
     * Ends the session upgrade and runs the work that was deferred while it ran, unless the handler was disposed
     * meanwhile: the upgrade state then belongs to a newer lifecycle.
     */
    private void finishSessionUpgrade(int upgradeLifecycle) {
        boolean attemptDeferred;
        synchronized (connectionLock) {
            if (upgradeLifecycle != lifecycle) {
                return;
            }
            fetchAfterUpgradeTask = null;
            sessionUpgradeInProgress.set(false);
            attemptDeferred = connectionAttemptDeferred;
            connectionAttemptDeferred = false;
        }
        if (attemptDeferred) {
            scheduleConnectionAttempt();
        }
        reconnectIfEndpointChangeDeferred();
    }

    private boolean isCurrentSession(int sessionLifecycle, IpTransport transport) {
        synchronized (connectionLock) {
            return active && sessionLifecycle == lifecycle && transport.equals(ipTransport);
        }
    }

    /**
     * Get information about embedded accessories and their respective channels from the /accessories endpoint.
     *
     * @return true if the accessories were fetched
     * @see <a href="https://datatracker.ietf.org/doc/html/draft-ietf-homekit-http">HomeKit HTTP</a>
     */
    private boolean fetchAccessories(IpTransport transport) {
        int generation = sessionGeneration;
        try {
            accessories.clear();
            String json = throttler.call(
                    () -> new String(transport.get(ENDPOINT_ACCESSORIES, CONTENT_TYPE_HAP), StandardCharsets.UTF_8));
            Accessories acc0 = GSON.fromJson(json, Accessories.class);
            if (acc0 instanceof Accessories acc1 && acc1.accessories instanceof List<Accessory> acc2) {
                accessories.putAll(acc2.stream().filter(a -> Objects.nonNull(a.aid))
                        .collect(Collectors.toMap(a -> a.aid, Function.identity())));
            }
            logger.debug("{} fetched {} accessories", thing.getUID(), accessories.size());
            return true;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt(); // shutting down; restore interrupt flag and do nothing
        } catch (Exception e) {
            onCommunicationError(e, I18N_SUFFIX_ACCESSORY_FETCH_ERROR, generation);
        }
        return false;
    }

    /**
     * Returns the accessory ID. For bridges and accessories this is always 1. Whereas for
     * bridged accessories it comes from the thing's configuration parameter value.
     *
     * @return the accessory ID, or null if it cannot be determined
     */
    protected @Nullable Long getAccessoryId() {
        if (isBridgedAccessory) {
            if (getConfig().get(CONFIG_ACCESSORY_ID) instanceof BigDecimal accessoryId) {
                try {
                    return accessoryId.longValue();
                } catch (NumberFormatException e) {
                }
            }
            logger.debug("{} missing or invalid accessory id", thing.getUID());
            return null;
        }
        return 1L;
    }

    @Override
    public void handleRemoval() {
        cancelRefreshTasks();
        if (isBridgedAccessory) {
            updateStatus(ThingStatus.REMOVED);
        } else {
            scheduler.submit(() -> {
                if (unpairInner().startsWith(ACTION_RESULT_OK)) {
                    updateStatus(ThingStatus.REMOVED);
                }
            });
        }
    }

    @Override
    public void initialize() {
        isBridgedAccessory = getBridge() instanceof Bridge;
        if (!isBridgedAccessory) {
            active = true;
            initializeNotReadyThings();
            registerEndpointListener();
            scheduleConnectionAttempt();
        }
        updateStatus(ThingStatus.UNKNOWN);
    }

    private void registerEndpointListener() {
        if (getConfig().get(CONFIG_UNIQUE_ID) instanceof String uniqueId && !uniqueId.isBlank()) {
            endpointListenerUniqueId = uniqueId;
            discoveryParticipant.addEndpointListener(uniqueId, endpointListener);
        }
    }

    private void unregisterEndpointListener() {
        String uniqueId;
        synchronized (connectionLock) { // a running listener call finishes before dispose() cancels its task
            uniqueId = endpointListenerUniqueId;
            endpointListenerUniqueId = null;
            active = false;
            lifecycle++;
        }
        if (uniqueId != null) {
            discoveryParticipant.removeEndpointListener(uniqueId, endpointListener);
        }
    }

    /**
     * Called on the mDNS thread when the accessory is announced at a new endpoint, typically after it restarted with
     * another port. Reconnects promptly instead of waiting for the next retry. While a connection attempt, a pairing
     * or a session upgrade is running, a reconnect would break it, so the change is only noted and checked again
     * when that work has finished.
     */
    private void onEndpointAnnounced(HomekitEndpoint announced) {
        synchronized (connectionLock) {
            if (endpointListenerUniqueId == null) {
                return;
            }
            if (connectionAttemptRunning || pairingInProgress || sessionUpgradeInProgress.get()) {
                endpointChangeDeferred = true;
                return;
            }
            HomekitEndpoint current = transportEndpoint;
            // some accessories rename themselves in mDNS now and then, at the same address and port; the connection
            // is still good then, and the next connection uses the new name
            if (current != null && announced.ipAddress().equals(current.ipAddress())) {
                return;
            }
            if (current != null && current.equals(configuredEndpoint()) && !current.equals(failedConfiguredEndpoint)) {
                return; // the configured address is in use and has not failed; it takes precedence
            }
            logger.debug("{} accessory announced at {}; reconnecting", thing.getUID(), announced.ipAddress());
            rescheduleConnectionAttempt();
        }
    }

    /**
     * Handles an endpoint change that was announced while the connection was busy.
     */
    private void reconnectIfEndpointChangeDeferred() {
        String uniqueId;
        synchronized (connectionLock) {
            if (!endpointChangeDeferred) {
                return;
            }
            endpointChangeDeferred = false;
            uniqueId = endpointListenerUniqueId;
        }
        // the lookup of the attempt that just ended may have announced the endpoint that it then failed on; a reconnect
        // to that endpoint would only fail again, and would reset the back-off
        if (uniqueId != null && discoveryParticipant.getEndpoint(uniqueId) instanceof HomekitEndpoint announced
                && !announced.equals(failedEndpoint)) {
            onEndpointAnnounced(announced);
        }
    }

    /**
     * Replaces any pending connection attempt, which may be far out due to the back-off, by one after the minimum
     * delay.
     */
    private void rescheduleConnectionAttempt() {
        synchronized (connectionLock) {
            connectionAttemptDelay = MIN_CONNECTION_ATTEMPT_DELAY_SECONDS;
            replaceConnectionAttempt();
        }
    }

    /**
     * Replaces any pending connection attempt by one after the current delay, unless the handler is disposed.
     * Must be called with {@link #connectionLock} held.
     */
    private void replaceConnectionAttempt() {
        if (connectionAttemptTask instanceof ScheduledFuture<?> task) {
            task.cancel(false);
        }
        connectionAttemptTask = active
                ? scheduler.schedule(this::attemptConnect, connectionAttemptDelay, TimeUnit.SECONDS)
                : null;
    }

    /**
     * Whether the handler was disposed since the running connection attempt or pairing started.
     * Must be called by the thread that runs the attempt or the pairing.
     */
    private boolean isStale() {
        return attemptLifecycle != lifecycle;
    }

    /**
     * Restores an existing pairing.
     * Updates the thing status accordingly.
     */
    private boolean verifyPairing() {
        isConfigured = false;
        Long accessoryId = checkedAccessoryId();
        String uniqueId = checkedUniqueId();
        if (accessoryId == null || uniqueId == null) {
            return false; // configuration error
        }

        // check if we have a stored key
        Ed25519PublicKeyParameters accessoryKey = keyStore.getAccessoryKey(uniqueId);
        if (accessoryKey == null) {
            isConfigured = true;
            logger.debug("{} no stored pairing credentials", thing.getUID());
            updateStatus(ThingStatusDetail.AUTHORIZATION_PENDING, "@text/error.not-paired");
            return false;
        }

        // after a failed attempt the known endpoint may be stale, so ask mDNS again
        HomekitEndpoint endpoint = checkedEndpoint(uniqueId,
                connectionAttemptDelay > MIN_CONNECTION_ATTEMPT_DELAY_SECONDS);
        if (endpoint == null) {
            return false; // configuration error, or accessory not found yet
        }
        if (isStale()) {
            return false; // disposed while looking up the endpoint
        }

        // create new transport
        if (checkedCreateIpTransport(endpoint) == null) {
            endpointFailed(endpoint);
            return false; // transport creation failed
        }

        // attempt to verify pairing
        ThingStatusDetail detail;
        Exception except;
        try {
            logger.debug("{} starting Pair-Verify with existing key", thing.getUID());
            PairVerifyClient client = new PairVerifyClient(getIpTransport(), keyStore.getControllerUUID(),
                    keyStore.getControllerKey(), accessoryKey);

            synchronized (connectionLock) {
                sessionUpgradeInProgress.set(true);
                if (connectionAttemptTask instanceof ScheduledFuture<?> task) {
                    task.cancel(false); // the running task must finish, but cancel future attempts
                    connectionAttemptTask = null;
                }
            }

            IpTransport upgradedTransport = getIpTransport();
            upgradedTransport.setSessionKeys(client.verify());
            rwService = new CharacteristicReadWriteClient(upgradedTransport);
            throttler.reset();

            logger.debug("{} restored pairing was verified", thing.getUID());
            endpointSucceeded();
            int upgradeLifecycle = attemptLifecycle;
            synchronized (connectionLock) {
                if (active && !isStale()) {
                    fetchAfterUpgradeTask = scheduler.schedule(
                            () -> fetchAccessoriesAfterUpgrade(upgradeLifecycle, upgradedTransport),
                            MIN_CONNECTION_ATTEMPT_DELAY_SECONDS, TimeUnit.SECONDS);
                }
            }

            return true; // pairing restore succeeded => exit
        } catch (InterruptedException e) {
            sessionUpgradeInProgress.set(false);
            Thread.currentThread().interrupt(); // shutting down; restore interrupt flag and do nothing
            return false;
        } catch (InvalidCipherTextException | SecurityException e) {
            detail = ThingStatusDetail.AUTHORIZATION_PENDING;
            except = e;
        } catch (NoSuchAlgorithmException | NoSuchProviderException | IllegalAccessException | IOException
                | TimeoutException | ExecutionException | IllegalStateException e) {
            detail = ThingStatusDetail.CONFIGURATION_ERROR;
            except = e;
        }
        logger.debug("{} restored pairing was not verified", thing.getUID(), except);
        if (isStale()) {
            return false; // disposed meanwhile; the failure says nothing about the current lifecycle
        }
        endpointFailed(endpoint);
        sessionUpgradeInProgress.set(false);
        scheduleConnectionAttempt();
        updateStatus(detail, THING_STATUS_FMT.formatted("error.pairing-verification-failed", except.getMessage()));
        return false;
    }

    public Map<Long, Accessory> getAccessories() {
        if (getBridge() instanceof Bridge bridge && bridge.getHandler() instanceof HomekitBridgeHandler bridgeHandler) {
            return bridgeHandler.getAccessories();
        }
        return accessories;
    }

    /**
     * Normalize XXX-XX-XXX or XXXX-XXXX or XXXXXXXX to XXX-XX-XXX
     */
    private String normalizePairingCode(String input) throws IllegalArgumentException {
        // remove all non-digit character formatting
        String digits = input.replaceAll("\\D", "");
        if (digits.length() != 8) {
            throw new IllegalArgumentException("Input must contain exactly 8 digits");
        }
        // re-format as XXX-XX-XXX
        return String.format("%s-%s-%s", digits.substring(0, 3), digits.substring(3, 5), digits.substring(5, 8));
    }

    /**
     * Schedules a connection attempt.
     */
    protected void scheduleConnectionAttempt() {
        if (getBridge() instanceof Bridge bridge && bridge.getHandler() instanceof HomekitBridgeHandler bridgeHandler) {
            bridgeHandler.scheduleConnectionAttempt();
            return;
        }
        synchronized (connectionLock) {
            ScheduledFuture<?> task = connectionAttemptTask;
            if (active && (task == null || task.isDone() || task.isCancelled())) {
                connectionAttemptTask = scheduler.schedule(this::attemptConnect, connectionAttemptDelay,
                        TimeUnit.SECONDS);
            }
        }
    }

    /**
     * The (re) connection task. Cleans up any prior transport, then attempts to initialize pairing.
     * If successful, resets the retry delay. If not, reschedules itself with an exponentially increased delay.
     */
    private void attemptConnect() {
        synchronized (connectionWorkLock) {
            attemptConnectExclusively();
        }
    }

    private void attemptConnectExclusively() {
        synchronized (connectionLock) {
            if (!active) {
                return;
            }
            if (sessionUpgradeInProgress.get()) {
                // run when the upgrade has finished, like an endpoint change announced meanwhile
                logger.debug("{} deferring reconnect until the session upgrade has finished", thing.getUID());
                connectionAttemptDeferred = true;
                return;
            }
            connectionAttemptRunning = true;
            attemptLifecycle = lifecycle;
        }
        forgetEndpointFailuresOfOlderLifecycle();
        try {
            // polling needs the transport that is about to be closed; it is restarted when the thing is online again
            cancelRefreshTasks();
            IpTransport transport;
            synchronized (connectionLock) {
                transport = ipTransport;
                ipTransport = null;
                rwService = null;
                transportEndpoint = null;
                sessionGeneration++;
            }
            if (transport != null) { // close prior transport (if any)
                transport.close();
            }
            boolean verified = verifyPairing();
            synchronized (connectionLock) {
                if (isStale()) {
                    return;
                }
                if (verified) {
                    connectionAttemptDelay = MIN_CONNECTION_ATTEMPT_DELAY_SECONDS;
                    connectionAttemptTask = null;
                } else if (isConfigured) { // config ok but connection failed => try again
                    connectionAttemptDelay = Math.min(MAX_CONNECTION_ATTEMPT_DELAY_SECONDS,
                            (int) Math.pow(connectionAttemptDelay, 2));
                    replaceConnectionAttempt();
                }
            }
        } finally {
            synchronized (connectionLock) {
                connectionAttemptRunning = false;
            }
            reconnectIfEndpointChangeDeferred();
        }
    }

    /**
     * Gets the IP transport.
     *
     * @throws IllegalAccessException if this is a bridged accessory or if the transport is not initialized.
     * @return the IpTransport
     */
    protected IpTransport getIpTransport() throws IllegalAccessException, IllegalStateException {
        if (isBridgedAccessory) {
            throw new IllegalAccessException("Bridged accessories must delegate to bridge IP transport");
        }
        IpTransport ipTransport = this.ipTransport;
        if (ipTransport == null) {
            throw new IllegalStateException("IP transport not initialized");
        }
        return ipTransport;
    }

    /**
     * Gets the read/write service.
     *
     * @return the CharacteristicReadWriteClient
     */
    protected @Nullable CharacteristicReadWriteClient getRwService() {
        return rwService;
    }

    @Override
    public Collection<Class<? extends ThingHandlerService>> getServices() {
        // only bridges and accessories require pairing support
        return isBridgedAccessory ? Set.of() : Set.of(HomekitPairingActions.class);
    }

    /**
     * Returns the endpoint to connect to. A configured IP address takes precedence, so that the user can pin the
     * accessory to a fixed address. The address announced via mDNS for the accessory's unique id is used if no IP
     * address is configured, or once the configured address failed, because accessories may change their address and
     * port when they restart. The announced addresses are then tried in turn, and the configured address is tried
     * again only after each of them failed too, or if mDNS does not find the accessory.
     * <p>
     * An invalid configured address or host header is a configuration error. Otherwise sets {@link #isConfigured} to
     * true, so that an accessory that is not found is retried: mDNS may find it later.
     *
     * @param uniqueId the accessory's unique id
     * @param lookup true to actively query mDNS even if an endpoint is already known
     * @return the endpoint, or null if there is a configuration error, if the accessory has not been found and no
     *         address is configured, or if the handler was disposed meanwhile
     */
    private @Nullable HomekitEndpoint checkedEndpoint(String uniqueId, boolean lookup) {
        isConfigured = false;
        HomekitEndpoint configured = null;
        if (getConfig().get(CONFIG_IP_ADDRESS) instanceof String ip && !ip.isBlank()) {
            if (!IPV4_PATTERN.matcher(ip).matches()) {
                updateStatus(ThingStatusDetail.CONFIGURATION_ERROR, "@text/error.invalid-ip-address");
                return null;
            }
            String hostName = checkedHostName();
            if (hostName == null) {
                return null;
            }
            configured = new HomekitEndpoint(ip, hostName);
        }
        isConfigured = true;
        if (configured != null && !configured.equals(failedConfiguredEndpoint)) {
            return configured;
        }
        HomekitEndpoint announced = lookup ? null : discoveryParticipant.getEndpoint(uniqueId);
        if (announced == null) {
            announced = discoveryParticipant.lookupEndpoint(uniqueId, failedEndpoint);
            if (isStale()) {
                return null; // disposed while looking up the endpoint; do not report a status any more
            }
        }
        if (announced != null) {
            if (configured == null) {
                return announced;
            }
            if (!announced.equals(configured) && !failedAnnouncedEndpoints.contains(announced)) {
                logger.debug("{} configured address {} failed; trying {} announced via mDNS", thing.getUID(),
                        configured.ipAddress(), announced.ipAddress());
                return announced;
            }
            // mDNS offers an address that failed already, so each announced address failed; start another round
        }
        if (configured != null) {
            failedConfiguredEndpoint = null;
            failedAnnouncedEndpoints.clear();
            return configured; // retry the configured address
        }
        logger.debug("{} accessory {} not found via mDNS and no IP address configured", thing.getUID(), uniqueId);
        updateStatus(ThingStatusDetail.COMMUNICATION_ERROR, "@text/error.accessory-not-found");
        return null;
    }

    /**
     * Returns the address of the current connection to the accessory, in the form {@code 192.168.1.2:51827}. A bridged
     * accessory is reached through its bridge's connection.
     *
     * @return the address, or null if there is no connection
     */
    protected @Nullable String connectedIpAddress() {
        if (isBridgedAccessory) {
            return getBridge() instanceof Bridge bridge
                    && bridge.getHandler() instanceof HomekitBaseAccessoryHandler bridgeHandler
                            ? bridgeHandler.connectedIpAddress()
                            : null;
        }
        HomekitEndpoint endpoint = transportEndpoint;
        return endpoint != null ? endpoint.ipAddress() : null;
    }

    /**
     * Records that connecting to the endpoint failed. A failure of the configured endpoint is kept apart from those of
     * announced endpoints, so that every announced endpoint is tried before the configured one is tried again.
     */
    private void endpointFailed(HomekitEndpoint endpoint) {
        failedEndpoint = endpoint;
        if (endpoint.equals(configuredEndpoint())) {
            failedConfiguredEndpoint = endpoint;
            failedAnnouncedEndpoints.clear();
        } else if (failedConfiguredEndpoint != null) {
            failedAnnouncedEndpoints.add(endpoint);
        }
    }

    /**
     * Forgets the endpoint failures of an earlier lifecycle, so that after a re-initialization the configured
     * endpoint is tried first again. Must be called with {@link #connectionWorkLock} held.
     */
    private void forgetEndpointFailuresOfOlderLifecycle() {
        if (endpointFailuresLifecycle != attemptLifecycle) {
            endpointFailuresLifecycle = attemptLifecycle;
            endpointSucceeded();
        }
    }

    private void endpointSucceeded() {
        failedEndpoint = null;
        failedConfiguredEndpoint = null;
        failedAnnouncedEndpoints.clear();
    }

    /**
     * Returns the configured endpoint, or null if no valid IP address is configured. Does not report a status.
     */
    private @Nullable HomekitEndpoint configuredEndpoint() {
        Object hostName = getConfig().get(CONFIG_HTTP_HOST_HEADER);
        if (getConfig().get(CONFIG_IP_ADDRESS) instanceof String ip && IPV4_PATTERN.matcher(ip).matches()
                && (hostName == null || hostName instanceof String)) {
            return new HomekitEndpoint(ip, hostName instanceof String name ? name.replace(" ", "\\032") : "");
        }
        return null;
    }

    private @Nullable String checkedUniqueId() {
        if (!(getConfig().get(CONFIG_UNIQUE_ID) instanceof String uniqueId) || uniqueId.isBlank()) {
            updateStatus(ThingStatusDetail.CONFIGURATION_ERROR, "@text/error.missing-unique-id");
            return null;
        }
        return uniqueId;
    }

    private @Nullable String checkedHostName() {
        Object obj = getConfig().get(CONFIG_HTTP_HOST_HEADER);
        if (obj == null) {
            return "";
        }
        if (!(obj instanceof String hostName)) {
            updateStatus(ThingStatusDetail.CONFIGURATION_ERROR, "@text/error.invalid-host-name");
            return null;
        }
        if (!hostName.isBlank() && !HOST_PATTERN.matcher(hostName).matches()) {
            logger.warn("{} host name '{}' does not match expected pattern; using anyway..", thing.getUID(), hostName);
        }
        return hostName.replace(" ", "\\032"); // escape mDNS spaces
    }

    private @Nullable Long checkedAccessoryId() {
        accessoryId = getAccessoryId();
        if (accessoryId == null) {
            updateStatus(ThingStatusDetail.CONFIGURATION_ERROR, "@text/error.invalid-accessory-id");
            return null;
        }
        return accessoryId;
    }

    private @Nullable IpTransport checkedCreateIpTransport(HomekitEndpoint endpoint) {
        try {
            IpTransport ipTransport = new IpTransport(endpoint.ipAddress(), endpoint.hostName(), this);
            boolean stale;
            @Nullable
            IpTransport replaced = null;
            synchronized (connectionLock) {
                stale = isStale();
                if (!stale) {
                    replaced = this.ipTransport;
                    this.ipTransport = ipTransport;
                    transportEndpoint = endpoint;
                }
            }
            if (stale) { // disposed meanwhile, so dispose() could not close it
                ipTransport.close();
                return null;
            }
            if (replaced != null) {
                replaced.close();
            }
            if (!isBridgedAccessory) {
                String ipOnly = endpoint.ipAddress().split(":")[0];
                updateMacAddressProperty(ipOnly);
            }
            return ipTransport;
        } catch (IOException e) {
            if (isStale()) {
                return null; // disposed meanwhile; do not report a status any more
            }
            updateStatus(ThingStatusDetail.COMMUNICATION_ERROR,
                    THING_STATUS_FMT.formatted("error.failed-to-connect", e.getMessage()));
        }
        return null;
    }

    /**
     * Thing Action that pairs the accessory using the provided pairing code.
     *
     * @param code the pairing code
     * @param withExternalAuthentication true to setup with external authentication e.g. from an app, false otherwise
     *
     * @return OK or ERROR with reason
     */
    public String pair(String code, boolean withExternalAuthentication) {
        synchronized (connectionWorkLock) {
            synchronized (connectionLock) {
                pairingInProgress = true;
                attemptLifecycle = lifecycle;
            }
            forgetEndpointFailuresOfOlderLifecycle();
            try {
                return pairInner(code, withExternalAuthentication);
            } finally {
                synchronized (connectionLock) {
                    pairingInProgress = false;
                }
                reconnectIfEndpointChangeDeferred();
            }
        }
    }

    private String pairInner(String code, boolean withExternalAuthentication) {
        if (isBridgedAccessory) {
            logger.warn("{} forbidden to pair a bridged accessory", thing.getUID());
            return ACTION_RESULT_ERROR_FORMAT.formatted("bridged accessory");
        }

        if (!PAIRING_CODE_PATTERN.matcher(code).matches()) {
            logger.debug("{} pairing code must match XXX-XX-XXX or XXXX-XXXX or XXXXXXXX", thing.getUID());
            return ACTION_RESULT_ERROR_FORMAT.formatted("code format");
        }
        String pairingCode = normalizePairingCode(code);

        isConfigured = false;
        Long accessoryId = checkedAccessoryId();
        String uniqueId = checkedUniqueId();
        if (accessoryId == null || uniqueId == null) {
            return ACTION_RESULT_ERROR_FORMAT.formatted("config error");
        }

        if (keyStore.getAccessoryKey(uniqueId) != null) {
            isConfigured = true;
            return ACTION_RESULT_OK_FORMAT.formatted("already paired"); // OK if already paired
        }

        // look up the accessory even if it is known, as it may have restarted on another port meanwhile
        HomekitEndpoint endpoint = checkedEndpoint(uniqueId, true);
        if (endpoint == null) {
            return ACTION_RESULT_ERROR_FORMAT.formatted(isConfigured ? "accessory not found" : "config error");
        }

        // create new transport; if the endpoint cannot be connected to, try the one announced via mDNS instead
        if (checkedCreateIpTransport(endpoint) == null) {
            if (isStale()) {
                return ACTION_RESULT_ERROR_FORMAT.formatted("no transport");
            }
            endpointFailed(endpoint);
            HomekitEndpoint other = checkedEndpoint(uniqueId, true);
            if (other == null || other.equals(endpoint) || checkedCreateIpTransport(other) == null) {
                if (other != null && !isStale()) {
                    endpointFailed(other);
                }
                return ACTION_RESULT_ERROR_FORMAT.formatted("no transport");
            }
        }

        ThingStatusDetail detail;
        Exception except;
        try {
            logger.debug("{} starting Pair-Setup", thing.getUID());
            PairSetupClient pairSetupClient = new PairSetupClient(getIpTransport(), keyStore.getControllerUUID(),
                    keyStore.getControllerKey(), pairingCode, withExternalAuthentication);

            Ed25519PublicKeyParameters accessoryKey = pairSetupClient.pair();
            keyStore.setAccessoryKey(uniqueId, accessoryKey);

            logger.debug("{} completed Pair-Setup; starting Pair-Verify", thing.getUID());
            rescheduleConnectionAttempt();
            return ACTION_RESULT_OK; // pairing succeeded
        } catch (InvalidCipherTextException | SecurityException e) {
            detail = ThingStatusDetail.AUTHORIZATION_PENDING;
            except = e;
        } catch (Exception e) {
            // catch all; log all exceptions
            detail = ThingStatusDetail.CONFIGURATION_ERROR;
            except = e;
        }
        logger.debug("{} pairing / verification failed '{}'", thing.getUID(), except.getMessage(), except);
        updateStatus(detail, THING_STATUS_FMT.formatted("error.pairing-verification-failed", except.getMessage()));
        return ACTION_RESULT_ERROR_FORMAT.formatted("pairing error");
    }

    /**
     * Inner method to unpair and clear stored key.
     *
     * @return OK or ERROR with reason
     */
    protected String unpairInner() {
        if (isBridgedAccessory) {
            logger.warn("{} forbidden to unpair a bridged accessory", thing.getUID());
            return ACTION_RESULT_ERROR_FORMAT.formatted("bridged accessory");
        }

        if (!(getConfig().get(CONFIG_UNIQUE_ID) instanceof String uid) || uid.isBlank()) {
            logger.warn("{} cannot unpair accessory due to missing unique id configuration", thing.getUID());
            return ACTION_RESULT_ERROR_FORMAT.formatted("config error");
        }

        if (keyStore.getAccessoryKey(uid) == null) {
            return ACTION_RESULT_ERROR_FORMAT.formatted("not paired");
        }

        try {
            PairRemoveClient service = new PairRemoveClient(getIpTransport(), keyStore.getControllerUUID());
            service.remove();
            keyStore.setAccessoryKey(uid, null);
            return ACTION_RESULT_OK;
        } catch (IOException | InterruptedException | TimeoutException | ExecutionException | IllegalAccessException
                | IllegalStateException e) {
            logger.warn("{} error '{}' unpairing accessory", thing.getUID(), e.getMessage());
            return ACTION_RESULT_ERROR_FORMAT.formatted("unpairing error");
        }
    }

    /**
     * Thing Action that unpairs the accessory.
     *
     * @return OK or ERROR with reason
     */
    public String unpair() {
        String result = unpairInner();
        if (result.startsWith(ACTION_RESULT_OK)) {
            updateStatus(ThingStatusDetail.AUTHORIZATION_PENDING, "@text/error.not-paired");
        }
        return result;
    }

    /**
     * Creates properties for the accessory based on the characteristics within the ACCESSORY_INFORMATION
     * service (if any).
     */
    protected void createProperties() {
        Map<Long, Accessory> accessories = getAccessories();
        if (accessories.isEmpty()) {
            return;
        }
        Long accessoryId = getAccessoryId();
        if (accessoryId == null) {
            return;
        }
        Accessory accessory = accessories.get(accessoryId);
        if (accessory == null) {
            return;
        }
        // search for the accessory information service and collect its properties
        Map<String, String> thingProperties = new HashMap<>(thing.getProperties());
        for (Service service : accessory.services) {
            if (ServiceType.ACCESSORY_INFORMATION == service.getServiceType()) {
                thingProperties.putAll(service.getProperties(thing.getUID(), typeProvider, i18nProvider, bundle));
                break; // only one accessory information service per accessory
            }
        }
        // for bridged-accessories only..
        if (getBridge() instanceof Bridge bridge && bridge.getHandler() instanceof HomekitBridgeHandler bridgeHandler) {
            // add the unique id
            if (bridgeHandler.getThing().getConfiguration().get(CONFIG_UNIQUE_ID) instanceof String bridgeUniqueId) {
                thingProperties.put(PROPERTY_UNIQUE_ID, STRING_AID_FMT.formatted(bridgeUniqueId, accessoryId));
            }
            // remove mac address (if any) to eliminate risk of discovery service representation property confusion
            thingProperties.remove(Thing.PROPERTY_MAC_ADDRESS);
        }
        thing.setProperties(thingProperties);
    }

    /**
     * Wrapper to enable or disable eventing for members of the eventedCharacteristics list of the
     * accessory or its bridged accessories, with exception handling.
     *
     * @param enable true to enable events, false to disable
     */
    protected void enableEvents(boolean enable) {
        if (getBridge() instanceof Bridge bridge && bridge.getHandler() instanceof HomekitBridgeHandler bridgeHandler) {
            bridgeHandler.enableEvents(enable);
            return;
        }
        int generation = sessionGeneration;
        try {
            enableEventsOrThrow(enable);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt(); // shutting down; restore interrupt flag and do nothing
        } catch (Exception e) {
            onCommunicationError(e, I18N_SUFFIX_EVENT_SUBSCRIBE_ERROR, generation);
        }
    }

    /**
     * Inner method to enable or disable eventing for members of the eventedCharacteristics list of the
     * accessory or its bridged accessories. All exceptions are thrown upwards to the caller.
     *
     * @param enable true to enable events, false to disable
     * @throws Exception the compiler requires us to handle any error; but it will actually be one of the following:
     * @throws IllegalStateException if this is a bridged accessory or if the read/write service is not initialized,
     * @throws IOException if there is a communication error,
     * @throws InterruptedException if the operation is interrupted,
     * @throws TimeoutException if the operation times out,
     * @throws ExecutionException if there is an execution error
     */
    private void enableEventsOrThrow(boolean enable) throws Exception {
        if (isBridgedAccessory) {
            throw new IllegalStateException("Forbidden to enable/disable events on bridged accessory");
        }
        Service service = new Service();
        service.characteristics = new ArrayList<>();
        service.characteristics.addAll(getEventedCharacteristics().values().stream().map(cxx -> {
            cxx.ev = enable;
            return cxx;
        }).toList());
        if (service.characteristics.isEmpty()) {
            return;
        }
        final CharacteristicReadWriteClient rwService = this.rwService;
        if (rwService == null) {
            throw new IllegalStateException("Read/write service not initialized");
        }
        throttler.call(() -> rwService.writeCharacteristics(GSON.toJson(service)));
        logger.debug("{} eventing {}abled for {} channels", thing.getUID(), enable ? "en" : "dis",
                service.characteristics.size());
    }

    /**
     * Polls all characteristics in the polledCharacteristics list of the accessory or its bridged accessories.
     * Called periodically by the refresh task and on-demand when RefreshType.REFRESH is called.
     */
    private synchronized void refresh() {
        List<String> queries = getPolledCharacteristics().values().stream().filter(c -> c.iid != null && c.aid != null)
                .map(c -> "%s.%s".formatted(c.aid, c.iid)).toList();
        if (queries.isEmpty()) {
            return;
        }
        int generation = sessionGeneration;
        final CharacteristicReadWriteClient rwService = this.rwService;
        if (rwService == null) {
            return; // not connected; a reconnection attempt is already scheduled
        }
        try {
            String json = throttler.call(() -> rwService.readCharacteristics(String.join(",", queries)));
            onEvent(json);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt(); // shutting down; restore interrupt flag and do nothing
        } catch (Exception e) {
            onCommunicationError(e, I18N_SUFFIX_POLLING_ERROR, generation);
        }
    }

    /**
     * Called when the connected thing has finished loading the accessories.
     * Subclasses MUST override this to perform any extra processing required.
     */
    protected abstract void onConnectedThingAccessoriesLoaded();

    /**
     * Gets the evented characteristics list for this accessory or its bridged accessories.
     * Subclasses MUST override this to perform any extra processing required.
     *
     * @return map of channel UID to characteristic
     */
    protected abstract Map<String, Characteristic> getEventedCharacteristics();

    /**
     * Gets the polled characteristics list for this accessory or its bridged accessories.
     * Subclasses MUST override this to perform any extra processing required.
     *
     * @return map of channel UID to characteristic
     */
    protected abstract Map<String, Characteristic> getPolledCharacteristics();

    @Override
    public abstract void onEvent(String json);

    /**
     * Called by dependent things when they are finally ready to run. When all dependent things are indeed
     * ready the connected thing can start polling, subscribe to events and indicate itself as online.
     *
     * @param readyThing the dependent thing that has become ready and shall be removed from the not-ready set
     */
    protected void markAsReady(Thing readyThing) {
        if (getBridge() instanceof Bridge bridge && bridge.getHandler() instanceof HomekitBridgeHandler bridgeHandler) {
            bridgeHandler.markAsReady(readyThing);
            return;
        }
        notReadyThings.remove(readyThing);
        if (notReadyThings.isEmpty()) {
            onThingOnline();
        }
    }

    /**
     * Called when the thing is fully online. Updates the thing status to ONLINE. And if the
     * thing is not a bridged accessory, enables eventing, and starts the refresh task.
     * Subclasses MAY override this to perform any extra processing required.
     */
    protected void onThingOnline() {
        updateStatus(ThingStatus.ONLINE);
        if (!isBridgedAccessory) {
            enableEvents(true);
            startConnectedThingRefreshTask();
        }
    }

    /**
     * Called when the connected thing handler has been initialized, the pairing verified, the accessories
     * loaded, and the channels and properties created. Sets up a scheduled task to periodically refresh
     * the state of the accessory.
     */
    private void startConnectedThingRefreshTask() {
        if (getConfig().get(CONFIG_REFRESH_INTERVAL) instanceof Object refreshInterval) {
            try {
                int refreshIntervalSeconds = Integer.parseInt(refreshInterval.toString());
                if (refreshIntervalSeconds > 0) {
                    ScheduledFuture<?> task = refreshTask;
                    if (task == null || task.isCancelled() || task.isDone()) {
                        refreshTask = scheduler.scheduleWithFixedDelay(() -> {
                            refresh();
                            refreshSnapshot();
                        }, refreshIntervalSeconds, refreshIntervalSeconds, TimeUnit.SECONDS);
                    }
                }
            } catch (NumberFormatException e) {
                // logged below
            }
        }
        if (refreshTask == null) {
            logger.warn("{} invalid refresh interval configuration, polling disabled", thing.getUID());
        }
    }

    /**
     * Cancels the refresh tasks if any are running.
     */
    private void cancelRefreshTasks() {
        if (refreshTask instanceof ScheduledFuture<?> task) {
            task.cancel(true);
        }
        if (manualRefreshTask instanceof Future<?> task) {
            task.cancel(true);
        }
        if (snapshotRefreshTask instanceof Future<?> task) {
            task.cancel(true);
        }
        refreshTask = null;
        manualRefreshTask = null;
        snapshotRefreshTask = null;
    }

    /**
     * Requests a manual refresh by scheduling a refresh task after a short debounce delay. Defers to the
     * bridge handler if this is a bridged accessory. And if a manual refresh task is already scheduled or
     * running, it does nothing more.
     */
    protected void requestManualRefresh() {
        if (getBridge() instanceof Bridge bridge && bridge.getHandler() instanceof HomekitBridgeHandler bridgeHandler) {
            bridgeHandler.requestManualRefresh();
            return;
        }
        Future<?> task = manualRefreshTask;
        if (task == null || task.isDone() || task.isCancelled()) {
            manualRefreshTask = scheduler.schedule(this::refresh, MANUAL_REFRESH_DELAY_SECONDS, TimeUnit.SECONDS);
        }
    }

    /**
     * Reads characteristic(s) from the accessory. Defers to the bridge handler if this is a bridged accessory.
     *
     * @param query a comma delimited HTTP query string e.g. "1.10,1.11" for aid 1 and iid 10 and 11
     * @return JSON response as String
     * @throws Exception compiler requires us to handle any exception; but actually will be one of the following:
     * @throws ExecutionException if there is an execution error
     * @throws TimeoutException if the operation times out
     * @throws InterruptedException if the operation is interrupted
     * @throws IOException if there is a communication error
     * @throws IllegalStateException if the read/write service is not initialized
     */
    protected String readCharacteristics(String query) throws Exception {
        CharacteristicReadWriteClient rwService = getBridge() instanceof Bridge bridge
                && bridge.getHandler() instanceof HomekitBridgeHandler bridgeHandler ? bridgeHandler.getRwService()
                        : getRwService();
        if (rwService == null) {
            throw new IllegalStateException("Read/write service not initialized");
        }
        return throttler.call(() -> rwService.readCharacteristics(query));
    }

    /**
     * Writes characteristic(s) to the accessory. Defers to the bridge handler if this is a bridged accessory.
     *
     * @param json the JSON to write
     * @return the JSON response
     * @throws Exception compiler requires us to handle any exception; but actually will be one of the following:
     * @throws ExecutionException if there is an execution error
     * @throws TimeoutException if the operation times out
     * @throws InterruptedException
     * @throws IOException if there is a communication error
     * @throws IllegalStateException if the read/write service is not initialized
     */
    protected String writeCharacteristics(String json) throws Exception {
        CharacteristicReadWriteClient rwService = getBridge() instanceof Bridge bridge
                && bridge.getHandler() instanceof HomekitBridgeHandler bridgeHandler ? bridgeHandler.getRwService()
                        : getRwService();
        if (rwService == null) {
            throw new IllegalStateException("Read/write service not initialized");
        }
        return throttler.call(() -> rwService.writeCharacteristics(json));
    }

    /**
     * Loads the set of things that depend on this accessory and which are not yet ready. This accessory
     * cannot go online until all dependent things are ready. In other words, only when all dependent things
     * have removed themselves from this set.
     *
     * Subclasses MUST override this to perform any extra processing required.
     */
    protected abstract void initializeNotReadyThings();

    /**
     * Refreshes the snapshot channel image if the Channel exists and it is linked to an Item. Executes an
     * HTTP POST request to fetch the IP camera snapshot image for this accessory, according to the Apple
     * specification chapter '11.5 Image Snapshot'. The requested image size is taken from the channel
     * configuration parameters CONFIG_SNAPSHOT_WIDTH and CONFIG_SNAPSHOT_HEIGHT, defaulting to 640x360 if
     * not provided. The request body is a JSON SnapshotImageRequest object, and the response body results
     * are JPEGs. If the image is successfully fetched, the snapshot channel state is updated with a RawType.
     * And if an error occurs it is updated to UnDefType.UNDEF / UnDefType.NULL accordingly.
     */
    private synchronized void refreshSnapshot() {
        if (thing.getChannel(CHANNEL_SNAPSHOT) instanceof Channel channel && isLinked(channel.getUID())
                && getAccessoryId() instanceof Long aid) {
            try {
                Configuration conf = channel.getConfiguration();
                Map.Entry<Long, Long> imageSize = Map.entry( //
                        getConfigurationLong(conf, CONFIG_SNAPSHOT_WIDTH, 640L),
                        getConfigurationLong(conf, CONFIG_SNAPSHOT_HEIGHT, 360L));
                ImageResourceDescription request = new ImageResourceDescription(aid, imageSize);
                byte[] requestBytes = GSON.toJson(request).getBytes(StandardCharsets.UTF_8);
                byte[] responseBytes = getIpTransport().post(ENDPOINT_RESOURCE, CONTENT_TYPE_HAP, requestBytes);
                if (responseBytes.length > 0) {
                    updateState(channel.getUID(), new RawType(responseBytes, CONTENT_TYPE_JPEG));
                } else {
                    logger.warn("{} snapshot is empty", thing.getUID());
                    updateState(channel.getUID(), UnDefType.NULL);
                }
            } catch (NumberFormatException | IllegalStateException | IllegalAccessException | IOException
                    | InterruptedException | ExecutionException | TimeoutException e) {
                logger.warn("{} error '{}' fetching snapshot", thing.getUID(), e.getMessage(), e);
                updateState(channel.getUID(), UnDefType.UNDEF);
            }
        }
    }

    /**
     * Get a long configuration parameter from a (channel) configuration.
     * 
     * @param cfg the configuration
     * @param key the configuration key
     * @param def the default value
     * 
     * @return the long value
     * @throws NumberFormatException if the value cannot be parsed as a long
     */
    private Long getConfigurationLong(Configuration cfg, String key, long def) throws NumberFormatException {
        Object object = cfg.get(key);
        if (object instanceof Number number) {
            return number.longValue();
        } else if (object != null) {
            return Long.parseLong(object.toString());
        }
        return def;
    }

    /**
     * Schedules a snapshot refresh task if not already scheduled.
     */
    protected void scheduleSnapshotRefresh() {
        Future<?> snapshotRefreshTask = this.snapshotRefreshTask;
        if (snapshotRefreshTask == null || snapshotRefreshTask.isDone()) {
            this.snapshotRefreshTask = scheduler.submit(() -> refreshSnapshot());
        }
    }

    /**
     * Common communication error handler that logs the exception, updates the thing status to OFFLINE
     * with COMMUNICATION_ERROR detail, and schedules a reconnection attempt.
     *
     * @param exception the communication exception that was thrown
     * @param i18nSuffix suffix of an i18n identifier; for example "event subscribe error" which gets
     *            expanded to the i18n text id "error.event-subscribe-error" for the UI
     * @param generation the {@link #sessionGeneration()} when the failed request was started; a failure on a session
     *            that has been replaced meanwhile is ignored, as the reconnect that replaced it is under way
     */
    protected void onCommunicationError(Exception exception, String i18nSuffix, int generation) {
        String message = exception.toString();
        if (generation != sessionGeneration()) {
            logger.debug("{} {} {} on a replaced session; ignored", thing.getUID(), i18nSuffix, message);
            return;
        }
        logger.debug("{} {} {}, reconnecting..", thing.getUID(), i18nSuffix, message);
        if (logger.isTraceEnabled()) {
            try (StringWriter sw = new StringWriter(); PrintWriter pw = new PrintWriter(sw)) {
                exception.printStackTrace(pw);
                logger.trace("{} stack trace:\n{}", thing.getUID(), sw.toString().trim());
            } catch (IOException e) {
            }
        }
        String description = THING_STATUS_FMT.formatted("error." + i18nSuffix.replace(' ', '-'), message);
        updateStatus(ThingStatusDetail.COMMUNICATION_ERROR, description);
        scheduleConnectionAttempt();
    }

    /**
     * Returns the generation of the session that requests are sent on: that of the bridge for a bridged accessory.
     */
    protected int sessionGeneration() {
        if (isBridgedAccessory && getBridge() instanceof Bridge bridge
                && bridge.getHandler() instanceof HomekitBaseAccessoryHandler bridgeHandler) {
            return bridgeHandler.sessionGeneration();
        }
        return sessionGeneration;
    }

    /**
     * Updates the MAC address property of the thing based on the given IP address. This is called when
     * the thing goes online, and it attempts to resolve the MAC address from the IP address using the
     * {@link MacResolver} component. It applies the update when the mac resolve future returns.
     */
    private void updateMacAddressProperty(String ip) {
        if (ip.isBlank()) {
            return;
        }
        // avoid duplicate in-flight resolutions
        String previous = ipPendingMacResolve.getAndSet(ip);
        if (Objects.equals(previous, ip)) {
            return; // already resolving this IP
        }
        macResolver.resolveMac(ip).whenComplete((mac, ex) -> {
            if (mac != null) {
                macAddressResolved(ip, mac);
            } else {
                ipPendingMacResolve.compareAndSet(ip, null);
                logger.trace("{} MAC resolution failed", ip);
            }
        });
    }

    /**
     * Lambda method called by the MacResolver class CompletableFuture. Called when a MAC address has been resolved for
     * a given IP address. If the resolved IP address matches the current IP address configuration of the thing, it
     * updates the thing properties with the resolved MAC address. Otherwise, it ignores the resolved MAC address.
     *
     * @param ip the IP address for which the MAC address has been resolved
     * @param mac the resolved MAC address
     */
    private void macAddressResolved(String ip, String mac) {
        if (!ipPendingMacResolve.compareAndSet(ip, null)) {
            return; // either no resolution in progress or IP does not match
        }
        thing.setProperty(Thing.PROPERTY_MAC_ADDRESS, mac);
        logger.trace("{} set mac property {}", thing.getUID(), mac);
        if (thing.getProperties().get(PROPERTY_CONVERTED_FROM_ACCESSORY) != null
                && thing.getConfiguration().getProperties().get(CONFIG_UNIQUE_ID) instanceof String uniqueId) {
            discoveryParticipant.setTypeMapping(true, uniqueId, mac);
        }
    }
}
