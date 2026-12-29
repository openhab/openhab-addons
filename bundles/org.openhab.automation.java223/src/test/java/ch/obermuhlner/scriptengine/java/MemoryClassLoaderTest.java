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
package ch.obermuhlner.scriptengine.java;

import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.stream.Stream;

import javax.tools.JavaCompiler;
import javax.tools.JavaFileManager;
import javax.tools.JavaFileObject;
import javax.tools.StandardLocation;

import org.junit.jupiter.api.Test;

import standalone.com.sun.tools.javac.api.JavacTool;

/**
 * Tests the class loading behavior of the {@link MemoryClassLoader}.
 *
 * @author Gwendal Roulleau - Initial contribution
 */
class MemoryClassLoaderTest {

    private static final String DEPENDENCY_SOURCE = """
            public class Dependency {
            }
            """;

    /**
     * A class referencing another one, so that the JVM resolves the dependency through the class loader.
     */
    private static final String DEPENDENT_SOURCE = """
            public class Dependent {
                public static Dependency dependency = new Dependency();
            }
            """;

    /**
     * Compiles the given sources in memory and returns the class loader holding the compiled classes.
     *
     * @param classNamesAndSources the class names and their sources, separated by an '=' character
     */
    private ClassLoader compileInMemory(String... classNamesAndSources) {
        JavaCompiler compiler = JavacTool.create();
        JavaFileManager standardFileManager = compiler.getStandardFileManager(null, null, null);
        MemoryFileManager memoryFileManager = new MemoryFileManager(standardFileManager, getClass().getClassLoader());

        List<JavaFileObject> sourceFileObjects = Stream.of(classNamesAndSources).map(entry -> {
            int separator = entry.indexOf('=');
            String className = entry.substring(0, separator);
            String source = entry.substring(separator + 1);
            return MemoryFileManager.createSourceFileObject(null, className, source);
        }).toList();

        JavaCompiler.CompilationTask task = compiler.getTask(null, memoryFileManager, null,
                List.of("-g", "-parameters"), null, sourceFileObjects);
        assertTrue(task.call(), "Compilation of the test sources failed");

        return memoryFileManager.getClassLoader(StandardLocation.CLASS_OUTPUT);
    }

    @Test
    void loadClassTwiceReturnsTheSameClass() throws Exception {
        ClassLoader classLoader = compileInMemory("Dependency=" + DEPENDENCY_SOURCE);

        Class<?> first = classLoader.loadClass("Dependency");
        Class<?> second = classLoader.loadClass("Dependency");

        assertSame(first, second);
    }

    @Test
    void loadClassAfterClassResolutionReturnsTheSameClass() throws Exception {
        ClassLoader classLoader = compileInMemory("Dependency=" + DEPENDENCY_SOURCE, "Dependent=" + DEPENDENT_SOURCE);

        // The initialization of "Dependent" resolves "Dependency" through the class loader, which defines it
        Class.forName("Dependent", true, classLoader);

        // "Dependency" has already been defined by the class loader: it must not be defined a second time
        Class<?> dependency = classLoader.loadClass("Dependency");
        assertSame(dependency, classLoader.loadClass("Dependency"));
    }
}
