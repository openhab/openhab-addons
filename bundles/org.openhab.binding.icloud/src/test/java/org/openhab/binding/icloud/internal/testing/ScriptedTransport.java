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
package org.openhab.binding.icloud.internal.testing;

import java.io.IOException;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Flow;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.openhab.binding.icloud.internal.HttpTransport;

/**
 * A transport that answers from a script and records every request. A request without a matching rule fails the test.
 * The last answer of a rule is repeated.
 *
 * @author Simon Spielmann - Initial contribution
 */
@NonNullByDefault
@SuppressWarnings("null")
public class ScriptedTransport implements HttpTransport {

    /** A request as the session sent it. */
    public record Recorded(String method, String uri, Map<String, String> headers, String body, String thread) {
        public String header(String name) {
            return headers.getOrDefault(name.toLowerCase(java.util.Locale.ROOT), "");
        }

        public boolean has(String name) {
            return headers.containsKey(name.toLowerCase(java.util.Locale.ROOT));
        }
    }

    private record Rule(String method, String urlPart, Deque<FakeResponse> answers) {
    }

    private final List<Rule> rules = new CopyOnWriteArrayList<>();
    private final List<Recorded> requests = new CopyOnWriteArrayList<>();
    private final List<java.util.function.Consumer<Recorded>> observers = new CopyOnWriteArrayList<>();

    /**
     * Adds a rule. Rules added first win.
     *
     * @param method HTTP method
     * @param urlPart text that the request URI must contain
     * @param answers the answers in order, the last one is repeated
     * @return this transport
     */
    public ScriptedTransport on(String method, String urlPart, FakeResponse... answers) {
        rules.add(new Rule(method, urlPart, new ArrayDeque<>(List.of(answers))));
        return this;
    }

    /** Calls the observer with every request before it is answered, on the thread that sent it. */
    public ScriptedTransport onRequest(java.util.function.Consumer<Recorded> observer) {
        observers.add(observer);
        return this;
    }

    public List<Recorded> requests() {
        return new ArrayList<>(requests);
    }

    /** @return the recorded requests whose URI contains the text */
    public List<Recorded> requests(String method, String urlPart) {
        return requests.stream().filter(r -> r.method().equals(method) && matches(r.uri(), urlPart)).toList();
    }

    @Override
    public HttpResponse<String> send(HttpRequest request) throws IOException, InterruptedException {
        Map<String, String> headers = new TreeMap<>();
        request.headers().map()
                .forEach((k, v) -> headers.put(k.toLowerCase(java.util.Locale.ROOT), String.join(", ", v)));
        Recorded recorded = new Recorded(request.method(), request.uri().toString(), headers, bodyOf(request),
                Thread.currentThread().getName());
        requests.add(recorded);
        observers.forEach(o -> o.accept(recorded));
        for (Rule rule : rules) {
            if (rule.method().equals(request.method()) && matches(request.uri().toString(), rule.urlPart())) {
                FakeResponse answer;
                synchronized (rule) {
                    answer = rule.answers().size() > 1 ? rule.answers().poll() : rule.answers().peek();
                }
                if (answer == null) {
                    break;
                }
                IOException failure = answer.failure;
                if (failure != null) {
                    throw failure;
                }
                return answer.toHttpResponse(request);
            }
        }
        throw new IllegalStateException("Unscripted request " + request.method() + " " + request.uri());
    }

    /** A URL part that ends with {@code $} must be the end of the URI. */
    private static boolean matches(String uri, String part) {
        return part.endsWith("$") ? uri.endsWith(part.substring(0, part.length() - 1)) : uri.contains(part);
    }

    private static String bodyOf(HttpRequest request) {
        BodyCollector collector = new BodyCollector();
        request.bodyPublisher().ifPresent(publisher -> publisher.subscribe(collector));
        return collector.text();
    }

    @NonNullByDefault({})
    private static final class BodyCollector implements Flow.Subscriber<java.nio.ByteBuffer> {
        private final StringBuilder out = new StringBuilder();

        String text() {
            return out.toString();
        }

        @Override
        public void onSubscribe(Flow.Subscription subscription) {
            subscription.request(Long.MAX_VALUE);
        }

        @Override
        public void onNext(java.nio.ByteBuffer item) {
            out.append(java.nio.charset.StandardCharsets.UTF_8.decode(item));
        }

        @Override
        public void onError(Throwable throwable) {
        }

        @Override
        public void onComplete() {
        }
    }
}
