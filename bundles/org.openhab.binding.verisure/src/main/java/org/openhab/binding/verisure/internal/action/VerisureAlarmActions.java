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
package org.openhab.binding.verisure.internal.action;

import java.util.Map;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.openhab.binding.verisure.internal.handler.VerisureAlarmThingHandler;
import org.openhab.binding.verisure.internal.session.VerisureSession.MutationResult;
import org.openhab.core.automation.annotation.ActionInput;
import org.openhab.core.automation.annotation.ActionOutput;
import org.openhab.core.automation.annotation.ActionOutputs;
import org.openhab.core.automation.annotation.RuleAction;
import org.openhab.core.thing.binding.ThingActions;
import org.openhab.core.thing.binding.ThingActionsScope;
import org.openhab.core.thing.binding.ThingHandler;
import org.osgi.service.component.annotations.Component;
import org.osgi.service.component.annotations.ServiceScope;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Thing Actions for {@link VerisureAlarmThingHandler} allowing rules and Main UI to arm/disarm with an
 * optional per-call PIN (or fall back to the configured Bridge PIN) and run an arm-readiness check.
 *
 * @author Pauli Anttila - Initial contribution
 */
@Component(scope = ServiceScope.PROTOTYPE, service = VerisureAlarmActions.class)
@ThingActionsScope(name = "verisure")
@NonNullByDefault
public class VerisureAlarmActions implements ThingActions {

    private final Logger logger = LoggerFactory.getLogger(VerisureAlarmActions.class);
    private @Nullable VerisureAlarmThingHandler handler;

    @Override
    public void setThingHandler(@Nullable ThingHandler handler) {
        this.handler = handler instanceof VerisureAlarmThingHandler alarmHandler ? alarmHandler : null;
    }

    @Override
    public @Nullable ThingHandler getThingHandler() {
        return handler;
    }

    public Map<String, Object> armAway() {
        return armAway((@Nullable String) null, Boolean.FALSE);
    }

    public Map<String, Object> armAway(@Nullable String pin) {
        return armAway(pin, Boolean.FALSE);
    }

    @RuleAction(label = "Arm Away", description = "Arm the Verisure alarm in AWAY mode.")
    public @ActionOutputs({ @ActionOutput(name = "success", label = "Success", type = "java.lang.Boolean"),
            @ActionOutput(name = "message", label = "Message", type = "java.lang.String") }) Map<String, Object> armAway(
                    @ActionInput(name = "pin", label = "PIN", description = "Optional PIN code (uses Bridge PIN if omitted)") @Nullable String pin,
                    @ActionInput(name = "forceArm", label = "Force Arm", description = "Optional: arm even if sensors are open/violated (default: false)") @Nullable Boolean forceArm) {
        VerisureAlarmThingHandler alarm = handler;
        if (alarm == null) {
            logger.warn("VerisureAlarmThingHandler is not set; cannot arm away");
            return new MutationResult(false, "Alarm handler is not available").toActionOutputMap();
        }
        boolean force = Boolean.TRUE.equals(forceArm);
        logger.debug("Action 'armAway' invoked on {} (customPinProvided={}, forceArm={})", alarm.getThing().getUID(),
                pin != null && !pin.isBlank(), force);
        return alarm.armAway(pin, force).toActionOutputMap();
    }

    public Map<String, Object> armHome() {
        return armHome((@Nullable String) null, Boolean.FALSE);
    }

    public Map<String, Object> armHome(@Nullable String pin) {
        return armHome(pin, Boolean.FALSE);
    }

    @RuleAction(label = "Arm Home", description = "Arm the Verisure alarm in HOME mode.")
    public @ActionOutputs({ @ActionOutput(name = "success", label = "Success", type = "java.lang.Boolean"),
            @ActionOutput(name = "message", label = "Message", type = "java.lang.String") }) Map<String, Object> armHome(
                    @ActionInput(name = "pin", label = "PIN", description = "Optional PIN code (uses Bridge PIN if omitted)") @Nullable String pin,
                    @ActionInput(name = "forceArm", label = "Force Arm", description = "Optional: arm even if sensors are open/violated (default: false)") @Nullable Boolean forceArm) {
        VerisureAlarmThingHandler alarm = handler;
        if (alarm == null) {
            logger.warn("VerisureAlarmThingHandler is not set; cannot arm home");
            return new MutationResult(false, "Alarm handler is not available").toActionOutputMap();
        }
        boolean force = Boolean.TRUE.equals(forceArm);
        logger.debug("Action 'armHome' invoked on {} (customPinProvided={}, forceArm={})", alarm.getThing().getUID(),
                pin != null && !pin.isBlank(), force);
        return alarm.armHome(pin, force).toActionOutputMap();
    }

    public Map<String, Object> disarm() {
        return disarm((@Nullable String) null);
    }

    @RuleAction(label = "Disarm", description = "Disarm the Verisure alarm.")
    public @ActionOutputs({ @ActionOutput(name = "success", label = "Success", type = "java.lang.Boolean"),
            @ActionOutput(name = "message", label = "Message", type = "java.lang.String") }) Map<String, Object> disarm(
                    @ActionInput(name = "pin", label = "PIN", description = "Optional PIN code (uses Bridge PIN if omitted)") @Nullable String pin) {
        VerisureAlarmThingHandler alarm = handler;
        if (alarm == null) {
            logger.warn("VerisureAlarmThingHandler is not set; cannot disarm");
            return new MutationResult(false, "Alarm handler is not available").toActionOutputMap();
        }
        logger.debug("Action 'disarm' invoked on {} (customPinProvided={})", alarm.getThing().getUID(),
                pin != null && !pin.isBlank());
        return alarm.disarm(pin).toActionOutputMap();
    }

    @RuleAction(label = "Arm Check", description = "Run an arm-state dry run to check whether any sensors currently prevent arming.")
    public @ActionOutput(name = "result", label = "Result", type = "java.lang.String") String armCheck() {
        VerisureAlarmThingHandler alarm = handler;
        if (alarm == null) {
            logger.warn("VerisureAlarmThingHandler is not set; cannot run arm check");
            return "UNAVAILABLE";
        }
        logger.debug("Action 'armCheck' invoked on {}", alarm.getThing().getUID());
        return alarm.performArmCheck();
    }

    public String armCheck(@Nullable String state) {
        return armCheck();
    }

    public static Map<String, Object> armAway(ThingActions actions) {
        return ((VerisureAlarmActions) actions).armAway();
    }

    public static Map<String, Object> armAway(ThingActions actions, @Nullable String pin) {
        return ((VerisureAlarmActions) actions).armAway(pin);
    }

    public static Map<String, Object> armAway(ThingActions actions, @Nullable String pin, @Nullable Boolean forceArm) {
        return ((VerisureAlarmActions) actions).armAway(pin, forceArm);
    }

    public static Map<String, Object> armHome(ThingActions actions) {
        return ((VerisureAlarmActions) actions).armHome();
    }

    public static Map<String, Object> armHome(ThingActions actions, @Nullable String pin) {
        return ((VerisureAlarmActions) actions).armHome(pin);
    }

    public static Map<String, Object> armHome(ThingActions actions, @Nullable String pin, @Nullable Boolean forceArm) {
        return ((VerisureAlarmActions) actions).armHome(pin, forceArm);
    }

    public static Map<String, Object> disarm(ThingActions actions) {
        return ((VerisureAlarmActions) actions).disarm();
    }

    public static Map<String, Object> disarm(ThingActions actions, @Nullable String pin) {
        return ((VerisureAlarmActions) actions).disarm(pin);
    }

    public static String armCheck(ThingActions actions) {
        return ((VerisureAlarmActions) actions).armCheck();
    }

    public static String armCheck(ThingActions actions, @Nullable String state) {
        return ((VerisureAlarmActions) actions).armCheck(state);
    }
}
