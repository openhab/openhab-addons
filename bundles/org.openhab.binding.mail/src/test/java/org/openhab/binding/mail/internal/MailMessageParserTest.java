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

import static org.junit.jupiter.api.Assertions.*;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.ZoneId;
import java.util.Date;
import java.util.Properties;

import javax.mail.Message;
import javax.mail.MessagingException;
import javax.mail.Part;
import javax.mail.Session;
import javax.mail.internet.InternetAddress;
import javax.mail.internet.MimeBodyPart;
import javax.mail.internet.MimeMessage;
import javax.mail.internet.MimeMultipart;
import javax.mail.internet.MimeUtility;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.junit.jupiter.api.Test;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

/**
 * Unit tests for {@link MailMessageParser}.
 *
 * @author Pauli Anttila - Initial contribution
 */
@NonNullByDefault
public class MailMessageParserTest {

    private final Session session = Session.getInstance(new Properties());
    private final MailMessageParser parser = new MailMessageParser(ZoneId.of("UTC"));

    @Test
    public void plainTextMessageFormats() throws MessagingException, IOException {
        MimeMessage message = new MimeMessage(session);
        message.setFrom(new InternetAddress("sender@example.com"));
        message.setSubject("Hello World", StandardCharsets.UTF_8.name());
        message.setSentDate(Date.from(Instant.parse("2026-12-09T12:00:00Z")));
        message.setText("Simple body text", StandardCharsets.UTF_8.name());

        assertEquals("Hello World", parser.getSubject(message));
        assertEquals("sender@example.com", parser.getSender(message));
        assertEquals("Simple body text", parser.formatContent(message, MailContentFormat.RAW));
        assertEquals("Simple body text", parser.formatContent(message, MailContentFormat.PLAIN_TEXT));
        assertEquals("Simple body text", parser.formatContent(message, MailContentFormat.HTML));

        String jsonStr = parser.formatContent(message, MailContentFormat.JSON);
        assertNotNull(jsonStr);
        JsonObject json = JsonParser.parseString(jsonStr).getAsJsonObject();
        assertEquals("sender@example.com", json.get("from").getAsString());
        assertEquals("Hello World", json.get("subject").getAsString());
        assertEquals("2026-12-09T12:00:00Z", json.get("date").getAsString());
        assertFalse(json.get("received").getAsString().isBlank());
        assertEquals("Simple body text", json.get("text").getAsString());
        assertEquals("", json.get("html").getAsString());
    }

    @Test
    public void multipartAlternativeSelectsPreferredFormat() throws MessagingException, IOException {
        MimeMessage message = new MimeMessage(session);
        message.setFrom(new InternetAddress("alerts@example.com"));
        message.setSubject("Multipart Test");

        MimeMultipart multipart = new MimeMultipart("alternative");
        MimeBodyPart plainPart = new MimeBodyPart();
        plainPart.setText("Plain text version", StandardCharsets.UTF_8.name(), "plain");
        MimeBodyPart htmlPart = new MimeBodyPart();
        htmlPart.setContent("<html><body><b>HTML version</b></body></html>", "text/html; charset=UTF-8");
        multipart.addBodyPart(plainPart);
        multipart.addBodyPart(htmlPart);
        message.setContent(multipart);
        message.saveChanges();

        assertEquals("Plain text version", parser.formatContent(message, MailContentFormat.PLAIN_TEXT));
        assertEquals("<html><body><b>HTML version</b></body></html>",
                parser.formatContent(message, MailContentFormat.HTML));

        String raw = parser.formatContent(message, MailContentFormat.RAW);
        assertNotNull(raw);
        assertTrue(raw.contains("Plain text version"));
        assertTrue(raw.contains("<b>HTML version</b>"));

        String jsonStr = parser.formatContent(message, MailContentFormat.JSON);
        assertNotNull(jsonStr);
        assertFalse(jsonStr.contains("\\u003c"));
        JsonObject json = JsonParser.parseString(jsonStr).getAsJsonObject();
        assertEquals("Plain text version", json.get("text").getAsString());
        assertEquals("<html><body><b>HTML version</b></body></html>", json.get("html").getAsString());
    }

    @Test
    public void multipartMixedSkipsAttachments() throws MessagingException, IOException {
        MimeMessage message = new MimeMessage(session);
        message.setSubject("With Attachment");

        MimeMultipart multipart = new MimeMultipart("mixed");
        MimeBodyPart textPart = new MimeBodyPart();
        textPart.setText("Main body", StandardCharsets.UTF_8.name(), "plain");
        MimeBodyPart attachmentPart = new MimeBodyPart();
        attachmentPart.setText("Attachment text should be ignored", StandardCharsets.UTF_8.name(), "plain");
        attachmentPart.setDisposition(Part.ATTACHMENT);
        attachmentPart.setFileName("notes.txt");
        multipart.addBodyPart(textPart);
        multipart.addBodyPart(attachmentPart);
        message.setContent(multipart);
        message.saveChanges();

        assertEquals("Main body", parser.formatContent(message, MailContentFormat.PLAIN_TEXT));
    }

    @Test
    public void htmlOnlyFallsBackForPlainText() throws MessagingException, IOException {
        MimeMessage message = new MimeMessage(session);
        message.setContent("<p>HTML only</p>", "text/html; charset=UTF-8");
        message.saveChanges();

        assertEquals("<p>HTML only</p>", parser.formatContent(message, MailContentFormat.PLAIN_TEXT));
        assertEquals("<p>HTML only</p>", parser.formatContent(message, MailContentFormat.HTML));

        String jsonStr = parser.formatContent(message, MailContentFormat.JSON);
        assertNotNull(jsonStr);
        JsonObject json = JsonParser.parseString(jsonStr).getAsJsonObject();
        assertEquals("", json.get("text").getAsString());
        assertEquals("<p>HTML only</p>", json.get("html").getAsString());
    }

    @Test
    public void decodesRfc2047Utf8Headers() throws MessagingException, IOException {
        MimeMessage message = new MimeMessage(session);
        message.setHeader("Subject", MimeUtility.encodeText("Hälytys: Lämpötila", StandardCharsets.UTF_8.name(), "B"));
        message.setHeader("From",
                MimeUtility.encodeText("Järjestelmä", StandardCharsets.UTF_8.name(), "B") + " <sys@example.com>");
        message.setText("Sisältö: ääkköset", StandardCharsets.UTF_8.name());
        message.saveChanges();

        assertEquals("Hälytys: Lämpötila", parser.getSubject(message));
        assertEquals("Järjestelmä <sys@example.com>", parser.getSender(message));
        assertEquals("Sisältö: ääkköset", parser.formatContent(message, MailContentFormat.PLAIN_TEXT));
    }

    @Test
    public void nullSubjectAndSenderHandledSafely() throws MessagingException {
        Message message = new MimeMessage(session);
        assertEquals("", parser.getSubject(message));
        assertEquals("", parser.getSender(message));
    }
}
