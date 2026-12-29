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
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.io.File;
import java.io.IOException;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.stream.Collectors;

import javax.tools.Diagnostic;
import javax.tools.DiagnosticCollector;
import javax.tools.JavaCompiler;
import javax.tools.JavaFileObject;
import javax.tools.StandardJavaFileManager;
import javax.tools.StandardLocation;
import javax.tools.ToolProvider;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.openhab.core.automation.type.ModuleTypeRegistry;
import org.openhab.core.items.ItemRegistry;
import org.openhab.core.library.items.SwitchItem;
import org.openhab.core.thing.Thing;
import org.openhab.core.thing.ThingRegistry;
import org.openhab.core.thing.ThingUID;
import org.osgi.framework.BundleContext;

import standalone.com.sun.tools.javac.api.JavacTool;

/**
 * End to end test of the code generation of the {@code Items} and {@code Things} helper classes, with item names
 * and thing UIDs which are not directly usable as Java member names.
 * <p>
 * The generated source code must be valid Java: the identifiers have to be sanitized, while the values (the real
 * item names and the real thing UIDs) must be left untouched.
 *
 * @author Gwendal Roulleau - Initial contribution
 */
@NonNullByDefault
public class SourceGeneratorEndToEndTest {

    @TempDir
    @NonNullByDefault({})
    private Path tempDir;

    @NonNullByDefault({})
    private static final ScheduledExecutorService scheduledPool = new ScheduledThreadPoolExecutor(2);;

    @AfterAll
    public static void tearDown() {
        scheduledPool.close();
    }

    @Test
    public void itemsClassIsGeneratedWithSanitizedIdentifiers() throws Exception {
        // an item named "class" is a valid openHAB item name, but it is a Java reserved keyword
        SwitchItem keywordItem = new SwitchItem("class");
        keywordItem.setLabel("A switch named class");
        SwitchItem regularItem = new SwitchItem("my_switch");

        ItemRegistry itemRegistry = mock(ItemRegistry.class);
        when(itemRegistry.getItems()).thenReturn(List.of(keywordItem, regularItem));

        SourceGenerator generator = newGenerator(itemRegistry, mock(ThingRegistry.class));
        invokeGenerate(generator, "internalGenerateItems");

        String source = readGeneratedSource("Items");
        assertTrue(source.contains("public static final String class_ = \"class\";"),
                "The reserved keyword must be sanitized, but the value must be kept as is:\n" + source);
        assertTrue(source.contains("public static final String my_switch = \"my_switch\";"),
                "A valid name must not be modified:\n" + source);
        assertTrue(source.contains("public SwitchItem class_()"), "The accessor method must be sanitized:\n" + source);
        assertTrue(source.contains("getItem(class_)"), "The accessor must use the sanitized name:\n" + source);
        assertFalse(source.contains("public SwitchItem class()"), "The reserved keyword must not be used:\n" + source);
    }

    @Test
    public void thingsClassIsGeneratedWithSanitizedIdentifiers() throws Exception {
        Thing thing = mock(Thing.class);
        when(thing.getUID()).thenReturn(new ThingUID("mqtt", "topic", "my-topic"));
        when(thing.getLabel()).thenReturn("A thing");

        ThingRegistry thingRegistry = mock(ThingRegistry.class);
        when(thingRegistry.getAll()).thenReturn(List.of(thing));

        SourceGenerator generator = newGenerator(mock(ItemRegistry.class), thingRegistry);
        invokeGenerate(generator, "internalGenerateThings");

        String source = readGeneratedSource("Things");
        assertTrue(source.contains("public static final String mqtt_topic_my_topic = \"mqtt:topic:my-topic\";"),
                "The identifier must be sanitized, but the UID must be kept as is:\n" + source);
        assertTrue(source.contains("public Thing mqtt_topic_my_topic()"), "The accessor must be sanitized:\n" + source);
        assertTrue(source.contains("getThing(\"mqtt:topic:my-topic\")"), "The UID must be kept as is:\n" + source);
    }

    /**
     * A label containing a comment terminating sequence must not be able to close the comment it is inserted in,
     * otherwise the rest of the label is interpreted as Java code.
     */
    @Test
    public void itemsClassIsGeneratedWithSanitizedLabels() throws Exception {
        SwitchItem item = new SwitchItem("my_switch");
        item.setLabel("Broken */ public static String evil = \"injected\"; /* label");

        ItemRegistry itemRegistry = mock(ItemRegistry.class);
        when(itemRegistry.getItems()).thenReturn(List.of(item));

        SourceGenerator generator = newGenerator(itemRegistry, mock(ThingRegistry.class));
        invokeGenerate(generator, "internalGenerateItems");

        String source = readGeneratedSource("Items");
        assertTrue(source.contains("*\\/"), "The comment terminating sequence must be neutralized:\n" + source);
        assertTrue(source.contains("/\\*"), "The comment opening sequence must be neutralized:\n" + source);
        // the injected code must stay inside the comment: the label comments must be closed only at their end
        assertEquals(2, countOccurrences(source, "label */"),
                "The label must not be able to close the comment prematurely:\n" + source);
        // the label is inserted twice (once for the constant, once for the accessor method)
        assertEquals(2, countOccurrences(source, "public static String evil"),
                "The injected code must be neutralized in both occurrences:\n" + source);
    }

    /**
     * Same as above, for the thing labels.
     */
    @Test
    public void thingsClassIsGeneratedWithSanitizedLabels() throws Exception {
        Thing thing = mock(Thing.class);
        when(thing.getUID()).thenReturn(new ThingUID("mqtt", "topic", "my-topic"));
        when(thing.getLabel()).thenReturn("Broken */ public static String evil = \"injected\"; /* label");

        ThingRegistry thingRegistry = mock(ThingRegistry.class);
        when(thingRegistry.getAll()).thenReturn(List.of(thing));

        SourceGenerator generator = newGenerator(mock(ItemRegistry.class), thingRegistry);
        invokeGenerate(generator, "internalGenerateThings");

        String source = readGeneratedSource("Things");
        assertTrue(source.contains("*\\/"), "The comment terminating sequence must be neutralized:\n" + source);
        assertTrue(source.contains("/\\*"), "The comment opening sequence must be neutralized:\n" + source);
        assertEquals(2, countOccurrences(source, "label */"),
                "The label must not be able to close the comment prematurely:\n" + source);
    }

    /**
     * Counts the occurrences of the given text in the given source.
     */
    private int countOccurrences(String source, String text) {
        int count = 0;
        int index = source.indexOf(text);
        while (index >= 0) {
            count++;
            index = source.indexOf(text, index + text.length());
        }
        return count;
    }

    /**
     * The item names are used as member names of the generated class: an item named as an existing member of the
     * generated class, as a method inherited from {@link Object}, or as a Java keyword must not break the compilation
     * of the helper library, as every script depends on it.
     */
    @Test
    public void itemsClassWithCollidingNamesCompiles() throws Exception {
        SwitchItem registryItem = new SwitchItem("itemRegistry");
        SwitchItem getClassItem = new SwitchItem("getClass");
        SwitchItem toStringItem = new SwitchItem("toString");
        SwitchItem underscoreItem = new SwitchItem("_");
        SwitchItem keywordItem = new SwitchItem("class");

        ItemRegistry itemRegistry = mock(ItemRegistry.class);
        when(itemRegistry.getItems())
                .thenReturn(List.of(registryItem, getClassItem, toStringItem, underscoreItem, keywordItem));

        SourceGenerator generator = newGenerator(itemRegistry, mock(ThingRegistry.class));
        invokeGenerate(generator, "internalGenerateItems");

        String source = readGeneratedSource("Items");
        assertTrue(source.contains("public static final String itemRegistry_ = \"itemRegistry\";"),
                "The name of an existing member must not be reused:\n" + source);
        assertTrue(source.contains("public static final String getClass_ = \"getClass\";"),
                "The name of an inherited method must not be reused:\n" + source);
        assertTrue(source.contains("public static final String toString_ = \"toString\";"),
                "The name of an inherited method must not be reused:\n" + source);
        assertTrue(source.contains("public static final String __ = \"_\";"),
                "The underscore is a Java keyword since Java 9:\n" + source);
        assertTrue(source.contains("public static final String class_ = \"class\";"),
                "A Java keyword must not be used:\n" + source);

        compileGeneratedSource("Items");
    }

    /**
     * Same as above, for the thing UIDs: they are sanitized too, and two different UIDs can lead to the same
     * sanitized name.
     */
    @Test
    public void thingsClassWithCollidingNamesCompiles() throws Exception {
        Thing thing = mock(Thing.class);
        when(thing.getUID()).thenReturn(new ThingUID("mqtt", "topic", "my-topic"));
        when(thing.getLabel()).thenReturn("A thing");
        Thing collidingThing = mock(Thing.class);
        when(collidingThing.getUID()).thenReturn(new ThingUID("mqtt", "topic", "my_topic"));

        ThingRegistry thingRegistry = mock(ThingRegistry.class);
        when(thingRegistry.getAll()).thenReturn(List.of(thing, collidingThing));

        SourceGenerator generator = newGenerator(mock(ItemRegistry.class), thingRegistry);
        invokeGenerate(generator, "internalGenerateThings");

        String source = readGeneratedSource("Things");
        assertTrue(source.contains("public static final String mqtt_topic_my_topic = \"mqtt:topic:my-topic\";"),
                "The identifier must be sanitized, but the UID must be kept as is:\n" + source);
        assertTrue(source.contains("public static final String mqtt_topic_my_topic_2 = \"mqtt:topic:my_topic\";"),
                "The two UIDs must not lead to the same identifier:\n" + source);

        compileGeneratedSource("Things");
    }

    /**
     * Compiles the source of a generated class, to ensure that the generated code is valid Java.
     *
     * @param className The name of the generated class to compile
     */
    private void compileGeneratedSource(String className) throws IOException {
        JavaCompiler compiler = ToolProvider.getSystemJavaCompiler();
        if (compiler == null) {
            // the JVM running the tests may not provide a compiler (JRE): use the one shipped with the bundle
            compiler = JavacTool.create();
        }

        Path output = tempDir.resolve("compiled");
        Files.createDirectories(output);

        DiagnosticCollector<JavaFileObject> diagnostics = new DiagnosticCollector<>();
        try (StandardJavaFileManager fileManager = compiler.getStandardFileManager(diagnostics, null,
                StandardCharsets.UTF_8)) {
            fileManager.setLocation(StandardLocation.CLASS_OUTPUT, List.of(output.toFile()));
            fileManager.setLocation(StandardLocation.CLASS_PATH, compilationClassPath());
            Iterable<? extends JavaFileObject> compilationUnits = fileManager
                    .getJavaFileObjectsFromFiles(List.of(generatedSourcePath(className).toFile()));
            boolean success = compiler
                    .getTask(null, fileManager, diagnostics, List.of("-proc:none"), null, compilationUnits).call();
            assertTrue(success, () -> "The generated " + className + " class must be valid Java:\n"
                    + formatDiagnostics(diagnostics));
        }
    }

    /**
     * The classpath of the test JVM, which contains the openHAB core classes needed by the generated code.
     */
    private List<File> compilationClassPath() {
        return Arrays.stream(System.getProperty("java.class.path").split(File.pathSeparator)).map(File::new).toList();
    }

    /**
     * Formats the compilation diagnostics, to be able to understand why the compilation failed.
     */
    private String formatDiagnostics(DiagnosticCollector<JavaFileObject> diagnostics) {
        return diagnostics.getDiagnostics().stream().map(Diagnostic::toString).collect(Collectors.joining("\n"));
    }

    private SourceGenerator newGenerator(ItemRegistry itemRegistry, ThingRegistry thingRegistry) {
        return new SourceGenerator(new SourceWriter(tempDir), mock(DependencyGenerator.class),
                mock(InjectedCodeGenerator.class), itemRegistry, thingRegistry, mock(ModuleTypeRegistry.class),
                mock(BundleContext.class), scheduledPool);
    }

    /**
     * Invokes the given private generation method of the {@link SourceGenerator}.
     */
    private void invokeGenerate(SourceGenerator generator, String methodName) throws Exception {
        Method method = SourceGenerator.class.getDeclaredMethod(methodName);
        method.setAccessible(true);
        method.invoke(generator);
    }

    /**
     * Reads the source code of a generated class.
     */
    private String readGeneratedSource(String className) throws IOException {
        Path path = generatedSourcePath(className);
        assertTrue(Files.exists(path), "The generated file " + path + " does not exist");
        return Files.readString(path);
    }

    /**
     * The path of the source file of a generated class.
     */
    private Path generatedSourcePath(String className) {
        String packageName = SourceWriter.getPackageName(SourceGenerator.GENERATED);
        return tempDir.resolve(packageName.replace('.', File.separatorChar)).resolve(className + ".java");
    }
}
