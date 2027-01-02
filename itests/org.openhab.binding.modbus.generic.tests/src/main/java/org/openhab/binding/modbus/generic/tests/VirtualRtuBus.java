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

import static org.junit.jupiter.api.Assertions.*;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.FutureTask;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;

import com.sun.jna.LastErrorException;
import com.sun.jna.Library;
import com.sun.jna.Native;
import com.sun.jna.NativeLong;
import com.sun.jna.Platform;
import com.sun.jna.Pointer;

/**
 * Two RTU devices at the same holding register on a private POSIX pseudo-terminal.
 *
 * @author Sami Salonen - Initial contribution
 */
@NonNullByDefault
final class VirtualRtuBus implements AutoCloseable {
    private interface Posix extends Library {
        int openpty(int[] master, int[] slave, @Nullable Pointer name, @Nullable Pointer settings,
                @Nullable Pointer size) throws LastErrorException;

        int ttyname_r(int fd, byte[] name, NativeLong length);

        int poll(ByteBuffer descriptor, NativeLong count, int timeout) throws LastErrorException;

        NativeLong read(int fd, byte[] data, NativeLong length) throws LastErrorException;

        NativeLong write(int fd, byte[] data, NativeLong length) throws LastErrorException;

        int close(int fd);
    }

    private static final Posix LIBC = Native.load(Platform.C_LIBRARY_NAME, Posix.class);

    private record Write(int unit, int value) {
    }

    private final int master;
    private final int slave;
    private final String port;
    private final BlockingQueue<Write> writes = new LinkedBlockingQueue<>();
    private final FutureTask<@Nullable Void> peer = new FutureTask<>(this::serve, null);
    private volatile boolean stopping;
    private volatile boolean silent;
    private int first = 25;
    private volatile int second = 50;

    VirtualRtuBus() {
        int[] masterFd = new int[1];
        int[] slaveFd = new int[1];
        LIBC.openpty(masterFd, slaveFd, null, null, null);
        master = masterFd[0];
        slave = slaveFd[0];
        try {
            byte[] name = new byte[1024];
            assertEquals(0, LIBC.ttyname_r(slave, name, new NativeLong(name.length)));
            port = Native.toString(name);
            Thread.ofPlatform().daemon().name("generic-test-rtu").start(peer);
        } catch (RuntimeException | Error e) {
            closePorts();
            throw e;
        }
    }

    String port() {
        return port;
    }

    void silenceSecondUnit() {
        silent = true;
    }

    void restoreSecondUnit(int value) {
        second = value;
        silent = false;
    }

    void expectWrite(int unit, int value) throws InterruptedException {
        assertEquals(new Write(unit, value), writes.poll(5, TimeUnit.SECONDS));
    }

    private void serve() {
        // struct pollfd contains an int descriptor and two shorts (events and revents).
        ByteBuffer descriptor = ByteBuffer.allocateDirect(8).order(ByteOrder.nativeOrder());
        descriptor.putInt(0, master).putShort(4, (short) 1); // POLLIN
        ByteBuffer request = ByteBuffer.allocate(8);
        byte[] chunk = new byte[8];
        while (!stopping) {
            if (LIBC.poll(descriptor, new NativeLong(1), 100) == 0) {
                continue;
            }
            int count = LIBC.read(master, chunk, new NativeLong(request.remaining())).intValue();
            assertTrue(count > 0, "Serial peer closed");
            request.put(chunk, 0, count);
            if (!request.hasRemaining()) {
                respond(request.flip());
                request.clear();
            }
        }
        assertEquals(0, request.position(), "Truncated RTU request");
    }

    private void respond(ByteBuffer request) {
        int unit = Byte.toUnsignedInt(request.get());
        int function = Byte.toUnsignedInt(request.get());
        assertTrue(unit == 3 || unit == 7, "Unexpected unit " + unit);
        assertEquals(100, request.getShort());
        int data = Short.toUnsignedInt(request.getShort());
        assertEquals(crc(request.array()), request.order(ByteOrder.LITTLE_ENDIAN).getShort(), "RTU CRC");
        request.order(ByteOrder.BIG_ENDIAN);
        byte[] response;
        if (function == 3) {
            assertEquals(1, data);
            if (unit == 7 && silent) {
                return;
            }
            ByteBuffer reply = ByteBuffer.allocate(7);
            reply.put((byte) unit).put((byte) 3).put((byte) 2).putShort((short) (unit == 3 ? first : second));
            reply.order(ByteOrder.LITTLE_ENDIAN).putShort(crc(reply.array()));
            response = reply.array();
        } else {
            assertEquals(6, function);
            if (unit == 3) {
                first = data;
            } else {
                second = data;
            }
            response = request.array();
            writes.add(new Write(unit, data));
        }
        assertEquals(response.length, LIBC.write(master, response, new NativeLong(response.length)).intValue());
    }

    private static short crc(byte[] frame) {
        int crc = 0xffff;
        for (int i = 0; i < frame.length - 2; i++) {
            crc ^= Byte.toUnsignedInt(frame[i]);
            for (int bit = 0; bit < 8; bit++) {
                crc = (crc >>> 1) ^ ((crc & 1) == 0 ? 0 : 0xa001);
            }
        }
        return (short) crc;
    }

    private void closePorts() {
        LIBC.close(master);
        LIBC.close(slave);
    }

    @Override
    public void close() throws Exception {
        stopping = true;
        try {
            peer.get(5, TimeUnit.SECONDS);
            assertTrue(writes.isEmpty(), "Unexpected additional RTU write");
        } finally {
            closePorts();
        }
    }
}
