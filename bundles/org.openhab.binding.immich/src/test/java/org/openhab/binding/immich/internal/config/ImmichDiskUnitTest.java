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
package org.openhab.binding.immich.internal.config;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.closeTo;
import static org.hamcrest.Matchers.is;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.junit.jupiter.api.Test;
import org.openhab.core.library.types.QuantityType;
import org.openhab.core.library.unit.Units;

/**
 * Tests for {@link ImmichDiskUnit}.
 *
 * @author Zachary Christiansen - Initial contribution
 */
@NonNullByDefault
public class ImmichDiskUnitTest {

    @Test
    public void blanksAndUnknownValuesDefaultToGigabytes() {
        assertThat(ImmichDiskUnit.fromConfig(null), is(ImmichDiskUnit.GB));
        assertThat(ImmichDiskUnit.fromConfig(""), is(ImmichDiskUnit.GB));
        assertThat(ImmichDiskUnit.fromConfig("nope"), is(ImmichDiskUnit.GB));
        assertThat(ImmichDiskUnit.fromConfig("gb"), is(ImmichDiskUnit.GB));
    }

    @Test
    public void convertsBytesToConfiguredUnit() {
        long oneGigabyte = 1_000_000_000L;
        QuantityType<?> gb = ImmichDiskUnit.GB.ofBytes(oneGigabyte);
        QuantityType<?> mb = ImmichDiskUnit.MB.ofBytes(oneGigabyte);
        QuantityType<?> bytes = ImmichDiskUnit.B.ofBytes(oneGigabyte);

        assertThat(gb.getUnit(), is(Units.GIGABYTE));
        assertThat(gb.doubleValue(), is(closeTo(1.0, 0.0001)));
        assertThat(mb.getUnit(), is(Units.MEGABYTE));
        assertThat(mb.doubleValue(), is(closeTo(1000.0, 0.0001)));
        assertThat(bytes.getUnit(), is(Units.BYTE));
        assertThat(bytes.doubleValue(), is(closeTo(1_000_000_000.0, 0.1)));
    }
}
