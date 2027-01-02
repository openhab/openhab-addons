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

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.Mockito;
import org.mockito.junit.jupiter.MockitoExtension;
import org.openhab.core.automation.module.script.ScriptExtensionAccessor;
import org.openhab.core.automation.module.script.internal.defaultscope.ItemRegistryDelegate;
import org.openhab.core.internal.items.DefaultStateDescriptionFragmentProvider;
import org.openhab.core.internal.items.ItemRegistryImpl;
import org.openhab.core.items.MetadataRegistry;
import org.openhab.core.library.types.OnOffType;

/**
 * Test for generating code for imports and default injected field member.
 *
 * @author Gwendal Roulleau - Initial contribution
 */
@NonNullByDefault
@ExtendWith(MockitoExtension.class)
class InjectedCodeGeneratorTest {

    @Mock
    @NonNullByDefault({})
    ScriptExtensionAccessor scriptExtensionAccessor;
    @Mock
    @NonNullByDefault({})
    MetadataRegistry metadataRegistry;
    @Mock
    @NonNullByDefault({})
    DefaultStateDescriptionFragmentProvider defaultStateDescriptionFragmentProvider;

    @Test
    void nameParseBindingsTest() {
        // given
        Map<String, Object> defaultPresets = new HashMap<>();
        ItemRegistryImpl itemRegistry = new ItemRegistryImpl(metadataRegistry, defaultStateDescriptionFragmentProvider);
        defaultPresets.put("ir", itemRegistry);
        defaultPresets.put("items", new ItemRegistryDelegate(itemRegistry));
        defaultPresets.put("ON", OnOffType.ON);
        defaultPresets.put("OFF", OnOffType.OFF);

        Mockito.when(scriptExtensionAccessor.findDefaultPresets("")).thenReturn(defaultPresets);

        // when
        InjectedCodeGenerator injectedCodeGenerator = new InjectedCodeGenerator(scriptExtensionAccessor);
        InjectedCodeGenerator.InjectedCode injectedCode = injectedCodeGenerator.getInjectedCode();

        // then
        List<String> injectedFieldsDeclaration = Arrays
                .stream(injectedCodeGenerator.getInjectedFieldsDeclaration().split("\n")).map(String::strip).toList();
        assertTrue(injectedFieldsDeclaration.contains("protected @InjectBinding ItemRegistry ir;"));
        assertTrue(injectedFieldsDeclaration.contains("protected @InjectBinding Map<String, State> items;"));

        List<String> defaultPresetImportList = Arrays.stream(injectedCode.imports().split("\n")).map(String::strip)
                .toList();
        assertTrue(defaultPresetImportList.contains("import org.openhab.core.items.ItemRegistry;"));

        assertEquals(Set.of("ON", "OFF"), injectedCode.enumByType().get("OnOffType"));
    }

    @Test
    void generatedCodeReflectsDefaultPresetChanges() {
        // given
        Map<String, Object> defaultPresets = new HashMap<>();
        defaultPresets.put("ON", OnOffType.ON);
        Mockito.when(scriptExtensionAccessor.findDefaultPresets("")).thenReturn(defaultPresets);
        InjectedCodeGenerator injectedCodeGenerator = new InjectedCodeGenerator(scriptExtensionAccessor);

        // when
        InjectedCodeGenerator.InjectedCode initialCode = injectedCodeGenerator.getInjectedCode();
        defaultPresets.put("OFF", OnOffType.OFF);
        InjectedCodeGenerator.InjectedCode updatedCode = injectedCodeGenerator.getInjectedCode();

        // then
        assertEquals(Set.of("ON"), initialCode.enumByType().get("OnOffType"));
        assertEquals(Set.of("ON", "OFF"), updatedCode.enumByType().get("OnOffType"));
        assertTrue(initialCode.injectedFieldsDeclaration().contains("protected static final OnOffType ON"));
        assertFalse(initialCode.injectedFieldsDeclaration().contains("protected static final OnOffType OFF"));
        assertTrue(updatedCode.injectedFieldsDeclaration().contains("protected static final OnOffType OFF"));
    }
}
