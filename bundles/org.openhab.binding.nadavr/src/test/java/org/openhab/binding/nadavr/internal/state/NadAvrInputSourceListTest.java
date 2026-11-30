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
package org.openhab.binding.nadavr.internal.state;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.is;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.junit.jupiter.api.Test;

/**
 * Tests for {@link NadAvrInputSourceList}.
 *
 * @author Dave J Schoepel - Initial contribution
 */
@NonNullByDefault
class NadAvrInputSourceListTest {

    @Test
    void startsWithDefaultNamesInOrder() {
        NadAvrInputSourceList names = new NadAvrInputSourceList();
        assertThat(names.size(), is(10));
        assertThat(names.getSourceName(0), is("Source01"));
        assertThat(names.getSourceName(9), is("Source10"));
    }

    @Test
    void twoReceiversKeepTheirOwnNames() {
        NadAvrInputSourceList livingRoom = new NadAvrInputSourceList();
        NadAvrInputSourceList office = new NadAvrInputSourceList();

        livingRoom.updateSourceName(0, "Blu-ray");
        office.updateSourceName(0, "PC");

        assertThat(livingRoom.getSourceName(0), is("Blu-ray"));
        assertThat(office.getSourceName(0), is("PC"));
    }

    @Test
    void nameForUnsupportedInputIsIgnored() {
        NadAvrInputSourceList names = new NadAvrInputSourceList();
        assertThat(names.updateSourceName(10, "Source11"), is(false));
        assertThat(names.updateSourceName(-1, "x"), is(false));
    }
}
