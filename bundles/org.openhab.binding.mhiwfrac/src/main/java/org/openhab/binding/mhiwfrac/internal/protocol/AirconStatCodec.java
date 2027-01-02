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
package org.openhab.binding.mhiwfrac.internal.protocol;

import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;

/**
 * Decoding and encoding of the airconStat blob.
 *
 * <pre>
 * airconStat byte layout (after b64 decode, offset = arr[18]*4 + 21):
 *   c[0]  model number (&amp; 0x7F)
 *   c[2]  power (bit0), mode (bits 3-5, &amp; 0x3C), vaneUD msb (bits 6-7)
 *   c[3]  fan (bits 0-3), vaneUD lsb (bits 4-7)
 *   c[4]  preset temp * 2
 *   c[6]  error code (&amp; 0x7F, bit7 = M-code)
 *   c[10] vacant (bit0)
 *   c[11] vane LR position (bits 0-4)
 *   c[12] vane LR enable (bits 0-1), 3D auto (bits 2-3)
 * Value segment (c+19 to end-2): 4-byte blocks [tag, marker, b2, b3]
 *   80 20 xx --  indoor temp,  xx indexes INDOOR_TEMP
 *   80 10 xx --  outdoor temp, xx indexes OUTDOOR_TEMP
 *   94 10 lo hi  electric value, (hi &lt;&lt; 8 | lo) * 0.25 kWh
 * </pre>
 *
 * The temperature tables, the CRC16-CCITT and the encoding and decoding are derived from {@code rac_parser.py} of
 * Mitsubishi-WF-RAC-Integration (MIT licence, Copyright (c) 2022 jeatheak, Copyright (c) 2026 blues-sechseck); see
 * the NOTICE file.
 *
 * @author Thomas May - Initial contribution
 */
@NonNullByDefault
public final class AirconStatCodec {
    private static final double SETPOINT_MIN = 18.0;
    private static final double SETPOINT_MAX = 30.0;

    private static final String[] HORIZONTAL_NAMES = { "left", "left_mid", "center", "right_mid", "right", "wide",
            "spot" };

    private static final double[] INDOOR_TEMP = { -30.0, -30.0, -30.0, -30.0, -30.0, -30.0, -30.0, -30.0, -30.0, -30.0,
            -30.0, -30.0, -30.0, -30.0, -30.0, -30.0, -29.0, -28.0, -27.0, -26.0, -25.0, -24.0, -23.0, -22.5, -22.0,
            -21.0, -20.0, -19.5, -19.0, -18.0, -17.5, -17.0, -16.5, -16.0, -15.0, -14.5, -14.0, -13.5, -13.0, -12.5,
            -12.0, -11.5, -11.0, -10.5, -10.0, -9.5, -9.0, -8.6, -8.3, -8.0, -7.5, -7.0, -6.5, -6.0, -5.6, -5.3, -5.0,
            -4.5, -4.0, -3.6, -3.3, -3.0, -2.6, -2.3, -2.0, -1.6, -1.3, -1.0, -0.5, 0.0, 0.3, 0.6, 1.0, 1.3, 1.6, 2.0,
            2.3, 2.6, 3.0, 3.2, 3.5, 3.7, 4.0, 4.3, 4.6, 5.0, 5.3, 5.6, 6.0, 6.3, 6.6, 7.0, 7.2, 7.5, 7.7, 8.0, 8.3,
            8.6, 9.0, 9.2, 9.5, 9.7, 10.0, 10.3, 10.6, 11.0, 11.2, 11.5, 11.7, 12.0, 12.3, 12.6, 13.0, 13.2, 13.5, 13.7,
            14.0, 14.2, 14.5, 14.7, 15.0, 15.3, 15.6, 16.0, 16.2, 16.5, 16.7, 17.0, 17.2, 17.5, 17.7, 18.0, 18.2, 18.5,
            18.7, 19.0, 19.2, 19.5, 19.7, 20.0, 20.2, 20.5, 20.7, 21.0, 21.2, 21.5, 21.7, 22.0, 22.2, 22.5, 22.7, 23.0,
            23.2, 23.5, 23.7, 24.0, 24.2, 24.5, 24.7, 25.0, 25.2, 25.5, 25.7, 26.0, 26.2, 26.5, 26.7, 27.0, 27.2, 27.5,
            27.7, 28.0, 28.2, 28.5, 28.7, 29.0, 29.2, 29.5, 29.7, 30.0, 30.2, 30.5, 30.7, 31.0, 31.3, 31.6, 32.0, 32.2,
            32.5, 32.7, 33.0, 33.2, 33.5, 33.7, 34.0, 34.2, 34.5, 34.7, 35.0, 35.3, 35.6, 36.0, 36.2, 36.5, 36.7, 37.0,
            37.2, 37.5, 37.7, 38.0, 38.3, 38.6, 39.0, 39.2, 39.5, 39.7, 40.0, 40.3, 40.6, 41.0, 41.2, 41.5, 41.7, 42.0,
            42.3, 42.6, 43.0, 43.2, 43.5, 43.7, 44.0, 44.3, 44.6, 45.0, 45.3, 45.6, 46.0, 46.2, 46.5, 46.7, 47.0, 47.3,
            47.6, 48.0, 48.3, 48.6, 49.0, 49.3, 49.6, 50.0, 50.3, 50.6, 51.0, 51.3, 51.6, 52.0 };

    private static final double[] OUTDOOR_TEMP = { -50.0, -50.0, -50.0, -50.0, -50.0, -48.9, -46.0, -44.0, -42.0, -41.0,
            -39.0, -38.0, -37.0, -36.0, -35.0, -34.0, -33.0, -32.0, -31.0, -30.0, -29.0, -28.5, -28.0, -27.0, -26.0,
            -25.5, -25.0, -24.0, -23.5, -23.0, -22.5, -22.0, -21.5, -21.0, -20.5, -20.0, -19.5, -19.0, -18.5, -18.0,
            -17.5, -17.0, -16.5, -16.0, -15.5, -15.0, -14.6, -14.3, -14.0, -13.5, -13.0, -12.6, -12.3, -12.0, -11.5,
            -11.0, -10.6, -10.3, -10.0, -9.6, -9.3, -9.0, -8.6, -8.3, -8.0, -7.6, -7.3, -7.0, -6.6, -6.3, -6.0, -5.6,
            -5.3, -5.0, -4.6, -4.3, -4.0, -3.7, -3.5, -3.2, -3.0, -2.6, -2.3, -2.0, -1.7, -1.5, -1.2, -1.0, -0.6, -0.3,
            0.0, 0.2, 0.5, 0.7, 1.0, 1.3, 1.6, 2.0, 2.2, 2.5, 2.7, 3.0, 3.2, 3.5, 3.7, 4.0, 4.2, 4.5, 4.7, 5.0, 5.2,
            5.5, 5.7, 6.0, 6.2, 6.5, 6.7, 7.0, 7.2, 7.5, 7.7, 8.0, 8.2, 8.5, 8.7, 9.0, 9.2, 9.5, 9.7, 10.0, 10.2, 10.5,
            10.7, 11.0, 11.2, 11.5, 11.7, 12.0, 12.2, 12.5, 12.7, 13.0, 13.2, 13.5, 13.7, 14.0, 14.2, 14.4, 14.6, 14.8,
            15.0, 15.2, 15.5, 15.7, 16.0, 16.2, 16.5, 16.7, 17.0, 17.2, 17.5, 17.7, 18.0, 18.2, 18.5, 18.7, 19.0, 19.2,
            19.4, 19.6, 19.8, 20.0, 20.2, 20.5, 20.7, 21.0, 21.2, 21.5, 21.7, 22.0, 22.2, 22.5, 22.7, 23.0, 23.2, 23.5,
            23.7, 24.0, 24.2, 24.5, 24.7, 25.0, 25.2, 25.5, 25.7, 26.0, 26.2, 26.5, 26.7, 27.0, 27.2, 27.5, 27.7, 28.0,
            28.2, 28.5, 28.7, 29.0, 29.2, 29.5, 29.7, 30.0, 30.2, 30.5, 30.7, 31.0, 31.3, 31.6, 32.0, 32.2, 32.5, 32.7,
            33.0, 33.2, 33.5, 33.7, 34.0, 34.3, 34.6, 35.0, 35.2, 35.5, 35.7, 36.0, 36.3, 36.6, 37.0, 37.2, 37.5, 37.7,
            38.0, 38.3, 38.6, 39.0, 39.3, 39.6, 40.0, 40.3, 40.6, 41.0, 41.3, 41.6, 42.0, 42.3, 42.6, 43.0 };

    private AirconStatCodec() {
    }

    /** Decodes a state blob; {@code null} if it is too short or malformed. */
    public static @Nullable AirconState decode(@Nullable String airconStatB64) {
        if (airconStatB64 == null || airconStatB64.isEmpty()) {
            return null;
        }
        byte[] data;
        try {
            data = Base64.getDecoder().decode(airconStatB64.trim());
        } catch (IllegalArgumentException e) {
            return null;
        }
        int[] arr = unsigned(data);
        if (arr.length < 22) {
            return null;
        }
        int start = arr[18] * 4 + 21;
        if (start + 18 > arr.length) {
            return null;
        }
        int[] c = new int[18];
        System.arraycopy(arr, start, c, 0, 18);

        AirconState s = new AirconState();
        s.power = (c[2] & 0x01) != 0;
        s.mode = readMode(c[2] & 0x3C);
        s.fan = readFan(c[3] & 0x0F);
        s.targetTemperature = c[4] / 2.0;
        if ((c[2] & 0xC0) == 0x40) {
            s.vaneVertical = "auto";
        } else {
            switch (c[3] & 0xF0) {
                case 0x00 -> s.vaneVertical = "high";
                case 0x10 -> s.vaneVertical = "up_mid";
                case 0x20 -> s.vaneVertical = "middle";
                case 0x30 -> s.vaneVertical = "down_mid";
                default -> s.vaneVertical = "auto";
            }
        }
        int lrEnable = c[12] & 0x03;
        int lrPos = c[11] & 0x1F;
        if (lrEnable == 0x01) {
            s.vaneHorizontal = "auto";
        } else {
            s.vaneHorizontal = lrPos < HORIZONTAL_NAMES.length ? HORIZONTAL_NAMES[lrPos] : "center";
        }
        s.auto3d = (c[12] & 0x0C) == 0x04;
        int error = c[6] & 0x7F;
        if ((c[6] & 0x80) != 0) {
            s.errorCode = String.format(Locale.ROOT, "M%02d", error);
        } else {
            s.errorCode = error == 0 ? "00" : "E" + error;
        }
        s.modelNr = c[0] & 0x7F;
        s.vacant = (c[10] & 0x01) != 0;
        s.byte12 = c[12];

        // value segment: arr[start+19 .. len-2)
        int segStart = start + 19;
        int segEnd = arr.length - 2;
        if (segStart < segEnd) {
            for (int i = segStart; i + 3 < segEnd; i += 4) {
                int tag = arr[i];
                int marker = arr[i + 1];
                int b2 = arr[i + 2];
                int b3 = arr[i + 3];
                if (tag == 0x80 && marker == 0x10) {
                    s.outdoorTemperature = OUTDOOR_TEMP[b2];
                } else if (tag == 0x80 && marker == 0x20) {
                    s.indoorTemperature = INDOOR_TEMP[b2];
                } else if (tag == 0x94 && marker == 0x10) {
                    s.energyRunKwh = Math.round(((b3 << 8) + b2) * 0.25 * 100.0) / 100.0;
                }
            }
        }
        return s;
    }

    private static String readMode(int raw) {
        return switch (raw) {
            case 0x08 -> "cool";
            case 0x10 -> "heat";
            case 0x0C -> "fan_only";
            case 0x04 -> "dry";
            default -> "auto";
        };
    }

    private static String readFan(int raw) {
        return switch (raw) {
            case 0x00 -> "quiet";
            case 0x01 -> "low";
            case 0x02 -> "medium";
            case 0x06, 0x0E -> "high";
            default -> "auto";
        };
    }

    /**
     * Builds the setAirconStat blob (command half + receive half, 25 bytes each) from a full set of
     * values. Encoding follows jeatheak/Mitsubishi-WF-RAC-Integration rac_parser.py.
     *
     * @param s values to send; all of power, mode, fan, vanes, target temperature and 3D auto are used
     * @return base64 airconStat (airconId must be added by the caller)
     */
    public static String encode(AirconState s) {
        int[] stat = { 0, 0, 0, 0, 0, 255, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0 };
        int[] rcv = { 0, 0, 0, 0, 0, 255, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0 };

        if (s.power) {
            stat[2] |= 0x03;
            rcv[2] |= 0x01;
        } else {
            stat[2] |= 0x02;
        }

        String mode = lower(s.mode, "auto");
        switch (mode) {
            case "cool" -> {
                stat[2] |= 0x28;
                rcv[2] |= 0x08;
            }
            case "heat" -> {
                stat[2] |= 0x30;
                rcv[2] |= 0x10;
            }
            case "fan_only", "fan" -> {
                stat[2] |= 0x2C;
                rcv[2] |= 0x0C;
            }
            case "dry" -> {
                stat[2] |= 0x24;
                rcv[2] |= 0x04;
            }
            default -> stat[2] |= 0x20;
        }

        switch (lower(s.fan, "auto")) {
            case "quiet" -> {
                stat[3] |= 0x08;
                rcv[3] |= 0x00;
            }
            case "low" -> {
                stat[3] |= 0x09;
                rcv[3] |= 0x01;
            }
            case "medium" -> {
                stat[3] |= 0x0A;
                rcv[3] |= 0x02;
            }
            case "high" -> {
                stat[3] |= 0x0E;
                rcv[3] |= 0x06;
            }
            default -> {
                stat[3] |= 0x0F;
                rcv[3] |= 0x07;
            }
        }

        String ud = lower(s.vaneVertical, "auto");
        switch (ud) {
            case "high" -> {
                stat[2] |= 0x80;
                stat[3] |= 0x80;
            }
            case "up_mid" -> {
                stat[2] |= 0x80;
                stat[3] |= 0x90;
                rcv[3] |= 0x10;
            }
            case "middle" -> {
                stat[2] |= 0x80;
                stat[3] |= 0xA0;
                rcv[3] |= 0x20;
            }
            case "down_mid" -> {
                stat[2] |= 0x80;
                stat[3] |= 0xB0;
                rcv[3] |= 0x30;
            }
            default -> {
                stat[2] |= 0xC0;
                stat[3] |= 0x80;
                rcv[2] |= 0x40;
            }
        }

        String lr = lower(s.vaneHorizontal, "auto");
        int lrIndex = indexOf(HORIZONTAL_NAMES, lr);
        if (lrIndex >= 0) {
            stat[12] |= 0x02;
            stat[11] |= 0x10 + lrIndex;
            rcv[11] |= lrIndex;
        } else {
            stat[12] |= 0x03;
            stat[11] |= 0x10;
            rcv[12] |= 0x01;
        }

        double t = setpoint(s.targetTemperature);
        if ("fan_only".equals(mode) || "fan".equals(mode)) {
            t = 25.0;
        }
        stat[4] |= (int) (t / 0.5) + 128;
        rcv[4] |= (int) (t / 0.5);

        // Command byte 12: 0x0C = on, 0x08 = off (0x08 marks the field as set). Receive byte 12: 0x04 = on.
        stat[12] |= s.auto3d ? 0x0C : 0x08;
        if (s.auto3d) {
            rcv[12] |= 0x04;
        }

        int[] cmd = withCrc(stat);
        int[] rc = withCrc(rcv);
        byte[] out = new byte[cmd.length + rc.length];
        for (int i = 0; i < cmd.length; i++) {
            out[i] = (byte) cmd[i];
        }
        for (int i = 0; i < rc.length; i++) {
            out[cmd.length + i] = (byte) rc[i];
        }
        return Base64.getEncoder().encodeToString(out);
    }

    /** Rounds to the nearest 0.5 °C (half to even, as Python's round) and clamps to 18..30. */
    public static double setpoint(double value) {
        double t = Math.rint(value * 2) / 2;
        return Math.min(Math.max(t, SETPOINT_MIN), SETPOINT_MAX);
    }

    static int crc16ccitt(int[] data) {
        int crc = 0xFFFF;
        for (int raw : data) {
            int b = raw > 127 ? raw - 256 : raw;
            for (int i = 0; i < 8; i++) {
                int z = (crc >> 15) & 1;
                int z2 = (b >> (7 - i)) & 1;
                crc = (crc << 1) & 0xFFFF;
                if ((z2 ^ z) != 0) {
                    crc ^= 0x1021;
                }
            }
        }
        return crc & 0xFFFF;
    }

    private static int[] withCrc(int[] b) {
        int[] r = new int[b.length + 7];
        System.arraycopy(b, 0, r, 0, b.length);
        int[] tail = { 1, 255, 255, 255, 255 };
        System.arraycopy(tail, 0, r, b.length, 5);
        int[] forCrc = new int[b.length + 5];
        System.arraycopy(r, 0, forCrc, 0, forCrc.length);
        int crc = crc16ccitt(forCrc);
        r[b.length + 5] = crc & 0xFF;
        r[b.length + 6] = (crc >> 8) & 0xFF;
        return r;
    }

    /** Byte-level view of a state blob (for the raw debug channel). */
    public static Map<String, Object> debugBlob(String airconStatB64) {
        Map<String, Object> out = new LinkedHashMap<>();
        int[] arr;
        try {
            arr = unsigned(Base64.getDecoder().decode(airconStatB64.trim()));
        } catch (RuntimeException e) {
            out.put("error", "undecodable: " + e.getMessage());
            return out;
        }
        out.put("length", arr.length);
        out.put("hex", hex(arr, 0, arr.length));
        if (arr.length >= 22) {
            int start = arr[18] * 4 + 21;
            out.put("block_offset", start);
            out.put("block", hex(arr, Math.min(start, arr.length), Math.min(start + 18, arr.length)));
            List<String> segs = new ArrayList<>();
            int segStart = start + 19;
            int segEnd = arr.length - 2;
            for (int i = segStart; i < segEnd; i += 4) {
                segs.add(hex(arr, i, Math.min(i + 4, segEnd)));
            }
            out.put("segments", segs);
        }
        return out;
    }

    private static String hex(int[] a, int from, int to) {
        StringBuilder sb = new StringBuilder();
        for (int i = from; i < to; i++) {
            if (sb.length() > 0) {
                sb.append(' ');
            }
            sb.append(String.format(Locale.ROOT, "%02X", a[i]));
        }
        return sb.toString();
    }

    private static int[] unsigned(byte[] data) {
        int[] arr = new int[data.length];
        for (int i = 0; i < data.length; i++) {
            arr[i] = data[i] & 0xFF;
        }
        return arr;
    }

    private static String lower(@Nullable String v, String dflt) {
        return v == null ? dflt : v.trim().toLowerCase(Locale.ROOT);
    }

    private static int indexOf(String[] arr, String v) {
        for (int i = 0; i < arr.length; i++) {
            if (arr[i].equals(v)) {
                return i;
            }
        }
        return -1;
    }
}
