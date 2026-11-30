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
package org.openhab.automation.jsscriptinglsp.internal;

import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Supplier;

import javax.script.Compilable;
import javax.script.ScriptException;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.eclipse.lsp4j.CompletionItem;
import org.eclipse.lsp4j.CompletionList;
import org.eclipse.lsp4j.CompletionParams;
import org.eclipse.lsp4j.Diagnostic;
import org.eclipse.lsp4j.DiagnosticSeverity;
import org.eclipse.lsp4j.DidChangeTextDocumentParams;
import org.eclipse.lsp4j.DidCloseTextDocumentParams;
import org.eclipse.lsp4j.DidOpenTextDocumentParams;
import org.eclipse.lsp4j.DidSaveTextDocumentParams;
import org.eclipse.lsp4j.Hover;
import org.eclipse.lsp4j.HoverParams;
import org.eclipse.lsp4j.Position;
import org.eclipse.lsp4j.PublishDiagnosticsParams;
import org.eclipse.lsp4j.Range;
import org.eclipse.lsp4j.TextDocumentItem;
import org.eclipse.lsp4j.jsonrpc.messages.Either;
import org.eclipse.lsp4j.services.LanguageClient;
import org.eclipse.lsp4j.services.TextDocumentService;
import org.openhab.core.automation.module.script.ScriptEngineContainer;
import org.openhab.core.automation.module.script.ScriptEngineManager;
import org.openhab.core.common.ThreadPoolManager;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Tracks open documents and publishes JavaScript parser diagnostics.
 *
 * @author Patrik Gfeller - Initial contribution
 */
@NonNullByDefault
final class JavaScriptTextDocumentService implements TextDocumentService {
    private static final String JS_MIME_TYPE = "application/javascript";
    private static final ExecutorService ANALYSIS_EXECUTOR = ThreadPoolManager.getPool("javascript-lsp");

    private final Logger logger = LoggerFactory.getLogger(JavaScriptTextDocumentService.class);
    private final Object typeScriptServiceLock = new Object();
    private final ScriptEngineManager scriptEngineManager;
    private final Supplier<JavaScriptTypeScriptService> typeScriptServiceFactory;
    private final ConcurrentMap<String, DocumentSnapshot> documents = new ConcurrentHashMap<>();
    private final AtomicBoolean typeScriptWarmupScheduled = new AtomicBoolean();
    private final AtomicLong documentGeneration = new AtomicLong();
    private volatile @Nullable LanguageClient client;
    private @Nullable JavaScriptTypeScriptService typeScriptService;
    private boolean disposed;

    JavaScriptTextDocumentService(ScriptEngineManager scriptEngineManager) {
        this(scriptEngineManager, JavaScriptTypeScriptService::new);
    }

    JavaScriptTextDocumentService(ScriptEngineManager scriptEngineManager,
            Supplier<JavaScriptTypeScriptService> typeScriptServiceFactory) {
        this.scriptEngineManager = scriptEngineManager;
        this.typeScriptServiceFactory = typeScriptServiceFactory;
    }

    void connect(LanguageClient client) {
        this.client = client;
    }

    void dispose() {
        JavaScriptTypeScriptService service;
        synchronized (this) {
            disposed = true;
            documents.clear();
            client = null;
            service = typeScriptService;
            typeScriptService = null;
        }
        if (service != null) {
            try {
                ANALYSIS_EXECUTOR.execute(service::close);
            } catch (RejectedExecutionException e) {
                logger.error("Could not schedule JavaScript type-service shutdown", e);
                service.close();
            }
        }
    }

    @Override
    @NonNullByDefault({})
    public void didOpen(DidOpenTextDocumentParams params) {
        TextDocumentItem document = params.getTextDocument();
        DocumentSnapshot snapshot = new DocumentSnapshot(document.getUri(), document.getVersion(), document.getText(),
                documentGeneration.incrementAndGet());
        updateDocument(snapshot);
        scheduleAnalysis(snapshot);
        scheduleTypeScriptWarmup();
    }

    @Override
    @NonNullByDefault({})
    public void didChange(DidChangeTextDocumentParams params) {
        String uri = params.getTextDocument().getUri();
        int version = params.getTextDocument().getVersion();
        List<org.eclipse.lsp4j.TextDocumentContentChangeEvent> changes = params.getContentChanges();
        if (changes.isEmpty()) {
            return;
        }

        String text = changes.getLast().getText();
        @Nullable
        DocumentSnapshot current = documents.get(uri);
        if (current == null || version <= current.version()) {
            return;
        }
        DocumentSnapshot updated = new DocumentSnapshot(uri, version, text, documentGeneration.incrementAndGet());
        if (replaceDocument(current, updated)) {
            scheduleAnalysis(updated);
        }
    }

    @Override
    @NonNullByDefault({})
    public void didClose(DidCloseTextDocumentParams params) {
        String uri = params.getTextDocument().getUri();
        synchronized (this) {
            documents.remove(uri);
        }
        removeTypeScriptDocument(uri);
        LanguageClient connectedClient = client;
        if (connectedClient != null) {
            connectedClient.publishDiagnostics(new PublishDiagnosticsParams(uri, List.of()));
        }
    }

    @Override
    @NonNullByDefault({})
    public void didSave(DidSaveTextDocumentParams params) {
    }

    @Override
    @NonNullByDefault({})
    @SuppressWarnings("null") // LSP4J's generated Either type does not preserve the nested null annotations.
    public CompletableFuture<Either<List<CompletionItem>, CompletionList>> completion(CompletionParams params) {
        String uri = params.getTextDocument().getUri();
        Position position = params.getPosition();
        return submitLanguageFeature(() -> {
            if (!documents.containsKey(uri)) {
                return Either.forLeft(List.of());
            }
            JavaScriptTypeScriptService service = getOrCreateTypeScriptService();
            if (service == null) {
                return Either.forLeft(List.of());
            }
            synchronized (service) {
                DocumentSnapshot snapshot = documents.get(uri);
                if (snapshot == null) {
                    return Either.forLeft(List.of());
                }
                service.updateDocument(uri, snapshot.text(), snapshot.generation());
                return Either.forLeft(service.completions(uri, position));
            }
        });
    }

    @Override
    @NonNullByDefault({})
    public CompletableFuture<Hover> hover(HoverParams params) {
        String uri = params.getTextDocument().getUri();
        Position position = params.getPosition();
        return submitLanguageFeature(() -> {
            if (!documents.containsKey(uri)) {
                return null;
            }
            JavaScriptTypeScriptService service = getOrCreateTypeScriptService();
            if (service == null) {
                return null;
            }
            synchronized (service) {
                DocumentSnapshot snapshot = documents.get(uri);
                if (snapshot == null) {
                    return null;
                }
                service.updateDocument(uri, snapshot.text(), snapshot.generation());
                return service.hover(uri, position);
            }
        });
    }

    private synchronized void updateDocument(DocumentSnapshot snapshot) {
        if (disposed) {
            return;
        }
        documents.put(snapshot.uri(), snapshot);
    }

    private synchronized boolean replaceDocument(DocumentSnapshot current, DocumentSnapshot updated) {
        if (disposed || !documents.replace(updated.uri(), current, updated)) {
            return false;
        }
        return true;
    }

    private void removeTypeScriptDocument(String uri) {
        JavaScriptTypeScriptService service;
        synchronized (this) {
            service = typeScriptService;
        }
        if (service == null) {
            return;
        }
        try {
            ANALYSIS_EXECUTOR.execute(() -> {
                synchronized (service) {
                    if (!documents.containsKey(uri)) {
                        service.removeDocument(uri);
                    }
                }
            });
        } catch (RejectedExecutionException e) {
            logger.error("Could not schedule removal of JavaScript document {}", uri, e);
        }
    }

    private @Nullable JavaScriptTypeScriptService getOrCreateTypeScriptService() {
        synchronized (typeScriptServiceLock) {
            synchronized (this) {
                if (disposed) {
                    return null;
                }
                JavaScriptTypeScriptService service = typeScriptService;
                if (service != null) {
                    return service;
                }
            }

            JavaScriptTypeScriptService service = Objects.requireNonNull(typeScriptServiceFactory.get());
            try {
                boolean disposedAtInitialization;
                synchronized (this) {
                    disposedAtInitialization = disposed;
                    if (!disposedAtInitialization) {
                        typeScriptService = service;
                    }
                }
                if (disposedAtInitialization) {
                    service.close();
                    return null;
                }
            } catch (RuntimeException e) {
                service.close();
                throw e;
            }
            return service;
        }
    }

    private <T> CompletableFuture<T> submitLanguageFeature(Supplier<T> feature) {
        try {
            return CompletableFuture.supplyAsync(feature, ANALYSIS_EXECUTOR);
        } catch (RejectedExecutionException e) {
            logger.error("Could not schedule JavaScript language feature request", e);
            return CompletableFuture.failedFuture(e);
        }
    }

    private void scheduleAnalysis(DocumentSnapshot snapshot) {
        try {
            ANALYSIS_EXECUTOR.execute(() -> analyzeAndPublish(snapshot));
        } catch (RejectedExecutionException e) {
            logger.error("Could not schedule JavaScript analysis for {}", snapshot.uri(), e);
        }
    }

    private void scheduleTypeScriptWarmup() {
        if (!typeScriptWarmupScheduled.compareAndSet(false, true)) {
            return;
        }
        try {
            ANALYSIS_EXECUTOR.execute(() -> {
                try {
                    JavaScriptTypeScriptService service = getOrCreateTypeScriptService();
                    if (service != null) {
                        service.warmUp();
                    }
                } catch (RuntimeException e) {
                    typeScriptWarmupScheduled.set(false);
                    logger.error("Could not warm up the JavaScript type service", e);
                }
            });
        } catch (RejectedExecutionException e) {
            typeScriptWarmupScheduled.set(false);
            logger.error("Could not schedule JavaScript type-service warm-up", e);
        }
    }

    private void analyzeAndPublish(DocumentSnapshot snapshot) {
        List<Diagnostic> diagnostics = analyze(snapshot.uri(), snapshot.text());
        DocumentSnapshot current = documents.get(snapshot.uri());
        LanguageClient connectedClient = client;
        if (current != null && current.generation() == snapshot.generation() && connectedClient != null) {
            PublishDiagnosticsParams params = createDiagnosticsParams(snapshot.uri(), diagnostics);
            params.setVersion(snapshot.version());
            connectedClient.publishDiagnostics(params);
        }
    }

    @SuppressWarnings("null") // LSP4J's generated list API is unannotated; diagnostics are non-null here.
    private static PublishDiagnosticsParams createDiagnosticsParams(String uri, List<Diagnostic> diagnostics) {
        return new PublishDiagnosticsParams(uri, diagnostics);
    }

    private List<Diagnostic> analyze(String uri, String source) {
        String engineIdentifier = "jsscriptinglsp-" + UUID.randomUUID();
        ScriptEngineContainer container;
        try {
            container = scriptEngineManager.createScriptEngine(JS_MIME_TYPE, engineIdentifier);
        } catch (RuntimeException e) {
            logger.error("Could not create a JavaScript engine for {}", uri, e);
            return List.of(analysisFailureDiagnostic());
        }
        if (container == null) {
            logger.error("No JavaScript script engine is available to analyze {}", uri);
            return List.of(analysisFailureDiagnostic());
        }

        try {
            if (!(container.getScriptEngine() instanceof Compilable compilable)) {
                logger.error("The JavaScript engine does not support compilation for {}", uri);
                return List.of(analysisFailureDiagnostic());
            }
            // Compile only: editor contents must never be executed by the language server.
            compilable.compile(source);
            return List.of();
        } catch (ScriptException e) {
            return List.of(syntaxDiagnostic(e));
        } catch (RuntimeException e) {
            logger.error("JavaScript analysis failed for {}", uri, e);
            return List.of(analysisFailureDiagnostic());
        } finally {
            scriptEngineManager.removeEngine(engineIdentifier);
        }
    }

    private static Diagnostic syntaxDiagnostic(ScriptException exception) {
        int line = Math.max(0, exception.getLineNumber() - 1);
        int character = Math.max(0, exception.getColumnNumber() - 1);
        Position position = new Position(line, character);
        Diagnostic diagnostic = new Diagnostic();
        diagnostic.setRange(new Range(position, position));
        diagnostic.setSeverity(DiagnosticSeverity.Error);
        diagnostic.setSource("openHAB JavaScript LSP");
        diagnostic.setMessage(exception.getMessage() == null ? "Invalid JavaScript syntax" : exception.getMessage());
        return diagnostic;
    }

    private static Diagnostic analysisFailureDiagnostic() {
        Diagnostic diagnostic = new Diagnostic();
        diagnostic.setRange(new Range(new Position(0, 0), new Position(0, 0)));
        diagnostic.setSeverity(DiagnosticSeverity.Error);
        diagnostic.setSource("openHAB JavaScript LSP");
        diagnostic.setMessage("JavaScript analysis failed; see the openHAB log.");
        return diagnostic;
    }

    private record DocumentSnapshot(String uri, int version, String text, long generation) {
    }
}
