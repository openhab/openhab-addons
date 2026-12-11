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
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;

import javax.xml.parsers.DocumentBuilderFactory;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.openhab.binding.mercedesme.internal.Constants;
import org.openhab.binding.mercedesme.internal.utils.UOMObserver;
import org.openhab.binding.mercedesme.internal.utils.Utils;
import org.openhab.core.library.unit.ImperialUnits;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.NodeList;

import com.daimler.mbcarkit.proto.Client.ClientMessage;
import com.daimler.mbcarkit.proto.VehicleCommands.CommandRequest;
import com.daimler.mbcarkit.proto.VehicleCommands.DoorsUnlock;
import com.daimler.mbcarkit.proto.VehicleCommands.TemperatureConfigure;
import com.daimler.mbcarkit.proto.VehicleCommands.TemperatureConfigure.TemperaturePoint;
import com.daimler.mbcarkit.proto.VehicleEvents.AttributeStatus;
import com.daimler.mbcarkit.proto.VehicleEvents.VehicleAttributeStatus;
import com.daimler.mbcarkit.proto.Vehicleapi.VehicleAPIError;
import com.google.protobuf.Descriptors.FieldDescriptor;
import com.google.protobuf.Message;
import com.google.protobuf.Value;

/**
 * {@link UtilsTest} for helper functions
 *
 * @author Bernd Weymann - Initial contribution
 * @author Simon Spielmann - Tests for the command error text and the result channel definitions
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

    private static VehicleAPIError error(String code, String message, VehicleAPIError... subErrors) {
        return VehicleAPIError.newBuilder().setCode(code).setMessage(message).addAllSubErrors(List.of(subErrors))
                .build();
    }

    @Test
    void whenOneErrorThenTextIsCodeColonMessage() {
        assertEquals("E-1: first message", Utils.commandErrorText(List.of(error("E-1", "first message"))));
    }

    @Test
    void whenErrorsHaveSubErrorsThenTextIsDepthFirstJoinedWithSemicolon() {
        List<VehicleAPIError> errors = List.of(
                error("A1", "message a", error("A1-1", "sub a one"), error("A1-2", "sub a two")),
                error("B1", "message b", error("B1-1", "sub b one")));

        assertEquals("A1: message a; A1-1: sub a one; A1-2: sub a two; B1: message b; B1-1: sub b one",
                Utils.commandErrorText(errors));
    }

    @Test
    void whenSubErrorHasSubErrorThenTextContainsAllLevelsFlat() {
        List<VehicleAPIError> errors = List
                .of(error("A1", "message a", error("A1-1", "sub a one", error("A1-1-1", "deep"))));

        assertEquals("A1: message a; A1-1: sub a one; A1-1-1: deep", Utils.commandErrorText(errors));
    }

    @Test
    void whenCodeOrMessageIsEmptyThenOnlyTheOtherPartIsWrittenWithoutSeparator() {
        List<VehicleAPIError> errors = List.of(error("E-1", ""), error("", "only message"), error("", ""));

        assertEquals("E-1; only message", Utils.commandErrorText(errors));
    }

    @Test
    void whenEntryWithoutTextHasSubErrorsThenSubErrorsAreStillWritten() {
        List<VehicleAPIError> errors = List.of(error("", "", error("S-1", "sub")));

        assertEquals("S-1: sub", Utils.commandErrorText(errors));
    }

    @Test
    void whenAllEntriesAreEmptyThenTextIsEmpty() {
        assertEquals("", Utils.commandErrorText(List.of(error("", ""), error("", "", error("", "")))));
        assertEquals("", Utils.commandErrorText(List.of()));
    }

    @Test
    void whenErrorsHaveAttributesThenTextDoesNotContainThem() {
        VehicleAPIError sub = VehicleAPIError.newBuilder().setCode("S-1").setMessage("sub message")
                .putAttributes("id", Value.newBuilder().setStringValue("other-secret").build()).build();
        VehicleAPIError parent = VehicleAPIError.newBuilder().setCode("E-1").setMessage("first message")
                .putAttributes("detail", Value.newBuilder().setStringValue("secret-value").build()).addSubErrors(sub)
                .build();

        String text = Utils.commandErrorText(List.of(parent));

        assertEquals("E-1: first message; S-1: sub message", text);
        assertFalse(text.contains("secret-value"), "attribute value");
        assertFalse(text.contains("other-secret"), "sub-error attribute value");
        assertFalse(text.contains("detail"), "attribute key");
    }

    @Test
    void whenMessageContainsVinThenVinIsMasked() {
        assertEquals("E-1: vehicle *************0713 not reachable",
                Utils.commandErrorText(List.of(error("E-1", "vehicle W1N9N0CB6SJ140713 not reachable"))));
    }

    @Test
    void whenCodeContainsVinThenVinIsMasked() {
        assertEquals("*************0713: m", Utils.commandErrorText(List.of(error("W1N9N0CB6SJ140713", "m"))));
    }

    @Test
    void whenTextHasExactlyMaximumLengthThenShortenKeepsIt() {
        String text = "x".repeat(255);

        assertEquals(text, Utils.shorten(text, 255));
    }

    @Test
    void whenTextIsOneCharacterTooLongThenShortenCutsToFirst252CharactersAndEllipsis() {
        String text = "a".repeat(255) + "b";

        String shortened = Utils.shorten(text, 255);

        assertEquals(255, shortened.length());
        assertEquals("a".repeat(252) + "...", shortened);
    }

    @Test
    void whenTextIsMuchLongerThenShortenResultHasMaximumLength() {
        String shortened = Utils.shorten("x".repeat(5000), 255);

        assertEquals(255, shortened.length());
        assertTrue(shortened.endsWith("..."), "ends with ellipsis");
    }

    @Test
    void whenVinIsCutThenItsStartIsNotVisible() {
        // "E-1: " (5) + 240 characters put the VIN at index 245 to 261, so the cut at 252 lies inside of it
        String text = Utils.commandErrorText(List.of(error("E-1", "word ".repeat(48) + "W1N9N0CB6SJ140713")));
        assertTrue(text.length() > 255, "text needs to be cut");

        String shortened = Utils.shorten(text, 255);

        assertFalse(shortened.contains("W1N9N0CB6SJ14"), "start of the VIN");
        assertEquals(255, shortened.length());
        assertTrue(shortened.endsWith("..."), "ends with ellipsis");
    }

    @Test
    void whenTextIsEmptyOrAtMinimumLimitThenShortenIsStable() {
        assertEquals("", Utils.shorten("", 255));
        assertEquals("abc", Utils.shorten("abc", 3));
        assertEquals("...", Utils.shorten("abcd", 3));
    }

    @Test
    void whenManyErrorsThenTextContainsAllOfThemInOrder() {
        List<VehicleAPIError> errors = new ArrayList<>();
        for (int i = 0; i < 1000; i++) {
            errors.add(error("E-" + i, "m" + i));
        }

        String text = Utils.commandErrorText(errors);

        assertTrue(text.startsWith("E-0: m0; E-1: m1; "), "first entries");
        assertTrue(text.endsWith("; E-999: m999"), "last entry");
        assertEquals(999, text.split("; ", -1).length - 1, "separators");
    }

    @Test
    void whenSubErrorsAreNestedAsDeepAsTheParserAllowsThenAllLevelsAreWritten() {
        // protobuf parsing limits the recursion to 100 levels, about 90 remain below the push message
        VehicleAPIError nested = error("L-90", "deepest");
        for (int level = 89; level >= 0; level--) {
            nested = error("L-" + level, "m", nested);
        }

        String text = Utils.commandErrorText(List.of(nested));

        assertTrue(text.startsWith("L-0: m; L-1: m; "), "outermost first");
        assertTrue(text.endsWith("; L-89: m; L-90: deepest"), "deepest last");
        assertEquals(90, text.split("; ", -1).length - 1, "separators");
    }

    @Test
    void whenSeveralVinsAreInTextThenAllAreMasked() {
        String text = Utils.commandErrorText(
                List.of(error("W1N9N0CB6SJ140713", "from w1n9n0cb6sj140713 to WDD0000000A123456", error("S", "x"))));

        assertEquals("*************0713: from *************0713 to *************3456; S: x", text);
    }

    private static Element elementWithId(NodeList elements, String id) {
        for (int i = 0; i < elements.getLength(); i++) {
            Element candidate = (Element) elements.item(i);
            if (id.equals(candidate.getAttribute("id"))) {
                return candidate;
            }
        }
        throw new AssertionError("No element with id " + id);
    }

    private static Document parse(String path) throws Exception {
        return DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(new File(path));
    }

    @Test
    void whenThingTypeIsReadThenVersionEqualsHighestInstructionSetAndTheSetAddsTheResultChannels() throws Exception {
        Document instructions = parse("src/main/resources/OH-INF/update/instructions.xml");
        NodeList thingTypes = instructions.getElementsByTagName("thing-type");
        assertEquals(3, thingTypes.getLength(), "Thing types in instructions");

        for (int i = 0; i < thingTypes.getLength(); i++) {
            Element thingType = (Element) thingTypes.item(i);
            String type = thingType.getAttribute("uid").substring("mercedesme:".length());
            NodeList sets = thingType.getElementsByTagName("instruction-set");
            Element highestSet = (Element) sets.item(0);
            int highest = Integer.parseInt(highestSet.getAttribute("targetVersion"));
            for (int j = 1; j < sets.getLength(); j++) {
                Element set = (Element) sets.item(j);
                int target = Integer.parseInt(set.getAttribute("targetVersion"));
                if (target > highest) {
                    highest = target;
                    highestSet = set;
                }
            }

            Document thing = parse("src/main/resources/OH-INF/thing/thing-" + type + ".xml");
            NodeList properties = thing.getElementsByTagName("property");
            int thingTypeVersion = -1;
            for (int j = 0; j < properties.getLength(); j++) {
                Element property = (Element) properties.item(j);
                if ("thingTypeVersion".equals(property.getAttribute("name"))) {
                    thingTypeVersion = Integer.parseInt(property.getTextContent().trim());
                }
            }
            assertEquals(highest, thingTypeVersion, type + ": thingTypeVersion equals highest targetVersion");

            List<String> added = new ArrayList<>();
            NodeList changes = highestSet.getChildNodes();
            for (int j = 0; j < changes.getLength(); j++) {
                if (changes.item(j) instanceof Element change) {
                    assertEquals("add-channel", change.getTagName(), type + ": only channels are added");
                    assertEquals("command", change.getAttribute("groupIds"), type + ": group of the channel");
                    added.add(change.getAttribute("id") + "="
                            + change.getElementsByTagName("type").item(0).getTextContent());
                }
            }
            assertEquals(List.of("cmd-result=mercedesme:cmd-result", "cmd-id=mercedesme:cmd-id",
                    "cmd-error=mercedesme:cmd-error"), added, type + ": channels added by the newest set");
        }
    }

    @Test
    void whenResultChannelTypesAreReadThenTheyAreReadOnlyStringsListedAfterTheLastUpdateInTheCommandGroup()
            throws Exception {
        Document types = parse("src/main/resources/OH-INF/thing/command-channel-types.xml");
        NodeList channelTypes = types.getElementsByTagName("channel-type");
        for (String id : List.of("cmd-result", "cmd-id", "cmd-error")) {
            Element channelType = elementWithId(channelTypes, id);
            assertEquals("String", channelType.getElementsByTagName("item-type").item(0).getTextContent(), id);
            assertEquals("true", ((Element) channelType.getElementsByTagName("state").item(0)).getAttribute("readOnly"),
                    id + " read-only");
        }

        Document group = parse("src/main/resources/OH-INF/thing/command-group.xml");
        NodeList channels = group.getElementsByTagName("channel");
        List<String> ids = new ArrayList<>();
        for (int i = 0; i < channels.getLength(); i++) {
            Element channel = (Element) channels.item(i);
            assertEquals(channel.getAttribute("id"), channel.getAttribute("typeId"), "type of the channel");
            ids.add(channel.getAttribute("id"));
        }
        assertEquals(List.of("cmd-name", "cmd-state", "cmd-last-update", "cmd-result", "cmd-id", "cmd-error"), ids);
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
