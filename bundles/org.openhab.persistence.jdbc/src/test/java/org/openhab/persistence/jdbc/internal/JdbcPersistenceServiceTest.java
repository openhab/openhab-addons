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
package org.openhab.persistence.jdbc.internal;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import java.time.Duration;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.openhab.core.i18n.TimeZoneProvider;
import org.openhab.core.items.Item;
import org.openhab.core.items.ItemRegistry;
import org.openhab.core.library.types.DecimalType;
import org.openhab.core.persistence.FilterCriteria;

/**
 * Tests the {@link JdbcPersistenceService}.
 *
 * @author Christoph Weitkamp - Initial contribution
 * @author Arne Seime - Tests for deactivation
 */
@NonNullByDefault
public class JdbcPersistenceServiceTest {

    private final JdbcPersistenceService jdbcPersistenceService = new JdbcPersistenceService(mock(ItemRegistry.class),
            mock(TimeZoneProvider.class)) {
        @Override
        protected boolean checkDBAccessability() {
            return true;
        }
    };
    private @NonNullByDefault({}) FilterCriteria filter;

    @BeforeEach
    public void setup() {
        filter = new FilterCriteria();
    }

    @Test
    void removeThrowsIllegalArgumentExceptionIfItemNameOfFilterIsNull() {
        assertThrows(IllegalArgumentException.class, () -> jdbcPersistenceService.remove(filter));
    }

    @Test
    void noConnectionPoolIsSetUpAfterDeactivation() {
        jdbcPersistenceService.deactivate(6);

        // a pool set up now would never be released and would keep its connections open after a bundle refresh
        assertFalse(jdbcPersistenceService.openConnection());
    }

    @Test
    void deactivationDoesNotWaitForBlockedStore() throws InterruptedException {
        CountDownLatch storeStarted = new CountDownLatch(1);
        CountDownLatch releaseStore = new CountDownLatch(1);
        // a store holds the service monitor while executing statements; a driver may ignore the interruption
        Thread store = new Thread(() -> {
            synchronized (jdbcPersistenceService) {
                storeStarted.countDown();
                while (true) {
                    try {
                        releaseStore.await();
                        return;
                    } catch (InterruptedException e) {
                        // ignored, like a blocked driver call
                    }
                }
            }
        });
        store.setDaemon(true);
        store.start();
        try {
            assertTrue(storeStarted.await(10, TimeUnit.SECONDS));
            assertTimeoutPreemptively(Duration.ofSeconds(30), () -> jdbcPersistenceService.deactivate(6));
            assertFalse(jdbcPersistenceService.openConnection());
        } finally {
            releaseStore.countDown();
        }
    }

    @Test
    void deactivationDoesNotWaitForPoolSetup() throws InterruptedException {
        CountDownLatch setupStarted = new CountDownLatch(1);
        CountDownLatch releaseSetup = new CountDownLatch(1);
        JdbcConfiguration configuration = mock(JdbcConfiguration.class);
        when(configuration.isDriverAvailable()).thenReturn(true);
        // setting up the pool connects to the database, which may take long and ignore interruption
        when(configuration.getHikariConfiguration()).thenAnswer(invocation -> {
            setupStarted.countDown();
            while (true) {
                try {
                    releaseSetup.await();
                    throw new IllegalStateException("database not reachable");
                } catch (InterruptedException e) {
                    // ignored, like a blocked connection attempt
                }
            }
        });
        jdbcPersistenceService.conf = configuration;
        Thread store = new Thread(() -> {
            try {
                jdbcPersistenceService.openConnection();
            } catch (IllegalStateException e) {
                // the simulated connection failure
            }
        });
        store.setDaemon(true);
        store.start();
        try {
            assertTrue(setupStarted.await(10, TimeUnit.SECONDS));
            assertTimeoutPreemptively(Duration.ofSeconds(30), () -> jdbcPersistenceService.deactivate(6));
        } finally {
            releaseSetup.countDown();
        }
        store.join(10000);
        assertFalse(jdbcPersistenceService.openConnection());
    }

    @Test
    void storeAfterDeactivationIsIgnored() {
        Item item = mock(Item.class);
        when(item.getState()).thenReturn(new DecimalType(1));
        jdbcPersistenceService.deactivate(6);

        assertDoesNotThrow(() -> jdbcPersistenceService.store(item));
    }
}
