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
package org.openhab.binding.e3dc.internal;

import static java.util.Objects.requireNonNull;
import static org.junit.jupiter.api.Assertions.*;

import java.time.LocalTime;
import java.util.List;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.junit.jupiter.api.Test;
import org.openhab.binding.e3dc.internal.rscp.RscpCodec;
import org.openhab.binding.e3dc.internal.rscp.RscpTag;
import org.openhab.binding.e3dc.internal.rscp.RscpType;
import org.openhab.binding.e3dc.internal.rscp.RscpValue;

/**
 * Tests the text form of an idle period.
 *
 * <p>
 * The text is what a user types into the channel and what the binding writes back, so parsing and
 * rendering have to agree, and a malformed line has to be rejected rather than sent to the device.
 *
 * @author Bernd Weymann - Initial contribution
 */
@NonNullByDefault
class E3DCIdlePeriodTest {

    @Test
    void aPeriodParsesIntoItsFields() {
        E3DCIdlePeriod period = E3DCIdlePeriod.parse("weekend:saturday,sunday:charge:true:08:00-18:00");

        assertNotNull(period);
        assertEquals("weekend", period.name());
        assertEquals(E3DCIdlePeriod.Type.CHARGE, period.type());
        assertTrue(period.active());
        assertEquals(LocalTime.of(8, 0), period.start());
        assertEquals(LocalTime.of(18, 0), period.stop());
        // saturday is bit 5 and sunday bit 6, counted from monday as the least significant bit
        assertEquals((1 << 5) | (1 << 6), period.weekdays());
    }

    @Test
    void theTextFormParsesBackToTheSamePeriod() {
        String text = "workdays:monday,tuesday,wednesday,thursday,friday:discharge:false:00:00-23:59";
        E3DCIdlePeriod period = E3DCIdlePeriod.parse(text);

        assertNotNull(period);
        assertEquals(text, period.toText(), "rendering has to reproduce the parsed text");
        assertEquals(E3DCIdlePeriod.Type.DISCHARGE, period.type());
        assertFalse(period.active());
    }

    @Test
    void aWholeDayListParsesAndRendersInOrder() {
        String text = "all:monday,tuesday,wednesday,thursday,friday,saturday,sunday:charge:true:06:30-21:15";
        List<E3DCIdlePeriod> periods = E3DCIdlePeriod.parseAll(text);

        assertNotNull(periods);
        assertEquals(1, periods.size());
        assertEquals(0x7F, periods.get(0).weekdays(), "all seven days");
        assertEquals(text, E3DCIdlePeriod.toText(periods));
    }

    @Test
    void severalPeriodsAreCarriedAsSeveralLines() {
        String text = "night:monday,tuesday:charge:true:00:00-06:00\n"
                + "evening:saturday,sunday:discharge:true:18:00-23:59";
        List<E3DCIdlePeriod> periods = E3DCIdlePeriod.parseAll(text);

        assertNotNull(periods);
        assertEquals(2, periods.size());
        assertEquals("night", periods.get(0).name());
        assertEquals("evening", periods.get(1).name());
        assertEquals(text, E3DCIdlePeriod.toText(periods));
    }

    @Test
    void anEmptyTextIsAnEmptyList() {
        List<E3DCIdlePeriod> periods = E3DCIdlePeriod.parseAll("");

        assertNotNull(periods);
        assertTrue(periods.isEmpty());
        assertEquals("", E3DCIdlePeriod.toText(periods));
    }

    @Test
    void malformedTextIsRejectedRatherThanSent() {
        // a day that does not exist
        assertNull(E3DCIdlePeriod.parse("x:moonday:charge:true:00:00-01:00"));
        // no day at all
        assertNull(E3DCIdlePeriod.parse("x::charge:true:00:00-01:00"));
        // an unknown mode
        assertNull(E3DCIdlePeriod.parse("x:monday:hold:true:00:00-01:00"));
        // a time that does not exist
        assertNull(E3DCIdlePeriod.parse("x:monday:charge:true:24:00-25:00"));
        assertNull(E3DCIdlePeriod.parse("x:monday:charge:true:aa:bb-cc:dd"));
        // too few fields
        assertNull(E3DCIdlePeriod.parse("x:monday:charge"));
        // a missing name
        assertNull(E3DCIdlePeriod.parse(":monday:charge:true:00:00-01:00"));
    }

    @Test
    void oneMalformedLineMakesTheWholeListInvalid() {
        assertNull(E3DCIdlePeriod.parseAll("good:monday:charge:true:00:00-01:00\nbroken"));
    }

    /** Without a window the text has fewer fields than the format has, so it is no period. */
    @Test
    void aLineWithoutAWindowIsRejected() {
        assertNull(E3DCIdlePeriod.parse("x:monday:charge:true"));
        assertNull(E3DCIdlePeriod.parse("x:monday:true", E3DCIdlePeriod.Type.CHARGE));
    }

    /** The flag between the mode and the window has to name a state; an empty field names none. */
    @Test
    void anEmptyFlagFieldIsRejected() {
        assertNull(E3DCIdlePeriod.parse("x:monday:charge::08:00-18:00"));
        assertNull(E3DCIdlePeriod.parse("x:monday::08:00-18:00", E3DCIdlePeriod.Type.CHARGE));
    }

    /** Every field and the window are trimmed, because a user writes the text by hand. */
    @Test
    void theFieldsAndTheWindowMayCarrySpaces() {
        E3DCIdlePeriod period = E3DCIdlePeriod.parse("  weekend : saturday , sunday : charge : on : 08:00 - 18:00  ");

        assertNotNull(period);
        assertEquals("weekend", period.name());
        assertEquals((1 << 5) | (1 << 6), period.weekdays());
        assertTrue(period.active());
        assertEquals(LocalTime.of(8, 0), period.start());
        assertEquals(LocalTime.of(18, 0), period.stop());

        E3DCIdlePeriod directional = E3DCIdlePeriod.parse(" weekend : saturday,sunday : false : 08:00-18:00 ",
                E3DCIdlePeriod.Type.CHARGE);

        assertNotNull(directional);
        assertEquals("weekend", directional.name());
        assertFalse(directional.active());
    }

    @Test
    void aSingleDigitHourIsAccepted() {
        E3DCIdlePeriod period = E3DCIdlePeriod.parse("x:monday:charge:true:8:00-9:30");

        assertNotNull(period);
        assertEquals(LocalTime.of(8, 0), period.start());
        assertEquals(LocalTime.of(9, 30), period.stop());
        assertEquals("x:monday:charge:true:08:00-09:30", period.toText(), "the text is rendered padded");
    }

    @Test
    void theIdleTypesUseTheCodesOfTheInterface() {
        assertEquals(0, E3DCIdlePeriod.Type.CHARGE.getCode());
        assertEquals(1, E3DCIdlePeriod.Type.DISCHARGE.getCode());
        assertEquals(E3DCIdlePeriod.Type.CHARGE, E3DCIdlePeriod.Type.fromCode(0));
        assertEquals(E3DCIdlePeriod.Type.DISCHARGE, E3DCIdlePeriod.Type.fromCode(1));
        assertNull(E3DCIdlePeriod.Type.fromCode(9), "an unknown code is not a type");
    }

    /**
     * The device reports the periods as one container each, and the text form has to reproduce what the
     * user could type back in.
     */
    @Test
    void thePeriodsOfAResponseAreRenderedAsText() {
        RscpValue period = RscpValue.container(0x0140027A,
                List.of(RscpValue.cstring(0x01800302, "weekend"), RscpValue.uchar8(0x01800083, 0),
                        RscpValue.uchar8(0x01800303, (1 << 5) | (1 << 6)),
                        RscpValue.of(0x01800301, RscpType.BOOL, Boolean.TRUE), RscpValue.int32(0x01800304, 8 * 3600),
                        RscpValue.int32(0x01800305, 18 * 3600)));
        RscpValue response = RscpValue.container(0x01800033, List.of(period));

        String text = E3DCIdlePeriod.toTextFromResponse(response);
        assertEquals("weekend:saturday,sunday:charge:true:08:00-18:00", text);
        // and the rendered text parses back to the same period
        List<E3DCIdlePeriod> parsed = E3DCIdlePeriod.parseAll(text);
        assertNotNull(parsed);
        assertEquals(1, parsed.size());
        assertEquals(0, parsed.get(0).type().getCode());
    }

    /**
     * A response without periods renders as empty text rather than as an invalid line.
     */
    @Test
    void aResponseWithoutPeriodsRendersAsEmptyText() {
        assertEquals("", E3DCIdlePeriod.toTextFromResponse(RscpValue.container(0x01800033, List.of())));
        // a container that lacks the fields of a period is skipped
        RscpValue incomplete = RscpValue.container(0x0140027A, List.of(RscpValue.cstring(0x01800302, "incomplete")));
        assertEquals("", E3DCIdlePeriod.toTextFromResponse(RscpValue.container(0x01800033, List.of(incomplete))));
    }

    /** The type may arrive under the tag of the request side, which reference clients read it from. */
    @Test
    void theTypeIsAlsoReadFromTheTagOfTheRequestSide() {
        RscpValue period = RscpValue.container(0x0140027A,
                List.of(RscpValue.cstring(0x01800302, "night"), RscpValue.uchar8(0x01000083, 1),
                        RscpValue.uchar8(0x01800303, 0x7F), RscpValue.of(0x01800301, RscpType.BOOL, Boolean.TRUE),
                        RscpValue.uint32(0x01800304, 22 * 3600), RscpValue.uint32(0x01800305, 23 * 3600)));
        List<E3DCIdlePeriod> periods = E3DCIdlePeriod.fromResponse(RscpValue.container(0x01800033, List.of(period)));

        assertEquals(1, periods.size());
        assertEquals(E3DCIdlePeriod.Type.DISCHARGE, periods.get(0).type());
    }

    @Test
    void theBlockerCoversAllDaysAroundTheClock() {
        E3DCIdlePeriod charge = E3DCIdlePeriod.blocker(E3DCIdlePeriod.Type.CHARGE);
        E3DCIdlePeriod discharge = E3DCIdlePeriod.blocker(E3DCIdlePeriod.Type.DISCHARGE);

        assertEquals("OH_Block_Charge", charge.name());
        assertEquals("OH_Block_Discharge", discharge.name());
        assertEquals("OH_Block_Charge:monday,tuesday,wednesday,thursday,friday,saturday,sunday:charge:true:00:00-23:59",
                charge.toText());
        assertTrue(charge.blocks(E3DCIdlePeriod.Type.CHARGE));
        assertFalse(charge.blocks(E3DCIdlePeriod.Type.DISCHARGE), "a lock of charging does not lock discharging");
        assertTrue(discharge.blocks(E3DCIdlePeriod.Type.DISCHARGE));
        // the text of the blocker parses back to the same period
        assertEquals(charge, E3DCIdlePeriod.parse(charge.toText()));
    }

    @Test
    void onlyTheActiveEntryOfTheSwitchBlocks() {
        assertFalse(parsed("p:monday,tuesday:charge:true:08:00-12:00").blocks(E3DCIdlePeriod.Type.CHARGE),
                "an entry of another name is not the one of the switch");
        assertFalse(parsed(
                "OH_Block_Charge:monday,tuesday,wednesday,thursday,friday,saturday,sunday:charge:false:00:00-23:59")
                .blocks(E3DCIdlePeriod.Type.CHARGE), "not active");
        assertTrue(parsed(
                "OH_Block_Charge:monday,tuesday,wednesday,thursday,friday,saturday,sunday:charge:true:00:00-23:59")
                .blocks(E3DCIdlePeriod.Type.CHARGE));
        assertFalse(parsed("p:monday,tuesday,wednesday,thursday,friday,saturday,sunday:charge:false:00:00-23:59")
                .blocks(E3DCIdlePeriod.Type.CHARGE), "not active");
    }

    @Test
    void aWindowMustEndAfterItStarts() {
        assertTrue(parsed("a:monday:charge:true:08:00-18:00").hasValidWindow());
        assertFalse(parsed("a:monday:charge:true:18:00-08:00").hasValidWindow());
        assertFalse(parsed("a:monday:charge:true:08:00-08:00").hasValidWindow());
    }

    /**
     * The write carries the fields as rscp2mqtt writes them: name as text, type and weekdays as one byte,
     * the flag as a boolean, and start and stop in seconds since midnight.
     */
    @Test
    void theRequestCarriesTheFieldsAsTheDeviceExpectsThem() {
        E3DCIdlePeriod period = E3DCIdlePeriod.parse("weekend:saturday,sunday:discharge:true:08:30-18:00");
        assertNotNull(period);
        List<RscpValue> request = E3DCIdlePeriod.toRequest(List.of(period));

        assertEquals(1, request.size());
        RscpValue list = request.get(0);
        assertEquals(0x0100002F, list.getTag());
        assertEquals(1, list.getChildren().size());
        RscpValue container = list.getChildren().get(0);
        assertEquals(0x0140027A, container.getTag());
        RscpValue type = container.find(0x01000083);
        RscpValue active = container.find(0x01800301);
        RscpValue start = container.find(0x01800304);
        RscpValue stop = container.find(0x01800305);
        assertNotNull(type);
        assertNotNull(active);
        assertNotNull(start);
        assertNotNull(stop);
        assertEquals("weekend", container.findString(0x01800302));
        assertEquals(RscpType.UCHAR8, type.getType());
        assertEquals(1, requireNonNull(type.asNumber()).intValue());
        assertEquals((1 << 5) | (1 << 6), requireNonNull(container.findNumber(0x01800303)).intValue());
        assertEquals(RscpType.BOOL, active.getType());
        assertEquals(Boolean.TRUE, active.getValue());
        assertEquals(RscpType.UINT32, start.getType());
        assertEquals(8 * 3600 + 30 * 60, requireNonNull(start.asNumber()).intValue());
        assertEquals(18 * 3600, requireNonNull(stop.asNumber()).intValue());
    }

    @Test
    void anEmptyListIsAnEmptyContainer() {
        List<RscpValue> request = E3DCIdlePeriod.toRequest(List.of());

        assertEquals(1, request.size());
        assertEquals(0x0100002F, request.get(0).getTag());
        assertTrue(request.get(0).getChildren().isEmpty());
    }

    @Test
    void periodsOfAnAnswerThatTravelledOverTheWireAreRead() throws Exception {
        // the names arrive as the bytes the device sent, so reading them has to decode the text
        RscpValue period = RscpValue.container(RscpTag.EMS_IDLE_PERIOD_2,
                List.of(RscpValue.cstring(RscpTag.EMS_PERIOD_NAME, "OH_Block_Discharge"),
                        RscpValue.uchar8(RscpTag.EMS_IDLE_PERIOD_TYPE, 1),
                        RscpValue.uchar8(RscpTag.EMS_PERIOD_WEEKDAYS, 127),
                        RscpValue.bool(RscpTag.EMS_PERIOD_ACTIVE, true),
                        RscpValue.of(RscpTag.EMS_PERIOD_START, RscpType.UINT32, 0L),
                        RscpValue.of(RscpTag.EMS_PERIOD_STOP, RscpType.UINT32, 86340L)));
        RscpValue answer = RscpValue.container(RscpTag.EMS_GET_IDLE_PERIODS_2, List.of(period));

        RscpValue decoded = RscpCodec.decodeFrame(RscpCodec.encodeFrame(List.of(answer))).get(0);
        List<E3DCIdlePeriod> periods = E3DCIdlePeriod.fromResponse(decoded);

        assertEquals(1, periods.size());
        assertEquals(E3DCIdlePeriod.blocker(E3DCIdlePeriod.Type.DISCHARGE), periods.get(0));
        assertTrue(periods.get(0).blocks(E3DCIdlePeriod.Type.DISCHARGE));
    }

    /** The channel of a direction carries the text without the direction, which the channel itself means. */
    @Test
    void aDirectionalChannelTextNamesNoDirection() {
        E3DCIdlePeriod period = E3DCIdlePeriod.parse("weekend:saturday,sunday:true:08:00-18:00",
                E3DCIdlePeriod.Type.CHARGE);

        assertNotNull(period);
        assertEquals(E3DCIdlePeriod.Type.CHARGE, period.type());
        assertEquals("weekend", period.name());
        assertTrue(period.active());
        assertEquals("weekend:saturday,sunday:true:08:00-18:00", period.toDirectionalText());
    }

    @Test
    void aDirectionalListRendersOnlyItsOwnDirection() {
        List<E3DCIdlePeriod> periods = List.of(parsed("weekend:saturday,sunday:charge:true:08:00-18:00"),
                parsed("night:monday,tuesday:discharge:false:00:00-06:00"));

        assertEquals("weekend:saturday,sunday:true:08:00-18:00",
                E3DCIdlePeriod.toText(periods, E3DCIdlePeriod.Type.CHARGE));
        assertEquals("night:monday,tuesday:false:00:00-06:00",
                E3DCIdlePeriod.toText(periods, E3DCIdlePeriod.Type.DISCHARGE));
        // and the rendered text parses back with the direction of the channel
        List<E3DCIdlePeriod> parsed = E3DCIdlePeriod.parseAll("night:monday,tuesday:false:00:00-06:00",
                E3DCIdlePeriod.Type.DISCHARGE);
        assertNotNull(parsed);
        assertEquals(periods.get(1), parsed.get(0));
    }

    @Test
    void aMalformedDirectionalLineIsRejected() {
        assertNull(E3DCIdlePeriod.parse("weekend:saturday,sunday:true:08:00-18:00:x", E3DCIdlePeriod.Type.CHARGE),
                "a text that is longer than a window is no period");
        assertNull(E3DCIdlePeriod.parse("weekend:moonday:true:08:00-18:00", E3DCIdlePeriod.Type.CHARGE),
                "a day that does not exist");
        assertNull(E3DCIdlePeriod.parseAll("x:weekend:monday:true:08:00-18:00", E3DCIdlePeriod.Type.CHARGE),
                "the days are the second field");
    }

    /** A period container as the device reports it. */
    private static RscpValue periodValue(String name, int typeCode, int weekdays, boolean active, int start, int stop) {
        return RscpValue.container(RscpTag.EMS_IDLE_PERIOD_2, List.of(RscpValue.cstring(RscpTag.EMS_PERIOD_NAME, name),
                RscpValue.uchar8(RscpTag.EMS_IDLE_PERIOD_TYPE, typeCode),
                RscpValue.uchar8(RscpTag.EMS_PERIOD_WEEKDAYS, weekdays),
                RscpValue.bool(RscpTag.EMS_PERIOD_ACTIVE, active), RscpValue.uint32(RscpTag.EMS_PERIOD_START, start),
                RscpValue.uint32(RscpTag.EMS_PERIOD_STOP, stop)));
    }

    /**
     * The strict reading aborts a write when the device reports a period the binding cannot decode, because the
     * write would otherwise drop that period from the device.
     */
    @Test
    void theCompleteReadingRejectsAPeriodItCannotDecode() {
        RscpValue complete = periodValue("weekend", 0, (1 << 5) | (1 << 6), true, 8 * 3600, 18 * 3600);

        List<E3DCIdlePeriod> periods = E3DCIdlePeriod
                .fromResponseComplete(RscpValue.container(RscpTag.EMS_GET_IDLE_PERIODS_2, List.of(complete)));
        assertNotNull(periods);
        assertEquals(1, periods.size());
        assertEquals("weekend", periods.get(0).name());

        RscpValue missingField = RscpValue.container(RscpTag.EMS_IDLE_PERIOD_2,
                List.of(RscpValue.cstring(RscpTag.EMS_PERIOD_NAME, "incomplete")));
        assertNull(
                E3DCIdlePeriod.fromResponseComplete(
                        RscpValue.container(RscpTag.EMS_GET_IDLE_PERIODS_2, List.of(complete, missingField))),
                "one entry that cannot be decoded has to fail the whole reading");

        RscpValue unknownType = periodValue("unknown", 9, 1 << 5, true, 8 * 3600, 18 * 3600);
        assertNull(
                E3DCIdlePeriod.fromResponseComplete(
                        RscpValue.container(RscpTag.EMS_GET_IDLE_PERIODS_2, List.of(unknownType))),
                "an unknown type cannot be written back either");

        // the lenient reading for display skips the entry it cannot decode
        assertEquals(1,
                E3DCIdlePeriod
                        .fromResponse(
                                RscpValue.container(RscpTag.EMS_GET_IDLE_PERIODS_2, List.of(complete, missingField)))
                        .size());
    }

    @Test
    void theCompleteReadingOfAResponseWithoutPeriodsIsAnEmptyList() {
        List<E3DCIdlePeriod> periods = E3DCIdlePeriod
                .fromResponseComplete(RscpValue.container(RscpTag.EMS_GET_IDLE_PERIODS_2, List.of()));

        assertNotNull(periods);
        assertTrue(periods.isEmpty(), "a device without periods is complete, not undecodable");
    }

    private static E3DCIdlePeriod parsed(String text) {
        return requireNonNull(E3DCIdlePeriod.parse(text));
    }
}
