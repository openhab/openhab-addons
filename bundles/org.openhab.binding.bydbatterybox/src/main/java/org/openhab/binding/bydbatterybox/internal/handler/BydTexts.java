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
package org.openhab.binding.bydbatterybox.internal.handler;

import java.math.BigDecimal;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.OptionalInt;
import java.util.Set;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.openhab.binding.bydbatterybox.internal.dto.EventRecord;

import com.google.gson.JsonObject;

/**
 * Turns bitmaps and event log entries into human-readable, translatable texts, and event log entries into the
 * details of the {@code event-details} trigger. It is the only place that interprets the data of a log entry.
 *
 * @author Michael Weger - Initial contribution
 */
@NonNullByDefault
class BydTexts {

    /** Looks up a translated text; returns {@code defaultText} if there is no translation. */
    @FunctionalInterface
    interface TextSource {
        String get(String key, String defaultText, Object... arguments);
    }

    /** System error bits of the status block. */
    private static final String[] ERROR_BITS = { "High temperature while charging", "Low temperature while charging",
            "Overcurrent while discharging", "Overcurrent while charging", "Main circuit failure",
            "Short circuit alarm", "Cell imbalance", "Current sensor failure", "Battery overvoltage",
            "Battery undervoltage", "Cell overvoltage", "Cell undervoltage", "Voltage sensor failure",
            "Temperature sensor failure", "High temperature while discharging", "Low temperature while discharging" };

    /** Tower warning bits of the measurement buffer. */
    private static final String[] WARNING_BITS = { "Battery overvoltage", "Battery undervoltage", "Cell overvoltage",
            "Cell undervoltage", "Cell imbalance", "High temperature while charging", "Low temperature while charging",
            "High temperature while discharging", "Low temperature while discharging", "Overcurrent while charging",
            "Overcurrent while discharging", "Hardware overcurrent while charging", "Short circuit",
            "Inverse connection", "Interlock switch abnormal", "Air switch abnormal" };

    /** Third tower warning bitmap of the measurement buffer. */
    private static final String[] WARNING3_BITS = { "Battery overvoltage", "Battery undervoltage", "Cell overvoltage",
            "Cell undervoltage", "Voltage sensor failure", "Temperature sensor failure",
            "High temperature while discharging", "Low temperature while discharging",
            "High temperature while charging", "Low temperature while charging", "Overcurrent while discharging",
            "Overcurrent while charging", "Main circuit failure", "Short circuit alarm", "Cell imbalance",
            "Current sensor failure" };

    /** Tower error bitmap of the measurement buffer. */
    private static final String[] TOWER_ERROR_BITS = { "Cell voltage sensor failure", "Temperature sensor failure",
            "Cell monitoring communication failure", "Pack voltage sensor failure", "Current sensor failure",
            "Charging switch failure", "Discharging switch failure", "Pre-charge switch failure", "Main relay failure",
            "Pre-charge failed", "Heater failure", "Cooling failure", "Cell monitoring balancing failure",
            "Cell failure", "Circuit board temperature sensor failure", "Functional safety failure" };

    /**
     * Error enumeration of BMU "events record" entries. Values 16 to 24 are not confirmed by a recorded entry; 23 marks
     * an entry with a warning bitmap, whose bits have the meaning of values 0 to 15.
     */
    private static final String[] BMU_ERRORS = { "Total voltage too high", "Total voltage too low",
            "Cell voltage too high", "Cell voltage too low", "Voltage sensor fault", "Temperature sensor fault",
            "Cell discharging temperature too high", "Cell discharging temperature too low",
            "Cell charging temperature too high", "Cell charging temperature too low", "Discharging overcurrent",
            "Charging overcurrent", "Major loop fault", "Short circuit warning", "Battery imbalance",
            "Current sensor fault", "Address registration failed", "Loading the parameters failed", "Pre-charge failed",
            "BMU firmware update failed", "BMS firmware update failed", "Internal communication failed",
            "Inverter communication timeout", "BMS warning", "Air switch abnormal" };

    /** Reasons of BMU "power off" entries, starting at 1; not confirmed by a recorded entry. */
    private static final String[] BMU_POWER_OFF_REASONS = { "LED button pressed", "Timer expired",
            "Requested by the BMS", "Requested by the inverter", "Black start not allowed by the inverter",
            "SMA enable signal lost", "Reset requested by the inverter" };

    /** Reasons of BMS "power off" entries, starting at 1; not confirmed by a recorded entry. */
    private static final String[] BMS_POWER_OFF_REASONS = { "LED button pressed", "Requested by the BMU",
            "BMU off and communication with the BMU failed", "Communication failed for 30 minutes",
            "Requested by the LV BMU", "Switched off with the LED button", "Communication with the BMU failed",
            "Battery undervoltage" };

    /** Sources of BMU "date/time calibration" entries; not confirmed by a recorded entry. */
    private static final String[] TIME_SOURCES = { "Set by the configuration tool", "Set by the inverter",
            "Set from the internet" };

    private static final String[] SYSTEM_STATES = { "Standby", "Inactive", "Black start", "Active", "Fault", "Updating",
            "Shutdown", "Pre-charge", "Battery check", "Address assignment", "Loading parameters", "Initialisation" };

    private static final int EVENT_POWER_OFF = 1;
    private static final int EVENT_EVENTS_RECORD = 2;
    /** Error number of BMU "events record" entries that carry a warning bitmap instead of a single error. */
    private static final int EVENTS_RECORD_WARNINGS = 23;
    private static final int EVENT_SYSTEM_STATUS_CHANGED = 32;
    private static final int EVENT_DATE_TIME_CALIBRATION = 111;
    /**
     * Daily BMS snapshot. Its data bytes 11 to 20 hold two counters on BMS firmware 3.32 where the standard layout has
     * the voltages and the current, as seen on firmware 3.30, so only the state of charge is read from such an entry.
     */
    private static final int EVENT_TIMING_RECORD = 3;
    /** BMS entries whose data use the common layout (warnings, faults, switches, SoC, voltages, current, cells). */
    private static final Set<Integer> BMS_STANDARD_LAYOUT = Set.of(2, 4, 5, 6, 7, 8, 10, 13, 14, 16, 19, 21);

    /**
     * BMS entries whose data byte 10 was confirmed to hold the state of health, by comparing the entries of a log with
     * the value the battery reports in its status block. The entries of a state of charge calibration (8, 9, 10 and
     * 16) hold the state of charge before and after the calibration in the bytes 9 and 10 instead, and the remaining
     * entries of the common layout have not been seen in the log of a real battery yet.
     */
    private static final Set<Integer> BMS_STATE_OF_HEALTH = Set.of(2, 3, 4, 5, 6, 7, 13, 14, 21);

    /**
     * Always with seconds and with the offset, so that the time of an entry is a valid ISO-8601 timestamp. Bound to
     * {@link Locale#ROOT}, because the pattern would otherwise take the digits of the default format locale and a
     * locale with its own numerals would make the timestamp unreadable for a rule.
     */
    private static final DateTimeFormatter EVENT_TIME_FORMAT = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ssXXX",
            Locale.ROOT);

    private final TextSource source;

    BydTexts(TextSource source) {
        this.source = source;
    }

    String systemErrors(int bits) {
        return bitTexts("error.bit.", ERROR_BITS, bits);
    }

    /**
     * @param bits1 first warning bitmap
     * @param bits2 second warning bitmap, same meaning of the bits as the first
     * @param bits3 third warning bitmap
     */
    String towerWarnings(int bits1, int bits2, int bits3) {
        // the bitmaps overlap in meaning; each text is listed once
        LinkedHashSet<String> texts = new LinkedHashSet<>(bitTextList("warning.bit.", WARNING_BITS, bits1 | bits2));
        texts.addAll(bitTextList("warning3.bit.", WARNING3_BITS, bits3));
        return texts.isEmpty() ? source.get("text.none", "None") : String.join(", ", texts);
    }

    /**
     * @return the cell numbers separated by commas, or the text for none
     */
    String cellNumbers(List<Integer> numbers) {
        return numbers.isEmpty() ? source.get("text.none", "None")
                : String.join(", ", numbers.stream().map(String::valueOf).toList());
    }

    String towerErrors(int bits) {
        return bitTexts("tower.error.bit.", TOWER_ERROR_BITS, bits);
    }

    String eventSource(int unit) {
        return unit == EventRecord.UNIT_BMU ? source.get("event.source.bmu", "BMU")
                : source.get("event.source.bms", "BMS {0}", unit);
    }

    /**
     * @return the source, the event and its reason where the entry has one, e.g. a status change; the values recorded
     *         with the entry are left out, so that the text takes a limited number of values
     */
    String event(EventRecord record) {
        return withDetails(eventName(record), eventReason(record));
    }

    /**
     * @return the source, the event, its reason and the values recorded with the entry
     */
    String eventWithValues(EventRecord record) {
        String reason = eventReason(record);
        String values = eventValues(record);
        return withDetails(eventName(record),
                reason.isEmpty() || values.isEmpty() ? reason + values : reason + ", " + values);
    }

    /**
     * @return the payload of the {@code event} trigger: the source and the code of the entry, e.g. {@code BMU:32} or
     *         {@code BMS1:7}
     */
    String eventId(EventRecord record) {
        return (record.isBmu() ? "BMU" : "BMS" + record.getUnit()) + ":" + record.getCode();
    }

    /**
     * The system state is only recorded by the entries of the BMU that report a change of it; nothing else in the
     * protocol carries it, so the {@code system-state} channel follows the event log and not the status block.
     *
     * @return the state the entry leaves the system in, or empty if the entry records no state change
     */
    OptionalInt recordedSystemState(EventRecord record) {
        return record.isBmu() && record.getCode() == EVENT_SYSTEM_STATUS_CHANGED ? OptionalInt.of(record.u8(0))
                : OptionalInt.empty();
    }

    /**
     * @param time the time of the entry, corrected by the offset of the battery clock and in the time zone of openHAB
     * @return the payload of the {@code event-details} trigger: the time, the identifier of the {@code event} trigger,
     *         the source, the event, its reason, the values the entry carries and the full text as a JSON object.
     *         Members an entry does not have are left out, so a rule has to check for them.
     */
    String eventDetails(EventRecord record, ZonedDateTime time) {
        JsonObject details = new JsonObject();
        details.addProperty("time", EVENT_TIME_FORMAT.format(time));
        details.addProperty("id", eventId(record));
        details.addProperty("unit", record.isBmu() ? "BMU" : "BMS");
        if (!record.isBmu()) {
            details.addProperty("tower", record.getUnit());
        }
        details.addProperty("code", record.getCode());
        details.addProperty("event", eventCodeText(record));
        String reason = eventReason(record);
        if (!reason.isEmpty()) {
            details.addProperty("reason", reason);
        }
        addReasonValues(details, record);
        addRecordedValues(details, record);
        details.addProperty("text", eventWithValues(record));
        return details.toString();
    }

    /**
     * Adds the values the reason is derived from, so that a rule does not have to parse its translated text. Which of
     * them an entry carries depends on the event; the bitmaps are also added when they are zero, because that is how
     * an entry reports a condition that disappeared.
     */
    private void addReasonValues(JsonObject details, EventRecord record) {
        int code = record.getCode();
        if (record.isBmu()) {
            switch (code) {
                case EVENT_POWER_OFF -> {
                    if (record.u8(0) != 0) {
                        details.addProperty("reasonCode", record.u8(0));
                    }
                }
                case EVENT_EVENTS_RECORD -> {
                    details.addProperty("reasonCode", record.u8(1));
                    details.addProperty("present", record.u8(0) != 0);
                    if (record.u8(1) == EVENTS_RECORD_WARNINGS) {
                        details.addProperty("errorBits", record.u16BigEndian(2));
                    }
                }
                case EVENT_SYSTEM_STATUS_CHANGED -> {
                    details.addProperty("from", record.u8(1));
                    details.addProperty("to", record.u8(0));
                }
                case EVENT_DATE_TIME_CALIBRATION -> details.addProperty("reasonCode", record.u8(0));
            }
            return;
        }
        switch (code) {
            case EVENT_POWER_OFF -> {
                if (record.u8(1) != 0) {
                    details.addProperty("reasonCode", record.u8(1));
                }
            }
            case EVENT_EVENTS_RECORD -> {
                details.addProperty("warningBits", record.u16LittleEndian(0) | record.u16LittleEndian(2));
                details.addProperty("warning3Bits", record.u16LittleEndian(4));
                details.addProperty("faultBits", record.u16LittleEndian(6));
            }
        }
    }

    /** Adds the values a BMS entry records with the event, in the units of the status channels. */
    private void addRecordedValues(JsonObject details, EventRecord record) {
        if (record.isBmu()) {
            return;
        }
        int code = record.getCode();
        if (code != EVENT_TIMING_RECORD && !BMS_STANDARD_LAYOUT.contains(code)) {
            return;
        }
        details.addProperty("soc", record.u8(9));
        if (BMS_STATE_OF_HEALTH.contains(code)) {
            details.addProperty("soh", record.u8(10));
        }
        if (code != EVENT_TIMING_RECORD) {
            details.addProperty("voltage", BigDecimal.valueOf(record.u16LittleEndian(11), 1));
            details.addProperty("current", BigDecimal.valueOf((short) record.u16LittleEndian(15), 1));
        }
    }

    private String eventName(EventRecord record) {
        return eventSource(record.getUnit()) + ": " + eventCodeText(record);
    }

    private String eventCodeText(EventRecord record) {
        return source.get("event.code." + record.getCode(), "Event {0}", record.getCode());
    }

    private static String withDetails(String name, String details) {
        return details.isEmpty() ? name : name + " (" + details + ")";
    }

    private String eventReason(EventRecord record) {
        int code = record.getCode();
        if (record.isBmu()) {
            return switch (code) {
                case EVENT_POWER_OFF ->
                    record.u8(0) == 0 ? "" : numbered("bmu.power-off.", BMU_POWER_OFF_REASONS, 1, record.u8(0));
                case EVENT_EVENTS_RECORD -> bmuEventsRecord(record);
                case EVENT_SYSTEM_STATUS_CHANGED -> systemState(record.u8(1)) + " → " + systemState(record.u8(0));
                case EVENT_DATE_TIME_CALIBRATION -> numbered("bmu.time-source.", TIME_SOURCES, 0, record.u8(0));
                default -> "";
            };
        }
        return switch (code) {
            case EVENT_POWER_OFF ->
                record.u8(1) == 0 ? "" : numbered("bms.power-off.", BMS_POWER_OFF_REASONS, 1, record.u8(1));
            case EVENT_EVENTS_RECORD -> bmsEventsRecord(record);
            default -> "";
        };
    }

    private String bmuEventsRecord(EventRecord record) {
        String change = record.u8(0) == 0 ? source.get("event.disappeared", "disappeared")
                : source.get("event.appeared", "appeared");
        int error = record.u8(1);
        if (error == EVENTS_RECORD_WARNINGS) {
            // the warning bitmap uses the bit numbers of the error enumeration
            return bitTexts("bmu.error.", BMU_ERRORS, record.u16BigEndian(2)) + ", " + change;
        }
        return error < BMU_ERRORS.length ? source.get("bmu.error." + error, BMU_ERRORS[error]) + ", " + change : change;
    }

    /**
     * The warning and fault words of BMS entries have the meaning of the tower warning and error words of the
     * measurement buffer, but little-endian byte order. An entry without warnings and faults has no reason.
     */
    private String bmsEventsRecord(EventRecord record) {
        LinkedHashSet<String> texts = new LinkedHashSet<>(
                bitTextList("warning.bit.", WARNING_BITS, record.u16LittleEndian(0) | record.u16LittleEndian(2)));
        texts.addAll(bitTextList("warning3.bit.", WARNING3_BITS, record.u16LittleEndian(4)));
        texts.addAll(bitTextList("tower.error.bit.", TOWER_ERROR_BITS, record.u16LittleEndian(6)));
        return String.join(", ", texts);
    }

    /**
     * @param first the value of the first text
     * @return the text of the value, or the value itself if it has no text
     */
    private String numbered(String keyPrefix, String[] defaults, int first, int value) {
        int index = value - first;
        return index >= 0 && index < defaults.length ? source.get(keyPrefix + value, defaults[index])
                : source.get("event.reason.unknown", "Reason {0}", value);
    }

    private String eventValues(EventRecord record) {
        if (record.isBmu()) {
            return "";
        }
        if (record.getCode() == EVENT_TIMING_RECORD) {
            return source.get("event.details.bms-soc", "SoC {0} %", String.valueOf(record.u8(9)));
        }
        if (!BMS_STANDARD_LAYOUT.contains(record.getCode())) {
            return "";
        }
        // the BMS records use little-endian values
        BigDecimal voltage = BigDecimal.valueOf(record.u16LittleEndian(11), 1);
        BigDecimal current = BigDecimal.valueOf((short) record.u16LittleEndian(15), 1);
        return source.get("event.details.bms", "SoC {0} %, {1} V, {2} A", String.valueOf(record.u8(9)),
                voltage.toPlainString(), current.toPlainString());
    }

    private String systemState(int state) {
        return state < SYSTEM_STATES.length ? source.get("system.state." + state, SYSTEM_STATES[state])
                : source.get("system.state.unknown", "State {0}", state);
    }

    private String bitTexts(String keyPrefix, String[] defaults, int bits) {
        List<String> texts = bitTextList(keyPrefix, defaults, bits);
        return texts.isEmpty() ? source.get("text.none", "None") : String.join(", ", texts);
    }

    private List<String> bitTextList(String keyPrefix, String[] defaults, int bits) {
        List<String> texts = new ArrayList<>();
        for (int bit = 0; bit < defaults.length; bit++) {
            if ((bits & (1 << bit)) != 0) {
                texts.add(source.get(keyPrefix + bit, defaults[bit]));
            }
        }
        return texts;
    }
}
