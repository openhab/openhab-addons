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
package org.openhab.binding.tedee.internal.handler;

import java.time.LocalDateTime;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.openhab.core.automation.Visibility;
import org.openhab.core.automation.annotation.ActionInput;
import org.openhab.core.automation.annotation.ActionOutput;
import org.openhab.core.automation.annotation.RuleAction;
import org.openhab.core.thing.binding.ThingActions;
import org.openhab.core.thing.binding.ThingActionsScope;
import org.openhab.core.thing.binding.ThingHandler;
import org.osgi.service.component.annotations.Component;
import org.osgi.service.component.annotations.ServiceScope;

/**
 * Provides the Thing actions of a Tedee lock.
 *
 * <p>
 * PINs are managed through actions rather than through Item commands, because every Item command is published on
 * the event bus and recorded in the event log.
 *
 * @author Alexander Goll - Initial contribution
 * @author Alexander Goll - PIN list and deletion, date inputs
 */
@Component(scope = ServiceScope.PROTOTYPE, service = TedeeLockActions.class)
@ThingActionsScope(name = "tedee")
@NonNullByDefault
public class TedeeLockActions implements ThingActions {

    private static final String HANDLER_UNAVAILABLE = "ERROR: the lock handler is not available";

    private @Nullable TedeeLockHandler handler;

    @Override
    public void setThingHandler(@Nullable ThingHandler handler) {
        this.handler = handler instanceof TedeeLockHandler lockHandler ? lockHandler : null;
    }

    @Override
    public @Nullable ThingHandler getThingHandler() {
        return handler;
    }

    /**
     * Creates a PIN that is valid at any time.
     *
     * @param pin the PIN, 5 to 8 digits
     * @param alias the name of the PIN
     * @return {@code CREATED}, or a message starting with {@code ERROR:} that gives the reason
     */
    @RuleAction(label = "@text/action.create-pin.label", description = "@text/action.create-pin.description")
    public @ActionOutput(label = "@text/action.create-pin.output.label", type = "java.lang.String") String createPin(
            @ActionInput(name = "pin", label = "@text/action.create-pin.pin.label", description = "@text/action.create-pin.pin.description", required = true) @Nullable String pin,
            @ActionInput(name = "alias", label = "@text/action.create-pin.alias.label", description = "@text/action.create-pin.alias.description") @Nullable String alias) {
        return createPin(pin, alias, null, null, null, null, null);
    }

    /**
     * Creates a PIN that is only valid within an access window. Omitted or empty values are not limited.
     *
     * @param pin the PIN, 5 to 8 digits
     * @param alias the name of the PIN
     * @param startDate the ISO-8601 start of the validity, such as {@code 2026-01-01T08:00}
     * @param endDate the ISO-8601 end of the validity
     * @param dayStartTime the daily start time, such as {@code 08:00}
     * @param dayEndTime the daily end time, such as {@code 18:00}
     * @param weekdays the comma-separated day numbers from 1 (Monday) to 7 (Sunday), such as {@code 1,2,5}
     * @return {@code CREATED}, or a message starting with {@code ERROR:} that gives the reason
     */
    @RuleAction(label = "@text/action.create-pin-window-text.label", description = "@text/action.create-pin-window-text.description", visibility = Visibility.EXPERT)
    public @ActionOutput(label = "@text/action.create-pin.output.label", type = "java.lang.String") String createPin(
            @ActionInput(name = "pin", label = "@text/action.create-pin.pin.label", description = "@text/action.create-pin.pin.description", required = true) @Nullable String pin,
            @ActionInput(name = "alias", label = "@text/action.create-pin.alias.label", description = "@text/action.create-pin.alias.description") @Nullable String alias,
            @ActionInput(name = "startDate", label = "@text/action.create-pin.start-date.label", description = "@text/action.create-pin.start-date.description") @Nullable String startDate,
            @ActionInput(name = "endDate", label = "@text/action.create-pin.end-date.label", description = "@text/action.create-pin.end-date.description") @Nullable String endDate,
            @ActionInput(name = "dayStartTime", label = "@text/action.create-pin.day-start-time.label", description = "@text/action.create-pin.day-start-time.description") @Nullable String dayStartTime,
            @ActionInput(name = "dayEndTime", label = "@text/action.create-pin.day-end-time.label", description = "@text/action.create-pin.day-end-time.description") @Nullable String dayEndTime,
            @ActionInput(name = "weekdays", label = "@text/action.create-pin.weekdays.label", description = "@text/action.create-pin.weekdays.description") @Nullable String weekdays) {
        TedeeLockHandler lockHandler = handler;
        if (lockHandler == null) {
            return HANDLER_UNAVAILABLE;
        }
        return lockHandler.createPin(pin, alias, startDate, endDate, dayStartTime, dayEndTime, weekdays);
    }

    /**
     * Creates a PIN that is only valid within an access window. Unlike the text variant, its input types let the UI
     * offer date pickers. Omitted values are not limited.
     *
     * <p>
     * The daily times remain text: openHAB drops typed inputs that it cannot parse, such as {@code 8:00}, which would
     * silently create a PIN without that limit.
     *
     * @param pin the PIN, 5 to 8 digits
     * @param alias the name of the PIN
     * @param startDate the start of the validity in the openHAB time zone
     * @param endDate the end of the validity in the openHAB time zone
     * @param dayStartTime the daily start time
     * @param dayEndTime the daily end time
     * @param weekdays the comma-separated day numbers from 1 (Monday) to 7 (Sunday), such as {@code 1,2,5}
     * @return {@code CREATED}, or a message starting with {@code ERROR:} that gives the reason
     */
    @RuleAction(label = "@text/action.create-pin-window.label", description = "@text/action.create-pin-window.description")
    public @ActionOutput(label = "@text/action.create-pin.output.label", type = "java.lang.String") String createPinWithAccessWindow(
            @ActionInput(name = "pin", label = "@text/action.create-pin.pin.label", description = "@text/action.create-pin.pin.description", required = true) @Nullable String pin,
            @ActionInput(name = "alias", label = "@text/action.create-pin.alias.label", description = "@text/action.create-pin.alias.description") @Nullable String alias,
            @ActionInput(name = "startDate", label = "@text/action.create-pin.start-date.label", description = "@text/action.create-pin-window.start-date.description") @Nullable LocalDateTime startDate,
            @ActionInput(name = "endDate", label = "@text/action.create-pin.end-date.label", description = "@text/action.create-pin-window.end-date.description") @Nullable LocalDateTime endDate,
            @ActionInput(name = "dayStartTime", label = "@text/action.create-pin.day-start-time.label", description = "@text/action.create-pin.day-start-time.description") @Nullable String dayStartTime,
            @ActionInput(name = "dayEndTime", label = "@text/action.create-pin.day-end-time.label", description = "@text/action.create-pin.day-end-time.description") @Nullable String dayEndTime,
            @ActionInput(name = "weekdays", label = "@text/action.create-pin.weekdays.label", description = "@text/action.create-pin.weekdays.description") @Nullable String weekdays) {
        return createPin(pin, alias, text(startDate), text(endDate), dayStartTime, dayEndTime, weekdays);
    }

    /**
     * Lists the PINs on the lock without their codes.
     *
     * @return the IDs and names such as {@code 1: Cleaner, 2: Guest}, {@code NONE}, or a message starting with
     *         {@code ERROR:} that gives the reason
     */
    @RuleAction(label = "@text/action.list-pins.label", description = "@text/action.list-pins.description")
    public @ActionOutput(label = "@text/action.list-pins.output.label", type = "java.lang.String") String listPins() {
        TedeeLockHandler lockHandler = handler;
        return lockHandler == null ? HANDLER_UNAVAILABLE : lockHandler.listPins();
    }

    /**
     * Deletes a PIN from the lock.
     *
     * @param pinId the PIN ID as reported by {@link #listPins()}
     * @return {@code DELETED}, or a message starting with {@code ERROR:} that gives the reason
     */
    @RuleAction(label = "@text/action.delete-pin.label", description = "@text/action.delete-pin.description")
    public @ActionOutput(label = "@text/action.create-pin.output.label", type = "java.lang.String") String deletePin(
            @ActionInput(name = "pinId", label = "@text/action.delete-pin.pin-id.label", description = "@text/action.delete-pin.pin-id.description", required = true) @Nullable Integer pinId) {
        TedeeLockHandler lockHandler = handler;
        return lockHandler == null ? HANDLER_UNAVAILABLE : lockHandler.deletePin(pinId);
    }

    private static @Nullable String text(@Nullable LocalDateTime value) {
        return value == null ? null : value.toString();
    }

    /**
     * Rules DSL entry point for {@link #createPin(String, String)}: {@code getActions} returns {@link ThingActions},
     * so the DSL resolves only static methods taking it.
     *
     * @param actions the Thing actions of a Tedee lock
     * @param pin the PIN, 5 to 8 digits
     * @param alias the name of the PIN
     * @return {@code CREATED}, or a message starting with {@code ERROR:} that gives the reason
     */
    public static String createPin(ThingActions actions, @Nullable String pin, @Nullable String alias) {
        return ((TedeeLockActions) actions).createPin(pin, alias);
    }

    /**
     * Rules DSL entry point for {@link #createPin(String, String, String, String, String, String, String)}.
     *
     * @param actions the Thing actions of a Tedee lock
     * @param pin the PIN, 5 to 8 digits
     * @param alias the name of the PIN
     * @param startDate the ISO-8601 start of the validity
     * @param endDate the ISO-8601 end of the validity
     * @param dayStartTime the daily start time
     * @param dayEndTime the daily end time
     * @param weekdays the comma-separated day numbers from 1 (Monday) to 7 (Sunday)
     * @return {@code CREATED}, or a message starting with {@code ERROR:} that gives the reason
     */
    public static String createPin(ThingActions actions, @Nullable String pin, @Nullable String alias,
            @Nullable String startDate, @Nullable String endDate, @Nullable String dayStartTime,
            @Nullable String dayEndTime, @Nullable String weekdays) {
        return ((TedeeLockActions) actions).createPin(pin, alias, startDate, endDate, dayStartTime, dayEndTime,
                weekdays);
    }

    /**
     * Rules DSL entry point for {@link #listPins()}.
     *
     * @param actions the Thing actions of a Tedee lock
     * @return the IDs and names, {@code NONE}, or a message starting with {@code ERROR:} that gives the reason
     */
    public static String listPins(ThingActions actions) {
        return ((TedeeLockActions) actions).listPins();
    }

    /**
     * Rules DSL entry point for {@link #deletePin(Integer)}.
     *
     * @param actions the Thing actions of a Tedee lock
     * @param pinId the PIN ID as reported by {@link #listPins(ThingActions)}
     * @return {@code DELETED}, or a message starting with {@code ERROR:} that gives the reason
     */
    public static String deletePin(ThingActions actions, @Nullable Integer pinId) {
        return ((TedeeLockActions) actions).deletePin(pinId);
    }
}
