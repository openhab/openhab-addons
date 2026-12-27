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

import java.time.Clock;
import java.time.DateTimeException;
import java.time.Instant;
import java.util.Collection;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;

import com.google.gson.JsonObject;

/**
 * Calculates derived values from immutable observations and a caller-owned job history.
 *
 * @author Martin Grześlowski - Initial contribution
 */
@NonNullByDefault
public final class DerivedChannelCalculator {
    private static final double TARGET_TOLERANCE = 2;
    private final Clock clock;

    public DerivedChannelCalculator(Clock clock) {
        this.clock = clock;
    }

    public record PrintEstimate(long job, @Nullable String state, @Nullable Instant startedAt,
            @Nullable Double duration, @Nullable Double remaining, @Nullable Instant finishesAt,
            @Nullable Double remainingLayers, @Nullable Double layerProgress, @Nullable Double filamentRemaining,
            @Nullable Double averageLayerTime) {
    }

    public record Heater(@Nullable Double difference, @Nullable Boolean heating, @Nullable Boolean atTarget) {
    }

    public PrintEstimate print(PrinterState state, @Nullable PrintEstimate previous) {
        long job = state.job();
        if (previous != null && previous.job() != job) {
            previous = null;
        }
        String status = state.printStatus();
        boolean paused = "paused".equals(status);
        boolean complete = "complete".equals(status);
        if (!PrinterState.active(status) && !complete) {
            return new PrintEstimate(job, status, null, null, null, null, null, null, null, null);
        }

        Instant now = clock.instant();
        JsonObject print = state.componentView("print_stats");
        Double elapsed = nonNegative(number(print, "print_duration"));
        Double total = nonNegative(number(print, "total_duration"));
        Double progress = number(state.componentView("virtual_sdcard"), "progress");
        Double duration = nonNegative(number(state.metadataView(), "estimated_time"));
        if (elapsed != null && elapsed >= 60 && progress != null && progress >= 0.01 && progress <= 1) {
            duration = elapsed / progress;
        }
        if (complete && elapsed != null) {
            duration = elapsed;
        }
        Double remaining = difference(duration, elapsed);
        if (paused && previous != null && previous.remaining() != null) {
            remaining = previous.remaining();
            duration = previous.duration();
        }
        if (complete) {
            remaining = 0.0;
        }
        Instant start = previous == null ? null : previous.startedAt();
        if (start == null && total != null) {
            start = offset(now, -total);
        }
        Instant finish = null;
        if (complete) {
            finish = previous != null && "complete".equals(previous.state()) ? previous.finishesAt() : now;
        } else if (!paused && remaining != null) {
            finish = offset(now, remaining);
        }

        Double currentLayer = nonNegative(number(print, "info", "current_layer"));
        Double totalLayer = positive(number(print, "info", "total_layer"));
        Double layerProgress = currentLayer != null && totalLayer != null ? Math.min(1, currentLayer / totalLayer)
                : null;
        Double finishedLayers = currentLayer == null ? null : positive(currentLayer - (complete ? 0 : 1));
        Double average = elapsed != null && finishedLayers != null ? elapsed / finishedLayers : null;
        Double filamentRemaining = difference(nonNegative(number(state.metadataView(), "filament_total")),
                nonNegative(number(print, "filament_used")));
        return new PrintEstimate(job, status, start, duration, remaining, finish, difference(totalLayer, currentLayer),
                layerProgress, filamentRemaining, average);
    }

    public Heater heater(JsonObject component) {
        Double target = number(component, "target");
        Double temperature = number(component, "temperature");
        if (target == null) {
            return new Heater(null, null, null);
        }
        Double difference = temperature == null ? null : target - temperature;
        if (target <= 0) {
            return new Heater(difference, false, false);
        }
        return difference == null ? new Heater(null, null, null)
                : new Heater(difference, difference > TARGET_TOLERANCE, Math.abs(difference) <= TARGET_TOLERANCE);
    }

    public @Nullable Boolean printing(PrinterState state) {
        String status = state.printStatus();
        return status == null ? null : "printing".equals(status);
    }

    public @Nullable Boolean fanRunning(JsonObject fan) {
        Double speed = number(fan, "speed");
        return speed == null ? null : speed > 0;
    }

    public @Nullable Boolean homed(JsonObject toolhead, String axes) {
        String homed = string(toolhead, "homed_axes");
        return homed == null ? null : axes.chars().allMatch(axis -> homed.indexOf(axis) >= 0);
    }

    public @Nullable Boolean ready(PrinterState state) {
        return bool(state.server(), "klippy_connected") == null ? null : state.ready();
    }

    public @Nullable Boolean error(PrinterState state) {
        String klippy = string(state.server(), "klippy_state");
        String print = state.printStatus();
        return klippy == null && print == null ? null
                : "shutdown".equals(klippy) || "error".equals(klippy) || "error".equals(print);
    }

    public @Nullable Boolean heatersActive(PrinterState state, Collection<String> heaters) {
        boolean unknown = !state.ready();
        for (String heater : heaters) {
            Double target = number(state.componentView(heater), "target");
            if (target != null && target > 0) {
                return true;
            }
            unknown |= target == null;
        }
        return unknown ? null : false;
    }

    public @Nullable Double diskUsage(PrinterState state) {
        JsonObject disk = state.disk();
        Double total = positive(number(disk, "total"));
        Double used = nonNegative(number(disk, "used"));
        Double free = nonNegative(number(disk, "free"));
        if (total == null) {
            return null;
        }
        if (used == null && free != null) {
            used = total - free;
        }
        return used != null && used >= 0 && used <= total ? used / total : null;
    }

    private static @Nullable Double difference(@Nullable Double total, @Nullable Double consumed) {
        return total == null || consumed == null ? null : Math.max(0, total - consumed);
    }

    private static @Nullable Double nonNegative(@Nullable Double value) {
        return value != null && value >= 0 ? value : null;
    }

    private static @Nullable Double positive(@Nullable Double value) {
        return value != null && value > 0 ? value : null;
    }

    private static @Nullable Instant offset(Instant now, double seconds) {
        if (!Double.isFinite(seconds) || Math.abs(seconds) > Long.MAX_VALUE / 1_000_000_000.0) {
            return null;
        }
        try {
            return now.plusNanos(Math.round(seconds * 1_000_000_000));
        } catch (DateTimeException | ArithmeticException e) {
            return null;
        }
    }
}
