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
package org.openhab.binding.moonraker.internal.action;

import static org.openhab.binding.moonraker.internal.MoonrakerBindingConstants.BINDING_ID;

import java.util.Locale;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.openhab.binding.moonraker.internal.handler.PrinterHandler;
import org.openhab.core.automation.annotation.ActionInput;
import org.openhab.core.automation.annotation.ActionOutput;
import org.openhab.core.automation.annotation.ActionOutputs;
import org.openhab.core.automation.annotation.RuleAction;
import org.openhab.core.thing.binding.ThingActions;
import org.openhab.core.thing.binding.ThingActionsScope;
import org.openhab.core.thing.binding.ThingHandler;

/**
 * Moonraker Thing actions and Rules DSL wrappers.
 *
 * @author Martin Grześlowski - Initial contribution
 */
@ThingActionsScope(name = BINDING_ID)
@NonNullByDefault
public final class PrinterActions implements ThingActions {
    private volatile @Nullable PrinterHandler handler;

    @Override
    public void setThingHandler(@Nullable ThingHandler handler) {
        this.handler = (PrinterHandler) handler;
    }

    @Override
    public @Nullable ThingHandler getThingHandler() {
        return handler;
    }

    private PrinterHandler printer() {
        PrinterHandler printer = handler;
        if (printer == null) {
            throw new IllegalStateException("Moonraker printer is unavailable");
        }
        return printer;
    }

    @RuleAction(label = "@text/action.startPrint.label", description = "@text/action.startPrint.description")
    @ActionOutputs({ @ActionOutput(name = "result", type = "java.lang.String", label = "@text/action.result.label") })
    public String startPrint(
            @ActionInput(name = "filename", label = "@text/action.startPrint.filename.label", description = "@text/action.startPrint.filename.description") String filename) {
        PrinterHandler printer = printer();
        printer.startPrint(filename);
        return printer.formatActionResult("startPrint", filename);
    }

    public static String startPrint(@Nullable ThingActions actions, String filename) {
        return requireActions(actions).startPrint(filename);
    }

    @RuleAction(label = "@text/action.cancelPrint.label", description = "@text/action.cancelPrint.description")
    @ActionOutputs({ @ActionOutput(name = "result", type = "java.lang.String", label = "@text/action.result.label") })
    public String cancelPrint() {
        PrinterHandler printer = printer();
        printer.printControl("CANCEL");
        return printer.formatActionResult("cancelPrint");
    }

    public static String cancelPrint(@Nullable ThingActions actions) {
        return requireActions(actions).cancelPrint();
    }

    @RuleAction(label = "@text/action.pausePrint.label", description = "@text/action.pausePrint.description")
    @ActionOutputs({ @ActionOutput(name = "result", type = "java.lang.String", label = "@text/action.result.label") })
    public String pausePrint() {
        PrinterHandler printer = printer();
        printer.printControl("PAUSE");
        return printer.formatActionResult("pausePrint");
    }

    public static String pausePrint(@Nullable ThingActions actions) {
        return requireActions(actions).pausePrint();
    }

    @RuleAction(label = "@text/action.resumePrint.label", description = "@text/action.resumePrint.description")
    @ActionOutputs({ @ActionOutput(name = "result", type = "java.lang.String", label = "@text/action.result.label") })
    public String resumePrint() {
        PrinterHandler printer = printer();
        printer.printControl("RESUME");
        return printer.formatActionResult("resumePrint");
    }

    public static String resumePrint(@Nullable ThingActions actions) {
        return requireActions(actions).resumePrint();
    }

    @RuleAction(label = "@text/action.homeAll.label", description = "@text/action.homeAll.description")
    @ActionOutputs({ @ActionOutput(name = "result", type = "java.lang.String", label = "@text/action.result.label") })
    public String homeAll() {
        PrinterHandler printer = printer();
        printer.home(null);
        return printer.formatActionResult("homeAll");
    }

    public static String homeAll(@Nullable ThingActions actions) {
        return requireActions(actions).homeAll();
    }

    @RuleAction(label = "@text/action.homeAxis.label", description = "@text/action.homeAxis.description")
    @ActionOutputs({ @ActionOutput(name = "result", type = "java.lang.String", label = "@text/action.result.label") })
    public String homeAxis(
            @ActionInput(name = "axis", label = "@text/action.homeAxis.axis.label", description = "@text/action.homeAxis.axis.description") String axis) {
        PrinterHandler printer = printer();
        printer.home(axis);
        return printer.formatActionResult("homeAxis", axis.toUpperCase(Locale.ROOT));
    }

    public static String homeAxis(@Nullable ThingActions actions, String axis) {
        return requireActions(actions).homeAxis(axis);
    }

    @RuleAction(label = "@text/action.moveAxis.label", description = "@text/action.moveAxis.description")
    @ActionOutputs({ @ActionOutput(name = "result", type = "java.lang.String", label = "@text/action.result.label") })
    public String moveAxis(
            @ActionInput(name = "axis", label = "@text/action.moveAxis.axis.label", description = "@text/action.moveAxis.axis.description") String axis,
            @ActionInput(name = "distance", label = "@text/action.moveAxis.distance.label", description = "@text/action.moveAxis.distance.description") double distance,
            @ActionInput(name = "speed", label = "@text/action.moveAxis.speed.label", description = "@text/action.moveAxis.speed.description") double speed) {
        PrinterHandler printer = printer();
        printer.move(axis, distance, speed, true);
        return printer.formatActionResult("moveAxis", axis.toUpperCase(Locale.ROOT), distance, speed);
    }

    public static String moveAxis(@Nullable ThingActions actions, String axis, double distance, double speed) {
        return requireActions(actions).moveAxis(axis, distance, speed);
    }

    @RuleAction(label = "@text/action.moveAxisTo.label", description = "@text/action.moveAxisTo.description")
    @ActionOutputs({ @ActionOutput(name = "result", type = "java.lang.String", label = "@text/action.result.label") })
    public String moveAxisTo(
            @ActionInput(name = "axis", label = "@text/action.moveAxisTo.axis.label", description = "@text/action.moveAxisTo.axis.description") String axis,
            @ActionInput(name = "position", label = "@text/action.moveAxisTo.position.label", description = "@text/action.moveAxisTo.position.description") double position,
            @ActionInput(name = "speed", label = "@text/action.moveAxisTo.speed.label", description = "@text/action.moveAxisTo.speed.description") double speed) {
        PrinterHandler printer = printer();
        printer.move(axis, position, speed, false);
        return printer.formatActionResult("moveAxisTo", axis.toUpperCase(Locale.ROOT), position, speed);
    }

    public static String moveAxisTo(@Nullable ThingActions actions, String axis, double position, double speed) {
        return requireActions(actions).moveAxisTo(axis, position, speed);
    }

    @RuleAction(label = "@text/action.setExtruderTemperature.label", description = "@text/action.setExtruderTemperature.description")
    @ActionOutputs({ @ActionOutput(name = "result", type = "java.lang.String", label = "@text/action.result.label") })
    public String setExtruderTemperature(
            @ActionInput(name = "extruder", label = "@text/action.setExtruderTemperature.extruder.label", description = "@text/action.setExtruderTemperature.extruder.description") int extruder,
            @ActionInput(name = "temperature", label = "@text/action.setExtruderTemperature.temperature.label", description = "@text/action.setExtruderTemperature.temperature.description") double temperature) {
        PrinterHandler printer = printer();
        printer.setHeater(extruder == 0 ? "extruder" : "extruder" + extruder, temperature);
        return printer.formatActionResult("setExtruderTemperature", extruder, temperature);
    }

    public static String setExtruderTemperature(@Nullable ThingActions actions, int extruder, double temperature) {
        return requireActions(actions).setExtruderTemperature(extruder, temperature);
    }

    @RuleAction(label = "@text/action.setBedTemperature.label", description = "@text/action.setBedTemperature.description")
    @ActionOutputs({ @ActionOutput(name = "result", type = "java.lang.String", label = "@text/action.result.label") })
    public String setBedTemperature(
            @ActionInput(name = "temperature", label = "@text/action.setBedTemperature.temperature.label", description = "@text/action.setBedTemperature.temperature.description") double temperature) {
        PrinterHandler printer = printer();
        printer.setHeater("heater_bed", temperature);
        return printer.formatActionResult("setBedTemperature", temperature);
    }

    public static String setBedTemperature(@Nullable ThingActions actions, double temperature) {
        return requireActions(actions).setBedTemperature(temperature);
    }

    @RuleAction(label = "@text/action.turnOffHeaters.label", description = "@text/action.turnOffHeaters.description")
    @ActionOutputs({ @ActionOutput(name = "result", type = "java.lang.String", label = "@text/action.result.label") })
    public String turnOffHeaters() {
        PrinterHandler printer = printer();
        printer.turnOffHeaters();
        return printer.formatActionResult("turnOffHeaters");
    }

    public static String turnOffHeaters(@Nullable ThingActions actions) {
        return requireActions(actions).turnOffHeaters();
    }

    @RuleAction(label = "@text/action.setFanSpeed.label", description = "@text/action.setFanSpeed.description")
    @ActionOutputs({ @ActionOutput(name = "result", type = "java.lang.String", label = "@text/action.result.label") })
    public String setFanSpeed(
            @ActionInput(name = "percentage", label = "@text/action.setFanSpeed.percentage.label", description = "@text/action.setFanSpeed.percentage.description") int percentage) {
        PrinterHandler printer = printer();
        printer.setFan("fan", percentage);
        return printer.formatActionResult("setFanSpeed", percentage);
    }

    public static String setFanSpeed(@Nullable ThingActions actions, int percentage) {
        return requireActions(actions).setFanSpeed(percentage);
    }

    @RuleAction(label = "@text/action.setSpeedFactor.label", description = "@text/action.setSpeedFactor.description")
    @ActionOutputs({ @ActionOutput(name = "result", type = "java.lang.String", label = "@text/action.result.label") })
    public String setSpeedFactor(
            @ActionInput(name = "percentage", label = "@text/action.setSpeedFactor.percentage.label", description = "@text/action.setSpeedFactor.percentage.description") int percentage) {
        PrinterHandler printer = printer();
        printer.setSpeedFactor(percentage);
        return printer.formatActionResult("setSpeedFactor", percentage);
    }

    public static String setSpeedFactor(@Nullable ThingActions actions, int percentage) {
        return requireActions(actions).setSpeedFactor(percentage);
    }

    @RuleAction(label = "@text/action.setExtrusionFactor.label", description = "@text/action.setExtrusionFactor.description")
    @ActionOutputs({ @ActionOutput(name = "result", type = "java.lang.String", label = "@text/action.result.label") })
    public String setExtrusionFactor(
            @ActionInput(name = "percentage", label = "@text/action.setExtrusionFactor.percentage.label", description = "@text/action.setExtrusionFactor.percentage.description") int percentage) {
        PrinterHandler printer = printer();
        printer.setExtrusionFactor(percentage);
        return printer.formatActionResult("setExtrusionFactor", percentage);
    }

    public static String setExtrusionFactor(@Nullable ThingActions actions, int percentage) {
        return requireActions(actions).setExtrusionFactor(percentage);
    }

    @RuleAction(label = "@text/action.refresh.label", description = "@text/action.refresh.description")
    @ActionOutputs({ @ActionOutput(name = "result", type = "java.lang.String", label = "@text/action.result.label") })
    public String refresh() {
        PrinterHandler printer = printer();
        if (!printer.refresh()) {
            throw new IllegalStateException("Moonraker printer is unavailable");
        }
        return printer.formatActionResult("refresh");
    }

    public static String refresh(@Nullable ThingActions actions) {
        return requireActions(actions).refresh();
    }

    private static PrinterActions requireActions(@Nullable ThingActions actions) {
        if (actions instanceof PrinterActions printer) {
            return printer;
        }
        throw new IllegalArgumentException("Expected Moonraker Thing actions");
    }
}
