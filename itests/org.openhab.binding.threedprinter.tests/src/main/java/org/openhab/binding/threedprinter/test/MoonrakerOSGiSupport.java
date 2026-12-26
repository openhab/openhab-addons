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
package org.openhab.binding.threedprinter.test;

import static org.junit.jupiter.api.Assertions.*;

import java.util.Map;
import java.util.Objects;
import java.util.function.Consumer;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.openhab.binding.threedprinter.internal.action.PrinterActions;
import org.openhab.binding.threedprinter.test.server.FakeMoonrakerServer;
import org.openhab.binding.threedprinter.test.server.FakeMoonrakerServer.Authentication;
import org.openhab.core.common.registry.AbstractRegistry;
import org.openhab.core.config.core.Configuration;
import org.openhab.core.events.EventPublisher;
import org.openhab.core.i18n.UnitProvider;
import org.openhab.core.items.GenericItem;
import org.openhab.core.items.ItemRegistry;
import org.openhab.core.items.events.ItemEventFactory;
import org.openhab.core.library.items.NumberItem;
import org.openhab.core.library.types.QuantityType;
import org.openhab.core.test.java.JavaOSGiTest;
import org.openhab.core.test.storage.VolatileStorageService;
import org.openhab.core.thing.ChannelUID;
import org.openhab.core.thing.Thing;
import org.openhab.core.thing.ThingRegistry;
import org.openhab.core.thing.ThingStatus;
import org.openhab.core.thing.ThingTypeUID;
import org.openhab.core.thing.ThingUID;
import org.openhab.core.thing.binding.ThingActions;
import org.openhab.core.thing.link.ItemChannelLink;
import org.openhab.core.thing.link.ManagedItemChannelLinkProvider;
import org.openhab.core.types.Command;

/**
 * Creates Things through openHAB registry services and links real Items.
 *
 * @author Martin Grześlowski - Initial contribution
 */
@NonNullByDefault
abstract class MoonrakerOSGiSupport extends JavaOSGiTest {
    protected static final ThingTypeUID PRINTER_TYPE = new ThingTypeUID("threedprinter", "klipper");
    protected static final ThingUID UID = new ThingUID(PRINTER_TYPE, "test");
    private @Nullable FakeMoonrakerServer server;

    @BeforeEach
    void useVolatileStorage() {
        registerService(new VolatileStorageService());
    }

    @AfterEach
    void cleanUp() throws Exception {
        removeThing();
        FakeMoonrakerServer fake = server;
        if (fake != null) {
            fake.close();
        }
    }

    protected FakeMoonrakerServer start(Authentication authentication, Map<String, Object> parameters)
            throws Exception {
        return start(authentication, parameters, fake -> {
        });
    }

    protected FakeMoonrakerServer start(Authentication authentication, Map<String, Object> parameters,
            Consumer<FakeMoonrakerServer> prepare) throws Exception {
        FakeMoonrakerServer fake = new FakeMoonrakerServer(authentication);
        server = fake;
        prepare.accept(fake);
        addThing(fake, parameters);
        return fake;
    }

    protected void addThing(FakeMoonrakerServer fake, Map<String, Object> parameters) {
        Configuration config = new Configuration(parameters);
        config.put("url", fake.url().toString());
        config.put("refreshInterval", java.math.BigDecimal.valueOf(2));
        config.put("reconnectInterval", java.math.BigDecimal.ONE);
        config.put("reconnectMaxInterval", java.math.BigDecimal.valueOf(2));
        ThingRegistry things = things();
        if (things instanceof AbstractRegistry<?, ?, ?> registry) {
            registry.waitForCompletedAsyncActivationTasks();
        }
        Thing thing = Objects.requireNonNull(things.createThingOfType(PRINTER_TYPE, UID, null, null, config));
        things.add(thing);
    }

    protected ThingRegistry things() {
        return Objects.requireNonNull(getService(ThingRegistry.class));
    }

    protected Thing thing() {
        return Objects.requireNonNull(things().get(UID));
    }

    protected void removeThing() {
        ThingRegistry things = things();
        if (things.get(UID) != null) {
            Thing removed = things.forceRemove(UID);
            assertNotNull(removed);
            waitForAssert(() -> assertNull(removed.getHandler()));
        }
    }

    protected PrinterActions actions() {
        waitForAssert(() -> assertInstanceOf(PrinterActions.class, getService(ThingActions.class)));
        return (PrinterActions) Objects.requireNonNull(getService(ThingActions.class));
    }

    protected void online(FakeMoonrakerServer fake) {
        waitForAssert(() -> {
            assertEquals(ThingStatus.ONLINE, thing().getStatus());
            assertTrue(fake.subscriptionCount() > 0);
        }, 15000, 50);
    }

    protected NumberItem numberItem(String type, String name) {
        return new NumberItem(type, name, getService(UnitProvider.class));
    }

    protected <T extends GenericItem> T link(T item, String id) {
        ItemRegistry items = Objects.requireNonNull(getService(ItemRegistry.class));
        items.add(item);
        var links = Objects.requireNonNull(getService(ManagedItemChannelLinkProvider.class));
        links.add(new ItemChannelLink(item.getName(), new ChannelUID(UID, id)));
        return item;
    }

    protected void command(GenericItem item, Command command) {
        var publisher = Objects.requireNonNull(getService(EventPublisher.class));
        publisher.post(ItemEventFactory.createCommandEvent(item.getName(), command));
    }

    protected void state(GenericItem item, String state) {
        waitForAssert(() -> assertEquals(state, item.getState().toString()), 10000, 50);
    }

    protected static double quantityValue(GenericItem item, String unit) {
        var quantity = assertInstanceOf(QuantityType.class, item.getState());
        var converted = quantity.toUnit(unit);
        if (converted == null) {
            return fail("Cannot convert " + item.getName() + " state " + quantity + " to " + unit);
        }
        return converted.doubleValue();
    }
}
