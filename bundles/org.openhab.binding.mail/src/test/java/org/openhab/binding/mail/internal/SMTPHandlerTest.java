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
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.openhab.binding.mail.internal.action.SendMailActions;
import org.openhab.core.config.core.Configuration;
import org.openhab.core.thing.Thing;
import org.openhab.core.thing.ThingStatus;
import org.openhab.core.thing.ThingStatusDetail;
import org.openhab.core.thing.ThingStatusInfo;
import org.openhab.core.thing.ThingUID;
import org.openhab.core.thing.binding.ThingHandlerCallback;
import org.openhab.core.thing.binding.builder.ThingBuilder;

/**
 * Tests which local files can be attached with the {@link SendMailActions} of an {@link SMTPHandler}
 *
 * @author Kai Kreuzer - Initial contribution
 */
@NonNullByDefault
public class SMTPHandlerTest {

    private static final String RECIPIENT = "foo@bar.zinga";

    private final ThingHandlerCallback callback = mock(ThingHandlerCallback.class);

    private SMTPHandler createHandler(String attachmentFolder) {
        Thing thing = ThingBuilder
                .create(MailBindingConstants.THING_TYPE_SMTPSERVER,
                        new ThingUID(MailBindingConstants.THING_TYPE_SMTPSERVER, "test"))
                .withConfiguration(new Configuration(Map.of("hostname", "smtp.example.com", "sender", RECIPIENT,
                        "attachmentFolder", attachmentFolder)))
                .build();
        SMTPHandler handler = spy(new SMTPHandler(thing));
        doReturn(true).when(handler).sendMail(any());
        handler.setCallback(callback);
        handler.initialize();
        return handler;
    }

    private ThingStatusInfo getStatus() {
        ArgumentCaptor<ThingStatusInfo> captor = ArgumentCaptor.forClass(ThingStatusInfo.class);
        verify(callback).statusUpdated(any(), captor.capture());
        return captor.getValue();
    }

    private static List<Boolean> sendWithAllAttachmentActions(SMTPHandler handler, String url) {
        SendMailActions actions = new SendMailActions();
        actions.setThingHandler(handler);
        return List.of(actions.sendMailWithAttachment(RECIPIENT, "subject", "text", url),
                actions.sendMailWithAttachments(RECIPIENT, "subject", "text", List.of(url)),
                actions.sendHtmlMailWithAttachment(RECIPIENT, "subject", "<p>text</p>", url),
                actions.sendHtmlMailWithAttachments(RECIPIENT, "subject", "<p>text</p>", List.of(url)));
    }

    @Test
    public void localFileIsNotSentWithoutAttachmentFolder(@TempDir Path folder) throws Exception {
        Path file = Files.writeString(folder.resolve("a.txt"), "test");
        SMTPHandler handler = createHandler("");

        assertEquals(ThingStatus.ONLINE, getStatus().getStatus());
        assertEquals(List.of(false, false, false, false),
                sendWithAllAttachmentActions(handler, file.toUri().toString()));
        verify(handler, never()).sendMail(any());
    }

    @Test
    public void onlyFilesInAttachmentFolderAreSent(@TempDir Path tempDir) throws Exception {
        Path folder = Files.createDirectory(tempDir.resolve("attachments"));
        Path file = Files.writeString(folder.resolve("a.txt"), "test");
        Path secret = Files.writeString(tempDir.resolve("secret.txt"), "test");
        SMTPHandler handler = createHandler(folder.toString());

        assertEquals(ThingStatus.ONLINE, getStatus().getStatus());
        assertEquals(List.of(false, false, false, false),
                sendWithAllAttachmentActions(handler, secret.toUri().toString()));
        verify(handler, never()).sendMail(any());

        assertEquals(List.of(true, true, true, true), sendWithAllAttachmentActions(handler, file.toUri().toString()));
        verify(handler, times(4)).sendMail(any());
    }

    @ParameterizedTest
    @ValueSource(strings = { "attachments", "../attachments", "\0" })
    public void invalidAttachmentFolderIsConfigurationError(String attachmentFolder) {
        SMTPHandler handler = createHandler(attachmentFolder);

        assertEquals(ThingStatus.OFFLINE, getStatus().getStatus());
        assertEquals(ThingStatusDetail.CONFIGURATION_ERROR, getStatus().getStatusDetail());
        assertNull(handler.getAttachmentFolder());
    }
}
