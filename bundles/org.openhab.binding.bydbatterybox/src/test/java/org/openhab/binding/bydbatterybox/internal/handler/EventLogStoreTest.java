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
package org.openhab.binding.bydbatterybox.internal.handler;

import static org.junit.jupiter.api.Assertions.*;
import static org.openhab.binding.bydbatterybox.internal.BydBatteryBoxBindingConstants.*;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.util.HexFormat;
import java.util.Map;
import java.util.Set;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.openhab.binding.bydbatterybox.internal.dto.EventRecord;
import org.openhab.core.storage.Storage;
import org.openhab.core.test.storage.VolatileStorageService;
import org.openhab.core.thing.ThingUID;

/**
 * Tests that the position in the event log survives a restart and is only taken over for the same battery.
 *
 * @author Michael Weger - Initial contribution
 */
@NonNullByDefault
class EventLogStoreTest {

    private static final String SERIAL = "P030T020Z2302131896";
    private static final ThingUID THING = new ThingUID(THING_TYPE_HV_PREMIUM, "test");
    private static final EventRecord BMU = new EventRecord(EventRecord.UNIT_BMU, 32,
            LocalDateTime.of(2026, 11, 29, 18, 27, 56), HexFormat.of().parseHex("0307" + "ff".repeat(21)));
    private static final EventRecord TOWER = new EventRecord(1, 5, LocalDateTime.of(2026, 11, 29, 13, 55, 45),
            HexFormat.of().parseHex("000000000000000018085e170c1d0cffff9b0c7d0c1b17"));
    private static final Duration OFFSET = Duration.ofSeconds(-98);
    private static final Instant FROM = Instant.parse("2026-11-29T17:00:00Z");
    private static final EventTracker.Recovery BMU_RECOVERY = new EventTracker.Recovery(
            Set.of("events#bmu-event", "events#last-event"), 5, FROM);

    private @NonNullByDefault({}) Storage<String> storage;
    private @NonNullByDefault({}) EventLogStore store;

    @BeforeEach
    void setUp() {
        storage = new VolatileStorageService().getStorage(BINDING_ID);
        store = new EventLogStore(storage, THING);
    }

    @Test
    void nothingIsStoredForAnUnknownThing() {
        assertEquals(EventLogStore.Stored.NOTHING, store.load(SERIAL));
    }

    @Test
    void savedPositionsComeBackUnchanged() {
        store.save(SERIAL, OFFSET, Map.of(EventRecord.UNIT_BMU, BMU, 1, TOWER),
                Map.of(EventRecord.UNIT_BMU, BMU_RECOVERY));

        EventLogStore.Stored stored = store.load(SERIAL);

        assertEquals(Map.of(EventRecord.UNIT_BMU, BMU, 1, TOWER), stored.positions());
        // the tower was read, but its history did not reach a channel yet
        assertEquals(Map.of(EventRecord.UNIT_BMU, BMU_RECOVERY, 1, EventTracker.Recovery.NONE), stored.recovered());
        assertEquals(OFFSET, stored.clockOffset());
        assertEquals(FROM, stored.recovered().get(EventRecord.UNIT_BMU).from());
    }

    /** A record of a version that did not name the pages counts as read with the five pages of that version. */
    @Test
    void positionWithoutPagesCountsAsTheOldDepth() {
        storage.put(THING.getAsString(),
                "{\"serialNumber\":\"" + SERIAL + "\",\"units\":{\"0\":{\"code\":32,"
                        + "\"time\":\"2026-11-29T18:27:56\",\"data\":\"" + BMU.dataHex()
                        + "\",\"history\":[\"events#bmu-event\"]}}}");

        EventLogStore.Stored stored = store.load(SERIAL);

        assertEquals(Map.of(EventRecord.UNIT_BMU, new EventTracker.Recovery(Set.of("events#bmu-event"), 5, null)),
                stored.recovered());
    }

    /**
     * The channels are what decides whether a unit still owes its history, so a flag that only said "published"
     * cannot be taken over: the unit is read once more and the channels it reached are recorded.
     */
    @Test
    void positionWrittenWithTheOldFlagCountsAsMissing() {
        storage.put(THING.getAsString(), "{\"serialNumber\":\"" + SERIAL + "\",\"units\":{\"0\":{\"code\":32,"
                + "\"time\":\"2026-11-29T18:27:56\",\"data\":\"" + BMU.dataHex() + "\",\"history\":true}}}");

        EventLogStore.Stored stored = store.load(SERIAL);

        assertEquals(Map.of(EventRecord.UNIT_BMU, BMU), stored.positions());
        assertEquals(Map.of(), stored.recovered());
    }

    @Test
    void positionWrittenBeforeTheHistoryWasTrackedCountsAsMissing() {
        storage.put(THING.getAsString(), "{\"serialNumber\":\"" + SERIAL + "\",\"units\":{\"0\":{\"code\":32,"
                + "\"time\":\"2026-11-29T18:27:56\",\"data\":\"" + BMU.dataHex() + "\"}}}");

        EventLogStore.Stored stored = store.load(SERIAL);

        assertEquals(Map.of(EventRecord.UNIT_BMU, BMU), stored.positions());
        assertEquals(Map.of(), stored.recovered());
    }

    /** A history read without a limit names none, which is also what a record of an earlier version says. */
    @Test
    void positionWithoutAStartHasNone() {
        store.save(SERIAL, OFFSET, Map.of(EventRecord.UNIT_BMU, BMU),
                Map.of(EventRecord.UNIT_BMU, new EventTracker.Recovery(Set.of("events#bmu-event"), 5, null)));

        assertNull(store.load(SERIAL).recovered().get(EventRecord.UNIT_BMU).from());
    }

    /** A record written before the correction was pinned names none, so the next reading pins one. */
    @Test
    void positionWithoutAClockOffsetHasNone() {
        storage.put(THING.getAsString(), "{\"serialNumber\":\"" + SERIAL + "\",\"units\":{\"0\":{\"code\":32,"
                + "\"time\":\"2026-11-29T18:27:56\",\"data\":\"" + BMU.dataHex() + "\"}}}");

        assertNull(store.load(SERIAL).clockOffset());
    }

    /** A battery whose clock was never read is stored without a correction instead of with a wrong one. */
    @Test
    void aPositionCanBeSavedWithoutAClockOffset() {
        store.save(SERIAL, null, Map.of(EventRecord.UNIT_BMU, BMU), Map.of());

        assertNull(store.load(SERIAL).clockOffset());
    }

    @Test
    void positionOfAnotherBatteryIsDiscarded() {
        store.save(SERIAL, OFFSET, Map.of(EventRecord.UNIT_BMU, BMU), Map.of());

        assertEquals(EventLogStore.Stored.NOTHING, store.load("P030T020Z0000000000"));
        // the position of the battery that is gone is not kept around
        assertEquals(EventLogStore.Stored.NOTHING, store.load(SERIAL));
    }

    @Test
    void unreadablePositionIsDiscarded() {
        storage.put(THING.getAsString(), "{\"serialNumber\":\"" + SERIAL + "\",\"units\":{\"0\":{\"code\":32}}}");

        assertEquals(EventLogStore.Stored.NOTHING, store.load(SERIAL));
        assertNull(storage.get(THING.getAsString()));
    }

    @Test
    void removedThingLeavesNothingBehind() {
        store.save(SERIAL, OFFSET, Map.of(EventRecord.UNIT_BMU, BMU), Map.of());

        store.remove();

        assertNull(storage.get(THING.getAsString()));
    }

    /** The polling job is stopped only after the thing was removed, so a cycle in flight must not write again. */
    @Test
    void aWriteAfterTheRemovalIsIgnored() {
        store.remove();

        store.save(SERIAL, OFFSET, Map.of(EventRecord.UNIT_BMU, BMU), Map.of(EventRecord.UNIT_BMU, BMU_RECOVERY));

        assertNull(storage.get(THING.getAsString()));
    }
}
