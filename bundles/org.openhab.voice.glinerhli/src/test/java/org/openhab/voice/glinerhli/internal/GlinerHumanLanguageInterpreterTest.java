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
package org.openhab.voice.glinerhli.internal;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import java.time.ZoneOffset;
import java.util.Arrays;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.TimeUnit;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.junit.jupiter.api.Test;
import org.openhab.core.events.EventPublisher;
import org.openhab.core.i18n.TranslationProvider;
import org.openhab.core.io.net.http.HttpClientFactory;
import org.openhab.core.items.ItemRegistry;
import org.openhab.core.items.MetadataRegistry;
import org.openhab.core.semantics.SemanticTagRegistry;
import org.openhab.core.semantics.SemanticsService;
import org.openhab.core.voice.security.ItemPermissionResolver;
import org.openhab.core.voice.text.InterpretationException;
import org.openhab.voice.glinerhli.internal.model.ModelManager;
import org.osgi.framework.BundleContext;

/**
 * Tests for the initialization of {@link GlinerHumanLanguageInterpreter}.
 *
 * @author Florian Hotze - Initial contribution
 */
@NonNullByDefault
class GlinerHumanLanguageInterpreterTest {

    @Test
    void reportsErrorsWhileLoadingTheEnginesAsFailure() {
        I18nSupport i18n = mock(I18nSupport.class);
        when(i18n.getText(any(), anyString(), anyString(), any(Object[].class)))
                .thenAnswer(invocation -> invocation.getArgument(1) + ": " + invocation.getArgument(3));
        GlinerHliConfiguration config = new GlinerHliConfiguration();
        GlinerHumanLanguageInterpreter interpreter = new GlinerHumanLanguageInterpreter(mock(ItemRegistry.class),
                mock(EventPublisher.class), mock(SemanticTagRegistry.class), mock(MetadataRegistry.class),
                mock(SemanticsService.class), mock(ItemPermissionResolver.class), () -> Locale.ENGLISH,
                () -> ZoneOffset.UTC, i18n, config, null, null);
        ModelManager.ModelPaths paths = mock(ModelManager.ModelPaths.class);
        when(paths.glinerDir()).thenThrow(new UnsatisfiedLinkError("UnsatisfiedLinkError"));

        interpreter.loadEngines(0, config, paths);

        InterpretationException e = assertThrows(InterpretationException.class,
                () -> interpreter.interpret(Locale.ENGLISH, "Turn on the light"));
        assertEquals("glinerhli.error.init_failed_reason: UnsatisfiedLinkError", e.getMessage());
    }

    @Test
    void reportsUncheckedExceptionsWhilePreparingTheModelsAsFailure() throws InterruptedException {
        TranslationProvider translationProvider = mock(TranslationProvider.class);
        when(translationProvider.getText(any(), anyString(), anyString(), any(), any(Object[].class)))
                .thenAnswer(invocation -> Arrays.stream(invocation.getArguments()).skip(1).toList().toString());
        // No path can contain a NUL character, so resolving it throws an unchecked InvalidPathException
        GlinerHumanLanguageInterpreter interpreter = new GlinerHumanLanguageInterpreter(mock(ItemRegistry.class),
                mock(EventPublisher.class), mock(SemanticTagRegistry.class), mock(MetadataRegistry.class),
                mock(SemanticsService.class), mock(ItemPermissionResolver.class), () -> Locale.ENGLISH,
                () -> ZoneOffset.UTC, translationProvider, mock(HttpClientFactory.class), mock(BundleContext.class),
                Map.of("modelBasePath", "invalid\0path"));
        try {
            String message;
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(30);
            do {
                message = assertThrows(InterpretationException.class,
                        () -> interpreter.interpret(Locale.ENGLISH, "Turn on the light")).getMessage();
                Thread.sleep(10);
            } while (message.contains("glinerhli.error.initializing") && System.nanoTime() < deadline);
            assertTrue(message.contains("glinerhli.error.init_failed_reason"), message);
            assertTrue(message.contains("invalid\0path"), message);
        } finally {
            interpreter.deactivate();
        }
    }
}
