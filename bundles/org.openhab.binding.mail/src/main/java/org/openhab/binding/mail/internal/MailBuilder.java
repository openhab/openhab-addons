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

import java.io.IOException;
import java.net.MalformedURLException;
import java.net.URI;
import java.net.URL;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import javax.activation.DataSource;
import javax.activation.FileDataSource;
import javax.mail.internet.AddressException;
import javax.mail.internet.InternetAddress;

import org.apache.commons.mail.Email;
import org.apache.commons.mail.EmailAttachment;
import org.apache.commons.mail.EmailConstants;
import org.apache.commons.mail.EmailException;
import org.apache.commons.mail.HtmlEmail;
import org.apache.commons.mail.MultiPartEmail;
import org.apache.commons.mail.SimpleEmail;
import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;

/**
 * The {@link MailBuilder} class provides a builder for an mail.
 *
 * @author Jan N. Klug - Initial contribution
 * @author Kai Kreuzer - Restrict attachment URLs
 */

@NonNullByDefault
public class MailBuilder {
    private String sender = "";
    private List<InternetAddress> recipients = new ArrayList<>();
    private List<URL> attachmentURLs = new ArrayList<>();
    private List<DataSource> attachmentFiles = new ArrayList<>();
    private String subject = "(no subject)";
    private String text = "";
    private String html = "";
    private Map<String, String> headers = new HashMap<>();

    /**
     * Create a new MailBuilder
     *
     * @param recipients comma separated sequence of addresses (must follow RFC822 syntax)
     * @throws AddressException on invalid recipient address
     */
    public MailBuilder(String recipients) throws AddressException {
        this.recipients.addAll(Arrays.asList(InternetAddress.parse(recipients)));
    }

    /**
     * Add one or more recipients
     *
     * @param recipients comma separated sequence of addresses (must follow RFC822 syntax)
     * @return a MailBuilder
     * @throws AddressException on invalid recipient address
     */
    public MailBuilder withRecipients(String recipients) throws AddressException {
        this.recipients.addAll(Arrays.asList(InternetAddress.parse(recipients)));
        return this;
    }

    /**
     * Set the sender address
     *
     * @param sender address (must follow RFC822 syntax)
     * @return a MailBuilder
     */
    public MailBuilder withSender(String sender) {
        this.sender = sender;
        return this;
    }

    /**
     * Set the mail subject
     *
     * @param subject String containing the subject
     * @return a MailBuilder
     */
    public MailBuilder withSubject(String subject) {
        this.subject = subject;
        return this;
    }

    /**
     * Set the plain text content
     *
     * @param text String containing the text
     * @return a MailBuilder
     */
    public MailBuilder withText(String text) {
        this.text = text;
        return this;
    }

    /**
     * Set the HTML content
     *
     * @param html a String containing HTML (syntax not checked)
     * @return a MailBuilder
     */
    public MailBuilder withHtml(String html) {
        this.html = html;
        return this;
    }

    /**
     * Attach an http or https URL
     *
     * @param urlString the URL as String
     * @return a MailBuilder
     * @throws IllegalArgumentException if url has invalid format or an unsupported scheme
     */
    public MailBuilder withURLAttachment(String urlString) throws IllegalArgumentException {
        return withURLAttachment(urlString, null);
    }

    /**
     * Attach an http or https URL, or a file URL of a file in the given folder
     *
     * The URL can come from any client that may run Thing actions, so other URLs would allow it to have local files
     * sent to a recipient of its choice.
     *
     * @param urlString the URL as String
     * @param attachmentFolder absolute path of the folder that local files may be attached from, including its
     *            subfolders, or null if file URLs are not allowed
     * @return a MailBuilder
     * @throws IllegalArgumentException if url has invalid format, an unsupported scheme or refers to a file that must
     *             not be attached
     */
    public MailBuilder withURLAttachment(String urlString, @Nullable Path attachmentFolder)
            throws IllegalArgumentException {
        URI uri = URI.create(urlString);
        String scheme = uri.getScheme();
        if ("file".equalsIgnoreCase(scheme)) {
            attachmentFiles.add(getLocalFile(uri, attachmentFolder));
        } else if ("http".equalsIgnoreCase(scheme) || "https".equalsIgnoreCase(scheme)) {
            try {
                attachmentURLs.add(uri.toURL());
            } catch (MalformedURLException e) {
                throw new IllegalArgumentException("Invalid URL format", e);
            }
        } else {
            throw new IllegalArgumentException("Unsupported scheme '" + scheme + "' in attachment URL");
        }
        return this;
    }

    private static DataSource getLocalFile(URI uri, @Nullable Path attachmentFolder) throws IllegalArgumentException {
        if (attachmentFolder == null) {
            throw new IllegalArgumentException(
                    "Attaching local files requires the parameter 'attachmentFolder' of the SMTP server Thing");
        }
        Path path = Path.of(uri).normalize();
        // Compare the paths before accessing the file, so that the result does not tell whether a file outside of the
        // folder exists
        if (path.startsWith(attachmentFolder.normalize())) {
            try {
                Path folder = attachmentFolder.toRealPath();
                Path file = path.toRealPath();
                // Symbolic links must not lead out of the folder
                if (file.startsWith(folder) && Files.isRegularFile(file)) {
                    return new FolderFileDataSource(folder, file);
                }
            } catch (IOException e) {
                throw new IllegalArgumentException("Cannot access attachment " + uri, e);
            }
        }
        throw new IllegalArgumentException("Attachment " + uri + " is not a file in the configured attachment folder");
    }

    /**
     * Attach a file
     *
     * @param path String with path to local file
     * @return a MailBuilder
     */
    public MailBuilder withFileAttachment(String path) {
        attachmentFiles.add(new FileDataSource(path));
        return this;
    }

    public MailBuilder withHeader(String name, String value) {
        headers.put(name, value);
        return this;
    }

    /**
     * Build the Mail
     *
     * @return instance of Email
     * @throws EmailException if something goes wrong
     */
    public Email build() throws EmailException {
        Email mail;

        if (attachmentURLs.isEmpty() && attachmentFiles.isEmpty() && html.isEmpty()) {
            // text mail without attachments
            mail = new SimpleEmail();
            mail.setCharset(EmailConstants.UTF_8);
            if (!text.isEmpty()) {
                mail.setMsg(text);
            }
        } else if (html.isEmpty()) {
            // text mail with attachments
            MultiPartEmail multipartMail = new MultiPartEmail();
            multipartMail.setCharset(EmailConstants.UTF_8);
            if (!text.isEmpty()) {
                multipartMail.setMsg(text);
            }
            for (DataSource file : attachmentFiles) {
                multipartMail.attach(file, file.getName(), null);
            }
            for (URL url : attachmentURLs) {
                String fileName = url.toString().replaceFirst(".*/([^/?]+).*", "$1");
                multipartMail.attach(url, fileName, fileName, EmailAttachment.ATTACHMENT);
            }
            mail = multipartMail;
        } else {
            // html email
            HtmlEmail htmlMail = new HtmlEmail();
            htmlMail.setCharset(EmailConstants.UTF_8);
            if (!text.isEmpty()) {
                // alternate text supplied
                htmlMail.setTextMsg(text);
                htmlMail.setHtmlMsg(html);
            } else {
                htmlMail.setHtmlMsg(html);
            }
            for (DataSource file : attachmentFiles) {
                htmlMail.attach(file, "", "");
            }
            for (URL url : attachmentURLs) {
                EmailAttachment attachment = new EmailAttachment();
                attachment.setURL(url);
                attachment.setDisposition(EmailAttachment.ATTACHMENT);
                htmlMail.attach(attachment);
            }
            mail = htmlMail;
        }

        mail.setTo(recipients);
        mail.setSubject(subject);

        if (!sender.isEmpty()) {
            mail.setFrom(sender);
        }

        headers.forEach((name, value) -> mail.addHeader(name, value));

        return mail;
    }
}
