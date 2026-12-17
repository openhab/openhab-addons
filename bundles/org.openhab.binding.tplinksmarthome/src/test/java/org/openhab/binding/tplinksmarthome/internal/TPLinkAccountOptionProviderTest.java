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
package org.openhab.binding.tplinksmarthome.internal;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.when;

import java.net.URI;
import java.util.Collection;
import java.util.List;
import java.util.Objects;
import java.util.stream.Stream;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.openhab.core.config.core.ParameterOption;
import org.openhab.core.thing.Thing;
import org.openhab.core.thing.ThingRegistry;
import org.openhab.core.thing.ThingTypeUID;
import org.openhab.core.thing.ThingUID;
import org.openhab.core.thing.binding.builder.ThingBuilder;

/**
 * Test class for {@link TPLinkAccountOptionProvider}.
 *
 * @author Christopher Smith - Initial contribution
 */
@NonNullByDefault
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
public class TPLinkAccountOptionProviderTest {

    private @Mock @NonNullByDefault({}) ThingRegistry thingRegistry;
    private @NonNullByDefault({}) TPLinkAccountOptionProvider provider;

    @BeforeEach
    public void setUp() {
        when(thingRegistry.stream()).thenAnswer(invocation -> Stream.of(
                thing("tplinksmarthome:account:work", "Work Account"), thing("tplinksmarthome:ep10:lamp", "Desk Lamp"),
                thing("tapocontrol:bridge:cloud", "Tapo Cloud"), thing("tplinksmarthome:account:home", "Home Account"),
                thing("tplinksmarthome:account:spare", null)));
        provider = new TPLinkAccountOptionProvider(thingRegistry);
    }

    @Test
    public void testOnlyAccountThingsAreOptionsOfTheThingType() {
        assertEquals(
                List.of("tplinksmarthome:account:home", "tplinksmarthome:account:work",
                        "tplinksmarthome:account:spare"),
                values(options("thing-type:tplinksmarthome:device-plug", "account")));
    }

    @Test
    public void testOnlyAccountThingsAreOptionsOfAnExistingThing() {
        final Collection<ParameterOption> options = Objects
                .requireNonNull(options("thing:tplinksmarthome:ep10:lamp", "account"));

        assertEquals(List.of("Home Account", "Work Account", "tplinksmarthome:account:spare"),
                options.stream().map(ParameterOption::getLabel).toList(), "A Thing without a label shows its UID");
    }

    @Test
    public void testNoOptionsForOtherParametersOrConfigurations() {
        assertNull(options("thing-type:tplinksmarthome:device-plug", "ipAddress"));
        assertNull(options("thing-type:tplinksmarthome:account", "account"));
        assertNull(options("thing:tplinksmarthome:account:home", "account"));
        assertNull(options("thing-type:tapocontrol:bridge", "account"));
        assertNull(options("binding:tplinksmarthome", "account"));
    }

    private @Nullable Collection<ParameterOption> options(final String uri, final String param) {
        return provider.getParameterOptions(URI.create(uri), param, null, null);
    }

    private static List<String> values(final @Nullable Collection<ParameterOption> options) {
        return Objects.requireNonNull(options).stream().map(ParameterOption::getValue).toList();
    }

    private static Thing thing(final String uid, final @Nullable String label) {
        final ThingUID thingUid = new ThingUID(uid);
        final ThingTypeUID typeUid = new ThingTypeUID(thingUid.getBindingId(), uid.split(":")[1]);

        return ThingBuilder.create(typeUid, thingUid).withLabel(label).build();
    }
}
