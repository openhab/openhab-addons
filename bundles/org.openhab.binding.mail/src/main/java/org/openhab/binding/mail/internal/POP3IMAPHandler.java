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

import static org.openhab.binding.mail.internal.MailBindingConstants.CHANNEL_TYPE_UID_FOLDER_MAILCOUNT;
import static org.openhab.binding.mail.internal.MailBindingConstants.CHANNEL_TYPE_UID_MAIL_CONTENT;

import java.io.IOException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Properties;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import javax.mail.Flags;
import javax.mail.Folder;
import javax.mail.Message;
import javax.mail.MessagingException;
import javax.mail.Session;
import javax.mail.Store;
import javax.mail.search.FlagTerm;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.openhab.binding.mail.internal.config.POP3IMAPConfig;
import org.openhab.binding.mail.internal.config.POP3IMAPContentChannelConfig;
import org.openhab.binding.mail.internal.config.POP3IMAPMailCountChannelConfig;
import org.openhab.core.i18n.TimeZoneProvider;
import org.openhab.core.library.types.DecimalType;
import org.openhab.core.library.types.StringType;
import org.openhab.core.thing.Channel;
import org.openhab.core.thing.ChannelUID;
import org.openhab.core.thing.Thing;
import org.openhab.core.thing.ThingStatus;
import org.openhab.core.thing.ThingStatusDetail;
import org.openhab.core.thing.binding.BaseThingHandler;
import org.openhab.core.thing.binding.generic.ChannelTransformation;
import org.openhab.core.types.Command;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The {@link POP3IMAPHandler} is responsible for handling commands, which are
 * sent to one of the channels.
 *
 * @author Jan N. Klug - Initial contribution
 * @author Pauli Anttila - Added MIME parsing, UID tracking, and IMAP IDLE support
 */
@NonNullByDefault
public class POP3IMAPHandler extends BaseThingHandler {
    private static final int CONNECT_TIMEOUT_MS = 15_000;
    private static final int POLL_IO_TIMEOUT_MS = 30_000;

    private final Logger logger = LoggerFactory.getLogger(POP3IMAPHandler.class);

    private final TimeZoneProvider timeZoneProvider;
    private final String baseProtocol;
    private final Map<String, ImapFolderUidState> folderUidStates = new ConcurrentHashMap<>();
    private final List<ImapIdleFolderMonitor> idleMonitors = new ArrayList<>();
    private final AtomicBoolean fellBackToPolling = new AtomicBoolean(false);

    private @NonNullByDefault({}) POP3IMAPConfig config;
    private @NonNullByDefault({}) MailMessageParser messageParser;
    private @Nullable ScheduledFuture<?> refreshTask;
    private String protocol = "imap";

    public POP3IMAPHandler(Thing thing, TimeZoneProvider timeZoneProvider) {
        super(thing);
        this.timeZoneProvider = timeZoneProvider;
        this.baseProtocol = thing.getThingTypeUID().getId(); // pop3 or imap
    }

    @Override
    public void handleCommand(ChannelUID channelUID, Command command) {
    }

    @Override
    public void initialize() {
        config = getConfigAs(POP3IMAPConfig.class);
        messageParser = new MailMessageParser(timeZoneProvider.getTimeZone());
        folderUidStates.clear();
        fellBackToPolling.set(false);

        protocol = baseProtocol;

        if (config.security == ServerSecurity.SSL) {
            protocol = protocol.concat("s");
        }

        if (config.port == 0) {
            switch (protocol) {
                case "imap" -> config.port = 143;
                case "imaps" -> config.port = 993;
                case "pop3" -> config.port = 110;
                case "pop3s" -> config.port = 995;
                default -> {
                    updateStatus(ThingStatusDetail.CONFIGURATION_ERROR, "Unsupported mail protocol: " + protocol);
                    return;
                }
            }
        }

        updateStatus(ThingStatus.UNKNOWN);

        if ("imap".equals(baseProtocol) && config.useIdle) {
            startIdleMonitors();
        } else {
            startPolling();
        }
    }

    @Override
    public void dispose() {
        stopIdleMonitors();
        stopPolling();
        folderUidStates.clear();
    }

    private synchronized void startPolling() {
        if (refreshTask != null) {
            return;
        }
        refreshTask = scheduler.scheduleWithFixedDelay(this::refresh, 0, config.refresh, TimeUnit.SECONDS);
    }

    private synchronized void stopPolling() {
        ScheduledFuture<?> task = refreshTask;
        if (task != null) {
            task.cancel(true);
            refreshTask = null;
        }
    }

    private synchronized void startIdleMonitors() {
        Map<String, List<Channel>> channelsByFolder = groupChannelsByFolder();
        if (channelsByFolder.isEmpty()) {
            logger.debug("No folder channels configured for '{}', marking ONLINE", thing.getUID());
            updateStatus(ThingStatus.ONLINE);
            return;
        }

        for (Map.Entry<String, List<Channel>> entry : channelsByFolder.entrySet()) {
            String folderName = entry.getKey();
            List<Channel> folderChannels = entry.getValue();
            boolean readWrite = requiresReadWrite(folderChannels);

            ImapIdleFolderMonitor monitor = new ImapIdleFolderMonitor(thing.getUID().getId(), folderName, readWrite,
                    config.idleTimeout, scheduler, () -> connectStore(true), new ImapIdleFolderMonitor.Listener() {
                        @Override
                        public void onConnected() {
                            updateStatus(ThingStatus.ONLINE);
                        }

                        @Override
                        public void onFolderSync(Folder folder) throws MessagingException, IOException {
                            syncFolderChannels(folderName, folder, folderChannels, true);
                        }

                        @Override
                        public void onIdleUnsupported() {
                            if (fellBackToPolling.compareAndSet(false, true)) {
                                stopIdleMonitors();
                                startPolling();
                            }
                        }

                        @Override
                        public void onConnectionError(@Nullable String message) {
                            updateStatus(ThingStatusDetail.COMMUNICATION_ERROR, message);
                        }
                    });
            idleMonitors.add(monitor);
            monitor.start();
        }
    }

    private synchronized void stopIdleMonitors() {
        for (ImapIdleFolderMonitor monitor : idleMonitors) {
            monitor.stop();
        }
        idleMonitors.clear();
    }

    private Map<String, List<Channel>> groupChannelsByFolder() {
        Map<String, List<Channel>> byFolder = new LinkedHashMap<>();
        for (Channel channel : thing.getChannels()) {
            String folderName = getChannelFolderName(channel);
            if (folderName == null || folderName.isEmpty()) {
                logger.info("missing or empty folder name in channel '{}'", channel.getUID());
                continue;
            }
            List<Channel> channels = byFolder.get(folderName);
            if (channels == null) {
                channels = new ArrayList<>();
                byFolder.put(folderName, channels);
            }
            channels.add(channel);
        }
        return byFolder;
    }

    private @Nullable String getChannelFolderName(Channel channel) {
        if (CHANNEL_TYPE_UID_FOLDER_MAILCOUNT.equals(channel.getChannelTypeUID())) {
            return channel.getConfiguration().as(POP3IMAPMailCountChannelConfig.class).folder;
        } else if (CHANNEL_TYPE_UID_MAIL_CONTENT.equals(channel.getChannelTypeUID())) {
            return channel.getConfiguration().as(POP3IMAPContentChannelConfig.class).folder;
        }
        return null;
    }

    private boolean requiresReadWrite(List<Channel> channels) {
        for (Channel channel : channels) {
            if (CHANNEL_TYPE_UID_MAIL_CONTENT.equals(channel.getChannelTypeUID())) {
                POP3IMAPContentChannelConfig channelConfig = channel.getConfiguration()
                        .as(POP3IMAPContentChannelConfig.class);
                if (channelConfig.markAsRead) {
                    return true;
                }
            }
        }
        return false;
    }

    /**
     * Connects and returns a JavaMail {@link Store}. Package-private for unit testing.
     */
    Store connectStore(boolean forIdle) throws MessagingException {
        Properties props = new Properties();
        props.setProperty("mail." + baseProtocol + ".starttls.enable", "true");
        props.setProperty("mail.store.protocol", protocol);
        props.setProperty("mail." + protocol + ".peek", "true");
        props.setProperty("mail." + protocol + ".connectiontimeout", String.valueOf(CONNECT_TIMEOUT_MS));
        props.setProperty("mail." + protocol + ".writetimeout", String.valueOf(CONNECT_TIMEOUT_MS));
        int readTimeoutMs = forIdle ? (Math.max(30, config.idleTimeout) + 60) * 1000 : POLL_IO_TIMEOUT_MS;
        props.setProperty("mail." + protocol + ".timeout", String.valueOf(readTimeoutMs));

        Session session = Session.getInstance(props);
        Store store = session.getStore();
        store.connect(config.hostname, config.port, config.username, config.password);
        return store;
    }

    void refresh() {
        if (Thread.currentThread().isInterrupted()) {
            return;
        }

        try (Store store = connectStore(false)) {
            updateStatus(ThingStatus.ONLINE);

            Map<String, List<Channel>> channelsByFolder = groupChannelsByFolder();
            boolean useUidTracking = "imap".equals(baseProtocol) && config.skipUnread;

            for (Map.Entry<String, List<Channel>> entry : channelsByFolder.entrySet()) {
                String folderName = entry.getKey();
                List<Channel> folderChannels = entry.getValue();
                boolean readWrite = requiresReadWrite(folderChannels);

                try (Folder mailbox = store.getFolder(folderName)) {
                    mailbox.open(readWrite ? Folder.READ_WRITE : Folder.READ_ONLY);
                    syncFolderChannels(folderName, mailbox, folderChannels, useUidTracking);
                }
            }
        } catch (MessagingException | IOException e) {
            logger.info("Failed refreshing {} for thing '{}': {}", baseProtocol.toUpperCase(Locale.ROOT),
                    thing.getUID(), e.getMessage());
            updateStatus(ThingStatusDetail.COMMUNICATION_ERROR, e.getMessage());
        }
    }

    void syncFolderChannels(String folderName, Folder mailbox, List<Channel> folderChannels, boolean useUidTracking)
            throws MessagingException, IOException {
        List<Channel> contentChannels = new ArrayList<>();
        List<Channel> countChannels = new ArrayList<>();
        for (Channel channel : folderChannels) {
            if (CHANNEL_TYPE_UID_MAIL_CONTENT.equals(channel.getChannelTypeUID())) {
                contentChannels.add(channel);
            } else if (CHANNEL_TYPE_UID_FOLDER_MAILCOUNT.equals(channel.getChannelTypeUID())) {
                countChannels.add(channel);
            }
        }

        if (!contentChannels.isEmpty()) {
            Message[] messages;
            if (useUidTracking) {
                ImapFolderUidState uidState = folderUidStates.get(folderName);
                if (uidState == null) {
                    uidState = new ImapFolderUidState();
                    ImapFolderUidState existing = folderUidStates.putIfAbsent(folderName, uidState);
                    if (existing != null) {
                        uidState = existing;
                    }
                }
                messages = uidState.fetchNewMessages(mailbox, config.skipUnread);
            } else {
                messages = mailbox.search(new FlagTerm(new Flags(Flags.Flag.SEEN), false));
            }

            for (Message message : messages) {
                processMessageForChannels(message, contentChannels);
            }
        }

        for (Channel channel : countChannels) {
            POP3IMAPMailCountChannelConfig channelConfig = channel.getConfiguration()
                    .as(POP3IMAPMailCountChannelConfig.class);
            if (channelConfig.type == MailCountChannelType.TOTAL) {
                updateState(channel.getUID(), new DecimalType(mailbox.getMessageCount()));
            } else {
                updateState(channel.getUID(),
                        new DecimalType(mailbox.search(new FlagTerm(new Flags(Flags.Flag.SEEN), false)).length));
            }
        }
    }

    private void processMessageForChannels(Message message, List<Channel> contentChannels)
            throws MessagingException, IOException {
        String subject = messageParser.getSubject(message);
        String sender = messageParser.getSender(message);
        boolean shouldMarkAsRead = false;

        for (Channel channel : contentChannels) {
            POP3IMAPContentChannelConfig channelConfig = channel.getConfiguration()
                    .as(POP3IMAPContentChannelConfig.class);
            logger.debug("Processing `{}` from `{}`", subject, sender);
            if (!channelConfig.subject.isBlank() && !subject.matches(channelConfig.subject)) {
                logger.trace("Subject '{}' did not pass subject filter '{}'", subject, channelConfig.subject);
                continue;
            }
            if (!channelConfig.sender.isBlank() && !sender.matches(channelConfig.sender)) {
                logger.trace("Sender '{}' did not pass filter '{}'", sender, channelConfig.sender);
                continue;
            }

            String contentAsString = messageParser.formatContent(message, channelConfig.contentFormat);
            if (contentAsString == null) {
                continue;
            }
            logger.trace("Found content '{}'", contentAsString);
            new ChannelTransformation(channelConfig.transformation).apply(contentAsString)
                    .ifPresent(result -> updateState(channel.getUID(), new StringType(result)));

            if (channelConfig.markAsRead) {
                shouldMarkAsRead = true;
            }
        }

        if (shouldMarkAsRead) {
            message.setFlag(Flags.Flag.SEEN, true);
        }
    }
}
