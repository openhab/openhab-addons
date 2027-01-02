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

import java.io.IOException;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;

/**
 * Simulates one WF-RAC module: account formats V1/V2/aws, state, legacy byte 12.
 *
 * @author Thomas May - Initial contribution
 */
@NonNullByDefault
class FakeUnit implements WfracTransport {
    static final String MAC = "AABBCCFFFFFF";

    String mcu = "131";
    String wireless = "010";
    boolean legacyBus;
    boolean httpsRefusal;
    /** WF-RAC-HTTPS 025/200: no new accounts (result 2), getAirconStat result 1, writes only as "aws". */
    boolean awsOnly;
    int c2 = 0x09, c3 = 0x07, c4 = 44, c11 = 0, c12 = 0x01;
    @Nullable
    Double energy = 1.0;
    boolean fail;
    List<String> accounts = new ArrayList<>(List.of("app-uuid"));
    final List<JsonObject> log = new ArrayList<>();
    final List<byte[]> sets = new ArrayList<>();

    boolean v2() {
        int m = Integer.parseInt(mcu);
        return (m >= 140 && m <= 199) || (m >= 220 && m <= 299);
    }

    static JsonObject result(int code) {
        JsonObject o = new JsonObject();
        o.addProperty("result", code);
        return o;
    }

    @Override
    public JsonObject post(String command, JsonObject body, int timeoutMs) throws IOException {
        if (fail) {
            throw new IOException("unit unreachable");
        }
        log.add(body.deepCopy());
        String cmd = body.get("command").getAsString();
        JsonObject contents = body.has("contents") ? body.getAsJsonObject("contents") : new JsonObject();
        String apiVer = body.get("apiVer").getAsString();
        String op = body.get("operatorId").getAsString();
        switch (cmd) {
            case "getDeviceInfo": {
                JsonObject r = result(0);
                JsonObject c = new JsonObject();
                c.addProperty("airconId", MAC);
                c.addProperty("macAddress", MAC);
                r.add("contents", c);
                return r;
            }
            case "getAirconStat": {
                if (!"1.0".equals(apiVer)) {
                    throw new AssertionError("getAirconStat must use apiVer 1.0");
                }
                JsonObject r = result(awsOnly ? 1 : 0);
                JsonObject c = new JsonObject();
                c.addProperty("airconId", MAC);
                c.addProperty("airconStat", stateBlob(c2, c3, c4, 0, c11, c12, energy));
                c.addProperty("firmType", "WF-RAC");
                JsonObject w = new JsonObject();
                w.addProperty("firmVer", wireless);
                c.add("wireless", w);
                JsonObject m = new JsonObject();
                m.addProperty("firmVer", mcu);
                c.add("mcu", m);
                JsonArray rl = new JsonArray();
                accounts.forEach(rl::add);
                c.add("remoteList", rl);
                c.addProperty("numOfAccount", accounts.size());
                r.add("contents", c);
                return r;
            }
            default:
        }
        if (awsOnly && ("updateAccountInfo".equals(cmd) || "deleteAccountInfo".equals(cmd))) {
            return result(2);
        }
        if (v2() && !("2.0".equals(apiVer) && MAC.equals(op))) {
            return result(httpsRefusal && "setAirconStat".equals(cmd) ? 2 : 20);
        }
        if (!v2() && !"1.0".equals(apiVer)) {
            return result(20);
        }
        switch (cmd) {
            case "updateAccountInfo": {
                String acc = contents.get("accountId").getAsString();
                if (!accounts.contains(acc)) {
                    accounts.add(acc);
                }
                return result(0);
            }
            case "deleteAccountInfo":
                accounts.remove(contents.get("accountId").getAsString());
                return result(0);
            case "setAirconStat": {
                if (v2()) {
                    if (!body.has("opemode") || body.get("opemode").getAsInt() != 0) {
                        throw new AssertionError("V2 setAirconStat without opemode 0");
                    }
                } else if (awsOnly) {
                    if (!"aws".equals(op)) {
                        return result(2);
                    }
                } else if (!accounts.contains(op)) {
                    return result(2);
                }
                byte[] raw = Base64.getDecoder().decode(contents.get("airconStat").getAsString());
                int[] rcv = new int[raw.length - 25];
                for (int i = 0; i < rcv.length; i++) {
                    rcv[i] = raw[25 + i] & 0xFF;
                }
                byte[] cmdHalf = new byte[25];
                System.arraycopy(raw, 0, cmdHalf, 0, 25);
                sets.add(cmdHalf);
                c2 = (rcv[2] & 0x3D) | (rcv[2] & 0x40) | ((rcv[2] & 0x40) != 0 ? 0 : 0x80);
                c3 = rcv[3];
                c4 = rcv[4];
                if (!legacyBus) {
                    c11 = rcv[11];
                    c12 = rcv[12] != 0 ? rcv[12] : 0x02;
                }
                return result(0);
            }
            default:
                return result(99);
        }
    }

    List<JsonObject> commands(String name) {
        List<JsonObject> out = new ArrayList<>();
        for (JsonObject b : log) {
            if (name.equals(b.get("command").getAsString())) {
                out.add(b);
            }
        }
        return out;
    }

    @Nullable
    JsonObject last(String name) {
        List<JsonObject> l = commands(name);
        return l.isEmpty() ? null : l.get(l.size() - 1);
    }

    /** A getAirconStat state blob: 18-byte state block + tagged value segment. */
    static String stateBlob(int c2, int c3, int c4, int c6, int c11, int c12, @Nullable Double energy) {
        List<Integer> b = new ArrayList<>();
        for (int i = 0; i < 21; i++) {
            b.add(0);
        }
        int[] block = new int[18];
        block[2] = c2;
        block[3] = c3;
        block[4] = c4;
        block[6] = c6;
        block[11] = c11;
        block[12] = c12;
        for (int v : block) {
            b.add(v);
        }
        b.add(0);
        int[] segs = { 0x80, 0x20, 0x9A, 0x00, 0x80, 0x10, 0x40, 0x00 };
        for (int v : segs) {
            b.add(v);
        }
        if (energy != null) {
            int raw = (int) (energy / 0.25);
            b.add(0x94);
            b.add(0x10);
            b.add(raw & 0xFF);
            b.add(raw >> 8);
        }
        b.add(0);
        b.add(0);
        byte[] out = new byte[b.size()];
        for (int i = 0; i < out.length; i++) {
            out[i] = (byte) (int) b.get(i);
        }
        return Base64.getEncoder().encodeToString(out);
    }
}
