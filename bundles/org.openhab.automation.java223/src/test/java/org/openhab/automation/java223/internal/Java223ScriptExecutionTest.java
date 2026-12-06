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
package org.openhab.automation.java223.internal;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.List;

import javax.script.ScriptContext;
import javax.script.SimpleScriptContext;
import javax.tools.JavaCompiler;
import javax.tools.ToolProvider;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.junit.jupiter.api.Test;
import org.openhab.automation.java223.common.ServiceGetter;
import org.openhab.automation.java223.internal.strategy.Java223Strategy;

import ch.obermuhlner.scriptengine.java.compilation.NoInterceptorStrategy;
import ch.obermuhlner.scriptengine.java.compilation.ScriptInterceptorStrategy;
import standalone.com.sun.tools.javac.api.JavacTool;

/**
 * Tests of the execution of a Java script through the {@link Java223ScriptEngine}, focused on the lifecycle of the
 * injected values when the script instance is reused between executions.
 *
 * The scenario is the one of the transformation service: a parameter is added to the execution context for the
 * duration of the call only, and so it is not available anymore during the next call.
 *
 * @author Gwendal Roulleau - Initial contribution
 */
@NonNullByDefault
class Java223ScriptExecutionTest {

    /**
     * A script with an optional binding, and with its instance reused between the executions.
     */
    private static final String REUSED_SCRIPT = """
            import org.openhab.automation.java223.common.InjectBinding;
            import org.openhab.automation.java223.common.ReuseScriptInstance;

            @ReuseScriptInstance(true)
            public class ReusedScript {

                @InjectBinding(mandatory = false)
                String prefix;

                public String main() {
                    return prefix == null ? "<none>" : prefix;
                }
            }
            """;

    /**
     * The same script, without the reuse of the instance.
     */
    private static final String NOT_REUSED_SCRIPT = """
            import org.openhab.automation.java223.common.InjectBinding;

            public class NotReusedScript {

                @InjectBinding(mandatory = false)
                String prefix;

                public String main() {
                    return prefix == null ? "<none>" : prefix;
                }
            }
            """;

    private static final List<String> COMPILATION_OPTIONS = List.of("-g", "-parameters");

    /**
     * Build a {@link Java223ScriptEngine} compiling the scripts as they are written.
     */
    private Java223ScriptEngine buildEngine() {
        ScriptInterceptorStrategy interceptor = new NoInterceptorStrategy();
        ServiceGetter serviceGetter = new ServiceGetter() {
            @Override
            public <T> @Nullable T getService(Class<T> tClass) {
                return null;
            }
        };
        ClassLoader classLoader = getClass().getClassLoader();
        if (classLoader == null) {
            throw new IllegalStateException("Test class loader is null. Should not happen.");
        }
        Java223Strategy strategy = new Java223Strategy(classLoader, serviceGetter);
        // The package resource listing strategy is normally provided by the OSGi bundle wiring.
        // For a unit test we don't need to walk any extra packages, so a no-op lambda is enough.
        return new Java223ScriptEngine(strategy, packageName -> List.of(), interceptor, COMPILATION_OPTIONS,
                buildCompiler());
    }

    private static JavaCompiler buildCompiler() {
        JavaCompiler systemCompiler = ToolProvider.getSystemJavaCompiler();
        // The fallback compiler is shipped with the bundle and is expected to be available regardless of the host
        // JVM configuration.
        return systemCompiler != null ? systemCompiler : JavacTool.create();
    }

    @Test
    void optionalBindingIsNotKeptBetweenTwoExecutionsOfAReusedScript() throws Exception {
        Java223ScriptEngine engine = buildEngine();
        Java223CompiledScript compiledScript = engine.compile(REUSED_SCRIPT);

        ScriptContext context = new SimpleScriptContext();
        context.setAttribute("prefix", "A", ScriptContext.ENGINE_SCOPE);

        assertEquals("A", compiledScript.eval(context));

        // the caller removes the parameter from the execution context once the call is done
        context.removeAttribute("prefix", ScriptContext.ENGINE_SCOPE);

        assertEquals("<none>", compiledScript.eval(context),
                "The value injected during the previous execution should not be kept");
    }

    @Test
    void optionalBindingIsNotAvailableWhenTheInstanceIsNotReused() throws Exception {
        Java223ScriptEngine engine = buildEngine();
        Java223CompiledScript compiledScript = engine.compile(NOT_REUSED_SCRIPT);

        ScriptContext context = new SimpleScriptContext();
        context.setAttribute("prefix", "A", ScriptContext.ENGINE_SCOPE);

        assertEquals("A", compiledScript.eval(context));

        context.removeAttribute("prefix", ScriptContext.ENGINE_SCOPE);

        assertEquals("<none>", compiledScript.eval(context));
    }
}
