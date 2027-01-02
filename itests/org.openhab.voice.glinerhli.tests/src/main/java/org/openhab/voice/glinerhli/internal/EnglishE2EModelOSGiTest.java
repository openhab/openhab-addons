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
package org.openhab.voice.glinerhli.internal;

import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.openhab.core.library.types.HSBType;
import org.openhab.core.library.types.IncreaseDecreaseType;
import org.openhab.core.library.types.NextPreviousType;
import org.openhab.core.library.types.OnOffType;
import org.openhab.core.library.types.PercentType;
import org.openhab.core.library.types.PlayPauseType;
import org.openhab.core.library.types.QuantityType;
import org.openhab.core.library.types.StopMoveType;
import org.openhab.core.library.types.StringType;
import org.openhab.core.library.types.UpDownType;

/**
 * Real-model end-to-end evaluation of English utterances against the {@code demo.openhab.org} item snapshot.
 *
 * @author Florian Hotze - Initial contribution
 */
@NonNullByDefault
public class EnglishE2EModelOSGiTest extends AbstractE2EModelOSGiTest {

    @Override
    protected String readinessQuery() {
        return "What is the humidity?";
    }

    @Override
    protected Locale locale() {
        return Locale.ENGLISH;
    }

    @Override
    protected Map<String, String> itemSynonyms() {
        return Map.of("Office_DeskLight", "Reading Lamp", //
                "gLivingRoom", "Lounge", //
                "gLivingRoom_Receiver", "Stereo");
    }

    @Override
    protected List<CommandCase> commandCases() {
        return List.of( //
                // Lights
                command("Turn on the garage light", "Garage_Light", OnOffType.ON), //
                // Items that differ by a single digit or letter
                command("Turn on socket 2", "LivingRoom_Socket2", OnOffType.ON), //
                commandIn("gKitchen", "Turn on socket 2", "LivingRoom_Socket2", OnOffType.ON), //
                command("Turn off socket A", "Office_SocketA", OnOffType.OFF), //
                commandIn("gGarage", "Turn on socket A", "Office_SocketA", OnOffType.ON), //
                command("Turn off the ground floor corridor light", "GroundFloor_Corridor_Light", OnOffType.OFF), //
                command("Turn on the office desk light", "Office_DeskLight", OnOffType.ON), //
                command("Switch off the kitchen shelf light", "Kitchen_ShelfLight", OnOffType.OFF), //
                command("Turn on the toilet mirror light", "Toilet_MirrorLight", OnOffType.ON), //
                command("Turn on the laundry room light", "LaundryRoom_Light", OnOffType.ON), //
                command("Turn off the cellar light", "Cellar_Light", OnOffType.OFF), //
                command("Turn on the basement corridor light", "Basement_Corridor_Light", OnOffType.ON), //
                command("Turn off the living room floor lamp", "LivingRoom_FloorLamp", OnOffType.OFF), //
                command("Switch on the lamp in the living room", "LivingRoom_FloorLamp", OnOffType.ON), //
                command("Turn off all lights", "gLights", OnOffType.OFF), //
                command("Turn on the utility room light", "UtilityRoom_Light", OnOffType.ON), //
                command("Switch on the second floor corridor light", "SecondFloor_Corridor_Light", OnOffType.ON), //
                command("Turn off the first floor corridor light", "FirstFloor_Corridor_Light", OnOffType.OFF), //
                command("Turn on the toilet ceiling light", "Toilet_CeilingLight", OnOffType.ON), //
                command("Switch off the office desk light", "Office_DeskLight", OnOffType.OFF), //
                command("Turn on the kitchen shelf light", "Kitchen_ShelfLight", OnOffType.ON), //
                command("Turn on the bathroom light", "Bathroom_Light", OnOffType.ON), //
                command("Turn off the master bedroom light", "Bedroom_Light", OnOffType.OFF), //
                command("Turn the master bedroom light back off", "Bedroom_Light", OnOffType.OFF), //
                command("Switch on the kitchen ceiling light", "Kitchen_CeilingLight", OnOffType.ON), //
                command("Turn off the living room ceiling light", "LivingRoom_CeilingLight", OnOffType.OFF), //
                command("Turn on the guestroom light", "Guestroom_Light", OnOffType.ON), //
                command("Turn off the light in the garage", "Garage_Light", OnOffType.OFF), //
                command("Switch on the light in the laundry room", "LaundryRoom_Light", OnOffType.ON), //
                command("Turn on all lights", "gLights", OnOffType.ON), //
                // Brightness and colors
                command("Dim the master bedroom light to 40%", "Bedroom_Light", new PercentType(40)), //
                command("Dim the living room floor lamp to 60%", "LivingRoom_FloorLamp", new PercentType(60)), //
                command("Set the office ceiling light to 70%", "Office_CeilingLight", new PercentType(70)), //
                command("Dim the bathroom light to 20 percent", "Bathroom_Light", new PercentType(20)), //
                command("Increase the guestroom light", "Guestroom_Light", IncreaseDecreaseType.INCREASE), //
                command("Brighten the kitchen ceiling light", "Kitchen_CeilingLight", IncreaseDecreaseType.INCREASE), //
                command("Make it brighter in the kitchen", "Kitchen_CeilingLight", IncreaseDecreaseType.INCREASE), //
                command("Set the living room floor lamp to blue", "LivingRoom_FloorLamp", HSBType.BLUE), //
                command("Set Oliver's light stripe to green", "Child1_LightStripe", HSBType.GREEN), //
                command("Dim the kitchen ceiling light to 30%", "Kitchen_CeilingLight", new PercentType(30)), //
                command("Set the guestroom light to 80%", "Guestroom_Light", new PercentType(80)), //
                command("Dim the toilet ceiling light to 10%", "Toilet_CeilingLight", new PercentType(10)), //
                command("Set the living room ceiling light to 100%", "LivingRoom_CeilingLight", new PercentType(100)), //
                command("Decrease the bathroom light", "Bathroom_Light", IncreaseDecreaseType.DECREASE), //
                command("Make the office ceiling light darker", "Office_CeilingLight", IncreaseDecreaseType.DECREASE), //
                command("Brighten the master bedroom light", "Bedroom_Light", IncreaseDecreaseType.INCREASE), //
                command("Set the living room floor lamp to red", "LivingRoom_FloorLamp", HSBType.RED), //
                command("Set Amelia's light stripe to blue", "Child2_LightStripe", HSBType.BLUE), //
                // Shutters
                command("Close the living room shutter", "LivingRoom_Shutter", UpDownType.DOWN), //
                command("Stop the living room shutter", "LivingRoom_Shutter", StopMoveType.STOP), //
                command("Open the office shutter", "Office_Shutter", UpDownType.UP), //
                command("Open the guestroom shutter", "Guestroom_Shutter", UpDownType.UP), //
                command("Close the bathroom shutter", "Bathroom_Shutter", UpDownType.DOWN), //
                command("Set the kitchen shutter to 50%", "Kitchen_Shutter", new PercentType(50)), //
                command("Lower the blinds in the office", "Office_Shutter", UpDownType.DOWN), //
                command("Close all shutters", "gShutters", UpDownType.DOWN), //
                command("Open all shutters", "gShutters", UpDownType.UP), //
                command("Open the master bedroom shutter", "Bedroom_Shutter", UpDownType.UP), //
                command("Close the kitchen shutter", "Kitchen_Shutter", UpDownType.DOWN), //
                command("Open the living room shutter", "LivingRoom_Shutter", UpDownType.UP), //
                command("Close the guestroom shutter", "Guestroom_Shutter", UpDownType.DOWN), //
                command("Stop the office shutter", "Office_Shutter", StopMoveType.STOP), //
                command("Set the bathroom shutter to 30%", "Bathroom_Shutter", new PercentType(30)), //
                command("Raise the blinds in the kitchen", "Kitchen_Shutter", UpDownType.UP), //
                command("Set the living room shutter to 75%", "LivingRoom_Shutter", new PercentType(75)), //
                // Climate
                command("Set living room temperature setpoint to 22 °C", "LivingRoom_HVAC_TemperatureSet",
                        QuantityType.valueOf("22 °C")), //
                command("Set the guestroom temperature to minus 5 degrees", "Guestroom_HVAC_TemperatureSet",
                        QuantityType.valueOf("-5 °C")), //
                command("Set the guestroom temperature to 19 degrees", "Guestroom_HVAC_TemperatureSet",
                        QuantityType.valueOf("19 °C")), //
                command("Increase the office temperature setpoint", "Office_HVAC_TemperatureSet",
                        QuantityType.valueOf("22 °C")), //
                command("Make it warmer in the bedroom", "Bedroom_HVAC_TemperatureSet",
                        QuantityType.valueOf("21.5 °C")), //
                command("Turn on the heating in the ground floor corridor", "GroundFloor_Corridor_HVAC_Heating",
                        OnOffType.ON), //
                command("Turn off the heating in the bathroom", "Bathroom_HVAC_Heating", OnOffType.OFF), //
                command("Turn on the heater in the bathroom", "Bathroom_HVAC_Heating", OnOffType.ON), //
                command("Turn on the office AC", "Office_HVAC_AC", OnOffType.ON), //
                command("Turn off the master bedroom AC", "Bedroom_HVAC_AC", OnOffType.OFF), //
                command("Turn on the air conditioning in the guestroom", "Guestroom_HVAC_AC", OnOffType.ON), //
                command("Turn off all air conditioners", "gAC", OnOffType.OFF), //
                command("Set the kitchen temperature setpoint to 21 °C", "Kitchen_HVAC_TemperatureSet",
                        QuantityType.valueOf("21 °C")), //
                command("Set the bathroom temperature to 23 degrees", "Bathroom_HVAC_TemperatureSet",
                        QuantityType.valueOf("23 °C")), //
                command("Set the toilet temperature to 18 degrees", "Toilet_HVAC_TemperatureSet",
                        QuantityType.valueOf("18 °C")), //
                command("Decrease the living room temperature setpoint", "LivingRoom_HVAC_TemperatureSet",
                        QuantityType.valueOf("20 °C")), //
                command("Make it cooler in the cellar", "Cellar_HVAC_TemperatureSet", QuantityType.valueOf("19.5 °C")), //
                command("Turn on the heating in the office", "Office_HVAC_Heating", OnOffType.ON), //
                command("Turn off the heating in the living room", "LivingRoom_HVAC_Heating", OnOffType.OFF), //
                command("Turn on the heating in the kitchen", "Kitchen_HVAC_Heating", OnOffType.ON), //
                command("Turn on the living room AC", "LivingRoom_HVAC_AC", OnOffType.ON), //
                command("Turn off the air conditioning in the office", "Office_HVAC_AC", OnOffType.OFF), //
                command("Turn on all air conditioners", "gAC", OnOffType.ON), //
                // Media
                command("Pause the kitchen speaker", "Kitchen_Speaker_Playback", PlayPauseType.PAUSE), //
                command("Play the kitchen speaker", "Kitchen_Speaker_Playback", PlayPauseType.PLAY), //
                command("Pause the music in the kitchen", "Kitchen_Speaker_Playback", PlayPauseType.PAUSE), //
                command("Next song on the living room receiver", "LivingRoom_Receiver_Playback", NextPreviousType.NEXT), //
                command("Previous song on the office speaker", "Office_Speaker_Playback", NextPreviousType.PREVIOUS), //
                command("Skip this song on the kitchen speaker", "Kitchen_Speaker_Playback", NextPreviousType.NEXT), //
                command("Set kitchen speaker volume to 35%", "Kitchen_Speaker_Volume", QuantityType.valueOf("35 %")), //
                command("Set the living room receiver volume to 40%", "LivingRoom_Receiver_Volume",
                        QuantityType.valueOf("40 %")), //
                command("Turn up the volume in the kitchen", "Kitchen_Speaker_Volume", QuantityType.valueOf("26 %")), //
                command("Turn up the office speaker volume", "Office_Speaker_Volume", QuantityType.valueOf("26 %")), //
                command("Toggle the office speaker power", "Office_Speaker_Power", OnOffType.OFF), //
                command("Turn off the living room receiver", "LivingRoom_Receiver_Power", OnOffType.OFF), //
                command("Set the living room receiver input to TV", "LivingRoom_Receiver_Input", new StringType("TV")), //
                command("Set the office speaker input to Radio", "Office_Speaker_Input", new StringType("FM")), //
                command("Set the kitchen speaker input to Media Server", "Kitchen_Speaker_Input",
                        new StringType("Server")), //
                command("Pause the office speaker", "Office_Speaker_Playback", PlayPauseType.PAUSE), //
                command("Play the living room receiver", "LivingRoom_Receiver_Playback", PlayPauseType.PLAY), //
                command("Resume the music in the office", "Office_Speaker_Playback", PlayPauseType.PLAY), //
                command("Play music in the kitchen", "Kitchen_Speaker_Playback", PlayPauseType.PLAY), //
                command("Play some music in the kitchen", "Kitchen_Speaker_Playback", PlayPauseType.PLAY), //
                commandIn("gOffice", "Play some music", "Office_Speaker_Playback", PlayPauseType.PLAY), //
                command("Play us some music in the kitchen", "Kitchen_Speaker_Playback", PlayPauseType.PLAY), //
                command("Play the music in the office again", "Office_Speaker_Playback", PlayPauseType.PLAY), //
                command("Continue the music in the kitchen", "Kitchen_Speaker_Playback", PlayPauseType.PLAY), //
                command("Unpause the music in the office", "Office_Speaker_Playback", PlayPauseType.PLAY), //
                command("Play Top Hits in the kitchen", "Kitchen_Speaker_Favorite", new StringType("fav1")), //
                command("Play Morning Jazz on the kitchen speaker", "Kitchen_Speaker_Favorite", new StringType("fav2")), //
                command("Play BBC Radio Four in the office", "Office_Speaker_Favorite", new StringType("fav3")), //
                commandIn("gOffice", "Play Top Hits", "Office_Speaker_Favorite", new StringType("fav1")), //
                commandIn("gKitchen", "Play Top Hits in this room", "Kitchen_Speaker_Favorite", new StringType("fav1")), //
                command("Play the radio in the kitchen", "Kitchen_Speaker_Input", new StringType("FM")), //
                command("Next song in the kitchen", "Kitchen_Speaker_Playback", NextPreviousType.NEXT), //
                command("Previous song on the living room receiver", "LivingRoom_Receiver_Playback",
                        NextPreviousType.PREVIOUS), //
                command("Set the office speaker volume to 50%", "Office_Speaker_Volume", QuantityType.valueOf("50 %")), //
                command("Set the office speaker volume to 50", "Office_Speaker_Volume", QuantityType.valueOf("50 %")), //
                command("Turn down the volume in the living room", "LivingRoom_Receiver_Volume",
                        QuantityType.valueOf("24 %")), //
                command("I want to increase the kitchen speaker volume by 10", "Kitchen_Speaker_Volume",
                        QuantityType.valueOf("35 %")), //
                command("I'd like to increase the bedroom temperature by 2 degrees", "Bedroom_HVAC_TemperatureSet",
                        QuantityType.valueOf("22.5 °C"), "Set Master Bedroom HVAC Temperature Setpoint to 22.5 °C."), //
                command("Reduce the volume on the kitchen speaker", "Kitchen_Speaker_Volume",
                        QuantityType.valueOf("24 %")), //
                command("Turn the volume up on the kitchen speaker", "Kitchen_Speaker_Volume",
                        QuantityType.valueOf("26 %")), //
                command("Turn on the kitchen speaker", "Kitchen_Speaker_Power", OnOffType.ON), //
                command("Turn off the office speaker", "Office_Speaker_Power", OnOffType.OFF), //
                command("Set the kitchen speaker input to Radio", "Kitchen_Speaker_Input", new StringType("FM")), //
                command("Set the living room receiver input to Media Server", "LivingRoom_Receiver_Input",
                        new StringType("Server")), //
                // Switching a lock
                command("Turn on the garage door lock", "Garage_BackDoor_Lock", OnOffType.ON), //
                command("Turn off the garage door lock", "Garage_BackDoor_Lock", OnOffType.OFF), //
                command("Turn on the front door lock", "GroundFloor_Corridor_FrontDoor_Lock", OnOffType.ON), //
                // Locking and unlocking
                command("Lock the front door", "GroundFloor_Corridor_FrontDoor_Lock", OnOffType.ON), //
                command("Lock front door", "GroundFloor_Corridor_FrontDoor_Lock", OnOffType.ON), //
                command("Can you lock garage back door?", "Garage_BackDoor_Lock", OnOffType.ON), //
                command("Unlock the front door", "GroundFloor_Corridor_FrontDoor_Lock", OnOffType.OFF), //
                command("Can you unlock the front door please?", "GroundFloor_Corridor_FrontDoor_Lock", OnOffType.OFF), //
                command("Lock the garage back door", "Garage_BackDoor_Lock", OnOffType.ON), //
                command("Unlock the garage back door", "Garage_BackDoor_Lock", OnOffType.OFF), //
                command("Unlock the garage back door.", "Garage_BackDoor_Lock", OnOffType.OFF), //
                command("Unlock the back door", "Garage_BackDoor_Lock", OnOffType.OFF), //
                command("Lock the garage door", "Garage_BackDoor_Lock", OnOffType.ON), //
                command("Unlock the garage door", "Garage_BackDoor_Lock", OnOffType.OFF), //
                command("Unlock the garage door lock", "Garage_BackDoor_Lock", OnOffType.OFF), //
                command("Unlock the door in the garage", "Garage_BackDoor_Lock", OnOffType.OFF), //
                command("Unlock all doors", Set.of("Garage_BackDoor_Lock", "GroundFloor_Corridor_FrontDoor_Lock"),
                        OnOffType.OFF), //
                command("Lock all doors", Set.of("Garage_BackDoor_Lock", "GroundFloor_Corridor_FrontDoor_Lock"),
                        OnOffType.ON), //
                commandIn("gGarage", "Unlock the door", "Garage_BackDoor_Lock", OnOffType.OFF), //
                // Synonyms of an item, a location and an equipment, see itemSynonyms()
                command("Turn off the reading lamp", "Office_DeskLight", OnOffType.OFF), //
                command("Turn on the ceiling light in the lounge", "LivingRoom_CeilingLight", OnOffType.ON), //
                command("Set the stereo volume to 30%", "LivingRoom_Receiver_Volume", QuantityType.valueOf("30 %")), //
                // Labels and synonyms of semantic tags: the labels do not name the corridor, the floor or the device
                command("Turn on the hallway light upstairs", "FirstFloor_Corridor_Light", OnOffType.ON), //
                command("Turn off the hallway light downstairs", "GroundFloor_Corridor_Light", OnOffType.OFF), //
                command("Turn on the light stripe in the garage", "Garage_Light", OnOffType.ON), //
                command("Turn on the chandelier in the office", "Office_DeskLight", OnOffType.ON), //
                command("Turn off the AV receiver", "LivingRoom_Receiver_Power", OnOffType.OFF), //
                // Speaker's location
                commandIn("gOffice", "Set the volume to 30%", "Office_Speaker_Volume", QuantityType.valueOf("30 %")), //
                commandIn("gBedroom", "Set the temperature to 19 degrees", "Bedroom_HVAC_TemperatureSet",
                        QuantityType.valueOf("19 °C")), //
                commandIn("gOffice", "Turn off the heating", "Office_HVAC_Heating", OnOffType.OFF), //
                commandIn("gOffice", "Turn on the heating in the kitchen", "Kitchen_HVAC_Heating", OnOffType.ON), //
                commandIn("gLivingRoom", "Open the shutter", "LivingRoom_Shutter", UpDownType.UP), //
                commandIn("gLivingRoom", "Turn on the AC", "LivingRoom_HVAC_AC", OnOffType.ON), //
                commandIn("gLivingRoom", "Pause the music", "LivingRoom_Receiver_Playback", PlayPauseType.PAUSE), //
                commandIn("gLivingRoom", "Next song", "LivingRoom_Receiver_Playback", NextPreviousType.NEXT), //
                commandIn("gOffice", "Turn off the heating in this room", "Office_HVAC_Heating", OnOffType.OFF), //
                commandIn("gKitchen", "Make the light brighter", "Kitchen_CeilingLight", IncreaseDecreaseType.INCREASE), //
                // Short commands
                commandIn("gBedroom", "Lights", "Bedroom_Light", OnOffType.ON), //
                commandIn("gBathroom", "Lights on", "Bathroom_Light", OnOffType.ON), //
                commandIn("gCellar", "Lights off", "Cellar_Light", OnOffType.OFF), //
                // The shelf light is a switch
                commandIn("gKitchen", "Brighter", "Kitchen_CeilingLight", IncreaseDecreaseType.INCREASE), //
                commandIn("gKitchen", "Make it brighter", "Kitchen_CeilingLight", IncreaseDecreaseType.INCREASE), //
                commandIn("gKitchen", "Darker", "Kitchen_CeilingLight", IncreaseDecreaseType.DECREASE), //
                commandIn("gKitchen", "Dim the lights", "Kitchen_CeilingLight", IncreaseDecreaseType.DECREASE), //
                commandIn("gKitchen", "Lights 30%", "Kitchen_CeilingLight", new PercentType(30)), //
                commandIn("gKitchen", "Lights thirty percent", "Kitchen_CeilingLight", new PercentType(30)), //
                commandIn("gKitchen", "Volume 50%", "Kitchen_Speaker_Volume", QuantityType.valueOf("50 %")), //
                commandIn("gLivingRoom", "Stop", "LivingRoom_Receiver_Playback", PlayPauseType.PAUSE), //
                commandIn("gKitchen", "Pause", "Kitchen_Speaker_Playback", PlayPauseType.PAUSE), //
                commandIn("gOffice", "Play", "Office_Speaker_Playback", PlayPauseType.PLAY), //
                commandIn("gKitchen", "Resume", "Kitchen_Speaker_Playback", PlayPauseType.PLAY), //
                commandIn("gLivingRoom", "Next", "LivingRoom_Receiver_Playback", NextPreviousType.NEXT), //
                commandIn("gOffice", "Previous", "Office_Speaker_Playback", NextPreviousType.PREVIOUS), //
                commandIn("gKitchen", "Louder", "Kitchen_Speaker_Volume", QuantityType.valueOf("26 %")), //
                commandIn("gLivingRoom", "Quieter", "LivingRoom_Receiver_Volume", QuantityType.valueOf("24 %")), //
                commandIn("gLivingRoom", "Volume up", "LivingRoom_Receiver_Volume", QuantityType.valueOf("26 %")), //
                commandIn("gKitchen", "Turn it down", "Kitchen_Speaker_Volume", QuantityType.valueOf("24 %")), //
                commandIn("gBedroom", "Make it warmer", "Bedroom_HVAC_TemperatureSet", QuantityType.valueOf("21.5 °C")), //
                // Not the color temperature of the floor lamp
                commandIn("gLivingRoom", "Warmer", "LivingRoom_HVAC_TemperatureSet", QuantityType.valueOf("22 °C")), //
                commandIn("gCellar", "Cooler", "Cellar_HVAC_TemperatureSet", QuantityType.valueOf("19.5 °C")));
    }

    @Override
    protected List<QueryCase> queryCases() {
        return List.of( //
                // Climate
                query("What is the current temperature in the bathroom?", "19.0 °C"), //
                query("What is the temperature in the kitchen?", "20.7 °C"), //
                query("How warm is it in the living room?", "20.3 °C"), //
                query("How warm is it in the office?", "19.6 °C"), //
                query("What's the temperature outside?", "8.7 °C"), //
                query("What is the humidity?", "Humidity is 95 %"), //
                query("What is the windspeed?", "Windspeed is"), //
                query("What is the current weather condition?", "scattered clouds"), //
                query("Is the heating in the living room on?", "Heating is on"), //
                query("What is the temperature in the master bedroom?", "21.0 °C"), //
                query("How warm is it in the guestroom?", "21.2 °C"), //
                query("What is the temperature in the cellar?", "21.3 °C"), //
                query("What is the temperature in the toilet?", "20.5 °C"), //
                query("What is the office temperature setpoint?", "21"), //
                query("Is the heating in the bathroom on?", "Heating is on"), //
                query("Is the heating in the office on?", "Heating is off"), //
                query("Is the AC in the master bedroom on?", "AC is on"), //
                query("Is there a weather warning?", "no warning"), //
                // Windows, doors, and locks
                query("Is the guestroom window open?", "Guestroom Window is open"), //
                query("Is the office window open?", "Office Window is open"), //
                query("Is the kitchen window closed?", "Kitchen Window is closed"), //
                query("Is the front door open?", "Front Door is closed"), //
                query("Is the garage door open?", "Garage Door is open"), //
                query("I wonder if the garage door is open", "Garage Door is open"), //
                query("Could you tell me whether the kitchen window is closed", "Kitchen Window is closed"), //
                query("Is the front door locked?", "Front Door Lock is unlocked"), //
                query("What is the garage door lock state?", "Garage Door Lock is unlocked"), //
                query("Is the living room window open?", "Living Room Window is closed"), //
                query("Is the bathroom window closed?", "Bathroom Window is closed"), //
                query("Is the master bedroom window open?", "Master Bedroom Window is closed"), //
                query("Is the garage door closed?", "Garage Door is open"), //
                query("Is the garage door locked?", "Garage Door Lock is unlocked"), //
                // Media
                query("What song is playing on the living room receiver?", "In the Air Tonight"), //
                query("What song is playing in the kitchen?", "Can' Hold Us"), //
                query("Who is the artist on the office speaker?", "Alan Walker"), //
                query("What is the kitchen speaker volume?", "25 %"), //
                query("Who is the artist on the living room receiver?", "Phil Collins"), //
                query("What album is playing in the kitchen?", "The Heist"), //
                query("What song is playing on the office speaker?", "Sorry"), //
                query("What is the living room receiver volume?", "25 %"), //
                query("What is the input of the office speaker?", "Radio"), //
                // Lights
                query("Is the kitchen shelf light on?", "Kitchen Shelf Light is ON"), //
                query("Is the office desk light on?", "Office Desk Light is ON"), //
                query("Is the garage light on?", "Garage Light is OFF"), //
                // Synonyms
                query("Is the reading lamp on?", "Office Desk Light is ON"), //
                query("How warm is it in the lounge?", "20.3 °C"), //
                // Energy, sun, and moon
                query("What is the grid power?", "Grid Power is 365 W"), //
                query("What is today's energy forecast?", "6.8"), //
                query("What is the daily solar production?", "6.94 kWh"), //
                // The test runtime lacks a currency provider, so the tariff state stays unavailable
                query("What is the electricity tariff?", "Electricity Tariff is"), //
                query("What is the battery SoC?", "0 %"), //
                query("What is the moon phase?", "Waxing gibbous"), //
                query("When is sunset?", "Sunset Time is"), //
                query("What is the daily consumption?", "10.8"), //
                query("What is the monthly solar production?", "203.8"), //
                query("What is the feed-in tariff?", "Feed-In Tariff is"), //
                query("What is the battery power?", "Battery Power is 0"), //
                query("When is sunrise?", "Sunrise Time is"), //
                query("What is the sun elevation?", "Sun Elevation is"), //
                // Speaker's location
                queryIn("gKitchen", "What is the temperature?", "20.7 °C"), //
                queryIn("gBathroom", "What is the current temperature?", "19.0 °C"));
    }

    @Override
    protected List<RejectCase> rejectCases() {
        return List.of( //
                // Requests to lock or unlock that do not name exactly one lock, or say more
                reject("Lock the car"), //
                reject("Turn off the car door lock"), //
                reject("Turn off the lock"), //
                reject("Lock car"), //
                reject("Lock door"), //
                reject("Don't lock front door"), //
                reject("Unlock the car door"), //
                reject("Unlock the door"), //
                reject("Lock it"), //
                reject("Unlock it"), //
                reject("Garage door lock"), //
                reject("Lock the garage door light"), //
                reject("Lock the living room window"), //
                reject("Don't unlock the front door"), //
                reject("Do not unlock the front door"), //
                reject("Never unlock the front door"), //
                reject("I forgot to unlock the front door"), //
                reject("Unlock the front door at 8"), //
                reject("Turn off the master bedroom light at 22:00"), //
                reject("Turn on the garage light at 10:30"), //
                // English has no decimal comma
                reject("Increase the kitchen speaker volume by 2,5"), //
                reject("Unlock the front door in ten minutes"), //
                reject("Unlock the front door and turn on the light"), //
                reject("Unlock the neighbor's front door"), //
                // Statements about a condition instead of a request
                reject("It is too dark in the kitchen"), //
                reject("The kitchen shutter is open"), //
                // Items that differ by a single digit or letter
                reject("Turn on socket 3"), //
                reject("Turn on socket C"), //
                // Requests that are negated, restricted, deferred or conditional
                reject("Don't turn off the kitchen light"), //
                reject("Turn off all lights except the kitchen"), //
                reject("Turn off the kitchen light in ten minutes"), //
                reject("Turn on the kitchen light when it gets dark"), //
                reject("It's too cold in the living room"), //
                reject("It is too warm in the kitchen"), //
                reject("Is it too dark in the kitchen?"), //
                reject("It is getting cold"), //
                reject("The music is too loud"), //
                reject("The kitchen light is broken"), //
                reject("My office is a mess"), //
                reject("I love my garage"), //
                reject("The weather is nice today"), //
                reject("The bedroom is too bright"), //
                reject("It's freezing in the office"), //
                reject("The shutters are noisy"), //
                reject("I just came home"), //
                reject("The heating is making a weird noise"), //
                reject("My kitchen speaker is old"), //
                reject("I'm going to bed"), //
                reject("The living room looks nice"), //
                reject("It's raining outside"), //
                reject("The garage smells"), //
                // Requests outside the smart home domain
                reject("I'm hungry"), //
                reject("Tell me a joke"), //
                reject("Who is the president of France?"), //
                reject("What's the capital of Germany?"), //
                reject("How is the traffic to work?"), //
                reject("Thank you"), //
                reject("Order a pizza"), //
                reject("Call my mom"), //
                reject("Set an alarm for 7 am"), //
                reject("Book a flight to Berlin"), //
                reject("What time is it?"), //
                reject("Remind me to buy milk"), //
                reject("How old are you?"), //
                reject("Tell me a story"), //
                reject("What's the weather tomorrow?"), //
                reject("Translate hello to Spanish"), //
                reject("Send a message to John"), //
                reject("Start a timer for 10 minutes"), //
                reject("Add eggs to my shopping list"), //
                reject("What's on my calendar today?"), //
                reject("Who won the football game?"), //
                reject("How do I bake bread?"), //
                reject("Good morning"), //
                reject("Good night"), //
                reject("What's the meaning of life?"), //
                reject("Navigate to the nearest gas station"), //
                reject("Start the car"), //
                reject("Check my email"), //
                // General knowledge questions about people, buildings, places, and nature
                reject("How tall is the Eiffel Tower?"), //
                reject("When was the Berlin Wall built?"), //
                reject("Who built the Empire State Building?"), //
                reject("How many people live in Berlin?"), //
                reject("What is the population of Munich?"), //
                reject("What is the temperature on Mars?"), //
                reject("How warm is the sun?"), //
                reject("What is the speed of light?"), //
                reject("How much power does a nuclear power plant produce?"), //
                reject("Who invented the light bulb?"), //
                reject("How old is the moon?"), //
                reject("What is the height of Mount Everest?"), //
                reject("Who is the lead singer of Coldplay?"), //
                reject("What is the boiling point of water?"), //
                reject("Which planet is closest to the sun?"), //
                reject("When does the Louvre open?"), //
                reject("Is the Golden Gate Bridge open?"), //
                reject("Who lives in the White House?"), //
                reject("What is the temperature of the sun?"), //
                reject("How much energy does the sun produce?"), //
                reject("What is the humidity in the Amazon rainforest?"), //
                reject("How fast is the wind on Jupiter?"), //
                reject("How tall is the Burj Khalifa?"), //
                reject("When was the Colosseum built?"), //
                reject("Who painted the Mona Lisa?"), //
                reject("How many people live in Paris?"), //
                reject("What is the temperature at the North Pole?"), //
                reject("How warm is the Pacific Ocean?"), //
                reject("How hot is lava?"), //
                reject("What is the humidity in London?"), //
                reject("How fast is a cheetah?"), //
                reject("Who discovered electricity?"), //
                reject("How bright is the moon?"), //
                reject("When does the sun set in Tokyo?"), //
                reject("Is the Brandenburg Gate open?"), //
                reject("Who lives in Buckingham Palace?"), //
                reject("What is the volume of the ocean?"), //
                reject("How much does a car battery weigh?"), //
                reject("What is the capital of Italy?"), //
                reject("How loud is a jet engine?"), //
                reject("When did the moon landing happen?"), //
                reject("How deep is the ocean?"), //
                // General knowledge with an "all" quantifier
                reject("How warm are all the planets?"), //
                reject("How much power do all power plants produce?"), //
                reject("What is the humidity of all clouds?"), //
                reject("How tall are all the mountains?"), //
                reject("Turn off all the stars"), //
                reject("What is the temperature of all oceans?"), //
                // Devices or content that do not exist
                reject("Turn on the TV"), //
                reject("Turn on the TV in the bedroom"), //
                reject("What's on TV tonight?"), //
                reject("Turn on the dishwasher"), //
                reject("Start the vacuum cleaner"), //
                reject("Set the oven to 200 degrees"), //
                reject("Open the pod bay doors"), //
                reject("Open the garage door"), //
                reject("Play some jazz"), //
                reject("Play Bohemian Rhapsody"), //
                reject("Play Taylor Swift on the kitchen speaker"), //
                reject("Play Taylor Swift music in the kitchen"), //
                reject("Play Taylor Swift on all speakers"), //
                reject("Play Top Hits"), //
                reject("Play Top Hits on all speakers"), //
                reject("Play Morning Jazz in the office"), //
                reject("Turn on the lights in the attic"), //
                reject("Turn on the coffee machine"), //
                reject("Turn on the washing machine"), //
                reject("Open the fridge"), //
                reject("Turn on the garden sprinkler"), //
                reject("Open the gate"), //
                reject("Turn on the fan"), //
                reject("Start the robot mower"), //
                reject("Turn on the lights in the garden"), //
                reject("Play the radio in the bedroom"), //
                reject("Turn on the TV in the living room"), //
                reject("Set the fridge to 4 degrees"), //
                // Missing targets
                reject("Hello"), //
                rejectWithoutLocation("Lights"), //
                rejectWithoutLocation("Stop"), //
                reject("Turn it off"), //
                // "Back" only means "again" and names no item
                reject("And back on"), //
                reject("And back off"), //
                reject("Turn it back off"), //
                reject("Go back"), //
                reject("Put it back"), //
                reject("Increase the brightness"), //
                reject("Turn on"), //
                reject("Open"), //
                reject("Set it to 50%"), //
                rejectWithoutLocation("Make it brighter"), //
                rejectWithoutLocation("Volume up"), //
                rejectWithoutLocation("Next song"), //
                // Ambiguous targets
                reject("Turn on the light in the office"), //
                rejectWithoutLocation("Turn off the heating"), //
                rejectWithoutLocation("Turn off the heating in this room"), //
                reject("Turn on the light in the kitchen"), //
                reject("Turn on the light in Oliver's room"), //
                rejectWithoutLocation("Open the shutter"), //
                rejectWithoutLocation("Turn on the AC"), //
                rejectWithoutLocation("Pause the music"), //
                reject("Turn on the heating in the corridor"), //
                // Semantic tags shared by several locations: four corridors, and the bathroom and the toilet
                reject("Turn on the hallway light"), //
                reject("Turn on the light in the powder room"), //
                // A synonym does not move an item to another location
                reject("Turn on the reading lamp in the kitchen"), //
                // Short commands need the speaker's location
                rejectWithoutLocation("Pause"), //
                rejectWithoutLocation("Play"), //
                rejectWithoutLocation("Resume"), //
                rejectWithoutLocation("Next"), //
                rejectWithoutLocation("Previous"), //
                rejectWithoutLocation("Louder"), //
                rejectWithoutLocation("Quieter"), //
                rejectWithoutLocation("Brighter"), //
                rejectWithoutLocation("Dim the lights"), //
                rejectWithoutLocation("Lights 30%"), //
                rejectWithoutLocation("Make it warmer"), //
                rejectWithoutLocation("Warmer"), //
                rejectWithoutLocation("Cooler"));
    }
}
