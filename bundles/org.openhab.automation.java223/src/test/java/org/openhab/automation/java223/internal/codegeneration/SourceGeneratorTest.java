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
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.argThat;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.io.File;
import java.lang.reflect.Method;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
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
import org.openhab.core.automation.module.script.defaultscope.ScriptThingActions;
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

    @Test
    public void actionFactoriesDisambiguateClassesWithTheSameSimpleName() throws Exception {
        @SuppressWarnings("unchecked")
        ServiceReference<ThingActions> firstReference = mock(ServiceReference.class);
        @SuppressWarnings("unchecked")
        ServiceReference<ThingActions> secondReference = mock(ServiceReference.class);
        FirstActionContainer.SharedThingActions firstActions = new FirstActionContainer.SharedThingActions();
        SecondActionContainer.SharedThingActions secondActions = new SecondActionContainer.SharedThingActions();
        when(bundleContext.getServiceReferences(ThingActions.class, null))
                .thenReturn(List.of(firstReference, secondReference));
        when(bundleContext.getService(firstReference)).thenReturn(firstActions);
        when(bundleContext.getService(secondReference)).thenReturn(secondActions);

        Method method = SourceGenerator.class.getDeclaredMethod("internalGenerateActions");
        method.setAccessible(true);
        method.invoke(sourceGenerator);

        Path firstActionSource = generatedPath(FirstActionContainer.SCOPE,
                FirstActionContainer.SharedThingActions.class);
        Path secondActionSource = generatedPath(SecondActionContainer.SCOPE,
                SecondActionContainer.SharedThingActions.class);
        Path factorySource = tempDir
                .resolve(SourceWriter.getPackageName(SourceGenerator.GENERATED).replace('.', File.separatorChar))
                .resolve("Actions.java");
        String firstActionType = SourceWriter.getPackageName(SourceGenerator.GENERATED, FirstActionContainer.SCOPE)
                + ".SharedThingActions";
        String secondActionType = SourceWriter.getPackageName(SourceGenerator.GENERATED, SecondActionContainer.SCOPE)
                + ".SharedThingActions";
        String factory = Files.readString(factorySource);
        assertTrue(factory.contains("public " + firstActionType + " getFirstscope_SharedThingActions(String thingUID)"),
                "The first factory must use its action's qualified type:\n" + factory);
        assertTrue(
                factory.contains("public " + secondActionType + " getSecondscope_SharedThingActions(String thingUID)"),
                "The second factory must use its action's qualified type:\n" + factory);
        assertFalse(factory.contains("import " + firstActionType + ";"),
                "The factory must not import action types by their potentially ambiguous names:\n" + factory);
        assertFalse(factory.contains("import " + secondActionType + ";"),
                "The factory must not import action types by their potentially ambiguous names:\n" + factory);

        Path compiledClasses = tempDir.resolve("compiled");
        GeneratedSourceCompiler.compile(List.of(firstActionSource, secondActionSource, factorySource), compiledClasses);
        String actionsClassName = SourceWriter.getPackageName(SourceGenerator.GENERATED) + ".Actions";
        try (URLClassLoader classLoader = new URLClassLoader(new URL[] { compiledClasses.toUri().toURL() },
                getClass().getClassLoader())) {
            Class<?> actionsClass = classLoader.loadClass(actionsClassName);
            List<String> lookups = new ArrayList<>();
            ScriptThingActions scriptActions = (scope, thingUID) -> {
                lookups.add(scope + ":" + thingUID);
                return switch (scope) {
                    case FirstActionContainer.SCOPE -> firstActions;
                    case SecondActionContainer.SCOPE -> secondActions;
                    default -> throw new AssertionError("Unexpected action scope: " + scope);
                };
            };
            Object actionsFactory = requireNonNullResult(
                    actionsClass.getConstructor(ScriptThingActions.class).newInstance(scriptActions));

            Object firstWrapper = requireNonNullResult(actionsClass
                    .getMethod("getFirstscope_SharedThingActions", String.class).invoke(actionsFactory, "first-uid"));
            Object secondWrapper = requireNonNullResult(actionsClass
                    .getMethod("getSecondscope_SharedThingActions", String.class).invoke(actionsFactory, "second-uid"));

            assertEquals(SourceWriter.getPackageName(SourceGenerator.GENERATED, FirstActionContainer.SCOPE)
                    + ".SharedThingActions", firstWrapper.getClass().getName());
            assertEquals(SourceWriter.getPackageName(SourceGenerator.GENERATED, SecondActionContainer.SCOPE)
                    + ".SharedThingActions", secondWrapper.getClass().getName());
            assertEquals(List.of("firstscope:first-uid", "secondscope:second-uid"), lookups);
        }
    }

    @Test
    public void originalActionTypeDoesNotConflictWithGeneratedWrapper() throws Exception {
        @SuppressWarnings("unchecked")
        ServiceReference<ThingActions> reference = mock(ServiceReference.class);
        SelfReturningThingActions actions = new SelfReturningThingActions();
        when(bundleContext.getServiceReferences(ThingActions.class, null)).thenReturn(List.of(reference));
        when(bundleContext.getService(reference)).thenReturn(actions);

        String actionTypeName = SelfReturningThingActions.class.getName();
        ActionType echoActionType = new ActionType(SelfReturningThingActions.SCOPE + ".echo#0123456789", null,
                List.of(new Input("action", actionTypeName, "", "", Set.of(), true, "", "")));
        when(moduleTypeRegistry.getActions()).thenReturn(List.of(
                new ActionType(SelfReturningThingActions.SCOPE + ".returnSelf#0123456789", null, List.of()),
                new ActionType(SelfReturningThingActions.SCOPE + ".returnSelfList#0123456789", null, List.of()),
                new ActionType(SelfReturningThingActions.SCOPE + ".returnSelfArray#0123456789", null, List.of()),
                echoActionType));

        DependencyGenerator dependencyGenerator = mock(DependencyGenerator.class);
        sourceGenerator = new SourceGenerator(new SourceWriter(tempDir), dependencyGenerator,
                mock(InjectedCodeGenerator.class), itemRegistry, thingRegistry, moduleTypeRegistry, bundleContext,
                scheduledPool);

        Method method = SourceGenerator.class.getDeclaredMethod("internalGenerateActions");
        method.setAccessible(true);
        method.invoke(sourceGenerator);
        verify(dependencyGenerator)
                .setClassesToAddToDependenciesLib(argThat(classes -> classes.contains(actionTypeName)));

        Path path = generatedPath(SelfReturningThingActions.SCOPE, SelfReturningThingActions.class);
        String source = Files.readString(path);
        String originalTypeName = SelfReturningThingActions.class.getCanonicalName();
        assertTrue(source.contains("public " + originalTypeName + " returnSelf()"),
                "The action return type must remain fully qualified:\n" + source);
        assertTrue(source.contains("return (" + originalTypeName + ") returnValue;"),
                "The action return cast must remain fully qualified:\n" + source);
        assertTrue(source.contains("public List<" + originalTypeName + "> returnSelfList()"),
                "The original type must remain qualified inside a generic return type:\n" + source);
        assertTrue(source.contains("public " + originalTypeName + "[] returnSelfArray()"),
                "The original type must remain qualified inside an array return type:\n" + source);
        assertTrue(source.contains("echo(" + originalTypeName + " action)"),
                "The original type must remain qualified in action parameters:\n" + source);
        assertFalse(source.contains("import " + originalTypeName + ";"),
                "The generated wrapper must not import its own name:\n" + source);

        Path compiledClasses = tempDir.resolve("compiled");
        GeneratedSourceCompiler.compile(path, compiledClasses);
        String generatedClassName = SourceWriter.getPackageName(SourceGenerator.GENERATED,
                SelfReturningThingActions.SCOPE) + "." + SelfReturningThingActions.class.getSimpleName();
        try (URLClassLoader classLoader = new URLClassLoader(new URL[] { compiledClasses.toUri().toURL() },
                getClass().getClassLoader())) {
            Class<?> generatedClass = classLoader.loadClass(generatedClassName);
            Object wrapper = requireNonNullResult(generatedClass.getConstructor(ScriptThingActions.class, String.class)
                    .newInstance((ScriptThingActions) (scope, thingUID) -> actions, "thing"));

            assertSame(actions, requireNonNullResult(generatedClass.getMethod("returnSelf").invoke(wrapper)));
            assertEquals(List.of(actions),
                    requireNonNullResult(generatedClass.getMethod("returnSelfList").invoke(wrapper)));
            Object[] returnedActions = (Object[]) requireNonNullResult(
                    generatedClass.getMethod("returnSelfArray").invoke(wrapper));
            assertSame(actions, requireNonNullResult(returnedActions[0]));
            assertSame(actions, requireNonNullResult(
                    generatedClass.getMethod("echo", SelfReturningThingActions.class).invoke(wrapper, actions)));
        }
    }

    @Test
    public void generatedActionsUseCanonicalNestedTypeNames() throws Exception {
        @SuppressWarnings("unchecked")
        ServiceReference<ThingActions> reference = mock(ServiceReference.class);
        NestedTypesThingActions actions = new NestedTypesThingActions();
        DependencyGenerator dependencyGenerator = mock(DependencyGenerator.class);
        when(bundleContext.getServiceReferences(ThingActions.class, null)).thenReturn(List.of(reference));
        when(bundleContext.getService(reference)).thenReturn(actions);
        sourceGenerator = new SourceGenerator(new SourceWriter(tempDir), dependencyGenerator,
                mock(InjectedCodeGenerator.class), itemRegistry, thingRegistry, moduleTypeRegistry, bundleContext,
                scheduledPool);

        Method method = SourceGenerator.class.getDeclaredMethod("internalGenerateActions");
        method.setAccessible(true);
        method.invoke(sourceGenerator);

        Path path = generatedPath(NestedTypesThingActions.SCOPE, NestedTypesThingActions.class);
        String source = Files.readString(path);
        String nestedTypeName = NestedPayload.class.getCanonicalName();
        assertTrue(source.contains("NestedPayload echoNested(NestedPayload param0)"),
                "The nested action type must use a source-compatible name:\n" + source);
        assertTrue(source.contains("List<NestedPayload> echoNestedList(List<NestedPayload> param0)"),
                "Nested types must be rendered inside generic arguments:\n" + source);
        assertTrue(source.contains("NestedPayload[] echoNestedArray(NestedPayload[] param0)"),
                "Nested types must be rendered inside arrays:\n" + source);
        assertTrue(source.contains("import " + nestedTypeName + ";"),
                "The canonical nested type must be imported:\n" + source);
        assertFalse(source.contains("$"), "Binary nested type names must not appear in generated source:\n" + source);
        verify(dependencyGenerator)
                .setClassesToAddToDependenciesLib(argThat(classes -> classes.contains(NestedPayload.class.getName())
                        && classes.contains(SourceGeneratorTest.class.getName())));

        Path compiledClasses = tempDir.resolve("compiled");
        GeneratedSourceCompiler.compile(path, compiledClasses);
        String generatedClassName = SourceWriter.getPackageName(SourceGenerator.GENERATED,
                NestedTypesThingActions.SCOPE) + "." + NestedTypesThingActions.class.getSimpleName();
        try (URLClassLoader classLoader = new URLClassLoader(new URL[] { compiledClasses.toUri().toURL() },
                getClass().getClassLoader())) {
            Class<?> generatedClass = classLoader.loadClass(generatedClassName);
            Object wrapper = requireNonNullResult(generatedClass.getConstructor(ScriptThingActions.class, String.class)
                    .newInstance((ScriptThingActions) (scope, thingUID) -> actions, "nested"));
            NestedPayload payload = new NestedPayload();

            assertSame(payload, requireNonNullResult(
                    generatedClass.getMethod("echoNested", NestedPayload.class).invoke(wrapper, payload)));
            assertEquals(List.of(payload), requireNonNullResult(
                    generatedClass.getMethod("echoNestedList", List.class).invoke(wrapper, List.of(payload))));
        }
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

        String unicodeCommentTerminator = "\\" + "u002a/";
        ActionType actionType = new ActionType(INVALID_PARAMETER_NAME_SCOPE + ".invalidParameterName#0123456789", null,
                null, "Action " + unicodeCommentTerminator, null, null,
                List.of(new Input("Device Id", "java.lang.Long", "",
                        "Broken " + unicodeCommentTerminator + " */ public static String evil = \"x\";", Set.of(), true,
                        "", "")),
                null);
        when(moduleTypeRegistry.getActions()).thenReturn(List.of(actionType));

        Method method = SourceGenerator.class.getDeclaredMethod("internalGenerateActions");
        method.setAccessible(true);
        method.invoke(sourceGenerator);

        Path path = generatedPath(INVALID_PARAMETER_NAME_SCOPE, InvalidParameterNameThingActions.class);
        assertTrue(Files.exists(path), "The generated file " + path + " does not exist");
        String source = Files.readString(path);
        assertTrue(source.contains("Action &#92;u002a/"),
                "The action description must be safe in Java comments:\n" + source);
        assertTrue(source.contains("Broken &#92;u002a/"),
                "The parameter description must be safe in Java comments:\n" + source);
        assertTrue(source.contains("*\\/"), "The comment terminating sequence must be neutralized:\n" + source);

        GeneratedSourceCompiler.compile(path, tempDir.resolve("compiled"));
    }

    private Path generatedPath(String scope, Class<?> actionClass) {
        String packageName = SourceWriter.getPackageName(SourceGenerator.GENERATED, scope);
        return tempDir.resolve(packageName.replace('.', File.separatorChar))
                .resolve(actionClass.getSimpleName() + ".java");
    }

    private static Object requireNonNullResult(@Nullable Object result) {
        if (result == null) {
            throw new AssertionError("Generated action returned null");
        }
        return result;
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

    public static class FirstActionContainer {

        static final String SCOPE = "firstscope";

        @ThingActionsScope(name = SCOPE)
        public static class SharedThingActions implements ThingActions {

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

    public static class SecondActionContainer {

        static final String SCOPE = "secondscope";

        @ThingActionsScope(name = SCOPE)
        public static class SharedThingActions implements ThingActions {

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

    public static class NestedPayload {
    }

    @ThingActionsScope(name = "nestedtypes")
    public static class NestedTypesThingActions implements ThingActions {

        static final String SCOPE = "nestedtypes";

        @RuleAction(label = "Return nested action type")
        public NestedPayload echoNested(@ActionInput(name = "payload") NestedPayload payload) {
            return payload;
        }

        @RuleAction(label = "Return a generic nested action type")
        public List<NestedPayload> echoNestedList(@ActionInput(name = "payloads") List<NestedPayload> payloads) {
            return payloads;
        }

        @RuleAction(label = "Return a nested action type array")
        public NestedPayload[] echoNestedArray(@ActionInput(name = "payloads") NestedPayload[] payloads) {
            return payloads;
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

    @ThingActionsScope(name = "selfreturning")
    public static class SelfReturningThingActions implements ThingActions {

        static final String SCOPE = "selfreturning";

        @RuleAction(label = "Return the action")
        public SelfReturningThingActions returnSelf() {
            return this;
        }

        @RuleAction(label = "Return a list of actions")
        public List<SelfReturningThingActions> returnSelfList() {
            return List.of(this);
        }

        @RuleAction(label = "Return an array of actions")
        public SelfReturningThingActions[] returnSelfArray() {
            return new SelfReturningThingActions[] { this };
        }

        @RuleAction(label = "Return an action input")
        public SelfReturningThingActions echo(@ActionInput(name = "action") SelfReturningThingActions action) {
            return action;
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
