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
package org.openhab.binding.fronius.internal.api;

import java.time.LocalTime;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.openhab.binding.fronius.internal.api.dto.inverter.batterycontrol.ScheduleType;
import org.openhab.binding.fronius.internal.api.dto.inverter.batterycontrol.TimeOfUseRecord;
import org.openhab.binding.fronius.internal.api.dto.inverter.batterycontrol.WeekdaysRecord;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The {@link FroniusTimeOfUseValidationUtil} validates time of use entries against the rules of the inverter web UI.
 * The inverter accepts any entry through its config API, only its web UI marks conflicting entries as invalid.
 *
 * @author Christian Jonak-Möchel - Initial contribution
 */
@NonNullByDefault
final class FroniusTimeOfUseValidationUtil {
    private static final Logger LOGGER = LoggerFactory.getLogger(FroniusTimeOfUseValidationUtil.class);

    private FroniusTimeOfUseValidationUtil() {
    }

    /**
     * Warns when the new schedule entry conflicts with existing entries. The inverter web UI refuses to save such
     * settings: entries of the same type must not overlap, charging entries must not overlap discharging entries
     * unless both are maximum power limits, and where a minimum and a maximum entry of charging or discharging
     * overlap, the minimum power must not exceed the maximum power (equal values specify a fixed power). Entries that
     * only touch (one ends exactly when the other starts) do not count as overlapping.
     *
     * @param existing the existing time of use entries
     * @param added the entry being added
     */
    static void warnAboutConflicts(TimeOfUseRecord[] existing, TimeOfUseRecord added) {
        for (TimeOfUseRecord record : existing) {
            if (!record.active() || !overlaps(record, added)) {
                continue;
            }
            if (record.scheduleType() == added.scheduleType()) {
                LOGGER.warn(
                        "The new schedule ({} {}-{}) overlaps an existing schedule of the same type ({}-{}). The inverter web UI will report the time of use settings as invalid.",
                        added.scheduleType(), added.timeTable().start(), added.timeTable().end(),
                        record.timeTable().start(), record.timeTable().end());
            } else if (isChargeRule(record.scheduleType()) != isChargeRule(added.scheduleType())
                    && !(isMaximumLimit(record.scheduleType()) && isMaximumLimit(added.scheduleType()))) {
                LOGGER.warn(
                        "The new schedule ({} {}-{}) overlaps an existing {} schedule ({}-{}): discharge rules must not overlap with charge rules unless both are maximum power limits. The inverter web UI will report the time of use settings as invalid.",
                        added.scheduleType(), added.timeTable().start(), added.timeTable().end(), record.scheduleType(),
                        record.timeTable().start(), record.timeTable().end());
            } else if (isContradiction(record, added)) {
                LOGGER.warn(
                        "The new schedule ({} {} W {}-{}) contradicts an existing {} schedule ({} W {}-{}): the minimum power must not exceed the maximum power. The inverter web UI will report the time of use settings as invalid.",
                        added.scheduleType(), added.power(), added.timeTable().start(), added.timeTable().end(),
                        record.scheduleType(), record.power(), record.timeTable().start(), record.timeTable().end());
            }
        }
    }

    private static boolean overlaps(TimeOfUseRecord a, TimeOfUseRecord b) {
        WeekdaysRecord wa = a.weekdays();
        WeekdaysRecord wb = b.weekdays();
        boolean sharedWeekday = (wa.monday() && wb.monday()) || (wa.tuesday() && wb.tuesday())
                || (wa.wednesday() && wb.wednesday()) || (wa.thursday() && wb.thursday())
                || (wa.friday() && wb.friday()) || (wa.saturday() && wb.saturday()) || (wa.sunday() && wb.sunday());
        if (!sharedWeekday) {
            return false;
        }
        LocalTime aStart = a.timeTable().startTime();
        LocalTime aEnd = a.timeTable().endTime();
        LocalTime bStart = b.timeTable().startTime();
        LocalTime bEnd = b.timeTable().endTime();
        if (aStart == null || aEnd == null || bStart == null || bEnd == null) {
            // the inverter does not apply entries with an invalid time, so they cannot conflict
            return false;
        }
        // schedules that only touch (one ends exactly when the other starts) are valid in the inverter web UI
        return aEnd.isAfter(bStart) && bEnd.isAfter(aStart);
    }

    private static boolean isChargeRule(ScheduleType type) {
        return type == ScheduleType.CHARGE_MIN || type == ScheduleType.CHARGE_MAX;
    }

    private static boolean isMaximumLimit(ScheduleType type) {
        return type == ScheduleType.CHARGE_MAX || type == ScheduleType.DISCHARGE_MAX;
    }

    private static boolean isContradiction(TimeOfUseRecord a, TimeOfUseRecord b) {
        TimeOfUseRecord min = null;
        TimeOfUseRecord max = null;
        for (TimeOfUseRecord record : new TimeOfUseRecord[] { a, b }) {
            switch (record.scheduleType()) {
                case CHARGE_MIN, DISCHARGE_MIN -> min = record;
                case CHARGE_MAX, DISCHARGE_MAX -> max = record;
            }
        }
        if (min == null || max == null) {
            return false;
        }
        boolean charging = min.scheduleType() == ScheduleType.CHARGE_MIN
                && max.scheduleType() == ScheduleType.CHARGE_MAX;
        boolean discharging = min.scheduleType() == ScheduleType.DISCHARGE_MIN
                && max.scheduleType() == ScheduleType.DISCHARGE_MAX;
        return (charging || discharging) && min.power() > max.power();
    }
}
