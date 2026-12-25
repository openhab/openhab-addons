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
package org.openhab.binding.freeathome.internal.valuestateconverter;

import java.math.BigDecimal;
import java.util.Objects;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.openhab.core.library.types.PercentType;
import org.openhab.core.types.State;
import org.openhab.core.types.UnDefType;

/**
 * Converts between the SysAP, which counts from 0 (warm) to 100 (cold), and openHAB, which counts from 0 (cold) to 100
 * (warm).
 *
 * @author Martin Littkovsky - Initial contribution
 */
@NonNullByDefault
public class ColorTemperatureValueStateConverter implements ValueStateConverter {

    private static final BigDecimal SCALE_END = new BigDecimal(100);

    @Override
    public State convertToState(String value) {
        return value.isEmpty() ? UnDefType.UNDEF : new PercentType(SCALE_END.subtract(new BigDecimal(value)));
    }

    @Override
    public String convertToValueString(State state) {
        PercentType warmth = Objects.requireNonNull(state.as(PercentType.class));
        return SCALE_END.subtract(warmth.toBigDecimal()).toPlainString();
    }
}
