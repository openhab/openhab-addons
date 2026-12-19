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
package org.openhab.binding.lutron.internal.radiora;

import static org.junit.jupiter.api.Assertions.*;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.openhab.binding.lutron.internal.radiora.protocol.LEDMapFeedback;
import org.openhab.binding.lutron.internal.radiora.protocol.LocalZoneChangeFeedback;
import org.openhab.binding.lutron.internal.radiora.protocol.RadioRAFeedback;
import org.openhab.binding.lutron.internal.radiora.protocol.ZoneMapFeedback;

/**
 * Tests for {@link RS232MessageParser} and the RadioRA feedback messages it produces.
 *
 * @author Peter J Wojciechowski - Initial contribution
 */
@NonNullByDefault
public class RS232MessageParserTest {
    private final RS232MessageParser parser = new RS232MessageParser();

    private <T extends RadioRAFeedback> T parse(String message, Class<T> type) {
        RadioRAFeedback feedback = parser.parse(message);
        assertNotNull(feedback, message);
        assertInstanceOf(type, feedback);
        return type.cast(feedback);
    }

    @Test
    public void ledMap() {
        LEDMapFeedback feedback = parse("LMP,100000000000001", LEDMapFeedback.class);
        assertEquals("100000000000001", feedback.getBitmap());
        assertEquals('1', feedback.getZoneValue(1));
        assertEquals('0', feedback.getZoneValue(2));
        assertEquals('1', feedback.getZoneValue(15));
    }

    @Test
    public void ledMapOutsideTheBitmapIsOff() {
        LEDMapFeedback feedback = parse("LMP,110000000000000", LEDMapFeedback.class);
        assertEquals('0', feedback.getZoneValue(0));
        assertEquals('0', feedback.getZoneValue(16));
        assertEquals('0', feedback.getZoneValue(-1));
    }

    @Test
    public void localZoneChange() {
        LocalZoneChangeFeedback feedback = parse("LZC,04,CHG", LocalZoneChangeFeedback.class);
        assertEquals(4, feedback.getZoneNumber());
        assertEquals(LocalZoneChangeFeedback.State.CHG, feedback.getState());
        assertEquals(0, feedback.getSystem());
    }

    @Test
    public void localZoneChangeIsLenientAboutCaseAndSpacing() {
        LocalZoneChangeFeedback feedback = parse("LZC, 12 , on ,s2", LocalZoneChangeFeedback.class);
        assertEquals(12, feedback.getZoneNumber());
        assertEquals(LocalZoneChangeFeedback.State.ON, feedback.getState());
        assertEquals(2, feedback.getSystem());
    }

    @Test
    public void localZoneChangeWithAnUnknownSystemIsIgnored() {
        assertEquals(1, parse("LZC,1,OFF,S1", LocalZoneChangeFeedback.class).getSystem());
        // Treating a damaged S2 suffix as no system would apply the change to system 1
        assertNull(parser.parse("LZC,1,OFF,S3"));
        assertNull(parser.parse("LZC,04,ON,S?"));
    }

    @Test
    public void zoneMap() {
        ZoneMapFeedback feedback = parse("ZMP,010X0000000000000000000000000001,S1", ZoneMapFeedback.class);
        assertEquals('0', feedback.getZoneValue(1));
        assertEquals('1', feedback.getZoneValue(2));
        assertEquals('X', feedback.getZoneValue(4));
        assertEquals('1', feedback.getZoneValue(32));
        assertEquals(1, feedback.getSystem());
    }

    @Test
    public void zoneMapOutsideTheMapIsUnknown() {
        ZoneMapFeedback feedback = parse("ZMP,01000000000000000000000000000000", ZoneMapFeedback.class);
        assertEquals('X', feedback.getZoneValue(0));
        assertEquals('X', feedback.getZoneValue(33));
        assertEquals(0, feedback.getSystem());
        assertNull(parser.parse("ZMP,01000000000000000000000000000000,S9"));
    }

    @ParameterizedTest
    @ValueSource(strings = { "LMP,1", "LMP,10001000000000", "LMP,1000100000000000", "LMP,10001000000000X", "ZMP,0100",
            "ZMP,0100000010000000000000000000XX", "ZMP,010000001000000000000000000000XXX",
            "ZMP,01000000100000000000000000000Y0X", "LZC,0,ON", "LZC,33,ON" })
    public void mapsAndZonesOutsideTheProtocolFormatAreIgnored(String message) {
        // The LED map is 15 digits of 0 or 1, the zone map 32 characters of 0, 1 or X, and zones are 1 to 32
        assertNull(parser.parse(message));
    }

    @ParameterizedTest
    @ValueSource(strings = { "LZC", "LZC,4", "LZC,abc,ON", "LZC,,ON", "LZC,4,DIM", "LZC,99999999999,ON", "LMP", "ZMP",
            "LZC,4,ON,S1,extra,," })
    public void malformedFeedbackIsIgnored(String message) {
        assertNull(assertDoesNotThrow(() -> parser.parse(message)));
    }

    @ParameterizedTest
    @ValueSource(strings = { "LZC,04,ON,", "LZC,04,ON,  ", "LZC,04,ON,S2,", "LZC,04,ON,S2,S1",
            "ZMP,01000000000000000000000000000000,", "ZMP,01000000000000000000000000000000, ",
            "ZMP,01000000000000000000000000000000,S1,", "LMP,100010000000000,", "LMP,100010000000000,S1" })
    public void blankOrExtraFieldsAreIgnored(String message) {
        // A suffix damaged down to nothing would otherwise match system 1, and the LED map has no suffix at all
        assertNull(parser.parse(message));
    }

    @Test
    public void malformedFeedbackGivesNoFeedback() {
        assertNull(parser.parse("LZC,abc,ON"));
        assertNull(parser.parse("LZC,4,DIM"));
        assertNull(parser.parse("LMP"));
    }

    @ParameterizedTest
    @ValueSource(strings = { "!", "", ",,,", "XYZ,1,2", "lzc,1,ON", "OK", "ZMPI" })
    public void unknownOrIgnoredMessagesGiveNoFeedback(String message) {
        assertNull(parser.parse(message));
    }
}
