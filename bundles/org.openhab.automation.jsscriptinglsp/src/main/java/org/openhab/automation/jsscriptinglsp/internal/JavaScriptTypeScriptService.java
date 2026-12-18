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

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.eclipse.lsp4j.CompletionItem;
import org.eclipse.lsp4j.CompletionItemKind;
import org.eclipse.lsp4j.Hover;
import org.eclipse.lsp4j.MarkupContent;
import org.eclipse.lsp4j.MarkupKind;
import org.eclipse.lsp4j.Position;
import org.eclipse.lsp4j.Range;
import org.eclipse.lsp4j.jsonrpc.messages.Either;
import org.graalvm.polyglot.Context;
import org.graalvm.polyglot.HostAccess;
import org.graalvm.polyglot.Source;
import org.graalvm.polyglot.Value;
import org.graalvm.polyglot.io.IOAccess;

/**
 * Provides type-aware JavaScript completion and hover using the openhab-js declarations.
 *
 * @author Patrik Gfeller - Initial contribution
 */
@NonNullByDefault
final class JavaScriptTypeScriptService implements AutoCloseable {
    private static final String DOCUMENTS_ROOT = "/openhab-lsp/documents/";
    private static final String WARMUP_FILE_NAME = "/openhab-lsp/__warmup__.js";
    private static final String WARMUP_SOURCE = "items.";
    private static final String TYPE_SCRIPT_RESOURCE = "javascript-lsp/node_modules/typescript/lib/typescript.js";
    private static final String LANGUAGE_SERVICE_RESOURCE = "javascript-lsp/language-service.js";

    private final Context context;
    private final Value languageService;
    private final Map<String, String> documentPaths = new HashMap<>();
    private final Map<String, String> documentTexts = new HashMap<>();
    private final LanguageServiceResourceReader resourceReader = new LanguageServiceResourceReader();
    private boolean closed;
    private boolean warmed;

    JavaScriptTypeScriptService() {
        EngineSession session = createLanguageService(resourceReader);
        context = session.context();
        languageService = session.languageService();
    }

    synchronized void updateDocument(String uri, String text, long version) {
        if (closed) {
            return;
        }
        String fileName = documentPaths.computeIfAbsent(uri, JavaScriptTypeScriptService::toFileName);
        documentTexts.put(uri, text);
        languageService.getMember("updateDocument").execute(fileName, text, Long.toString(version));
    }

    synchronized void removeDocument(String uri) {
        if (closed) {
            return;
        }
        String fileName = documentPaths.remove(uri);
        documentTexts.remove(uri);
        if (fileName != null) {
            languageService.getMember("removeDocument").execute(fileName);
        }
    }

    // Prime the declaration graph so the first editor completion does less work.
    synchronized void warmUp() {
        if (closed || warmed) {
            return;
        }
        languageService.getMember("updateDocument").execute(WARMUP_FILE_NAME, WARMUP_SOURCE, "warmup");
        try {
            languageService.getMember("completions").execute(WARMUP_FILE_NAME, WARMUP_SOURCE.length());
        } finally {
            languageService.getMember("removeDocument").execute(WARMUP_FILE_NAME);
        }
        warmed = true;
    }

    synchronized List<CompletionItem> completions(String uri, Position position) {
        if (closed) {
            return List.of();
        }
        String fileName = documentPaths.get(uri);
        String source = documentTexts.get(uri);
        if (fileName == null || source == null) {
            return List.of();
        }

        Value entries = languageService.getMember("completions").execute(fileName, offsetAt(source, position));
        List<CompletionItem> result = new ArrayList<>();
        for (long index = 0; index < entries.getArraySize(); index++) {
            result.add(toCompletionItem(entries.getArrayElement(index)));
        }
        return result;
    }

    synchronized @Nullable Hover hover(String uri, Position position) {
        if (closed) {
            return null;
        }
        String fileName = documentPaths.get(uri);
        String source = documentTexts.get(uri);
        if (fileName == null || source == null) {
            return null;
        }

        Value info = languageService.getMember("hover").execute(fileName, offsetAt(source, position));
        return info.isNull() ? null : toHover(info, source);
    }

    @Override
    public synchronized void close() {
        if (closed) {
            return;
        }
        closed = true;
        documentPaths.clear();
        documentTexts.clear();
        context.close();
    }

    private static EngineSession createLanguageService(LanguageServiceResourceReader resourceReader) {
        Context context = Context.newBuilder("js").allowExperimentalOptions(true)
                .option("engine.WarnInterpreterOnly", "false").allowHostAccess(HostAccess.EXPLICIT)
                .allowHostClassLookup(className -> false).allowIO(IOAccess.NONE).build();
        try {
            String compiler = requireResource(resourceReader, TYPE_SCRIPT_RESOURCE);
            context.eval(Source.newBuilder("js", compiler, "typescript.js").cached(true).build());
            String bridge = requireResource(resourceReader, LANGUAGE_SERVICE_RESOURCE);
            context.eval(Source.newBuilder("js", bridge, "language-service.js").cached(true).build());
            Value create = context.getBindings("js").getMember("createOpenhabTypeScriptLanguageService");
            if (create == null || !create.canExecute()) {
                throw new IllegalStateException("TypeScript language-service bootstrap is unavailable");
            }
            return new EngineSession(context, create.execute(resourceReader));
        } catch (IOException | RuntimeException e) {
            context.close();
            throw new IllegalStateException("Could not initialize the JavaScript TypeScript language service", e);
        }
    }

    private static String requireResource(LanguageServiceResourceReader reader, String name) {
        String resource = reader.readResource(name);
        if (resource == null) {
            throw new IllegalStateException("Missing JavaScript language-service resource: " + name);
        }
        return resource;
    }

    @SuppressWarnings("null") // LSP4J's generated Either type does not preserve the nested null annotations.
    private static CompletionItem toCompletionItem(Value entry) {
        CompletionItem item = new CompletionItem(entry.getMember("label").asString());
        item.setKind(completionKind(entry.getMember("kind").asString()));
        setIfPresent(entry, "detail", item::setDetail);
        String documentation = stringMember(entry, "documentation");
        if (!documentation.isBlank()) {
            item.setDocumentation(Either.forRight(new MarkupContent(MarkupKind.MARKDOWN, documentation)));
        }
        return item;
    }

    private static CompletionItemKind completionKind(String kind) {
        return switch (kind) {
            case "method" -> CompletionItemKind.Method;
            case "function" -> CompletionItemKind.Function;
            case "property" -> CompletionItemKind.Property;
            case "class" -> CompletionItemKind.Class;
            case "interface" -> CompletionItemKind.Interface;
            case "module" -> CompletionItemKind.Module;
            case "enum" -> CompletionItemKind.Enum;
            case "keyword" -> CompletionItemKind.Keyword;
            case "const", "var", "let" -> CompletionItemKind.Variable;
            default -> CompletionItemKind.Text;
        };
    }

    @SuppressWarnings("null") // LSP4J's generated Either type does not preserve the nested null annotations.
    private static Hover toHover(Value info, String source) {
        String signature = stringMember(info, "display");
        String documentation = stringMember(info, "documentation");
        StringBuilder markdown = new StringBuilder("```typescript\n").append(signature).append("\n```");
        if (!documentation.isBlank()) {
            markdown.append("\n\n").append(documentation);
        }
        Hover hover = new Hover();
        hover.setContents(Either.forRight(new MarkupContent(MarkupKind.MARKDOWN, markdown.toString())));
        int start = info.getMember("start").asInt();
        int end = start + info.getMember("length").asInt();
        hover.setRange(new Range(positionAt(source, start), positionAt(source, end)));
        return hover;
    }

    private static String stringMember(Value value, String member) {
        Value field = value.getMember(member);
        return field == null || field.isNull() ? "" : field.asString();
    }

    private static void setIfPresent(Value value, String member, java.util.function.Consumer<String> setter) {
        String field = stringMember(value, member);
        if (!field.isBlank()) {
            setter.accept(field);
        }
    }

    private static int offsetAt(String source, Position position) {
        int offset = 0;
        for (int line = 0; line < position.getLine(); line++) {
            int newline = source.indexOf('\n', offset);
            if (newline < 0) {
                return source.length();
            }
            offset = newline + 1;
        }
        return Math.min(source.length(), offset + Math.max(0, position.getCharacter()));
    }

    private static Position positionAt(String source, int requestedOffset) {
        int offset = Math.min(source.length(), Math.max(0, requestedOffset));
        int line = 0;
        int lineStart = 0;
        for (int index = 0; index < offset; index++) {
            if (source.charAt(index) == '\n') {
                line++;
                lineStart = index + 1;
            }
        }
        return new Position(line, offset - lineStart);
    }

    private static String toFileName(String uri) {
        String encodedUri = Base64.getUrlEncoder().withoutPadding()
                .encodeToString(uri.getBytes(StandardCharsets.UTF_8));
        return DOCUMENTS_ROOT + encodedUri + ".js";
    }

    private record EngineSession(Context context, Value languageService) {
    }

    public static final class LanguageServiceResourceReader {
        private final Map<String, Optional<String>> resources = new ConcurrentHashMap<>();

        @HostAccess.Export
        public @Nullable String readResource(String resourcePath) {
            if (!isAllowedResource(resourcePath)) {
                return null;
            }
            Optional<String> resource = resources.computeIfAbsent(resourcePath,
                    LanguageServiceResourceReader::loadResource);
            return resource == null ? null : resource.orElse(null);
        }

        private static boolean isAllowedResource(String resourcePath) {
            return !resourcePath.contains("..") && !resourcePath.startsWith("/")
                    && (TYPE_SCRIPT_RESOURCE.equals(resourcePath) || LANGUAGE_SERVICE_RESOURCE.equals(resourcePath)
                            || "javascript-lsp/openhab-globals.d.ts".equals(resourcePath)
                            || resourcePath.startsWith("javascript-lsp/node_modules/"));
        }

        private static Optional<String> loadResource(String resourcePath) {
            try (InputStream input = JavaScriptTypeScriptService.class.getResourceAsStream("/" + resourcePath)) {
                return input == null ? Optional.empty()
                        : Optional.of(new String(input.readAllBytes(), StandardCharsets.UTF_8));
            } catch (IOException e) {
                throw new IllegalStateException("Could not read JavaScript language-service resource", e);
            }
        }
    }
}
