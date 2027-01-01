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
package org.openhab.binding.mail.internal;

import static org.hamcrest.CoreMatchers.instanceOf;
import static org.hamcrest.MatcherAssert.assertThat;
import static org.junit.jupiter.api.Assertions.*;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;

import javax.mail.BodyPart;
import javax.mail.MessagingException;
import javax.mail.internet.AddressException;
import javax.mail.internet.MimeMultipart;

import org.apache.commons.mail.Email;
import org.apache.commons.mail.EmailException;
import org.apache.commons.mail.HtmlEmail;
import org.apache.commons.mail.MultiPartEmail;
import org.apache.commons.mail.SimpleEmail;
import org.eclipse.jdt.annotation.NonNullByDefault;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import com.sun.net.httpserver.HttpServer;

/**
 * The {@link MailBuilderTest} class defines tests for the {@link MailBuilder} class
 *
 * @author Jan N. Klug - Initial contribution
 */
@NonNullByDefault
public class MailBuilderTest {

    private static final String TEST_STRING = "test";
    private static final String TEST_EMAIL = "foo@bar.zinga";

    private static final String HEADER_1_KEY = "key_one";
    private static final String HEADER_1_VAL = "value_one";
    private static final String HEADER_2_KEY = "key_two";
    private static final String HEADER_2_VAL = "value_two";

    @Test
    public void illegalToAddressThrowsException() {
        assertThrows(AddressException.class, () -> new MailBuilder("foo bar.zinga"));
    }

    @Test
    public void illegalFromAddressThrowsException() {
        assertThrows(EmailException.class, () -> new MailBuilder("TEST_EMAIL").withSender("foo bar.zinga").build());
    }

    @Test
    public void illegalURLThrowsException() {
        assertThrows(IllegalArgumentException.class,
                () -> new MailBuilder("TEST_EMAIL").withURLAttachment("foo bar.zinga"));
    }

    @Test
    public void withTextOnlyReturnsSimpleEmail() throws AddressException, EmailException {
        MailBuilder builder = new MailBuilder(TEST_EMAIL);
        Email mail = builder.withText("boo").build();
        assertThat(mail, instanceOf(SimpleEmail.class));
    }

    @Test
    public void withURLAttachmentReturnsMultiPartEmail() throws Exception {
        HttpServer server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.createContext("/attachment.txt", exchange -> {
            byte[] content = TEST_STRING.getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200, content.length);
            exchange.getResponseBody().write(content);
            exchange.close();
        });
        server.start();
        try {
            InetSocketAddress address = server.getAddress();
            String url = new URI("http", null, address.getAddress().getHostAddress(), address.getPort(),
                    "/attachment.txt", null, null).toString();

            Email textMail = new MailBuilder(TEST_EMAIL).withText("boo").withURLAttachment(url).build();
            assertThat(textMail, instanceOf(MultiPartEmail.class));

            Email htmlMail = new MailBuilder(TEST_EMAIL).withHtml("<html>test</html>").withURLAttachment(url).build();
            assertThat(htmlMail, instanceOf(HtmlEmail.class));
        } finally {
            server.stop(0);
        }
    }

    @ParameterizedTest
    @ValueSource(strings = { "http://example.com/a.jpg", "https://example.com/a.jpg", "HTTPS://example.com/a.jpg" })
    public void httpAttachmentURLIsAccepted(String url) {
        assertDoesNotThrow(() -> new MailBuilder(TEST_EMAIL).withURLAttachment(url));
    }

    @Test
    public void localFileAttachmentURLThrowsException() {
        String url = Path.of("src/test/resources/attachment.txt").toUri().toString();
        assertThrows(IllegalArgumentException.class, () -> new MailBuilder(TEST_EMAIL).withURLAttachment(url));
    }

    @ParameterizedTest
    @ValueSource(strings = { "file:///etc/hosts", "FILE:///etc/hosts", "file:/etc/hosts", "file://localhost/etc/hosts",
            "jar:file:///tmp/a.jar!/a.txt", "ftp://example.com/a.txt", "/etc/hosts", "" })
    public void unsupportedAttachmentURLThrowsException(String url) {
        assertThrows(IllegalArgumentException.class, () -> new MailBuilder(TEST_EMAIL).withURLAttachment(url));
    }

    @Test
    public void fileInAttachmentFolderIsAttached(@TempDir Path folder) throws Exception {
        Path file = Files.createDirectories(folder.resolve("sub folder")).resolve("snap 1.txt");
        Files.writeString(file, TEST_STRING);
        String url = file.toUri().toString();

        assertAttachment(new MailBuilder(TEST_EMAIL).withText("boo").withURLAttachment(url, folder));
        assertAttachment(new MailBuilder(TEST_EMAIL).withHtml("<html>test</html>").withURLAttachment(url, folder));
    }

    private static void assertAttachment(MailBuilder builder) throws Exception {
        BodyPart attachment = getAttachment(builder);
        assertEquals("snap 1.txt", attachment.getFileName());
        assertEquals(TEST_STRING,
                new String(attachment.getDataHandler().getInputStream().readAllBytes(), StandardCharsets.UTF_8));
    }

    private static BodyPart getAttachment(MailBuilder builder) throws Exception {
        Email mail = builder.withSender(TEST_EMAIL).build();
        mail.setHostName("localhost");
        mail.buildMimeMessage();
        MimeMultipart content = (MimeMultipart) mail.getMimeMessage().getContent();
        return content.getBodyPart(content.getCount() - 1);
    }

    @Test
    public void fileOutsideAttachmentFolderThrowsException(@TempDir Path tempDir) throws IOException {
        Path folder = Files.createDirectory(tempDir.resolve("attachments"));
        Path secret = Files.writeString(tempDir.resolve("secret.txt"), TEST_STRING);
        Path sibling = Files.writeString(Files.createDirectory(tempDir.resolve("attachments2")).resolve("secret.txt"),
                TEST_STRING);

        assertRejected(secret.toUri().toString(), folder);
        assertRejected(sibling.toUri().toString(), folder);
        assertRejected(folder.toUri() + "../secret.txt", folder);
        assertRejected(folder.toUri() + "%2E%2E/secret.txt", folder);
        assertRejected(folder.toUri() + "missing.txt", folder);
        assertRejected(folder.toUri().toString(), folder);
    }

    @Test
    public void symbolicLinkOutOfAttachmentFolderThrowsException(@TempDir Path tempDir) throws IOException {
        Path folder = Files.createDirectory(tempDir.resolve("attachments"));
        Path secret = Files.writeString(tempDir.resolve("secret.txt"), TEST_STRING);
        Path link = folder.resolve("link.txt");
        createSymbolicLink(link, secret);

        assertRejected(link.toUri().toString(), folder);
    }

    @Test
    public void symbolicLinkWithinAttachmentFolderIsAttached(@TempDir Path folder) throws Exception {
        Path file = Files.createDirectory(folder.resolve("sub folder")).resolve("snap 1.txt");
        Files.writeString(file, TEST_STRING);
        createSymbolicLink(folder.resolve("latest.txt"), file);
        createSymbolicLink(folder.resolve("link"), file.getParent());

        assertAttachment(new MailBuilder(TEST_EMAIL).withText("boo")
                .withURLAttachment(folder.resolve("latest.txt").toUri().toString(), folder));
        assertAttachment(new MailBuilder(TEST_EMAIL).withText("boo")
                .withURLAttachment(folder.resolve("link/snap 1.txt").toUri().toString(), folder));
    }

    @ParameterizedTest
    @ValueSource(strings = { "a", "a/b", "a/b/snap.txt" })
    public void fileOutsideAttachmentFolderIsNotReadAfterReplacement(String replaced, @TempDir Path tempDir)
            throws Exception {
        Path folder = Files.createDirectory(tempDir.resolve("attachments"));
        Path file = Files.createDirectories(folder.resolve("a/b")).resolve("snap.txt");
        Files.writeString(file, TEST_STRING);
        Path outside = tempDir.resolve("outside");
        Files.writeString(Files.createDirectories(outside.resolve("a/b")).resolve("snap.txt"), "secret");
        String url = file.toUri().toString();

        MailBuilder textMail = new MailBuilder(TEST_EMAIL).withText("boo").withURLAttachment(url, folder);
        MailBuilder htmlMail = new MailBuilder(TEST_EMAIL).withHtml("<html>test</html>").withURLAttachment(url, folder);
        BodyPart attachment = getAttachment(textMail);

        Files.move(folder.resolve(replaced), tempDir.resolve("moved"));
        createSymbolicLink(folder.resolve(replaced), outside.resolve(replaced));

        assertThrows(EmailException.class, textMail::build);
        assertThrows(EmailException.class, htmlMail::build);
        assertThrows(IOException.class, () -> attachment.getDataHandler().getInputStream());
    }

    private static void createSymbolicLink(Path link, Path target) {
        try {
            Files.createSymbolicLink(link, target);
        } catch (IOException | UnsupportedOperationException e) {
            assumeTrue(false, "Symbolic links are not supported");
        }
    }

    @Test
    public void rejectedAttachmentIsNotDecodedInMessage(@TempDir Path folder) {
        IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
                () -> new MailBuilder(TEST_EMAIL).withURLAttachment("file:///tmp/a%0Ab", folder));
        assertFalse(String.valueOf(e.getMessage()).contains("\n"));
    }

    private static void assertRejected(String url, Path folder) {
        assertThrows(IllegalArgumentException.class, () -> new MailBuilder(TEST_EMAIL).withURLAttachment(url, folder),
                url);
    }

    @Test
    public void withHtmlReturnsHtmlEmail() throws AddressException, EmailException {
        MailBuilder builder = new MailBuilder(TEST_EMAIL);
        Email mail = builder.withHtml("<html>test</html>").build();
        assertThat(mail, instanceOf(HtmlEmail.class));
    }

    @Test
    public void fieldsSetInMail() throws EmailException, MessagingException, IOException {
        MailBuilder builder = new MailBuilder(TEST_EMAIL);

        assertEquals("(no subject)", builder.build().getSubject());
        assertEquals(TEST_STRING, builder.withSubject(TEST_STRING).build().getSubject());

        assertEquals(TEST_EMAIL, builder.withSender(TEST_EMAIL).build().getFromAddress().getAddress());

        assertEquals(TEST_EMAIL, builder.build().getToAddresses().get(0).getAddress());
        assertEquals(2, builder.withRecipients(TEST_EMAIL).build().getToAddresses().size());
    }

    @Test
    public void withHeaders() throws EmailException, MessagingException, IOException {
        MailBuilder builder = new MailBuilder(TEST_EMAIL);
        Email mail = builder.withHeader(HEADER_1_KEY, HEADER_1_VAL).withHeader(HEADER_2_KEY, HEADER_2_VAL).build();

        Map<String, String> headers = mail.getHeaders();

        assertEquals(2, headers.size());
        assertEquals(HEADER_2_VAL, headers.get(HEADER_2_KEY));
        assertEquals(HEADER_1_VAL, headers.get(HEADER_1_KEY));
    }
}
