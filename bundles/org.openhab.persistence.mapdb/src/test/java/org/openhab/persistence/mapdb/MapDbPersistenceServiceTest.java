/*
 * Copyright (c) 2010-2027 Contributors to the openHAB project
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
package org.openhab.persistence.mapdb;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import java.io.File;
import java.io.IOError;
import java.io.IOException;
import java.nio.file.Path;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.temporal.ChronoUnit;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Function;
import java.util.stream.Collectors;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mapdb.DB;
import org.mapdb.DBMaker;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.openhab.core.items.Item;
import org.openhab.core.library.items.NumberItem;
import org.openhab.core.library.items.StringItem;
import org.openhab.core.library.items.SwitchItem;
import org.openhab.core.library.types.DateTimeType;
import org.openhab.core.library.types.DecimalType;
import org.openhab.core.library.types.HSBType;
import org.openhab.core.library.types.OnOffType;
import org.openhab.core.library.types.OpenClosedType;
import org.openhab.core.library.types.PercentType;
import org.openhab.core.library.types.PlayPauseType;
import org.openhab.core.library.types.PointType;
import org.openhab.core.library.types.QuantityType;
import org.openhab.core.library.types.RewindFastforwardType;
import org.openhab.core.library.types.StringType;
import org.openhab.core.library.types.UpDownType;
import org.openhab.core.library.unit.SIUnits;
import org.openhab.core.persistence.FilterCriteria;
import org.openhab.core.persistence.HistoricItem;
import org.openhab.core.persistence.PersistedItem;
import org.openhab.core.persistence.PersistenceItemInfo;
import org.openhab.core.persistence.strategy.PersistenceStrategy;
import org.openhab.core.types.State;
import org.openhab.core.types.UnDefType;
import org.openhab.persistence.mapdb.internal.MapDbPersistenceService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Tests for {@link MapDbPersistenceService}.
 *
 * @author Copilot - Initial contribution
 * @author Holger Friedrich - refactoring and additional tests
 */
@ExtendWith(MockitoExtension.class)
class MapDbPersistenceServiceTest {
    private static final long STORAGE_TIMEOUT_MS = 20000; // 20 seconds for CI
    private static final long POLL_INTERVAL_MS = 250; // Check every 250ms

    private final Logger logger = LoggerFactory.getLogger(MapDbPersistenceServiceTest.class);

    @Mock
    private NumberItem numberItem;

    @Mock
    private SwitchItem switchItem;

    @Mock
    private StringItem stringItem;

    @TempDir
    private Path tempDir;

    private MapDbPersistenceService service;

    @BeforeEach
    void setUp() throws Exception {
        // Create service in an isolated temporary directory and activate OSGi lifecycle manually for tests
        service = new MapDbPersistenceService(tempDir);
        service.activate();
    }

    /**
     * Waits for data to be persisted by polling the database.
     * This is more robust than Thread.sleep() in CI environments with resource contention.
     *
     * @param itemName the name of the item to check
     * @param timeoutMs maximum time to wait in milliseconds
     * @throws InterruptedException if interrupted while waiting
     */
    private void waitForStorage(String itemName, long timeoutMs) throws InterruptedException {
        long startTime = System.currentTimeMillis();
        int attempts = 0;

        while (System.currentTimeMillis() - startTime < timeoutMs) {
            attempts++;

            FilterCriteria criteria = new FilterCriteria();
            criteria.setItemName(itemName);
            criteria.setPageSize(1);

            try {
                Iterable<HistoricItem> results = service.query(criteria);
                if (results.iterator().hasNext()) {
                    long elapsed = System.currentTimeMillis() - startTime;
                    logger.info("Storage completed for '{}' after {}ms ({} attempts)", itemName, elapsed, attempts);
                    return; // Success!
                }
            } catch (Exception e) {
                // Query might fail if data not ready yet, continue polling
                logger.info("Query attempt {} failed: {}", attempts, e.getMessage());
            }

            Thread.sleep(POLL_INTERVAL_MS);
        }

        long elapsed = System.currentTimeMillis() - startTime;
        fail(String.format("Data for item '%s' was not persisted within %dms (%d polling attempts).", itemName, elapsed,
                attempts));
    }

    private void configureNumberItem(String suffix) throws Exception {
        when(numberItem.getName()).thenReturn("TestNumber" + suffix);
        when(numberItem.getState()).thenReturn(new DecimalType(42.5));
    }

    private void configureStringItem(String suffix) throws Exception {
        when(stringItem.getName()).thenReturn("TestString" + suffix);
        when(stringItem.getState()).thenReturn(new StringType("TestValue"));
    }

    private void configureSwitchItem(String suffix) throws Exception {
        when(switchItem.getName()).thenReturn("TestSwitch" + suffix);
        when(switchItem.getState()).thenReturn(OnOffType.ON);
    }

    @AfterEach
    void tearDown() throws Exception {
        if (service != null) {
            service.deactivate();
        }
    }

    // Test storing and retrieving a number value, with and without service reload in between.
    // With reloadAfterStore=true, this verifies that data is correctly persisted and can be retrieved
    // even after a restart.
    @ParameterizedTest
    @ValueSource(booleans = { true, false })
    void storeAndRetrieveNumberValue(boolean reloadAfterStore) throws Exception {
        logger.debug("Starting storeAndRetrieveNumberValue with reloadAfterStore={}", reloadAfterStore);
        configureNumberItem(reloadAfterStore ? "_PERSISTED" : "_MEMORY");

        // Store a value
        service.store(numberItem);

        if (reloadAfterStore) {
            service.deactivate();
            service.activate();
        }

        // Wait for background storage to complete
        waitForStorage(numberItem.getName(), STORAGE_TIMEOUT_MS);

        // Query the value back
        FilterCriteria criteria = new FilterCriteria();
        criteria.setItemName(numberItem.getName());
        criteria.setOrdering(FilterCriteria.Ordering.DESCENDING);
        criteria.setPageSize(1);
        criteria.setPageNumber(0);

        // HistoricItem will anyway only return last stored value for MapDb, but this should work without errors
        Iterable<HistoricItem> results = service.query(criteria);
        assertNotNull(results);

        // Verify the retrieved value
        HistoricItem item = results.iterator().next();
        assertNotNull(item);
        assertEquals(numberItem.getName(), item.getName());
        assertEquals(new DecimalType(42.5), item.getState());
        logger.debug("Ending storeAndRetrieveNumberValue with reloadAfterStore={}", reloadAfterStore);
    }

    @ParameterizedTest
    @ValueSource(booleans = { true, false })
    void storeAndRetrieveStringValue(boolean reloadAfterStore) throws Exception {
        logger.debug("Starting storeAndRetrieveStringValue with reloadAfterStore={}", reloadAfterStore);
        configureStringItem(reloadAfterStore ? "_PERSISTED" : "_MEMORY");

        // Store a value
        service.store(stringItem);

        if (reloadAfterStore) {
            service.deactivate();
            service.activate();
        }

        // Wait for background storage to complete
        waitForStorage(stringItem.getName(), STORAGE_TIMEOUT_MS);

        // Query the value back
        FilterCriteria criteria = new FilterCriteria();
        criteria.setItemName(stringItem.getName());
        criteria.setOrdering(FilterCriteria.Ordering.DESCENDING);
        criteria.setPageSize(1);
        criteria.setPageNumber(0);

        Iterable<HistoricItem> results = service.query(criteria);
        assertNotNull(results);

        // Verify the retrieved value
        // HistoricItem will anyway only return last stored value for MapDb, but this should work without errors
        HistoricItem item = results.iterator().next();
        assertNotNull(item);
        assertEquals(stringItem.getName(), item.getName());
        assertEquals(new StringType("TestValue"), item.getState());

        PersistedItem persistedItem = service.persistedItem(stringItem.getName(), null);
        assertNotNull(persistedItem);
        assertEquals(stringItem.getName(), persistedItem.getName());
        assertEquals(new StringType("TestValue"), persistedItem.getState());
        logger.debug("Ending storeAndRetrieveStringValue with reloadAfterStore={}", reloadAfterStore);
    }

    @ParameterizedTest
    @ValueSource(booleans = { true, false })
    void storeAndRetrieveSwitchValue(boolean reloadAfterStore) throws Exception {
        logger.debug("Starting storeAndRetrieveSwitchValue with reloadAfterStore={}", reloadAfterStore);
        configureSwitchItem(reloadAfterStore ? "_PERSISTED" : "_MEMORY");

        // Store a value
        service.store(switchItem);

        if (reloadAfterStore) {
            service.deactivate();
            service.activate();
        }

        // Wait for background storage to complete
        waitForStorage(switchItem.getName(), STORAGE_TIMEOUT_MS);

        // Query the value back
        FilterCriteria criteria = new FilterCriteria();
        criteria.setItemName(switchItem.getName());
        criteria.setOrdering(FilterCriteria.Ordering.DESCENDING);
        criteria.setPageSize(1);
        criteria.setPageNumber(0);

        Iterable<HistoricItem> results = service.query(criteria);
        assertNotNull(results);

        // Verify the retrieved value (converted back to OnOffType by toStateMapper)
        // HistoricItem will anyway only return last stored value for MapDb, but this should work without errors
        HistoricItem item = results.iterator().next();
        assertNotNull(item);
        assertEquals(switchItem.getName(), item.getName());
        assertEquals(OnOffType.ON, item.getState());

        PersistedItem persistedItem = service.persistedItem(switchItem.getName(), null);
        assertNotNull(persistedItem);
        assertEquals(switchItem.getName(), persistedItem.getName());
        assertEquals(OnOffType.ON, persistedItem.getState());
        logger.debug("Ending storeAndRetrieveSwitchValue with reloadAfterStore={}", reloadAfterStore);
    }

    @ParameterizedTest
    @ValueSource(booleans = { true, false })
    void queryWithTimeRange(boolean reloadAfterStore) throws Exception {
        logger.debug("Starting queryWithTimeRange with reloadAfterStore={}", reloadAfterStore);
        configureNumberItem(reloadAfterStore ? "_PERSISTED" : "_MEMORY");

        // Store a value
        service.store(numberItem);

        if (reloadAfterStore) {
            service.deactivate();
            service.activate();
        }

        // Wait for background storage to complete
        waitForStorage(numberItem.getName(), STORAGE_TIMEOUT_MS);

        // Query with time range
        FilterCriteria criteria = new FilterCriteria();
        criteria.setItemName(numberItem.getName());
        criteria.setBeginDate(ZonedDateTime.now(ZoneId.systemDefault()).minusHours(1));
        criteria.setEndDate(ZonedDateTime.now(ZoneId.systemDefault()).plusHours(1));
        criteria.setOrdering(FilterCriteria.Ordering.ASCENDING);

        // HistoricItem will anyway only return last stored value for MapDb, but this should work without errors
        Iterable<HistoricItem> results = service.query(criteria);
        assertNotNull(results);

        // Verify we got at least one result
        assertTrue(results.iterator().hasNext());

        // try to get a non-existing persisted item
        PersistedItem persistedItem = service.persistedItem("UnknownTestItem", null);
        assertNull(persistedItem);
        logger.debug("Ending queryWithTimeRange with reloadAfterStore={}", reloadAfterStore);
    }

    @Test
    void serviceIdIsCorrect() throws Exception {
        assertEquals("mapdb", service.getId());
    }

    @Test
    void labelIsCorrect() throws Exception {
        assertEquals("MapDB", service.getLabel(null));
        assertEquals("MapDB", service.getLabel(Locale.GERMAN));
    }

    @Test
    void defaultStrategiesAreRestoreAndChange() {
        assertEquals(List.of(PersistenceStrategy.Globals.RESTORE, PersistenceStrategy.Globals.CHANGE),
                service.getDefaultStrategies());
    }

    @Test
    void queryForUnknownItemReturnsEmptyIterable() {
        FilterCriteria criteria = new FilterCriteria();
        criteria.setItemName("NonExistentItemForQuery");
        Iterable<HistoricItem> results = service.query(criteria);
        assertNotNull(results);
        assertFalse(results.iterator().hasNext());
    }

    @ParameterizedTest
    @ValueSource(booleans = { true, false })
    void overwriteExistingItemKeepsOnlyLatestValue(boolean reloadAfterStore) throws Exception {
        String itemName = "TestOverwrite_" + (reloadAfterStore ? "PERSISTED" : "MEMORY");
        when(numberItem.getName()).thenReturn(itemName);
        when(numberItem.getState()).thenReturn(new DecimalType(10));
        service.store(numberItem);

        // Flush first write via deactivate/activate so ordering is deterministic even on current multi-threaded pool
        service.deactivate();
        service.activate();

        when(numberItem.getState()).thenReturn(new DecimalType(20));
        service.store(numberItem);

        service.deactivate();
        service.activate();

        if (!reloadAfterStore) {
            // Also verify overwriting again without reloading after the store
            when(numberItem.getState()).thenReturn(new DecimalType(30));
            service.store(numberItem);
            waitForState(itemName, new DecimalType(30), STORAGE_TIMEOUT_MS);
        }

        State expected = reloadAfterStore ? new DecimalType(20) : new DecimalType(30);

        FilterCriteria criteria = new FilterCriteria();
        criteria.setItemName(itemName);
        Iterable<HistoricItem> results = service.query(criteria);
        var iterator = results.iterator();
        assertTrue(iterator.hasNext());
        HistoricItem item = iterator.next();
        assertEquals(itemName, item.getName());
        assertEquals(expected, item.getState());
        assertFalse(iterator.hasNext(), "MapDB must return only a single (latest) value per item");

        PersistedItem persistedItem = service.persistedItem(itemName, null);
        assertNotNull(persistedItem);
        assertEquals(itemName, persistedItem.getName());
        assertEquals(expected, persistedItem.getState());
    }

    @ParameterizedTest
    @ValueSource(booleans = { true, false })
    void storeAndRetrieveWithAlias(boolean reloadAfterStore) throws Exception {
        String itemName = "TestAliasItem_" + (reloadAfterStore ? "PERSISTED" : "MEMORY");
        String alias = "TestAliasKey_" + (reloadAfterStore ? "PERSISTED" : "MEMORY");
        when(stringItem.getState()).thenReturn(new StringType("AliasedValue"));

        service.store(stringItem, alias);

        if (reloadAfterStore) {
            service.deactivate();
            service.activate();
        } else {
            waitForStorage(alias, STORAGE_TIMEOUT_MS);
        }

        // Not stored under raw item name
        assertNull(service.persistedItem(itemName, null));

        // persistedItem with alias returns the item with name set back to itemName
        PersistedItem persistedItem = service.persistedItem(itemName, alias);
        assertNotNull(persistedItem);
        assertEquals(itemName, persistedItem.getName());
        assertEquals(new StringType("AliasedValue"), persistedItem.getState());

        // query looks up by the stored key (alias)
        FilterCriteria criteria = new FilterCriteria();
        criteria.setItemName(alias);
        Iterable<HistoricItem> results = service.query(criteria);
        assertTrue(results.iterator().hasNext());
        HistoricItem historic = results.iterator().next();
        assertEquals(alias, historic.getName());
        assertEquals(new StringType("AliasedValue"), historic.getState());
    }

    @Test
    void storeWithNullAliasFallsBackToItemName() throws Exception {
        String itemName = "TestNullAliasFallback";
        when(stringItem.getName()).thenReturn(itemName);
        when(stringItem.getState()).thenReturn(new StringType("FallbackValue"));

        service.store(stringItem, null);
        service.deactivate();
        service.activate();

        PersistedItem persistedItem = service.persistedItem(itemName, null);
        assertNotNull(persistedItem);
        assertEquals(itemName, persistedItem.getName());
        assertEquals(new StringType("FallbackValue"), persistedItem.getState());
    }

    @Test
    void undefStatesAreNotStoredAndDoNotOverwriteExistingState() throws Exception {
        String undefOnlyItem = "TestUndefOnly";
        when(stringItem.getName()).thenReturn(undefOnlyItem);
        when(stringItem.getState()).thenReturn(UnDefType.NULL);
        service.store(stringItem);
        when(stringItem.getState()).thenReturn(UnDefType.UNDEF);
        service.store(stringItem);

        service.deactivate();
        service.activate();

        assertNull(service.persistedItem(undefOnlyItem, null));

        // Now store a valid state, then attempt to overwrite with NULL and UNDEF
        String preservedItem = "TestPreservedOnUndef";
        when(stringItem.getName()).thenReturn(preservedItem);
        when(stringItem.getState()).thenReturn(new StringType("KeepMe"));
        service.store(stringItem);
        service.deactivate();
        service.activate();

        when(stringItem.getState()).thenReturn(UnDefType.NULL);
        service.store(stringItem);
        when(stringItem.getState()).thenReturn(UnDefType.UNDEF);
        service.store(stringItem);
        service.deactivate();
        service.activate();

        PersistedItem persisted = service.persistedItem(preservedItem, null);
        assertNotNull(persisted);
        assertEquals(new StringType("KeepMe"), persisted.getState());
    }

    @ParameterizedTest
    @ValueSource(booleans = { true, false })
    void timestampsLastStateAndLastStateChangeArePersisted(boolean reloadAfterStore) throws Exception {
        String itemName = "TestMetadata_" + (reloadAfterStore ? "PERSISTED" : "MEMORY");
        ZonedDateTime lastUpdate = ZonedDateTime.of(2026, 6, 15, 14, 30, 45, 0, ZoneId.systemDefault());
        ZonedDateTime lastChange = ZonedDateTime.of(2026, 6, 15, 14, 0, 10, 0, ZoneId.systemDefault());

        Item mockItem = mock(Item.class);
        when(mockItem.getName()).thenReturn(itemName);
        when(mockItem.getState()).thenReturn(new DecimalType(23.4));
        when(mockItem.getLastState()).thenReturn(new DecimalType(22.1));
        when(mockItem.getLastStateUpdate()).thenReturn(lastUpdate);
        when(mockItem.getLastStateChange()).thenReturn(lastChange);

        service.store(mockItem);

        if (reloadAfterStore) {
            service.deactivate();
            service.activate();
        } else {
            waitForStorage(itemName, STORAGE_TIMEOUT_MS);
        }

        PersistedItem persisted = service.persistedItem(itemName, null);
        assertNotNull(persisted);
        assertEquals(itemName, persisted.getName());
        assertEquals(new DecimalType(23.4), persisted.getState());
        assertEquals(new DecimalType(22.1), persisted.getLastState());
        assertEquals(lastUpdate.truncatedTo(ChronoUnit.SECONDS),
                persisted.getTimestamp().truncatedTo(ChronoUnit.SECONDS));
        assertNotNull(persisted.getLastStateChange());
        assertEquals(lastChange.truncatedTo(ChronoUnit.SECONDS),
                persisted.getLastStateChange().truncatedTo(ChronoUnit.SECONDS));
    }

    @Test
    void nullTimestampsDefaultTimestampAndKeepNullLastStateFields() throws Exception {
        String itemName = "TestNullMetadata";
        ZonedDateTime beforeStore = ZonedDateTime.now(ZoneId.systemDefault()).truncatedTo(ChronoUnit.SECONDS)
                .minusSeconds(2);

        Item mockItem = mock(Item.class);
        when(mockItem.getName()).thenReturn(itemName);
        when(mockItem.getState()).thenReturn(OnOffType.OFF);
        when(mockItem.getLastState()).thenReturn(null);
        when(mockItem.getLastStateUpdate()).thenReturn(null);
        when(mockItem.getLastStateChange()).thenReturn(null);

        service.store(mockItem);
        service.deactivate();
        service.activate();

        ZonedDateTime afterStore = ZonedDateTime.now(ZoneId.systemDefault()).truncatedTo(ChronoUnit.SECONDS)
                .plusSeconds(2);

        PersistedItem persisted = service.persistedItem(itemName, null);
        assertNotNull(persisted);
        assertEquals(OnOffType.OFF, persisted.getState());
        assertNull(persisted.getLastState());
        assertNull(persisted.getLastStateChange());
        assertNotNull(persisted.getTimestamp());
        assertFalse(persisted.getTimestamp().isBefore(beforeStore));
        assertFalse(persisted.getTimestamp().isAfter(afterStore));
    }

    @ParameterizedTest
    @ValueSource(booleans = { true, false })
    void getItemInfoReturnsStoredItemsWithCountOneAndLatestTimestamp(boolean reloadAfterStore) throws Exception {
        String item1 = "TestItemInfo1_" + (reloadAfterStore ? "PERSISTED" : "MEMORY");
        String item2 = "TestItemInfo2_" + (reloadAfterStore ? "PERSISTED" : "MEMORY");

        when(numberItem.getName()).thenReturn(item1);
        when(numberItem.getState()).thenReturn(new DecimalType(1));
        when(stringItem.getName()).thenReturn(item2);
        when(stringItem.getState()).thenReturn(new StringType("two"));

        service.store(numberItem);
        service.store(stringItem);

        if (reloadAfterStore) {
            service.deactivate();
            service.activate();
        } else {
            waitForStorage(item1, STORAGE_TIMEOUT_MS);
            waitForStorage(item2, STORAGE_TIMEOUT_MS);
        }

        Set<PersistenceItemInfo> infos = service.getItemInfo();
        assertNotNull(infos);
        Map<String, PersistenceItemInfo> byName = infos.stream()
                .collect(Collectors.toMap(PersistenceItemInfo::getName, Function.identity()));

        PersistenceItemInfo info1 = byName.get(item1);
        assertNotNull(info1);
        assertEquals(Integer.valueOf(1), info1.getCount());
        assertNull(info1.getEarliest());
        assertNotNull(info1.getLatest());

        PersistenceItemInfo info2 = byName.get(item2);
        assertNotNull(info2);
        assertEquals(Integer.valueOf(1), info2.getCount());
        assertNull(info2.getEarliest());
        assertNotNull(info2.getLatest());
    }

    @Test
    void storeWhileDeactivatedIsSkipped() throws Exception {
        String itemName = "TestStoredWhileInactive";
        when(stringItem.getName()).thenReturn(itemName);
        lenient().when(stringItem.getState()).thenReturn(new StringType("ShouldNotBeStored"));

        service.deactivate();
        service.store(stringItem);
        service.activate();

        assertNull(service.persistedItem(itemName, null));
    }

    @Test
    void storeAndRetrieveVariousStateTypesAcrossReload() throws Exception {
        Map<String, State> testStates = Map.of("TestType_Quantity", QuantityType.valueOf("21.5 °C"),
                "TestType_QuantityUnit", new QuantityType<>(100, SIUnits.METRE), "TestType_DateTime",
                new DateTimeType("2026-12-18T19:00:00.000+0200"), "TestType_HSB", HSBType.GREEN, "TestType_Percent",
                new PercentType(75), "TestType_Point", new PointType("52.520008,13.404954,34"), "TestType_Contact",
                OpenClosedType.OPEN, "TestType_Rollershutter", UpDownType.UP, "TestType_Player", PlayPauseType.PLAY,
                "TestType_Rewind", RewindFastforwardType.FASTFORWARD);

        for (var entry : testStates.entrySet()) {
            Item item = mock(Item.class);
            when(item.getName()).thenReturn(entry.getKey());
            when(item.getState()).thenReturn(entry.getValue());
            service.store(item);
        }

        service.deactivate();
        service.activate();

        for (var entry : testStates.entrySet()) {
            PersistedItem persisted = service.persistedItem(entry.getKey(), null);
            assertNotNull(persisted, "Expected persisted item for " + entry.getKey());
            assertEquals(entry.getKey(), persisted.getName());
            assertEquals(entry.getValue(), persisted.getState(), "State mismatch for " + entry.getKey());
        }
    }

    private void waitForState(String itemName, State expectedState, long timeoutMs) throws InterruptedException {
        long startTime = System.currentTimeMillis();
        while (System.currentTimeMillis() - startTime < timeoutMs) {
            PersistedItem persisted = service.persistedItem(itemName, null);
            if (persisted != null && expectedState.equals(persisted.getState())) {
                return;
            }
            Thread.sleep(POLL_INTERVAL_MS);
        }
        fail("Item '" + itemName + "' did not reach expected state '" + expectedState + "' within " + timeoutMs + "ms");
    }

    private void waitForCommits(long minCommits, long timeoutMs) throws InterruptedException {
        long startTime = System.currentTimeMillis();
        while (System.currentTimeMillis() - startTime < timeoutMs) {
            if (service.getCommitCount() >= minCommits) {
                return;
            }
            Thread.sleep(50);
        }
        fail("Expected at least " + minCommits + " commit(s), but got " + service.getCommitCount() + " within "
                + timeoutMs + "ms");
    }

    @Test
    void coalescesRapidUpdatesIntoSingleCommitWhenCommitIntervalPositive() throws Exception {
        service.deactivate();
        service = new MapDbPersistenceService(tempDir);
        service.activate(Map.of("commitInterval", 60));

        String itemName = "TestCoalesceItem";
        for (int i = 1; i <= 100; i++) {
            Item item = mock(Item.class);
            when(item.getName()).thenReturn(itemName);
            when(item.getState()).thenReturn(new DecimalType(i));
            service.store(item);
        }

        // No disk commit should have occurred yet because commitInterval is 60s
        assertEquals(0, service.getCommitCount());

        // Reads must immediately reflect the latest buffered value even before commit
        PersistedItem buffered = service.persistedItem(itemName, null);
        assertNotNull(buffered);
        assertEquals(new DecimalType(100), buffered.getState());

        FilterCriteria criteria = new FilterCriteria();
        criteria.setItemName(itemName);
        Iterable<HistoricItem> queryResults = service.query(criteria);
        assertTrue(queryResults.iterator().hasNext());
        assertEquals(new DecimalType(100), queryResults.iterator().next().getState());

        Set<PersistenceItemInfo> infos = service.getItemInfo();
        assertTrue(infos.stream().anyMatch(info -> itemName.equals(info.getName())));

        // Deactivate flushes all 100 coalesced updates in a single commit
        service.deactivate();
        assertEquals(1, service.getCommitCount());

        // Reload and verify latest value survived
        service.activate(Map.of("commitInterval", 60));
        PersistedItem persisted = service.persistedItem(itemName, null);
        assertNotNull(persisted);
        assertEquals(new DecimalType(100), persisted.getState());
    }

    private ScheduledExecutorService mockPeriodicScheduler(AtomicReference<Runnable> periodicTask) {
        ScheduledExecutorService controlledScheduler = mock(ScheduledExecutorService.class);
        ScheduledFuture<?> future = mock(ScheduledFuture.class);
        when(controlledScheduler.scheduleWithFixedDelay(any(Runnable.class), anyLong(), anyLong(), any(TimeUnit.class)))
                .thenAnswer(invocation -> {
                    periodicTask.set(invocation.getArgument(0));
                    return future;
                });
        return controlledScheduler;
    }

    @Test
    void batchesMultipleItemsIntoSinglePeriodicCommit() throws Exception {
        service.deactivate();

        AtomicReference<Runnable> periodicTask = new AtomicReference<>();
        ScheduledExecutorService controlledScheduler = mockPeriodicScheduler(periodicTask);

        AtomicReference<DB> openedDb = new AtomicReference<>();
        service = new MapDbPersistenceService(tempDir, controlledScheduler, 100) {
            @Override
            protected DB openDatabase(File dbFile) {
                DB db = super.openDatabase(dbFile);
                openedDb.set(db);
                return db;
            }
        };
        service.activate(Map.of("commitInterval", 1));
        assertNotNull(periodicTask.get(), "Periodic flush task should be scheduled");

        int itemCount = 20;
        for (int i = 0; i < itemCount; i++) {
            Item item = mock(Item.class);
            when(item.getName()).thenReturn("BatchItem_" + i);
            when(item.getState()).thenReturn(new DecimalType(i));
            service.store(item);
        }

        // Before the controlled tick, nothing has been committed
        assertEquals(0, service.getCommitCount());

        // Run a single controlled periodic flush tick after all 20 items are buffered
        periodicTask.get().run();
        assertEquals(1, service.getCommitCount(), "All 20 items should be flushed in a single batched commit");

        // Verify all 20 items are already committed in MapDB BEFORE shutdown/deactivate
        Map<String, String> onDiskMap = openedDb.get().getTreeMap("itemStore");
        for (int i = 0; i < itemCount; i++) {
            assertTrue(onDiskMap.containsKey("BatchItem_" + i),
                    "BatchItem_" + i + " should be on disk before deactivate()");
        }

        // Deactivate should not need to perform another commit
        service.deactivate();
        assertEquals(1, service.getCommitCount(), "Shutdown should not perform an additional commit");

        // Reload and verify all 20 items deserialize with expected values
        service = new MapDbPersistenceService(tempDir);
        service.activate(Map.of("commitInterval", 1));
        for (int i = 0; i < itemCount; i++) {
            PersistedItem persisted = service.persistedItem("BatchItem_" + i, null);
            assertNotNull(persisted, "Missing persisted BatchItem_" + i);
            assertEquals(new DecimalType(i), persisted.getState());
        }
    }

    @Test
    void failedCommitWithZeroCommitIntervalRetriesWithoutSecondStore() throws Exception {
        service.deactivate();

        ScheduledExecutorService retryScheduler = Executors.newSingleThreadScheduledExecutor();
        AtomicBoolean failNextCommit = new AtomicBoolean(false);
        AtomicInteger commitAttempts = new AtomicInteger(0);
        try {
            service = new MapDbPersistenceService(tempDir, retryScheduler, 100) {
                @Override
                protected DB openDatabase(File dbFile) {
                    DB spyDb = spy(super.openDatabase(dbFile));
                    doAnswer(invocation -> {
                        if (failNextCommit.compareAndSet(true, false)) {
                            commitAttempts.incrementAndGet();
                            throw new IllegalStateException("Simulated transient commit failure");
                        }
                        commitAttempts.incrementAndGet();
                        return invocation.callRealMethod();
                    }).when(spyDb).commit();
                    return spyDb;
                }
            };
            service.activate(Map.of("commitInterval", 0));
            commitAttempts.set(0);
            failNextCommit.set(true);

            String itemName = "TestRetryAfterFailure";
            when(stringItem.getName()).thenReturn(itemName);
            when(stringItem.getState()).thenReturn(new StringType("RecoveredValue"));

            // Store once; first commit fails, delayed retry must commit without a second store()
            service.store(stringItem);

            waitForCommits(1, 5000);
            assertEquals(2, commitAttempts.get(), "Expected initial failed commit followed by one successful retry");
            assertEquals(1, service.getCommitCount());

            service.deactivate();
            assertEquals(1, service.getCommitCount(), "Item should already be committed before deactivate()");

            service = new MapDbPersistenceService(tempDir);
            service.activate();
            PersistedItem persisted = service.persistedItem(itemName, null);
            assertNotNull(persisted);
            assertEquals(new StringType("RecoveredValue"), persisted.getState());
        } finally {
            retryScheduler.shutdownNow();
        }
    }

    @Test
    void ioErrorDuringPeriodicFlushDoesNotStopSubsequentScheduledFlushes() throws Exception {
        service.deactivate();

        ScheduledExecutorService periodicScheduler = Executors.newSingleThreadScheduledExecutor();
        AtomicBoolean failNextCommit = new AtomicBoolean(false);
        AtomicInteger commitAttempts = new AtomicInteger(0);
        AtomicReference<DB> openedDb = new AtomicReference<>();
        try {
            service = new MapDbPersistenceService(tempDir, periodicScheduler, 100) {
                @Override
                protected DB openDatabase(File dbFile) {
                    DB spyDb = spy(super.openDatabase(dbFile));
                    openedDb.set(spyDb);
                    doAnswer(invocation -> {
                        if (failNextCommit.compareAndSet(true, false)) {
                            commitAttempts.incrementAndGet();
                            throw new IOError(new IOException("Simulated MapDB disk full"));
                        }
                        commitAttempts.incrementAndGet();
                        return invocation.callRealMethod();
                    }).when(spyDb).commit();
                    return spyDb;
                }
            };
            service.activate(Map.of("commitInterval", 1));
            commitAttempts.set(0);
            failNextCommit.set(true);

            String itemName = "TestIOErrorRecovery";
            when(stringItem.getName()).thenReturn(itemName);
            when(stringItem.getState()).thenReturn(new StringType("RecoveredAfterIOError"));
            service.store(stringItem);

            // First scheduled tick throws IOError; periodic task must survive and commit on the next tick
            waitForCommits(1, 5000);
            assertTrue(commitAttempts.get() >= 2, "Expected at least one failed attempt and one successful commit");

            Map<String, String> onDiskMap = openedDb.get().getTreeMap("itemStore");
            assertTrue(onDiskMap.containsKey(itemName), "Item should be committed on disk before deactivate()");

            service.deactivate();
            assertEquals(1, service.getCommitCount());

            service = new MapDbPersistenceService(tempDir);
            service.activate();
            PersistedItem persisted = service.persistedItem(itemName, null);
            assertNotNull(persisted);
            assertEquals(new StringType("RecoveredAfterIOError"), persisted.getState());
        } finally {
            periodicScheduler.shutdownNow();
        }
    }

    @Test
    void mutatingReturnedItemInfoTimestampDoesNotAffectBufferedWrite() throws Exception {
        service.deactivate();
        service = new MapDbPersistenceService(tempDir);
        service.activate(Map.of("commitInterval", 60));

        String itemName = "TestDefensiveTimestampCopy";
        ZonedDateTime expectedTimestamp = ZonedDateTime.of(2026, 6, 15, 14, 30, 45, 0, ZoneId.systemDefault());

        Item mockItem = mock(Item.class);
        when(mockItem.getName()).thenReturn(itemName);
        when(mockItem.getState()).thenReturn(new DecimalType(12.3));
        when(mockItem.getLastStateUpdate()).thenReturn(expectedTimestamp);
        service.store(mockItem);

        // Mutate the Date returned by getItemInfo().getLatest() while the write is still buffered
        PersistenceItemInfo info = service.getItemInfo().stream().filter(i -> itemName.equals(i.getName())).findFirst()
                .orElseThrow();
        Date returnedDate = info.getLatest();
        assertNotNull(returnedDate);
        returnedDate.setTime(0L);

        // Flush to disk and reload; persisted timestamp must be unaffected by the caller's mutation
        service.deactivate();
        service.activate();

        PersistedItem persisted = service.persistedItem(itemName, null);
        assertNotNull(persisted);
        assertEquals(expectedTimestamp.truncatedTo(ChronoUnit.SECONDS),
                persisted.getTimestamp().truncatedTo(ChronoUnit.SECONDS));
    }

    @Test
    void getItemInfoDoesNotMissItemFlushedDuringDiskScan() throws Exception {
        service.deactivate();

        AtomicReference<Runnable> periodicTask = new AtomicReference<>();
        ScheduledExecutorService controlledScheduler = mockPeriodicScheduler(periodicTask);

        AtomicReference<Boolean> triggerFlushOnNextScan = new AtomicReference<>(Boolean.FALSE);
        service = new MapDbPersistenceService(tempDir, controlledScheduler, 100) {
            @Override
            protected DB openDatabase(File dbFile) {
                DB spyDb = spy(super.openDatabase(dbFile));
                DB.BTreeMapMaker maker = spy(spyDb.createTreeMap("itemStore"));
                Map<String, String> realMap = maker.makeOrGet();
                Map<String, String> interceptingMap = spy(realMap);
                doAnswer(invocation -> {
                    if (Boolean.TRUE.equals(triggerFlushOnNextScan.getAndSet(Boolean.FALSE))) {
                        // Return snapshot before flush, then flush and remove from pendingWrites
                        var diskSnapshotBeforeFlush = List.copyOf(realMap.values());
                        periodicTask.get().run();
                        return diskSnapshotBeforeFlush;
                    }
                    return invocation.callRealMethod();
                }).when(interceptingMap).values();
                doReturn(maker).when(spyDb).createTreeMap("itemStore");
                doReturn(interceptingMap).when(maker).makeOrGet();
                return spyDb;
            }
        };
        service.activate(Map.of("commitInterval", 60));

        String itemName = "TestFlushDuringGetItemInfo";
        when(stringItem.getName()).thenReturn(itemName);
        when(stringItem.getState()).thenReturn(new StringType("BufferedValue"));
        service.store(stringItem);

        // Trigger a flush in the middle of getItemInfo()'s disk scan
        triggerFlushOnNextScan.set(Boolean.TRUE);
        Set<PersistenceItemInfo> infos = service.getItemInfo();
        assertEquals(1, service.getCommitCount(), "Flush should have executed during disk scan");
        assertTrue(infos.stream().anyMatch(info -> itemName.equals(info.getName())),
                "getItemInfo() must not omit an item that was buffered when the call started");
    }

    @Test
    void periodicFlushDoesNotCommitWhenNoItemsChanged() throws Exception {
        service.deactivate();
        service = new MapDbPersistenceService(tempDir);
        service.activate(Map.of("commitInterval", 1));

        Thread.sleep(1300);
        assertEquals(0, service.getCommitCount(), "Idle service must not perform any commits");
    }

    @Test
    void modifiedToZeroCommitIntervalFlushesPendingWritesImmediately() throws Exception {
        service.deactivate();
        service = new MapDbPersistenceService(tempDir);
        service.activate(Map.of("commitInterval", 60));

        String itemName = "TestModifiedFlush";
        when(stringItem.getName()).thenReturn(itemName);
        when(stringItem.getState()).thenReturn(new StringType("PendingBeforeModify"));
        service.store(stringItem);

        assertEquals(0, service.getCommitCount());

        service.modified(Map.of("commitInterval", "0"));
        waitForCommits(1, 5000);
        assertEquals(1, service.getCommitCount());
    }

    @Test
    void invalidAndNegativeCommitIntervalConfigFallsBackSafely() throws Exception {
        service.deactivate();
        service = new MapDbPersistenceService(tempDir);
        service.activate(Map.of("commitInterval", "not-a-number"));

        when(stringItem.getName()).thenReturn("TestInvalidConfig");
        when(stringItem.getState()).thenReturn(new StringType("Works"));
        service.store(stringItem);
        waitForCommits(1, 5000);
        assertEquals(1, service.getCommitCount());

        service.modified(Map.of("commitInterval", -10));
        when(stringItem.getState()).thenReturn(new StringType("StillWorks"));
        service.store(stringItem);
        waitForCommits(2, 5000);
        assertEquals(2, service.getCommitCount());
    }

    @Test
    void queryWithNullItemNameReturnsEmptyIterable() {
        FilterCriteria criteria = new FilterCriteria();
        Iterable<HistoricItem> results = service.query(criteria);
        assertNotNull(results);
        assertFalse(results.iterator().hasNext());
    }

    @Test
    void readsOnUnactivatedServiceReturnEmptyWithoutThrowing() {
        MapDbPersistenceService unactivated = new MapDbPersistenceService(tempDir);
        FilterCriteria criteria = new FilterCriteria();
        criteria.setItemName("AnyItem");
        assertFalse(unactivated.query(criteria).iterator().hasNext());
        assertNull(unactivated.persistedItem("AnyItem", null));
        assertTrue(unactivated.getItemInfo().isEmpty());
    }

    @Test
    void malformedJsonInDatabaseDoesNotCrashQueriesOrItemInfo() throws Exception {
        service.deactivate();

        // Inject malformed JSON directly into storage.mapdb
        DB rawDb = DBMaker.newFileDB(tempDir.resolve("storage.mapdb").toFile()).make();
        try {
            Map<String, String> rawMap = rawDb.createTreeMap("itemStore").makeOrGet();
            rawMap.put("CorruptedItem", "{not valid json");
            rawDb.commit();
        } finally {
            rawDb.close();
        }

        service.activate();

        assertNull(service.persistedItem("CorruptedItem", null));

        FilterCriteria criteria = new FilterCriteria();
        criteria.setItemName("CorruptedItem");
        assertFalse(service.query(criteria).iterator().hasNext());

        Set<PersistenceItemInfo> infos = service.getItemInfo();
        assertNotNull(infos);
        assertTrue(infos.stream().noneMatch(info -> "CorruptedItem".equals(info.getName())));
    }

    @Test
    void serializationFailureForOneItemDoesNotBlockOtherItemsInBatch() throws Exception {
        service.deactivate();
        service = new MapDbPersistenceService(tempDir);
        service.activate(Map.of("commitInterval", 60));

        // Poison item whose State.toFullString() throws during serialization
        State throwingState = mock(State.class);
        when(throwingState.toFullString()).thenThrow(new IllegalStateException("Simulated serialization failure"));
        Item poisonItem = mock(Item.class);
        when(poisonItem.getName()).thenReturn("PoisonItem");
        when(poisonItem.getState()).thenReturn(throwingState);

        when(stringItem.getName()).thenReturn("HealthyItem");
        when(stringItem.getState()).thenReturn(new StringType("StillPersisted"));

        service.store(poisonItem);
        service.store(stringItem);

        // Deactivate flushes batch: poison item must be dropped, healthy item must commit
        service.deactivate();
        assertEquals(1, service.getCommitCount());

        service.activate();
        assertNull(service.persistedItem("PoisonItem", null));
        PersistedItem healthy = service.persistedItem("HealthyItem", null);
        assertNotNull(healthy);
        assertEquals(new StringType("StillPersisted"), healthy.getState());
    }

    @Test
    void persistedItemReturnsNullWhenStoredStateCannotBeRestored() throws Exception {
        logger.debug("Starting persistedItemReturnsNullWhenStoredStateCannotBeRestored");
        String itemName = "TestBrokenState";
        when(numberItem.getName()).thenReturn(itemName);

        // A real State whose class round-trips fine, but whose value string can no longer be
        // parsed back into that type on restore. StateTypeAdapter must return null rather
        // than let a broken record surface as a "valid" persisted item.
        DecimalType brokenState = spy(new DecimalType(42.5));
        when(brokenState.toFullString()).thenReturn("not-a-number");
        when(numberItem.getState()).thenReturn(brokenState);

        service.store(numberItem);

        // Use the wait in deactivate to make sure the value is stored. waitForStorage() would call query() which would
        // fail because the state is broken.
        service.deactivate();
        service.activate();

        PersistedItem persistedItem = service.persistedItem(itemName, null);
        assertNull(persistedItem, "A record with an unparsable state must not be restored as a valid persisted item");

        FilterCriteria criteria = new FilterCriteria();
        criteria.setItemName(itemName);
        criteria.setPageSize(1);
        Iterable<HistoricItem> results = service.query(criteria);
        assertFalse(results.iterator().hasNext(),
                "A record with an unparsable state must not be returned from query() either");
        logger.debug("Ending persistedItemReturnsNullWhenStoredStateCannotBeRestored");
    }

    /*
     * Does not make much sense, MapDb stores only last value and creates a new DB on failures
     * void checkMapDbFormatCompatibility() throws Exception {
     * ...
     * }
     */
}
