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

import static org.junit.jupiter.api.Assertions.assertNotNull;

import java.util.Hashtable;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicReference;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.junit.jupiter.api.BeforeEach;
import org.openhab.core.events.EventPublisher;
import org.openhab.core.i18n.LocaleProvider;
import org.openhab.core.i18n.TimeZoneProvider;
import org.openhab.core.i18n.TranslationProvider;
import org.openhab.core.i18n.UnitProvider;
import org.openhab.core.items.ItemRegistry;
import org.openhab.core.items.MetadataRegistry;
import org.openhab.core.semantics.SemanticTagRegistry;
import org.openhab.core.semantics.SemanticsService;
import org.openhab.core.test.java.JavaOSGiTest;
import org.openhab.core.voice.security.ItemPermissionResolver;
import org.openhab.core.voice.text.interpreter.llm.LLMTool;
import org.openhab.core.voice.text.interpreter.llm.LLMToolRegistry;
import org.openhab.voice.glinerhli.internal.embedding.TextEmbedder;
import org.openhab.voice.glinerhli.internal.extraction.IntentExtractor;
import org.openhab.voice.glinerhli.internal.extraction.ParsedUtterance;
import org.osgi.framework.FrameworkUtil;

/**
 * Base class providing openHAB's real runtime services to GLiNER HLI integration tests.
 *
 * @author Florian Hotze - Initial contribution
 */
@NonNullByDefault
public abstract class AbstractGlinerHliOSGiTest extends JavaOSGiTest {

    protected @NonNullByDefault({}) ItemRegistry itemRegistry;
    protected @NonNullByDefault({}) SemanticTagRegistry semanticTagRegistry;
    protected @NonNullByDefault({}) MetadataRegistry metadataRegistry;
    protected @NonNullByDefault({}) SemanticsService semanticsService;
    protected @NonNullByDefault({}) UnitProvider unitProvider;
    protected @NonNullByDefault({}) LocaleProvider localeProvider;
    protected @NonNullByDefault({}) TimeZoneProvider timeZoneProvider;
    protected @NonNullByDefault({}) ItemPermissionResolver permissionResolver;
    protected @NonNullByDefault({}) I18nSupport i18n;
    protected @NonNullByDefault({}) RecordingEventPublisher eventPublisher;
    /** The system locale of interpreters created by {@link #createInterpreter}. */
    protected final AtomicReference<Locale> systemLocale = new AtomicReference<>(Locale.ENGLISH);

    @BeforeEach
    public void setUpServices() {
        // The semantic tag registry (and thereby the interpreter component) depends on a storage service
        registerVolatileStorageService();
        semanticTagRegistry = waitForAssert(() -> requireService(SemanticTagRegistry.class));
        itemRegistry = requireService(ItemRegistry.class);
        metadataRegistry = requireService(MetadataRegistry.class);
        semanticsService = waitForAssert(() -> requireService(SemanticsService.class));
        unitProvider = requireService(UnitProvider.class);
        localeProvider = requireService(LocaleProvider.class);
        timeZoneProvider = requireService(TimeZoneProvider.class);
        permissionResolver = requireService(ItemPermissionResolver.class);
        i18n = new I18nSupport(requireService(TranslationProvider.class),
                FrameworkUtil.getBundle(GlinerHumanLanguageInterpreter.class));
        eventPublisher = new RecordingEventPublisher(requireService(EventPublisher.class));
    }

    /**
     * Registers the provider and waits until all of its items are available in the item registry.
     */
    protected void registerItems(TestItemProvider provider) {
        registerService(provider, TestItemProvider.SERVICE_INTERFACES, new Hashtable<>());
        waitForAssert(() -> provider.getItemNames().forEach(name -> assertNotNull(itemRegistry.get(name), name)));
    }

    /**
     * Creates an interpreter instance driven by the given engines and the real runtime services.
     */
    protected GlinerHumanLanguageInterpreter createInterpreter(IntentExtractor extractor, TextEmbedder embedder,
            GlinerHliConfiguration config) {
        return new GlinerHumanLanguageInterpreter(itemRegistry, eventPublisher, semanticTagRegistry, metadataRegistry,
                semanticsService, permissionResolver, systemLocale::get, timeZoneProvider, i18n, config, extractor,
                embedder);
    }

    protected static IntentExtractor stubExtractor(ParsedUtterance result) {
        return new IntentExtractor() {
            @Override
            public ParsedUtterance parse(Locale locale, String text, float confidenceThreshold) {
                return result;
            }

            @Override
            public void close() {
            }
        };
    }

    /**
     * Returns the item state and command tools of openHAB core, without which state queries and commands are refused in
     * a conversation.
     */
    protected List<LLMTool> itemTools() {
        LLMToolRegistry toolRegistry = requireService(LLMToolRegistry.class);
        return List.of(Objects.requireNonNull(toolRegistry.get("item-get-state")),
                Objects.requireNonNull(toolRegistry.get("item-send-command")));
    }

    private <T> T requireService(Class<T> clazz) {
        return Objects.requireNonNull(getService(clazz), clazz.getName());
    }
}
