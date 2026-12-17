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
package org.openhab.binding.ecovacs.internal.handler;

import java.util.Optional;
import java.util.concurrent.TimeoutException;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.openhab.binding.ecovacs.internal.api.EcovacsApiException;
import org.openhab.binding.ecovacs.internal.api.EcovacsDevice;
import org.openhab.binding.ecovacs.internal.api.commands.GetBatteryInfoCommand;
import org.openhab.binding.ecovacs.internal.api.commands.IotDeviceCommand;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Checks support for a setting no device capability tells about by querying it.
 *
 * Newer devices reject queries they don't support, older ones don't answer them at all. So a query without an answer
 * only counts as unsupported if the device answers a query every device supports right afterwards; otherwise the
 * device is assumed to be temporarily unreachable.
 *
 * @author Andreas Rothstein - Initial contribution
 */
@NonNullByDefault
final class SettingSupportCheck {
    private static final Logger LOGGER = LoggerFactory.getLogger(SettingSupportCheck.class);

    private SettingSupportCheck() {
    }

    static boolean isUnsupported(EcovacsDevice device, IotDeviceCommand<? extends Optional<?>> query)
            throws InterruptedException {
        String name = device.getSerialNumber();
        try {
            return device.sendCommand(query).isEmpty();
        } catch (EcovacsApiException e) {
            if (!(e.getCause() instanceof TimeoutException)) {
                LOGGER.debug("{}: Checking support for {} failed: {}", name, query.getClass().getSimpleName(),
                        e.getMessage());
                return false;
            }
        }
        try {
            device.sendCommand(new GetBatteryInfoCommand());
            LOGGER.debug("{}: Device doesn't answer {}, considering it unsupported", name,
                    query.getClass().getSimpleName());
            return true;
        } catch (EcovacsApiException e) {
            LOGGER.debug("{}: Device is not reachable, keeping support for {}: {}", name,
                    query.getClass().getSimpleName(), e.getMessage());
            return false;
        }
    }
}
