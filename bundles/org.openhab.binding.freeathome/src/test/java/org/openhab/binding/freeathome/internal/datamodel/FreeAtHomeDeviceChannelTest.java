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
package org.openhab.binding.freeathome.internal.datamodel;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.junit.jupiter.api.Test;
import org.openhab.binding.freeathome.internal.util.FreeAtHomeGeneralException;
import org.openhab.binding.freeathome.internal.valuestateconverter.ValueStateConverter;
import org.openhab.core.library.CoreItemFactory;
import org.openhab.core.library.types.OnOffType;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

/**
 * Tests which datapoints the channels of a device are mapped to.
 *
 * @author Martin Littkovsky - Initial contribution
 */
@NonNullByDefault
public class FreeAtHomeDeviceChannelTest {

    private static final String ECO_MODE_LABEL = "pid-eco-mode-on-off-request";
    private static final String COLOR_TEMPERATURE_LABEL = "pid-color-temperature";
    private static final String SWITCH_LABEL = "pid-switch-on-off";
    private static final String STATUS_INDICATION_LABEL = "pid-status-indication";

    private static final String STATUS_COMFORT = "65";
    private static final String STATUS_ECO = "68";
    private static final String STATUS_COMFORT_HEATING = "33";

    @Test
    public void ecoChannelReadsTheStatusBitWhenTheControllerHasNoEcoIndication() throws FreeAtHomeGeneralException {
        FreeAtHomeDeviceChannel channel = roomTemperatureController("""
                "inputs": { "idp0011": { "pairingID": 58 } },
                "outputs": { "odp0009": { "pairingID": 54 } }
                """);

        FreeAtHomeDatapointGroup eco = onlyGroupLabelled(channel, ECO_MODE_LABEL);
        ValueStateConverter converter = eco.getValueStateConverter();

        assertEquals("odp0009", outputDatapointId(eco));
        assertEquals("idp0011", inputDatapointId(eco));
        assertEquals(OnOffType.ON, converter.convertToState(STATUS_ECO));
        assertEquals(OnOffType.OFF, converter.convertToState(STATUS_COMFORT));
        assertEquals(OnOffType.OFF, converter.convertToState(STATUS_COMFORT_HEATING));
        assertEquals(OnOffType.ON, converter.convertToState(STATUS_ECO + ".0"));
        assertEquals("1", converter.convertToValueString(OnOffType.ON));
        assertEquals("0", converter.convertToValueString(OnOffType.OFF));
    }

    @Test
    public void ecoChannelKeepsTheEcoIndicationWhenTheControllerHasOne() throws FreeAtHomeGeneralException {
        FreeAtHomeDeviceChannel channel = roomTemperatureController("""
                "inputs": { "idp0011": { "pairingID": 58 } },
                "outputs": { "odp0009": { "pairingID": 54 }, "odp0020": { "pairingID": 68 } }
                """);

        FreeAtHomeDatapointGroup eco = onlyGroupLabelled(channel, ECO_MODE_LABEL);

        assertEquals("odp0020", outputDatapointId(eco));
        assertEquals(OnOffType.ON, eco.getValueStateConverter().convertToState("1"));
    }

    @Test
    public void controllerWithoutEcoRequestGetsNoSecondStatusChannel() throws FreeAtHomeGeneralException {
        FreeAtHomeDeviceChannel channel = roomTemperatureController("""
                "inputs": {},
                "outputs": { "odp0009": { "pairingID": 54 } }
                """);

        assertEquals(0, groupsLabelled(channel, ECO_MODE_LABEL).size());
        assertEquals(1, groupsLabelled(channel, STATUS_INDICATION_LABEL).size());
    }

    @Test
    public void virtualControllerKeepsReceivingTheEcoRequest() throws FreeAtHomeGeneralException {
        FreeAtHomeDeviceChannel channel = roomTemperatureController("""
                "inputs": { "idp0011": { "pairingID": 58 } },
                "outputs": { "odp0009": { "pairingID": 54 } }
                """);

        channel.applyChangesForVirtualDevice();
        FreeAtHomeDatapointGroup eco = onlyGroupLabelled(channel, ECO_MODE_LABEL);

        assertEquals("idp0011", outputDatapointId(eco));
        assertNull(eco.getInputDatapoint());
        assertEquals(OnOffType.ON, eco.getValueStateConverter().convertToState("1"));
    }

    @Test
    public void whiteLampCanBeSwitchedDimmedAndSetInColorTemperature() throws FreeAtHomeGeneralException {
        assertLampChannels("odp0003", "idp0007", channel("40", """
                "inputs": { "idp0000": { "pairingID": 1 }, "idp0002": { "pairingID": 17 },
                            "idp0007": { "pairingID": 22 } },
                "outputs": { "odp0000": { "pairingID": 256 }, "odp0001": { "pairingID": 272 },
                             "odp0003": { "pairingID": 280 } }
                """));
    }

    @Test
    public void colorLampCanBeSwitchedDimmedAndSetInColorTemperature() throws FreeAtHomeGeneralException {
        assertLampChannels("odp0005", "idp0009", channel("2E", """
                "inputs": { "idp0000": { "pairingID": 1 }, "idp0002": { "pairingID": 17 },
                            "idp0007": { "pairingID": 21 }, "idp0008": { "pairingID": 23 },
                            "idp0009": { "pairingID": 22 } },
                "outputs": { "odp0000": { "pairingID": 256 }, "odp0001": { "pairingID": 272 },
                             "odp0003": { "pairingID": 279 }, "odp0004": { "pairingID": 283 },
                             "odp0005": { "pairingID": 280 }, "odp0006": { "pairingID": 285 } }
                """));
    }

    private static void assertLampChannels(String colorTemperatureOutput, String colorTemperatureInput,
            FreeAtHomeDeviceChannel lamp) throws FreeAtHomeGeneralException {
        assertEquals(3, lamp.getNumberOfDatapointGroup());
        assertEquals("idp0000", inputDatapointId(onlyGroupLabelled(lamp, "pid-switch-on-off")));
        assertEquals("idp0002", inputDatapointId(onlyGroupLabelled(lamp, "pid-absolute-set-value")));

        FreeAtHomeDatapointGroup colorTemperature = onlyGroupLabelled(lamp, COLOR_TEMPERATURE_LABEL);
        assertEquals(colorTemperatureInput, inputDatapointId(colorTemperature));
        assertEquals(colorTemperatureOutput, outputDatapointId(colorTemperature));
        assertTrue(colorTemperature.isColorTemperature());
        assertEquals(CoreItemFactory.DIMMER, colorTemperature.getOpenHabItemType());
    }

    @Test
    public void dimmerWithoutColorTemperatureGetsNoColorTemperatureChannel() throws FreeAtHomeGeneralException {
        FreeAtHomeDeviceChannel dimmer = channel("12", """
                "inputs": { "idp0000": { "pairingID": 1 }, "idp0002": { "pairingID": 17 } },
                "outputs": { "odp0000": { "pairingID": 256 }, "odp0001": { "pairingID": 272 } }
                """);

        assertEquals(2, dimmer.getNumberOfDatapointGroup());
        assertEquals(0, groupsLabelled(dimmer, COLOR_TEMPERATURE_LABEL).size());
    }

    @Test
    public void switchActuatorRefreshesFromItsOutput() throws FreeAtHomeGeneralException {
        assertEquals("odp0000", refreshDatapointId(onlyGroupLabelled(switchActuator(), SWITCH_LABEL)));
    }

    @Test
    public void virtualSwitchActuatorRefreshesFromItsOutput() throws FreeAtHomeGeneralException {
        FreeAtHomeDeviceChannel channel = switchActuator();

        channel.applyChangesForVirtualDevice();

        assertEquals("odp0000", refreshDatapointId(onlyGroupLabelled(channel, SWITCH_LABEL)));
    }

    @Test
    public void virtualControllerRefreshesTheEcoRequest() throws FreeAtHomeGeneralException {
        FreeAtHomeDeviceChannel channel = roomTemperatureController("""
                "inputs": { "idp0011": { "pairingID": 58 } },
                "outputs": { "odp0009": { "pairingID": 54 } }
                """);

        channel.applyChangesForVirtualDevice();

        assertEquals("idp0011", refreshDatapointId(onlyGroupLabelled(channel, ECO_MODE_LABEL)));
    }

    private static FreeAtHomeDeviceChannel switchActuator() {
        return channel("7", """
                "inputs": { "idp0000": { "pairingID": 1 } }, "outputs": { "odp0000": { "pairingID": 256 } }
                """);
    }

    private static FreeAtHomeDeviceChannel roomTemperatureController(String datapoints) {
        return channel("23", datapoints);
    }

    private static FreeAtHomeDeviceChannel channel(String functionId, String datapoints) {
        JsonObject channels = JsonParser.parseString("""
                { "ch0000": { "functionID": "%s", "displayName": "Channel", %s } }
                """.formatted(functionId, datapoints)).getAsJsonObject();
        FreeAtHomeDeviceChannel channel = new FreeAtHomeDeviceChannel();
        channel.createChannelFromJson("Device", "ch0000", channels, false, false);
        return channel;
    }

    private static List<FreeAtHomeDatapointGroup> groupsLabelled(FreeAtHomeDeviceChannel channel, String label)
            throws FreeAtHomeGeneralException {
        List<FreeAtHomeDatapointGroup> groups = new ArrayList<>();
        for (int i = 0; i < channel.getNumberOfDatapointGroup(); i++) {
            FreeAtHomeDatapointGroup group = channel.getDatapointGroup(i);
            if (label.equals(group.getLabel())) {
                groups.add(group);
            }
        }
        return groups;
    }

    private static FreeAtHomeDatapointGroup onlyGroupLabelled(FreeAtHomeDeviceChannel channel, String label)
            throws FreeAtHomeGeneralException {
        List<FreeAtHomeDatapointGroup> groups = groupsLabelled(channel, label);
        assertEquals(1, groups.size());
        return groups.get(0);
    }

    private static String refreshDatapointId(FreeAtHomeDatapointGroup group) {
        return datapointId(group.getRefreshDatapoint());
    }

    private static String outputDatapointId(FreeAtHomeDatapointGroup group) {
        return datapointId(group.getOutputDatapoint());
    }

    private static String inputDatapointId(FreeAtHomeDatapointGroup group) {
        return datapointId(group.getInputDatapoint());
    }

    private static String datapointId(@Nullable FreeAtHomeDatapoint datapoint) {
        return Objects.requireNonNull(datapoint).getDatapointId();
    }
}
