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

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.openhab.binding.verisure.internal.api.exception.VerisureApiException;
import org.openhab.binding.verisure.internal.handler.VerisureBridgeHandler;
import org.openhab.core.automation.annotation.ActionInput;
import org.openhab.core.automation.annotation.ActionOutput;
import org.openhab.core.automation.annotation.RuleAction;
import org.openhab.core.thing.binding.ThingActions;
import org.openhab.core.thing.binding.ThingActionsScope;
import org.openhab.core.thing.binding.ThingHandler;
import org.osgi.service.component.annotations.Component;
import org.osgi.service.component.annotations.ServiceScope;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Thing Actions for {@link VerisureBridgeHandler} allowing rules and Main UI to trigger immediate polls
 * or manage MFA verification.
 *
 * @author Pauli Anttila - Initial contribution
 */
@Component(scope = ServiceScope.PROTOTYPE, service = VerisureBridgeActions.class)
@ThingActionsScope(name = "verisure")
@NonNullByDefault
public class VerisureBridgeActions implements ThingActions {

    private final Logger logger = LoggerFactory.getLogger(VerisureBridgeActions.class);
    private @Nullable VerisureBridgeHandler handler;

    @Override
    public void setThingHandler(@Nullable ThingHandler handler) {
        this.handler = handler instanceof VerisureBridgeHandler bridgeHandler ? bridgeHandler : null;
    }

    @Override
    public @Nullable ThingHandler getThingHandler() {
        return handler;
    }

    @RuleAction(label = "Refresh Verisure Status", description = "Trigger an immediate refresh of all Verisure devices.")
    public @ActionOutput(name = "result", label = "Result", type = "java.lang.String") String refresh() {
        VerisureBridgeHandler bridge = handler;
        if (bridge == null) {
            logger.warn("VerisureBridgeHandler is not set; cannot refresh");
            return "Failed: bridge handler is not available";
        }
        logger.debug("Action 'refresh' invoked on bridge {}", bridge.getUID());
        bridge.triggerRefreshNow();
        return "Refresh scheduled";
    }

    @RuleAction(label = "Refresh Climate Sensors", description = "Ask all Verisure climate sensors to report fresh temperature and humidity values.")
    public @ActionOutput(name = "result", label = "Result", type = "java.lang.String") String refreshClimateSensors() {
        VerisureBridgeHandler bridge = handler;
        if (bridge == null) {
            logger.warn("VerisureBridgeHandler is not set; cannot refresh climate sensors");
            return "Failed: bridge handler is not available";
        }
        logger.debug("Action 'refreshClimateSensors' invoked on bridge {}", bridge.getUID());
        bridge.refreshClimateSensorsNow();
        return "Climate sensor refresh requested";
    }

    @RuleAction(label = "Request MFA Code", description = "Request a new Verisure MFA verification code via auto, phone, or email.")
    public @ActionOutput(name = "result", label = "Result", type = "java.lang.String") String requestMfa(
            @ActionInput(name = "method", label = "Method", description = "Delivery method: 'auto', 'phone', or 'email'") @Nullable String method) {
        VerisureBridgeHandler bridge = handler;
        if (bridge == null) {
            logger.warn("VerisureBridgeHandler is not set; cannot request MFA");
            return "Failed: bridge handler is not available";
        }
        String resolvedMethod = method != null && !method.isBlank() ? method.trim() : "auto";
        logger.debug("Action 'requestMfa' invoked on bridge {} (method={})", bridge.getUID(), resolvedMethod);
        try {
            bridge.requestMfa(resolvedMethod);
            return "MFA verification code requested via " + resolvedMethod;
        } catch (VerisureApiException e) {
            logger.warn("Failed to request MFA code: {}", e.getMessage());
            return "Failed: " + e.getMessage();
        }
    }

    @RuleAction(label = "Submit MFA Code", description = "Submit a Verisure MFA verification code and trust this device.")
    public @ActionOutput(name = "result", label = "Result", type = "java.lang.String") String submitMfaCode(
            @ActionInput(name = "code", label = "Verification Code", description = "One-time verification code") @Nullable String code) {
        VerisureBridgeHandler bridge = handler;
        if (bridge == null) {
            logger.warn("VerisureBridgeHandler is not set; cannot submit MFA code");
            return "Failed: bridge handler is not available";
        }
        if (code == null || code.isBlank()) {
            logger.warn("Cannot submit MFA code: code is missing");
            return "Failed: verification code is required";
        }
        logger.debug("Action 'submitMfaCode' invoked on bridge {}", bridge.getUID());
        try {
            bridge.submitMfaCode(code);
            return "MFA verification succeeded";
        } catch (VerisureApiException e) {
            logger.warn("Failed to submit MFA code: {}", e.getMessage());
            return "Failed: " + e.getMessage();
        }
    }

    @RuleAction(label = "Reset Authentication", description = "Clear stored Verisure trust and refresh cookies.")
    public @ActionOutput(name = "result", label = "Result", type = "java.lang.String") String resetAuthentication() {
        VerisureBridgeHandler bridge = handler;
        if (bridge == null) {
            logger.warn("VerisureBridgeHandler is not set; cannot reset authentication");
            return "Failed: bridge handler is not available";
        }
        logger.debug("Action 'resetAuthentication' invoked on bridge {}", bridge.getUID());
        bridge.resetAuthentication();
        return "Authentication reset";
    }

    public static String refresh(ThingActions actions) {
        return ((VerisureBridgeActions) actions).refresh();
    }

    public static String refreshClimateSensors(ThingActions actions) {
        return ((VerisureBridgeActions) actions).refreshClimateSensors();
    }

    public static String requestMfa(ThingActions actions, @Nullable String method) {
        return ((VerisureBridgeActions) actions).requestMfa(method);
    }

    public static String submitMfaCode(ThingActions actions, @Nullable String code) {
        return ((VerisureBridgeActions) actions).submitMfaCode(code);
    }

    public static String resetAuthentication(ThingActions actions) {
        return ((VerisureBridgeActions) actions).resetAuthentication();
    }
}
