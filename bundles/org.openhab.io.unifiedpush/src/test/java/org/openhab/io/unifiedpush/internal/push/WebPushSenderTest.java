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
package org.openhab.io.unifiedpush.internal.push;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import java.io.IOException;
import java.net.InetAddress;
import java.net.URI;
import java.net.UnknownHostException;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.interfaces.ECPublicKey;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.openhab.io.unifiedpush.internal.crypto.EcKeys;
import org.openhab.io.unifiedpush.internal.crypto.VapidAuthorization;
import org.openhab.io.unifiedpush.internal.crypto.WebPushEncryptor;
import org.openhab.io.unifiedpush.internal.push.PushMessage.Urgency;
import org.openhab.io.unifiedpush.internal.push.PushResult.Outcome;

/**
 * Tests for {@link WebPushSender}, with a fake transport and a manually driven scheduler.
 *
 * @author Dominik Heidinger - Initial contribution
 */
@NonNullByDefault
class WebPushSenderTest {

    private static final String ENDPOINT = "https://push.example.org/wpush/v2/abc";
    private static final Instant NOW = Instant.parse("2026-12-09T10:00:00Z");
    private static final WebPushSender.Settings SETTINGS = new WebPushSender.Settings("mailto:admin@example.org", false,
            false);

    private final FakeTransport transport = new FakeTransport();
    private final ManualScheduler scheduler = new ManualScheduler();
    private final EndpointPolicy policy = new EndpointPolicy(host -> resolve(host));
    private final Map<String, InetAddress> addresses = new HashMap<>();
    private @NonNullByDefault({}) WebPushSender sender;
    private @NonNullByDefault({}) PushTarget target;

    @BeforeEach
    void setUp() throws GeneralSecurityException, IOException {
        addresses.put("push.example.org", InetAddress.getByName("93.184.215.14"));
        VapidAuthorization vapid = new VapidAuthorization(EcKeys.generateKeyPair());
        sender = new WebPushSender(transport, new WebPushEncryptor(), vapid, policy, scheduler.mock,
                Clock.fixed(NOW, ZoneOffset.UTC), SETTINGS);
        byte[] uaPublic = EcKeys.encodePublicKey((ECPublicKey) EcKeys.generateKeyPair().getPublic());
        target = new PushTarget(ENDPOINT, EcKeys.base64Url(uaPublic), EcKeys.base64Url(new byte[16]));
    }

    @Test
    void deliveredMessageHasWebPushHeaders() {
        transport.respond(201);

        PushResult result = sendAndRun(message(null));

        assertEquals(Outcome.DELIVERED, result.outcome());
        assertEquals(201, result.status());
        Request request = transport.requests.get(0);
        assertEquals(URI.create(ENDPOINT), request.endpoint());
        assertTrue(request.headers().get("Authorization").startsWith("vapid t="));
        assertEquals("aes128gcm", request.headers().get("Content-Encoding"));
        assertEquals("86400", request.headers().get("TTL"));
        assertEquals("normal", request.headers().get("Urgency"));
        assertFalse(request.headers().containsKey("Topic"));
        // header (86 bytes) + ciphertext of payload, delimiter and tag
        assertEquals(86 + "hello".length() + 1 + 16, request.body().length);
    }

    @Test
    void topicAndUrgencyAreSent() {
        transport.respond(201);

        sendAndRun(new PushMessage("hello".getBytes(StandardCharsets.UTF_8), 60, Urgency.HIGH, "garage-door"));

        assertEquals("garage-door", transport.requests.get(0).headers().get("Topic"));
        assertEquals("high", transport.requests.get(0).headers().get("Urgency"));
        assertEquals("60", transport.requests.get(0).headers().get("TTL"));
    }

    @ParameterizedTest
    @ValueSource(ints = { 404, 410 })
    void goneSubscriptionIsReported(int status) {
        transport.respond(status);

        PushResult result = sendAndRun(message(null));

        assertEquals(Outcome.SUBSCRIPTION_GONE, result.outcome());
        assertEquals(1, transport.requests.size());
    }

    @Test
    void tooLargePayloadIsReported() {
        transport.respond(413);

        assertEquals(Outcome.PAYLOAD_TOO_LARGE, sendAndRun(message(null)).outcome());
    }

    @ParameterizedTest
    @ValueSource(ints = { 400, 401, 403 })
    void clientErrorsFailWithoutRetry(int status) {
        transport.respond(status);

        PushResult result = sendAndRun(message(null));

        assertEquals(Outcome.FAILED, result.outcome());
        assertEquals(status, result.status());
        assertEquals(1, transport.requests.size());
    }

    @Test
    void serverErrorIsRetriedWithBackoff() {
        transport.respond(503);
        transport.respond(201);

        PushResult result = sendAndRun(message(null));

        assertEquals(Outcome.DELIVERED, result.outcome());
        assertEquals(2, transport.requests.size());
        assertEquals(List.of(Duration.ZERO, WebPushSender.INITIAL_RETRY_DELAY), scheduler.delays);
    }

    @Test
    void retriesAreBounded() {
        transport.respond(429);
        transport.respond(500);
        transport.respond(502);

        PushResult result = sendAndRun(message(null));

        assertEquals(Outcome.FAILED, result.outcome());
        assertEquals(502, result.status());
        assertEquals(WebPushSender.MAX_ATTEMPTS, transport.requests.size());
        assertEquals(List.of(Duration.ZERO, Duration.ofSeconds(2), Duration.ofSeconds(8)), scheduler.delays);
    }

    @Test
    void retryAfterIsHonoured() {
        transport.respond(429, "30");
        transport.respond(201);

        assertEquals(Outcome.DELIVERED, sendAndRun(message(null)).outcome());
        assertEquals(Duration.ofSeconds(30), scheduler.delays.get(1));
    }

    @Test
    void tooLongRetryAfterFailsImmediately() {
        transport.respond(503, "600");

        PushResult result = sendAndRun(message(null));

        assertEquals(Outcome.FAILED, result.outcome());
        assertEquals(1, transport.requests.size());
    }

    @Test
    void networkErrorIsRetried() {
        transport.fail(new IOException("connection reset"));
        transport.respond(201);

        assertEquals(Outcome.DELIVERED, sendAndRun(message(null)).outcome());
        assertEquals(2, transport.requests.size());
    }

    @Test
    void retryAfterAsHttpDate() {
        assertEquals(Duration.ofSeconds(90), sender.parseRetryAfter("Wed, 09 Dec 2026 10:01:30 GMT"));
        assertEquals(Duration.ZERO, sender.parseRetryAfter("Wed, 09 Dec 2026 09:00:00 GMT"));
        assertEquals(Duration.ofSeconds(120), sender.parseRetryAfter(" 120 "));
        assertNull(sender.parseRetryAfter("soon"));
        assertNull(sender.parseRetryAfter(null));
    }

    @Test
    void privateEndpointIsRejectedUnlessAllowed() throws IOException {
        addresses.put("push.example.org", InetAddress.getByName("192.168.1.10"));

        PushResult result = sendAndRun(message(null));
        assertEquals(Outcome.REJECTED, result.outcome());
        assertTrue(transport.requests.isEmpty());

        sender.updateSettings(new WebPushSender.Settings("mailto:admin@example.org", false, true));
        transport.respond(201);
        assertEquals(Outcome.DELIVERED, sendAndRun(message(null)).outcome());
    }

    @Test
    void httpEndpointIsRejectedUnlessAllowed() {
        target = new PushTarget("http://push.example.org/up", target.p256dh(), target.auth());

        assertEquals(Outcome.REJECTED, sendAndRun(message(null)).outcome());

        sender.updateSettings(new WebPushSender.Settings("mailto:admin@example.org", true, false));
        transport.respond(201);
        assertEquals(Outcome.DELIVERED, sendAndRun(message(null)).outcome());
    }

    @Test
    void unknownHostFailsAfterRetries() {
        target = new PushTarget("https://unknown.example.org/up", target.p256dh(), target.auth());

        PushResult result = sendAndRun(message(null));

        assertEquals(Outcome.FAILED, result.outcome());
        assertEquals("unknown host", result.detail());
        assertTrue(transport.requests.isEmpty());
        assertEquals(List.of(Duration.ZERO, Duration.ofSeconds(2), Duration.ofSeconds(8)), scheduler.delays);
    }

    @Test
    void temporaryDnsFailureIsRetried() throws IOException {
        addresses.remove("push.example.org");
        CompletableFuture<PushResult> future = sender.send(target, message(null));
        assertTrue(scheduler.runNext());
        assertFalse(future.isDone());

        addresses.put("push.example.org", InetAddress.getByName("93.184.215.14"));
        transport.respond(201);
        assertTrue(scheduler.runNext());

        assertEquals(Outcome.DELIVERED, future.join().outcome());
        assertEquals(1, transport.requests.size());
    }

    @Test
    void invalidSubscriptionKeysAreRejected() {
        target = new PushTarget(ENDPOINT, "AAAA", target.auth());

        PushResult result = sendAndRun(message(null));

        assertEquals(Outcome.REJECTED, result.outcome());
        assertFalse(result.detail().contains(ENDPOINT));
        assertTrue(transport.requests.isEmpty());
    }

    @Test
    void disposeCompletesPendingRetries() {
        transport.respond(503);
        CompletableFuture<PushResult> future = sender.send(target, message(null));
        scheduler.runNext();
        assertFalse(future.isDone(), "retry is scheduled");

        sender.dispose();

        assertEquals("sender stopped", future.join().detail());
        assertEquals(1, transport.requests.size());
    }

    @Test
    void invalidTopicIsRejected() {
        byte[] payload = new byte[1];
        assertThrows(IllegalArgumentException.class, () -> new PushMessage(payload, 60, Urgency.NORMAL, "a b"));
        assertThrows(IllegalArgumentException.class,
                () -> new PushMessage(payload, 60, Urgency.NORMAL, "x".repeat(33)));
    }

    private PushResult sendAndRun(PushMessage message) {
        CompletableFuture<PushResult> future = sender.send(target, message);
        boolean ran = true;
        while (!future.isDone() && ran) {
            ran = scheduler.runNext();
        }
        assertTrue(future.isDone(), "sending must complete");
        return future.join();
    }

    private static PushMessage message(@Nullable String topic) {
        return new PushMessage("hello".getBytes(StandardCharsets.UTF_8), 86400, Urgency.NORMAL, topic);
    }

    private InetAddress[] resolve(String host) throws UnknownHostException {
        InetAddress address = addresses.get(host);
        if (address == null) {
            throw new UnknownHostException(host);
        }
        return new InetAddress[] { address };
    }

    private record Request(URI endpoint, Map<String, String> headers, byte[] body) {
    }

    /**
     * Answers requests with queued responses, completing synchronously.
     */
    private static class FakeTransport implements PushTransport {
        final List<Request> requests = new ArrayList<>();
        private final Deque<CompletableFuture<Response>> responses = new ArrayDeque<>();

        void respond(int status) {
            respond(status, null);
        }

        void respond(int status, @Nullable String retryAfter) {
            responses.add(CompletableFuture.completedFuture(new Response(status, retryAfter)));
        }

        void fail(Throwable error) {
            responses.add(CompletableFuture.failedFuture(error));
        }

        @Override
        public CompletableFuture<Response> post(URI endpoint, Map<String, String> headers, byte[] body) {
            requests.add(new Request(endpoint, Map.copyOf(headers), body));
            CompletableFuture<Response> response = responses.poll();
            return response != null ? response : CompletableFuture.failedFuture(new IOException("no response"));
        }
    }

    /**
     * A {@link ScheduledExecutorService} mock that records delays and runs tasks only when the test asks.
     */
    private static class ManualScheduler {
        final ScheduledExecutorService mock = mock(ScheduledExecutorService.class);
        final List<Duration> delays = new ArrayList<>();
        private final Deque<Task> tasks = new ArrayDeque<>();

        private record Task(Runnable runnable, ScheduledFuture<?> future) {
        }

        ManualScheduler() {
            when(mock.schedule(any(Runnable.class), anyLong(), any(TimeUnit.class))).thenAnswer(invocation -> {
                Runnable runnable = invocation.getArgument(0);
                long delay = invocation.getArgument(1);
                TimeUnit unit = invocation.getArgument(2);
                delays.add(Duration.ofMillis(unit.toMillis(delay)));
                ScheduledFuture<?> future = mock(ScheduledFuture.class);
                Task task = new Task(runnable, future);
                when(future.cancel(anyBoolean())).thenAnswer(cancel -> tasks.remove(task));
                tasks.add(task);
                return future;
            });
        }

        boolean runNext() {
            Task task = tasks.poll();
            if (task == null) {
                return false;
            }
            task.runnable().run();
            return true;
        }
    }
}
