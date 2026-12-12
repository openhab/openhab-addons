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
import org.openhab.binding.fineoffsetweatherstation.internal.domain.response.MeasuredValue;

/**
 * Parses an item with one {@link Parser}, or with another one under a specific {@link ParserCustomizationType}, for
 * items whose meaning differs between protocol variants.
 *
 * @author Christopher Smith - Initial contribution
 */
@NonNullByDefault
class CustomizationSwitch implements Parser {
    private final Parser defaultParser;
    private final ParserCustomizationType customizationType;
    private final Parser variant;

    CustomizationSwitch(Parser defaultParser, ParserCustomizationType customizationType, Parser variant) {
        this.defaultParser = defaultParser;
        this.customizationType = customizationType;
        this.variant = variant;
    }

    @Override
    public int extractMeasuredValues(byte[] data, int offset, @Nullable Integer channel,
            @Nullable ParserCustomizationType customizationType, List<MeasuredValue> result,
            DebugDetails debugDetails) {
        Parser parser = this.customizationType == customizationType ? variant : defaultParser;
        return parser.extractMeasuredValues(data, offset, channel, customizationType, result, debugDetails);
    }
}
