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
package org.openhab.binding.matter.internal.client;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.verify;

import java.math.BigInteger;
import java.net.ServerSocket;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicLong;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.eclipse.jetty.server.Server;
import org.eclipse.jetty.server.ServerConnector;
import org.eclipse.jetty.websocket.api.Callback;
import org.eclipse.jetty.websocket.api.Session;
import org.eclipse.jetty.websocket.client.WebSocketClient;
import org.eclipse.jetty.websocket.server.WebSocketUpgradeHandler;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.openhab.binding.matter.internal.client.dto.Endpoint;
import org.openhab.binding.matter.internal.client.dto.Node;
import org.openhab.binding.matter.internal.client.dto.cluster.gen.DescriptorCluster;
import org.openhab.binding.matter.internal.client.dto.cluster.gen.LevelControlCluster;
import org.openhab.binding.matter.internal.client.dto.cluster.gen.OccupancySensingCluster;
import org.openhab.binding.matter.internal.client.dto.cluster.gen.OnOffCluster;
import org.openhab.binding.matter.internal.client.dto.cluster.gen.ThreadNetworkDiagnosticsCluster.NeighborTableStruct;
import org.openhab.binding.matter.internal.client.dto.ws.AttributeChangedMessage;
import org.openhab.binding.matter.internal.client.dto.ws.EventTriggeredMessage;
import org.openhab.binding.matter.internal.client.dto.ws.Message;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

/**
 * Test class for the MatterWebsocketClient class.
 * 
 * @author Dan Cunningham - Initial contribution
 */
@NonNullByDefault
class MatterWebsocketClientTest {

    @NonNullByDefault({})
    private MatterWebsocketClient client;

    @BeforeEach
    void setUp() {
        client = new MatterWebsocketClient();
    }

    @Test
    void testQueryStringMasksPasswordForLogging() {
        Map<String, String> parameters = Map.of("nodeId", "1", "wifiSsid", "my network", "wifiPassword", "p&ss=word");

        assertEquals(Set.of("nodeId=1", "wifiSsid=my+network", "wifiPassword=p%26ss%3Dword"),
                Set.of(MatterWebsocketClient.queryString(parameters, false).split("&")));
        assertEquals(Set.of("nodeId=1", "wifiSsid=my+network", "wifiPassword=***"),
                Set.of(MatterWebsocketClient.queryString(parameters, true).split("&")));
    }

    @Test
    void testDeserializeNode() {
        String json = """
                {
                    "id": "1234567890",
                    "rootEndpoint": {
                        "number": 0,
                        "clusters": {
                            "Descriptor": {
                                "id": 29,
                                "name": "Descriptor"
                            },
                            "BasicInformation": {
                                "id": 40,
                                "name": "BasicInformation"
                            }
                        },
                        "children": [
                            {
                                "number": 1,
                                "clusters": {
                                    "Descriptor": {
                                        "id": 29,
                                        "name": "Descriptor"
                                    }
                                }
                            }
                        ]
                    }
                }
                    """;
        Node node = client.getGson().fromJson(json, Node.class);
        assertNotNull(node);
        assertEquals(new BigInteger("1234567890"), node.id);
        assertEquals(1, node.rootEndpoint.children.size());
        Endpoint endpoint = node.rootEndpoint.children.get(0);
        assertNotNull(endpoint);
        assertEquals(1, endpoint.clusters.size());
    }

    @Test
    void testDeserializeAttributeChangedMessage() {
        String json = """
                {
                    "path": {
                        "clusterId": 1,
                        "attributeName": "testAttribute"
                    },
                    "version": 1,
                    "value": "testValue"
                }
                """;
        AttributeChangedMessage message = client.getGson().fromJson(json, AttributeChangedMessage.class);
        assertNotNull(message);
        assertEquals("testAttribute", message.path.attributeName);
        assertEquals(1, message.version);
        assertEquals("testValue", message.value);
    }

    @Test
    void testDeserializeListAttributeChangedMessageUsesElementType() {
        String json = """
                {
                    "path": {
                        "clusterId": 53,
                        "attributeName": "neighborTable"
                    },
                    "version": 1,
                    "value": [
                        {
                            "extAddress": "13706561541729176713",
                            "rloc16": 29696,
                            "lqi": 3,
                            "isChild": false
                        }
                    ]
                }
                """;
        AttributeChangedMessage message = client.getGson().fromJson(json, AttributeChangedMessage.class);
        assertNotNull(message);
        List<?> table = assertInstanceOf(List.class, message.value);
        NeighborTableStruct neighbor = assertInstanceOf(NeighborTableStruct.class, table.get(0));
        assertEquals(new BigInteger("13706561541729176713"), neighbor.extAddress);
        assertEquals(29696, neighbor.rloc16);
    }

    @Test
    void testDeserializeUint32AboveIntegerRange() {
        String json = """
                {
                    "path": {
                        "clusterId": 53,
                        "attributeName": "partitionId"
                    },
                    "version": 1,
                    "value": 3000000000
                }
                """;
        AttributeChangedMessage message = client.getGson().fromJson(json, AttributeChangedMessage.class);
        assertNotNull(message);
        assertEquals(3_000_000_000L, message.value);
    }

    @Test
    void testDeserializeEventTriggeredMessage() {
        String json = """
                {
                    "path": {
                        "clusterId": 1,
                        "eventName": "testEvent"
                    },
                    "events": []
                }
                """;
        EventTriggeredMessage message = client.getGson().fromJson(json, EventTriggeredMessage.class);
        assertNotNull(message);
        assertEquals("testEvent", message.path.eventName);
        assertEquals(0, message.events.length);
    }

    @Test
    void testDeserializeGenericMessage() {
        String json = """
                {
                    "type": "response",
                    "message": {
                        "type": "resultSuccess",
                        "id": "1",
                        "result": {}
                    }
                }
                """;
        Message message = client.getGson().fromJson(json, Message.class);
        assertNotNull(message);
        assertEquals("response", message.type);
    }

    @Test
    void testDeserializeBasicCluster() {
        String json = """
                {
                    "type": "response",
                    "message": {
                        "type": "resultSuccess",
                        "id": "example-id",
                        "result": {
                            "id": "8507467286360628650",
                            "rootEndpoint": {
                                "number": 0,
                                "clusters": {
                                    "Descriptor": {
                                        "id": 29,
                                        "name": "Descriptor",
                                        "deviceTypeList": [
                                            {
                                                "deviceType": 22,
                                                "revision": 1
                                            }
                                        ]
                                    }
                                }
                            }
                        }
                    }
                }
                """;
        Message message = client.getGson().fromJson(json, Message.class);
        assertNotNull(message);
        JsonObject descriptorJson = message.message.getAsJsonObject("result").getAsJsonObject("rootEndpoint")
                .getAsJsonObject("clusters").getAsJsonObject("Descriptor");
        DescriptorCluster descriptorCluster = client.getGson().fromJson(descriptorJson, DescriptorCluster.class);
        assertNotNull(descriptorCluster);
        assertEquals(29, DescriptorCluster.CLUSTER_ID);
        assertEquals("Descriptor", DescriptorCluster.CLUSTER_NAME);
        assertNotNull(descriptorCluster.deviceTypeList);
        assertEquals(1, descriptorCluster.deviceTypeList.size());
        assertEquals(22, descriptorCluster.deviceTypeList.get(0).deviceType);
        assertEquals(1, descriptorCluster.deviceTypeList.get(0).revision);
    }

    @Test
    void testDeserializeOnOffCluster() {
        String json = """
                {
                    "type": "response",
                    "message": {
                        "type": "resultSuccess",
                        "id": "example-id",
                        "result": {
                            "id": "4596455042137293483",
                            "endpoints": {
                                "1": {
                                    "number": 1,
                                    "clusters": {
                                        "OnOff": {
                                            "id": 6,
                                            "name": "OnOff",
                                            "onOff": false,
                                            "clusterRevision": 4,
                                            "featureMap": {
                                                "lighting": true,
                                                "deadFrontBehavior": false,
                                                "offOnly": false
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
                """;
        Message message = client.getGson().fromJson(json, Message.class);
        assertNotNull(message);
        JsonObject onOffClusterJson = message.message.getAsJsonObject("result").getAsJsonObject("endpoints")
                .getAsJsonObject("1").getAsJsonObject("clusters").getAsJsonObject("OnOff");
        OnOffCluster onOffCluster = client.getGson().fromJson(onOffClusterJson, OnOffCluster.class);
        assertNotNull(onOffCluster);
        assertEquals(6, onOffCluster.id);
        assertEquals("OnOff", onOffCluster.name);
        assertEquals(false, onOffCluster.onOff);
        assertEquals(4, onOffCluster.clusterRevision);
        assertNotNull(onOffCluster.featureMap);
        assertEquals(true, onOffCluster.featureMap.lighting);
    }

    @Test
    void testDeserializeLevelControlCluster() {
        String json = """
                {
                    "type": "response",
                    "message": {
                        "type": "resultSuccess",
                        "id": "example-id",
                        "result": {
                            "id": "4596455042137293483",
                            "endpoints": {
                                "1": {
                                    "number": 1,
                                    "clusters": {
                                        "LevelControl": {
                                            "id": 8,
                                            "name": "LevelControl",
                                            "currentLevel": 254,
                                            "maxLevel": 254,
                                            "options": {
                                                "executeIfOff": false,
                                                "coupleColorTempToLevel": false
                                            },
                                            "onOffTransitionTime": 5,
                                            "onLevel": 254,
                                            "defaultMoveRate": 50,
                                            "clusterRevision": 5,
                                            "featureMap": {
                                                "onOff": true,
                                                "lighting": true,
                                                "frequency": false
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
                """;
        Message message = client.getGson().fromJson(json, Message.class);
        assertNotNull(message);
        JsonObject levelControlClusterJson = message.message.getAsJsonObject("result").getAsJsonObject("endpoints")
                .getAsJsonObject("1").getAsJsonObject("clusters").getAsJsonObject("LevelControl");

        LevelControlCluster levelControlCluster = client.getGson().fromJson(levelControlClusterJson,
                LevelControlCluster.class);
        assertNotNull(levelControlCluster);
        assertEquals(8, levelControlCluster.id);
        assertEquals("LevelControl", levelControlCluster.name);
        assertEquals(254, levelControlCluster.currentLevel);
        assertEquals(5, levelControlCluster.onOffTransitionTime);
        assertNotNull(levelControlCluster.featureMap);
        assertEquals(true, levelControlCluster.featureMap.onOff);
    }

    @Test
    void testDeserializeOccupancyAttributeChangedMessage() {
        String json = """
                {
                    "path": {
                        "nodeId": "4643639431978709653",
                        "endpointId": 6,
                        "clusterId": 1030,
                        "attributeId": 0,
                        "attributeName": "occupancy"
                    },
                    "version": 2038225370,
                    "value": {
                        "occupied": true
                    }
                }
                """;
        AttributeChangedMessage message = client.getGson().fromJson(json, AttributeChangedMessage.class);
        assertNotNull(message);
        assertEquals("occupancy", message.path.attributeName);
        assertEquals(1030, message.path.clusterId);
        assertEquals(0, message.path.attributeId);

        OccupancySensingCluster.OccupancyBitmap occupancyBitmap = (OccupancySensingCluster.OccupancyBitmap) message.value;
        assertNotNull(occupancyBitmap);
        assertEquals(true, occupancyBitmap.occupied);
    }

    /**
     * When sendMessage is called without an established WebSocket session, the returned future must fail fast with a
     * {@link MatterRequestException} ("No valid session") instead of hanging until the timeout. This is the path taken
     * while the node process is (re)starting or after a disconnect.
     */
    @Test
    void testSendMessageWithoutSessionCompletesExceptionally() {
        // No onWebSocketConnect() called, so there is no active session.
        CompletableFuture<JsonElement> future = client.sendMessage("nodes", "listNodes", new Object[0], 1);
        ExecutionException ex = assertThrows(ExecutionException.class, () -> future.get(5, TimeUnit.SECONDS));
        assertInstanceOf(MatterRequestException.class, ex.getCause());
        Throwable cause = ex.getCause();
        assertNotNull(cause);
        assertTrue(cause.getMessage().contains("No valid session"));
    }

    /**
     * A non-positive timeout must fall back to the default request timeout (REQUEST_TIMEOUT_SECONDS), preserving the
     * previous behaviour. We verify this indirectly: with a 0s timeout the request must stay pending well beyond a
     * short
     * wait (here 2s), proving 0 was not used as the actual delay.
     */
    @Test
    void testSendMessageNonPositiveTimeoutFallsBackToDefault() {
        connectMockSession();
        // A timeout <= 0 must fall back to the default, so the request stays pending well beyond 2s.
        CompletableFuture<JsonElement> future = client.sendMessage("nodes", "listNodes", new Object[0], 0);
        assertThrows(TimeoutException.class, () -> future.get(2, TimeUnit.SECONDS));
    }

    @Test
    void testFailedConnectionsReleaseTheirThreads() throws Exception {
        int port;
        try (ServerSocket socket = new ServerSocket(0)) {
            port = socket.getLocalPort();
        }
        long threadsBefore = webSocketClientThreads();

        for (int i = 0; i < 3; i++) {
            client.onNodeReady(port);
        }

        assertThreadsReleased(threadsBefore);
    }

    @Test
    void testConnectionsClosedByTheServerReleaseTheirThreads() throws Exception {
        Server server = new Server();
        ServerConnector connector = new ServerConnector(server);
        server.addConnector(connector);
        server.setHandler(WebSocketUpgradeHandler.from(server,
                container -> container.addMapping("/", (request, response, callback) -> new ClosingSocket())));
        server.start();
        try {
            long threadsBefore = webSocketClientThreads();
            // Handlers disconnect from within onDisconnect, which runs on a Jetty client thread
            AtomicLong slowestDisconnectMillis = new AtomicLong();
            MatterClientListener listener = mock(MatterClientListener.class);
            doAnswer(invocation -> {
                long start = System.nanoTime();
                client.disconnect();
                slowestDisconnectMillis.accumulateAndGet(TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start),
                        Math::max);
                return null;
            }).when(listener).onDisconnect(anyString());
            client.addListener(listener);

            for (int i = 0; i < 3; i++) {
                client.onNodeReady(connector.getLocalPort());
                verify(listener, timeout(10000).atLeast(i + 1)).onDisconnect(anyString());
            }

            assertTrue(slowestDisconnectMillis.get() < 5000,
                    "disconnect took " + slowestDisconnectMillis.get() + " ms");
            assertThreadsReleased(threadsBefore);
        } finally {
            server.stop();
        }
    }

    @Test
    void testDisconnectDuringStartupReleasesTheClient() throws Exception {
        int port;
        try (ServerSocket socket = new ServerSocket(0)) {
            port = socket.getLocalPort();
        }
        long threadsBefore = webSocketClientThreads();
        Thread disconnectThread = new Thread(() -> client.disconnect());
        disconnectThread.setDaemon(true);
        client = new MatterWebsocketClient() {
            @Override
            void startWebSocketClient(WebSocketClient webSocketClient) throws Exception {
                // A disconnect lands after the new client is registered but before it has started
                disconnectThread.start();
                Thread.sleep(500);
                super.startWebSocketClient(webSocketClient);
            }
        };

        client.onNodeReady(port);
        disconnectThread.join(10000);

        assertThreadsReleased(threadsBefore);
    }

    @Test
    void errorResponseCarriesClusterCode() {
        connectMockSession();
        CompletableFuture<JsonElement> future = client.sendMessage("clusters", "command", new Object[0]);
        String id = client.pendingRequests.keySet().iterator().next();

        client.onWebSocketText("""
                {"type": "response", "message": {"type": "resultError", "id": "%s", "error": "Failure",
                "errorId": "failure", "clusterCode": 2}}""".formatted(id));

        ExecutionException e = assertThrows(ExecutionException.class, () -> future.get(10, TimeUnit.SECONDS));
        assertEquals(2, assertInstanceOf(MatterRequestException.class, e.getCause()).getClusterCode());
    }

    /**
     * Closes every connection right away, like the Matter server does when the controller fails to start
     */
    public static class ClosingSocket implements Session.Listener.AutoDemanding {
        @Override
        public void onWebSocketOpen(@Nullable Session session) {
            Objects.requireNonNull(session).close(1002, "MdnsService unavailable", Callback.NOOP);
        }
    }

    private static void assertThreadsReleased(long threadsBefore) throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
        while (webSocketClientThreads() > threadsBefore && System.nanoTime() < deadline) {
            Thread.sleep(50);
        }
        assertEquals(threadsBefore, webSocketClientThreads());
    }

    private static long webSocketClientThreads() {
        return Thread.getAllStackTraces().keySet().stream()
                .filter(thread -> thread.isAlive() && thread.getName().startsWith("WebSocketClient@")).count();
    }

    /**
     * Installs a mocked WebSocket session on the client so sendMessage reaches the request-scheduling path (instead of
     * failing early with "No valid session"). The remote endpoint is stubbed so the outgoing message is silently
     * discarded; no real socket or node process is involved.
     */
    private void connectMockSession() {
        Session session = mock(Session.class);
        client.onWebSocketOpen(session);
    }
}
