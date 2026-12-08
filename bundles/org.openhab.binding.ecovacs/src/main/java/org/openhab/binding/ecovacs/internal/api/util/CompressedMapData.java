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
package org.openhab.binding.ecovacs.internal.api.util;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.util.Arrays;
import java.util.Base64;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.tukaani.xz.LZMAInputStream;

import io.airlift.compress.MalformedInputException;
import io.airlift.compress.zstd.ZstdDecompressor;

/**
 * Decodes the Base64 encoded, compressed map data sent by the device.
 *
 * The data is either a Zstandard frame or LZMA data with a shortened header: one properties byte, the 32 bit
 * dictionary size and the 32 bit uncompressed size (instead of the usual 64 bit size).
 *
 * @author Andreas Rothstein - Initial contribution
 */
@NonNullByDefault
public final class CompressedMapData {
    private static final int MAX_SIZE = 4 * 1024 * 1024;
    private static final byte[] ZSTD_MAGIC = { 0x28, (byte) 0xb5, 0x2f, (byte) 0xfd };

    private CompressedMapData() {
    }

    public static byte[] decode(String encoded) throws DataParsingException {
        try {
            byte[] data = Base64.getDecoder().decode(encoded);
            if (data.length >= 4 && Arrays.equals(data, 0, 4, ZSTD_MAGIC, 0, 4)) {
                return decodeZstd(data);
            }
            return decodeLzma(data);
        } catch (IllegalArgumentException | IOException | MalformedInputException e) {
            throw new DataParsingException(e);
        }
    }

    private static byte[] decodeZstd(byte[] data) throws DataParsingException {
        long size = ZstdDecompressor.getDecompressedSize(data, 0, data.length);
        if (size > MAX_SIZE) {
            throw new DataParsingException("Invalid decompressed map data size " + size);
        }
        // the frame header may omit the size
        byte[] result = new byte[size >= 0 ? (int) size : MAX_SIZE];
        int length = new ZstdDecompressor().decompress(data, 0, data.length, result, 0, result.length);
        return Arrays.copyOf(result, length);
    }

    private static byte[] decodeLzma(byte[] data) throws IOException, DataParsingException {
        if (data.length < 9) {
            throw new DataParsingException("LZMA map data too short");
        }
        int propertiesByte = data[0] & 0xff;
        int dictionarySize = readInt(data, 1);
        long size = readInt(data, 5) & 0xffffffffL;
        if (size > MAX_SIZE) {
            throw new DataParsingException("Invalid decompressed map data size " + size);
        }
        ByteArrayInputStream input = new ByteArrayInputStream(data, 9, data.length - 9);
        try (LZMAInputStream lzma = new LZMAInputStream(input, size, (byte) propertiesByte, dictionarySize)) {
            return lzma.readAllBytes();
        }
    }

    private static int readInt(byte[] data, int offset) {
        return (data[offset] & 0xff) | (data[offset + 1] & 0xff) << 8 | (data[offset + 2] & 0xff) << 16
                | (data[offset + 3] & 0xff) << 24;
    }
}
