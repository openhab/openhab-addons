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
import java.util.Set;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledThreadPoolExecutor;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.openhab.core.automation.annotation.ActionInput;
import org.openhab.core.automation.annotation.RuleAction;
import org.openhab.core.automation.type.ActionType;
import org.openhab.core.automation.type.Input;
import org.openhab.core.automation.type.ModuleTypeRegistry;
import org.openhab.core.items.ItemRegistry;
import org.openhab.core.thing.ThingRegistry;
import org.openhab.core.thing.binding.ThingActions;
import org.openhab.core.thing.binding.ThingActionsScope;
import org.openhab.core.thing.binding.ThingHandler;
import org.osgi.framework.BundleContext;
import org.osgi.framework.ServiceReference;

/**
 * Tests for the {@link SourceGenerator}, especially the handling of OSGi services which may disappear between
 * the moment they are looked up and the moment they are acquired.
 *
 * @author Gwendal Roulleau - Initial contribution
 */
@NonNullByDefault
@ExtendWith(MockitoExtension.class)
public class SourceGeneratorTest {

    private static final String AVAILABLE_SCOPE = "available";
    private static final String DISAPPEARING_SCOPE = "disappearing";
    private static final String INVALID_PARAMETER_NAME_SCOPE = "invalidparameter";
    private static final String RESERVED_PARAMETER_SCOPE = "reservedparameter";

    @Mock
    @NonNullByDefault({})
    private BundleContext bundleContext;

    @Mock
    @NonNullByDefault({})
    private ItemRegistry itemRegistry;

    @Mock
    @NonNullByDefault({})
    private ThingRegistry thingRegistry;

    @Mock
    @NonNullByDefault({})
    private ModuleTypeRegistry moduleTypeRegistry;

    @TempDir
    @NonNullByDefault({})
    private Path tempDir;

    @NonNullByDefault({})
    private SourceGenerator sourceGenerator;

    @NonNullByDefault({})
    private static final ScheduledExecutorService scheduledPool = new ScheduledThreadPoolExecutor(2);;

    @AfterAll
    public static void tearDown() {
        scheduledPool.close();
    }

    @BeforeEach
    public void setUp() {
        SourceWriter sourceWriter = new SourceWriter(tempDir);
        DependencyGenerator dependencyGenerator = new DependencyGenerator(tempDir, bundleContext);
        sourceGenerator = new SourceGenerator(sourceWriter, dependencyGenerator, mock(InjectedCodeGenerator.class),
                itemRegistry, thingRegistry, moduleTypeRegistry, bundleContext, scheduledPool);
    }

    /**
     * A service can be unregistered at any time: {@link BundleContext#getServiceReferences(Class, String)} returns
     * the references which were registered at the time of the call, but the service behind a given reference may
     * already be gone when {@link BundleContext#getService(ServiceReference)} is called, in which case {@code null}
     * is returned.
     *
     * Such a service must simply be skipped, and its reference must not be released, as it was never acquired. The
     * other services must still be processed.
     */
    @Test
    public void disappearingServiceIsSkippedAndOnlyAcquiredReferencesAreReleased() throws Exception {
        @SuppressWarnings("unchecked")
        ServiceReference<ThingActions> availableReference = mock(ServiceReference.class);
        @SuppressWarnings("unchecked")
        ServiceReference<ThingActions> disappearingReference = mock(ServiceReference.class);

        when(bundleContext.getServiceReferences(ThingActions.class, null))
                .thenReturn(List.of(availableReference, disappearingReference));
        when(bundleContext.getService(availableReference)).thenReturn(new AvailableThingActions());
        // the service behind this reference has been unregistered in the meantime
        doReturn(null).when(bundleContext).getService(disappearingReference);

        // when
        Method method = SourceGenerator.class.getDeclaredMethod("internalGenerateActions");
        method.setAccessible(true);
        method.invoke(sourceGenerator);

        // then the unavailable service is skipped: no class is generated for it
        assertFalse(Files.exists(generatedPath(DISAPPEARING_SCOPE, DisappearingThingActions.class)),
                "The unavailable service must not be generated");
        // ... while the available one is still generated
        assertTrue(Files.exists(generatedPath(AVAILABLE_SCOPE, AvailableThingActions.class)),
                "The available service must be generated");

        // and only the reference which was really acquired is released
        verify(bundleContext).ungetService(availableReference);
        verify(bundleContext, never()).ungetService(disappearingReference);
    }

    /**
     * The names of the action inputs are used as Java parameter names in the generated code. As they are provided by
     * the bindings, they are not necessarily valid Java identifiers (for example "Device Id" in the avmfritz
     * binding): they have to be sanitized, as the whole helper library would not compile otherwise.
     */
    @Test
    public void actionParameterNamesAreSanitized() throws Exception {
        @SuppressWarnings("unchecked")
        ServiceReference<ThingActions> reference = mock(ServiceReference.class);
        when(bundleContext.getServiceReferences(ThingActions.class, null)).thenReturn(List.of(reference));
        when(bundleContext.getService(reference)).thenReturn(new InvalidParameterNameThingActions());

        ActionType actionType = new ActionType(INVALID_PARAMETER_NAME_SCOPE + ".invalidParameterName#0123456789", null,
                List.of(new Input("Device Id", "java.lang.Long", "", "", Set.of(), true, "", "")));
        when(moduleTypeRegistry.getActions()).thenReturn(List.of(actionType));

        Method method = SourceGenerator.class.getDeclaredMethod("internalGenerateActions");
        method.setAccessible(true);
        method.invoke(sourceGenerator);

        Path path = generatedPath(INVALID_PARAMETER_NAME_SCOPE, InvalidParameterNameThingActions.class);
        assertTrue(Files.exists(path), "The generated file " + path + " does not exist");
        String source = Files.readString(path);
        assertTrue(source.contains("Long Device_Id"), "The parameter name must be sanitized:\n" + source);

        GeneratedSourceCompiler.compile(path, tempDir.resolve("compiled"));
    }

    @Test
    public void actionParametersDoNotCollideWithGeneratedLocals() throws Exception {
        @SuppressWarnings("unchecked")
        ServiceReference<ThingActions> reference = mock(ServiceReference.class);
        when(bundleContext.getServiceReferences(ThingActions.class, null)).thenReturn(List.of(reference));
        when(bundleContext.getService(reference)).thenReturn(new ReservedParameterNameThingActions());

        List<Input> inputs = List.of("method", "thingActionClass", "returnValue", "e", "method_").stream()
                .map(name -> new Input(name, String.class.getName(), "", "", Set.of(), true, "", "")).toList();
        ActionType actionType = new ActionType(RESERVED_PARAMETER_SCOPE + ".reservedParameterNames#0123456789", null,
                inputs);
        when(moduleTypeRegistry.getActions()).thenReturn(List.of(actionType));

        Method method = SourceGenerator.class.getDeclaredMethod("internalGenerateActions");
        method.setAccessible(true);
        method.invoke(sourceGenerator);

        Path path = generatedPath(RESERVED_PARAMETER_SCOPE, ReservedParameterNameThingActions.class);
        assertTrue(Files.exists(path), "The generated file " + path + " does not exist");
        String source = Files.readString(path);
        assertTrue(
                source.contains(
                        "String method_, String thingActionClass_, String returnValue_, String e_, String method__2"),
                "The action parameters must not collide with generated locals:\n" + source);
        assertTrue(
                source.contains("method.invoke(thingActions, method_, thingActionClass_, returnValue_, e_, method__2)"),
                "The generated invocation must use the sanitized parameter names:\n" + source);

        GeneratedSourceCompiler.compile(path, tempDir.resolve("compiled"));
    }

    /**
     * The descriptions of the actions and of their parameters are inserted inside Javadoc comments: they must not be
     * able to close the comment prematurely, otherwise the rest of the description is interpreted as Java code.
     */
    @Test
    public void actionDescriptionsAreSanitized() throws Exception {
        @SuppressWarnings("unchecked")
        ServiceReference<ThingActions> reference = mock(ServiceReference.class);
        when(bundleContext.getServiceReferences(ThingActions.class, null)).thenReturn(List.of(reference));
        when(bundleContext.getService(reference)).thenReturn(new InvalidParameterNameThingActions());

        ActionType actionType = new ActionType(INVALID_PARAMETER_NAME_SCOPE + ".invalidParameterName#0123456789", null,
                List.of(new Input("Device Id", "java.lang.Long", "", "Broken */ public static String evil = \"x\";",
                        Set.of(), true, "", "")));
        when(moduleTypeRegistry.getActions()).thenReturn(List.of(actionType));

        Method method = SourceGenerator.class.getDeclaredMethod("internalGenerateActions");
        method.setAccessible(true);
        method.invoke(sourceGenerator);

        Path path = generatedPath(INVALID_PARAMETER_NAME_SCOPE, InvalidParameterNameThingActions.class);
        assertTrue(Files.exists(path), "The generated file " + path + " does not exist");
        String source = Files.readString(path);
        assertTrue(source.contains("*\\/"), "The comment terminating sequence must be neutralized:\n" + source);

        GeneratedSourceCompiler.compile(path, tempDir.resolve("compiled"));
    }

    private Path generatedPath(String scope, Class<?> actionClass) {
        String packageName = SourceWriter.getPackageName(SourceGenerator.GENERATED, scope);
        return tempDir.resolve(packageName.replace('.', File.separatorChar))
                .resolve(actionClass.getSimpleName() + ".java");
    }

    @ThingActionsScope(name = AVAILABLE_SCOPE)
    public static class AvailableThingActions implements ThingActions {

        @RuleAction(label = "Available action")
        public void availableAction() {
            // nothing to do, this method only exists to be detected as an action
        }

        @Override
        public void setThingHandler(ThingHandler handler) {
            // nothing to do
        }

        @Override
        public @Nullable ThingHandler getThingHandler() {
            return null;
        }
    }

    @ThingActionsScope(name = DISAPPEARING_SCOPE)
    public static class DisappearingThingActions implements ThingActions {

        @RuleAction(label = "Disappearing action")
        public void disappearingAction() {
            // nothing to do, this method only exists to be detected as an action
        }

        @Override
        public void setThingHandler(ThingHandler handler) {
            // nothing to do
        }

        @Override
        public @Nullable ThingHandler getThingHandler() {
            return null;
        }
    }

    @ThingActionsScope(name = INVALID_PARAMETER_NAME_SCOPE)
    public static class InvalidParameterNameThingActions implements ThingActions {

        @RuleAction(label = "Action with an input whose name is not a valid Java identifier")
        public void invalidParameterName(@ActionInput(name = "Device Id") Long deviceId) {
            // nothing to do, this method only exists to be detected as an action
        }

        @Override
        public void setThingHandler(ThingHandler handler) {
            // nothing to do
        }

        @Override
        public @Nullable ThingHandler getThingHandler() {
            return null;
        }
    }

    @ThingActionsScope(name = RESERVED_PARAMETER_SCOPE)
    public static class ReservedParameterNameThingActions implements ThingActions {

        @RuleAction(label = "Action with parameters that conflict with generated locals")
        public String reservedParameterNames(@ActionInput(name = "method") String parameterMethod,
                @ActionInput(name = "thingActionClass") String parameterThingActionClass,
                @ActionInput(name = "returnValue") String parameterReturnValue,
                @ActionInput(name = "e") String parameterE, @ActionInput(name = "method_") String parameterMethod_) {
            return parameterMethod + parameterThingActionClass + parameterReturnValue + parameterE + parameterMethod_;
        }

        @Override
        public void setThingHandler(ThingHandler handler) {
            // nothing to do
        }

        @Override
        public @Nullable ThingHandler getThingHandler() {
            return null;
        }
    }
}
