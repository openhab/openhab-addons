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

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.openhab.binding.moonraker.internal.handler.PrinterHandler;
import org.openhab.core.automation.annotation.ActionInput;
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
    public void startPrint(
            @ActionInput(name = "filename", label = "@text/action.startPrint.filename.label", description = "@text/action.startPrint.filename.description") String filename) {
        printer().startPrint(filename);
    }

    public static void startPrint(@Nullable ThingActions actions, String filename) {
        requireActions(actions).startPrint(filename);
    }

    @RuleAction(label = "@text/action.cancelPrint.label", description = "@text/action.cancelPrint.description")
    public void cancelPrint() {
        printer().printControl("CANCEL");
    }

    public static void cancelPrint(@Nullable ThingActions actions) {
        requireActions(actions).cancelPrint();
    }

    @RuleAction(label = "@text/action.pausePrint.label", description = "@text/action.pausePrint.description")
    public void pausePrint() {
        printer().printControl("PAUSE");
    }

    public static void pausePrint(@Nullable ThingActions actions) {
        requireActions(actions).pausePrint();
    }

    @RuleAction(label = "@text/action.resumePrint.label", description = "@text/action.resumePrint.description")
    public void resumePrint() {
        printer().printControl("RESUME");
    }

    public static void resumePrint(@Nullable ThingActions actions) {
        requireActions(actions).resumePrint();
    }

    @RuleAction(label = "@text/action.homeAll.label", description = "@text/action.homeAll.description")
    public void homeAll() {
        printer().home(null);
    }

    public static void homeAll(@Nullable ThingActions actions) {
        requireActions(actions).homeAll();
    }

    @RuleAction(label = "@text/action.homeAxis.label", description = "@text/action.homeAxis.description")
    public void homeAxis(
            @ActionInput(name = "axis", label = "@text/action.homeAxis.axis.label", description = "@text/action.homeAxis.axis.description") String axis) {
        printer().home(axis);
    }

    public static void homeAxis(@Nullable ThingActions actions, String axis) {
        requireActions(actions).homeAxis(axis);
    }

    @RuleAction(label = "@text/action.moveAxis.label", description = "@text/action.moveAxis.description")
    public void moveAxis(
            @ActionInput(name = "axis", label = "@text/action.moveAxis.axis.label", description = "@text/action.moveAxis.axis.description") String axis,
            @ActionInput(name = "distance", label = "@text/action.moveAxis.distance.label", description = "@text/action.moveAxis.distance.description") double distance,
            @ActionInput(name = "speed", label = "@text/action.moveAxis.speed.label", description = "@text/action.moveAxis.speed.description") double speed) {
        printer().move(axis, distance, speed, true);
    }

    public static void moveAxis(@Nullable ThingActions actions, String axis, double distance, double speed) {
        requireActions(actions).moveAxis(axis, distance, speed);
    }

    @RuleAction(label = "@text/action.moveAxisTo.label", description = "@text/action.moveAxisTo.description")
    public void moveAxisTo(
            @ActionInput(name = "axis", label = "@text/action.moveAxisTo.axis.label", description = "@text/action.moveAxisTo.axis.description") String axis,
            @ActionInput(name = "position", label = "@text/action.moveAxisTo.position.label", description = "@text/action.moveAxisTo.position.description") double position,
            @ActionInput(name = "speed", label = "@text/action.moveAxisTo.speed.label", description = "@text/action.moveAxisTo.speed.description") double speed) {
        printer().move(axis, position, speed, false);
    }

    public static void moveAxisTo(@Nullable ThingActions actions, String axis, double position, double speed) {
        requireActions(actions).moveAxisTo(axis, position, speed);
    }

    @RuleAction(label = "@text/action.setExtruderTemperature.label", description = "@text/action.setExtruderTemperature.description")
    public void setExtruderTemperature(
            @ActionInput(name = "extruder", label = "@text/action.setExtruderTemperature.extruder.label", description = "@text/action.setExtruderTemperature.extruder.description") int extruder,
            @ActionInput(name = "temperature", label = "@text/action.setExtruderTemperature.temperature.label", description = "@text/action.setExtruderTemperature.temperature.description") double temperature) {
        printer().setHeater(extruder == 0 ? "extruder" : "extruder" + extruder, temperature);
    }

    public static void setExtruderTemperature(@Nullable ThingActions actions, int extruder, double temperature) {
        requireActions(actions).setExtruderTemperature(extruder, temperature);
    }

    @RuleAction(label = "@text/action.setBedTemperature.label", description = "@text/action.setBedTemperature.description")
    public void setBedTemperature(
            @ActionInput(name = "temperature", label = "@text/action.setBedTemperature.temperature.label", description = "@text/action.setBedTemperature.temperature.description") double temperature) {
        printer().setHeater("heater_bed", temperature);
    }

    public static void setBedTemperature(@Nullable ThingActions actions, double temperature) {
        requireActions(actions).setBedTemperature(temperature);
    }

    @RuleAction(label = "@text/action.turnOffHeaters.label", description = "@text/action.turnOffHeaters.description")
    public void turnOffHeaters() {
        printer().turnOffHeaters();
    }

    public static void turnOffHeaters(@Nullable ThingActions actions) {
        requireActions(actions).turnOffHeaters();
    }

    @RuleAction(label = "@text/action.setFanSpeed.label", description = "@text/action.setFanSpeed.description")
    public void setFanSpeed(
            @ActionInput(name = "percentage", label = "@text/action.setFanSpeed.percentage.label", description = "@text/action.setFanSpeed.percentage.description") int percentage) {
        printer().setFan("fan", percentage);
    }

    public static void setFanSpeed(@Nullable ThingActions actions, int percentage) {
        requireActions(actions).setFanSpeed(percentage);
    }

    @RuleAction(label = "@text/action.setSpeedFactor.label", description = "@text/action.setSpeedFactor.description")
    public void setSpeedFactor(
            @ActionInput(name = "percentage", label = "@text/action.setSpeedFactor.percentage.label", description = "@text/action.setSpeedFactor.percentage.description") int percentage) {
        printer().setSpeedFactor(percentage);
    }

    public static void setSpeedFactor(@Nullable ThingActions actions, int percentage) {
        requireActions(actions).setSpeedFactor(percentage);
    }

    @RuleAction(label = "@text/action.setExtrusionFactor.label", description = "@text/action.setExtrusionFactor.description")
    public void setExtrusionFactor(
            @ActionInput(name = "percentage", label = "@text/action.setExtrusionFactor.percentage.label", description = "@text/action.setExtrusionFactor.percentage.description") int percentage) {
        printer().setExtrusionFactor(percentage);
    }

    public static void setExtrusionFactor(@Nullable ThingActions actions, int percentage) {
        requireActions(actions).setExtrusionFactor(percentage);
    }

    @RuleAction(label = "@text/action.refresh.label", description = "@text/action.refresh.description")
    public void refresh() {
        printer().refresh();
    }

    public static void refresh(@Nullable ThingActions actions) {
        requireActions(actions).refresh();
    }

    private static PrinterActions requireActions(@Nullable ThingActions actions) {
        if (actions instanceof PrinterActions printer) {
            return printer;
        }
        throw new IllegalArgumentException("Expected Moonraker Thing actions");
    }
}
