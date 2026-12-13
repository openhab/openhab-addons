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
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import java.nio.charset.StandardCharsets;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import javax.mail.Flags;
import javax.mail.Folder;
import javax.mail.Message;
import javax.mail.MessagingException;
import javax.mail.Session;
import javax.mail.Store;
import javax.mail.UIDFolder;
import javax.mail.internet.InternetAddress;
import javax.mail.internet.MimeMessage;
import javax.mail.search.SearchTerm;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.openhab.core.config.core.Configuration;
import org.openhab.core.i18n.TimeZoneProvider;
import org.openhab.core.library.types.DecimalType;
import org.openhab.core.library.types.StringType;
import org.openhab.core.thing.Channel;
import org.openhab.core.thing.ChannelUID;
import org.openhab.core.thing.Thing;
import org.openhab.core.thing.ThingStatus;
import org.openhab.core.thing.ThingStatusDetail;
import org.openhab.core.thing.ThingStatusInfo;
import org.openhab.core.thing.ThingUID;
import org.openhab.core.thing.binding.ThingHandlerCallback;
import org.openhab.core.thing.binding.builder.ChannelBuilder;
import org.openhab.core.thing.binding.builder.ThingBuilder;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.sun.mail.imap.IMAPFolder;
import com.sun.mail.imap.IMAPStore;

/**
 * Unit tests for {@link POP3IMAPHandler}.
 *
 * @author Pauli Anttila - Initial contribution
 */
@NonNullByDefault
public class POP3IMAPHandlerTest {

    private final TimeZoneProvider timeZoneProvider = () -> ZoneId.of("UTC");
    private final Session session = Session.getInstance(new Properties());

    @Test
    public void pollingRefreshUpdatesJsonContentAndMailCount() throws Exception {
        ThingUID thingUid = new ThingUID(MailBindingConstants.THING_TYPE_IMAPSERVER, "test");
        ChannelUID contentUid = new ChannelUID(thingUid, "alerts");
        ChannelUID countUid = new ChannelUID(thingUid, "total");

        Channel contentChannel = ChannelBuilder.create(contentUid, "String")
                .withType(MailBindingConstants.CHANNEL_TYPE_UID_MAIL_CONTENT)
                .withConfiguration(new Configuration(
                        Map.of("folder", "INBOX", "subject", "Alert.*", "contentFormat", "JSON", "markAsRead", true)))
                .build();
        Channel countChannel = ChannelBuilder.create(countUid, "Number")
                .withType(MailBindingConstants.CHANNEL_TYPE_UID_FOLDER_MAILCOUNT)
                .withConfiguration(new Configuration(Map.of("folder", "INBOX", "type", "TOTAL"))).build();

        Thing thing = ThingBuilder.create(MailBindingConstants.THING_TYPE_IMAPSERVER, thingUid)
                .withConfiguration(new Configuration(Map.of("hostname", "imap.example.com", "security", "SSL",
                        "username", "user", "password", "pass", "refresh", 3600)))
                .withChannels(List.of(contentChannel, countChannel)).build();

        MimeMessage matchingMsg = new MimeMessage(session);
        matchingMsg.setFrom(new InternetAddress("alarm@example.com"));
        matchingMsg.setSubject("Alert: Door opened", StandardCharsets.UTF_8.name());
        matchingMsg.setText("Front door opened", StandardCharsets.UTF_8.name());

        MimeMessage nullSubjectMsg = new MimeMessage(session);
        nullSubjectMsg.setFrom(new InternetAddress("other@example.com"));
        nullSubjectMsg.setText("No subject", StandardCharsets.UTF_8.name());

        IMAPStore store = mock(IMAPStore.class);
        IMAPFolder folder = mock(IMAPFolder.class);
        when(store.getFolder("INBOX")).thenReturn(folder);
        when(folder.search(any(SearchTerm.class))).thenReturn(new Message[] { nullSubjectMsg, matchingMsg });
        when(folder.getMessageCount()).thenReturn(2);

        ThingHandlerCallback callback = mock(ThingHandlerCallback.class);
        POP3IMAPHandler handler = new POP3IMAPHandler(thing, timeZoneProvider) {
            @Override
            Store connectStore(boolean forIdle) {
                return store;
            }
        };
        handler.setCallback(callback);
        handler.initialize();
        try {
            verify(callback, timeout(2000).atLeastOnce()).stateUpdated(eq(countUid), eq(new DecimalType(2)));

            ArgumentCaptor<StringType> contentCaptor = ArgumentCaptor.forClass(StringType.class);
            verify(callback, timeout(2000).atLeastOnce()).stateUpdated(eq(contentUid), contentCaptor.capture());

            JsonObject json = JsonParser.parseString(contentCaptor.getValue().toString()).getAsJsonObject();
            assertEquals("alarm@example.com", json.get("from").getAsString());
            assertEquals("Alert: Door opened", json.get("subject").getAsString());
            assertEquals("Front door opened", json.get("text").getAsString());
            assertEquals("", json.get("html").getAsString());

            assertTrue(matchingMsg.isSet(Flags.Flag.SEEN));
            assertFalse(nullSubjectMsg.isSet(Flags.Flag.SEEN));
            verify(folder, atLeastOnce()).open(Folder.READ_WRITE);
        } finally {
            handler.dispose();
        }
    }

    @Test
    public void connectionErrorSetsThingOffline() throws Exception {
        ThingUID thingUid = new ThingUID(MailBindingConstants.THING_TYPE_IMAPSERVER, "offline");
        Thing thing = ThingBuilder.create(MailBindingConstants.THING_TYPE_IMAPSERVER, thingUid)
                .withConfiguration(new Configuration(Map.of("hostname", "imap.example.com", "security", "SSL",
                        "username", "user", "password", "pass", "refresh", 3600)))
                .build();

        ThingHandlerCallback callback = mock(ThingHandlerCallback.class);
        POP3IMAPHandler handler = new POP3IMAPHandler(thing, timeZoneProvider) {
            @Override
            Store connectStore(boolean forIdle) throws MessagingException {
                throw new MessagingException("Auth failed");
            }
        };
        handler.setCallback(callback);
        handler.initialize();
        try {
            ArgumentCaptor<ThingStatusInfo> statusCaptor = ArgumentCaptor.forClass(ThingStatusInfo.class);
            verify(callback, timeout(2000).atLeast(2)).statusUpdated(eq(thing), statusCaptor.capture());
            ThingStatusInfo last = statusCaptor.getAllValues().get(statusCaptor.getAllValues().size() - 1);
            assertEquals(ThingStatus.OFFLINE, last.getStatus());
            assertEquals(ThingStatusDetail.COMMUNICATION_ERROR, last.getStatusDetail());
        } finally {
            handler.dispose();
        }
    }

    @Test
    public void pollingFolderSyncFailureDoesNotFlapOnline() throws Exception {
        ThingUID thingUid = new ThingUID(MailBindingConstants.THING_TYPE_IMAPSERVER, "missing-folder");
        ChannelUID countUid = new ChannelUID(thingUid, "total");

        Channel countChannel = ChannelBuilder.create(countUid, "Number")
                .withType(MailBindingConstants.CHANNEL_TYPE_UID_FOLDER_MAILCOUNT)
                .withConfiguration(new Configuration(Map.of("folder", "MissingFolder", "type", "TOTAL"))).build();

        Thing thing = ThingBuilder.create(MailBindingConstants.THING_TYPE_IMAPSERVER, thingUid)
                .withConfiguration(new Configuration(Map.of("hostname", "imap.example.com", "security", "SSL",
                        "username", "user", "password", "pass", "refresh", 3600)))
                .withChannels(List.of(countChannel)).build();

        IMAPStore store = mock(IMAPStore.class);
        when(store.getFolder("MissingFolder")).thenThrow(new MessagingException("Folder not found"));

        ThingHandlerCallback callback = mock(ThingHandlerCallback.class);
        POP3IMAPHandler handler = new POP3IMAPHandler(thing, timeZoneProvider) {
            @Override
            Store connectStore(boolean forIdle) {
                return store;
            }
        };
        handler.setCallback(callback);
        handler.initialize();
        try {
            verify(callback, timeout(2000).atLeastOnce()).statusUpdated(eq(thing),
                    argThat(info -> info.getStatus() == ThingStatus.OFFLINE
                            && info.getStatusDetail() == ThingStatusDetail.COMMUNICATION_ERROR));
            verify(callback, never()).statusUpdated(eq(thing), argThat(info -> info.getStatus() == ThingStatus.ONLINE));
        } finally {
            handler.dispose();
        }
    }

    @Test
    public void idleModeProcessesNewEmailAndStopsWithoutBlocking() throws Exception {
        ThingUID thingUid = new ThingUID(MailBindingConstants.THING_TYPE_IMAPSERVER, "idle");
        ChannelUID contentUid = new ChannelUID(thingUid, "inbox");

        Channel contentChannel = ChannelBuilder.create(contentUid, "String")
                .withType(MailBindingConstants.CHANNEL_TYPE_UID_MAIL_CONTENT)
                .withConfiguration(
                        new Configuration(Map.of("folder", "INBOX", "contentFormat", "PLAIN_TEXT", "markAsRead", true)))
                .build();

        Thing thing = ThingBuilder.create(MailBindingConstants.THING_TYPE_IMAPSERVER, thingUid)
                .withConfiguration(
                        new Configuration(Map.of("hostname", "imap.example.com", "security", "SSL", "username", "user",
                                "password", "pass", "useIdle", true, "skipUnread", true, "idleTimeout", 60)))
                .withChannels(List.of(contentChannel)).build();

        MimeMessage arrivedMsg = new MimeMessage(session);
        arrivedMsg.setFrom(new InternetAddress("bot@example.com"));
        arrivedMsg.setSubject("Push");
        arrivedMsg.setText("Instant payload", StandardCharsets.UTF_8.name());

        IMAPStore store = mock(IMAPStore.class);
        IMAPFolder folder = mock(IMAPFolder.class);
        when(store.hasCapability("IDLE")).thenReturn(true);
        when(store.isConnected()).thenReturn(true);
        when(store.getFolder("INBOX")).thenReturn(folder);
        when(folder.getFullName()).thenReturn("INBOX");
        when(folder.isOpen()).thenReturn(true);
        when(folder.getUIDValidity()).thenReturn(1L);
        when(folder.getUIDNext()).thenReturn(10L);
        when(folder.getMessageCount()).thenReturn(10);
        when(folder.getMessagesByUID(10L, UIDFolder.LASTUID)).thenReturn(new Message[] { arrivedMsg });
        when(folder.getUID(arrivedMsg)).thenReturn(10L);

        // Simulate a slow/stalled forceClose() to verify dispose() does not block the caller
        doAnswer(invocation -> {
            Thread.sleep(3000);
            return null;
        }).when(folder).forceClose();

        CountDownLatch secondIdleEntered = new CountDownLatch(1);
        doAnswer(invocation -> null).doAnswer(invocation -> {
            secondIdleEntered.countDown();
            Thread.sleep(5000);
            return null;
        }).when(folder).idle(true);

        ThingHandlerCallback callback = mock(ThingHandlerCallback.class);
        POP3IMAPHandler handler = new POP3IMAPHandler(thing, timeZoneProvider) {
            @Override
            Store connectStore(boolean forIdle) {
                return store;
            }
        };
        handler.setCallback(callback);
        handler.initialize();
        try {
            verify(callback, timeout(3000)).stateUpdated(eq(contentUid), eq(new StringType("Instant payload")));
            assertTrue(arrivedMsg.isSet(Flags.Flag.SEEN));
            assertTrue(secondIdleEntered.await(2, TimeUnit.SECONDS));
        } finally {
            long startNanos = System.nanoTime();
            handler.dispose();
            long elapsedMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startNanos);
            assertTrue(elapsedMs < 1000, "dispose() should not block on network close, took " + elapsedMs + "ms");
        }
    }

    @Test
    public void disposeDuringConnectPreventsOnlineStatusAndSync() throws Exception {
        ThingUID thingUid = new ThingUID(MailBindingConstants.THING_TYPE_IMAPSERVER, "dispose-connect");
        ChannelUID contentUid = new ChannelUID(thingUid, "inbox");

        Channel contentChannel = ChannelBuilder.create(contentUid, "String")
                .withType(MailBindingConstants.CHANNEL_TYPE_UID_MAIL_CONTENT)
                .withConfiguration(new Configuration(Map.of("folder", "INBOX", "contentFormat", "PLAIN_TEXT"))).build();

        Thing thing = ThingBuilder.create(MailBindingConstants.THING_TYPE_IMAPSERVER, thingUid)
                .withConfiguration(new Configuration(Map.of("hostname", "imap.example.com", "security", "SSL",
                        "username", "user", "password", "pass", "useIdle", true, "refresh", 3600)))
                .withChannels(List.of(contentChannel)).build();

        IMAPStore store = mock(IMAPStore.class);
        when(store.hasCapability("IDLE")).thenReturn(false);

        CountDownLatch connectEntered = new CountDownLatch(1);
        CountDownLatch releaseConnect = new CountDownLatch(1);
        AtomicBoolean pollingAttempted = new AtomicBoolean(false);

        ThingHandlerCallback callback = mock(ThingHandlerCallback.class);
        POP3IMAPHandler handler = new POP3IMAPHandler(thing, timeZoneProvider) {
            @Override
            Store connectStore(boolean forIdle) {
                if (!forIdle) {
                    pollingAttempted.set(true);
                    return store;
                }
                connectEntered.countDown();
                try {
                    releaseConnect.await(2, TimeUnit.SECONDS);
                } catch (InterruptedException e) {
                    // Simulate slow connect completing just after dispose()
                }
                return store;
            }
        };
        handler.setCallback(callback);
        handler.initialize();

        assertTrue(connectEntered.await(2, TimeUnit.SECONDS));
        handler.dispose();
        releaseConnect.countDown();

        Thread.sleep(200);
        verify(callback, never()).statusUpdated(eq(thing), argThat(info -> info.getStatus() == ThingStatus.ONLINE));
        verify(callback, never()).stateUpdated(eq(contentUid), any());
        assertFalse(pollingAttempted.get(), "Disposed handler must not fall back to polling");
    }

    @Test
    public void multiFolderHealthStaysOfflineIfOneFolderErrors() throws Exception {
        ThingUID thingUid = new ThingUID(MailBindingConstants.THING_TYPE_IMAPSERVER, "multifolder");
        ChannelUID inboxUid = new ChannelUID(thingUid, "inbox");
        ChannelUID alertsUid = new ChannelUID(thingUid, "alerts");

        Channel inboxChannel = ChannelBuilder.create(inboxUid, "Number")
                .withType(MailBindingConstants.CHANNEL_TYPE_UID_FOLDER_MAILCOUNT)
                .withConfiguration(new Configuration(Map.of("folder", "INBOX", "type", "TOTAL"))).build();
        Channel alertsChannel = ChannelBuilder.create(alertsUid, "Number")
                .withType(MailBindingConstants.CHANNEL_TYPE_UID_FOLDER_MAILCOUNT)
                .withConfiguration(new Configuration(Map.of("folder", "Alerts", "type", "TOTAL"))).build();

        Thing thing = ThingBuilder.create(MailBindingConstants.THING_TYPE_IMAPSERVER, thingUid)
                .withConfiguration(new Configuration(Map.of("hostname", "imap.example.com", "security", "SSL",
                        "username", "user", "password", "pass", "useIdle", true, "idleTimeout", 60)))
                .withChannels(List.of(inboxChannel, alertsChannel)).build();

        CountDownLatch alertsFailed = new CountDownLatch(1);
        CountDownLatch inboxConnected = new CountDownLatch(1);

        IMAPStore inboxStore = mock(IMAPStore.class);
        IMAPFolder inboxFolder = mock(IMAPFolder.class);
        when(inboxStore.hasCapability("IDLE")).thenReturn(true);
        when(inboxStore.isConnected()).thenReturn(true);
        when(inboxStore.getFolder("INBOX")).thenReturn(inboxFolder);
        when(inboxFolder.isOpen()).thenReturn(true);
        when(inboxFolder.getMessageCount()).thenReturn(3);
        doAnswer(invocation -> {
            inboxConnected.countDown();
            Thread.sleep(5000);
            return null;
        }).when(inboxFolder).idle(true);

        IMAPStore alertsStore = mock(IMAPStore.class);
        when(alertsStore.hasCapability("IDLE")).thenReturn(true);
        when(alertsStore.getFolder("Alerts")).thenAnswer(invocation -> {
            alertsFailed.countDown();
            throw new MessagingException("Folder Alerts missing");
        });

        AtomicInteger connectCount = new AtomicInteger(0);
        ThingHandlerCallback callback = mock(ThingHandlerCallback.class);
        POP3IMAPHandler handler = new POP3IMAPHandler(thing, timeZoneProvider) {
            @Override
            Store connectStore(boolean forIdle) {
                if (connectCount.getAndIncrement() == 0) {
                    // Delay INBOX connect until Alerts has already reported its error
                    try {
                        alertsFailed.await(2, TimeUnit.SECONDS);
                        Thread.sleep(100);
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                    }
                    return inboxStore;
                }
                return alertsStore;
            }
        };
        handler.setCallback(callback);
        handler.initialize();
        try {
            assertTrue(alertsFailed.await(2, TimeUnit.SECONDS));
            assertTrue(inboxConnected.await(3, TimeUnit.SECONDS));

            // Even after INBOX connects, Thing must stay OFFLINE because Alerts is in error
            verify(callback, never()).statusUpdated(eq(thing), argThat(info -> info.getStatus() == ThingStatus.ONLINE));
            verify(callback, atLeastOnce()).statusUpdated(eq(thing),
                    argThat(info -> info.getStatus() == ThingStatus.OFFLINE
                            && info.getStatusDetail() == ThingStatusDetail.COMMUNICATION_ERROR));
        } finally {
            handler.dispose();
        }
    }

    @Test
    public void idleUnsupportedFallsBackToPolling() throws Exception {
        ThingUID thingUid = new ThingUID(MailBindingConstants.THING_TYPE_IMAPSERVER, "fallback");
        ChannelUID countUid = new ChannelUID(thingUid, "total");

        Channel countChannel = ChannelBuilder.create(countUid, "Number")
                .withType(MailBindingConstants.CHANNEL_TYPE_UID_FOLDER_MAILCOUNT)
                .withConfiguration(new Configuration(Map.of("folder", "INBOX", "type", "TOTAL"))).build();

        Thing thing = ThingBuilder.create(MailBindingConstants.THING_TYPE_IMAPSERVER, thingUid)
                .withConfiguration(new Configuration(Map.of("hostname", "imap.example.com", "security", "SSL",
                        "username", "user", "password", "pass", "useIdle", true, "refresh", 3600)))
                .withChannels(List.of(countChannel)).build();

        IMAPStore store = mock(IMAPStore.class);
        IMAPFolder folder = mock(IMAPFolder.class);
        when(store.hasCapability("IDLE")).thenReturn(false);
        when(store.getFolder("INBOX")).thenReturn(folder);
        when(folder.getMessageCount()).thenReturn(7);

        ThingHandlerCallback callback = mock(ThingHandlerCallback.class);
        POP3IMAPHandler handler = new POP3IMAPHandler(thing, timeZoneProvider) {
            @Override
            Store connectStore(boolean forIdle) {
                return store;
            }
        };
        handler.setCallback(callback);
        handler.initialize();
        try {
            verify(callback, timeout(3000)).stateUpdated(eq(countUid), eq(new DecimalType(7)));
        } finally {
            handler.dispose();
        }
    }

    @Test
    public void disposeDuringMessageReadPreventsPublishAndMarkAsRead() throws Exception {
        ThingUID thingUid = new ThingUID(MailBindingConstants.THING_TYPE_IMAPSERVER, "dispose-read");
        ChannelUID contentUid = new ChannelUID(thingUid, "inbox");

        Channel contentChannel = ChannelBuilder.create(contentUid, "String")
                .withType(MailBindingConstants.CHANNEL_TYPE_UID_MAIL_CONTENT)
                .withConfiguration(
                        new Configuration(Map.of("folder", "INBOX", "contentFormat", "PLAIN_TEXT", "markAsRead", true)))
                .build();

        Thing thing = ThingBuilder.create(MailBindingConstants.THING_TYPE_IMAPSERVER, thingUid)
                .withConfiguration(new Configuration(Map.of("hostname", "imap.example.com", "security", "SSL",
                        "username", "user", "password", "pass", "refresh", 3600)))
                .withChannels(List.of(contentChannel)).build();

        CountDownLatch contentReadEntered = new CountDownLatch(1);
        CountDownLatch releaseContentRead = new CountDownLatch(1);

        Message slowMessage = mock(Message.class);
        when(slowMessage.getSubject()).thenReturn("Slow subject");
        when(slowMessage.getFrom()).thenReturn(new InternetAddress[] { new InternetAddress("sender@example.com") });
        when(slowMessage.isMimeType("text/plain")).thenReturn(true);
        when(slowMessage.getContent()).thenAnswer(invocation -> {
            contentReadEntered.countDown();
            try {
                releaseContentRead.await(2, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                // Simulate blocking I/O returning just after dispose()
            }
            return "Body loaded after dispose";
        });

        IMAPStore store = mock(IMAPStore.class);
        IMAPFolder folder = mock(IMAPFolder.class);
        when(store.getFolder("INBOX")).thenReturn(folder);
        when(folder.search(any(SearchTerm.class))).thenReturn(new Message[] { slowMessage });

        ThingHandlerCallback callback = mock(ThingHandlerCallback.class);
        POP3IMAPHandler handler = new POP3IMAPHandler(thing, timeZoneProvider) {
            @Override
            Store connectStore(boolean forIdle) {
                return store;
            }
        };
        handler.setCallback(callback);
        handler.initialize();

        assertTrue(contentReadEntered.await(2, TimeUnit.SECONDS));
        handler.dispose();
        releaseContentRead.countDown();

        Thread.sleep(200);
        verify(callback, never()).stateUpdated(eq(contentUid), any());
        verify(slowMessage, never()).setFlag(Flags.Flag.SEEN, true);
    }

    @Test
    public void idleFallbackInvalidatesStaleIdleSyncAndStatusCallbacks() throws Exception {
        ThingUID thingUid = new ThingUID(MailBindingConstants.THING_TYPE_IMAPSERVER, "fallback-handoff");
        ChannelUID inboxUid = new ChannelUID(thingUid, "inbox");
        ChannelUID alertsUid = new ChannelUID(thingUid, "alerts");

        Channel inboxChannel = ChannelBuilder.create(inboxUid, "String")
                .withType(MailBindingConstants.CHANNEL_TYPE_UID_MAIL_CONTENT)
                .withConfiguration(
                        new Configuration(Map.of("folder", "INBOX", "contentFormat", "PLAIN_TEXT", "markAsRead", true)))
                .build();
        Channel alertsChannel = ChannelBuilder.create(alertsUid, "Number")
                .withType(MailBindingConstants.CHANNEL_TYPE_UID_FOLDER_MAILCOUNT)
                .withConfiguration(new Configuration(Map.of("folder", "Alerts", "type", "TOTAL"))).build();

        Thing thing = ThingBuilder.create(MailBindingConstants.THING_TYPE_IMAPSERVER, thingUid)
                .withConfiguration(new Configuration(Map.of("hostname", "imap.example.com", "security", "SSL",
                        "username", "user", "password", "pass", "useIdle", true, "refresh", 3600, "idleTimeout", 60)))
                .withChannels(List.of(inboxChannel, alertsChannel)).build();

        CountDownLatch idleInboxSyncEntered = new CountDownLatch(1);
        CountDownLatch releaseIdleInboxSync = new CountDownLatch(1);
        CountDownLatch pollingStarted = new CountDownLatch(1);

        Message idleMsg = mock(Message.class);
        when(idleMsg.getSubject()).thenReturn("Unread");
        when(idleMsg.getFrom()).thenReturn(new InternetAddress[] { new InternetAddress("sender@example.com") });
        when(idleMsg.isMimeType("text/plain")).thenReturn(true);
        when(idleMsg.getContent()).thenAnswer(invocation -> {
            idleInboxSyncEntered.countDown();
            try {
                releaseIdleInboxSync.await(2, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                // Simulate blocking I/O returning just after fallback invalidated IDLE generation
            }
            return "From stale IDLE";
        });

        MimeMessage pollMsg = new MimeMessage(session);
        pollMsg.setFrom(new InternetAddress("sender@example.com"));
        pollMsg.setSubject("Unread");
        pollMsg.setText("From polling", StandardCharsets.UTF_8.name());

        IMAPStore idleInboxStore = mock(IMAPStore.class);
        IMAPFolder idleInboxFolder = mock(IMAPFolder.class);
        when(idleInboxStore.hasCapability("IDLE")).thenReturn(true);
        when(idleInboxStore.isConnected()).thenReturn(true);
        when(idleInboxStore.getFolder("INBOX")).thenReturn(idleInboxFolder);
        when(idleInboxFolder.isOpen()).thenReturn(true);
        when(idleInboxFolder.getUIDValidity()).thenReturn(1L);
        when(idleInboxFolder.getUIDNext()).thenReturn(2L);
        when(idleInboxFolder.search(any(SearchTerm.class))).thenReturn(new Message[] { idleMsg });
        when(idleInboxFolder.getUID(idleMsg)).thenReturn(1L);

        IMAPStore idleAlertsStore = mock(IMAPStore.class);
        when(idleAlertsStore.hasCapability("IDLE")).thenReturn(false);

        IMAPStore pollStore = mock(IMAPStore.class);
        IMAPFolder pollInboxFolder = mock(IMAPFolder.class);
        IMAPFolder pollAlertsFolder = mock(IMAPFolder.class);
        when(pollStore.getFolder("INBOX")).thenReturn(pollInboxFolder);
        when(pollStore.getFolder("Alerts")).thenReturn(pollAlertsFolder);
        when(pollInboxFolder.getUIDValidity()).thenReturn(1L);
        when(pollInboxFolder.getMessageCount()).thenReturn(1);
        when(pollInboxFolder.getMessagesByUID(1L, UIDFolder.LASTUID)).thenReturn(new Message[] { pollMsg });
        when(pollInboxFolder.getUID(pollMsg)).thenReturn(1L);
        when(pollAlertsFolder.getMessageCount()).thenReturn(4);

        AtomicInteger idleConnectCount = new AtomicInteger(0);
        ThingHandlerCallback callback = mock(ThingHandlerCallback.class);
        POP3IMAPHandler handler = new POP3IMAPHandler(thing, timeZoneProvider) {
            @Override
            Store connectStore(boolean forIdle) {
                if (!forIdle) {
                    pollingStarted.countDown();
                    return pollStore;
                }
                if (idleConnectCount.getAndIncrement() == 0) {
                    return idleInboxStore;
                }
                // Wait until INBOX IDLE monitor is mid-sync before Alerts triggers fallback
                try {
                    idleInboxSyncEntered.await(2, TimeUnit.SECONDS);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
                return idleAlertsStore;
            }
        };
        handler.setCallback(callback);
        handler.initialize();
        try {
            assertTrue(idleInboxSyncEntered.await(2, TimeUnit.SECONDS));
            assertTrue(pollingStarted.await(2, TimeUnit.SECONDS));
            releaseIdleInboxSync.countDown();

            verify(callback, timeout(3000)).stateUpdated(eq(inboxUid), eq(new StringType("From polling")));
            verify(callback, timeout(3000)).stateUpdated(eq(alertsUid), eq(new DecimalType(4)));
            verify(callback, never()).stateUpdated(eq(inboxUid), eq(new StringType("From stale IDLE")));
            verify(idleMsg, never()).setFlag(Flags.Flag.SEEN, true);
        } finally {
            handler.dispose();
        }
    }

    @Test
    public void idleFallbackPreservesUidCheckpointWithDefaultSkipUnread() throws Exception {
        ThingUID thingUid = new ThingUID(MailBindingConstants.THING_TYPE_IMAPSERVER, "fallback-uid");
        ChannelUID inboxUid = new ChannelUID(thingUid, "inbox");
        ChannelUID alertsUid = new ChannelUID(thingUid, "alerts");

        Channel inboxChannel = ChannelBuilder.create(inboxUid, "String")
                .withType(MailBindingConstants.CHANNEL_TYPE_UID_MAIL_CONTENT).withConfiguration(new Configuration(
                        Map.of("folder", "INBOX", "contentFormat", "PLAIN_TEXT", "markAsRead", false)))
                .build();
        Channel alertsChannel = ChannelBuilder.create(alertsUid, "Number")
                .withType(MailBindingConstants.CHANNEL_TYPE_UID_FOLDER_MAILCOUNT)
                .withConfiguration(new Configuration(Map.of("folder", "Alerts", "type", "TOTAL"))).build();

        Thing thing = ThingBuilder.create(MailBindingConstants.THING_TYPE_IMAPSERVER, thingUid)
                .withConfiguration(new Configuration(Map.of("hostname", "imap.example.com", "security", "SSL",
                        "username", "user", "password", "pass", "useIdle", true, "refresh", 3600, "idleTimeout", 60)))
                .withChannels(List.of(inboxChannel, alertsChannel)).build();

        MimeMessage existingUnread = new MimeMessage(session);
        existingUnread.setFrom(new InternetAddress("sender@example.com"));
        existingUnread.setSubject("Unread");
        existingUnread.setText("Already delivered", StandardCharsets.UTF_8.name());

        CountDownLatch idleInitialSyncDone = new CountDownLatch(1);

        IMAPStore idleInboxStore = mock(IMAPStore.class);
        IMAPFolder idleInboxFolder = mock(IMAPFolder.class);
        when(idleInboxStore.hasCapability("IDLE")).thenReturn(true);
        when(idleInboxStore.isConnected()).thenReturn(true);
        when(idleInboxStore.getFolder("INBOX")).thenReturn(idleInboxFolder);
        when(idleInboxFolder.isOpen()).thenReturn(true);
        when(idleInboxFolder.getUIDValidity()).thenReturn(1L);
        when(idleInboxFolder.getUIDNext()).thenReturn(11L);
        when(idleInboxFolder.search(any(SearchTerm.class))).thenReturn(new Message[] { existingUnread });
        when(idleInboxFolder.getUID(existingUnread)).thenReturn(10L);
        doAnswer(invocation -> {
            idleInitialSyncDone.countDown();
            try {
                Thread.sleep(5000);
            } catch (InterruptedException e) {
                // Stopped by fallback
            }
            return null;
        }).when(idleInboxFolder).idle(true);

        IMAPStore idleAlertsStore = mock(IMAPStore.class);
        when(idleAlertsStore.hasCapability("IDLE")).thenReturn(false);

        IMAPStore pollStore = mock(IMAPStore.class);
        IMAPFolder pollInboxFolder = mock(IMAPFolder.class);
        IMAPFolder pollAlertsFolder = mock(IMAPFolder.class);
        when(pollStore.getFolder("INBOX")).thenReturn(pollInboxFolder);
        when(pollStore.getFolder("Alerts")).thenReturn(pollAlertsFolder);
        when(pollInboxFolder.getUIDValidity()).thenReturn(1L);
        when(pollInboxFolder.getMessageCount()).thenReturn(1);
        // RFC 3501: UID FETCH 11:* may still return the highest message (UID 10)
        when(pollInboxFolder.getMessagesByUID(11L, UIDFolder.LASTUID)).thenReturn(new Message[] { existingUnread });
        when(pollInboxFolder.getUID(existingUnread)).thenReturn(10L);
        when(pollAlertsFolder.getMessageCount()).thenReturn(4);

        AtomicInteger idleConnectCount = new AtomicInteger(0);
        ThingHandlerCallback callback = mock(ThingHandlerCallback.class);
        POP3IMAPHandler handler = new POP3IMAPHandler(thing, timeZoneProvider) {
            @Override
            Store connectStore(boolean forIdle) {
                if (!forIdle) {
                    return pollStore;
                }
                if (idleConnectCount.getAndIncrement() == 0) {
                    return idleInboxStore;
                }
                // Wait until INBOX IDLE has delivered UID 10 before Alerts triggers fallback
                try {
                    idleInitialSyncDone.await(2, TimeUnit.SECONDS);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
                return idleAlertsStore;
            }
        };
        handler.setCallback(callback);
        handler.initialize();
        try {
            verify(callback, timeout(3000)).stateUpdated(eq(alertsUid), eq(new DecimalType(4)));
            verify(callback, times(1)).stateUpdated(eq(inboxUid), eq(new StringType("Already delivered")));
            verify(pollInboxFolder, never()).search(any(SearchTerm.class));
        } finally {
            handler.dispose();
        }
    }
}
