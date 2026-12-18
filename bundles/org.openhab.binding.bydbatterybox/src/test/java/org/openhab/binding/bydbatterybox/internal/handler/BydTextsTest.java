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

import static org.junit.jupiter.api.Assertions.*;

import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.text.MessageFormat;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.List;
import java.util.Properties;
import java.util.Set;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.openhab.binding.bydbatterybox.internal.Fixtures;
import org.openhab.binding.bydbatterybox.internal.dto.EventRecord;
import org.openhab.binding.bydbatterybox.internal.protocol.BydCommunicationException;
import org.openhab.binding.bydbatterybox.internal.protocol.BydDecoder;

/**
 * Tests {@link BydTexts} with the texts of the binding's default i18n file.
 *
 * @author Michael Weger - Initial contribution
 */
@NonNullByDefault
class BydTextsTest {

    private final Properties properties = new Properties();
    private final Set<String> missingKeys = new HashSet<>();
    private final BydTexts texts = new BydTexts(this::lookup);

    @BeforeEach
    void loadTranslations() throws IOException {
        try (InputStream in = BydTextsTest.class.getResourceAsStream("/OH-INF/i18n/bydbatterybox.properties")) {
            assertNotNull(in);
            properties.load(new InputStreamReader(in, StandardCharsets.UTF_8));
        }
    }

    private String lookup(String key, String defaultText, Object... arguments) {
        String text = properties.getProperty(key);
        if (text == null) {
            missingKeys.add(key);
            text = defaultText;
        }
        return MessageFormat.format(text, arguments);
    }

    @Test
    void systemErrors() {
        assertEquals("None", texts.systemErrors(0));
        assertEquals("Cell imbalance, Cell overvoltage", texts.systemErrors(1 << 6 | 1 << 10));
        assertTrue(missingKeys.isEmpty(), () -> "missing i18n keys " + missingKeys);
    }

    @Test
    void towerWarnings() {
        assertEquals("None", texts.towerWarnings(0, 0, 0));
        assertEquals("Cell imbalance", texts.towerWarnings(1 << 4, 0, 0));
        assertEquals("Battery overvoltage, Air switch abnormal", texts.towerWarnings(1 | 1 << 15, 0, 0));
        // the second word has the meaning of the first, the third its own; each text is listed once
        assertEquals("Battery overvoltage, Cell imbalance, Main circuit failure",
                texts.towerWarnings(1, 1 | 1 << 4, 1 | 1 << 12));
        assertTrue(missingKeys.isEmpty(), () -> "missing i18n keys " + missingKeys);
    }

    @Test
    void cellNumbers() {
        assertEquals("None", texts.cellNumbers(List.of()));
        assertEquals("5, 17", texts.cellNumbers(List.of(5, 17)));
        assertTrue(missingKeys.isEmpty(), () -> "missing i18n keys " + missingKeys);
    }

    @Test
    void towerErrors() {
        assertEquals("None", texts.towerErrors(0));
        assertEquals("Main relay failure, Functional safety failure", texts.towerErrors(1 << 8 | 1 << 15));
        assertTrue(missingKeys.isEmpty(), () -> "missing i18n keys " + missingKeys);
    }

    private static final ZonedDateTime TIME = ZonedDateTime.of(2026, 11, 22, 8, 0, 0, 0, ZoneOffset.ofHours(1));

    private static EventRecord event(int unit, int code, String hex) {
        return new EventRecord(unit, code, LocalDateTime.of(2026, 11, 22, 8, 0), HexFormat.of().parseHex(hex));
    }

    @Test
    void bmsEventDetailsOfSocCalibrationStopAndAdditionalInfo() {
        // recorded on an HVS 7.7 on 2026-11-16 and 2026-11-22
        assertEquals("BMS 1: SoC calibration stop (SoC 9 %, 309.5 V, -0.5 A)",
                texts.eventWithValues(event(1, 10, "000000000000000001090a170c1d0cfbff9d0c910c1a16")));
        assertEquals(
                "{\"time\":\"2026-11-22T08:00:00+01:00\",\"id\":\"BMS1:10\",\"unit\":\"BMS\","
                        + "\"tower\":1,\"code\":10,\"event\":\"SoC calibration stop\",\"soc\":9,"
                        + "\"voltage\":309.5,\"current\":-0.5,"
                        + "\"text\":\"BMS 1: SoC calibration stop (SoC 9 %, 309.5 V, -0.5 A)\"}",
                texts.eventDetails(event(1, 10, "000000000000000001090a170c1d0cfbff9d0c910c1a16"), TIME));
        assertEquals("BMS 1: Events additional info (SoC 5 %, 307.2 V, 0.0 A)",
                texts.eventWithValues(event(1, 21, "000000000000000018055e000c050c00003205011e0000")));
        assertTrue(missingKeys.isEmpty(), () -> "missing i18n keys " + missingKeys);
    }

    @Test
    void bmuEventsRecordWithWarningBitmap() {
        // error number 23 carries a warning bitmap in bytes 2..3: cell voltage too low (bit 3), battery imbalance (14)
        assertEquals("BMU: Events record (Cell voltage too low, Battery imbalance, appeared)",
                texts.event(event(EventRecord.UNIT_BMU, 2, "01174008ffffffffffffffffffffffffffffffffffffff")));
        assertTrue(missingKeys.isEmpty(), () -> "missing i18n keys " + missingKeys);
    }

    @Test
    void bmuEventsRecordWithLaterErrors() {
        assertEquals("BMU: Events record (Inverter communication timeout, appeared)",
                texts.event(event(EventRecord.UNIT_BMU, 2, "0116" + "ff".repeat(21))));
        assertEquals("BMU: Events record (Air switch abnormal, disappeared)",
                texts.event(event(EventRecord.UNIT_BMU, 2, "0018" + "ff".repeat(21))));
        assertEquals("BMU: Events record (disappeared)",
                texts.event(event(EventRecord.UNIT_BMU, 2, "0019" + "ff".repeat(21))));
        assertTrue(missingKeys.isEmpty(), () -> "missing i18n keys " + missingKeys);
    }

    @Test
    void powerOffReasons() {
        assertEquals("BMU: Power off (LED button pressed)",
                texts.event(event(EventRecord.UNIT_BMU, 1, "01" + "00".repeat(22))));
        assertEquals("BMU: Power off (Reset requested by the inverter)",
                texts.event(event(EventRecord.UNIT_BMU, 1, "07" + "00".repeat(22))));
        assertEquals("BMU: Power off", texts.event(event(EventRecord.UNIT_BMU, 1, "00".repeat(23))));
        assertEquals("BMS 1: Power off (Battery undervoltage)", texts.event(event(1, 1, "0008" + "00".repeat(21))));
        assertEquals("BMS 1: Power off (Reason 9)", texts.event(event(1, 1, "0009" + "00".repeat(21))));
        assertTrue(missingKeys.isEmpty(), () -> "missing i18n keys " + missingKeys);
    }

    @Test
    void dateTimeCalibrationSource() {
        assertEquals("BMU: Date/time calibration (Set by the inverter)",
                texts.event(event(EventRecord.UNIT_BMU, 111, "01" + "00".repeat(22))));
        assertEquals("BMU: Date/time calibration (Set from the internet)",
                texts.event(event(EventRecord.UNIT_BMU, 111, "02" + "00".repeat(22))));
        assertTrue(missingKeys.isEmpty(), () -> "missing i18n keys " + missingKeys);
    }

    @Test
    void bmsEventsRecordWithWarningsAndFaults() {
        // recorded on an HVS with 2 towers: cell overvoltage warning while charging at SoC 99 %
        EventRecord warning = event(1, 2, "040000000000000018636491089b08c5ff7a0d490d1615");
        assertEquals("BMS 1: Events record (Cell overvoltage)", texts.event(warning));
        assertEquals("BMS 1: Events record (Cell overvoltage, SoC 99 %, 219.3 V, -5.9 A)",
                texts.eventWithValues(warning));
        // the same entry without warnings, as recorded when the warning was cleared
        assertEquals("BMS 1: Events record",
                texts.event(event(1, 2, "000000000000000018636450084f086a00020dfb0c1715")));
        // third warning word and fault word: current sensor failure (bit 15) and main relay failure (bit 8)
        assertEquals("BMS 1: Events record (Current sensor failure, Main relay failure)",
                texts.event(event(1, 2, "0000000000800001" + "00".repeat(15))));
        assertTrue(missingKeys.isEmpty(), () -> "missing i18n keys " + missingKeys);
    }

    @Test
    void timingRecordShowsOnlyTheStateOfCharge() {
        // recorded on an HVS 7.7 with BMS firmware 3.32 on 2026-11-29; bytes 11..20 hold two counters there, so the
        // voltage and the current of the standard layout must not be read from this entry
        EventRecord firmware332 = event(1, 3, "000000000000000018065e180033cd02000aab02001b17");
        assertEquals("BMS 1: Timing record", texts.event(firmware332));
        assertEquals("BMS 1: Timing record (SoC 6 %)", texts.eventWithValues(firmware332));
        // recorded on an HVS with 2 towers and BMS firmware 3.30, where the same bytes hold 210.4 V and -0.5 A
        assertEquals("BMS 1: Timing record (SoC 50 %)",
                texts.eventWithValues(event(1, 3, "000000000000000018326438083308fbffda0cd80c1413")));
        assertTrue(missingKeys.isEmpty(), () -> "missing i18n keys " + missingKeys);
    }

    @Test
    void bmsEventsRecordWithCellUndervoltage() {
        // recorded on an HVS 7.7 at a state of charge of 5 %, cleared 50 minutes later
        assertEquals("BMS 1: Events record (Cell undervoltage)",
                texts.event(event(1, 2, "080000000000000018055ed30bd50b0000780cb80b1c17")));
        assertEquals("BMS 1: Events record (Cell undervoltage, SoC 5 %, 302.7 V, 0.0 A)",
                texts.eventWithValues(event(1, 2, "080000000000000018055ed30bd50b0000780cb80b1c17")));
        assertTrue(missingKeys.isEmpty(), () -> "missing i18n keys " + missingKeys);
    }

    @Test
    void newEventCodesHaveTexts() {
        assertEquals("BMU: Firmware update failed", texts.event(event(EventRecord.UNIT_BMU, 103, "00".repeat(23))));
        assertEquals("BMU: Parameter table update finished",
                texts.event(event(EventRecord.UNIT_BMU, 120, "00".repeat(23))));
        assertTrue(missingKeys.isEmpty(), () -> "missing i18n keys " + missingKeys);
    }

    @Test
    void bmsEvents() throws BydCommunicationException {
        List<EventRecord> records = BydDecoder.decodeEventLog(1, Fixtures.chunkPayloads("event-bms1", 5));

        assertEquals("BMS 1: Stop discharging (SoC 7 %, 305.3 V, 0.0 A)", texts.eventWithValues(records.get(0)));
        assertEquals("BMS 1: Start charging (SoC 10 %, 311.3 V, -1.8 A)", texts.eventWithValues(records.get(4)));
        assertEquals("BMS 1: SoC calibration stop (SoC 9 %, 309.5 V, -0.5 A)", texts.eventWithValues(records.get(8)));
        assertEquals("BMS 1: Pre-charge successful (SoC 5 %, 306.7 V, 0.0 A)", texts.eventWithValues(records.get(16)));
        // without the recorded values, the text takes a limited number of values
        assertEquals("BMS 1: Stop discharging", texts.event(records.get(0)));
        assertEquals("BMS 1: Start charging", texts.event(records.get(4)));
        assertTrue(missingKeys.isEmpty(), () -> "missing i18n keys " + missingKeys);
    }

    @Test
    void bmuEvents() throws BydCommunicationException {
        List<EventRecord> records = BydDecoder.decodeEventLog(EventRecord.UNIT_BMU,
                Fixtures.chunkPayloads("event-bmu", 5));

        assertEquals("BMU: SOP info", texts.event(records.get(0)));
        assertEquals("BMU: System status changed (Pre-charge → Active)", texts.event(records.get(2)));
        assertEquals("BMU: System status changed (Standby → Inactive)", texts.event(records.get(9)));
        assertEquals("BMU: Functional safety info", texts.event(records.get(10)));
        // the reason belongs to both texts
        assertEquals("BMU: System status changed (Pre-charge → Active)", texts.eventWithValues(records.get(2)));
        assertTrue(missingKeys.isEmpty(), () -> "missing i18n keys " + missingKeys);
    }

    @Test
    void unknownEventCodeFallsBack() {
        EventRecord record = new EventRecord(EventRecord.UNIT_BMU, 200, java.time.LocalDateTime.of(2026, 1, 1, 0, 0),
                new byte[23]);
        assertEquals("BMU: Event 200", texts.event(record));
    }

    @Test
    void eventDetailsOfBmsEntriesCarryTheValuesBehindTheText() {
        assertEquals(
                "{\"time\":\"2026-11-22T08:00:00+01:00\",\"id\":\"BMS1:5\",\"unit\":\"BMS\","
                        + "\"tower\":1,\"code\":5,\"event\":\"Stop charging\",\"soc\":8,\"soh\":94,\"voltage\":309.5,"
                        + "\"current\":-0.1,\"text\":\"BMS 1: Stop charging (SoC 8 %, 309.5 V, -0.1 A)\"}",
                texts.eventDetails(event(1, 5, "000000000000000018085e170c1d0cffff9b0c7d0c1b17"), TIME));
        // the bitmaps are reported even where they are zero, because that is how a cleared condition is recorded
        assertEquals(
                "{\"time\":\"2026-11-22T08:00:00+01:00\",\"id\":\"BMS1:2\",\"unit\":\"BMS\","
                        + "\"tower\":1,\"code\":2,\"event\":\"Events record\","
                        + "\"reason\":\"Current sensor failure, Main relay failure\","
                        + "\"warningBits\":0,\"warning3Bits\":32768,\"faultBits\":256,"
                        + "\"soc\":0,\"soh\":0,\"voltage\":0.0,\"current\":0.0,\"text\":\"BMS 1: Events record "
                        + "(Current sensor failure, Main relay failure, SoC 0 %, 0.0 V, 0.0 A)\"}",
                texts.eventDetails(event(1, 2, "0000000000800001" + "00".repeat(15)), TIME));
        assertTrue(missingKeys.isEmpty(), () -> "missing i18n keys " + missingKeys);
    }

    @Test
    void eventDetailsOfBmuEntriesCarryTheValuesBehindTheText() {
        assertEquals(
                "{\"time\":\"2026-11-22T08:00:00+01:00\",\"id\":\"BMU:32\",\"unit\":\"BMU\","
                        + "\"code\":32,\"event\":\"System status changed\",\"reason\":\"Inactive → Active\","
                        + "\"from\":1,\"to\":3,\"text\":\"BMU: System status changed (Inactive → Active)\"}",
                texts.eventDetails(event(EventRecord.UNIT_BMU, 32, "0301" + "00".repeat(21)), TIME));
        assertEquals(
                "{\"time\":\"2026-11-22T08:00:00+01:00\",\"id\":\"BMU:2\",\"unit\":\"BMU\","
                        + "\"code\":2,\"event\":\"Events record\","
                        + "\"reason\":\"Cell voltage too low, Battery imbalance, appeared\","
                        + "\"reasonCode\":23,\"present\":true,\"errorBits\":16392,"
                        + "\"text\":\"BMU: Events record (Cell voltage too low, Battery imbalance, appeared)\"}",
                texts.eventDetails(event(EventRecord.UNIT_BMU, 2, "01174008" + "ff".repeat(19)), TIME));
        assertTrue(missingKeys.isEmpty(), () -> "missing i18n keys " + missingKeys);
    }

    @Test
    void eventDetailsLeaveOutMembersAnEntryDoesNotHave() {
        // a reason named by a single value, and no recorded values, because the entry does not use the common layout
        assertEquals(
                "{\"time\":\"2026-11-22T08:00:00+01:00\",\"id\":\"BMS1:1\",\"unit\":\"BMS\","
                        + "\"tower\":1,\"code\":1,\"event\":\"Power off\",\"reason\":\"Battery undervoltage\","
                        + "\"reasonCode\":8,\"text\":\"BMS 1: Power off (Battery undervoltage)\"}",
                texts.eventDetails(event(1, 1, "0008" + "00".repeat(21)), TIME));
        // the same entry without a reason
        assertEquals(
                "{\"time\":\"2026-11-22T08:00:00+01:00\",\"id\":\"BMS1:1\",\"unit\":\"BMS\","
                        + "\"tower\":1,\"code\":1,\"event\":\"Power off\",\"text\":\"BMS 1: Power off\"}",
                texts.eventDetails(event(1, 1, "00".repeat(23)), TIME));
        // the timing record has a state of charge, but no voltage and no current
        assertEquals(
                "{\"time\":\"2026-11-22T08:00:00+01:00\",\"id\":\"BMS1:3\",\"unit\":\"BMS\","
                        + "\"tower\":1,\"code\":3,\"event\":\"Timing record\",\"soc\":6,\"soh\":94,"
                        + "\"text\":\"BMS 1: Timing record (SoC 6 %)\"}",
                texts.eventDetails(event(1, 3, "000000000000000018065e180033cd02000aab02001b17"), TIME));
        assertTrue(missingKeys.isEmpty(), () -> "missing i18n keys " + missingKeys);
    }
}
