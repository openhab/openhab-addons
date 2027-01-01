/*
 * Copyright (c) 2010-2027 Contributors to the openHAB project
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
package org.openhab.binding.amazonechocontrol.internal.push;

import static org.eclipse.jetty.http.HttpHeader.CONTENT_TYPE;

import java.io.ByteArrayOutputStream;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Objects;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.eclipse.jetty.http.HttpFields;
import org.eclipse.jetty.http.HttpStatus;
import org.eclipse.jetty.http.MetaData;
import org.eclipse.jetty.http2.api.Session;
import org.eclipse.jetty.http2.api.Stream;
import org.eclipse.jetty.http2.frames.HeadersFrame;
import org.eclipse.jetty.http2.frames.PingFrame;
import org.eclipse.jetty.util.Callback;
import org.eclipse.jetty.util.QuotedStringTokenizer;
import org.openhab.binding.amazonechocontrol.internal.dto.push.PushMessageTO;
import org.openhab.binding.amazonechocontrol.internal.util.HttpUtil;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.google.gson.Gson;

/**
 * The {@link PushStreamAdapter} handles the HTTP/2 push stream
 *
 * @author Jan N. Klug - Initial contribution
 * @author Martin Littkovsky - Buffer stream data until a message is complete
 */
@NonNullByDefault
public class PushStreamAdapter implements Stream.Listener {
    // real messages are a few KiB, the limit is only reached if the boundary never arrives
    static final int MAX_BUFFER_SIZE = 512 * 1024;

    private final Logger logger = LoggerFactory.getLogger(PushStreamAdapter.class);
    private final Gson gson;
    private final Session session;
    private final Listener listener;
    // all mutable state is confined to the stream's serialized listener invocations
    private final ByteArrayOutputStream buffer = new ByteArrayOutputStream();

    private String boundary = "";
    private byte[] boundaryBytes = new byte[0];
    private boolean failureLogged = false;

    public PushStreamAdapter(Gson gson, Session session, Listener listener) {
        this.gson = gson;
        this.session = session;
        this.listener = listener;
    }

    @Override
    public void onHeaders(@NonNullByDefault({}) Stream stream, @NonNullByDefault({}) HeadersFrame frame) {
        if (logger.isTraceEnabled()) {
            logger.trace("Received headers: {}", HttpUtil.logToString(frame.getMetaData().getHttpFields()));
        }
        if (frame.getMetaData() instanceof MetaData.Response response
                && response.getStatus() >= HttpStatus.MULTIPLE_CHOICES_300) {
            listener.onStreamEnded(session.hashCode(), "refused with status " + response.getStatus());
            return;
        }
        try {
            processHeaders(frame);
        } finally {
            // overriding onHeaders() skips the default initial demand, without it no DATA frame is delivered
            demandUnlessEnded(stream, frame.isEndStream());
        }
    }

    @Override
    public void onClosed(@NonNullByDefault({}) Stream stream) {
        listener.onStreamEnded(session.hashCode(), "stream closed");
    }

    private void demandUnlessEnded(Stream stream, boolean ended) {
        if (ended) {
            listener.onStreamEnded(session.hashCode(), "stream ended");
        } else {
            stream.demand();
        }
    }

    private void processHeaders(HeadersFrame frame) {
        HttpFields headers = frame.getMetaData().getHttpFields();
        String contentType = headers.get(CONTENT_TYPE);
        if (contentType == null || contentType.isBlank()) {
            logger.warn("Headers of HTTP/2 stream don't contain content-type");
            return;
        }
        String boundaryParameter = boundaryParameterOf(contentType);
        if (boundaryParameter.isEmpty()) {
            logger.warn("Content-type of HTTP/2 stream doesn't contain a boundary: {}", contentType);
            return;
        }
        boundary = boundaryParameter;
        boundaryBytes = boundary.getBytes(StandardCharsets.UTF_8);
    }

    /** RFC 2046 permits (and sometimes requires) a quoted boundary parameter, so the quotes are not part of it. */
    static String boundaryParameterOf(String contentType) {
        for (String parameter : contentType.split(";")) {
            String trimmed = parameter.trim();
            if (trimmed.regionMatches(true, 0, "boundary=", 0, 9)) {
                return QuotedStringTokenizer.CSV.unquote(trimmed.substring(9).trim());
            }
        }
        return "";
    }

    @Override
    public void onDataAvailable(@NonNullByDefault({}) Stream stream) {
        Stream.Data data = stream.readData();
        if (data == null) {
            stream.demand();
            return;
        }
        try {
            ByteBuffer dataBuffer = data.frame().getByteBuffer();
            byte[] contentBuffer = new byte[dataBuffer.remaining()];
            dataBuffer.get(contentBuffer);
            if (logger.isTraceEnabled()) {
                logger.trace("Received raw data {}", new String(contentBuffer, StandardCharsets.UTF_8));
            }
            if (boundary.isBlank()) {
                logger.debug("Discarding data because boundary is not set");
                return;
            }
            // a message can be split over several DATA frames and a frame can contain several messages,
            // so bytes are collected until the trailing boundary marker completes a part
            int bytesCarriedOver = buffer.size();
            buffer.write(contentBuffer, 0, contentBuffer.length);
            processBuffer(bytesCarriedOver);
        } catch (RuntimeException e) {
            logger.warn("Exception while processing message", e);
        } finally {
            // releasing the data and demanding the next replenishes the HTTP/2 flow control window,
            // without that the server can't send further data on this long-lived stream
            data.release();
            demandUnlessEnded(stream, data.frame().isEndStream());
        }
    }

    /** A completed part spanned frames when it used bytes an earlier frame had left in the buffer. */
    static boolean spannedFrames(boolean firstCompletedPart, int bytesCarriedOver) {
        return firstCompletedPart && bytesCarriedOver > 0;
    }

    private void processBuffer(int bytesCarriedOver) {
        byte[] data = buffer.toByteArray();
        int consumed = 0;
        boolean firstCompletedPart = true;
        int[] delimiterLine;
        while ((delimiterLine = nextDelimiterLine(data, consumed)) != null) {
            String part = new String(data, consumed, delimiterLine[0] - consumed, StandardCharsets.UTF_8);
            // the part counts as consumed even if it fails, a bad message must not wedge the stream
            consumed = delimiterLine[1];
            if (spannedFrames(firstCompletedPart, bytesCarriedOver)) {
                logger.debug("Completed a message of {} characters that arrived split over several frames",
                        part.length());
            }
            firstCompletedPart = false;
            try {
                handlePart(part);
            } catch (RuntimeException e) {
                // the content was already logged at TRACE when the frame arrived
                logFailure("Failed to process a message part of {} characters: {}", part.length(), e.toString());
                logger.debug("Processing failure", e);
            }
        }
        if (consumed > 0) {
            buffer.reset();
            buffer.write(data, consumed, data.length - consumed);
        }
        if (buffer.size() > MAX_BUFFER_SIZE) {
            logger.warn("Discarding {} bytes of buffered data that don't contain a message boundary", buffer.size());
            buffer.reset();
        }
    }

    private void handlePart(String part) {
        List<String> content = part.lines().filter(line -> !line.isBlank()).toList();
        if (content.isEmpty()) {
            // a bare boundary is a keep-alive that requires a PING response
            logger.debug("Sending ping");
            session.ping(new PingFrame(false), Callback.NOOP);
            return;
        }
        if (content.get(0).equals("Content-Type: application/json")) {
            String json = String.join("", content.subList(1, content.size()));
            PushMessageTO parsedMessage = Objects.requireNonNullElse(gson.fromJson(json, PushMessageTO.class),
                    new PushMessageTO());
            parsedMessage.directive.payload.renderingUpdates.forEach(listener::onPushMessageReceived);
            failureLogged = false;
        } else {
            logFailure("Don't know how to handle a message part of {} characters", part.length());
        }
    }

    /** The first failure of a streak is a WARN, repetitions only DEBUG: a format change must not flood the log. */
    private void logFailure(String message, Object... arguments) {
        if (failureLogged) {
            logger.debug(message, arguments);
        } else {
            logger.warn(message, arguments);
            failureLogged = true;
        }
    }

    /**
     * Finds the next complete delimiter line (optional dashes plus the boundary, alone on a line - anywhere
     * else the value is payload, RFC 2046) as line start and end, or null while the line is still incomplete.
     */
    private int @Nullable [] nextDelimiterLine(byte[] data, int fromIndex) {
        int position = fromIndex;
        while ((position = indexOf(data, boundaryBytes, position)) != -1) {
            int lineStart = position;
            while (lineStart > fromIndex && data[lineStart - 1] == '-') {
                lineStart--;
            }
            boolean atLineStart = lineStart == 0 || data[lineStart - 1] == '\n';
            int afterBoundary = position + boundaryBytes.length;
            if (atLineStart && afterBoundary >= data.length) {
                return null;
            }
            if (atLineStart && data[afterBoundary] == '\n') {
                return new int[] { lineStart, afterBoundary + 1 };
            }
            if (atLineStart && data[afterBoundary] == '\r') {
                if (afterBoundary + 1 >= data.length) {
                    return null;
                }
                if (data[afterBoundary + 1] == '\n') {
                    return new int[] { lineStart, afterBoundary + 2 };
                }
            }
            position = position + 1;
        }
        return null;
    }

    int bufferedByteCount() {
        return buffer.size();
    }

    private static int indexOf(byte[] data, byte[] pattern, int fromIndex) {
        for (int i = fromIndex; i <= data.length - pattern.length; i++) {
            int j = 0;
            while (j < pattern.length && data[i + j] == pattern[j]) {
                j++;
            }
            if (j == pattern.length) {
                return i;
            }
        }
        return -1;
    }

    public interface Listener {
        void onPushMessageReceived(PushMessageTO.RenderingUpdateTO renderingUpdate);

        void onStreamEnded(int sessionHashCode, String reason);
    }
}
