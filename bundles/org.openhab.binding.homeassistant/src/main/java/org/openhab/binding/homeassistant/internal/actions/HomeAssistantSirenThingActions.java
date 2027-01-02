/*
 * Copyright (c) 2010-2027 Contributors to the openHAB project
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
package org.openhab.binding.homeassistant.internal.actions;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.openhab.binding.homeassistant.internal.handler.HomeAssistantThingHandler;
import org.openhab.core.automation.annotation.ActionInput;
import org.openhab.core.automation.annotation.RuleAction;
import org.openhab.core.thing.binding.ThingActions;
import org.openhab.core.thing.binding.ThingActionsScope;
import org.openhab.core.thing.binding.ThingHandler;
import org.osgi.service.component.annotations.Component;
import org.osgi.service.component.annotations.ServiceScope;

/**
 * Automation action for turning on MQTT sirens with optional parameters.
 *
 * @author Cody Cutrer - Initial contribution
 */
@Component(scope = ServiceScope.PROTOTYPE, service = HomeAssistantSirenThingActions.class)
@ThingActionsScope(name = "homeassistant-siren")
@NonNullByDefault
public class HomeAssistantSirenThingActions implements ThingActions {
    private @Nullable HomeAssistantThingHandler handler;

    @Override
    public void setThingHandler(@Nullable ThingHandler handler) {
        this.handler = (HomeAssistantThingHandler) handler;
    }

    @Override
    public @Nullable ThingHandler getThingHandler() {
        return handler;
    }

    @RuleAction(label = "@text/turnOnSirenActionLabel", description = "@text/turnOnSirenActionDesc")
    public void turnOnSiren(
            @ActionInput(name = "tone", type = "java.lang.String", label = "@text/turnOnSirenToneLabel", description = "@text/turnOnSirenToneDesc") @Nullable String tone,
            @ActionInput(name = "volume", type = "java.lang.Integer", label = "@text/turnOnSirenVolumeLabel", description = "@text/turnOnSirenVolumeDesc") @Nullable Integer volume,
            @ActionInput(name = "duration", type = "java.lang.Integer", label = "@text/turnOnSirenDurationLabel", description = "@text/turnOnSirenDurationDesc") @Nullable Integer duration,
            @ActionInput(name = "id", type = "java.lang.String", label = "@text/componentIdLabel", description = "@text/componentIdDesc") @Nullable String id) {
        HomeAssistantThingHandler handler = this.handler;
        if (handler == null) {
            throw new IllegalStateException("The siren action has no Thing handler");
        }
        handler.turnOnSiren(tone, volume, duration, id == null || id.isBlank() ? null : id);
    }

    public void turnOnSiren() {
        turnOnSiren((String) null, null, null, null);
    }

    public void turnOnSiren(String tone) {
        turnOnSiren(tone, null, null, null);
    }

    public void turnOnSiren(int volume) {
        turnOnSiren(null, volume, null, null);
    }

    public void turnOnSiren(@Nullable String tone, @Nullable Integer volume) {
        turnOnSiren(tone, volume, null, null);
    }

    public void turnOnSiren(@Nullable String tone, @Nullable Integer volume, @Nullable Integer duration) {
        turnOnSiren(tone, volume, duration, null);
    }

    public static void turnOnSiren(ThingActions actions) {
        ((HomeAssistantSirenThingActions) actions).turnOnSiren();
    }

    public static void turnOnSiren(ThingActions actions, String tone) {
        ((HomeAssistantSirenThingActions) actions).turnOnSiren(tone);
    }

    public static void turnOnSiren(ThingActions actions, int volume) {
        ((HomeAssistantSirenThingActions) actions).turnOnSiren(volume);
    }

    public static void turnOnSiren(ThingActions actions, @Nullable String tone, @Nullable Integer volume) {
        ((HomeAssistantSirenThingActions) actions).turnOnSiren(tone, volume);
    }

    public static void turnOnSiren(ThingActions actions, @Nullable String tone, @Nullable Integer volume,
            @Nullable Integer duration) {
        ((HomeAssistantSirenThingActions) actions).turnOnSiren(tone, volume, duration);
    }

    public static void turnOnSiren(ThingActions actions, @Nullable String tone, @Nullable Integer volume,
            @Nullable Integer duration, @Nullable String id) {
        ((HomeAssistantSirenThingActions) actions).turnOnSiren(tone, volume, duration, id);
    }
}
