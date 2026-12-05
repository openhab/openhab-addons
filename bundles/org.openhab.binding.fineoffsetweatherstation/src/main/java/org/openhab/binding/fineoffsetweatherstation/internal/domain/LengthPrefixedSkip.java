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
package org.openhab.binding.fineoffsetweatherstation.internal.domain;

import java.util.List;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.openhab.binding.fineoffsetweatherstation.internal.Utils;
import org.openhab.binding.fineoffsetweatherstation.internal.domain.response.MeasuredValue;

/**
 * Discards a variable-length item payload consisting of a length byte followed by that many bytes.
 *
 * @author Christopher Smith - Initial contribution
 */
@NonNullByDefault
class LengthPrefixedSkip implements Parser {

    @Override
    public int extractMeasuredValues(byte[] data, int offset, @Nullable Integer channel,
            @Nullable ParserCustomizationType customizationType, List<MeasuredValue> result,
            DebugDetails debugDetails) {
        if (offset >= data.length) {
            return 0;
        }
        // a truncated reply ends the parse instead of reading past it
        int length = Math.min(1 + Utils.toUInt8(data[offset]), data.length - offset);
        debugDetails.addDebugDetails(offset, length, "skipped");
        return length;
    }
}
