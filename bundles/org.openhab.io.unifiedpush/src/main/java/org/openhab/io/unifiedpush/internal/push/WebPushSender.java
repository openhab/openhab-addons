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

import java.net.URI;
import java.net.URISyntaxException;
import java.net.UnknownHostException;
import java.security.GeneralSecurityException;
import java.time.Clock;
import java.time.Duration;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.openhab.io.unifiedpush.internal.crypto.EcKeys;
import org.openhab.io.unifiedpush.internal.crypto.VapidAuthorization;
import org.openhab.io.unifiedpush.internal.crypto.WebPushEncryptor;
import org.openhab.io.unifiedpush.internal.push.EndpointPolicy.EndpointNotAllowedException;
import org.openhab.io.unifiedpush.internal.push.PushResult.Outcome;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Sends encrypted WebPush messages (RFC 8030) to push services and interprets their answers:
 * <ul>
 * <li>2xx: delivered</li>
 * <li>404/410: the subscription is gone</li>
 * <li>413: the payload is too large</li>
 * <li>429/5xx and network errors: retried with backoff, honouring {@code Retry-After}, at most
 * {@value #MAX_ATTEMPTS} attempts</li>
 * <li>anything else: failed</li>
 * </ul>
 * Sending never blocks the caller; waiting between retries is scheduled, not slept.
 *
 * @author Dominik Heidinger - Initial contribution
 */
@NonNullByDefault
public class WebPushSender {

    static final int MAX_ATTEMPTS = 3;
    static final Duration INITIAL_RETRY_DELAY = Duration.ofSeconds(2);
    /** A push service asking to wait longer than this is treated as failure instead of keeping the message. */
    static final Duration MAX_RETRY_DELAY = Duration.ofMinutes(5);

    /**
     * Settings taken from the add-on configuration.
     *
     * @param vapidSubject the VAPID {@code sub} claim
     * @param allowHttp whether endpoints without TLS are allowed
     * @param allowPrivate whether endpoints in local networks are allowed
     */
    public record Settings(String vapidSubject, boolean allowHttp, boolean allowPrivate) {
    }

    private final Logger logger = LoggerFactory.getLogger(WebPushSender.class);

    private final PushTransport transport;
    private final WebPushEncryptor encryptor;
    private final VapidAuthorization vapidAuthorization;
    private final EndpointPolicy endpointPolicy;
    private final ScheduledExecutorService scheduler;
    private final Clock clock;
    /** Scheduled tasks with the result they work on, so {@link #dispose()} can complete them. */
    private final Map<ScheduledFuture<?>, CompletableFuture<PushResult>> pendingTasks = new ConcurrentHashMap<>();

    private volatile Settings settings;
    private volatile boolean disposed;

    public WebPushSender(PushTransport transport, VapidAuthorization vapidAuthorization,
            ScheduledExecutorService scheduler, Settings settings) {
        this(transport, new WebPushEncryptor(), vapidAuthorization, new EndpointPolicy(), scheduler, Clock.systemUTC(),
                settings);
    }

    WebPushSender(PushTransport transport, WebPushEncryptor encryptor, VapidAuthorization vapidAuthorization,
            EndpointPolicy endpointPolicy, ScheduledExecutorService scheduler, Clock clock, Settings settings) {
        this.transport = transport;
        this.encryptor = encryptor;
        this.vapidAuthorization = vapidAuthorization;
        this.endpointPolicy = endpointPolicy;
        this.scheduler = scheduler;
        this.clock = clock;
        this.settings = settings;
    }

    public void updateSettings(Settings settings) {
        this.settings = settings;
    }

    /**
     * Sends a message to a device.
     *
     * @return the final result; never completes exceptionally
     */
    public CompletableFuture<PushResult> send(PushTarget target, PushMessage message) {
        CompletableFuture<PushResult> result = new CompletableFuture<>();
        // encryption and the endpoint check (DNS) run on the scheduler, not on the caller's thread
        schedule(() -> prepare(target, message, result), Duration.ZERO, result);
        return result;
    }

    /**
     * Stops sending: pending retries are cancelled and their results complete as failed.
     */
    public void dispose() {
        disposed = true;
        pendingTasks.forEach((task, result) -> {
            if (task.cancel(false)) {
                result.complete(stopped());
            }
        });
    }

    private void prepare(PushTarget target, PushMessage message, CompletableFuture<PushResult> result) {
        URI endpoint;
        byte[] body;
        try {
            endpoint = new URI(target.endpoint());
            body = encryptor.encrypt(message.payload(), EcKeys.fromBase64Url(target.p256dh()),
                    EcKeys.fromBase64Url(target.auth()));
        } catch (URISyntaxException e) {
            result.complete(new PushResult(Outcome.REJECTED, PushResult.NO_STATUS, "invalid endpoint URL"));
            return;
        } catch (IllegalArgumentException | GeneralSecurityException e) {
            // malformed keys or payload; message texts of these exceptions contain no secrets
            result.complete(new PushResult(Outcome.REJECTED, PushResult.NO_STATUS,
                    "cannot encrypt message: " + e.getMessage()));
            return;
        }
        attempt(endpoint, body, message, 1, result);
    }

    private void attempt(URI endpoint, byte[] body, PushMessage message, int attempt,
            CompletableFuture<PushResult> result) {
        if (disposed) {
            result.complete(stopped());
            return;
        }
        // checked on every attempt: the host is resolved again, so a temporary DNS failure is retried
        Settings currentSettings = settings;
        try {
            endpointPolicy.check(endpoint, currentSettings.allowHttp(), currentSettings.allowPrivate());
        } catch (EndpointNotAllowedException e) {
            result.complete(new PushResult(Outcome.REJECTED, PushResult.NO_STATUS,
                    Objects.requireNonNullElse(e.getMessage(), "endpoint not allowed")));
            return;
        } catch (UnknownHostException e) {
            retryOrFail(endpoint, body, message, attempt, result, PushResult.NO_STATUS, "unknown host", null);
            return;
        }
        Map<String, String> headers;
        try {
            headers = headers(endpoint, message);
        } catch (GeneralSecurityException e) {
            result.complete(new PushResult(Outcome.FAILED, PushResult.NO_STATUS, "cannot sign VAPID token"));
            return;
        }
        logger.debug("Sending push message to {} (attempt {})", endpoint.getHost(), attempt);
        try {
            transport.post(endpoint, headers, body).whenComplete(
                    (response, error) -> handleResponse(endpoint, body, message, attempt, result, response, error));
        } catch (RuntimeException e) {
            // e.g. the HTTP client is stopped
            handleResponse(endpoint, body, message, attempt, result, null, e);
        }
    }

    private Map<String, String> headers(URI endpoint, PushMessage message) throws GeneralSecurityException {
        Map<String, String> headers = new LinkedHashMap<>();
        headers.put("Authorization", vapidAuthorization.getAuthorizationHeader(endpoint, settings.vapidSubject()));
        headers.put("Content-Encoding", WebPushEncryptor.CONTENT_ENCODING);
        headers.put("TTL", Integer.toString(message.ttl()));
        headers.put("Urgency", message.urgency().headerValue());
        String topic = message.topic();
        if (topic != null) {
            headers.put("Topic", topic);
        }
        return headers;
    }

    private void handleResponse(URI endpoint, byte[] body, PushMessage message, int attempt,
            CompletableFuture<PushResult> result, PushTransport.@Nullable Response response,
            @Nullable Throwable error) {
        if (response == null) {
            String detail = "network error: " + (error != null ? error.getClass().getSimpleName() : "no response");
            retryOrFail(endpoint, body, message, attempt, result, PushResult.NO_STATUS, detail, null);
            return;
        }
        int status = response.status();
        if (status >= 200 && status < 300) {
            result.complete(new PushResult(Outcome.DELIVERED, status, "delivered"));
        } else if (status == 404 || status == 410) {
            result.complete(new PushResult(Outcome.SUBSCRIPTION_GONE, status, "subscription gone"));
        } else if (status == 413) {
            result.complete(new PushResult(Outcome.PAYLOAD_TOO_LARGE, status, "payload too large"));
        } else if (status == 429 || status >= 500) {
            retryOrFail(endpoint, body, message, attempt, result, status, "push service answered " + status,
                    response.retryAfter());
        } else {
            result.complete(new PushResult(Outcome.FAILED, status, "push service answered " + status));
        }
    }

    private void retryOrFail(URI endpoint, byte[] body, PushMessage message, int attempt,
            CompletableFuture<PushResult> result, int status, String detail, @Nullable String retryAfter) {
        if (attempt >= MAX_ATTEMPTS) {
            result.complete(new PushResult(Outcome.FAILED, status, detail));
            return;
        }
        Duration requested = parseRetryAfter(retryAfter);
        Duration delay = requested != null ? requested : INITIAL_RETRY_DELAY.multipliedBy(1L << (2 * (attempt - 1)));
        if (delay.compareTo(MAX_RETRY_DELAY) > 0) {
            result.complete(new PushResult(Outcome.FAILED, status, detail + ", retry delay too long"));
            return;
        }
        logger.debug("Push to {} failed ({}), retrying in {} s", endpoint.getHost(), detail, delay.toSeconds());
        schedule(() -> attempt(endpoint, body, message, attempt + 1, result), delay, result);
    }

    /**
     * Parses a {@code Retry-After} header (RFC 9110 section 10.2.3): delay in seconds or an HTTP date.
     *
     * @return the delay, or {@code null} if the header is absent or malformed
     */
    @Nullable
    Duration parseRetryAfter(@Nullable String retryAfter) {
        if (retryAfter == null || retryAfter.isBlank()) {
            return null;
        }
        String value = retryAfter.trim();
        try {
            if (value.chars().allMatch(Character::isDigit)) {
                return Duration.ofSeconds(Long.parseLong(value));
            }
            Duration delay = Duration.between(clock.instant(),
                    ZonedDateTime.parse(value, DateTimeFormatter.RFC_1123_DATE_TIME).toInstant());
            return delay.isNegative() ? Duration.ZERO : delay;
        } catch (NumberFormatException | DateTimeParseException e) {
            return null;
        }
    }

    private void schedule(Runnable task, Duration delay, CompletableFuture<PushResult> result) {
        if (disposed) {
            result.complete(stopped());
            return;
        }
        ScheduledFuture<?> future;
        try {
            future = scheduler.schedule(() -> {
                try {
                    task.run();
                } catch (RuntimeException e) {
                    logger.warn("Unexpected error while sending a push message", e);
                    result.complete(new PushResult(Outcome.FAILED, PushResult.NO_STATUS, "internal error"));
                }
            }, delay.toMillis(), TimeUnit.MILLISECONDS);
        } catch (RejectedExecutionException e) {
            result.complete(stopped());
            return;
        }
        pendingTasks.put(future, result);
        result.whenComplete((r, e) -> pendingTasks.remove(future));
        // dispose() may have run between the check above and registering the task
        if (disposed && future.cancel(false)) {
            result.complete(stopped());
        }
    }

    private static PushResult stopped() {
        return new PushResult(Outcome.FAILED, PushResult.NO_STATUS, "sender stopped");
    }
}
