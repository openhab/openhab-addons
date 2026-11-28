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
package org.openhab.automation.pythonscripting.internal.scriptengine.graal;

import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.lang.reflect.InvocationTargetException;
import java.util.concurrent.CancellationException;

import javax.script.ScriptException;

import org.graalvm.polyglot.PolyglotException;
import org.graalvm.polyglot.Value;
import org.junit.jupiter.api.Test;

/**
 * Tests cancellation translation at the GraalPython invocation boundary.
 *
 * @author Cold Leeks - Initial contribution
 */
class GraalPythonScriptEngineTest {
    private interface TestCallback {
        void execute();
    }

    @Test
    void cancelledGraalExecutionBecomesCancellationException() {
        PolyglotException polyglotException = mock(PolyglotException.class);
        when(polyglotException.isCancelled()).thenReturn(true);
        when(polyglotException.getMessage()).thenReturn("Context execution was cancelled.");

        CancellationException cancellationException = GraalPythonScriptEngine
                .translateGraalCancellation(polyglotException);
        assertNotNull(cancellationException);

        assertSame(polyglotException, cancellationException.getCause());
    }

    @Test
    void realScriptExceptionIsNotTranslated() {
        PolyglotException polyglotException = mock(PolyglotException.class);
        when(polyglotException.isCancelled()).thenReturn(false);

        assertNull(GraalPythonScriptEngine.translateGraalCancellation(polyglotException));

        ScriptException scriptException = GraalPythonScriptEngine.toScriptException(polyglotException);
        assertInstanceOf(ScriptException.class, scriptException);
    }

    @Test
    void cancelledInvocationTargetExceptionBecomesCancellationException() {
        PolyglotException polyglotException = mock(PolyglotException.class);
        when(polyglotException.isCancelled()).thenReturn(true);
        when(polyglotException.getMessage()).thenReturn("Context execution was cancelled.");
        InvocationTargetException invocationTargetException = new InvocationTargetException(polyglotException);

        RuntimeException translated = GraalPythonScriptEngine
                .translateGraalInvocationException(invocationTargetException);

        assertInstanceOf(CancellationException.class, translated);
        assertSame(polyglotException, translated.getCause());
    }

    @Test
    void realInvocationExceptionIsNotTranslated() {
        RuntimeException runtimeException = new RuntimeException("real script error");

        RuntimeException translated = GraalPythonScriptEngine.translateGraalInvocationException(runtimeException);

        assertSame(runtimeException, translated);
    }

    @Test
    void cancelledHostProxyCallbackBecomesCancellationException() {
        PolyglotException polyglotException = mock(PolyglotException.class);
        when(polyglotException.isCancelled()).thenReturn(true);
        when(polyglotException.getMessage()).thenReturn("Context execution was cancelled.");

        Value guestValue = mock(Value.class);
        when(guestValue.canInvokeMember("execute")).thenReturn(true);
        TestCallback guestProxy = mock(TestCallback.class);
        doThrow(polyglotException).when(guestProxy).execute();
        when(guestValue.as(TestCallback.class)).thenReturn(guestProxy);

        TestCallback hostProxy = GraalPythonScriptEngine.getInterfaceInner(guestValue, TestCallback.class);
        CancellationException cancellationException = assertThrows(CancellationException.class, hostProxy::execute);
        assertSame(polyglotException, cancellationException.getCause());
    }

    @Test
    void realHostProxyExceptionIsNotTranslated() {
        RuntimeException runtimeException = new RuntimeException("real script error");

        Value guestValue = mock(Value.class);
        when(guestValue.canInvokeMember("execute")).thenReturn(true);
        TestCallback guestProxy = mock(TestCallback.class);
        doThrow(runtimeException).when(guestProxy).execute();
        when(guestValue.as(TestCallback.class)).thenReturn(guestProxy);

        TestCallback hostProxy = GraalPythonScriptEngine.getInterfaceInner(guestValue, TestCallback.class);
        RuntimeException unchanged = assertThrows(RuntimeException.class, hostProxy::execute);
        assertSame(runtimeException, unchanged);
    }
}
