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
package org.openhab.binding.solarman.internal.typeprovider;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.openhab.binding.solarman.internal.defmodel.ParameterItem;

/**
 * Verifies that generated identifiers remain stable across runtime locales.
 *
 * @author Ricardo Costa - Initial contribution
 */
@NonNullByDefault
class ChannelUtilsTest {

    @ParameterizedTest
    @ValueSource(strings = { "hours", "days", "kVarh", "m\u03a9" })
    void customUnitsOutsideThisChangeKeepTheirExistingItemType(String unit) {
        ParameterItem item = new ParameterItem();
        item.setRule(1);
        item.setUom(unit);
        assertEquals("Number", ChannelUtils.getItemType(item));
        assertNull(ChannelUtils.getUnitFromDefinition(unit));
    }

    @Test
    void channelIdentifiersRemainStableAcrossLocales() {
        assertEquals("inverter-current", ChannelUtils.escapeName("INVERTER CURRENT"));
        assertEquals("solarman:deye-inverter-current",
                ChannelUtils.computeChannelTypeId("DEYE", "INVERTER", "CURRENT").getAsString());
    }
}
