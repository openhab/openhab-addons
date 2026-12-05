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
package org.openhab.binding.worxlandroid.internal.protocol;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.openhab.binding.worxlandroid.internal.api.dto.ProductItemStatus;
import org.openhab.binding.worxlandroid.internal.cloud.CloudType;
import org.openhab.binding.worxlandroid.internal.codes.WorxLandroidActionCodes;
import org.openhab.binding.worxlandroid.internal.codes.WorxLandroidErrorCodes;
import org.openhab.binding.worxlandroid.internal.codes.WorxLandroidStatusCodes;
import org.openhab.binding.worxlandroid.internal.model.AutoScheduleState;
import org.openhab.binding.worxlandroid.internal.model.BatteryState;
import org.openhab.binding.worxlandroid.internal.model.DeviceCapability;
import org.openhab.binding.worxlandroid.internal.model.FirmwareState;
import org.openhab.binding.worxlandroid.internal.model.LawnState;
import org.openhab.binding.worxlandroid.internal.model.LocationState;
import org.openhab.binding.worxlandroid.internal.model.MetricsState;
import org.openhab.binding.worxlandroid.internal.model.ModuleState;
import org.openhab.binding.worxlandroid.internal.model.MowerSnapshot;
import org.openhab.binding.worxlandroid.internal.model.OrientationState;
import org.openhab.binding.worxlandroid.internal.model.RainState;
import org.openhab.binding.worxlandroid.internal.model.ScheduleModel;
import org.openhab.binding.worxlandroid.internal.model.WarrantyState;
import org.openhab.binding.worxlandroid.internal.model.ZoneState;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

/**
 * Shared decoding and common command-encoding base for Protocol 0 and Protocol 1 Positec mowers.
 *
 * @author Pauli Anttila - Initial contribution
 */
@NonNullByDefault
public abstract class AbstractProtocolCodec implements ProtocolCodec {
    private static final long MAX_FUTURE_SKEW_SECONDS = 120L;

    protected final Clock clock;

    protected AbstractProtocolCodec(Clock clock) {
        this.clock = clock;
    }

    protected abstract @Nullable Instant parseTimestamp(@Nullable JsonObject cfg, @Nullable JsonObject dat,
            ZoneId mowerZone);

    protected abstract ZoneState decodeZones(@Nullable JsonObject cfg, @Nullable JsonObject dat);

    protected abstract ScheduleModel decodeSchedule(@Nullable JsonObject cfg);

    @Override
    public MowerSnapshot decodeFromRest(ProductItemStatus product, CloudType cloudType, ZoneId fallbackZone,
            @Nullable MowerSnapshot previous) {
        ZoneId zone = product.timeZone != null ? product.timeZone : fallbackZone;
        JsonObject payload = product.lastStatus != null ? product.lastStatus.payload() : null;
        JsonObject cfg = payload != null ? getObjectOrNull(payload, "cfg") : null;
        JsonObject dat = payload != null ? getObjectOrNull(payload, "dat") : null;

        String commandIn = product.mqttTopics != null && product.mqttTopics.commandIn != null
                ? product.mqttTopics.commandIn
                : "";
        String commandOut = product.mqttTopics != null && product.mqttTopics.commandOut != null
                ? product.mqttTopics.commandOut
                : "";

        Set<DeviceCapability> capabilities = CapabilityDetector.detect(product.capabilities, cfg, dat, product.protocol,
                product.autoSchedule || product.autoScheduleSettings != null);

        LawnState lawn = new LawnState(product.lawnSize, product.lawnPerimeter);
        AutoScheduleState autoSchedule = decodeAutoSchedule(product);
        WarrantyState warranty = decodeWarranty(product);
        FirmwareState prevFw = previous != null ? previous.firmware() : FirmwareState.EMPTY;
        FirmwareState firmwareState = new FirmwareState(nonNull(product.firmwareVersion), product.firmwareAutoUpgrade,
                prevFw.latestVersion(), prevFw.updateAvailable());

        MowerSnapshot.Builder builder = MowerSnapshot.builder().id(nonNull(product.id))
                .serialNumber(nonNull(product.serialNumber)).uuid(nonNull(product.uuid))
                .macAddress(nonNull(product.macAddress)).name(nonNull(product.name)).language(getString(cfg, "lg", ""))
                .mqttEndpoint(nonNull(product.mqttEndpoint)).commandInTopic(commandIn).commandOutTopic(commandOut)
                .protocol(product.protocol).timeZone(zone).online(product.online)
                .firmwareVersion(nonNull(product.firmwareVersion)).lawn(lawn).autoSchedule(autoSchedule)
                .firmware(firmwareState).warranty(warranty).capabilities(capabilities);

        return applyPayload(builder, cfg, dat, previous, zone, cloudType, product.batteryChargeCyclesReset,
                (int) product.bladeWorkTimeReset, firmwareState);
    }

    @Override
    public MowerSnapshot decodeFromMqtt(JsonObject payload, MowerSnapshot previous, CloudType cloudType) {
        JsonObject cfg = getObjectOrNull(payload, "cfg");
        JsonObject dat = getObjectOrNull(payload, "dat");

        JsonObject mergedCfg = cfg != null ? cfg : previous.rawCfg();
        JsonObject mergedDat = dat != null ? dat : previous.rawDat();

        Set<DeviceCapability> detected = CapabilityDetector.detect(null, mergedCfg, mergedDat, previous.protocol(),
                previous.hasCapability(DeviceCapability.AUTO_SCHEDULE));
        EnumSet<DeviceCapability> mergedCaps = EnumSet.noneOf(DeviceCapability.class);
        mergedCaps.addAll(previous.capabilities());
        mergedCaps.addAll(detected);

        MowerSnapshot.Builder builder = previous.toBuilder().language(getString(mergedCfg, "lg", previous.language()))
                .capabilities(mergedCaps);

        return applyPayload(builder, mergedCfg, mergedDat, previous, previous.timeZone(), cloudType,
                previous.battery().cyclesReset(), previous.metrics().bladeTimeReset(), previous.firmware());
    }

    private MowerSnapshot applyPayload(MowerSnapshot.Builder builder, @Nullable JsonObject cfg,
            @Nullable JsonObject dat, @Nullable MowerSnapshot previous, ZoneId mowerZone, CloudType cloudType,
            int chargeCyclesReset, int bladeTimeReset, FirmwareState baseFirmware) {
        Instant parsedTimestamp = parseTimestamp(cfg, dat, mowerZone);
        Instant updated = applyMonotonicGuard(parsedTimestamp, previous != null ? previous.lastUpdated() : null);

        int lastCommand = getInt(cfg, "cmd", previous != null ? previous.lastCommand() : 0);
        Integer rainDelay = getNullableInt(cfg, "rd");

        String firmware = getString(dat, "fw", baseFirmware.version());
        WorxLandroidStatusCodes statusCode = WorxLandroidStatusCodes.fromCode(getInt(dat, "ls", -1));
        WorxLandroidErrorCodes errorCode = WorxLandroidErrorCodes.fromCode(getInt(dat, "le", -1));
        boolean locked = getInt(dat, "lk", 0) == 1;
        Integer rssi = getNullableInt(dat, "rsi");

        BatteryState battery = decodeBattery(dat, chargeCyclesReset);
        OrientationState orientation = decodeOrientation(dat);
        MetricsState metrics = decodeMetrics(dat, bladeTimeReset);
        RainState rainState = decodeRain(dat, rainDelay, cloudType);
        ZoneState zones = decodeZones(cfg, dat);
        ScheduleModel schedule = decodeSchedule(cfg);
        ModuleState modules = decodeModules(cfg, dat);
        LocationState location = decodeLocation(dat);
        FirmwareState updatedFw = new FirmwareState(firmware, baseFirmware.autoUpgrade(), baseFirmware.latestVersion(),
                baseFirmware.updateAvailable());

        return builder.firmwareVersion(firmware).firmware(updatedFw).lastUpdated(updated).lastCommand(lastCommand)
                .statusCode(statusCode).errorCode(errorCode).locked(locked).rssi(rssi).battery(battery)
                .orientation(orientation).metrics(metrics).rain(rainState).zones(zones).schedule(schedule)
                .modules(modules).location(location).rawCfg(cfg != null ? cfg.deepCopy() : null)
                .rawDat(dat != null ? dat.deepCopy() : null).build();
    }

    private ModuleState decodeModules(@Nullable JsonObject cfg, @Nullable JsonObject dat) {
        Integer torque = getNullableInt(cfg, "tq");
        JsonObject cfgModules = getObjectOrNull(cfg, "modules");
        Boolean acs = null;
        Boolean offLimits = null;
        Boolean offLimitsShortcut = null;
        Boolean positionLight = null;
        Integer cuttingHeight = null;

        if (cfgModules != null) {
            JsonObject us = getObjectOrNull(cfgModules, "US");
            if (us != null) {
                Integer en = getNullableInt(us, "enabled");
                acs = en != null ? en == 1 : null;
            }
            JsonObject df = getObjectOrNull(cfgModules, "DF");
            if (df != null) {
                Integer cut = getNullableInt(df, "cut");
                Integer fh = getNullableInt(df, "fh");
                offLimits = cut != null ? cut == 1 : null;
                offLimitsShortcut = fh != null ? fh == 1 : null;
            }
            JsonObject pl = getObjectOrNull(cfgModules, "PL");
            if (pl != null) {
                Integer en = getNullableInt(pl, "enabled");
                positionLight = en != null ? en == 1 : null;
            }
            JsonObject ea = getObjectOrNull(cfgModules, "EA");
            if (ea != null) {
                cuttingHeight = getNullableInt(ea, "h");
            }
        }

        Boolean cutOverBorder = null;
        Integer borderDistance = null;
        JsonObject cutObj = getObjectOrNull(cfg, "cut");
        if (cutObj == null) {
            JsonObject mzObj = getObjectOrNull(cfg, "mz");
            if (mzObj != null && mzObj.has("s") && mzObj.get("s").isJsonArray()) {
                for (JsonElement zoneEl : mzObj.getAsJsonArray("s")) {
                    if (zoneEl.isJsonObject()) {
                        JsonObject zoneCut = getObjectOrNull(getObjectOrNull(zoneEl.getAsJsonObject(), "cfg"), "cut");
                        if (zoneCut != null) {
                            cutObj = zoneCut;
                            break;
                        }
                    }
                }
            }
        }
        if (cutObj != null) {
            Integer ob = getNullableInt(cutObj, "ob");
            if (ob != null) {
                cutOverBorder = ob == 1;
            }
            borderDistance = getNullableInt(cutObj, "bd");
        }

        return new ModuleState(torque, acs, offLimits, offLimitsShortcut, positionLight, cuttingHeight, cutOverBorder,
                borderDistance);
    }

    private LocationState decodeLocation(@Nullable JsonObject dat) {
        JsonObject datModules = getObjectOrNull(dat, "modules");
        if (datModules != null) {
            JsonObject fourG = getObjectOrNull(datModules, "4G");
            JsonObject gps = getObjectOrNull(fourG, "gps");
            if (gps != null && gps.has("coo") && gps.get("coo").isJsonArray()) {
                JsonArray coo = gps.getAsJsonArray("coo");
                if (coo.size() >= 2 && coo.get(0).isJsonPrimitive() && coo.get(1).isJsonPrimitive()) {
                    return new LocationState(coo.get(0).getAsDouble(), coo.get(1).getAsDouble());
                }
            }
        }
        JsonObject rtk = getObjectOrNull(dat, "rtk");
        if (rtk != null && rtk.has("pos") && rtk.get("pos").isJsonArray()) {
            JsonArray pos = rtk.getAsJsonArray("pos");
            if (pos.size() >= 2 && pos.get(0).isJsonPrimitive() && pos.get(1).isJsonPrimitive()) {
                return new LocationState(pos.get(0).getAsDouble(), pos.get(1).getAsDouble());
            }
        }
        return LocationState.EMPTY;
    }

    private AutoScheduleState decodeAutoSchedule(ProductItemStatus product) {
        Integer boost = null;
        Boolean excludeNights = null;
        Boolean irrigation = null;
        if (product.autoScheduleSettings != null) {
            boost = product.autoScheduleSettings.boost;
            irrigation = product.autoScheduleSettings.irrigation;
            if (product.autoScheduleSettings.exclusionScheduler != null) {
                excludeNights = product.autoScheduleSettings.exclusionScheduler.excludeNights;
            }
        }
        return new AutoScheduleState(product.autoSchedule, boost, excludeNights, irrigation);
    }

    private WarrantyState decodeWarranty(ProductItemStatus product) {
        Instant expiresAt = null;
        Boolean expired = null;
        String raw = product.warrantyExpiresAt;
        if (raw != null && !raw.isBlank()) {
            try {
                expiresAt = Instant.parse(raw);
            } catch (java.time.format.DateTimeParseException e) {
                try {
                    expiresAt = java.time.LocalDate.parse(raw.substring(0, Math.min(10, raw.length())))
                            .atStartOfDay(java.time.ZoneOffset.UTC).toInstant();
                } catch (java.time.format.DateTimeParseException ignored) {
                    // Leave null if unparseable
                }
            }
            if (expiresAt != null) {
                expired = expiresAt.isBefore(clock.instant());
            }
        }
        return new WarrantyState(product.warrantyRegistered, expiresAt, expired);
    }

    private BatteryState decodeBattery(@Nullable JsonObject dat, int chargeCyclesReset) {
        JsonObject bt = getObjectOrNull(dat, "bt");
        if (bt == null) {
            return new BatteryState(null, null, null, null, null, chargeCyclesReset);
        }
        Integer chargeCode = getNullableInt(bt, "c");
        Boolean charging = chargeCode != null ? chargeCode == 1 : null;
        return new BatteryState(getNullableDouble(bt, "t"), getNullableDouble(bt, "v"), getNullableInt(bt, "p"),
                charging, getNullableInt(bt, "nr"), chargeCyclesReset);
    }

    private OrientationState decodeOrientation(@Nullable JsonObject dat) {
        if (dat != null && dat.has("dmp") && dat.get("dmp").isJsonArray()) {
            JsonArray dmp = dat.getAsJsonArray("dmp");
            if (dmp.size() >= 3) {
                return new OrientationState(dmp.get(0).getAsDouble(), dmp.get(1).getAsDouble(),
                        dmp.get(2).getAsDouble());
            }
        }
        return OrientationState.EMPTY;
    }

    private MetricsState decodeMetrics(@Nullable JsonObject dat, int bladeTimeReset) {
        JsonObject st = getObjectOrNull(dat, "st");
        if (st == null) {
            return new MetricsState(null, bladeTimeReset, null, null);
        }
        return new MetricsState(getNullableInt(st, "b"), bladeTimeReset, getNullableInt(st, "d"),
                getNullableInt(st, "wt"));
    }

    private RainState decodeRain(@Nullable JsonObject dat, @Nullable Integer rainDelay, CloudType cloudType) {
        JsonObject rain = getObjectOrNull(dat, "rain");
        if (rain == null) {
            return new RainState(null, null, rainDelay);
        }
        Integer s = getNullableInt(rain, "s");
        Boolean raining = s != null ? s == 1 : null;
        Integer cnt = getNullableInt(rain, "cnt");
        Integer counterMinutes = cnt != null ? (cloudType == CloudType.KRESS ? cnt / 60 : cnt) : null;
        return new RainState(raining, counterMinutes, rainDelay);
    }

    private Instant applyMonotonicGuard(@Nullable Instant candidate, @Nullable Instant previous) {
        Instant now = clock.instant();
        Instant resolved = candidate != null ? candidate : now;
        if (resolved.isAfter(now.plusSeconds(MAX_FUTURE_SKEW_SECONDS))) {
            resolved = now;
        }
        if (previous != null && resolved.isBefore(previous)) {
            return previous;
        }
        return resolved;
    }

    @Override
    public String encodeAction(WorxLandroidActionCodes action) {
        JsonObject root = new JsonObject();
        root.addProperty("cmd", action.code);
        return root.toString();
    }

    @Override
    public String encodeLock(boolean locked) {
        return encodeAction(locked ? WorxLandroidActionCodes.LOCK : WorxLandroidActionCodes.UNLOCK);
    }

    @Override
    public String encodeZones(List<Integer> zoneMeters) {
        JsonArray mz = new JsonArray();
        for (int i = 0; i < ZoneState.P0_ZONE_COUNT; i++) {
            mz.add(i < zoneMeters.size() ? zoneMeters.get(i) : 0);
        }
        JsonObject root = new JsonObject();
        root.add("mz", mz);
        return root.toString();
    }

    @Override
    public String encodeZoneAllocations(List<Integer> allocations) {
        JsonArray mzv = new JsonArray();
        for (int i = 0; i < ZoneState.P0_ALLOCATION_COUNT; i++) {
            mzv.add(i < allocations.size() ? allocations.get(i) : 0);
        }
        JsonObject root = new JsonObject();
        root.add("mzv", mzv);
        return root.toString();
    }

    @Override
    public String encodeAcs(boolean enabled) {
        JsonObject us = new JsonObject();
        us.addProperty("enabled", enabled ? 1 : 0);
        JsonObject modules = new JsonObject();
        modules.add("US", us);
        JsonObject root = new JsonObject();
        root.addProperty("cmd", 0);
        root.add("modules", modules);
        return root.toString();
    }

    @Override
    public String encodeOffLimits(boolean enabled, boolean shortcut) {
        JsonObject df = new JsonObject();
        df.addProperty("cut", enabled ? 1 : 0);
        df.addProperty("fh", shortcut ? 1 : 0);
        JsonObject modules = new JsonObject();
        modules.add("DF", df);
        JsonObject root = new JsonObject();
        root.add("modules", modules);
        return root.toString();
    }

    @Override
    public String encodePositionLight(boolean enabled) {
        JsonObject pl = new JsonObject();
        pl.addProperty("enabled", enabled ? 1 : 0);
        JsonObject modules = new JsonObject();
        modules.add("PL", pl);
        JsonObject root = new JsonObject();
        root.addProperty("cmd", 0);
        root.add("modules", modules);
        return root.toString();
    }

    @Override
    public String encodeCuttingHeight(int heightMm) {
        JsonObject ea = new JsonObject();
        ea.addProperty("h", Math.max(0, heightMm));
        JsonObject modules = new JsonObject();
        modules.add("EA", ea);
        JsonObject root = new JsonObject();
        root.addProperty("cmd", 0);
        root.add("modules", modules);
        return root.toString();
    }

    protected static @Nullable JsonObject getObjectOrNull(@Nullable JsonObject obj, String key) {
        if (obj == null) {
            return null;
        }
        JsonElement el = obj.get(key);
        return el != null && el.isJsonObject() ? el.getAsJsonObject() : null;
    }

    protected static String getString(@Nullable JsonObject obj, String key, String defaultValue) {
        if (obj == null) {
            return defaultValue;
        }
        JsonElement el = obj.get(key);
        if (el != null && el.isJsonPrimitive() && !el.isJsonNull()) {
            return el.getAsString();
        }
        return defaultValue;
    }

    protected static int getInt(@Nullable JsonObject obj, String key, int defaultValue) {
        Integer value = getNullableInt(obj, key);
        return value != null ? value : defaultValue;
    }

    protected static @Nullable Integer getNullableInt(@Nullable JsonObject obj, String key) {
        if (obj == null) {
            return null;
        }
        JsonElement el = obj.get(key);
        if (el != null && el.isJsonPrimitive() && el.getAsJsonPrimitive().isNumber()) {
            return el.getAsInt();
        }
        return null;
    }

    protected static @Nullable Double getNullableDouble(@Nullable JsonObject obj, String key) {
        if (obj == null) {
            return null;
        }
        JsonElement el = obj.get(key);
        if (el != null && el.isJsonPrimitive() && el.getAsJsonPrimitive().isNumber()) {
            return el.getAsDouble();
        }
        return null;
    }

    protected static List<Integer> getIntList(@Nullable JsonObject obj, String key) {
        if (obj == null) {
            return List.of();
        }
        JsonElement el = obj.get(key);
        if (el == null || !el.isJsonArray()) {
            return List.of();
        }
        JsonArray arr = el.getAsJsonArray();
        List<Integer> list = new ArrayList<>(arr.size());
        for (JsonElement item : arr) {
            if (item.isJsonPrimitive() && item.getAsJsonPrimitive().isNumber()) {
                list.add(item.getAsInt());
            }
        }
        return list;
    }

    protected static String nonNull(@Nullable String value) {
        return value != null ? value : "";
    }
}
