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
package org.openhab.binding.ecovacs.internal.api.util;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.*;

import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;

/**
 * @author Andreas Rothstein - Initial contribution
 */
@NonNullByDefault
class SchedulerTaskTest {
    private final ScheduledExecutorService scheduler = mock(ScheduledExecutorService.class);
    private final SchedulerTask task = new SchedulerTask(scheduler, LoggerFactory.getLogger(SchedulerTaskTest.class),
            "Test", this::execute);
    private Runnable action = () -> {
    };
    private int runs;

    private void execute() {
        runs++;
        action.run();
    }

    @Test
    void runsAgainAfterRunBecameDueWhileRunning() {
        action = task::run;

        task.run();

        assertEquals(1, runs);
        verify(scheduler).submit(task);
    }

    @Test
    void doesNotRunAgainIfCancelledWhileRunning() {
        action = () -> {
            task.run();
            task.cancel();
        };

        task.run();

        assertEquals(1, runs);
        verifyNoInteractions(scheduler);
    }

    @Test
    void keepsRunScheduledWhileRunning() {
        doReturn(mock(ScheduledFuture.class)).when(scheduler).schedule(any(Runnable.class), anyLong(), any());
        action = () -> {
            task.schedule(10);
            task.schedule(300);
        };

        task.run();

        verify(scheduler).schedule(task, 10, TimeUnit.SECONDS);
        verifyNoMoreInteractions(scheduler);
    }
}
