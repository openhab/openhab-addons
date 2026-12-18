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
package org.openhab.binding.mercedesme;

import static org.junit.jupiter.api.Assertions.*;

import java.io.File;
import java.util.List;
import java.util.stream.Stream;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.openhab.binding.mercedesme.internal.Constants;
import org.openhab.binding.mercedesme.internal.utils.UOMObserver;
import org.openhab.binding.mercedesme.internal.utils.Utils;
import org.openhab.core.library.unit.ImperialUnits;

import com.daimler.mbcarkit.proto.Client.ClientMessage;
import com.daimler.mbcarkit.proto.VehicleCommands.CommandRequest;
import com.daimler.mbcarkit.proto.VehicleCommands.DoorsUnlock;
import com.daimler.mbcarkit.proto.VehicleCommands.TemperatureConfigure;
import com.daimler.mbcarkit.proto.VehicleCommands.TemperatureConfigure.TemperaturePoint;
import com.daimler.mbcarkit.proto.VehicleEvents.AttributeStatus;
import com.daimler.mbcarkit.proto.VehicleEvents.VehicleAttributeStatus;
import com.google.protobuf.Descriptors.FieldDescriptor;
import com.google.protobuf.Message;

/**
 * {@link UtilsTest} for helper functions
 *
 * @author Bernd Weymann - Initial contribution
 */
@NonNullByDefault
class UtilsTest {

    @Test
    void testRound() {
        int socValue = 66;
        double batteryCapacity = 66.5;
        float chargedValue = Math.round(socValue * 1000 * (float) batteryCapacity / 1000) / (float) 100;
        assertEquals(43.89, chargedValue, 0.01);
        float unchargedValue = Math.round((100 - socValue) * 1000 * (float) batteryCapacity / 1000) / (float) 100;
        assertEquals(22.61, unchargedValue, 0.01);
        assertEquals(batteryCapacity, chargedValue + unchargedValue, 0.01);
    }

    @Test
    public void testDuration() {
        assertEquals("-1", Utils.getDurationString(-1), "negative");
        assertEquals("59m", Utils.getDurationString(59), "only minutes");
        assertEquals("2h 32m", Utils.getDurationString(2 * 60 + 32), "below one day");
        assertEquals("1d 0h 0m", Utils.getDurationString(24 * 60), "exact one day");
        assertEquals("1d 0h 14m", Utils.getDurationString(24 * 60 + 14), " one day no hour");
        assertEquals("11d 2h 40m", Utils.getDurationString(16000), "> eleven days");
    }

    @Test
    public void testPattern() {
        UOMObserver obersver = new UOMObserver(UOMObserver.LENGTH_KM_UNIT);
        assertEquals("%.0f km", obersver.getPattern(Constants.GROUP_RANGE, ""), "Range km as int");
        assertEquals("%.1f km", obersver.getPattern(Constants.GROUP_TRIP, ""), "Trip km with one decimal");
        assertEquals(Constants.KILOMETRE_UNIT, obersver.getUnit(), "Unit km");

        obersver = new UOMObserver(UOMObserver.LENGTH_MILES_UNIT);
        assertEquals("%.0f mi", obersver.getPattern(Constants.GROUP_RANGE, ""), "Range mi as int");
        assertEquals("%.1f mi", obersver.getPattern(Constants.GROUP_TRIP, ""), "Trip mi with one decimal");
        assertEquals(ImperialUnits.MILE, obersver.getUnit(), "Unit mi");
    }

    @Test
    public void testMaskVin() {
        assertEquals("*************0713", Utils.maskVin("W1N9N0CB6SJ140713"), "17 character VIN");
        assertEquals("1234", Utils.maskVin("1234"), "exactly the visible characters");
        assertEquals("123", Utils.maskVin("123"), "shorter than the visible characters");
        assertEquals("", Utils.maskVin(""), "empty VIN");
    }

    @Test
    public void testMaskVinsIn() {
        assertEquals("/v1/vehicle/*************0713/capabilities",
                Utils.maskVinsIn("/v1/vehicle/W1N9N0CB6SJ140713/capabilities"), "VIN inside a request path");
        assertEquals("prefix *************0713 suffix", Utils.maskVinsIn("prefix W1N9N0CB6SJ140713 suffix"),
                "VIN inside a text");
        assertEquals("*************0713", Utils.maskVinsIn("w1n9n0cb6sj140713"), "lower case VIN");
        assertEquals("no vin inside", Utils.maskVinsIn("no vin inside"), "text without VIN");
        assertEquals("W1N9N0CB6SJ14071", Utils.maskVinsIn("W1N9N0CB6SJ14071"), "16 characters only");
    }

    @Test
    public void testHVACZoneValues() {
        assertEquals(1, Utils.getZoneNumber("frontLeft"), "Front Left");
        assertEquals(2, Utils.getZoneNumber("frontRight"), "Front Right");
        assertEquals(3, Utils.getZoneNumber("frontCenter"), "Front Center");
        assertEquals(4, Utils.getZoneNumber("rearLeft"), "Rear Left");
        assertEquals(6, Utils.getZoneNumber("rearCenter"), "Rear Center");
        assertEquals(0, Utils.getZoneNumber("unknown"), "Unknown");
    }

    @Test
    public void testChargeProgramValues() {
        assertEquals(0, Utils.getChargeProgramNumber("DEFAULT_CHARGE_PROGRAM"), "Default");
        assertEquals(2, Utils.getChargeProgramNumber("HOME_CHARGE_PROGRAM"), "Home");
        assertEquals(3, Utils.getChargeProgramNumber("WORK_CHARGE_PROGRAM"), "Work");
        assertEquals(-1, Utils.getChargeProgramNumber("UNKNOWN"), "Unknown");
    }

    @Test
    public void testIsNilForNilValueFlag() {
        // Arrange
        VehicleAttributeStatus nilFlagged = VehicleAttributeStatus.newBuilder().setNilValue(true).build();

        // Act & Assert
        assertTrue(Utils.isNil(nilFlagged), "nil_value = true must be reported as nil");
    }

    @Test
    public void testIsNilForNonValidStatusWithDefaultValue() {
        // Arrange - no value set: int_value stays at the protobuf default 0 and must not read as a real 0
        VehicleAttributeStatus notReceived = VehicleAttributeStatus.newBuilder()
                .setStatus(AttributeStatus.VALUE_NOT_RECEIVED_VALUE).setIntValue(0).build();
        VehicleAttributeStatus invalid = VehicleAttributeStatus.newBuilder()
                .setStatus(AttributeStatus.VALUE_INVALID_VALUE).setIntValue(0).build();
        VehicleAttributeStatus notAvailable = VehicleAttributeStatus.newBuilder()
                .setStatus(AttributeStatus.VALUE_NOT_AVAILABLE_VALUE).setIntValue(0).build();

        // Act & Assert
        assertTrue(Utils.isNil(notReceived), "status = VALUE_NOT_RECEIVED must be reported as nil");
        assertTrue(Utils.isNil(invalid), "status = VALUE_INVALID must be reported as nil");
        assertTrue(Utils.isNil(notAvailable), "status = VALUE_NOT_AVAILABLE must be reported as nil");
    }

    @Test
    public void testIsNilForValidStatus() {
        // Arrange
        VehicleAttributeStatus valid = VehicleAttributeStatus.newBuilder().setStatus(AttributeStatus.VALUE_VALID_VALUE)
                .setIntValue(74).build();

        // Act & Assert
        assertFalse(Utils.isNil(valid), "status = VALUE_VALID with a populated value must not be reported as nil");
    }

    @Test
    public void testChannelNameLength() {
        File configDir = new File("src/main/resources/OH-INF/thing");
        File[] configFiles = configDir.listFiles();
        // ensure channel name <= 20
        assertNotNull(configFiles, "Config files should not be null");
        for (int i = 0; i < configFiles.length; i++) {
            if (configFiles[i].getName().endsWith("group.xml")) {
                String content = FileReader.readFileInString(configFiles[i].toString());
                String[] splits = content.split("<channel id=");
                for (int j = 1; j < splits.length; j++) {
                    String[] furtherSplit = splits[j].split("\"");
                    assertTrue(furtherSplit[1].length() <= 20);
                }
            }
        }
    }

    @Test
    public void testChannelLabelLength() {
        File configDir = new File("src/main/resources/OH-INF/thing");
        File[] configFiles = configDir.listFiles();
        // ensure channel labels <= 25
        assertNotNull(configFiles, "Config files should not be null");
        for (int i = 0; i < configFiles.length; i++) {
            if (configFiles[i].getName().endsWith("channel-types.xml")) {
                String content = FileReader.readFileInString(configFiles[i].toString());
                String[] splits = content.split("<label>");
                for (int j = 1; j < splits.length; j++) {
                    String[] furtherSplit = splits[j].split("</label>");
                    assertTrue(furtherSplit[0].length() <= 25, "Length violation " + furtherSplit[0]);
                }
            }
        }
    }

    private static final String PIN = "1234";
    private static final String TEST_VIN = "W1N0000000PNTEST5";

    private static ClientMessage commandMessage(CommandRequest.Builder command) {
        return ClientMessage.newBuilder().setCommandRequest(command.setVin(TEST_VIN).setRequestId("req-1")).build();
    }

    @Test
    void whenCommandCarriesThePinThenTheLogTextMasksItAndKeepsTheRest() {
        ClientMessage message = commandMessage(
                CommandRequest.newBuilder().setDoorsUnlock(DoorsUnlock.newBuilder().setPin(PIN)));

        String text = Utils.loggableText(message);

        assertFalse(text.contains(PIN), text);
        assertTrue(text.contains("****"), text);
        assertTrue(text.contains("doors_unlock"), text);
        assertTrue(text.contains("req-1"), text);
        assertFalse(text.contains(TEST_VIN), text);
    }

    @Test
    void whenMessageHasNoPinThenTheLogTextIsUnchanged() {
        TemperatureConfigure.Builder points = TemperatureConfigure.newBuilder()
                .addTemperaturePoints(TemperaturePoint.newBuilder().setZoneValue(1).setTemperatureInCelsius(22))
                .addTemperaturePoints(TemperaturePoint.newBuilder().setZoneValue(2).setTemperatureInCelsius(21));
        ClientMessage message = commandMessage(CommandRequest.newBuilder().setTemperatureConfigure(points));

        String text = Utils.loggableText(message);

        assertEquals(Utils.maskVinsIn(message.getAllFields().toString()), text);
    }

    /** Every command of the protocol whose message has a PIN field, read from the schema. */
    static Stream<String> commandsWithPin() {
        return CommandRequest.getDescriptor().getFields().stream()
                .filter(field -> field.getJavaType() == FieldDescriptor.JavaType.MESSAGE
                        && field.getMessageType().findFieldByName("pin") != null)
                .map(FieldDescriptor::getName);
    }

    @Test
    void whenTheSchemaIsReadThenTheKnownCommandsWithAPinAreFound() {
        List<String> commands = commandsWithPin().toList();

        assertTrue(commands.containsAll(List.of("doors_unlock", "engine_start", "windows_open", "windows_ventilate",
                "sunroof_open", "sunroof_lift")), commands.toString());
    }

    @ParameterizedTest
    @MethodSource("commandsWithPin")
    void whenAnyCommandWithAPinIsLoggedThenThePinIsMasked(String commandField) {
        FieldDescriptor command = CommandRequest.getDescriptor().findFieldByName(commandField);
        CommandRequest.Builder request = CommandRequest.newBuilder();
        Message.Builder commandMessage = request.newBuilderForField(command);
        commandMessage.setField(commandMessage.getDescriptorForType().findFieldByName("pin"), PIN);
        request.setField(command, commandMessage.build());

        String text = Utils.loggableText(commandMessage(request));

        assertFalse(text.contains(PIN), text);
        assertTrue(text.contains(commandField), text);
    }
}
