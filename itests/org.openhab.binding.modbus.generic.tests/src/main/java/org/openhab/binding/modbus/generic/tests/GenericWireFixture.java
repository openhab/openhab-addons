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
package org.openhab.binding.modbus.generic.tests;

import static java.util.Objects.requireNonNull;
import static org.junit.jupiter.api.Assertions.*;

import java.io.IOException;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.openhab.core.config.core.Configuration;
import org.openhab.core.events.EventPublisher;
import org.openhab.core.items.ItemRegistry;
import org.openhab.core.model.yaml.YamlModelRepository;
import org.openhab.core.service.WatchService;
import org.openhab.core.test.java.JavaOSGiTest;
import org.openhab.core.thing.ManagedThingProvider;
import org.openhab.core.thing.ThingRegistry;
import org.openhab.core.thing.ThingStatus;
import org.openhab.core.thing.ThingTypeUID;
import org.openhab.core.thing.ThingUID;
import org.openhab.core.thing.binding.builder.BridgeBuilder;
import org.openhab.core.thing.link.ItemChannelLinkRegistry;

/**
 * Native YAML, real Item links and a simulated Modbus peer.
 *
 * @author Sami Salonen - Modbus TCP test fixture
 */
@NonNullByDefault
public abstract class GenericWireFixture extends JavaOSGiTest {
    protected static final ThingUID ENDPOINT = new ThingUID("modbus:tcp:generic-test");
    protected static final ThingUID DEVICE = new ThingUID("modbus:generic:generic-test:device");
    protected static final String ITEM = "GenericYamlValue";

    private final List<ThingUID> endpoints = new ArrayList<>();
    private @NonNullByDefault({}) ManagedThingProvider managed;
    protected @NonNullByDefault({}) ThingRegistry things;
    protected @NonNullByDefault({}) ItemChannelLinkRegistry links;
    protected @NonNullByDefault({}) ItemRegistry items;
    protected @NonNullByDefault({}) EventPublisher events;
    private @NonNullByDefault({}) WatchService.WatchEventListener yaml;
    private @NonNullByDefault({}) Path file;
    private @NonNullByDefault({}) Peer peer;

    @BeforeEach
    public void setUp() throws Exception {
        registerVolatileStorageService();
        managed = requireNonNull(getService(ManagedThingProvider.class));
        things = requireNonNull(getService(ThingRegistry.class));
        links = requireNonNull(getService(ItemChannelLinkRegistry.class));
        items = requireNonNull(getService(ItemRegistry.class));
        events = requireNonNull(getService(EventPublisher.class));
        links.waitForCompletedAsyncActivationTasks();
        yaml = (WatchService.WatchEventListener) requireNonNull(getService(YamlModelRepository.class));
        Path directory = requireNonNull(getService(WatchService.class)).getWatchPath().resolve("things");
        file = Files.createTempFile(Files.createDirectories(directory), "generic-test-", ".yaml");
        setUpBridge();
    }

    protected void setUpBridge() throws IOException {
        peer = new Peer();
        addTcpBridge(ENDPOINT, 1);
    }

    protected void addTcpBridge(ThingUID uid, int unit) {
        addBridge("tcp", uid,
                Map.of("host", "127.0.0.1", "port", peer.server.getLocalPort(), "id", unit, "reconnectAfterMillis", 0));
    }

    protected void addBridge(String type, ThingUID uid, Map<String, Object> config) {
        endpoints.add(uid);
        managed.add(BridgeBuilder.create(new ThingTypeUID("modbus", type), uid)
                .withConfiguration(new Configuration(config)).build());
        waitForAssert(() -> {
            assertNotNull(things.get(uid));
            assertEquals(ThingStatus.ONLINE, requireNonNull(things.get(uid)).getStatus());
        });
    }

    @AfterEach
    public void tearDown() throws Exception {
        try {
            if (file != null && Files.deleteIfExists(file)) {
                yaml.processWatchEvent(WatchService.Kind.DELETE, file);
                waitForAssert(() -> assertNull(things.get(DEVICE)));
            }
        } finally {
            try {
                if (managed != null) {
                    endpoints.forEach(managed::remove);
                }
            } finally {
                if (peer != null) {
                    peer.close();
                }
            }
        }
    }

    protected void load(String content) throws IOException {
        applyYaml(WatchService.Kind.CREATE, content);
        waitForAssert(() -> {
            assertNotNull(things.get(DEVICE));
            assertEquals(ThingStatus.ONLINE, requireNonNull(things.get(DEVICE)).getStatus());
        });
    }

    protected void applyYaml(WatchService.Kind kind, String content) throws IOException {
        Files.writeString(file, content);
        yaml.processWatchEvent(kind, file);
    }

    protected final Map<Integer, Integer> registers = new ConcurrentHashMap<>();
    private final BlockingQueue<String> writes = new LinkedBlockingQueue<>();

    protected Map<Integer, Integer> registersFor(int unit) {
        assertEquals(1, unit);
        return registers;
    }

    protected void expectWrite(String pdu) throws InterruptedException {
        assertEquals(pdu, writes.poll(5, TimeUnit.SECONDS));
    }

    private class Peer implements AutoCloseable {
        private final ServerSocket server;
        private final ExecutorService worker = Executors.newSingleThreadExecutor();
        private final AtomicReference<@Nullable Socket> active = new AtomicReference<>();
        private final Future<?> task;

        Peer() throws IOException {
            server = new ServerSocket(0, 4, InetAddress.getByName("127.0.0.1"));
            task = worker.submit(() -> {
                while (!server.isClosed()) {
                    try (Socket client = server.accept()) {
                        active.set(client);
                        client.setSoTimeout(15000);
                        while (!server.isClosed()) {
                            byte[] request = client.getInputStream().readNBytes(12);
                            if (request.length == 0) {
                                break;
                            }
                            respond(client, request);
                        }
                    } catch (IOException e) {
                        if (!server.isClosed()) {
                            throw e;
                        }
                    }
                }
                return null;
            });
        }

        private void respond(Socket socket, byte[] request) throws IOException {
            assertEquals(12, request.length);
            assertEquals(0, word(request, 2));
            Map<Integer, Integer> values = registersFor(Byte.toUnsignedInt(request[6]));
            int address = word(request, 8);
            int data = word(request, 10);
            int length = word(request, 4);
            int function = request[7];
            if (function == 3 || function == 4) {
                assertEquals(6, length);
                assertEquals(1, data);
                int value = values.getOrDefault(address, 0);
                socket.getOutputStream().write(new byte[] { request[0], request[1], 0, 0, 0, 5, request[6], request[7],
                        2, (byte) (value >>> 8), (byte) value });
                return;
            }

            // The first twelve bytes include the address and value or quantity.
            // FC15 and FC16 also send a byte count and packed data, omitted from the acknowledgement.
            assertTrue(Set.of(5, 6, 15, 16).contains(function));
            int bytes = switch (function) {
                case 15 -> 1 + (data + 7) / 8;
                case 16 -> 1 + data * 2;
                default -> 0;
            };
            assertEquals(6 + bytes, length);
            byte[] payload = socket.getInputStream().readNBytes(bytes);
            assertEquals(bytes, payload.length);
            if (function == 6) {
                values.put(address, data);
            }
            request[5] = 6;
            socket.getOutputStream().write(request);
            HexFormat hex = HexFormat.of();
            writes.add(hex.formatHex(request, 7, 12) + hex.formatHex(payload));
        }

        private static int word(byte[] data, int index) {
            return (Byte.toUnsignedInt(data[index]) << 8) | Byte.toUnsignedInt(data[index + 1]);
        }

        @Override
        public void close() throws Exception {
            try {
                server.close();
                Socket socket = active.get();
                if (socket != null) {
                    socket.close();
                }
                task.get(10, TimeUnit.SECONDS);
                assertTrue(writes.isEmpty(), "Unexpected additional write");
            } finally {
                worker.shutdownNow();
                assertTrue(worker.awaitTermination(10, TimeUnit.SECONDS));
            }
        }
    }
}
