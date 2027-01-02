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
package org.openhab.automation.java223.common;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.junit.jupiter.api.Test;
import org.openhab.automation.java223.internal.strategy.jarloader.JarClassLoader;

import ch.obermuhlner.scriptengine.java.MemoryClassLoader;

/**
 * Tests of the {@link BindingInjector}, focused on the lifecycle of the injected values: a value which is not
 * available anymore must not be kept from a previous execution, while the state the injection process does not
 * manage must be preserved.
 *
 * @author Gwendal Roulleau - Initial contribution
 */
@NonNullByDefault
class BindingInjectorTest {

    /**
     * A script-like class, holding the different kinds of fields the injection has to deal with.
     */
    private static class Script {

        @InjectBinding(mandatory = false)
        @Nullable
        String optionalValue;

        @InjectBinding(mandatory = false)
        @Nullable
        String otherOptionalValue;

        String userValue = "user state";

        @InjectBinding(disable = true)
        String disabledValue = "disabled state";
    }

    /**
     * A script-like class holding a primitive field, which cannot hold a null value.
     */
    private static class ScriptWithPrimitive {

        int counter;
    }

    /**
     * The injector expects the class loader of a script: a memory class loader, holding the script itself, and
     * whose parent is the class loader holding the libraries.
     */
    private static ClassLoader buildScriptClassLoader() {
        return new MemoryClassLoader(new HashMap<>(), new JarClassLoader(BindingInjectorTest.class.getClassLoader()));
    }

    /**
     * Computes the fields to exclude from the injection, the same way the engine does it: a field holding a value
     * right after the instantiation holds a state that the injection process does not manage.
     */
    private static List<Field> computeExcludedFields(Object instance) throws IllegalAccessException {
        List<Field> excludedFields = new ArrayList<>();
        for (Field field : BindingInjector.getAllFields(instance.getClass())) {
            field.setAccessible(true);
            if (field.get(instance) != null) {
                excludedFields.add(field);
            }
        }
        return excludedFields;
    }

    @Test
    void absentOptionalValueIsNotKeptFromThePreviousInjection() throws Exception {
        ClassLoader classLoader = buildScriptClassLoader();
        Script script = new Script();
        List<Field> excludedFields = computeExcludedFields(script);

        Map<String, Object> bindings = new HashMap<>();
        bindings.put("optionalValue", "A");
        bindings.put("otherOptionalValue", "B");

        BindingInjector.injectBindingsInto(classLoader, bindings, script, new HashMap<>(), false, excludedFields);
        assertEquals("A", script.optionalValue);
        assertEquals("B", script.otherOptionalValue);

        // second execution: the values are not available anymore
        bindings.clear();
        BindingInjector.injectBindingsInto(classLoader, bindings, script, new HashMap<>(), false, excludedFields);
        assertNull(script.optionalValue, "The value injected during the previous execution should not be kept");
        assertNull(script.otherOptionalValue, "The value injected during the previous execution should not be kept");
    }

    @Test
    void absentOptionalValueIsInjectedAsNull() throws Exception {
        ClassLoader classLoader = buildScriptClassLoader();
        Script script = new Script();
        List<Field> excludedFields = computeExcludedFields(script);

        BindingInjector.injectBindingsInto(classLoader, new HashMap<>(), script, new HashMap<>(), false,
                excludedFields);

        assertNull(script.optionalValue);
    }

    @Test
    void stateNotManagedByTheInjectionIsPreserved() throws Exception {
        ClassLoader classLoader = buildScriptClassLoader();
        Script script = new Script();
        List<Field> excludedFields = computeExcludedFields(script);

        Map<String, Object> bindings = new HashMap<>();
        bindings.put("optionalValue", "A");

        BindingInjector.injectBindingsInto(classLoader, bindings, script, new HashMap<>(), false, excludedFields);

        assertEquals("user state", script.userValue, "A field excluded from the injection must not be modified");
        assertEquals("disabled state", script.disabledValue,
                "A field with the injection disabled must not be modified");
    }

    @Test
    void primitiveFieldIsResetToItsDefaultValue() throws Exception {
        ClassLoader classLoader = buildScriptClassLoader();
        ScriptWithPrimitive script = new ScriptWithPrimitive();
        script.counter = 42;

        BindingInjector.injectBindingsInto(classLoader, new HashMap<>(), script, new HashMap<>(), false,
                Collections.emptyList());

        assertEquals(0, script.counter, "A primitive field should be reset to its default value");
    }
}
