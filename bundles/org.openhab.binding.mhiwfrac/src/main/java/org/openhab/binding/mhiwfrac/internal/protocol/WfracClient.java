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
import java.util.List;
import java.util.Set;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

/**
 * Builds WF-RAC command bodies for one unit.
 *
 * <pre>
 * Body: {"apiVer":"1.0","command":"...","deviceId":"...","operatorId":"...","timestamp":unix[,"contents":{...}]}
 * V2:   setAirconStat / updateAccountInfo / deleteAccountInfo with apiVer "2.0", the unit's MAC as
 *       operatorId (and accountId), setAirconStat additionally "opemode": 0. Reads stay V1.
 * AWS:  setAirconStat with operatorId "aws" (units that take no account).
 * </pre>
 *
 * @author Thomas May - Initial contribution
 */
@NonNullByDefault
public class WfracClient {
    public static final String API_VERSION = "1.0";
    public static final String API_VERSION_V2 = "2.0";
    public static final String AWS_OPERATOR_ID = "aws";
    static final Set<String> V2_COMMANDS = Set.of("setAirconStat", "updateAccountInfo", "deleteAccountInfo");
    /** Registration answers that can mean "wrong account format" (10 internal error, 20 update required). */
    public static final Set<Integer> FORMAT_REFUSALS = Set.of(10, 20);
    /** setAirconStat answers meaning "not accepted under this account". */
    public static final Set<Integer> WRITE_REFUSALS = Set.of(2, 20);

    private final Logger logger = LoggerFactory.getLogger(WfracClient.class);
    private final WfracTransport transport;
    // set by WfracDevice, which serialises the requests; volatile for its getters read without the lock
    private volatile String deviceId;
    private volatile String operatorId;
    private volatile AccountMode accountMode = AccountMode.V1;
    private volatile String mac = "";
    private volatile int timeoutMs;

    public WfracClient(WfracTransport transport, String deviceId, String operatorId, int timeoutMs) {
        this.transport = transport;
        this.deviceId = deviceId;
        this.operatorId = operatorId;
        this.timeoutMs = timeoutMs;
    }

    void setDeviceId(String deviceId) {
        this.deviceId = deviceId;
    }

    String operatorId() {
        return operatorId;
    }

    void setOperatorId(String operatorId) {
        this.operatorId = operatorId;
    }

    AccountMode accountMode() {
        return accountMode;
    }

    void setAccountMode(AccountMode accountMode) {
        this.accountMode = accountMode;
    }

    void setMac(String mac) {
        this.mac = mac;
    }

    void setTimeoutMs(int timeoutMs) {
        this.timeoutMs = timeoutMs;
    }

    /** The format that can really be sent: V2 needs the MAC to put in it. */
    AccountMode effectiveMode(@Nullable AccountMode requested) {
        AccountMode mode = requested != null ? requested : accountMode;
        if (mode == AccountMode.V2 && mac.isEmpty()) {
            logger.debug("Account management V2 requested but MAC unknown; sending V1 format");
            return AccountMode.V1;
        }
        return mode;
    }

    private JsonObject post(String command, @Nullable JsonObject contents, @Nullable AccountMode requested)
            throws IOException {
        AccountMode mode = effectiveMode(requested);
        boolean v2 = V2_COMMANDS.contains(command) && mode == AccountMode.V2;
        String op;
        if (v2) {
            op = mac;
        } else if ("setAirconStat".equals(command) && mode == AccountMode.AWS) {
            op = AWS_OPERATOR_ID;
        } else {
            op = operatorId;
        }
        JsonObject body = new JsonObject();
        body.addProperty("apiVer", v2 ? API_VERSION_V2 : API_VERSION);
        body.addProperty("command", command);
        body.addProperty("deviceId", deviceId);
        body.addProperty("operatorId", op);
        body.addProperty("timestamp", System.currentTimeMillis() / 1000);
        if (v2 && "setAirconStat".equals(command)) {
            body.addProperty("opemode", 0);
        }
        if (contents != null) {
            body.add("contents", contents);
        }
        JsonObject result = transport.post(command, body, timeoutMs);
        Integer code = resultCode(result);
        if (code != null && code != 0) {
            // Refusals are handled by the callers; WF-RAC-HTTPS answers every read with result 1.
            logger.debug("Non-zero result for {}: {}", command, code);
        }
        return result;
    }

    public JsonObject getDeviceInfo() throws IOException {
        return post("getDeviceInfo", null, null);
    }

    public JsonObject getStatus() throws IOException {
        return post("getAirconStat", null, null);
    }

    private String accountId(@Nullable AccountMode mode) {
        return effectiveMode(mode) == AccountMode.V2 ? mac : operatorId;
    }

    public JsonObject updateAccount(String airconId, String timezone, @Nullable AccountMode requested)
            throws IOException {
        AccountMode mode = effectiveMode(requested);
        String accountId = accountId(mode);
        logger.debug("Registering accountId={} on airconId={} (account management {})", accountId, airconId, mode.id());
        JsonObject c = new JsonObject();
        c.addProperty("accountId", accountId);
        c.addProperty("airconId", airconId);
        c.addProperty("remote", 0);
        c.addProperty("timezone", timezone);
        return post("updateAccountInfo", c, mode);
    }

    /** Result of {@link #register}. */
    public static final class Registration {
        public final @Nullable Integer code;
        public final AccountMode mode;
        public final boolean fallback;

        Registration(@Nullable Integer code, AccountMode mode, boolean fallback) {
            this.code = code;
            this.mode = mode;
            this.fallback = fallback;
        }
    }

    /** Registers in the configured format; on a format refusal tries the other one once. */
    public Registration register(String airconId, String timezone) throws IOException {
        AccountMode first = effectiveMode(null);
        if (first == AccountMode.AWS) {
            first = AccountMode.V1;
        }
        Integer result = resultCode(updateAccount(airconId, timezone, first));
        if (result == null || !FORMAT_REFUSALS.contains(result)) {
            return new Registration(result, first, false);
        }
        AccountMode other = first == AccountMode.V2 ? AccountMode.V1 : AccountMode.V2;
        if (other == AccountMode.V2 && mac.isEmpty()) {
            logger.debug("Registration refused with result {}; MAC unknown, cannot try V2", result);
            return new Registration(result, first, false);
        }
        logger.debug("Registration as {} refused with result {}; trying {} once", first.id(), result, other.id());
        Integer result2 = resultCode(updateAccount(airconId, timezone, other));
        if (result2 != null && result2 == 0) {
            accountMode = other;
            return new Registration(result2, other, true);
        }
        return new Registration(result, first, false);
    }

    public JsonObject deleteAccount(String airconId) throws IOException {
        AccountMode mode = effectiveMode(null);
        JsonObject c = new JsonObject();
        c.addProperty("accountId", accountId(mode));
        c.addProperty("airconId", airconId);
        return post("deleteAccountInfo", c, mode);
    }

    public JsonObject setStatus(String airconId, String airconStatB64) throws IOException {
        JsonObject c = new JsonObject();
        c.addProperty("airconId", airconId);
        c.addProperty("airconStat", airconStatB64);
        return post("setAirconStat", c, null);
    }

    public static JsonObject contents(@Nullable JsonObject raw) {
        if (raw == null) {
            return new JsonObject();
        }
        JsonElement c = raw.get("contents");
        return c != null && c.isJsonObject() ? c.getAsJsonObject() : raw;
    }

    public static @Nullable Integer resultCode(@Nullable JsonObject raw) {
        if (raw == null) {
            return null;
        }
        JsonElement r = raw.get("result");
        if (r == null || !r.isJsonPrimitive()) {
            return null;
        }
        try {
            return (int) Double.parseDouble(r.getAsString());
        } catch (NumberFormatException e) {
            return null;
        }
    }

    public static String str(@Nullable JsonObject o, String key) {
        JsonElement e = o == null ? null : o.get(key);
        return e != null && e.isJsonPrimitive() ? e.getAsString() : "";
    }

    private static String sectionVer(JsonObject c, String key) {
        JsonElement e = c.get(key);
        if (e != null && e.isJsonObject()) {
            return str(e.getAsJsonObject(), "firmVer");
        }
        return "";
    }

    public static Firmware firmware(JsonObject raw) {
        JsonObject c = contents(raw);
        return new Firmware(str(c, "firmType"), sectionVer(c, "wireless"), sectionVer(c, "mcu"));
    }

    /** MAC from a getDeviceInfo answer (macAddress, falls back to airconId). */
    public static String mac(JsonObject raw) {
        JsonObject c = contents(raw);
        String m = str(c, "macAddress");
        return m.isEmpty() ? str(c, "airconId") : m;
    }

    public static String airconId(JsonObject raw) {
        return str(contents(raw), "airconId");
    }

    /** Trimmed non-empty remoteList entries of a getAirconStat answer. */
    public static List<String> remoteList(JsonObject raw) {
        List<String> out = new ArrayList<>();
        JsonElement e = contents(raw).get("remoteList");
        if (e != null && e.isJsonArray()) {
            JsonArray a = e.getAsJsonArray();
            for (JsonElement x : a) {
                if (x != null && x.isJsonPrimitive() && !x.getAsString().trim().isEmpty()) {
                    out.add(x.getAsString().trim());
                }
            }
        }
        return out;
    }
}
