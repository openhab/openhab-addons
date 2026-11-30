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
package org.openhab.binding.nadavr.internal.discovery;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.is;
import static org.openhab.binding.nadavr.internal.NadAvrBindingConstants.*;

import java.time.Duration;
import java.util.Locale;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;
import org.openhab.binding.nadavr.internal.NadModel;
import org.openhab.core.thing.ThingTypeUID;

/**
 * Tests for {@link NadAvrDiscoveryParticipant}.
 *
 * @author Dave J Schoepel - Initial contribution
 */
@NonNullByDefault
class NadAvrDiscoveryParticipantTest {

    @Test
    void everyKnownModelHasItsOwnThingType() {
        for (NadModel model : NadModel.values()) {
            ThingTypeUID thingType = NadAvrDiscoveryParticipant.findThingType(model.getId());
            assertThat(thingType.getId(), is(model.getId().toLowerCase(Locale.ROOT)));
        }
    }

    @Test
    void modelMatchIgnoresCase() {
        assertThat(NadAvrDiscoveryParticipant.findThingType("t787").getId(), is("t787"));
    }

    @Test
    void unknownModelGetsGenericThingTypeWithoutHanging() {
        ThingTypeUID thingType = Assertions.assertTimeoutPreemptively(Duration.ofSeconds(2),
                () -> NadAvrDiscoveryParticipant.findThingType("T758"));
        assertThat(thingType, is(THING_TYPE_AVR));
    }
}
