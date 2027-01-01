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
package org.openhab.binding.knx.internal.client;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

import java.net.InetSocketAddress;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.stream.Stream;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.openhab.core.util.HexUtils;

import io.calimero.FrameEvent;
import io.calimero.KNXException;
import io.calimero.KNXListener;
import io.calimero.cemi.CEMI;
import io.calimero.cemi.CEMIFactory;
import io.calimero.cemi.CEMILData;
import io.calimero.knxnetip.KNXnetIPConnection;
import io.calimero.knxnetip.UdpEndpointAddress;
import io.calimero.link.KNXNetworkLink;
import io.calimero.link.medium.TPSettings;
import io.calimero.mgmt.TransportLayer;
import io.calimero.mgmt.TransportLayerImpl;
import io.calimero.mgmt.TransportListener;
import io.calimero.serial.FT12Connection;

/**
 * Tests that frames without payload do not stop the reception of group communication.
 *
 * @author Kai Kreuzer - Initial contribution
 */
@NonNullByDefault
class EmptyFrameFilterTest {

    /** Group write from 1.1.1 to 1/0/1 */
    private static final String GROUP_WRITE = "2900BCE011010801010081";
    /** The length of the payload is 0, which is allowed for RF frames, and there is no payload */
    private static final String EMPTY_TO_GROUP = "2904100200003CE01101080100";
    private static final String EMPTY_TO_DEVICE = "2904100200003C601101110200";
    private static final String EMPTY_CONFIRMATION = "2E04100200003CE01101080100";

    private static final int TIMEOUT_MS = 5000;

    private final List<KNXListener> connectionListeners = new CopyOnWriteArrayList<>();

    private CustomKNXNetworkLinkIP ipLink() throws KNXException, InterruptedException {
        KNXnetIPConnection connection = mock(KNXnetIPConnection.class);
        when(connection.remoteAddress()).thenReturn(new UdpEndpointAddress(new InetSocketAddress("127.0.0.1", 3671)));
        doAnswer(i -> connectionListeners.add(i.getArgument(0))).when(connection).addConnectionListener(any());
        return new CustomKNXNetworkLinkIP(CustomKNXNetworkLinkIP.TunnelingV1, connection, new TPSettings());
    }

    private CustomKNXNetworkLinkFT12 serialLink() throws KNXException, InterruptedException {
        FT12Connection connection = mock(FT12Connection.class);
        when(connection.getPortID()).thenReturn("/dev/ttyTest");
        doAnswer(i -> connectionListeners.add(i.getArgument(0))).when(connection).addConnectionListener(any());
        return new CustomKNXNetworkLinkFT12(connection, new TPSettings());
    }

    private static CEMI frame(String hex) throws KNXException {
        byte[] data = HexUtils.hexToBytes(hex);
        return CEMIFactory.create(data, 0, data.length);
    }

    private static byte[] bytes(@Nullable CEMI frame) {
        return Objects.requireNonNull(frame).toByteArray();
    }

    /** IP connections pass on decoded frames, serial connections the received bytes. */
    private FrameEvent event(boolean serial, String hex) throws KNXException {
        return serial ? new FrameEvent(this, HexUtils.hexToBytes(hex)) : new FrameEvent(this, frame(hex));
    }

    private void receive(boolean serial, String hex) throws KNXException {
        FrameEvent event = event(serial, hex);
        connectionListeners.forEach(listener -> listener.frameReceived(event));
    }

    @ParameterizedTest
    @ValueSource(strings = { EMPTY_TO_GROUP, EMPTY_TO_DEVICE, EMPTY_CONFIRMATION })
    void framesWithoutPayloadAreDropped(String hex) throws Exception {
        assertEquals(0, assertInstanceOf(CEMILData.class, frame(hex)).getPayload().length);

        assertNull(ipLink().onReceive(event(false, hex)));
        assertNull(serialLink().onReceive(event(true, hex)));
    }

    /** group write, 1 byte payload (connect), individually addressed T-Data */
    @ParameterizedTest
    @ValueSource(strings = { GROUP_WRITE, "2900B060110111020080", "9400000000000000010080" })
    void otherFramesArePassedOn(String hex) throws Exception {
        byte[] expected = HexUtils.hexToBytes(hex);

        assertArrayEquals(expected, bytes(ipLink().onReceive(event(false, hex))));
        assertArrayEquals(expected, bytes(serialLink().onReceive(event(true, hex))));
    }

    @Test
    void missingFrameIsPassedOn() {
        assertNull(EmptyFrameFilter.filter(null));
    }

    static Stream<Arguments> linksAndEmptyFrames() {
        return Stream.of(false, true).flatMap(serial -> Stream.of(EMPTY_TO_GROUP, EMPTY_TO_DEVICE)
                .map(hex -> Arguments.of(serial ? "serial" : "IP", serial, hex)));
    }

    @ParameterizedTest(name = "{0} {2}")
    @MethodSource("linksAndEmptyFrames")
    void groupCommunicationIsReceivedAfterFrameWithoutPayload(String name, boolean serial, String hex)
            throws Exception {
        KNXNetworkLink link = serial ? serialLink() : ipLink();
        TransportListener listener = mock(TransportListener.class);
        TransportLayer transportLayer = new TransportLayerImpl(link);
        transportLayer.addTransportListener(listener);

        receive(serial, GROUP_WRITE);
        verify(listener, timeout(TIMEOUT_MS).times(1)).group(any());

        receive(serial, hex);
        // frames are passed on by other threads, so give a listener the chance to fail
        Thread.sleep(200);

        receive(serial, GROUP_WRITE);
        verify(listener, timeout(TIMEOUT_MS).times(2)).group(any());
        verify(listener, never()).linkClosed(any());

        transportLayer.detach();
    }
}
