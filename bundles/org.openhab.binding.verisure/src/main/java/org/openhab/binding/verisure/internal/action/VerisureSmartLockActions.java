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
import org.openhab.binding.verisure.internal.handler.VerisureSmartLockThingHandler;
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
 * Thing Actions for {@link VerisureSmartLockThingHandler} allowing rules and Main UI to lock/unlock
 * with an optional per-call PIN (or fall back to the configured Bridge PIN).
 *
 * @author Pauli Anttila - Initial contribution
 */
@Component(scope = ServiceScope.PROTOTYPE, service = VerisureSmartLockActions.class)
@ThingActionsScope(name = "verisure")
@NonNullByDefault
public class VerisureSmartLockActions implements ThingActions {

    private final Logger logger = LoggerFactory.getLogger(VerisureSmartLockActions.class);
    private @Nullable VerisureSmartLockThingHandler handler;

    @Override
    public void setThingHandler(@Nullable ThingHandler handler) {
        this.handler = handler instanceof VerisureSmartLockThingHandler lockHandler ? lockHandler : null;
    }

    @Override
    public @Nullable ThingHandler getThingHandler() {
        return handler;
    }

    public Map<String, Object> lock() {
        return lock((@Nullable String) null);
    }

    @RuleAction(label = "Lock SmartLock", description = "Lock the Verisure SmartLock.")
    public @ActionOutputs({ @ActionOutput(name = "success", label = "Success", type = "java.lang.Boolean"),
            @ActionOutput(name = "message", label = "Message", type = "java.lang.String") }) Map<String, Object> lock(
                    @ActionInput(name = "pin", label = "PIN", description = "Optional PIN code (uses Bridge PIN if omitted)") @Nullable String pin) {
        VerisureSmartLockThingHandler lock = handler;
        if (lock == null) {
            logger.warn("VerisureSmartLockThingHandler is not set; cannot lock");
            return new MutationResult(false, "SmartLock handler is not available").toActionOutputMap();
        }
        logger.debug("Action 'lock' invoked on {} (customPinProvided={})", lock.getThing().getUID(),
                pin != null && !pin.isBlank());
        return lock.lock(pin).toActionOutputMap();
    }

    public Map<String, Object> unlock() {
        return unlock((@Nullable String) null);
    }

    @RuleAction(label = "Unlock SmartLock", description = "Unlock the Verisure SmartLock.")
    public @ActionOutputs({ @ActionOutput(name = "success", label = "Success", type = "java.lang.Boolean"),
            @ActionOutput(name = "message", label = "Message", type = "java.lang.String") }) Map<String, Object> unlock(
                    @ActionInput(name = "pin", label = "PIN", description = "Optional PIN code (uses Bridge PIN if omitted)") @Nullable String pin) {
        VerisureSmartLockThingHandler lock = handler;
        if (lock == null) {
            logger.warn("VerisureSmartLockThingHandler is not set; cannot unlock");
            return new MutationResult(false, "SmartLock handler is not available").toActionOutputMap();
        }
        logger.debug("Action 'unlock' invoked on {} (customPinProvided={})", lock.getThing().getUID(),
                pin != null && !pin.isBlank());
        return lock.unlock(pin).toActionOutputMap();
    }

    public static Map<String, Object> lock(ThingActions actions) {
        return ((VerisureSmartLockActions) actions).lock();
    }

    public static Map<String, Object> lock(ThingActions actions, @Nullable String pin) {
        return ((VerisureSmartLockActions) actions).lock(pin);
    }

    public static Map<String, Object> unlock(ThingActions actions) {
        return ((VerisureSmartLockActions) actions).unlock();
    }

    public static Map<String, Object> unlock(ThingActions actions, @Nullable String pin) {
        return ((VerisureSmartLockActions) actions).unlock(pin);
    }
}
