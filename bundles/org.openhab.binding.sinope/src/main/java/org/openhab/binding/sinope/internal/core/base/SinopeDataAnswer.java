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
package org.openhab.binding.sinope.internal.core.base;

import java.io.IOException;
import java.io.InputStream;
import java.nio.BufferUnderflowException;
import java.util.Arrays;

import org.openhab.binding.sinope.internal.core.appdata.SinopeAppData;
import org.openhab.binding.sinope.internal.util.ByteUtil;

/**
 * The Class SinopeDataAnswer.
 *
 * @author Pascal Larin - Initial contribution
 */
public abstract class SinopeDataAnswer extends SinopeAnswer {

    /** The Constant SEQ_SIZE. */
    protected static final int SEQ_SIZE = 4;

    /** The Constant STATUS_SIZE. */
    protected static final int STATUS_SIZE = 1;

    /** The Constant ATTEMPT_NBR_SIZE. */
    protected static final int ATTEMPT_NBR_SIZE = 1;

    /** The Constant MORE_SIZE. */
    protected static final int MORE_SIZE = 1;

    /** The Constant SRC_DEVICE_ID_SIZE. */
    protected static final int SRC_DEVICE_ID_SIZE = 4;

    /** The Constant APP_DATA_SIZE_SIZE. */
    protected static final int APP_DATA_SIZE_SIZE = 1;

    private static final int MIN_FRAME_DATA_SIZE = SEQ_SIZE + STATUS_SIZE + ATTEMPT_NBR_SIZE + MORE_SIZE
            + SRC_DEVICE_ID_SIZE + APP_DATA_SIZE_SIZE;

    private static final int APP_DATA_ID_SIZE = 4;
    private static final int APP_DATA_LEN_SIZE = 1;
    private static final byte STATUS_DATA_ANSWER = 0x0A;

    /** The app data. */
    private SinopeAppData appData;

    /**
     * Instantiates a new sinope data answer.
     *
     * @param r the r
     * @param appData the app data
     * @throws IOException Signals that an I/O exception has occurred.
     */
    public SinopeDataAnswer(InputStream r, SinopeAppData appData) throws IOException {
        this(r, appData, false);
    }

    /**
     * Instantiates a new sinope data answer.
     *
     * @param r the r
     * @param appData the app data
     * @param requireValueOnSuccess whether a successful final reply (status 0x0A, more 0x00) must include a nested
     *            value when {@code appData} declares an expected value length
     * @throws IOException Signals that an I/O exception has occurred.
     */
    protected SinopeDataAnswer(InputStream r, SinopeAppData appData, boolean requireValueOnSuccess) throws IOException {
        super(r);
        byte[] frameData = this.getFrameData();
        if (frameData.length < MIN_FRAME_DATA_SIZE) {
            throw new IOException("Truncated Sinope data answer: expected at least " + MIN_FRAME_DATA_SIZE
                    + " bytes, got " + frameData.length);
        }
        int appDataLength = frameData[MIN_FRAME_DATA_SIZE - 1] & 0xFF;
        if (frameData.length < MIN_FRAME_DATA_SIZE + appDataLength) {
            throw new IOException("Truncated Sinope app data: declared " + appDataLength + " bytes, available "
                    + (frameData.length - MIN_FRAME_DATA_SIZE));
        }
        byte[] data = getData();
        int expectedDataLength = appData.getExpectedDataLength();
        if (data.length > APP_DATA_ID_SIZE) {
            int nestedLength = data[APP_DATA_ID_SIZE] & 0xFF;
            if (data.length < APP_DATA_ID_SIZE + APP_DATA_LEN_SIZE + nestedLength) {
                throw new IOException("Truncated Sinope nested app data: declared " + nestedLength
                        + " bytes, available " + (data.length - APP_DATA_ID_SIZE - APP_DATA_LEN_SIZE));
            }
            if (expectedDataLength > 0 && nestedLength < expectedDataLength) {
                throw new IOException("Truncated Sinope app data value: expected at least " + expectedDataLength
                        + " bytes, got " + nestedLength);
            }
        } else if (requireValueOnSuccess && expectedDataLength > 0 && getStatus() == STATUS_DATA_ANSWER
                && getMore() == 0x00) {
            throw new IOException("Missing Sinope app data value: expected at least " + expectedDataLength + " bytes");
        }
        this.appData = appData;
        try {
            this.appData.read(data);
        } catch (BufferUnderflowException e) {
            throw new IOException("Malformed Sinope app data payload", e);
        }
    }

    /**
     * Gets the app data.
     *
     * @return the app data
     */
    public SinopeAppData getAppData() {
        return appData;
    }

    /**
     * Gets the seq.
     *
     * @return the seq
     */
    public byte[] getSeq() {
        byte[] b = this.getFrameData();
        return Arrays.copyOfRange(b, 0, SEQ_SIZE);
    }

    /**
     * Gets the status.
     *
     * @return the status
     */
    public byte getStatus() {
        byte[] b = this.getFrameData();
        return b[SEQ_SIZE];
    }

    /**
     * Gets the attempt nbr.
     *
     * @return the attempt nbr
     */
    public byte getAttemptNbr() {
        byte[] b = this.getFrameData();
        return b[SEQ_SIZE + STATUS_SIZE];
    }

    /**
     * Gets the more.
     *
     * @return the more
     */
    public byte getMore() {
        byte[] b = this.getFrameData();
        return b[SEQ_SIZE + STATUS_SIZE + ATTEMPT_NBR_SIZE];
    }

    /**
     * Gets the src device id.
     *
     * @return the src device id
     */
    public byte[] getSrcDeviceId() {
        byte[] b = this.getFrameData();
        int start = SEQ_SIZE + STATUS_SIZE + ATTEMPT_NBR_SIZE + MORE_SIZE;
        int end = start + SRC_DEVICE_ID_SIZE;
        return ByteUtil.reverse(Arrays.copyOfRange(b, start, end));
    }

    /**
     * Gets the data.
     *
     * @return the data
     */
    public byte[] getData() {
        byte[] b = this.getFrameData();
        int start = SEQ_SIZE + STATUS_SIZE + ATTEMPT_NBR_SIZE + MORE_SIZE + SRC_DEVICE_ID_SIZE;
        int end = start + 1 + (b[start] & 0xff);
        return Arrays.copyOfRange(b, start + 1, end);
    }

    /**
     * @see org.openhab.binding.sinope.internal.core.base.SinopeFrame#toString()
     */
    /*
     *
     *
     * @see ca.tulip.sinope.core.internal.SinopeFrame#toString()
     */
    @Override
    public String toString() {
        StringBuilder sb = new StringBuilder();
        sb.append(super.toString());
        sb.append(String.format("\nData: %s", ByteUtil.toString(getFrameData())));
        sb.append(String.format("\n\tSeq: %s", ByteUtil.toString(getSeq())));
        sb.append(String.format("\n\tStatus: 0x%02X ", getStatus()));
        sb.append(String.format("\n\tAttempt Nbr: 0x%02X ", getAttemptNbr()));
        sb.append(String.format("\n\tMore: 0x%02X ", getMore()));

        sb.append(String.format("\n\tSrcDeviceId: %s", ByteUtil.toString(getSrcDeviceId())));

        sb.append(appData);

        return sb.toString();
    }
}
