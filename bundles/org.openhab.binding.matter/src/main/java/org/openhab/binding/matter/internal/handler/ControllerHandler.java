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
package org.openhab.binding.matter.internal.handler;

import static org.openhab.binding.matter.internal.MatterBindingConstants.*;

import java.io.File;
import java.math.BigInteger;
import java.time.Clock;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.openhab.binding.matter.internal.MatterFirmwareProvider;
import org.openhab.binding.matter.internal.actions.MatterControllerActions;
import org.openhab.binding.matter.internal.client.MatterClientListener;
import org.openhab.binding.matter.internal.client.MatterRequestException;
import org.openhab.binding.matter.internal.client.MatterWebsocketService;
import org.openhab.binding.matter.internal.client.dto.Node;
import org.openhab.binding.matter.internal.client.dto.ws.AttributeChangedMessage;
import org.openhab.binding.matter.internal.client.dto.ws.BridgeEventMessage;
import org.openhab.binding.matter.internal.client.dto.ws.EventTriggeredMessage;
import org.openhab.binding.matter.internal.client.dto.ws.IcdStateMessage;
import org.openhab.binding.matter.internal.client.dto.ws.IcdStateMessage.IcdEvent;
import org.openhab.binding.matter.internal.client.dto.ws.NodeDataMessage;
import org.openhab.binding.matter.internal.client.dto.ws.NodeState;
import org.openhab.binding.matter.internal.client.dto.ws.NodeStateMessage;
import org.openhab.binding.matter.internal.client.dto.ws.OtaUpdateAvailableMessage;
import org.openhab.binding.matter.internal.client.dto.ws.OtaUpdateInfo;
import org.openhab.binding.matter.internal.client.dto.ws.OtaUpdateStatusMessage;
import org.openhab.binding.matter.internal.client.dto.ws.PhysicalDeviceProperties;
import org.openhab.binding.matter.internal.config.ControllerConfiguration;
import org.openhab.binding.matter.internal.controller.MatterControllerClient;
import org.openhab.binding.matter.internal.controller.TimeSynchronizer;
import org.openhab.binding.matter.internal.discovery.MatterDiscoveryHandler;
import org.openhab.binding.matter.internal.discovery.MatterDiscoveryService;
import org.openhab.binding.matter.internal.util.TranslationService;
import org.openhab.core.OpenHAB;
import org.openhab.core.i18n.LocaleProvider;
import org.openhab.core.i18n.TimeZoneProvider;
import org.openhab.core.i18n.TranslationProvider;
import org.openhab.core.thing.Bridge;
import org.openhab.core.thing.ChannelUID;
import org.openhab.core.thing.Thing;
import org.openhab.core.thing.ThingStatus;
import org.openhab.core.thing.ThingStatusDetail;
import org.openhab.core.thing.ThingUID;
import org.openhab.core.thing.binding.BaseBridgeHandler;
import org.openhab.core.thing.binding.ThingHandler;
import org.openhab.core.thing.binding.ThingHandlerService;
import org.openhab.core.thing.util.ThingHandlerHelper;
import org.openhab.core.types.Command;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The {@link ControllerHandler} is responsible for handling commands, which are
 * sent to one of the channels.
 * 
 * A Controller is a Matter client that is used to discover and link devices to
 * the Matter network, as well as to send commands to devices and receive events
 * from them.
 *
 * @author Dan Cunningham - Initial contribution
 */
@NonNullByDefault
public class ControllerHandler extends BaseBridgeHandler implements MatterDiscoveryHandler {

    private final Logger logger = LoggerFactory.getLogger(ControllerHandler.class);
    private static final int CONNECTION_TIMEOUT_MS = 300000; // 5 minutes to allow for slow devices to connect (like
                                                             // thread powered devices)
    private static final int DATA_REQUEST_TIMEOUT_MS = 300000;
    private final MatterWebsocketService websocketService;
    // Set of nodes we are waiting to connect to, a new one for each client so that a late answer to an old client
    // cannot touch the requests of the current one
    private volatile Set<BigInteger> outstandingNodeRequests = Collections.synchronizedSet(new HashSet<>());
    // Nodes with an existing requestAllNodeData call
    private final Map<BigInteger, ScheduledFuture<?>> pendingDataRequests = Collections
            .synchronizedMap(new HashMap<>());
    // Per-node grace-period timers that flip the Thing OFFLINE after a Reconnecting/Disconnected event,
    // unless cancelled by a subsequent Connected event. Lets sleepy devices ride out normal heartbeat
    // timeouts (~30-240s for ICDs) without flapping the Thing.
    private final Map<BigInteger, ScheduledFuture<?>> offlineTimers = Collections.synchronizedMap(new HashMap<>());
    // PhysicalDeviceProperties arriving on Connected events before the NodeHandler is linked;
    // drained in childHandlerInitialized.
    private final Map<BigInteger, PhysicalDeviceProperties> pendingPhysicalProperties = Collections
            .synchronizedMap(new HashMap<>());
    // Nodes whose full attribute set has already been read once. Used to skip requestAllNodeData
    // on reconnect for sleepy devices; cleared on WebSocket reconnect since the bridge may have been restarted.
    private final Set<BigInteger> enumeratedNodes = Collections.synchronizedSet(new HashSet<>());
    // Last connection problem matter.js reported per node, shown in the Thing status
    private final Map<BigInteger, NodeState> connectionStates = new ConcurrentHashMap<>();
    // Set of nodes we need to try reconnecting to
    private Set<BigInteger> disconnectedNodes = Collections.synchronizedSet(new HashSet<>());
    // Nodes that we have linked to a handler
    private Map<BigInteger, NodeHandler> linkedNodes = Collections.synchronizedMap(new HashMap<>());
    private @Nullable MatterDiscoveryService discoveryService;
    private @Nullable ScheduledFuture<?> reconnectFuture;
    private volatile MatterControllerClient client = new MatterControllerClient();
    // The listener on the current client, null while disposed
    private volatile @Nullable ClientListener clientListener;
    private boolean ready = false;
    private final TranslationService translationService;
    private final MatterFirmwareProvider firmwareProvider;
    private final TimeZoneProvider timeZoneProvider;
    private volatile TimeSynchronizer timeSynchronizer;

    public ControllerHandler(Bridge bridge, MatterWebsocketService websocketService,
            TranslationService translationService, MatterFirmwareProvider firmwareProvider,
            TimeZoneProvider timeZoneProvider) {
        super(bridge);
        this.websocketService = websocketService;
        this.translationService = translationService;
        this.firmwareProvider = firmwareProvider;
        this.timeZoneProvider = timeZoneProvider;
        this.timeSynchronizer = new TimeSynchronizer(client, timeZoneProvider, Clock.systemUTC());
    }

    @Override
    public Collection<Class<? extends ThingHandlerService>> getServices() {
        return Set.of(MatterDiscoveryService.class, MatterControllerActions.class);
    }

    @Override
    public void initialize() {
        logger.debug("initialize");
        // A connection closed by dispose() reports that only later, so it must not share a client with the new one
        MatterControllerClient newClient = new MatterControllerClient();
        ClientListener listener = new ClientListener(newClient);
        client = newClient;
        timeSynchronizer = new TimeSynchronizer(newClient, timeZoneProvider, Clock.systemUTC());
        clientListener = listener;
        newClient.addListener(listener);
        updateStatus(ThingStatus.UNKNOWN);
        // A settings change does not initialize the nodes again
        for (Thing thing : getThing().getThings()) {
            if (thing.getHandler() instanceof NodeHandler handler && ThingHandlerHelper.isHandlerInitialized(thing)) {
                linkedNodes.put(handler.getNodeId(), handler);
                handler.setEndpointStatus(ThingStatus.UNKNOWN, ThingStatusDetail.NONE,
                        translationService.getTranslation(THING_STATUS_DETAIL_CONTROLLER_WAITING_FOR_DATA));
            }
        }
        connect();
    }

    @Override
    public void dispose() {
        logger.debug("dispose");
        ready = false;
        ClientListener listener = clientListener;
        clientListener = null;
        if (listener != null) {
            listener.source.removeListener(listener);
        }
        cancelReconnect();
        timeSynchronizer.stop();
        outstandingNodeRequests = Collections.synchronizedSet(new HashSet<>());
        synchronized (pendingDataRequests) {
            pendingDataRequests.values().forEach(t -> t.cancel(false));
            pendingDataRequests.clear();
        }
        synchronized (offlineTimers) {
            offlineTimers.values().forEach(t -> t.cancel(false));
            offlineTimers.clear();
        }
        pendingPhysicalProperties.clear();
        connectionStates.clear();
        enumeratedNodes.clear();
        disconnectedNodes.clear();
        linkedNodes.clear();
        client.disconnect();
    }

    @Override
    public void handleCommand(ChannelUID channelUID, Command command) {
    }

    @Override
    public void childHandlerInitialized(ThingHandler childHandler, Thing childThing) {
        super.childHandlerInitialized(childHandler, childThing);
        logger.debug("childHandlerInitialized ready {} {}", ready, childHandler);
        if (childHandler instanceof NodeHandler handler) {
            BigInteger nodeId = handler.getNodeId();
            linkedNodes.put(nodeId, handler);
            // A freshly linked handler has no node data yet. Drop any "already enumerated" marker so the full data is
            // actually (re)requested for it. Otherwise the reconnect handling skips the request for sleepy nodes
            // that were enumerated before their Thing existed (e.g. discovered via a scan), leaving the Thing online
            // but without any channels.
            enumeratedNodes.remove(nodeId);
            PhysicalDeviceProperties pending = pendingPhysicalProperties.remove(nodeId);
            if (pending != null) {
                handler.applyPhysicalProperties(pending);
            }
            updateNode(nodeId);
        }
    }

    @Override
    public void childHandlerDisposed(ThingHandler childHandler, Thing childThing) {
        super.childHandlerDisposed(childHandler, childThing);
        logger.debug("childHandlerDisposed {}", childHandler);
        if (childHandler instanceof NodeHandler handler) {
            // The node may already be linked while the controller is still connecting
            removeNode(handler.getNodeId());
            if (!ready) {
                return;
            }
            try {
                client.disconnectNode(handler.getNodeId()).get();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                logger.debug("Could not disconnect node {}", handler.getNodeId(), e);
            } catch (ExecutionException e) {
                logger.debug("Could not disconnect node {}", handler.getNodeId(), e);
            }

        }
    }

    @Override
    public void setDiscoveryService(@Nullable MatterDiscoveryService service) {
        logger.debug("setDiscoveryService");
        this.discoveryService = service;
    }

    public @Nullable MatterDiscoveryService getDiscoveryService() {
        return discoveryService;
    }

    @Override
    public CompletableFuture<Void> startScan(@Nullable String code) {
        if (code != null) {
            return pairDevice(code).thenAccept(warnings -> {
            });
        }
        if (!client.isConnected()) {
            logger.debug("not connected");
            return CompletableFuture.completedFuture(null);
        }
        // If no code, just sync unknown nodes
        return syncUnknownNodes();
    }

    /**
     * Pairs a device and adds it to the inbox
     *
     * @param code a manual pairing code or a Matter QR code
     * @return a future that completes with the warnings about the device's certificates that did not stop pairing
     */
    public CompletableFuture<List<String>> pairDevice(String code) {
        if (!client.isConnected()) {
            return CompletableFuture
                    .failedFuture(new MatterRequestException("The controller is not connected", null, false));
        }
        return client.pairNode(code).thenCompose(result -> updateNode(result.nodeId).thenApply(v -> result.warnings));
    }

    @Override
    public LocaleProvider getLocaleProvider() {
        return translationService.getLocaleProvider();
    }

    @Override
    public TranslationProvider getTranslationProvider() {
        return translationService.getTranslationProvider();
    }

    void onEvent(NodeStateMessage message) {
        logger.debug("Node onEvent: node {} is {}", message.nodeId, message.state);
        switch (message.state) {
            case CONNECTED:
                connectionStates.remove(message.nodeId);
                cancelOfflineTimer(message.nodeId);
                PhysicalDeviceProperties props = message.physicalProperties;
                if (props != null) {
                    handlePhysicalProperties(message.nodeId, props);
                }
                // Skip the expensive requestAllNodeData re-enumeration for sleepy/ICD nodes that have
                // already been fully enumerated once in this session. Subsequent attribute changes arrive via
                // matter.js subscriptions, so re-reading every cluster on every reconnect wastes radio time
                // and is what drove the 2-3 minute offline/online flap on Thread door locks.
                NodeHandler nodeHandler = linkedNodes.get(message.nodeId);
                boolean skip = enumeratedNodes.contains(message.nodeId) && nodeHandler != null
                        && !nodeHandler.shouldRefreshOnReconnect();
                if (skip) {
                    logger.debug("Skipping requestAllNodeData for {} (already enumerated, sleepy)", message.nodeId);
                    updateEndpointStatuses(message.nodeId, ThingStatus.ONLINE, ThingStatusDetail.NONE, null);
                } else {
                    updateEndpointStatuses(message.nodeId, ThingStatus.UNKNOWN, ThingStatusDetail.NONE,
                            translationService.getTranslation(THING_STATUS_DETAIL_CONTROLLER_WAITING_FOR_DATA));
                    requestAllNodeData(message.nodeId);
                }
                timeSynchronizer.nodeConnected(message.nodeId);
                break;
            case STRUCTURECHANGED:
                // A structure change means the node's endpoints/clusters changed, so the channels must be rebuilt
                // from fresh data. Drop the "already enumerated" marker first: otherwise the data request that the
                // reconnect's Connected event triggers is skipped for sleepy nodes,
                // leaving the Thing online but with stale channels. Same marker handling as removeNode/dispose.
                enumeratedNodes.remove(message.nodeId);
                updateNode(message.nodeId);
                break;
            case DECOMMISSIONED:
                cancelOfflineTimer(message.nodeId);
                updateEndpointStatuses(message.nodeId, ThingStatus.OFFLINE, ThingStatusDetail.GONE,
                        translationService.getTranslation(THING_STATUS_DETAIL_NODE_DECOMMISSIONED));
                removeNode(message.nodeId);
                break;
            case DISCONNECTED:
                if (linkedNodes.containsKey(message.nodeId)) {
                    disconnectedNodes.add(message.nodeId);
                }
                // fall through
            case RECONNECTING:
            case WAITINGFORDEVICEDISCOVERY:
                connectionStates.put(message.nodeId, message.state);
                scheduleOffline(message.nodeId, message.state);
                clearPendingDataRequest(message.nodeId);
                timeSynchronizer.nodeDisconnected(message.nodeId);
                break;
            default:
        }
    }

    void onEvent(AttributeChangedMessage message) {
        NodeHandler handler = linkedNodes.get(message.path.nodeId);
        if (handler == null) {
            logger.debug("No handler found for node {}", message.path.nodeId);
            return;
        }
        handler.onEvent(message);
    }

    void onEvent(EventTriggeredMessage message) {
        NodeHandler handler = linkedNodes.get(message.path.nodeId);
        if (handler == null) {
            logger.debug("No handler found for node {}", message.path.nodeId);
            return;
        }
        handler.onEvent(message);
        timeSynchronizer.onEvent(message);
    }

    void onEvent(NodeDataMessage message) {
        logger.debug("NodeDataMessage onEvent: node {} is {}", message.node.id, message.node);
        clearPendingDataRequest(message.node.id);
        enumeratedNodes.add(message.node.id);
        updateNode(message.node);
    }

    void onEvent(OtaUpdateAvailableMessage message) {
        logger.debug("OtaUpdateAvailableMessage onEvent: node {} is {}", message.nodeId, message);
        NodeHandler handler = linkedNodes.get(message.nodeId);
        if (handler != null) {
            firmwareProvider.updateFirmwareInfo(handler.getThing().getUID(), message);
            handler.handleOtaUpdateAvailable(message);
        }
    }

    public void updateFirmwareInfo(ThingUID thingUID, @Nullable OtaUpdateInfo updateInfo) {
        firmwareProvider.updateFirmwareInfo(thingUID, updateInfo);
    }

    void onEvent(OtaUpdateStatusMessage message) {
        logger.debug("OtaUpdateStatusMessage onEvent: node {} is {}", message.nodeId, message.status);
        NodeHandler handler = linkedNodes.get(message.nodeId);
        if (handler != null) {
            handler.handleOtaUpdateStatus(message.status);
        }
    }

    void onEvent(IcdStateMessage message) {
        logger.debug("IcdStateMessage onEvent: node {} {} registered {}", message.nodeId, message.event,
                message.registered);
        NodeHandler handler = linkedNodes.get(message.nodeId);
        if (handler == null) {
            return;
        }
        handler.updateIcdState(message);
        if (message.event == IcdEvent.CHECKED_IN) {
            timeSynchronizer.nodeCheckedIn(message.nodeId);
        }
        if (message.event == IcdEvent.CHECK_IN_MISSED) {
            updateEndpointStatuses(message.nodeId, ThingStatus.OFFLINE, ThingStatusDetail.COMMUNICATION_ERROR,
                    translationService.getTranslation(THING_STATUS_DETAIL_NODE_CHECK_IN_MISSED));
        } else if (message.event == IcdEvent.CHECKED_IN && handler.getThing().getStatus() == ThingStatus.OFFLINE
                && handler.getThing().getStatusInfo().getStatusDetail() == ThingStatusDetail.COMMUNICATION_ERROR) {
            updateEndpointStatuses(message.nodeId, ThingStatus.ONLINE, ThingStatusDetail.NONE, null);
        }
    }

    void onEvent(BridgeEventMessage message) {
    }

    void onReady() {
        logger.debug("websocket ready");
        ready = true;
        updateStatus(ThingStatus.ONLINE);
        cancelReconnect();
        timeSynchronizer.start(scheduler);
        linkedNodes.keySet().forEach(nodeId -> updateNode(nodeId));
    }

    public String getTranslation(String key, Object... args) {
        return translationService.getTranslation(key, args);
    }

    public MatterControllerClient getClient() {
        return client;
    }

    public Map<BigInteger, NodeHandler> getLinkedNodes() {
        return linkedNodes;
    }

    protected void removeNode(BigInteger nodeId) {
        logger.debug("removing node {}", nodeId);
        disconnectedNodes.remove(nodeId);
        outstandingNodeRequests.remove(nodeId);
        clearPendingDataRequest(nodeId);
        cancelOfflineTimer(nodeId);
        connectionStates.remove(nodeId);
        pendingPhysicalProperties.remove(nodeId);
        enumeratedNodes.remove(nodeId);
        timeSynchronizer.nodeRemoved(nodeId);
        NodeHandler handler = linkedNodes.remove(nodeId);
        if (handler != null) {
            firmwareProvider.removeFirmwareInfo(handler.getThing().getUID());
        }
    }

    /**
     * Update the node with the given id
     * If the node is not currently linked, it will be added to the discovery service
     * 
     * @param id
     * @return
     */
    protected CompletableFuture<Void> updateNode(BigInteger id) {
        logger.debug("updateNode BEGIN {}", id);

        Set<BigInteger> nodeRequests = outstandingNodeRequests;
        // If we are already waiting to get this node, return a completed future
        synchronized (this) {
            // If we are already waiting to get this node, return a completed future
            if (!ready || nodeRequests.contains(id)) {
                return CompletableFuture.completedFuture(null);
            }
            nodeRequests.add(id);
        }

        ClientListener listener = clientListener;
        return client.initializeNode(id, CONNECTION_TIMEOUT_MS).thenAccept((Void) -> {
            disconnectedNodes.remove(id);
            logger.debug("updateNode END {}", id);
        }).exceptionally(e -> {
            logger.debug("Could not update node {}", id, e);
            // A request that fails because its client was replaced says nothing about the node
            if (listener != null && !listener.isCurrent()) {
                throw new CompletionException(e);
            }
            disconnectedNodes.add(id);
            updateEndpointStatuses(id, ThingStatus.OFFLINE, ThingStatusDetail.COMMUNICATION_ERROR,
                    connectionFailureText(id, e));
            throw new CompletionException(e);
        }).whenComplete((node, e) -> nodeRequests.remove(id));
    }

    /**
     * Status text for a node that did not connect in time. matter.js keeps trying in the background, so the reason it
     * last reported is more useful than the timeout.
     */
    private String connectionFailureText(BigInteger nodeId, Throwable e) {
        NodeState state = connectionStates.get(nodeId);
        if (state != null) {
            return connectionStateText(state);
        }
        for (Throwable cause = e; cause != null; cause = cause.getCause()) {
            if (cause instanceof TimeoutException) {
                return translationService.getTranslation(THING_STATUS_DETAIL_NODE_CONNECTING);
            }
        }
        String message = e.getMessage();
        return message != null ? message : "";
    }

    private String connectionStateText(NodeState state) {
        return translationService.getTranslation(switch (state) {
            case WAITINGFORDEVICEDISCOVERY -> THING_STATUS_DETAIL_NODE_NOT_FOUND;
            case RECONNECTING -> THING_STATUS_DETAIL_NODE_RECONNECTING;
            default -> THING_STATUS_DETAIL_NODE_DISCONNECTED;
        });
    }

    protected CompletableFuture<Void> updateEndpoint(BigInteger nodeId, Integer endpointId) {
        return client.requestEndpointData(nodeId, endpointId);
    }

    /**
     * Request a full data refresh for a node, deduplicating against any in flight request for the same node.
     * requestAllData is expensive (reads every attribute of every cluster of every endpoint from the device), so
     * overlapping calls can overwhelm slow Thread meshes or constrained hardware.
     * 
     * @param nodeId
     */
    private void requestAllNodeData(BigInteger nodeId) {
        synchronized (pendingDataRequests) {
            if (pendingDataRequests.containsKey(nodeId)) {
                logger.debug("requestAllNodeData for {} already in progress, skipping", nodeId);
                return;
            }
            ScheduledFuture<?> timeout = scheduler.schedule(() -> {
                logger.debug("requestAllNodeData for {} timed out waiting for NodeData, removing request", nodeId);
                pendingDataRequests.remove(nodeId);
            }, DATA_REQUEST_TIMEOUT_MS, TimeUnit.MILLISECONDS);
            pendingDataRequests.put(nodeId, timeout);
        }
        client.requestAllNodeData(nodeId).whenComplete((v, e) -> {
            if (e != null) {
                logger.debug("requestAllNodeData for {} failed: {}", nodeId, e.getMessage());
                clearPendingDataRequest(nodeId);
            }
        });
    }

    private void clearPendingDataRequest(BigInteger nodeId) {
        ScheduledFuture<?> timeout = pendingDataRequests.remove(nodeId);
        if (timeout != null) {
            timeout.cancel(false);
        }
    }

    /**
     * Schedule the OFFLINE update for a node on a grace timer rather than firing immediately,
     * giving sleepy devices time to re-establish their CASE session. Idempotent within a
     * down-cycle: subsequent Reconnecting/WaitingForDeviceDiscovery ticks are no-ops so retransmit
     * chatter can't keep pushing the OFFLINE moment further out.
     */
    private void scheduleOffline(BigInteger nodeId, NodeState state) {
        synchronized (offlineTimers) {
            if (offlineTimers.containsKey(nodeId)) {
                return;
            }
            NodeHandler handler = linkedNodes.get(nodeId);
            // matter.js reports a missed check-in when such a device is really gone
            if (handler != null && handler.receivesCheckIns()) {
                logger.debug("Not scheduling OFFLINE for node {}, it checks in while asleep (state={})", nodeId, state);
                return;
            }
            int graceSec = handler != null ? handler.getOfflineGraceSeconds() : 60;
            logger.debug("Scheduling OFFLINE for node {} in {}s (state={})", nodeId, graceSec, state);
            ScheduledFuture<?> future = scheduler.schedule(() -> {
                offlineTimers.remove(nodeId);
                updateEndpointStatuses(nodeId, ThingStatus.OFFLINE, ThingStatusDetail.COMMUNICATION_ERROR,
                        connectionStateText(state));
            }, graceSec, TimeUnit.SECONDS);
            offlineTimers.put(nodeId, future);
        }
    }

    private void cancelOfflineTimer(BigInteger nodeId) {
        ScheduledFuture<?> f = offlineTimers.remove(nodeId);
        if (f != null) {
            f.cancel(false);
        }
    }

    private void handlePhysicalProperties(BigInteger nodeId, PhysicalDeviceProperties props) {
        NodeHandler handler = linkedNodes.get(nodeId);
        if (handler != null) {
            handler.applyPhysicalProperties(props);
        } else {
            // CONNECTED can arrive before childHandlerInitialized links the NodeHandler.
            pendingPhysicalProperties.put(nodeId, props);
        }
    }

    /**
     * Update the endpoints (devices) for a node
     *
     * @param node
     */
    private synchronized void updateNode(Node node) {
        NodeHandler handler = linkedNodes.get(node.id);
        disconnectedNodes.remove(node.id);
        if (handler != null) {
            handler.updateNode(node);
            timeSynchronizer.nodeUpdated(node);
        } else {
            discoverChildNode(node);
        }
    }

    private void connect() {
        logger.debug("connect");
        // A retry can be scheduled by a signal that arrives while the handler is disposed
        if (clientListener == null || client.isConnected()) {
            logger.debug("Disposed or already connected");
            return;
        }
        String folderName = OpenHAB.getUserDataFolder() + File.separator + "matter";
        File folder = new File(folderName);
        if (!folder.exists()) {
            folder.mkdirs();
        }
        String storagePath = folder.getAbsolutePath();
        String controllerName = "controller-" + getThing().getUID().getId();

        logger.debug("matter config: {}", storagePath);
        final ControllerConfiguration config = getConfigAs(ControllerConfiguration.class);
        client.connect(websocketService, new BigInteger(config.nodeId), controllerName, storagePath, config.bluetooth,
                config.wifiSsid, config.wifiPassword);
    }

    /**
     * Discover all unknown nodes from the controller
     * 
     * @return
     */
    private CompletableFuture<Void> syncUnknownNodes() {
        logger.debug("syncUnknownNodes starting");
        if (!ready) {
            return CompletableFuture.completedFuture(null);
        }
        return client.getCommissionedNodeIds().thenCompose(nodeIds -> {
            List<CompletableFuture<Void>> futures = new ArrayList<>();
            for (BigInteger id : nodeIds) {
                // ignore nodes that are already linked and have no bridged endpoints
                NodeHandler handler = linkedNodes.get(id);
                if (handler != null) {
                    if (!handler.hasBridgedEndpoints()) {
                        continue;
                    }
                }
                // updateNode will add the node to the discovery service, if it fails, we will add it to the discovery
                // service manually (orphaned node)
                futures.add(updateNode(id).exceptionally(e -> {
                    logger.debug("Failed to sync node {}: {}", id, e.getMessage());
                    MatterDiscoveryService discoveryService = this.discoveryService;
                    if (discoveryService != null) {
                        ThingUID bridgeUID = getThing().getUID();
                        ThingUID thingUID = new ThingUID(THING_TYPE_NODE, bridgeUID, id.toString());
                        discoveryService.discoverUnknownNodeDevice(thingUID, bridgeUID, id);
                    }
                    return Void.TYPE.cast(null); // ugly but it works
                }));
            }
            // Return a Future that completes when all updateNode futures are complete
            return futures.isEmpty() ? CompletableFuture.completedFuture(null)
                    : CompletableFuture.allOf(futures.toArray(new CompletableFuture[0]));
        }).exceptionally(e -> {
            logger.debug("Error getting commissioned nodes from controller", e);
            // Convert the exception into a failed future instead of swallowing it
            throw new CompletionException(e);
        }).whenComplete((v, e) -> logger.debug("refresh done {}", e != null ? " with error: " + e.getMessage() : ""));
    }

    private synchronized void reconnect() {
        logger.debug("reconnect!");
        cancelReconnect();
        this.reconnectFuture = scheduler.schedule(this::connect, 30, TimeUnit.SECONDS);
    }

    private synchronized void cancelReconnect() {
        ScheduledFuture<?> reconnectFuture = this.reconnectFuture;
        if (reconnectFuture != null) {
            reconnectFuture.cancel(true);
        }
        this.reconnectFuture = null;
    }

    private void updateEndpointStatuses(BigInteger nodeId, ThingStatus status, ThingStatusDetail detail,
            @Nullable String details) {
        for (Thing thing : getThing().getThings()) {
            ThingHandler handler = thing.getHandler();
            if (handler instanceof NodeHandler endpointHandler) {
                if (nodeId.equals(endpointHandler.getNodeId())) {
                    endpointHandler.setEndpointStatus(status, detail, details);
                }
            }
        }
    }

    private void setOffline(MatterControllerClient source, @Nullable String message) {
        logger.debug("setOffline {}", message);
        // The bridge may have been restarted independently while we were disconnected; the next
        // reconnect must perform a full enumeration even for sleepy nodes.
        enumeratedNodes.clear();
        timeSynchronizer.stop();
        source.disconnect();
        updateStatus(ThingStatusDetail.COMMUNICATION_ERROR, message);
        reconnect();
    }

    private void discoverChildNode(Node node) {
        logger.debug("discoverChildNode {}", node.id);

        MatterDiscoveryService discoveryService = this.discoveryService;
        if (discoveryService != null) {
            ThingUID bridgeUID = getThing().getUID();
            ThingUID thingUID = new ThingUID(THING_TYPE_NODE, bridgeUID, node.id.toString());
            discoveryService.discoverNodeDevice(thingUID, bridgeUID, node);
        }
    }

    /**
     * Passes on the events of one client while that client is the current one. A client may still be calling its
     * listeners when a settings change replaces it.
     */
    private class ClientListener implements MatterClientListener {
        private final MatterControllerClient source;

        ClientListener(MatterControllerClient source) {
            this.source = source;
        }

        private boolean isCurrent() {
            return equals(clientListener);
        }

        @Override
        public void onDisconnect(String reason) {
            if (isCurrent()) {
                logger.debug("websocket disconnected");
                setOffline(source, reason);
            }
        }

        @Override
        public void onConnect() {
            if (isCurrent()) {
                logger.debug("Websocket connected");
            }
        }

        @Override
        public void onReady() {
            if (isCurrent()) {
                ControllerHandler.this.onReady();
            }
        }

        @Override
        public void onEvent(NodeStateMessage message) {
            if (isCurrent()) {
                ControllerHandler.this.onEvent(message);
            }
        }

        @Override
        public void onEvent(AttributeChangedMessage message) {
            if (isCurrent()) {
                ControllerHandler.this.onEvent(message);
            }
        }

        @Override
        public void onEvent(EventTriggeredMessage message) {
            if (isCurrent()) {
                ControllerHandler.this.onEvent(message);
            }
        }

        @Override
        public void onEvent(BridgeEventMessage message) {
            if (isCurrent()) {
                ControllerHandler.this.onEvent(message);
            }
        }

        @Override
        public void onEvent(NodeDataMessage message) {
            if (isCurrent()) {
                ControllerHandler.this.onEvent(message);
            }
        }

        @Override
        public void onEvent(OtaUpdateAvailableMessage message) {
            if (isCurrent()) {
                ControllerHandler.this.onEvent(message);
            }
        }

        @Override
        public void onEvent(OtaUpdateStatusMessage message) {
            if (isCurrent()) {
                ControllerHandler.this.onEvent(message);
            }
        }

        @Override
        public void onEvent(IcdStateMessage message) {
            if (isCurrent()) {
                ControllerHandler.this.onEvent(message);
            }
        }
    }
}
