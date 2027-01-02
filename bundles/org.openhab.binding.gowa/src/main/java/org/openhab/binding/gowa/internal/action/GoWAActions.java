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
package org.openhab.binding.gowa.internal.action;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.openhab.binding.gowa.internal.handler.GoWAHandler;
import org.openhab.core.automation.annotation.ActionInput;
import org.openhab.core.automation.annotation.ActionOutput;
import org.openhab.core.automation.annotation.RuleAction;
import org.openhab.core.thing.binding.ThingActions;
import org.openhab.core.thing.binding.ThingActionsScope;
import org.openhab.core.thing.binding.ThingHandler;
import org.osgi.service.component.annotations.Component;
import org.osgi.service.component.annotations.ServiceScope;

/**
 * The {@link GoWAActions} class defines the rule actions of the binding.
 *
 * @author Hakan Tandogan - Initial contribution
 */
@Component(scope = ServiceScope.PROTOTYPE, service = GoWAActions.class)
@ThingActionsScope(name = "gowa")
@NonNullByDefault
public class GoWAActions implements ThingActions {

    private @Nullable GoWAHandler handler;

    @Override
    public void setThingHandler(@Nullable ThingHandler handler) {
        this.handler = (GoWAHandler) handler;
    }

    @Override
    public @Nullable ThingHandler getThingHandler() {
        return handler;
    }

    @RuleAction(label = "@text/actionSendMessageLabel", description = "@text/actionSendMessageDesc")
    public @ActionOutput(label = "Message Id", type = "java.lang.String") @Nullable String sendMessage(
            @ActionInput(name = "recipient", label = "@text/actionInputRecipientLabel", description = "@text/actionInputRecipientDesc", type = "java.lang.String") @Nullable String recipient,
            @ActionInput(name = "text", label = "@text/actionInputTextLabel", description = "@text/actionInputTextDesc", type = "java.lang.String", required = true) String text) {
        GoWAHandler localHandler = handler;
        return localHandler == null ? null : localHandler.sendMessage(recipient, text);
    }

    @RuleAction(label = "@text/actionSendMessageLabel", description = "@text/actionSendMessageToDefaultDesc")
    public @ActionOutput(label = "Message Id", type = "java.lang.String") @Nullable String sendMessage(
            @ActionInput(name = "text", label = "@text/actionInputTextLabel", description = "@text/actionInputTextDesc", type = "java.lang.String", required = true) String text) {
        GoWAHandler localHandler = handler;
        return localHandler == null ? null : localHandler.sendMessage(null, text);
    }

    public static @Nullable String sendMessage(ThingActions actions, String text) {
        return ((GoWAActions) actions).sendMessage(text);
    }

    public static @Nullable String sendMessage(ThingActions actions, @Nullable String recipient, String text) {
        return ((GoWAActions) actions).sendMessage(recipient, text);
    }
}
