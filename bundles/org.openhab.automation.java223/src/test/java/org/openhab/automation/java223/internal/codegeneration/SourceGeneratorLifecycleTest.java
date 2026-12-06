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
package org.openhab.automation.java223.internal.codegeneration;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.io.File;
import java.lang.reflect.Method;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.ArgumentCaptor;
import org.openhab.core.automation.type.ModuleTypeRegistry;
import org.openhab.core.items.ItemRegistry;
import org.openhab.core.thing.ThingRegistry;
import org.osgi.framework.BundleContext;

/**
 * Tests the lifecycle of the generation of the helper classes.
 * <p>
 * Disabling the helper library must cancel the pending generation tasks and prevent the generation which is already
 * running from publishing any file, while enabling it back must restore the generation.
 *
 * @author Gwendal Roulleau - Initial contribution
 */
@NonNullByDefault
public class SourceGeneratorLifecycleTest {

    @TempDir
    @NonNullByDefault({})
    private Path tempDir;

    @NonNullByDefault({})
    private ScheduledExecutorService scheduledPool;

    @NonNullByDefault({})
    private ScheduledFuture<?> scheduledFuture;

    @NonNullByDefault({})
    private SourceWriter sourceWriter;

    @NonNullByDefault({})
    private SourceGenerator sourceGenerator;

    @NonNullByDefault({})
    private ItemRegistry itemRegistry;

    @BeforeEach
    public void setUp() {
        scheduledPool = mock(ScheduledExecutorService.class);
        scheduledFuture = mock(ScheduledFuture.class);
        doReturn(scheduledFuture).when(scheduledPool).schedule(any(Runnable.class), anyLong(), any(TimeUnit.class));

        itemRegistry = mock(ItemRegistry.class);
        when(itemRegistry.getItems()).thenReturn(List.of());
        ThingRegistry thingRegistry = mock(ThingRegistry.class);
        when(thingRegistry.getAll()).thenReturn(List.of());

        sourceWriter = new SourceWriter(tempDir);
        sourceGenerator = new SourceGenerator(sourceWriter, mock(DependencyGenerator.class),
                mock(InjectedCodeGenerator.class), itemRegistry, thingRegistry, mock(ModuleTypeRegistry.class),
                mock(BundleContext.class), scheduledPool);
    }

    /**
     * Disabling the helper library must cancel the pending generation tasks: a task which is executed anyway must not
     * publish any file.
     */
    @Test
    public void pendingGenerationIsCancelledWhenDisabled() {
        // when a generation is scheduled
        sourceGenerator.generateItems(0);

        ArgumentCaptor<Runnable> scheduledTask = ArgumentCaptor.forClass(Runnable.class);
        verify(scheduledPool).schedule(scheduledTask.capture(), anyLong(), any(TimeUnit.class));

        // then the helper library is disabled
        sourceGenerator.setEnabled(false);

        // the pending generation is cancelled
        verify(scheduledFuture).cancel(false);

        // and the cancelled task does not publish any file, even if it is executed anyway
        scheduledTask.getValue().run();
        assertFalse(Files.exists(itemsPath()), "A cancelled generation must not write any file");
    }

    /**
     * No generation must be scheduled while the helper library is disabled.
     */
    @Test
    public void noGenerationIsScheduledWhileDisabled() {
        // when the helper library is disabled
        sourceGenerator.setEnabled(false);

        // then no generation is scheduled
        sourceGenerator.generateItems(0);

        verify(scheduledPool, never()).schedule(any(Runnable.class), anyLong(), any(TimeUnit.class));
    }

    /**
     * A generation which is already running must not publish any file once the helper library is disabled.
     */
    @Test
    public void runningGenerationDoesNotPublishFilesWhenDisabled() throws Exception {
        // when the helper library is disabled while the generation is running
        AtomicBoolean firstCall = new AtomicBoolean(true);
        when(itemRegistry.getItems()).thenAnswer(invocation -> {
            if (firstCall.getAndSet(false)) {
                sourceGenerator.setEnabled(false);
            }
            return List.of();
        });

        // then the running generation does not publish any file
        invokeGenerate("internalGenerateItems");
        assertFalse(Files.exists(itemsPath()),
                "A generation running while the helper library is disabled must not write any file");

        // and the generation is restored when the helper library is enabled back
        sourceGenerator.setEnabled(true);
        invokeGenerate("internalGenerateItems");
        assertTrue(Files.exists(itemsPath()),
                "The generation must be restored when the helper library is enabled back");
    }

    /**
     * The generated files must be written again when the helper library is enabled back, even if their content did not
     * change in the meantime.
     */
    @Test
    public void filesAreGeneratedAgainAfterCleanup() throws Exception {
        // when the items class is generated
        invokeGenerate("internalGenerateItems");
        assertTrue(Files.exists(itemsPath()));

        // and the generated files are deleted
        sourceGenerator.cleanGeneratedFiles(sourceWriter.getHelperPath());
        assertFalse(Files.exists(itemsPath()));

        // then it is generated again, even if its content did not change
        invokeGenerate("internalGenerateItems");
        assertTrue(Files.exists(itemsPath()), "The generated file must be written again after a cleanup");
    }

    /**
     * Invokes the given private generation method of the {@link SourceGenerator}.
     */
    private void invokeGenerate(String methodName) throws Exception {
        Method method = SourceGenerator.class.getDeclaredMethod(methodName);
        method.setAccessible(true);
        method.invoke(sourceGenerator);
    }

    /**
     * Returns the path of the generated {@code Items} class.
     */
    private Path itemsPath() {
        String packageName = SourceWriter.getPackageName(SourceGenerator.GENERATED);
        return tempDir.resolve(packageName.replace('.', File.separatorChar)).resolve("Items.java");
    }
}
