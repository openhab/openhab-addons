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
package org.openhab.binding.mail.internal;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.UnsupportedEncodingException;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import javax.mail.Address;
import javax.mail.BodyPart;
import javax.mail.Message;
import javax.mail.MessagingException;
import javax.mail.Multipart;
import javax.mail.Part;
import javax.mail.internet.MimeMessage;
import javax.mail.internet.MimeMultipart;
import javax.mail.internet.MimeUtility;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.sun.mail.imap.IMAPInputStream;

/**
 * The {@link MailMessageParser} extracts headers and body content from JavaMail {@link Message} instances.
 *
 * @author Pauli Anttila - Initial contribution
 */
@NonNullByDefault
public class MailMessageParser {
    private static final Gson GSON = new GsonBuilder().disableHtmlEscaping().create();
    private static final DateTimeFormatter ISO_FORMATTER = DateTimeFormatter.ISO_OFFSET_DATE_TIME;

    private final Logger logger = LoggerFactory.getLogger(MailMessageParser.class);
    private final ZoneId timeZone;

    public MailMessageParser(ZoneId timeZone) {
        this.timeZone = timeZone;
    }

    /**
     * Extract decoded subject string (never {@code null}).
     */
    public String getSubject(Message message) throws MessagingException {
        String subject = message.getSubject();
        if (subject == null) {
            return "";
        }
        return decodeHeaderText(subject);
    }

    /**
     * Extract comma-separated decoded sender string (never {@code null}).
     */
    public String getSender(Message message) throws MessagingException {
        Address[] senders = message.getFrom();
        if (senders == null || senders.length == 0) {
            return "";
        }
        return Stream.of(senders).map(address -> decodeHeaderText(address.toString())).collect(Collectors.joining(","));
    }

    /**
     * Format the email content according to the requested {@link MailContentFormat}.
     *
     * @return formatted content string, or {@code null} if the content could not be converted
     */
    public @Nullable String formatContent(Message message, MailContentFormat format)
            throws MessagingException, IOException {
        return switch (format) {
            case RAW -> extractRawContent(message);
            case PLAIN_TEXT -> extractTextContent(message, false);
            case HTML -> extractTextContent(message, true);
            case JSON -> buildJsonPayload(message);
        };
    }

    private @Nullable String extractRawContent(Message message) throws MessagingException, IOException {
        Object rawContent = message.getContent();
        if (rawContent instanceof String str) {
            logger.trace("Detected plain text message");
            return str;
        } else if (rawContent instanceof MimeMessage mimeMessage) {
            logger.trace("Detected MIME message");
            try (ByteArrayOutputStream os = new ByteArrayOutputStream()) {
                mimeMessage.writeTo(os);
                return os.toString(StandardCharsets.UTF_8);
            }
        } else if (rawContent instanceof MimeMultipart mimeMultipart) {
            logger.trace("Detected MIME multipart message");
            try (ByteArrayOutputStream os = new ByteArrayOutputStream()) {
                mimeMultipart.writeTo(os);
                return os.toString(StandardCharsets.UTF_8);
            }
        } else if (rawContent instanceof IMAPInputStream imapInputStream) {
            logger.trace("Detected IMAPInputStream message");
            try (IMAPInputStream stream = imapInputStream) {
                return new String(stream.readAllBytes(), StandardCharsets.UTF_8);
            }
        } else if (rawContent != null) {
            logger.warn("Failed to convert mail content from '{}' with subject '{}' to String: {}", getSender(message),
                    getSubject(message), rawContent.getClass());
            return null;
        }
        return "";
    }

    private String extractTextContent(Message message, boolean preferHtml) throws MessagingException, IOException {
        ExtractedBodies bodies = new ExtractedBodies();
        collectTextBodies(message, bodies);
        String html = bodies.html;
        String plain = bodies.plain;
        if (preferHtml) {
            if (html != null) {
                return html;
            }
            return plain != null ? plain : "";
        } else {
            if (plain != null) {
                return plain;
            }
            return html != null ? html : "";
        }
    }

    private void collectTextBodies(Part part, ExtractedBodies bodies) throws MessagingException, IOException {
        if (Part.ATTACHMENT.equalsIgnoreCase(part.getDisposition())) {
            return;
        }

        if (part.isMimeType("text/plain")) {
            String text = readPartAsString(part);
            if (text != null) {
                bodies.plain = bodies.plain == null ? text : bodies.plain + "\n" + text;
            }
        } else if (part.isMimeType("text/html")) {
            String html = readPartAsString(part);
            if (html != null) {
                bodies.html = bodies.html == null ? html : bodies.html + "\n" + html;
            }
        } else if (part.isMimeType("multipart/*")) {
            Object content = part.getContent();
            if (content instanceof Multipart multipart) {
                int count = multipart.getCount();
                for (int i = 0; i < count; i++) {
                    BodyPart bodyPart = multipart.getBodyPart(i);
                    collectTextBodies(bodyPart, bodies);
                }
            }
        } else if (part.isMimeType("message/rfc822")) {
            Object content = part.getContent();
            if (content instanceof Part nestedPart) {
                collectTextBodies(nestedPart, bodies);
            }
        }
    }

    private @Nullable String readPartAsString(Part part) throws MessagingException, IOException {
        Object content = part.getContent();
        if (content instanceof String str) {
            return str;
        } else if (content instanceof InputStream is) {
            try (InputStream stream = is) {
                return new String(stream.readAllBytes(), StandardCharsets.UTF_8);
            }
        }
        return content != null ? content.toString() : null;
    }

    private String buildJsonPayload(Message message) throws MessagingException, IOException {
        String from = getSender(message);
        String subject = getSubject(message);
        String date = formatEmailDate(message);
        String received = ISO_FORMATTER.format(Instant.now().truncatedTo(ChronoUnit.SECONDS).atZone(timeZone));
        ExtractedBodies bodies = new ExtractedBodies();
        collectTextBodies(message, bodies);
        String plain = bodies.plain;
        String html = bodies.html;

        Map<String, String> payload = new LinkedHashMap<>();
        payload.put("from", from);
        payload.put("subject", subject);
        payload.put("date", date);
        payload.put("received", received);
        payload.put("text", plain != null ? plain : "");
        payload.put("html", html != null ? html : "");
        return GSON.toJson(payload);
    }

    private String formatEmailDate(Message message) throws MessagingException {
        Date date = message.getSentDate();
        if (date == null) {
            date = message.getReceivedDate();
        }
        if (date == null) {
            return "";
        }
        return ISO_FORMATTER.format(date.toInstant().truncatedTo(ChronoUnit.SECONDS).atZone(timeZone));
    }

    private String decodeHeaderText(String text) {
        try {
            return MimeUtility.decodeText(text);
        } catch (UnsupportedEncodingException e) {
            logger.debug("Failed to decode MIME header '{}': {}", text, e.getMessage());
            return text;
        }
    }

    private static class ExtractedBodies {
        @Nullable
        String plain;
        @Nullable
        String html;
    }
}
