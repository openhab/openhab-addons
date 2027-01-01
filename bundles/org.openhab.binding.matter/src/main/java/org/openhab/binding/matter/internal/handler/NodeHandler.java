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
package org.openhab.binding.matter.internal.handler;

import static org.openhab.binding.matter.internal.MatterBindingConstants.THING_TYPE_ENDPOINT;

import java.math.BigInteger;
import java.time.ZoneId;
import java.util.Collection;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.openhab.binding.matter.internal.MatterBindingConstants;
import org.openhab.binding.matter.internal.MatterChannelTypeProvider;
import org.openhab.binding.matter.internal.MatterConfigDescriptionProvider;
import org.openhab.binding.matter.internal.MatterStateDescriptionOptionProvider;
import org.openhab.binding.matter.internal.actions.MatterNodeActions;
import org.openhab.binding.matter.internal.actions.MatterTimeSyncActions;
import org.openhab.binding.matter.internal.client.dto.Endpoint;
import org.openhab.binding.matter.internal.client.dto.Node;
import org.openhab.binding.matter.internal.client.dto.cluster.gen.BridgedDeviceBasicInformationCluster;
import org.openhab.binding.matter.internal.client.dto.cluster.gen.IcdManagementCluster;
import org.openhab.binding.matter.internal.client.dto.cluster.gen.OtaSoftwareUpdateRequestorCluster;
import org.openhab.binding.matter.internal.client.dto.cluster.gen.OtaSoftwareUpdateRequestorCluster.UpdateStateEnum;
import org.openhab.binding.matter.internal.client.dto.cluster.gen.TimeSynchronizationCluster;
import org.openhab.binding.matter.internal.client.dto.ws.AttributeChangedMessage;
import org.openhab.binding.matter.internal.client.dto.ws.EventTriggeredMessage;
import org.openhab.binding.matter.internal.client.dto.ws.IcdState;
import org.openhab.binding.matter.internal.client.dto.ws.OtaUpdateAvailableMessage;
import org.openhab.binding.matter.internal.client.dto.ws.OtaUpdateInfo;
import org.openhab.binding.matter.internal.client.dto.ws.OtaUpdateStatusMessage;
import org.openhab.binding.matter.internal.client.dto.ws.PhysicalDeviceProperties;
import org.openhab.binding.matter.internal.config.NodeConfiguration;
import org.openhab.binding.matter.internal.controller.MatterControllerClient;
import org.openhab.binding.matter.internal.controller.devices.converter.IcdManagementConverter;
import org.openhab.binding.matter.internal.controller.devices.converter.OtaSoftwareUpdateRequestorConverter;
import org.openhab.binding.matter.internal.controller.devices.types.DeviceType;
import org.openhab.binding.matter.internal.discovery.MatterDiscoveryService;
import org.openhab.binding.matter.internal.util.MatterUIDUtils;
import org.openhab.binding.matter.internal.util.TranslationService;
import org.openhab.core.i18n.TimeZoneProvider;
import org.openhab.core.thing.Bridge;
import org.openhab.core.thing.Thing;
import org.openhab.core.thing.ThingStatus;
import org.openhab.core.thing.ThingStatusDetail;
import org.openhab.core.thing.ThingStatusInfo;
import org.openhab.core.thing.ThingTypeUID;
import org.openhab.core.thing.ThingUID;
import org.openhab.core.thing.binding.BaseThingHandlerFactory;
import org.openhab.core.thing.binding.BridgeHandler;
import org.openhab.core.thing.binding.ThingHandler;
import org.openhab.core.thing.binding.ThingHandlerService;
import org.openhab.core.thing.binding.builder.BridgeBuilder;
import org.openhab.core.thing.binding.builder.ThingBuilder;
import org.openhab.core.thing.binding.firmware.Firmware;
import org.openhab.core.thing.binding.firmware.FirmwareUpdateHandler;
import org.openhab.core.thing.binding.firmware.ProgressCallback;
import org.openhab.core.thing.binding.firmware.ProgressStep;

/**
 * The {@link NodeHandler} is responsible for handling commands, which are
 * sent to one of the channels.
 * 
 * This class is used to handle a Matter Node, an IPV6 based device which is made up of a collection of endpoints.
 * 
 * @author Dan Cunningham - Initial contribution
 * @author Maciej Pham - Time synchronization actions
 */
@NonNullByDefault
public class NodeHandler extends MatterBaseThingHandler implements BridgeHandler, FirmwareUpdateHandler {
    public static final String PROPERTY_SLEEPY = "sleepy";
    public static final String PROPERTY_IS_THREAD_SLEEPY_END_DEVICE = "isThreadSleepyEndDevice";
    public static final String PROPERTY_IS_INTERMITTENTLY_CONNECTED = "isIntermittentlyConnected";
    public static final String PROPERTY_IS_BATTERY_POWERED = "isBatteryPowered";

    /**
     * Grace period applied before flipping a sleepy/ICD node OFFLINE when the bridge reports
     * Reconnecting/Disconnected. Sized to ride out a normal sleepy heartbeat-timeout +
     * CASE session reestablishment (~30-90s) without flapping the Thing.
     */
    private static final int OFFLINE_GRACE_SLEEPY_SECONDS = 240;
    private static final int OFFLINE_GRACE_DEFAULT_SECONDS = 60;

    protected BigInteger nodeId = BigInteger.valueOf(0);
    private Integer pollInterval = 0;
    private Map<Integer, EndpointHandler> bridgedEndpoints = new ConcurrentHashMap<>();
    private volatile @Nullable ProgressCallback progressCallback;
    private final Object otaQueryLock = new Object();
    private @Nullable CompletableFuture<@Nullable OtaUpdateInfo> otaQuery;
    private volatile UpdateStateEnum lastHandledOtaState = UpdateStateEnum.UNKNOWN;
    private volatile boolean sleepy = false;
    private volatile boolean receivesCheckIns = false;
    private volatile @Nullable TimeSynchronizationCluster timeSynchronizationCluster;
    private boolean timeSyncServiceRegistered = false;
    private final TimeZoneProvider timeZoneProvider;

    public NodeHandler(Bridge bridge, BaseThingHandlerFactory thingHandlerFactory,
            MatterStateDescriptionOptionProvider stateDescriptionProvider,
            MatterChannelTypeProvider channelGroupTypeProvider,
            MatterConfigDescriptionProvider configDescriptionProvider, TranslationService translationService,
            TimeZoneProvider timeZoneProvider) {
        super(bridge, thingHandlerFactory, stateDescriptionProvider, channelGroupTypeProvider,
                configDescriptionProvider, translationService);
        this.timeZoneProvider = timeZoneProvider;
    }

    @Override
    public void initialize() {
        NodeConfiguration config = getConfigAs(NodeConfiguration.class);
        nodeId = new BigInteger(config.nodeId);
        pollInterval = config.pollInterval;
        logger.debug("initialize node {}", nodeId);
        super.initialize();
    }

    @Override
    public BigInteger getNodeId() {
        return nodeId;
    }

    @Override
    public ThingTypeUID getDynamicThingTypeUID() {
        return MatterUIDUtils.nodeThingTypeUID(getNodeId());
    }

    @Override
    public boolean isBridgeType() {
        return true;
    }

    @Override
    public Integer getPollInterval() {
        return pollInterval;
    }

    /**
     * Apply physical device properties forwarded by the bridge. Writes Thing properties
     * so the sleepy classification survives binding restarts, and caches a fast-path
     * {@link #sleepy} flag for use before properties have been persisted.
     */
    protected void applyPhysicalProperties(PhysicalDeviceProperties props) {
        sleepy = Boolean.TRUE.equals(props.isIntermittentlyConnected)
                || Boolean.TRUE.equals(props.isThreadSleepyEndDevice);
        updateProperty(PROPERTY_SLEEPY, String.valueOf(sleepy));
        updateProperty(PROPERTY_IS_THREAD_SLEEPY_END_DEVICE,
                String.valueOf(Boolean.TRUE.equals(props.isThreadSleepyEndDevice)));
        updateProperty(PROPERTY_IS_INTERMITTENTLY_CONNECTED,
                String.valueOf(Boolean.TRUE.equals(props.isIntermittentlyConnected)));
        updateProperty(PROPERTY_IS_BATTERY_POWERED, String.valueOf(Boolean.TRUE.equals(props.isBatteryPowered)));
    }

    /**
     * Defensive fallback used by {@code IcdManagementConverter} when the bridge does
     * not forward {@link PhysicalDeviceProperties} (e.g., a stale matter-server build):
     * presence of the IcdManagement cluster implies the device is intermittently connected.
     */
    public void setSleepyFromIcd(boolean value) {
        if (value && !sleepy) {
            sleepy = true;
            updateProperty(PROPERTY_SLEEPY, "true");
            logger.debug("Node {} classified as sleepy via IcdManagement cluster", nodeId);
        }
    }

    /**
     * Returns true when this node should be treated as Intermittently Connected.
     * Falls back to the persisted Thing property to cover the window before
     * {@link #applyPhysicalProperties(PhysicalDeviceProperties)} has fired after a binding restart.
     */
    public boolean isSleepy() {
        if (sleepy) {
            return true;
        }
        return "true".equalsIgnoreCase(getThing().getProperties().get(PROPERTY_SLEEPY));
    }

    /**
     * Whether openHAB is registered to receive check-ins from this sleepy device. matter.js then reports a missed
     * check-in, so a dropped connection while the device sleeps does not mean it is gone.
     */
    public boolean receivesCheckIns() {
        return receivesCheckIns;
    }

    public void updateIcdState(IcdState state) {
        receivesCheckIns = state.litSupported && state.registered;
        IcdManagementConverter converter = icdConverter();
        if (converter != null) {
            converter.updateIcdState(state);
        }
    }

    /**
     * Asks a sleepy device that supports long idle times to stay awake
     *
     * @return a future that completes with the time in milliseconds the device promised to stay awake
     */
    public CompletableFuture<Long> icdStayActive(long durationMilliseconds) {
        MatterControllerClient client = getClient();
        if (client == null) {
            return CompletableFuture.failedFuture(new IllegalStateException("Controller not connected"));
        }
        return client.icdStayActive(getNodeId(), durationMilliseconds);
    }

    private @Nullable IcdManagementConverter icdConverter() {
        DeviceType deviceType = devices.get(0);
        if (deviceType != null && deviceType.getClusterConverters()
                .get(IcdManagementCluster.CLUSTER_ID) instanceof IcdManagementConverter converter) {
            return converter;
        }
        return null;
    }

    private void refreshIcdState() {
        MatterControllerClient client = getClient();
        if (client != null && icdConverter() != null) {
            client.icdState(getNodeId()).whenComplete((state, e) -> {
                if (e != null) {
                    logger.debug("Could not get the check-in state of node {}", getNodeId(), e);
                } else {
                    updateIcdState(state);
                }
            });
        }
    }

    public int getOfflineGraceSeconds() {
        return isSleepy() ? OFFLINE_GRACE_SLEEPY_SECONDS : OFFLINE_GRACE_DEFAULT_SECONDS;
    }

    /**
     * After the first full enumeration, sleepy devices receive attribute updates via
     * matter.js subscriptions; re-enumerating on every reconnect wastes radio time
     * and stalls real traffic. Non-sleepy devices retain today's behavior.
     */
    public boolean shouldRefreshOnReconnect() {
        return !isSleepy();
    }

    @Override
    public Bridge getThing() {
        return (Bridge) super.getThing();
    }

    @Override
    protected ThingBuilder editThing() {
        return BridgeBuilder.create(getDynamicThingTypeUID(), getThing().getUID()).withBridge(getThing().getBridgeUID())
                .withChannels(getThing().getChannels()).withConfiguration(getThing().getConfiguration())
                .withLabel(getThing().getLabel()).withLocation(getThing().getLocation())
                .withProperties(getThing().getProperties());
    }

    @Override
    public Collection<Class<? extends ThingHandlerService>> getServices() {
        return Set.of(MatterNodeActions.class);
    }

    /**
     * Returns the cached Time Synchronization cluster of the root endpoint, or {@code null} when the node does not
     * expose the cluster or its data has not arrived yet.
     */
    public @Nullable TimeSynchronizationCluster getTimeSynchronizationCluster() {
        return timeSynchronizationCluster;
    }

    /**
     * Returns the configured openHAB time zone for actions that translate local time for a Matter node.
     */
    public ZoneId getTimeZone() {
        return timeZoneProvider.getTimeZone();
    }

    /**
     * Returns the translation service used by handler actions. Core thing handler registration can create an action
     * directly when no DS service instance is available, so the action cannot rely on constructor injection.
     */
    public TranslationService getTranslationService() {
        return translationService;
    }

    @Override
    protected synchronized void updateRootProperties(Endpoint root) {
        super.updateRootProperties(root);
        // A refresh of a bridged endpoint also arrives as the root of a NodeData message.
        if (!Integer.valueOf(0).equals(root.number)) {
            return;
        }
        timeSynchronizationCluster = root.clusters
                .get(TimeSynchronizationCluster.CLUSTER_NAME) instanceof TimeSynchronizationCluster cluster ? cluster
                        : null;
        if (!timeSyncServiceRegistered && timeSynchronizationCluster != null) {
            registerTimeSyncActions();
        }
    }

    private void registerTimeSyncActions() {
        // The action has a no-argument constructor, so BaseThingHandlerFactory can instantiate it directly and
        // registration does not depend on a transient prototype DS component. A second call is only attempted if
        // registration throws, before the service has been marked as registered.
        try {
            registerService(MatterTimeSyncActions.class);
            timeSyncServiceRegistered = true;
        } catch (RuntimeException e) {
            logger.debug("Could not register time synchronization actions for node {}", nodeId, e);
        }
    }

    @Override
    protected boolean shouldAddEndpoint(Endpoint endpoint) {
        if (endpoint.clusters.containsKey(BridgedDeviceBasicInformationCluster.CLUSTER_NAME)) {
            updateBridgeEndpoint(endpoint);
            return false;
        }
        return true;
    }

    @Override
    public void handleRemoval() {
        ControllerHandler bridge = controllerHandler();
        if (bridge != null) {
            bridge.removeNode(nodeId);
        }
        super.handleRemoval();
    }

    @Override
    public void childHandlerInitialized(ThingHandler childHandler, Thing childThing) {
        logger.debug("childHandlerInitialized ready {}", childHandler);
        if (childHandler instanceof EndpointHandler handler) {
            bridgedEndpoints.put(handler.getEndpointId(), handler);
            // if the node is already online, update the endpoint, otherwise wait for the node to come online which will
            // update it.
            if (getThing().getStatus() == ThingStatus.ONLINE) {
                ControllerHandler ch = controllerHandler();
                if (ch != null) {
                    ch.updateEndpoint(getNodeId(), handler.getEndpointId());
                }
            }
        }
    }

    @Override
    public void childHandlerDisposed(ThingHandler childHandler, Thing childThing) {
        if (childHandler instanceof EndpointHandler handler) {
            bridgedEndpoints.entrySet().removeIf(entry -> entry.getValue().equals(handler));
        }
    }

    @Override
    public void onEvent(AttributeChangedMessage message) {
        EndpointHandler endpointHandler = bridgedEndpoints.get(message.path.endpointId);
        if (endpointHandler != null) {
            endpointHandler.onEvent(message);
        } else {
            super.onEvent(message);
            if (message.path.clusterId == OtaSoftwareUpdateRequestorCluster.CLUSTER_ID) {
                updateOTAStatus(false);
            }
        }
    }

    @Override
    public void onEvent(EventTriggeredMessage message) {
        EndpointHandler endpointHandler = bridgedEndpoints.get(message.path.endpointId);
        if (endpointHandler != null) {
            endpointHandler.onEvent(message);
        } else {
            super.onEvent(message);
        }
    }

    @Override
    protected synchronized void updateBaseEndpoint(Endpoint endpoint) {
        if (getThing().getStatus() != ThingStatus.ONLINE) {
            logger.debug("Setting Online {}", getNodeId());
            updateStatus(ThingStatus.ONLINE);
        }
        super.updateBaseEndpoint(endpoint);
        updateOTAStatus(false);
    }

    @Override
    protected void handleOtaUpdateAvailable(OtaUpdateAvailableMessage message) {
        logger.debug("OtaUpdateAvailableMessage onEvent: node {} is {}", message.nodeId, message);
        handleOtaUpdateAvailable(true);
    }

    @Override
    public void updateFirmware(Firmware firmware, ProgressCallback progressCallback) {
        MatterControllerClient client = getClient();
        if (client != null) {
            try {
                // Start the firmware update, we will be called back when this starts and set the thing status to
                // firmware updating
                client.otaStartUpdate(getNodeId()).get(30, TimeUnit.SECONDS);
                progressCallback.defineSequence(ProgressStep.DOWNLOADING, ProgressStep.UPDATING);
                this.progressCallback = progressCallback;
                lastHandledOtaState = UpdateStateEnum.UNKNOWN;
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                logger.debug("Failed to start firmware update for device {}", getNodeId(), e);
                progressCallback.failed(MatterBindingConstants.OTA_FIRMWARE_UPDATE_FAILED, e.getLocalizedMessage());
            } catch (ExecutionException | TimeoutException e) {
                logger.debug("Failed to start firmware update for device {}", getNodeId(), e);
                progressCallback.failed(MatterBindingConstants.OTA_FIRMWARE_UPDATE_FAILED, e.getLocalizedMessage());
            }
        } else {
            progressCallback.failed(MatterBindingConstants.OTA_FIRMWARE_UPDATE_FAILED);
        }
    }

    /**
     * Cancels a previous started firmware update.
     */
    @Override
    public void cancel() {
        // Taken before cancelling, as matter.js reports a cancelled update as failed
        ProgressCallback progressCallback = this.progressCallback;
        this.progressCallback = null;
        try {
            cancelOTAUpdate().get(30, TimeUnit.SECONDS);
            if (progressCallback != null) {
                progressCallback.canceled();
            }
            lastHandledOtaState = UpdateStateEnum.UNKNOWN;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            this.progressCallback = progressCallback;
            logger.debug("Failed to cancel firmware update for device {}", getNodeId(), e);
        } catch (ExecutionException | TimeoutException e) {
            this.progressCallback = progressCallback;
            logger.debug("Failed to cancel firmware update for device {}", getNodeId(), e);
        }
    }

    /**
     * Handles the progress matter.js reports for a firmware update it provides. The device reports its own progress
     * through its OTA attributes as well, but not when the transfer fails.
     */
    public void handleOtaUpdateStatus(OtaUpdateStatusMessage.Status status) {
        switch (status) {
            case APPLYING:
                handleOtaStateTransition(UpdateStateEnum.APPLYING);
                break;
            case FAILED:
                ProgressCallback progressCallback = this.progressCallback;
                this.progressCallback = null;
                lastHandledOtaState = UpdateStateEnum.UNKNOWN;
                if (progressCallback != null) {
                    progressCallback.failed(MatterBindingConstants.OTA_FIRMWARE_UPDATE_FAILED);
                }
                ThingStatusInfo statusInfo = getThing().getStatusInfo();
                if (statusInfo.getStatus() == ThingStatus.ONLINE
                        && statusInfo.getStatusDetail() == ThingStatusDetail.FIRMWARE_UPDATING) {
                    updateStatus(ThingStatus.ONLINE);
                }
                break;
        }
    }

    /**
     * Returns true, if this firmware update handler is in a state in which the firmware update can be executed,
     * otherwise false (e.g. the thing is {@link ThingStatus#OFFLINE} or its status detail is already
     * {@link ThingStatusDetail#FIRMWARE_UPDATING}.)
     *
     * @return true, if this firmware update handler is in a state in which the firmware update can be executed,
     *         otherwise false
     */
    @Override
    public boolean isUpdateExecutable() {
        return getThing().getStatus() == ThingStatus.ONLINE
                && getThing().getStatusInfo().getStatusDetail() != ThingStatusDetail.FIRMWARE_UPDATING;
    }

    public void updateNode(Node node) {
        updateRootProperties(node.rootEndpoint);
        updateBaseEndpoint(node.rootEndpoint);
        checkForOTAUpdate();
        refreshIcdState();
    }

    public boolean hasBridgedEndpoints() {
        return !bridgedEndpoints.isEmpty();
    }

    private void updateBridgeEndpoint(Endpoint endpoint) {
        EndpointHandler handler = bridgedEndpoints.get(endpoint.number);
        if (handler != null) {
            updateBridgeEndpointMap(endpoint, handler);
            handler.updateBaseEndpoint(endpoint);
        } else {
            discoverChildBridge(endpoint);
        }
    }

    private void updateBridgeEndpointMap(Endpoint endpoint, final EndpointHandler handler) {
        bridgedEndpoints.put(endpoint.number, handler);
        endpoint.children.forEach(e -> updateBridgeEndpointMap(e, handler));
    }

    private void discoverChildBridge(Endpoint endpoint) {
        logger.debug("discoverChildBridge {}", endpoint.number);
        ControllerHandler controller = controllerHandler();
        if (controller != null) {
            MatterDiscoveryService discoveryService = controller.getDiscoveryService();
            if (discoveryService != null) {
                ThingUID bridgeUID = getThing().getUID();
                ThingUID thingUID = new ThingUID(THING_TYPE_ENDPOINT, bridgeUID, endpoint.number.toString());
                discoveryService.discoverBridgeEndpoint(thingUID, bridgeUID, endpoint);
            }
        }
    }

    /**
     * Check for OTA updates for the node
     * 
     * @return a future that completes with the update information, or null if no update is available
     * @throws JsonParseException when completing the future if the update info cannot be deserialized
     * @throws MatterRequestException if the request fails
     */
    public CompletableFuture<@Nullable OtaUpdateInfo> checkForOTAUpdate() {
        MatterControllerClient client = getClient();
        if (client == null) {
            return CompletableFuture.completedFuture(null);
        }
        // A node refresh and the firmware registry often ask at the same moment, so share a query already running
        synchronized (otaQueryLock) {
            CompletableFuture<@Nullable OtaUpdateInfo> running = otaQuery;
            if (running != null && !running.isDone()) {
                return running;
            }
            CompletableFuture<@Nullable OtaUpdateInfo> query = client.otaQueryForUpdates(getNodeId(), true)
                    .whenComplete((updateInfo, e) -> {
                        if (e != null) {
                            logger.debug("Failed to check for firmware update for device {}", getNodeId(), e);
                        } else {
                            ControllerHandler controller = controllerHandler();
                            if (controller != null) {
                                controller.updateFirmwareInfo(getThing().getUID(), updateInfo);
                            }
                            handleOtaUpdateAvailable(updateInfo != null);
                        }
                    });
            otaQuery = query;
            return query;
        }
    }

    /**
     * Cancel the OTA update for the node
     * 
     * @return a future that completes when the update is cancelled
     * @throws MatterRequestException if the request fails
     */
    public CompletableFuture<Void> cancelOTAUpdate() {
        MatterControllerClient client = getClient();
        if (client != null) {
            return client.otaCancelUpdate(getNodeId()).whenComplete((result, e) -> {
                if (e != null) {
                    logger.debug("Failed to cancel firmware update for device {}", getNodeId(), e);
                } else {
                    updateOTAStatus(true);
                }
            });
        }
        return CompletableFuture.completedFuture(null);
    }

    private void updateOTAStatus(boolean canceled) {
        DeviceType deviceType = devices.get(0);
        if (deviceType != null && deviceType.getClusterConverters().get(
                OtaSoftwareUpdateRequestorCluster.CLUSTER_ID) instanceof OtaSoftwareUpdateRequestorConverter converter) {
            if (canceled) {
                converter.resetUpdateState();
                ProgressCallback progressCallback = this.progressCallback;
                if (progressCallback != null) {
                    progressCallback.canceled();
                }
                this.progressCallback = null;
                lastHandledOtaState = UpdateStateEnum.UNKNOWN;
                return;
            }
            handleOtaUpdateAvailable(converter.isUpdateAvailable());
            handleOtaStateTransition(converter.getLastUpdateState());
            handleOtaUpdateStateProgress(converter.getLastUpdateStateProgress(), converter.getLastUpdateState());
        }
    }

    private void handleOtaUpdateAvailable(Boolean updateAvailable) {
        logger.debug("Update Available: {} for node {}", updateAvailable, getNodeId());

        // Update the OTA converter channel
        DeviceType deviceType = devices.get(0);
        if (deviceType != null && deviceType.getClusterConverters().get(
                OtaSoftwareUpdateRequestorCluster.CLUSTER_ID) instanceof OtaSoftwareUpdateRequestorConverter converter) {
            converter.setUpdateAvailable(updateAvailable);
        }

        if (getThing().getStatus() == ThingStatus.ONLINE) {
            updateStatus(ThingStatus.ONLINE,
                    updateAvailable
                            ? translationService.getTranslation(
                                    MatterBindingConstants.THING_STATUS_DETAIL_FIRMWARE_UPDATE_AVAILABLE)
                            : null);
        }
    }

    private void handleOtaStateTransition(UpdateStateEnum stateTransition) {
        logger.debug("OTA State Transition: {} for node {}", stateTransition, getNodeId());
        ThingStatus status = getThing().getStatus();
        ProgressCallback progressCallback = this.progressCallback;
        switch (stateTransition) {
            case UNKNOWN:
            case IDLE:
                // we are idle, so the update is complete if we were updating
                if (progressCallback != null) {
                    progressCallback.success();
                    this.progressCallback = null;
                }
                lastHandledOtaState = stateTransition;
                break;
            case QUERYING:
            case DELAYED_ON_QUERY:
                break;
            case DOWNLOADING:
                updateStatus(status, ThingStatusDetail.FIRMWARE_UPDATING, translationService
                        .getTranslation(MatterBindingConstants.THING_STATUS_DETAIL_FIRMWARE_DOWNLOADING));
                if (progressCallback != null && lastHandledOtaState != UpdateStateEnum.DOWNLOADING) {
                    lastHandledOtaState = UpdateStateEnum.DOWNLOADING;
                    // DOWNLOADING
                    progressCallback.next();
                }
                break;
            case APPLYING:
                // we are applying, go offline as the device will reboot if it succeeds or rolls back, and come back
                // online when it is done
                updateStatus(ThingStatusDetail.FIRMWARE_UPDATING, translationService
                        .getTranslation(MatterBindingConstants.THING_STATUS_DETAIL_FIRMWARE_APPLYING));
                if (progressCallback != null && lastHandledOtaState != UpdateStateEnum.APPLYING) {
                    lastHandledOtaState = UpdateStateEnum.APPLYING;
                    // UPDATING
                    progressCallback.update(100);
                    progressCallback.next();
                }
                break;
            case DELAYED_ON_APPLY:
                updateStatus(status, ThingStatusDetail.FIRMWARE_UPDATING, translationService
                        .getTranslation(MatterBindingConstants.THING_STATUS_DETAIL_FIRMWARE_DELAYED_ON_APPLY));
                break;
            case ROLLING_BACK:
                updateStatus(status, ThingStatusDetail.FIRMWARE_UPDATING, translationService
                        .getTranslation(MatterBindingConstants.THING_STATUS_DETAIL_FIRMWARE_ROLLING_BACK));
                if (progressCallback != null) {
                    progressCallback.failed(MatterBindingConstants.OTA_FIRMWARE_UPDATE_FAILED_ROLLING_BACK);
                }
                break;
            case DELAYED_ON_USER_CONSENT:
                updateStatus(status, ThingStatusDetail.FIRMWARE_UPDATING, translationService
                        .getTranslation(MatterBindingConstants.THING_STATUS_DETAIL_FIRMWARE_DELAYED_ON_USER_CONSENT));
                if (progressCallback != null) {
                    progressCallback.failed(MatterBindingConstants.OTA_FIRMWARE_UPDATE_FAILED_DELAYED_ON_USER_CONSENT);
                }
                break;
        }
    }

    private void handleOtaUpdateStateProgress(int progress, UpdateStateEnum stateTransition) {
        logger.debug("OTA Update State Progress: {} for node {}", progress, getNodeId());
        ThingStatus status = getThing().getStatus();
        ProgressCallback progressCallback = this.progressCallback;
        switch (stateTransition) {
            case DOWNLOADING:
                updateStatus(status, ThingStatusDetail.FIRMWARE_UPDATING, translationService.getTranslation(
                        MatterBindingConstants.THING_STATUS_DETAIL_FIRMWARE_DOWNLOADING_WITH_PROGRESS, progress));
                if (progressCallback != null) {
                    progressCallback.update(progress);
                }
                break;
            case APPLYING:
                updateStatus(status, ThingStatusDetail.FIRMWARE_UPDATING, translationService
                        .getTranslation(MatterBindingConstants.THING_STATUS_DETAIL_FIRMWARE_APPLYING));
                break;
            default:
                break;
        }
    }
}
