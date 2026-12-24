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
package org.openhab.binding.speedtest.internal;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.openhab.binding.speedtest.internal.dto.ResultContainer;

import com.google.gson.Gson;
import com.google.gson.JsonParseException;

/**
 * The {@link SpeedtestOutputParser} interprets the combined stdout/stderr output of an Ookla Speedtest CLI run
 * (<code>speedtest -f json</code>).
 * <p>
 * A successful run prints a single <code>{"type":"result",...}</code> line, possibly preceded by
 * <code>{"type":"log",...}</code> lines. A failed run (rate limit, no reachable server, network problems, ...) prints
 * one or more <code>{"type":"log","level":"error","message":...}</code> lines and/or plain text (e.g.
 * <code>[error] Limit reached:</code>) instead of a result.
 *
 * @author Mark Herwege - Initial contribution
 */
@NonNullByDefault
final class SpeedtestOutputParser {

    static final String TYPE_RESULT = "result";
    static final String TYPE_LOG = "log";
    static final String LEVEL_ERROR = "error";

    static final int MAX_MESSAGE_LENGTH = 300;
    static final int MAX_STATUS_ARGUMENT_LENGTH = 150;

    private static final Pattern LINE_SEPARATOR = Pattern.compile("\\R");
    private static final Pattern HTML_TAG = Pattern.compile("<[^>]*>");
    private static final Pattern WHITESPACE = Pattern.compile("\\s+");
    private static final Pattern LOG_PREFIX = Pattern.compile("^(\\[[^\\]]*\\]\\s*)+");

    private SpeedtestOutputParser() {
        // utility class
    }

    /**
     * Parse the output of a Speedtest run.
     *
     * @param output combined stdout/stderr output of the CLI
     * @param gson Gson instance to use for deserialization
     * @return <code>null</code> if there was no output at all (e.g. the process timed out or could not be started),
     *         the <code>result</code> object if the CLI returned one, otherwise a <code>log</code> object with level
     *         <code>error</code> and a message describing why no result was returned
     */
    static @Nullable ResultContainer parse(String output, Gson gson) {
        String trimmed = output.strip();
        if (trimmed.isEmpty()) {
            return null;
        }

        // Normal case: the output is exactly one JSON object
        if (trimmed.startsWith("{")) {
            ResultContainer container = fromJson(trimmed, gson);
            if (container != null && container.getType() != null) {
                if (!TYPE_LOG.equals(container.getType())) {
                    return container;
                }
                String message = container.getMessage();
                if (LEVEL_ERROR.equalsIgnoreCase(container.getLevel())) {
                    container.setMessage(message != null ? sanitize(message) : null);
                    return container;
                }
                // A single informational log line is not a result, report it as a failure below
            }
        }

        List<String> errors = new ArrayList<>();
        List<String> otherLogs = new ArrayList<>();
        StringBuilder text = new StringBuilder();
        for (String rawLine : LINE_SEPARATOR.split(trimmed)) {
            String line = rawLine.strip();
            if (line.isEmpty()) {
                continue;
            }
            if (line.startsWith("{")) {
                ResultContainer container = fromJson(line, gson);
                if (container != null && container.getType() != null) {
                    if (TYPE_RESULT.equals(container.getType())) {
                        return container;
                    }
                    String message = container.getMessage();
                    if (TYPE_LOG.equals(container.getType()) && message != null && !message.isBlank()) {
                        if (LEVEL_ERROR.equalsIgnoreCase(container.getLevel())) {
                            errors.add(message);
                        } else {
                            otherLogs.add(message);
                        }
                        continue;
                    }
                }
            }
            text.append(line).append(' ');
        }

        List<String> messages = new ArrayList<>(errors);
        if (!text.isEmpty()) {
            messages.add(text.toString());
        }
        if (messages.isEmpty()) {
            messages.addAll(otherLogs);
        }

        ResultContainer failure = new ResultContainer();
        failure.setType(TYPE_LOG);
        failure.setLevel(LEVEL_ERROR);
        failure.setMessage(sanitize(String.join("; ", messages)));
        return failure;
    }

    /**
     * Check whether a CLI message indicates that Ookla's rate limit was hit, e.g. <code>[error] Limit reached:</code>.
     */
    static boolean isRateLimited(String message) {
        String lower = message.toLowerCase(Locale.ROOT);
        return lower.contains("limit reached") || lower.contains("too many requests");
    }

    /**
     * Check whether a CLI message indicates that the server requested with <code>-s</code> is unknown or no longer
     * available: <code>Configuration - No servers defined (NoServersException)</code>. This differs from
     * <code>Server Selection - Failed to find a working test server. (NoServers)</code>, which is a network problem.
     */
    static boolean isUnknownServer(String message) {
        return message.contains("NoServersException");
    }

    /**
     * Make a CLI message fit for a single log line: strip HTML markup (an HTTP error page from Ookla's servers may be
     * included in the output), collapse whitespace and limit the length.
     */
    static String sanitize(String message) {
        String result = HTML_TAG.matcher(message).replaceAll(" ");
        result = WHITESPACE.matcher(result).replaceAll(" ").strip();
        if (result.length() > MAX_MESSAGE_LENGTH) {
            result = result.substring(0, MAX_MESSAGE_LENGTH) + "...";
        }
        return result;
    }

    /**
     * Make a sanitized CLI message usable as an argument of a Thing status description
     * (<code>@text/key ["argument"]</code>). openHAB core removes all <code>[</code>, <code>]</code> and
     * <code>"</code> from the arguments and splits them on <code>,</code>, so these are replaced. The CLI's
     * <code>[timestamp] [level]</code> prefix is removed and the length is limited further.
     */
    static String toStatusArgument(String message) {
        String result = LOG_PREFIX.matcher(message.strip()).replaceFirst("");
        result = result.replace('[', '(').replace(']', ')').replace('"', '\'').replace(',', ';');
        if (result.length() > MAX_STATUS_ARGUMENT_LENGTH) {
            result = result.substring(0, MAX_STATUS_ARGUMENT_LENGTH) + "...";
        }
        return result;
    }

    private static @Nullable ResultContainer fromJson(String json, Gson gson) {
        try {
            return gson.fromJson(json, ResultContainer.class);
        } catch (JsonParseException e) {
            return null;
        }
    }
}
