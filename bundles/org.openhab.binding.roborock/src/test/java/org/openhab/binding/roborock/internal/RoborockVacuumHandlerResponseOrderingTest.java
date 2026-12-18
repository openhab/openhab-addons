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
package org.openhab.binding.roborock.internal;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static org.openhab.binding.roborock.internal.RoborockBindingConstants.*;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ScheduledExecutorService;
import java.util.zip.GZIPInputStream;
import java.util.zip.GZIPOutputStream;

import javax.crypto.Cipher;
import javax.crypto.spec.IvParameterSpec;
import javax.crypto.spec.SecretKeySpec;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jetty.client.HttpClient;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.MockedStatic;
import org.openhab.binding.roborock.internal.api.HomeData;
import org.openhab.binding.roborock.internal.api.enums.RobotCapabilities;
import org.openhab.core.common.ThreadPoolManager;
import org.openhab.core.config.core.Configuration;
import org.openhab.core.library.types.StringType;
import org.openhab.core.storage.Storage;
import org.openhab.core.thing.Bridge;
import org.openhab.core.thing.Channel;
import org.openhab.core.thing.ChannelUID;
import org.openhab.core.thing.Thing;
import org.openhab.core.thing.ThingStatus;
import org.openhab.core.thing.ThingStatusDetail;
import org.openhab.core.thing.ThingStatusInfo;
import org.openhab.core.thing.ThingUID;
import org.openhab.core.thing.binding.ThingHandlerCallback;
import org.openhab.core.thing.binding.builder.ChannelBuilder;
import org.openhab.core.thing.type.ChannelTypeRegistry;
import org.openhab.core.types.UnDefType;

import com.google.gson.Gson;

/**
 * Tests the getMap / getRoomMapping response ordering: the two requests are independent, so a map
 * can be parsed and cached while the segment-id to room-name table is still empty. Installing the
 * table must re-evaluate the cached map, because while docked no further map response is due that
 * would self-correct the channel.
 *
 * @author Martin Littkovsky - Initial contribution
 * @author Leo Siepel - Verify map response correlation and export lifecycle
 */
@NonNullByDefault({})
class RoborockVacuumHandlerResponseOrderingTest {

    /** Coordinate-to-pixel divisor of the RR map format, mirroring {@code RoomAtRobotResolver}. */
    private static final int MM = 50;

    private static final int WIDTH = 8;
    private static final int HEIGHT = 8;
    private static final int SEGMENT = 4;
    private static final int ROBOT_PIXEL_X = 3;
    private static final int ROBOT_PIXEL_Y = 3;
    private static final ThingUID BRIDGE_UID = new ThingUID(ROBOROCK_ACCOUNT, "account");
    private static final ThingUID VACUUM_UID = new ThingUID(ROBOROCK_VACUUM, BRIDGE_UID, "test");

    @Test
    void roomMappingArrivingAfterTheMapReresolvesTheCachedMap() throws Exception {
        ThingUID thingUID = new ThingUID(ROBOROCK_VACUUM, "test");
        ChannelUID currentRoomUID = new ChannelUID(thingUID, RobotCapabilities.CURRENT_ROOM.getChannel());
        Channel currentRoomChannel = ChannelBuilder.create(currentRoomUID, "String").build();

        Thing thing = mock(Thing.class);
        when(thing.getUID()).thenReturn(thingUID);
        when(thing.getChannel(RobotCapabilities.CURRENT_ROOM.getChannel())).thenReturn(currentRoomChannel);

        ThingHandlerCallback callback = mock(ThingHandlerCallback.class);
        RoborockVacuumHandler handler = new RoborockVacuumHandler(thing, mock(ChannelTypeRegistry.class),
                mock(RoborockStateDescriptionOptionProvider.class));
        handler.setCallback(callback);

        handler.registerRequest("getMap", 1);
        handler.handleMessage(mapRequestAcknowledgement());
        handler.handleGetMap(1, mapPayloadWithRobotOnSegment(SEGMENT));
        // the map resolves the robot's segment, but its name is not known yet
        verify(callback).stateUpdated(currentRoomUID, UnDefType.UNDEF);

        handler.installSegmentRoomNames(Map.of(SEGMENT, "Flur"));

        verify(callback).stateUpdated(currentRoomUID, new StringType("Flur"));
    }

    @Test
    @Timeout(10)
    void overlappingMapRefreshAndExportHandleRepliesInReverseOrder(@TempDir Path directory) throws Exception {
        try (MockedStatic<ThreadPoolManager> threadPools = mockStatic(ThreadPoolManager.class)) {
            threadPools.when(() -> ThreadPoolManager.getScheduledPool("thingHandler"))
                    .thenReturn(mock(ScheduledExecutorService.class));

            RoborockAccountHandler account = mock(RoborockAccountHandler.class);
            ThingHandlerCallback callback = mock(ThingHandlerCallback.class);
            RoborockVacuumHandler handler = createCloudHandler(account, callback);
            ChannelUID currentRoomUID = new ChannelUID(VACUUM_UID, RobotCapabilities.CURRENT_ROOM.getChannel());

            Storage<String> storage = mock();
            RoborockAccountHandler packetBuilder = new RoborockAccountHandler(mock(Bridge.class), storage,
                    mock(HttpClient.class));
            byte[] exportPayload = mapPayloadWithRobotOnSegment(SEGMENT + 1);
            List<MapRequest> requests = new ArrayList<>();
            when(account.sendRPCCommand(eq(COMMAND_GET_MAP), eq("[]"), eq("device"), eq(""), any(byte[].class),
                    anyInt())).thenAnswer(invocation -> {
                        MapRequest request = new MapRequest(invocation.getArgument(5), invocation.getArgument(4));
                        requests.add(request);
                        if (requests.size() == 2) {
                            handler.handleMessage(mapRequestAcknowledgement(packetBuilder, requests.getFirst().id()));
                            handler.handleMessage(mapRequestAcknowledgement(packetBuilder, request.id()));
                            handler.handleMessage(mapResponse(packetBuilder, request, exportPayload));
                        }
                        return request.id();
                    });

            try {
                handler.initialize();
                handler.installSegmentRoomNames(Map.of(SEGMENT, "Hall", SEGMENT + 1, "Kitchen"));
                handler.pollData();
                assertEquals(1, requests.size());

                String exportedPath = handler.downloadRrMap(directory.toString());
                assertNotNull(exportedPath);
                assertEquals(2, requests.size());
                assertNotEquals(requests.getFirst().id(), requests.getLast().id());
                verify(callback).stateUpdated(currentRoomUID, new StringType("Kitchen"));
                try (GZIPInputStream input = new GZIPInputStream(Files.newInputStream(Path.of(exportedPath)))) {
                    assertArrayEquals(exportPayload, input.readAllBytes());
                }

                handler.handleMessage(
                        mapResponse(packetBuilder, requests.getFirst(), mapPayloadWithRobotOnSegment(SEGMENT)));
                verify(callback).stateUpdated(currentRoomUID, new StringType("Hall"));
            } finally {
                handler.dispose();
            }
        }
    }

    @Test
    @Timeout(10)
    void mapExportAcceptsReplyAfterBridgeGoesOffline(@TempDir Path directory) throws Exception {
        try (MockedStatic<ThreadPoolManager> threadPools = mockStatic(ThreadPoolManager.class)) {
            threadPools.when(() -> ThreadPoolManager.getScheduledPool("thingHandler"))
                    .thenReturn(mock(ScheduledExecutorService.class));
            RoborockAccountHandler account = mock(RoborockAccountHandler.class);
            RoborockVacuumHandler handler = createCloudHandler(account, mock(ThingHandlerCallback.class));
            RoborockAccountHandler packetBuilder = new RoborockAccountHandler(mock(Bridge.class), mock(),
                    mock(HttpClient.class));
            byte[] exportPayload = mapPayloadWithRobotOnSegment(SEGMENT);
            when(account.sendRPCCommand(eq(COMMAND_GET_MAP), eq("[]"), eq("device"), eq(""), any(byte[].class),
                    anyInt())).thenAnswer(invocation -> {
                        MapRequest request = new MapRequest(invocation.getArgument(5), invocation.getArgument(4));
                        handler.bridgeStatusChanged(
                                new ThingStatusInfo(ThingStatus.OFFLINE, ThingStatusDetail.COMMUNICATION_ERROR, null));
                        handler.handleMessage(mapResponse(packetBuilder, request, exportPayload));
                        return request.id();
                    });

            try {
                handler.initialize();
                String exportedPath = handler.downloadRrMap(directory.toString());
                assertNotNull(exportedPath);
                try (GZIPInputStream input = new GZIPInputStream(Files.newInputStream(Path.of(exportedPath)))) {
                    assertArrayEquals(exportPayload, input.readAllBytes());
                }
            } finally {
                handler.dispose();
            }
        }
    }

    @Test
    @Timeout(10)
    void disposingHandlerCancelsPendingMapExport(@TempDir Path directory) throws Exception {
        try (MockedStatic<ThreadPoolManager> threadPools = mockStatic(ThreadPoolManager.class)) {
            threadPools.when(() -> ThreadPoolManager.getScheduledPool("thingHandler"))
                    .thenReturn(mock(ScheduledExecutorService.class));
            RoborockAccountHandler account = mock(RoborockAccountHandler.class);
            RoborockVacuumHandler handler = createCloudHandler(account, mock(ThingHandlerCallback.class));
            when(account.sendRPCCommand(eq(COMMAND_GET_MAP), eq("[]"), eq("device"), eq(""), any(byte[].class),
                    anyInt())).thenAnswer(invocation -> {
                        handler.dispose();
                        return invocation.getArgument(5);
                    });

            handler.initialize();
            assertNull(handler.downloadRrMap(directory.toString()));
            verify(account).sendRPCCommand(eq(COMMAND_GET_MAP), eq("[]"), eq("device"), eq(""), any(byte[].class),
                    anyInt());
        }
    }

    private static RoborockVacuumHandler createCloudHandler(RoborockAccountHandler account,
            ThingHandlerCallback callback) {
        Bridge bridge = mock(Bridge.class);
        when(bridge.getHandler()).thenReturn(account);
        when(bridge.getStatus()).thenReturn(ThingStatus.ONLINE);
        when(account.getThing()).thenReturn(bridge);
        when(callback.getBridge(BRIDGE_UID)).thenReturn(bridge);

        ChannelUID currentRoomUID = new ChannelUID(VACUUM_UID, RobotCapabilities.CURRENT_ROOM.getChannel());
        Thing thing = mock(Thing.class);
        when(thing.getUID()).thenReturn(VACUUM_UID);
        when(thing.getBridgeUID()).thenReturn(BRIDGE_UID);
        when(thing.getConfiguration()).thenReturn(new Configuration(Map.of("duid", "device")));
        when(thing.getChannel(currentRoomUID.getId()))
                .thenReturn(ChannelBuilder.create(currentRoomUID, "String").build());

        HomeData.Devices device = new HomeData.Devices();
        device.duid = "device";
        device.localKey = "";
        device.online = true;
        HomeData homeData = new HomeData();
        homeData.result = new HomeData.Result();
        homeData.result.devices = new HomeData.Devices[] { device };
        when(account.getHomeData()).thenReturn(homeData);

        RoborockVacuumHandler handler = new RoborockVacuumHandler(thing, mock(ChannelTypeRegistry.class),
                mock(RoborockStateDescriptionOptionProvider.class));
        handler.setCallback(callback);
        return handler;
    }

    private record MapRequest(int id, byte[] key) {
    }

    private static byte[] mapResponse(RoborockAccountHandler account, MapRequest request, byte[] map) throws Exception {
        ByteArrayOutputStream compressed = new ByteArrayOutputStream();
        try (GZIPOutputStream gzip = new GZIPOutputStream(compressed)) {
            gzip.write(map);
        }

        Cipher cipher = Cipher.getInstance("AES/CBC/PKCS5Padding");
        cipher.init(Cipher.ENCRYPT_MODE, new SecretKeySpec(request.key(), "AES"),
                new IvParameterSpec(new byte[AES_BLOCK_SIZE]));
        byte[] encrypted = cipher.doFinal(compressed.toByteArray());
        byte[] payload = new byte[MAP_TRANSPORT_HEADER_LENGTH + encrypted.length];
        writeUInt16LE(payload, MAP_REQUEST_ID_OFFSET, request.id());
        System.arraycopy(encrypted, 0, payload, MAP_TRANSPORT_HEADER_LENGTH, encrypted.length);
        return account.build("", PROTOCOL_MAP, 12345, payload);
    }

    private static byte[] mapRequestAcknowledgement() {
        Storage<String> storage = mock();
        RoborockAccountHandler account = new RoborockAccountHandler(mock(Bridge.class), storage,
                mock(HttpClient.class));
        return mapRequestAcknowledgement(account, 1);
    }

    private static byte[] mapRequestAcknowledgement(RoborockAccountHandler account, int requestId) {
        String reply = "{\"id\":%d,\"result\": [\"ok\"]}".formatted(requestId);
        String payload = new Gson().toJson(Map.of("dps", Map.of("102", reply)));
        return account.build("", PROTOCOL_JSON, 12345, payload.getBytes(StandardCharsets.UTF_8));
    }

    /** A parseable map payload with the robot positioned inside the given segment. */
    private static byte[] mapPayloadWithRobotOnSegment(int segment) throws Exception {
        byte[] imageData = new byte[WIDTH * HEIGHT];
        for (int i = 0; i < imageData.length; i++) {
            // classifier 7 in the low 3 bits, segment id in the high 5 bits
            imageData[i] = (byte) ((segment << 3) | 0x07);
        }

        ByteArrayOutputStream payload = new ByteArrayOutputStream();
        byte[] mainHeader = new byte[20];
        mainHeader[2] = 20; // main header length
        payload.write(mainHeader);
        payload.write(imageBlock(imageData));
        payload.write(simpleDataBlock(8, new int[] { toMapCoordinate(ROBOT_PIXEL_X), toMapCoordinate(ROBOT_PIXEL_Y) }));
        return payload.toByteArray();
    }

    private static byte[] imageBlock(byte[] imageData) throws Exception {
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        byte[] header = new byte[24];
        writeUInt16LE(header, 0, 2);
        writeUInt16LE(header, 2, 24);
        writeUInt32LE(header, 4, imageData.length);
        writeUInt32LE(header, 8, 0);
        writeUInt32LE(header, 12, 0);
        writeUInt32LE(header, 16, HEIGHT);
        writeUInt32LE(header, 20, WIDTH);
        output.write(header);
        output.write(imageData);
        return output.toByteArray();
    }

    private static byte[] simpleDataBlock(int type, int[] values) throws Exception {
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        byte[] header = new byte[8];
        writeUInt16LE(header, 0, type);
        writeUInt16LE(header, 2, 8);
        writeUInt32LE(header, 4, values.length * 4);
        output.write(header);
        for (int value : values) {
            byte[] data = new byte[4];
            writeUInt32LE(data, 0, value);
            output.write(data);
        }
        return output.toByteArray();
    }

    /** Inverse of the resolver's pixel transform for a map with {@code top} and {@code left} 0. */
    private static int toMapCoordinate(int pixel) {
        return (pixel + 1) * MM;
    }

    private static void writeUInt16LE(byte[] target, int offset, int value) {
        target[offset] = (byte) (value & 0xFF);
        target[offset + 1] = (byte) ((value >> 8) & 0xFF);
    }

    private static void writeUInt32LE(byte[] target, int offset, int value) {
        target[offset] = (byte) (value & 0xFF);
        target[offset + 1] = (byte) ((value >> 8) & 0xFF);
        target[offset + 2] = (byte) ((value >> 16) & 0xFF);
        target[offset + 3] = (byte) ((value >> 24) & 0xFF);
    }
}
