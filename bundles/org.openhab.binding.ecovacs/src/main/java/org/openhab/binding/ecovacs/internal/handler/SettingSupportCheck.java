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
 * device is assumed to be temporarily unreachable. As a device may also miss a single query, the result is only used
 * until the next check.
 *
 * @author Andreas Rothstein - Initial contribution
 */
@NonNullByDefault
final class SettingSupportCheck {
    private static final Logger LOGGER = LoggerFactory.getLogger(SettingSupportCheck.class);

    private SettingSupportCheck() {
    }

    enum Result {
        SUPPORTED,
        UNSUPPORTED,
        /** the device couldn't be reached, so support is unknown */
        UNKNOWN
    }

    static Result check(EcovacsDevice device, IotDeviceCommand<? extends Optional<?>> query)
            throws InterruptedException {
        String name = device.getSerialNumber();
        String queryName = query.getClass().getSimpleName();
        try {
            return device.sendCommand(query).isPresent() ? Result.SUPPORTED : Result.UNSUPPORTED;
        } catch (EcovacsApiException e) {
            if (!(e.getCause() instanceof TimeoutException)) {
                LOGGER.debug("{}: Checking support for {} failed: {}", name, queryName, e.getMessage());
                return Result.UNKNOWN;
            }
        }
        try {
            device.sendCommand(new GetBatteryInfoCommand());
            LOGGER.debug("{}: Device doesn't answer {}, considering it unsupported", name, queryName);
            return Result.UNSUPPORTED;
        } catch (EcovacsApiException e) {
            LOGGER.debug("{}: Device is not reachable, support for {} is unknown: {}", name, queryName, e.getMessage());
            return Result.UNKNOWN;
        }
    }
}
