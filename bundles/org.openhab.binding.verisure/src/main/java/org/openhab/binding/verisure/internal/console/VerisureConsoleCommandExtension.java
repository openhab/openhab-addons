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
package org.openhab.binding.verisure.internal.console;

import java.util.List;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.openhab.binding.verisure.internal.api.exception.VerisureApiException;
import org.openhab.binding.verisure.internal.handler.VerisureBridgeHandler;
import org.openhab.binding.verisure.internal.web.VerisureAuthService;
import org.openhab.core.io.console.Console;
import org.openhab.core.io.console.extensions.AbstractConsoleCommandExtension;
import org.openhab.core.io.console.extensions.ConsoleCommandExtension;
import org.osgi.service.component.annotations.Activate;
import org.osgi.service.component.annotations.Component;
import org.osgi.service.component.annotations.Reference;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Karaf console commands ({@code openhab:verisure}) for inspecting bridge authentication state,
 * requesting/submitting MFA verification codes, and resetting persisted trust cookies.
 *
 * @author Pauli Anttila - Initial contribution
 */
@Component(service = ConsoleCommandExtension.class)
@NonNullByDefault
public class VerisureConsoleCommandExtension extends AbstractConsoleCommandExtension {

    private static final String SUBCMD_STATUS = "status";
    private static final String SUBCMD_REQUEST_MFA = "request-mfa";
    private static final String SUBCMD_MFA = "mfa";
    private static final String SUBCMD_RESET_AUTH = "reset-auth";

    private final Logger logger = LoggerFactory.getLogger(VerisureConsoleCommandExtension.class);
    private final VerisureAuthService authService;

    @Activate
    public VerisureConsoleCommandExtension(@Reference VerisureAuthService authService) {
        super("verisure", "Manage Verisure binding authentication and MFA.");
        this.authService = authService;
    }

    @Override
    public void execute(String[] args, Console console) {
        if (args.length == 0) {
            printUsage(console);
            return;
        }
        String subcmd = args[0];
        logger.debug("Console command 'openhab:verisure {}' invoked (bridgeArg={})", subcmd,
                args.length >= 2 ? args[1] : "<none>");
        switch (subcmd) {
            case SUBCMD_STATUS -> printStatus(console);
            case SUBCMD_REQUEST_MFA -> handleRequestMfa(args, console);
            case SUBCMD_MFA -> handleValidateMfa(args, console);
            case SUBCMD_RESET_AUTH -> handleResetAuth(args, console);
            default -> printUsage(console);
        }
    }

    @Override
    public List<String> getUsages() {
        return List.of(buildCommandUsage(SUBCMD_STATUS, "List all Verisure bridges and their authentication state"),
                buildCommandUsage(SUBCMD_REQUEST_MFA + " <bridgeUID> [auto|phone|email]",
                        "Request a new MFA verification code"),
                buildCommandUsage(SUBCMD_MFA + " <bridgeUID> <code>",
                        "Submit an MFA verification code and trust this device"),
                buildCommandUsage(SUBCMD_RESET_AUTH + " <bridgeUID>",
                        "Clear persisted trust/refresh cookies and restart login"));
    }

    private void printStatus(Console console) {
        List<VerisureBridgeHandler> bridges = authService.getBridges();
        if (bridges.isEmpty()) {
            console.println("No Verisure bridges registered.");
            return;
        }
        for (VerisureBridgeHandler bridge : bridges) {
            console.println(
                    String.format("%s | state=%s | status=%s | message=%s", bridge.getThing().getUID().getAsString(),
                            bridge.getAuthState(), bridge.getThing().getStatus(), bridge.getAuthStatusMessage()));
        }
    }

    private void handleRequestMfa(String[] args, Console console) {
        if (args.length < 2) {
            printUsage(console);
            return;
        }
        VerisureBridgeHandler bridge = authService.getBridge(args[1]);
        if (bridge == null) {
            console.println("Verisure bridge not found: " + args[1]);
            return;
        }
        String method = args.length >= 3 ? args[2] : "auto";
        try {
            bridge.requestMfa(method);
            console.println("MFA verification code requested via " + method + " for " + args[1]);
        } catch (VerisureApiException e) {
            console.println("Failed to request MFA code: " + e.getMessage());
        }
    }

    private void handleValidateMfa(String[] args, Console console) {
        if (args.length < 3) {
            printUsage(console);
            return;
        }
        VerisureBridgeHandler bridge = authService.getBridge(args[1]);
        if (bridge == null) {
            console.println("Verisure bridge not found: " + args[1]);
            return;
        }
        try {
            bridge.submitMfaCode(args[2]);
            console.println("MFA verification succeeded for " + args[1]);
        } catch (VerisureApiException e) {
            console.println("MFA verification failed: " + e.getMessage());
        }
    }

    private void handleResetAuth(String[] args, Console console) {
        if (args.length < 2) {
            printUsage(console);
            return;
        }
        VerisureBridgeHandler bridge = authService.getBridge(args[1]);
        if (bridge == null) {
            console.println("Verisure bridge not found: " + args[1]);
            return;
        }
        bridge.resetAuthentication();
        console.println("Authentication state and cookies cleared for " + args[1]);
    }
}
