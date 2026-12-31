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
package org.openhab.persistence.mvstore.internal;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.temporal.ChronoUnit;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

import org.h2.mvstore.DataUtils;
import org.h2.mvstore.MVMap;
import org.h2.mvstore.MVStore;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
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
import org.openhab.core.library.types.RawType;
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

/**
 * Tests for {@link MvStorePersistenceService}.
 *
 * @author Pauli Anttila - Initial contribution
 */
@ExtendWith(MockitoExtension.class)
class MvStorePersistenceServiceTest {

    @TempDir
    private Path tempDir;

    @Mock
    private NumberItem numberItem;

    @Mock
    private SwitchItem switchItem;

    @Mock
    private StringItem stringItem;

    private MvStorePersistenceService service;

    @BeforeEach
    void setUp() {
        service = new MvStorePersistenceService(tempDir);
        service.activate();
    }

    @AfterEach
    void tearDown() {
        if (service != null) {
            service.deactivate();
        }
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

    private void assertPersistedState(String itemName, String alias, State expectedState) {
        PersistedItem persisted = service.persistedItem(itemName, alias);
        assertNotNull(persisted, "Expected persisted item for " + itemName);
        assertEquals(expectedState, persisted.getState());
    }

    private void assertPersistedState(String itemName, State expectedState) {
        assertPersistedState(itemName, null, expectedState);
    }

    @Test
    void serviceMetadataAndDefaultsAreCorrect() {
        assertEquals("mvstore", service.getId());
        assertEquals("MVStore", service.getLabel(null));
        assertEquals("MVStore", service.getLabel(Locale.GERMAN));
        assertEquals(List.of(PersistenceStrategy.Globals.RESTORE, PersistenceStrategy.Globals.CHANGE),
                service.getSuggestedStrategies());
        assertEquals(5, service.getConfiguration().commitInterval);
        assertEquals(MvStoreConfiguration.Compression.LZF, service.getConfiguration().compression);
    }

    @ParameterizedTest
    @ValueSource(booleans = { true, false })
    void storeAndRetrieveBasicTypes(boolean reloadAfterStore) {
        when(numberItem.getName()).thenReturn("TestNumber");
        when(numberItem.getState()).thenReturn(new DecimalType(42.5));
        when(stringItem.getName()).thenReturn("TestString");
        when(stringItem.getState()).thenReturn(new StringType("TestValue"));
        when(switchItem.getName()).thenReturn("TestSwitch");
        when(switchItem.getState()).thenReturn(OnOffType.ON);

        service.store(numberItem);
        service.store(stringItem);
        service.store(switchItem);

        if (reloadAfterStore) {
            service.deactivate();
            service.activate();
        }

        assertPersistedState("TestNumber", new DecimalType(42.5));
        assertPersistedState("TestString", new StringType("TestValue"));
        assertPersistedState("TestSwitch", OnOffType.ON);

        FilterCriteria criteria = new FilterCriteria();
        criteria.setItemName("TestNumber");
        Iterable<HistoricItem> results = service.query(criteria);
        assertTrue(results.iterator().hasNext());
        assertEquals(new DecimalType(42.5), results.iterator().next().getState());
    }

    @Test
    void storeAndRetrieveAllStateTypesAcrossReload() {
        Map<String, State> testStates = Map.ofEntries(Map.entry("Type_Quantity", QuantityType.valueOf("21.5 °C")),
                Map.entry("Type_QuantityUnit", new QuantityType<>(100, SIUnits.METRE)),
                Map.entry("Type_DateTime", new DateTimeType("2026-12-18T19:00:00.000+0200")),
                Map.entry("Type_HSB", HSBType.GREEN), Map.entry("Type_Percent", new PercentType(75)),
                Map.entry("Type_Point", new PointType("52.520008,13.404954,34")),
                Map.entry("Type_Contact", OpenClosedType.OPEN), Map.entry("Type_Rollershutter", UpDownType.UP),
                Map.entry("Type_Player", PlayPauseType.PLAY),
                Map.entry("Type_Rewind", RewindFastforwardType.FASTFORWARD),
                Map.entry("Type_Raw", new RawType(new byte[] { 10, 20, 30, 40 }, "application/octet-stream")));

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
            assertNotNull(persisted, "Missing persisted item " + entry.getKey());
            assertEquals(entry.getKey(), persisted.getName());
            assertEquals(entry.getValue(), persisted.getState());
        }
    }

    @ParameterizedTest
    @ValueSource(booleans = { true, false })
    void overwriteExistingItemKeepsOnlyLatestValue(boolean reloadAfterStore) {
        when(numberItem.getName()).thenReturn("TestOverwrite");
        when(numberItem.getState()).thenReturn(new DecimalType(10));
        service.store(numberItem);
        when(numberItem.getState()).thenReturn(new DecimalType(20));
        service.store(numberItem);

        if (reloadAfterStore) {
            service.deactivate();
            service.activate();
        }

        FilterCriteria criteria = new FilterCriteria();
        criteria.setItemName("TestOverwrite");
        var iterator = service.query(criteria).iterator();
        assertTrue(iterator.hasNext());
        assertEquals(new DecimalType(20), iterator.next().getState());
        assertFalse(iterator.hasNext());
    }

    @ParameterizedTest
    @ValueSource(booleans = { true, false })
    void storeAndRetrieveWithAlias(boolean reloadAfterStore) {
        String itemName = "TestAliasItem";
        String alias = "TestAliasKey";
        when(stringItem.getState()).thenReturn(new StringType("AliasedValue"));

        service.store(stringItem, alias);

        if (reloadAfterStore) {
            service.deactivate();
            service.activate();
        }

        assertNull(service.persistedItem(itemName, null));

        PersistedItem persisted = service.persistedItem(itemName, alias);
        assertNotNull(persisted);
        assertEquals(itemName, persisted.getName());
        assertEquals(new StringType("AliasedValue"), persisted.getState());

        FilterCriteria criteria = new FilterCriteria();
        criteria.setItemName(alias);
        HistoricItem historic = service.query(criteria).iterator().next();
        assertEquals(alias, historic.getName());
        assertEquals(new StringType("AliasedValue"), historic.getState());
    }

    @Test
    void undefStatesAreSkippedAndPreserveExistingState() {
        when(stringItem.getName()).thenReturn("TestUndef");
        when(stringItem.getState()).thenReturn(UnDefType.NULL);
        service.store(stringItem);
        when(stringItem.getState()).thenReturn(UnDefType.UNDEF);
        service.store(stringItem);
        assertNull(service.persistedItem("TestUndef", null));

        when(stringItem.getState()).thenReturn(new StringType("KeepMe"));
        service.store(stringItem);
        when(stringItem.getState()).thenReturn(UnDefType.NULL);
        service.store(stringItem);
        when(stringItem.getState()).thenReturn(UnDefType.UNDEF);
        service.store(stringItem);

        service.deactivate();
        service.activate();

        PersistedItem persisted = service.persistedItem("TestUndef", null);
        assertNotNull(persisted);
        assertEquals(new StringType("KeepMe"), persisted.getState());
    }

    @ParameterizedTest
    @ValueSource(booleans = { true, false })
    void timestampsLastStateAndLastStateChangeArePersisted(boolean reloadAfterStore) {
        ZonedDateTime lastUpdate = ZonedDateTime.of(2026, 6, 15, 14, 30, 45, 0, ZoneId.systemDefault());
        ZonedDateTime lastChange = ZonedDateTime.of(2026, 6, 15, 14, 0, 10, 0, ZoneId.systemDefault());

        Item item = mock(Item.class);
        when(item.getName()).thenReturn("TestMeta");
        when(item.getState()).thenReturn(new DecimalType(23.4));
        when(item.getLastState()).thenReturn(new DecimalType(22.1));
        when(item.getLastStateUpdate()).thenReturn(lastUpdate);
        when(item.getLastStateChange()).thenReturn(lastChange);

        service.store(item);

        if (reloadAfterStore) {
            service.deactivate();
            service.activate();
        }

        PersistedItem persisted = service.persistedItem("TestMeta", null);
        assertNotNull(persisted);
        assertEquals(new DecimalType(23.4), persisted.getState());
        assertEquals(new DecimalType(22.1), persisted.getLastState());
        assertEquals(lastUpdate.truncatedTo(ChronoUnit.SECONDS),
                persisted.getTimestamp().truncatedTo(ChronoUnit.SECONDS));
        ZonedDateTime persistedLastStateChange = persisted.getLastStateChange();
        assertNotNull(persistedLastStateChange);
        assertEquals(lastChange.truncatedTo(ChronoUnit.SECONDS),
                persistedLastStateChange.truncatedTo(ChronoUnit.SECONDS));
    }

    @ParameterizedTest
    @ValueSource(booleans = { true, false })
    void getItemInfoReturnsStoredItems(boolean reloadAfterStore) {
        when(numberItem.getName()).thenReturn("Info1");
        when(numberItem.getState()).thenReturn(new DecimalType(1));
        when(stringItem.getName()).thenReturn("Info2");
        when(stringItem.getState()).thenReturn(new StringType("two"));

        service.store(numberItem);
        service.store(stringItem);

        if (reloadAfterStore) {
            service.deactivate();
            service.activate();
        }

        Set<PersistenceItemInfo> infos = service.getItemInfo();
        Map<String, PersistenceItemInfo> byName = infos.stream()
                .collect(Collectors.toMap(PersistenceItemInfo::getName, Function.identity()));
        assertEquals(2, byName.size());
        PersistenceItemInfo info1 = byName.get("Info1");
        PersistenceItemInfo info2 = byName.get("Info2");
        assertNotNull(info1);
        assertNotNull(info2);
        assertEquals(Integer.valueOf(1), info1.getCount());
        assertNull(info1.getEarliest());
        assertNotNull(info1.getLatest());
        assertEquals(Integer.valueOf(1), info2.getCount());
    }

    @Test
    void coalescesRapidUpdatesIntoSingleCommit() {
        service.deactivate();
        service = new MvStorePersistenceService(tempDir);
        service.activate(Map.of("commitInterval", 60));

        for (int i = 1; i <= 100; i++) {
            Item item = mock(Item.class);
            when(item.getName()).thenReturn("CoalesceItem");
            when(item.getState()).thenReturn(new DecimalType(i));
            service.store(item);
        }

        assertEquals(0, service.getCommitCount());
        assertPersistedState("CoalesceItem", new DecimalType(100));

        service.deactivate();
        assertEquals(1, service.getCommitCount());

        service.activate(Map.of("commitInterval", 60));
        assertPersistedState("CoalesceItem", new DecimalType(100));
    }

    @Test
    void batchesMultipleItemsIntoSinglePeriodicCommit() throws Exception {
        service.deactivate();
        service = new MvStorePersistenceService(tempDir);
        service.activate(Map.of("commitInterval", 60));

        for (int i = 0; i < 20; i++) {
            Item item = mock(Item.class);
            when(item.getName()).thenReturn("Batch_" + i);
            when(item.getState()).thenReturn(new DecimalType(i));
            service.store(item);
        }
        assertEquals(0, service.getCommitCount());

        service.modified(Map.of("commitInterval", 1));
        waitForCommits(1, 5000);
        assertEquals(1, service.getCommitCount());

        service.deactivate();
        service.activate(Map.of("commitInterval", 1));
        for (int i = 0; i < 20; i++) {
            PersistedItem persisted = service.persistedItem("Batch_" + i, null);
            assertNotNull(persisted);
            assertEquals(new DecimalType(i), persisted.getState());
        }
    }

    @Test
    void periodicFlushDoesNotCommitWhenIdle() throws Exception {
        service.deactivate();
        service = new MvStorePersistenceService(tempDir);
        service.activate(Map.of("commitInterval", 1));

        Thread.sleep(1300);
        assertEquals(0, service.getCommitCount());
    }

    @Test
    void modifiedCommitIntervalToZeroFlushesImmediately() throws Exception {
        service.deactivate();
        service = new MvStorePersistenceService(tempDir);
        service.activate(Map.of("commitInterval", 60));

        when(stringItem.getName()).thenReturn("PendingModify");
        when(stringItem.getState()).thenReturn(new StringType("FlushNow"));
        service.store(stringItem);
        assertEquals(0, service.getCommitCount());

        service.modified(Map.of("commitInterval", "0"));
        waitForCommits(1, 5000);
        assertEquals(1, service.getCommitCount());
    }

    @ParameterizedTest
    @EnumSource(MvStoreConfiguration.Compression.class)
    void allCompressionModesPersistAndReload(MvStoreConfiguration.Compression compression) {
        service.deactivate();
        service = new MvStorePersistenceService(tempDir);
        service.activate(Map.of("commitInterval", 60, "compression", compression.name()));

        when(stringItem.getName()).thenReturn("Compressed_" + compression.name());
        when(stringItem.getState()).thenReturn(new StringType("Payload-" + "x".repeat(200)));
        service.store(stringItem);

        service.deactivate();
        service.activate(Map.of("commitInterval", 60, "compression", compression.name()));

        PersistedItem persisted = service.persistedItem("Compressed_" + compression.name(), null);
        assertNotNull(persisted);
        assertEquals(new StringType("Payload-" + "x".repeat(200)), persisted.getState());
    }

    @Test
    void modifiedCompressionReopensStoreAndPreservesData() {
        service.deactivate();
        service = new MvStorePersistenceService(tempDir);
        service.activate(Map.of("commitInterval", 60, "compression", "NONE"));

        when(stringItem.getName()).thenReturn("SwitchCompression");
        when(stringItem.getState()).thenReturn(new StringType("BeforeSwitch"));
        service.store(stringItem);

        service.modified(Map.of("commitInterval", 60, "compression", "DEFLATE"));
        assertEquals(MvStoreConfiguration.Compression.DEFLATE, service.getConfiguration().compression);
        assertEquals(1, service.getCommitCount());
        assertPersistedState("SwitchCompression", new StringType("BeforeSwitch"));
    }

    @Test
    void invalidConfigurationValuesFallBackSafely() {
        service.deactivate();
        service = new MvStorePersistenceService(tempDir);
        service.activate(Map.of("commitInterval", "bad", "compression", "UNKNOWN"));

        assertEquals(MvStoreConfiguration.DEFAULT_COMMIT_INTERVAL, service.getConfiguration().commitInterval);
        assertEquals(MvStoreConfiguration.DEFAULT_COMPRESSION, service.getConfiguration().compression);

        service.modified(Map.of("commitInterval", -5));
        assertEquals(0, service.getConfiguration().commitInterval);
    }

    @Test
    void corruptedStoreFileIsBackedUpAndRecreated() throws Exception {
        service.deactivate();
        Path dbPath = tempDir.resolve("storage.mv.db");
        Files.writeString(dbPath, "corrupted binary garbage that is definitely not an MVStore file");

        service = new MvStorePersistenceService(tempDir);
        service.activate();

        Path backupDir = tempDir.resolve("backup");
        assertTrue(Files.isDirectory(backupDir));
        try (var files = Files.list(backupDir)) {
            assertEquals(1, files.count(), "Expected corrupted file to be moved to backup/");
        }

        when(stringItem.getName()).thenReturn("AfterRecovery");
        when(stringItem.getState()).thenReturn(new StringType("FreshStore"));
        service.store(stringItem);
        service.deactivate();
        service.activate();
        assertPersistedState("AfterRecovery", new StringType("FreshStore"));
    }

    @Test
    void malformedJsonInStoreDoesNotCrashReads() {
        service.deactivate();
        Path dbPath = tempDir.resolve("storage.mv.db");
        try (MVStore rawStore = new MVStore.Builder().fileName(dbPath.toAbsolutePath().toString()).open()) {
            MVMap<String, String> rawMap = rawStore.openMap("itemStore");
            rawMap.put("CorruptedItem", "{not valid json");
            rawStore.commit();
        }

        service.activate();
        assertNull(service.persistedItem("CorruptedItem", null));
        FilterCriteria criteria = new FilterCriteria();
        criteria.setItemName("CorruptedItem");
        assertFalse(service.query(criteria).iterator().hasNext());
        assertTrue(service.getItemInfo().isEmpty());
    }

    @Test
    void serializationFailureForOneItemDoesNotBlockOtherItemsInBatch() {
        service.deactivate();
        service = new MvStorePersistenceService(tempDir);
        service.activate(Map.of("commitInterval", 60));

        State throwingState = mock(State.class);
        when(throwingState.toFullString()).thenThrow(new IllegalStateException("Simulated failure"));
        Item poisonItem = mock(Item.class);
        when(poisonItem.getName()).thenReturn("PoisonItem");
        when(poisonItem.getState()).thenReturn(throwingState);

        when(stringItem.getName()).thenReturn("HealthyItem");
        when(stringItem.getState()).thenReturn(new StringType("StillPersisted"));

        service.store(poisonItem);
        service.store(stringItem);
        service.deactivate();

        assertEquals(1, service.getCommitCount());

        service.activate();
        assertNull(service.persistedItem("PoisonItem", null));
        assertPersistedState("HealthyItem", new StringType("StillPersisted"));
    }

    @Test
    void repeatedCommitsStayCompactAndBoundedInFileSize() throws Exception {
        service.deactivate();
        service = new MvStorePersistenceService(tempDir);
        service.activate(Map.of("commitInterval", 0));

        for (int i = 1; i <= 50; i++) {
            Item item = mock(Item.class);
            when(item.getName()).thenReturn("ChurnItem");
            when(item.getState()).thenReturn(new StringType("Value-" + i + "-" + "a".repeat(200)));
            service.store(item);
            waitForCommits(i, 5000);
        }

        service.deactivate();
        long fileSize = Files.size(tempDir.resolve("storage.mv.db"));
        assertTrue(fileSize < 256 * 1024, "Expected bounded MVStore file < 256 KB, but was " + fileSize + " bytes");

        service.activate();
        assertPersistedState("ChurnItem", new StringType("Value-50-" + "a".repeat(200)));
    }

    @Test
    void edgeCasesNullItemNameAndInactiveService() {
        assertFalse(service.query(new FilterCriteria()).iterator().hasNext());

        MvStorePersistenceService unactivated = new MvStorePersistenceService(tempDir);
        FilterCriteria criteria = new FilterCriteria();
        criteria.setItemName("Any");
        assertFalse(unactivated.query(criteria).iterator().hasNext());
        assertNull(unactivated.persistedItem("Any", null));
        assertTrue(unactivated.getItemInfo().isEmpty());

        when(stringItem.getName()).thenReturn("InactiveStore");
        lenient().when(stringItem.getState()).thenReturn(new StringType("Skipped"));
        service.deactivate();
        service.store(stringItem);
        service.activate();
        assertNull(service.persistedItem("InactiveStore", null));
    }

    @Test
    void queryAppliesFilterCriteriaForTimeStateAndPagination() {
        service.deactivate();
        service = new MvStorePersistenceService(tempDir);
        service.activate(Map.of("commitInterval", 60));

        ZonedDateTime storedTime = ZonedDateTime.parse("2026-06-15T12:00:00Z");
        Item numItem = mock(Item.class);
        when(numItem.getName()).thenReturn("FilteredNum");
        when(numItem.getState()).thenReturn(new DecimalType(25));
        when(numItem.getLastStateUpdate()).thenReturn(storedTime);
        service.store(numItem);

        // Verify against pendingWrites, then commit and verify against DB
        for (int pass = 0; pass < 2; pass++) {
            FilterCriteria pastEnd = new FilterCriteria().setItemName("FilteredNum")
                    .setEndDate(storedTime.minusSeconds(1));
            assertFalse(service.query(pastEnd).iterator().hasNext());

            FilterCriteria futureBegin = new FilterCriteria().setItemName("FilteredNum")
                    .setBeginDate(storedTime.plusSeconds(1));
            assertFalse(service.query(futureBegin).iterator().hasNext());

            FilterCriteria withinBounds = new FilterCriteria().setItemName("FilteredNum")
                    .setBeginDate(storedTime.minusSeconds(1)).setEndDate(storedTime.plusSeconds(1));
            assertTrue(service.query(withinBounds).iterator().hasNext());

            FilterCriteria gtMatch = new FilterCriteria().setItemName("FilteredNum").setState(new DecimalType(20))
                    .setOperator(FilterCriteria.Operator.GT);
            assertTrue(service.query(gtMatch).iterator().hasNext());

            FilterCriteria gtMiss = new FilterCriteria().setItemName("FilteredNum").setState(new DecimalType(30))
                    .setOperator(FilterCriteria.Operator.GT);
            assertFalse(service.query(gtMiss).iterator().hasNext());

            FilterCriteria secondPage = new FilterCriteria().setItemName("FilteredNum").setPageNumber(1);
            assertFalse(service.query(secondPage).iterator().hasNext());

            FilterCriteria zeroPageSize = new FilterCriteria().setItemName("FilteredNum").setPageSize(0);
            assertFalse(service.query(zeroPageSize).iterator().hasNext());

            if (pass == 0) {
                service.deactivate();
                service.activate(Map.of("commitInterval", 60));
            }
        }
    }

    @Test
    void timestampPreservesMillisecondsAndOffsetAcrossReload() {
        service.deactivate();
        service = new MvStorePersistenceService(tempDir);
        service.activate(Map.of("commitInterval", 60));

        ZonedDateTime preciseTime = ZonedDateTime.parse("2026-10-25T02:30:15.789+03:00");
        when(stringItem.getName()).thenReturn("PreciseTs");
        when(stringItem.getState()).thenReturn(new StringType("Exact"));
        when(stringItem.getLastStateUpdate()).thenReturn(preciseTime);
        service.store(stringItem);
        service.deactivate();

        service.activate(Map.of("commitInterval", 60));
        PersistedItem persisted = service.persistedItem("PreciseTs", null);
        assertNotNull(persisted);
        assertEquals(preciseTime.toInstant(), persisted.getTimestamp().toInstant());
    }

    @Test
    void lockedStoreDoesNotBackupOrOverwriteHealthyFile() {
        service.deactivate();
        Path dbFile = tempDir.resolve("storage.mv.db");
        assertTrue(Files.exists(dbFile));

        try (MVStore externalLock = new MVStore.Builder().fileName(dbFile.toAbsolutePath().toString()).open()) {
            assertFalse(externalLock.isClosed());
            MvStorePersistenceService contended = new MvStorePersistenceService(tempDir);
            contended.activate(Map.of("commitInterval", 60));

            // Healthy locked file must stay untouched and no backup directory created
            assertTrue(Files.exists(dbFile));
            assertFalse(Files.exists(tempDir.resolve("backup")));
            contended.deactivate();
        }
    }

    @Test
    void incompleteJsonRecordsAreRejectedSafely() {
        service.deactivate();
        Path dbFile = tempDir.resolve("storage.mv.db");
        try (MVStore rawStore = new MVStore.Builder().fileName(dbFile.toAbsolutePath().toString()).open()) {
            Map<String, String> rawMap = rawStore.openMap("itemStore");
            rawMap.put("EmptyObj", "{}");
            rawMap.put("NullTs",
                    "{\"name\":\"NullTs\",\"state\":\"org.openhab.core.library.types.StringType@@@ok\",\"timestamp\":null}");
            rawStore.commit();
        }

        service.activate(Map.of("commitInterval", 60));
        assertNull(service.persistedItem("EmptyObj", null));
        assertNull(service.persistedItem("NullTs", null));
        assertFalse(service.query(new FilterCriteria().setItemName("EmptyObj")).iterator().hasNext());
        assertFalse(service.query(new FilterCriteria().setItemName("NullTs")).iterator().hasNext());
        assertTrue(service.getItemInfo().isEmpty());
    }

    @Test
    void largeCorruptedStoreFileIsBackedUpAndRecreated() throws Exception {
        service.deactivate();
        Path dbFile = tempDir.resolve("storage.mv.db");
        Files.write(dbFile, new byte[16 * 1024]);

        service.activate(Map.of("commitInterval", 60));
        when(stringItem.getName()).thenReturn("RecoveredLargeCorrupt");
        when(stringItem.getState()).thenReturn(new StringType("OK"));
        service.store(stringItem);
        service.deactivate();

        assertTrue(Files.exists(tempDir.resolve("backup")));
        service.activate(Map.of("commitInterval", 60));
        assertPersistedState("RecoveredLargeCorrupt", new StringType("OK"));
    }

    @Test
    void queryHandlesIncompatibleQuantityUnitsSafely() {
        service.deactivate();
        service = new MvStorePersistenceService(tempDir);
        service.activate(Map.of("commitInterval", 60));

        Item qtyItem = mock(Item.class);
        when(qtyItem.getName()).thenReturn("TempQty");
        when(qtyItem.getState()).thenReturn(new QuantityType<>("20 °C"));
        service.store(qtyItem);

        FilterCriteria incompatible = new FilterCriteria().setItemName("TempQty").setState(new QuantityType<>("5 kg"))
                .setOperator(FilterCriteria.Operator.GT);
        assertFalse(service.query(incompatible).iterator().hasNext());
    }

    @Test
    void readsHandleClosedStoreWithoutThrowing() {
        service.deactivate();
        service = new MvStorePersistenceService(tempDir);
        service.activate(Map.of("commitInterval", 60));

        when(stringItem.getName()).thenReturn("CommittedItem");
        when(stringItem.getState()).thenReturn(new StringType("OnDisk"));
        service.store(stringItem);
        service.deactivate();

        service.activate(Map.of("commitInterval", 60));
        when(numberItem.getName()).thenReturn("PendingItem");
        when(numberItem.getState()).thenReturn(new DecimalType(99));
        service.store(numberItem);

        MVStore rawStore = service.getStoreForTest();
        assertNotNull(rawStore);
        rawStore.closeImmediately();

        assertNull(service.persistedItem("CommittedItem", null));
        assertFalse(service.query(new FilterCriteria().setItemName("CommittedItem")).iterator().hasNext());
        assertPersistedState("PendingItem", new DecimalType(99));

        Set<PersistenceItemInfo> infos = service.getItemInfo();
        assertEquals(1, infos.size());
        assertEquals("PendingItem", infos.iterator().next().getName());
    }

    @Test
    void closedStoreRecoversOnFlushAndDeactivate() throws Exception {
        service.deactivate();
        service = new MvStorePersistenceService(tempDir);
        service.activate(Map.of("commitInterval", 60));

        when(stringItem.getName()).thenReturn("RecoverOnFlush");
        when(stringItem.getState()).thenReturn(new StringType("FlushedAfterReopen"));
        service.store(stringItem);

        MVStore rawStore = service.getStoreForTest();
        assertNotNull(rawStore);
        rawStore.closeImmediately();

        service.modified(Map.of("commitInterval", 0));
        waitForCommits(1, 5000);

        // Now verify deactivate() also reopens a closed store to flush pending writes
        service.modified(Map.of("commitInterval", 60));
        when(numberItem.getName()).thenReturn("RecoverOnShutdown");
        when(numberItem.getState()).thenReturn(new DecimalType(77));
        service.store(numberItem);

        MVStore reopenedStore = service.getStoreForTest();
        assertNotNull(reopenedStore);
        reopenedStore.closeImmediately();

        service.deactivate();
        service.activate(Map.of("commitInterval", 60));

        assertPersistedState("RecoverOnFlush", new StringType("FlushedAfterReopen"));
        assertPersistedState("RecoverOnShutdown", new DecimalType(77));
    }

    @Test
    void unsupportedStoreFormatIsNotTreatedAsCorruption() throws Exception {
        when(stringItem.getName()).thenReturn("FormatTest");
        when(stringItem.getState()).thenReturn(new StringType("Original"));
        service.store(stringItem);
        service.deactivate();

        Path dbPath = tempDir.resolve("storage.mv.db");
        byte[] content = Files.readAllBytes(dbPath);
        int blockSize = 4096;
        for (int offset = 0; offset < 2 * blockSize && offset + blockSize <= content.length; offset += blockSize) {
            String block = new String(content, offset, blockSize, StandardCharsets.ISO_8859_1);
            int fletcherIdx = block.indexOf(",fletcher:");
            assertTrue(fletcherIdx > 0, "Expected MVStore header to contain fletcher checksum");
            String body = block.substring(0, fletcherIdx).replace("format:3", "format:2");
            byte[] bodyBytes = body.getBytes(StandardCharsets.ISO_8859_1);
            int fletcher = DataUtils.getFletcher32(bodyBytes, 0, bodyBytes.length);
            String patchedBlock = body + ",fletcher:" + Integer.toHexString(fletcher) + "\n";
            byte[] patchedBytes = patchedBlock.getBytes(StandardCharsets.ISO_8859_1);
            Arrays.fill(content, offset, offset + blockSize, (byte) 0);
            System.arraycopy(patchedBytes, 0, content, offset, patchedBytes.length);
        }
        Files.write(dbPath, content);

        service = new MvStorePersistenceService(tempDir);
        service.activate(Map.of("commitInterval", 60));

        assertTrue(Files.exists(dbPath));
        assertFalse(Files.exists(tempDir.resolve("backup")));
        assertNull(service.getStoreForTest());
    }
}
