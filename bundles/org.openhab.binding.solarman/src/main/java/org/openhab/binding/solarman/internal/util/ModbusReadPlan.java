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
package org.openhab.binding.solarman.internal.util;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.List;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.openhab.binding.solarman.internal.defmodel.ParameterItem;
import org.openhab.binding.solarman.internal.defmodel.Request;

/**
 * Preserves configured reads and splits oversized windows without separating channel registers.
 *
 * @author Ricardo Costa - Initial contribution
 */
@NonNullByDefault
public final class ModbusReadPlan {
    private ModbusReadPlan() {
    }

    public static List<Request> normalize(List<Request> requests, Collection<ParameterItem> channels) {
        List<int[]> spans = channels.stream().map(ParameterItem::getRegisters).filter(registers -> registers.size() > 1)
                .map(registers -> new int[] { Collections.min(registers), Collections.max(registers) }).toList();
        List<Request> result = new ArrayList<>();
        for (Request request : requests) {
            if (request.getStart() < 0 || request.getEnd() > 65535 || request.getEnd() < request.getStart()) {
                throw new IllegalArgumentException("Invalid Modbus read register range");
            }
            if (request.getEnd() - request.getStart() < 125) {
                result.add(request);
                continue;
            }
            int start = request.getStart();
            while (start <= request.getEnd()) {
                int end = Math.min(request.getEnd(), start + 124);
                boolean adjusted;
                do {
                    adjusted = false;
                    for (int[] span : spans) {
                        if (span[0] >= request.getStart() && span[1] <= request.getEnd() && span[0] <= end
                                && span[1] > end) {
                            end = span[0] - 1;
                            adjusted = true;
                        }
                    }
                } while (adjusted);
                if (end < start) {
                    throw new IllegalArgumentException(
                            "Channel registers cannot fit within the 125-register read limit");
                }
                result.add(new Request(request.getMbFunctioncode(), start, end));
                start = end + 1;
            }
        }
        return result;
    }
}
