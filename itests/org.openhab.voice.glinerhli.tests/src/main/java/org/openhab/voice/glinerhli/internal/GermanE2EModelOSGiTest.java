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
 * Real-model end-to-end evaluation of German utterances against the {@code demo.openhab.org} item snapshot.
 *
 * @author Florian Hotze - Initial contribution
 */
@NonNullByDefault
public class GermanE2EModelOSGiTest extends AbstractE2EModelOSGiTest {

    @Override
    protected String readinessQuery() {
        return "Wie ist die Temperatur im Büro?";
    }

    @Override
    protected Locale locale() {
        return Locale.GERMAN;
    }

    @Override
    protected Map<String, String> itemSynonyms() {
        return Map.of("Office_DeskLight", "Leselampe", //
                "gLivingRoom", "Stube", //
                "gLivingRoom_Receiver", "Stereoanlage");
    }

    @Override
    protected List<CommandCase> commandCases() {
        return List.of( //
                // Lights
                command("Schalte das Licht im Schlafzimmer ein", "Bedroom_Light", OnOffType.ON), //
                command("Schalte das Licht in der Garage ein", "Garage_Light", OnOffType.ON), //
                // Items that differ by a single digit or letter
                command("Schalte Steckdose 2 ein", "LivingRoom_Socket2", OnOffType.ON), //
                commandIn("gKitchen", "Schalte Steckdose 2 ein", "LivingRoom_Socket2", OnOffType.ON), //
                command("Schalte Steckdose B aus", "Garage_SocketB", OnOffType.OFF), //
                command("Schalte das Licht in der Waschküche ein", "LaundryRoom_Light", OnOffType.ON), //
                command("Schalte die Schreibtischlampe im Büro ein", "Office_DeskLight", OnOffType.ON), //
                command("Schalte das Deckenlicht im Wohnzimmer ein", "LivingRoom_CeilingLight", OnOffType.ON), //
                command("Schalte das Flurlicht im Erdgeschoss aus", "GroundFloor_Corridor_Light", OnOffType.OFF), //
                command("Schalte das Kellerlicht aus", "Cellar_Light", OnOffType.OFF), //
                command("Schalte das Licht im Keller aus", "Cellar_Light", OnOffType.OFF), //
                command("Schalte das Licht im Hauswirtschaftsraum ein", "UtilityRoom_Light", OnOffType.ON), //
                command("Schalte das Spiegellicht in der Toilette ein", "Toilet_MirrorLight", OnOffType.ON), //
                command("Schalte das Regallicht in der Küche aus", "Kitchen_ShelfLight", OnOffType.OFF), //
                command("Schalte alle Lichter aus", "gLights", OnOffType.OFF), //
                command("Schalte das Licht im Bad ein", "Bathroom_Light", OnOffType.ON), //
                command("Schalte das Licht im Gästezimmer aus", "Guestroom_Light", OnOffType.OFF), //
                command("Schalte das Licht in der Garage aus", "Garage_Light", OnOffType.OFF), //
                command("Schalte das Deckenlicht im Büro ein", "Office_CeilingLight", OnOffType.ON), //
                command("Schalte das Flurlicht im Obergeschoss ein", "FirstFloor_Corridor_Light", OnOffType.ON), //
                command("Schalte das Licht im Hauswirtschaftsraum aus", "UtilityRoom_Light", OnOffType.OFF), //
                command("Schalte das Deckenlicht in der Toilette ein", "Toilet_CeilingLight", OnOffType.ON), //
                command("Schalte die Schreibtischlampe im Büro aus", "Office_DeskLight", OnOffType.OFF), //
                command("Schalte das Regallicht in der Küche ein", "Kitchen_ShelfLight", OnOffType.ON), //
                command("Schalte das Deckenlicht in der Küche aus", "Kitchen_CeilingLight", OnOffType.OFF), //
                command("Schalte das Licht in der Waschküche aus", "LaundryRoom_Light", OnOffType.OFF), //
                command("Schalte die Stehlampe im Wohnzimmer ein", "LivingRoom_FloorLamp", OnOffType.ON), //
                command("Schalte alle Lichter ein", "gLights", OnOffType.ON), //
                // Brightness and colors
                command("Dimme das Licht im Schlafzimmer auf 25 Prozent", "Bedroom_Light", new PercentType(25)), //
                command("Dimme das Licht im Bad auf 50 Prozent", "Bathroom_Light", new PercentType(50)), //
                command("Mach das Licht im Gästezimmer dunkler", "Guestroom_Light", IncreaseDecreaseType.DECREASE), //
                command("Mach das Licht im Gästezimmer heller", "Guestroom_Light", IncreaseDecreaseType.INCREASE), //
                command("Dimme das Deckenlicht im Büro auf 70 Prozent", "Office_CeilingLight", new PercentType(70)), //
                command("Stell den Lichtstreifen von Oliver auf grün", "Child1_LightStripe", HSBType.GREEN), //
                command("Stell die Lampe im Wohnzimmer auf rot", "LivingRoom_FloorLamp", HSBType.RED), //
                command("Stell die Stehlampe im Wohnzimmer auf blau", "LivingRoom_FloorLamp", HSBType.BLUE), //
                command("Dimme das Deckenlicht in der Küche auf 30 Prozent", "Kitchen_CeilingLight",
                        new PercentType(30)), //
                command("Dimme das Licht im Gästezimmer auf 80 Prozent", "Guestroom_Light", new PercentType(80)), //
                command("Dimme das Deckenlicht im Wohnzimmer auf 60 Prozent", "LivingRoom_CeilingLight",
                        new PercentType(60)), //
                command("Dimme die Stehlampe im Wohnzimmer auf 40 Prozent", "LivingRoom_FloorLamp",
                        new PercentType(40)), //
                command("Mach das Licht im Bad heller", "Bathroom_Light", IncreaseDecreaseType.INCREASE), //
                command("Mach das Licht im Schlafzimmer dunkler", "Bedroom_Light", IncreaseDecreaseType.DECREASE), //
                command("Stell die Stehlampe im Wohnzimmer auf grün", "LivingRoom_FloorLamp", HSBType.GREEN), //
                command("Stell den Lichtstreifen von Amelia auf blau", "Child2_LightStripe", HSBType.BLUE), //
                // Shutters
                command("Öffne den Rollladen im Schlafzimmer", "Bedroom_Shutter", UpDownType.UP), //
                command("Kannst du den Rollladen im Büro öffnen", "Office_Shutter", UpDownType.UP), //
                command("Schließ den Rollladen im Bad", "Bathroom_Shutter", UpDownType.DOWN), //
                command("Öffne den Rollladen in der Küche", "Kitchen_Shutter", UpDownType.UP), //
                command("Fahre den Rollladen im Büro herunter", "Office_Shutter", UpDownType.DOWN), //
                command("Öffne den Rollladen im Gästezimmer", "Guestroom_Shutter", UpDownType.UP), //
                command("Schließe den Rollladen im Bad", "Bathroom_Shutter", UpDownType.DOWN), //
                command("Stell den Rollladen in der Küche auf 50 Prozent", "Kitchen_Shutter", new PercentType(50)), //
                command("Schließe alle Rollläden", "gShutters", UpDownType.DOWN), //
                command("Öffne alle Rollläden", "gShutters", UpDownType.UP), //
                command("Schließe den Rollladen im Schlafzimmer", "Bedroom_Shutter", UpDownType.DOWN), //
                command("Schließe den Rollladen im Wohnzimmer", "LivingRoom_Shutter", UpDownType.DOWN), //
                command("Öffne den Rollladen im Büro", "Office_Shutter", UpDownType.UP), //
                command("Stoppe den Rollladen im Wohnzimmer", "LivingRoom_Shutter", StopMoveType.STOP), //
                command("Fahre den Rollladen in der Küche hoch", "Kitchen_Shutter", UpDownType.UP), //
                command("Stell den Rollladen im Bad auf 30 Prozent", "Bathroom_Shutter", new PercentType(30)), //
                command("Schließe den Rollladen im Gästezimmer", "Guestroom_Shutter", UpDownType.DOWN), //
                // Climate
                command("Stell die Heizung im Wohnzimmer auf 21,5 Grad", "LivingRoom_HVAC_TemperatureSet",
                        QuantityType.valueOf("21.5 °C")), //
                command("Stell die Temperatur im Gästezimmer auf minus 5 Grad", "Guestroom_HVAC_TemperatureSet",
                        QuantityType.valueOf("-5 °C")), //
                command("Stell die Temperatur im Gästezimmer auf 19 Grad", "Guestroom_HVAC_TemperatureSet",
                        QuantityType.valueOf("19 °C")), //
                command("Mach es wärmer im Schlafzimmer", "Bedroom_HVAC_TemperatureSet",
                        QuantityType.valueOf("21.5 °C")), //
                command("Erhöhe die Temperatur im Büro", "Office_HVAC_TemperatureSet", QuantityType.valueOf("22 °C")), //
                command("Mach die Heizung im Bad aus", "Bathroom_HVAC_Heating", OnOffType.OFF), //
                command("Schalte die Heizung im Flur im Erdgeschoss ein", "GroundFloor_Corridor_HVAC_Heating",
                        OnOffType.ON), //
                command("Schalte die Klimaanlage im Gästezimmer ein", "Guestroom_HVAC_AC", OnOffType.ON), //
                command("Schalte die Klimaanlage im Büro aus", "Office_HVAC_AC", OnOffType.OFF), //
                command("Schalte alle Klimaanlagen aus", "gAC", OnOffType.OFF), //
                command("Stell die Temperatur in der Küche auf 22 Grad", "Kitchen_HVAC_TemperatureSet",
                        QuantityType.valueOf("22 °C")), //
                command("Stell die Temperatur im Bad auf 23 Grad", "Bathroom_HVAC_TemperatureSet",
                        QuantityType.valueOf("23 °C")), //
                command("Stell die Heizung im Büro auf 20 Grad", "Office_HVAC_TemperatureSet",
                        QuantityType.valueOf("20 °C")), //
                command("Mach es kühler im Keller", "Cellar_HVAC_TemperatureSet", QuantityType.valueOf("19.5 °C")), //
                command("Verringere die Temperatur im Wohnzimmer", "LivingRoom_HVAC_TemperatureSet",
                        QuantityType.valueOf("20 °C")), //
                command("Schalte die Heizung im Büro ein", "Office_HVAC_Heating", OnOffType.ON), //
                command("Schalte die Heizung in der Küche ein", "Kitchen_HVAC_Heating", OnOffType.ON), //
                command("Schalte die Heizung im Wohnzimmer aus", "LivingRoom_HVAC_Heating", OnOffType.OFF), //
                command("Schalte die Klimaanlage im Wohnzimmer ein", "LivingRoom_HVAC_AC", OnOffType.ON), //
                command("Schalte die Klimaanlage im Schlafzimmer aus", "Bedroom_HVAC_AC", OnOffType.OFF), //
                command("Schalte alle Klimaanlagen ein", "gAC", OnOffType.ON), //
                // Media
                command("Pausiere die Musik in der Küche", "Kitchen_Speaker_Playback", PlayPauseType.PAUSE), //
                command("Nächster Titel im Büro", "Office_Speaker_Playback", NextPreviousType.NEXT), //
                command("Vorheriger Titel im Wohnzimmer", "LivingRoom_Receiver_Playback", NextPreviousType.PREVIOUS), //
                command("Stell die Lautstärke in der Küche auf 40 Prozent", "Kitchen_Speaker_Volume",
                        QuantityType.valueOf("40 %")), //
                command("Mach die Musik in der Küche leiser", "Kitchen_Speaker_Volume", QuantityType.valueOf("24 %")), //
                command("Mach den Lautsprecher im Büro lauter", "Office_Speaker_Volume", QuantityType.valueOf("26 %")), //
                command("Erhöhe die Lautstärke auf dem Lautsprecher in der Küche um 10", "Kitchen_Speaker_Volume",
                        QuantityType.valueOf("35 %")), //
                command("Erhöhe die Temperatur im Schlafzimmer um 2 Grad", "Bedroom_HVAC_TemperatureSet",
                        QuantityType.valueOf("22.5 °C"), "Set Master Bedroom HVAC Temperature Setpoint to 22,5 °C."), //
                command("Stell die Lautstärke im Wohnzimmer auf 30 Prozent", "LivingRoom_Receiver_Volume",
                        QuantityType.valueOf("30 %")), //
                command("Schalte den Lautsprecher in der Küche aus", "Kitchen_Speaker_Power", OnOffType.OFF), //
                command("Schalte den Receiver im Wohnzimmer aus", "LivingRoom_Receiver_Power", OnOffType.OFF), //
                command("Stell den Eingang des Receivers im Wohnzimmer auf TV", "LivingRoom_Receiver_Input",
                        new StringType("TV")), //
                command("Stell den Eingang des Lautsprechers im Büro auf Radio", "Office_Speaker_Input",
                        new StringType("FM")), //
                command("Pausiere den Lautsprecher im Büro", "Office_Speaker_Playback", PlayPauseType.PAUSE), //
                command("Spiele die Musik in der Küche ab", "Kitchen_Speaker_Playback", PlayPauseType.PLAY), //
                command("Spiel Musik in der Küche", "Kitchen_Speaker_Playback", PlayPauseType.PLAY), //
                command("Spiel etwas Musik in der Küche", "Kitchen_Speaker_Playback", PlayPauseType.PLAY), //
                command("Kannst du die Musik im Büro abspielen", "Office_Speaker_Playback", PlayPauseType.PLAY), //
                command("Spiel meine Musik in der Küche", "Kitchen_Speaker_Playback", PlayPauseType.PLAY), //
                command("Spiel die Musik im Büro wieder ab", "Office_Speaker_Playback", PlayPauseType.PLAY), //
                command("Spiel Top Hits in der Küche", "Kitchen_Speaker_Favorite", new StringType("fav1")), //
                command("Spiele Morning Jazz auf dem Lautsprecher in der Küche", "Kitchen_Speaker_Favorite",
                        new StringType("fav2")), //
                commandIn("gOffice", "Spiel Top Hits", "Office_Speaker_Favorite", new StringType("fav1")), //
                command("Hör auf, in der Küche Musik zu spielen", "Kitchen_Speaker_Playback", PlayPauseType.PAUSE), //
                commandIn("gKitchen", "Spiel Top Hits hier", "Kitchen_Speaker_Favorite", new StringType("fav1")), //
                command("Nächster Titel in der Küche", "Kitchen_Speaker_Playback", NextPreviousType.NEXT), //
                command("Vorheriger Titel im Büro", "Office_Speaker_Playback", NextPreviousType.PREVIOUS), //
                command("Stell die Lautstärke im Büro auf 50 Prozent", "Office_Speaker_Volume",
                        QuantityType.valueOf("50 %")), //
                command("Mach den Receiver im Wohnzimmer leiser", "LivingRoom_Receiver_Volume",
                        QuantityType.valueOf("24 %")), //
                command("Schalte den Lautsprecher im Büro aus", "Office_Speaker_Power", OnOffType.OFF), //
                command("Schalte den Receiver im Wohnzimmer ein", "LivingRoom_Receiver_Power", OnOffType.ON), //
                command("Stell den Eingang des Lautsprechers in der Küche auf Media Server", "Kitchen_Speaker_Input",
                        new StringType("Server")), //
                command("Stell den Eingang des Receivers im Wohnzimmer auf Radio", "LivingRoom_Receiver_Input",
                        new StringType("FM")), //
                // Switching a lock
                command("Schalte das Schloss der Garagentür ein", "Garage_BackDoor_Lock", OnOffType.ON), //
                command("Schalte das Schloss der Garagentür aus", "Garage_BackDoor_Lock", OnOffType.OFF), //
                command("Schalte das Schloss der Haustür ein", "GroundFloor_Corridor_FrontDoor_Lock", OnOffType.ON), //
                // Locking and unlocking
                command("Schließe die Haustür ab", "GroundFloor_Corridor_FrontDoor_Lock", OnOffType.ON), //
                command("Schließe die Haustür auf", "GroundFloor_Corridor_FrontDoor_Lock", OnOffType.OFF), //
                command("Kannst du bitte die Haustür abschließen?", "GroundFloor_Corridor_FrontDoor_Lock",
                        OnOffType.ON), //
                command("Sperr die Haustür auf", "GroundFloor_Corridor_FrontDoor_Lock", OnOffType.OFF), //
                command("Schließe die Garagentür ab", "Garage_BackDoor_Lock", OnOffType.ON), //
                command("Schließe die Garagentür auf", "Garage_BackDoor_Lock", OnOffType.OFF), //
                command("Entriegele die Garagentür", "Garage_BackDoor_Lock", OnOffType.OFF), //
                command("Verriegele die Garagentür", "Garage_BackDoor_Lock", OnOffType.ON), //
                command("Entriegele das Schloss der Garagentür", "Garage_BackDoor_Lock", OnOffType.OFF), //
                command("Schließe alle Türen auf",
                        Set.of("Garage_BackDoor_Lock", "GroundFloor_Corridor_FrontDoor_Lock"), OnOffType.OFF), //
                command("Schließe alle Türen ab", Set.of("Garage_BackDoor_Lock", "GroundFloor_Corridor_FrontDoor_Lock"),
                        OnOffType.ON), //
                commandIn("gGarage", "Schließe die Tür auf", "Garage_BackDoor_Lock", OnOffType.OFF), //
                // Synonyms of an item, a location and an equipment, see itemSynonyms()
                command("Schalte die Leselampe aus", "Office_DeskLight", OnOffType.OFF), //
                command("Schalte das Deckenlicht in der Stube ein", "LivingRoom_CeilingLight", OnOffType.ON), //
                command("Stell die Lautstärke der Stereoanlage auf 30 Prozent", "LivingRoom_Receiver_Volume",
                        QuantityType.valueOf("30 %")), //
                // Labels and synonyms of semantic tags: the labels do not name the floor or the device
                command("Schalte das Licht im Flur oben ein", "FirstFloor_Corridor_Light", OnOffType.ON), //
                command("Mach das Licht im Flur unten aus", "GroundFloor_Corridor_Light", OnOffType.OFF), //
                command("Schalte den LED-Streifen in der Garage ein", "Garage_Light", OnOffType.ON), //
                command("Schalte den AV-Receiver aus", "LivingRoom_Receiver_Power", OnOffType.OFF), //
                // Speaker's location
                commandIn("gOffice", "Stell die Lautstärke auf 30 Prozent", "Office_Speaker_Volume",
                        QuantityType.valueOf("30 %")), //
                commandIn("gBedroom", "Stell die Temperatur auf 19 Grad", "Bedroom_HVAC_TemperatureSet",
                        QuantityType.valueOf("19 °C")), //
                commandIn("gOffice", "Schalte die Heizung aus", "Office_HVAC_Heating", OnOffType.OFF), //
                commandIn("gOffice", "Schalte die Heizung in der Küche ein", "Kitchen_HVAC_Heating", OnOffType.ON), //
                commandIn("gLivingRoom", "Öffne den Rollladen", "LivingRoom_Shutter", UpDownType.UP), //
                commandIn("gLivingRoom", "Schalte die Klimaanlage ein", "LivingRoom_HVAC_AC", OnOffType.ON), //
                commandIn("gLivingRoom", "Pausiere die Musik", "LivingRoom_Receiver_Playback", PlayPauseType.PAUSE), //
                commandIn("gLivingRoom", "Nächster Titel", "LivingRoom_Receiver_Playback", NextPreviousType.NEXT), //
                commandIn("gOffice", "Schalte die Heizung hier aus", "Office_HVAC_Heating", OnOffType.OFF), //
                // Short commands
                commandIn("gBedroom", "Licht", "Bedroom_Light", OnOffType.ON), //
                commandIn("gBathroom", "Licht an", "Bathroom_Light", OnOffType.ON), //
                commandIn("gCellar", "Licht aus", "Cellar_Light", OnOffType.OFF), //
                // The shelf light is a switch
                commandIn("gKitchen", "Mach es heller", "Kitchen_CeilingLight", IncreaseDecreaseType.INCREASE), //
                commandIn("gKitchen", "Heller", "Kitchen_CeilingLight", IncreaseDecreaseType.INCREASE), //
                commandIn("gKitchen", "Dunkler", "Kitchen_CeilingLight", IncreaseDecreaseType.DECREASE), //
                commandIn("gKitchen", "Mach das Licht dunkler", "Kitchen_CeilingLight", IncreaseDecreaseType.DECREASE), //
                commandIn("gKitchen", "Licht dimmen", "Kitchen_CeilingLight", IncreaseDecreaseType.DECREASE), //
                commandIn("gKitchen", "Licht 30 Prozent", "Kitchen_CeilingLight", new PercentType(30)), //
                commandIn("gKitchen", "Licht auf dreißig Prozent", "Kitchen_CeilingLight", new PercentType(30)), //
                commandIn("gKitchen", "Lautstärke 50 Prozent", "Kitchen_Speaker_Volume", QuantityType.valueOf("50 %")), //
                commandIn("gLivingRoom", "Stopp", "LivingRoom_Receiver_Playback", PlayPauseType.PAUSE), //
                commandIn("gKitchen", "Pause", "Kitchen_Speaker_Playback", PlayPauseType.PAUSE), //
                commandIn("gOffice", "Weiter", "Office_Speaker_Playback", PlayPauseType.PLAY), //
                commandIn("gLivingRoom", "Nächster", "LivingRoom_Receiver_Playback", NextPreviousType.NEXT), //
                commandIn("gOffice", "Zurück", "Office_Speaker_Playback", NextPreviousType.PREVIOUS), //
                commandIn("gKitchen", "Lauter", "Kitchen_Speaker_Volume", QuantityType.valueOf("26 %")), //
                commandIn("gLivingRoom", "Leiser", "LivingRoom_Receiver_Volume", QuantityType.valueOf("24 %")), //
                commandIn("gBedroom", "Mach es wärmer", "Bedroom_HVAC_TemperatureSet", QuantityType.valueOf("21.5 °C")), //
                commandIn("gCellar", "Kälter", "Cellar_HVAC_TemperatureSet", QuantityType.valueOf("19.5 °C")));
    }

    @Override
    protected List<QueryCase> queryCases() {
        return List.of( //
                // Climate
                query("Wie ist die Temperatur im Büro?", "19,6 °C"), //
                query("Wie ist die Temperatur im Schlafzimmer?", "21,0 °C"), //
                query("Wie warm ist es im Wohnzimmer?", "20,3 °C"), //
                query("Wie warm ist es in der Küche?", "20,7 °C"), //
                query("Wie ist die Temperatur draußen?", "8,7 °C"), //
                query("Wie hoch ist die Luftfeuchtigkeit?", "95 %"), //
                query("Wie hoch ist die Außentemperatur?", "8,7 °C"), //
                query("Wie hoch ist die Windgeschwindigkeit?", "Windspeed is"), //
                query("Ist die Heizung im Bad an?", "Heating is on"), //
                query("Wie ist die Temperatur im Bad?", "19,0 °C"), //
                query("Wie warm ist es im Gästezimmer?", "21,2 °C"), //
                query("Wie ist die Temperatur im Keller?", "21,3 °C"), //
                query("Wie warm ist es in der Toilette?", "20,5 °C"), //
                query("Ist die Heizung im Wohnzimmer an?", "Heating is on"), //
                query("Ist die Heizung im Büro an?", "Heating is off"), //
                query("Ist die Klimaanlage im Schlafzimmer an?", "AC is on"), //
                query("Wie ist die Temperatur in der Küche?", "20,7 °C"), //
                query("Wie warm ist es im Schlafzimmer?", "21,0 °C"), //
                // Windows and doors
                query("Ist das Fenster im Gästezimmer offen?", "Guestroom Window is open"), //
                query("Ist das Fenster im Büro offen?", "Office Window is open"), //
                query("Kannst du mir sagen, ob das Fenster im Büro offen ist", "Office Window is open"), //
                query("Ist das Küchenfenster geschlossen?", "Kitchen Window is closed"), //
                query("Ist die Haustür geschlossen?", "Front Door is closed"), //
                query("Ist die Garagentür offen?", "Garage Door is open"), //
                query("Ist die Haustür abgeschlossen?", "Front Door Lock is unlocked"), //
                query("Ist das Fenster im Wohnzimmer offen?", "Living Room Window is closed"), //
                query("Ist das Fenster im Bad geschlossen?", "Bathroom Window is closed"), //
                query("Ist das Fenster im Schlafzimmer offen?", "Master Bedroom Window is closed"), //
                query("Ist die Garagentür abgeschlossen?", "Garage Door Lock is unlocked"), //
                // Media
                query("Wie laut ist der Lautsprecher in der Küche?", "25 %"), //
                query("Welches Lied läuft in der Küche?", "Can' Hold Us"), //
                query("Wer ist der Interpret im Büro?", "Alan Walker"), //
                query("Welches Lied läuft im Wohnzimmer?", "In the Air Tonight"), //
                query("Wer ist der Interpret im Wohnzimmer?", "Phil Collins"), //
                query("Welches Album läuft in der Küche?", "The Heist"), //
                query("Wie laut ist der Receiver im Wohnzimmer?", "25 %"), //
                // Lights
                query("Ist das Regallicht in der Küche an?", "Kitchen Shelf Light is ON"), //
                query("Ist das Licht in der Garage an?", "Garage Light is OFF"), //
                // Synonyms
                query("Ist die Leselampe an?", "Office Desk Light is ON"), //
                query("Wie warm ist es in der Stube?", "20,3 °C"), //
                // Energy and moon
                // The test runtime lacks a currency provider, so the tariff state stays unavailable
                query("Wie hoch ist der Stromtarif?", "Electricity Tariff is"), //
                query("Wie ist der Ladestand der Batterie?", "0 %"), //
                query("Wie hoch ist die Netzleistung?", "Grid Power is 365 W"), //
                query("Wie hoch ist die Tagesproduktion?", "6,94 kWh"), //
                query("Wann ist Sonnenuntergang?", "Sunset Time is"), //
                query("Welche Mondphase haben wir?", "Waxing gibbous"), //
                query("Ist die Haustür offen?", "Front Door is closed"), //
                query("Wie laut ist der Lautsprecher im Büro?", "25 %"), //
                query("Wie hoch ist die Batterieleistung?", "Battery Power is 0"), //
                query("Welches Lied läuft im Büro?", "Sorry"), //
                query("Wann ist Sonnenaufgang?", "Sunrise Time is"), //
                query("Wer ist der Interpret in der Küche?", "Macklemore"), //
                // Speaker's location
                queryIn("gKitchen", "Wie ist die Temperatur?", "20,7 °C"), //
                queryIn("gBathroom", "Wie warm ist es?", "19,0 °C"));
    }

    @Override
    protected List<RejectCase> rejectCases() {
        return List.of( //
                // Requests to lock or unlock that do not name exactly one lock, or say more
                reject("Schließe das Auto ab"), //
                reject("Schalte das Schloss der Autotür aus"), //
                reject("Schalte das Schloss aus"), //
                reject("Schließe die Autotür auf"), //
                reject("Schließe die Tür auf"), //
                reject("Schließ ab"), //
                reject("Schließe das Licht in der Garage ab"), //
                reject("Schließe die Haustür nicht auf"), //
                reject("Ich habe vergessen, die Haustür aufzuschließen"), //
                reject("Entriegele die Haustür um 8 Uhr"), //
                reject("Entriegele die Haustür in zehn Minuten"), //
                reject("Entriegele die Haustür des Nachbarn"), //
                reject("Hast du die Haustür aufgeschlossen?"), //
                // Statements about a condition instead of a request
                reject("Es ist zu dunkel in der Küche"), //
                reject("Der Rollladen in der Küche ist offen"), //
                // Items that differ by a single digit or letter
                reject("Schalte Steckdose 3 ein"), //
                reject("Schalte Steckdose C ein"), //
                // Requests that are negated, restricted, deferred or conditional
                reject("Mach den Rollladen in der Küche nicht auf"), //
                reject("Schalte das Licht in der Küche nicht aus"), //
                reject("Schalte alle Lichter außer dem in der Küche aus"), //
                reject("Schalte das Licht in der Küche in zehn Minuten aus"), //
                reject("Mir ist kalt im Wohnzimmer"), //
                reject("Das Licht in der Küche ist kaputt"), //
                reject("Die Musik ist zu laut"), //
                reject("Im Schlafzimmer ist es zu hell"), //
                reject("Ich gehe jetzt schlafen"), //
                reject("Es wird kalt"), //
                reject("Im Büro ist es zu warm"), //
                reject("Der Rollladen quietscht"), //
                reject("Ich bin zu Hause"), //
                reject("Die Heizung macht komische Geräusche"), //
                reject("Das Wohnzimmer sieht schön aus"), //
                reject("Es regnet draußen"), //
                reject("Mir ist langweilig"), //
                reject("Die Küche ist dreckig"), //
                // Requests outside the smart home domain
                reject("Erzähl mir einen Witz"), //
                reject("Wie spät ist es?"), //
                reject("Wie spät ist es in New York?"), //
                reject("Bestelle eine Pizza"), //
                reject("Wer ist der Präsident von Frankreich?"), //
                reject("Ich habe Hunger"), //
                reject("Mach mir einen Kaffee"), //
                reject("Ruf Mama an"), //
                reject("Wie wird das Wetter morgen?"), //
                reject("Guten Morgen"), //
                reject("Was ist die Hauptstadt von Deutschland?"), //
                reject("Wie ist der Verkehr zur Arbeit?"), //
                reject("Erzähl mir eine Geschichte"), //
                reject("Stelle einen Wecker für 7 Uhr"), //
                reject("Starte einen Timer für 10 Minuten"), //
                reject("Setze Eier auf die Einkaufsliste"), //
                reject("Was steht heute in meinem Kalender?"), //
                reject("Wer hat das Fußballspiel gewonnen?"), //
                reject("Wie backe ich Brot?"), //
                reject("Gute Nacht"), //
                reject("Was ist der Sinn des Lebens?"), //
                reject("Navigiere zur nächsten Tankstelle"), //
                reject("Starte das Auto"), //
                reject("Lies meine E-Mails vor"), //
                reject("Übersetze Hallo ins Englische"), //
                reject("Schreib eine Nachricht an Peter"), //
                reject("Buche einen Flug nach Paris"), //
                // General knowledge questions about people, buildings, places, and nature
                reject("Wie hoch ist der Eiffelturm?"), //
                reject("Wann wurde die Berliner Mauer gebaut?"), //
                reject("Wer hat die Glühbirne erfunden?"), //
                reject("Wie viele Menschen leben in Berlin?"), //
                reject("Wie warm ist die Sonne?"), //
                reject("Wie hoch ist die Temperatur auf dem Mars?"), //
                reject("Wie alt ist der Mond?"), //
                reject("Wie schnell ist das Licht?"), //
                reject("Wer ist der Bundeskanzler?"), //
                reject("Wie viel Strom erzeugt ein Atomkraftwerk?"), //
                reject("Welcher Planet ist der Sonne am nächsten?"), //
                reject("Wann öffnet das Museum?"), //
                reject("Ist der Kölner Dom offen?"), //
                reject("Wer wohnt im Weißen Haus?"), //
                reject("Wie lang ist der Rhein?"), //
                reject("Wer hat Faust geschrieben?"), //
                reject("Wie viel Energie produziert die Sonne?"), //
                reject("Wie hoch ist die Luftfeuchtigkeit in der Sahara?"), //
                reject("Wie warm ist es in der Wüste?"), //
                reject("Wie stark ist der Wind auf dem Mount Everest?"), //
                reject("Wie hoch ist die Zugspitze?"), //
                reject("Wann wurde das Kolosseum gebaut?"), //
                reject("Wer hat die Mona Lisa gemalt?"), //
                reject("Wie viele Menschen leben in Paris?"), //
                reject("Wie kalt ist es am Nordpol?"), //
                reject("Wie warm ist der Pazifik?"), //
                reject("Wie heiß ist Lava?"), //
                reject("Wie hoch ist die Luftfeuchtigkeit in London?"), //
                reject("Wie schnell ist ein Gepard?"), //
                reject("Wer hat die Elektrizität entdeckt?"), //
                reject("Wann geht in Tokio die Sonne unter?"), //
                reject("Ist das Brandenburger Tor offen?"), //
                reject("Wer wohnt im Buckingham Palast?"), //
                reject("Wie tief ist das Meer?"), //
                reject("Wie laut ist ein Düsenjet?"), //
                reject("Wann war die Mondlandung?"), //
                reject("Was ist die Hauptstadt von Italien?"), //
                reject("Wie hell ist der Mond?"), //
                // General knowledge with an "all" quantifier
                reject("Wie warm sind alle Planeten?"), //
                reject("Wie viel Strom erzeugen alle Kraftwerke?"), //
                reject("Wie hoch sind alle Berge?"), //
                reject("Wie warm sind alle Ozeane?"), //
                // Devices that do not exist
                reject("Schalte den Fernseher ein"), //
                reject("Schalte den Fernseher im Schlafzimmer ein"), //
                reject("Was kommt heute im Fernsehen?"), //
                reject("Schalte die Spülmaschine ein"), //
                reject("Spiele Bohemian Rhapsody"), //
                reject("Spiel Taylor Swift auf dem Lautsprecher in der Küche"), //
                reject("Spiel Musik von Taylor Swift im Büro"), //
                reject("Spiel Taylor Swift auf allen Lautsprechern"), //
                reject("Spiel Top Hits auf allen Lautsprechern"), //
                reject("Spiel Morning Jazz im Büro"), //
                reject("Starte den Staubsauger"), //
                reject("Stell den Backofen auf 200 Grad"), //
                reject("Öffne die Garagentür"), //
                reject("Schalte das Licht auf dem Dachboden ein"), //
                reject("Schalte die Kaffeemaschine ein"), //
                reject("Schalte die Waschmaschine ein"), //
                reject("Öffne den Kühlschrank"), //
                reject("Schalte den Rasensprenger ein"), //
                reject("Öffne das Tor"), //
                reject("Schalte den Ventilator ein"), //
                reject("Starte den Mähroboter"), //
                reject("Schalte das Licht im Garten ein"), //
                reject("Schalte den Fernseher im Wohnzimmer ein"), //
                reject("Spiele Musik im Schlafzimmer"), //
                // Missing targets
                reject("Hallo"), //
                reject("Und wieder an"), //
                reject("Und wieder aus"), //
                reject("Danke"), //
                rejectWithoutLocation("Licht"), //
                reject("Schalte es aus"), //
                reject("Erhöhe die Helligkeit"), //
                reject("Schalte ein"), //
                reject("Öffnen"), //
                reject("Stell es auf 50 Prozent"), //
                rejectWithoutLocation("Mach es heller"), //
                rejectWithoutLocation("Lauter"), //
                rejectWithoutLocation("Nächster Titel"), //
                // Ambiguous targets
                reject("Mach das Licht in der Küche an"), //
                reject("Mach das Licht im Büro an"), //
                reject("Schalte die Heizung im Flur aus"), //
                rejectWithoutLocation("Schalte die Heizung aus"), //
                rejectWithoutLocation("Schalte die Heizung hier aus"), //
                reject("Mach das Licht im Kinderzimmer an"), //
                rejectWithoutLocation("Öffne den Rollladen"), //
                rejectWithoutLocation("Schalte die Klimaanlage ein"), //
                rejectWithoutLocation("Pausiere die Musik"), //
                reject("Schalte die Heizung im Flur ein"), //
                // Semantic tags shared by several locations: four corridors, and the bathroom and the toilet
                reject("Schalte das Licht im Flur ein"), //
                reject("Schalte das Licht im Gäste WC ein"), //
                // A synonym does not move an item to another location
                reject("Schalte die Leselampe in der Küche ein"), //
                // Short commands need the speaker's location
                rejectWithoutLocation("Licht an"), //
                rejectWithoutLocation("Licht aus"), //
                rejectWithoutLocation("Stopp"), //
                rejectWithoutLocation("Pause"), //
                rejectWithoutLocation("Weiter"), //
                rejectWithoutLocation("Nächster"), //
                rejectWithoutLocation("Zurück"), //
                rejectWithoutLocation("Leiser"), //
                rejectWithoutLocation("Heller"), //
                rejectWithoutLocation("Licht dimmen"), //
                rejectWithoutLocation("Licht 30 Prozent"), //
                rejectWithoutLocation("Mach es wärmer"), //
                rejectWithoutLocation("Kälter"));
    }
}
