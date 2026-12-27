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
package org.openhab.binding.threedprinter.internal.channel;

import static org.openhab.binding.threedprinter.internal.api.dto.MoonrakerJson.*;

import java.time.Instant;
import java.util.Objects;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;

import com.google.gson.JsonObject;

/**
 * An immutable view of the latest Moonraker data, including the identity of the observed print job.
 *
 * @author Martin Grześlowski - Initial contribution
 */
@NonNullByDefault
public final class PrinterState {
    private final JsonObject objects;
    private final JsonObject server;
    private final JsonObject printer;
    private final JsonObject system;
    private final JsonObject disk;
    private final JsonObject metadata;
    private final double eventTime;
    private final long job;
    private final @Nullable Instant lastUpdate;

    public PrinterState() {
        this(new JsonObject(), new JsonObject(), new JsonObject(), new JsonObject(), new JsonObject(), new JsonObject(),
                Double.NEGATIVE_INFINITY, 0, null);
    }

    private PrinterState(JsonObject objects, JsonObject server, JsonObject printer, JsonObject system, JsonObject disk,
            JsonObject metadata, double eventTime, long job, @Nullable Instant lastUpdate) {
        this.objects = objects;
        this.server = server;
        this.printer = printer;
        this.system = system;
        this.disk = disk;
        this.metadata = metadata;
        this.eventTime = eventTime;
        this.job = job;
        this.lastUpdate = lastUpdate;
    }

    public double eventTime() {
        return eventTime;
    }

    public PrinterState merge(JsonObject update, double timestamp, Instant observedAt) {
        return accept(update, timestamp, observedAt, false);
    }

    public PrinterState replaceSnapshot(JsonObject snapshot, double timestamp, Instant observedAt) {
        return accept(snapshot, timestamp, observedAt, true);
    }

    private PrinterState accept(JsonObject update, double timestamp, Instant observedAt, boolean snapshot) {
        if (!Double.isFinite(timestamp) || timestamp < eventTime) {
            return this;
        }
        JsonObject merged = snapshot ? update.deepCopy() : mergeObjects(objects, update);
        JsonObject oldPrint = object(objects.get("print_stats"));
        JsonObject newPrint = object(merged.get("print_stats"));
        String oldFile = string(oldPrint, "filename");
        String newFile = string(newPrint, "filename");
        String previousState = string(oldPrint, "state");
        String currentState = string(newPrint, "state");
        Double previousDuration = number(oldPrint, "total_duration");
        Double currentDuration = number(newPrint, "total_duration");
        boolean replaced = !Objects.equals(oldFile, newFile) || (active(currentState) && (!active(previousState)
                || (previousDuration != null && currentDuration != null && currentDuration < previousDuration)));
        return new PrinterState(merged, server, printer, system, disk, replaced ? new JsonObject() : metadata,
                timestamp, replaced ? job + 1 : job, observedAt);
    }

    private static JsonObject mergeObjects(JsonObject base, JsonObject update) {
        JsonObject merged = new JsonObject();
        base.entrySet().forEach(entry -> merged.add(entry.getKey(), entry.getValue()));
        update.entrySet().forEach(entry -> {
            String key = entry.getKey();
            var value = entry.getValue();
            merged.add(key,
                    value instanceof JsonObject changed && base.get(key) instanceof JsonObject existing
                            ? mergeObjects(existing, changed)
                            : value.deepCopy());
        });
        return merged;
    }

    public PrinterState clearAll() {
        return new PrinterState(new JsonObject(), new JsonObject(), new JsonObject(), new JsonObject(),
                new JsonObject(), new JsonObject(), Double.NEGATIVE_INFINITY, job + 1, null);
    }

    public PrinterState clearPrinter() {
        return new PrinterState(new JsonObject(), server, new JsonObject(), system, disk, new JsonObject(),
                Double.NEGATIVE_INFINITY, job + 1, lastUpdate);
    }

    public PrinterState withServer(JsonObject info, JsonObject printerInfo, JsonObject systemStats, JsonObject diskInfo,
            Instant observedAt) {
        return new PrinterState(objects, info.deepCopy(), printerInfo.deepCopy(), systemStats.deepCopy(),
                diskInfo.deepCopy(), metadata, eventTime, job, observedAt);
    }

    public PrinterState withMetadata(JsonObject file, long expectedJob) {
        return expectedJob == job
                ? new PrinterState(objects, server, printer, system, disk, file.deepCopy(), eventTime, job, lastUpdate)
                : this;
    }

    public JsonObject component(String name) {
        return componentView(name).deepCopy();
    }

    // The channel readers may share these immutable-by-ownership values within this package.
    JsonObject componentView(String name) {
        return object(objects.get(name));
    }

    JsonObject metadataView() {
        return metadata;
    }

    public JsonObject server() {
        return server.deepCopy();
    }

    public JsonObject printer() {
        return printer.deepCopy();
    }

    public JsonObject system() {
        return system.deepCopy();
    }

    public JsonObject disk() {
        return disk.deepCopy();
    }

    public JsonObject metadata() {
        return metadata.deepCopy();
    }

    public long job() {
        return job;
    }

    public @Nullable Instant lastUpdate() {
        return lastUpdate;
    }

    public @Nullable String filename() {
        return string(object(objects.get("print_stats")), "filename");
    }

    public @Nullable String printStatus() {
        return string(object(objects.get("print_stats")), "state");
    }

    public boolean ready() {
        return Boolean.TRUE.equals(bool(server, "klippy_connected")) && "ready".equals(string(server, "klippy_state"));
    }

    public static boolean active(@Nullable String status) {
        return "printing".equals(status) || "paused".equals(status);
    }
}
