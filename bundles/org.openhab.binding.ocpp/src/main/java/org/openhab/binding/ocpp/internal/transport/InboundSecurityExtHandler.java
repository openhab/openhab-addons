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
package org.openhab.binding.ocpp.internal.transport;

import java.util.UUID;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import eu.chargetime.ocpp.feature.profile.securityext.ServerSecurityExtEventHandler;
import eu.chargetime.ocpp.model.securityext.LogStatusNotificationConfirmation;
import eu.chargetime.ocpp.model.securityext.LogStatusNotificationRequest;
import eu.chargetime.ocpp.model.securityext.SecurityEventNotificationConfirmation;
import eu.chargetime.ocpp.model.securityext.SecurityEventNotificationRequest;
import eu.chargetime.ocpp.model.securityext.SignCertificateConfirmation;
import eu.chargetime.ocpp.model.securityext.SignCertificateRequest;
import eu.chargetime.ocpp.model.securityext.SignedFirmwareStatusNotificationConfirmation;
import eu.chargetime.ocpp.model.securityext.SignedFirmwareStatusNotificationRequest;
import eu.chargetime.ocpp.model.securityext.types.GenericStatusEnumType;

/**
 * Answers the charger-initiated messages of the OCPP 1.6 security extension (the "Improved security for OCPP 1.6-J"
 * whitepaper). Without it the library answers NotImplemented and logs an error per message: chargers that queue
 * their security events (EN+ / Evon) resend them at every reconnect and never empty the queue.
 * Events are logged only; certificate signing is refused, there is no certificate authority here.
 *
 * @author Nanna Agesen - Initial contribution
 */
@NonNullByDefault
public class InboundSecurityExtHandler implements ServerSecurityExtEventHandler {

    private final Logger logger = LoggerFactory.getLogger(InboundSecurityExtHandler.class);

    @Override
    @NonNullByDefault({})
    public SecurityEventNotificationConfirmation handleSecurityEventNotificationRequest(UUID sessionIndex,
            SecurityEventNotificationRequest request) {
        logger.debug("Security event from session {}: {} at {} ({})", sessionIndex, request.getType(),
                request.getTimestamp(), request.getTechInfo());
        return new SecurityEventNotificationConfirmation();
    }

    @Override
    @NonNullByDefault({})
    public LogStatusNotificationConfirmation handleLogStatusNotificationRequest(UUID sessionIndex,
            LogStatusNotificationRequest request) {
        logger.debug("Log status from session {}: {}", sessionIndex, request.getStatus());
        return new LogStatusNotificationConfirmation();
    }

    @Override
    @NonNullByDefault({})
    public SignedFirmwareStatusNotificationConfirmation handleSignedFirmwareStatusNotificationRequest(UUID sessionIndex,
            SignedFirmwareStatusNotificationRequest request) {
        logger.debug("Signed firmware status from session {}: {}", sessionIndex, request.getStatus());
        return new SignedFirmwareStatusNotificationConfirmation();
    }

    @Override
    @NonNullByDefault({})
    public SignCertificateConfirmation handleSignCertificateRequest(UUID sessionIndex, SignCertificateRequest request) {
        logger.debug("SignCertificate from session {} refused - no certificate authority", sessionIndex);
        return new SignCertificateConfirmation(GenericStatusEnumType.Rejected);
    }
}
