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
import java.util.Optional;
import java.util.Properties;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;

import javax.mail.Flags;
import javax.mail.Folder;
import javax.mail.Message;
import javax.mail.MessagingException;
import javax.mail.Session;
import javax.mail.Store;
import javax.mail.search.FlagTerm;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.openhab.binding.mail.internal.ImapFolderUidState.UidMessage;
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
    private final Map<String, Object> folderSyncLocks = new ConcurrentHashMap<>();
    private final Map<String, FolderHealth> folderHealthMap = new LinkedHashMap<>();
    private final List<ImapIdleFolderMonitor> idleMonitors = new ArrayList<>();
    private final AtomicBoolean fellBackToPolling = new AtomicBoolean(false);
    private final AtomicLong lifecycleGeneration = new AtomicLong(0);

    private volatile boolean disposed = false;
    private @NonNullByDefault({}) POP3IMAPConfig config;
    private @NonNullByDefault({}) MailMessageParser messageParser;
    private @Nullable ScheduledFuture<?> refreshTask;
    private String protocol = "imap";

    private enum FolderState {
        CONNECTING,
        ONLINE,
        ERROR
    }

    private record FolderHealth(FolderState state, @Nullable String errorMessage) {
        static final FolderHealth CONNECTING = new FolderHealth(FolderState.CONNECTING, null);
        static final FolderHealth ONLINE = new FolderHealth(FolderState.ONLINE, null);

        static FolderHealth error(@Nullable String message) {
            return new FolderHealth(FolderState.ERROR, message);
        }
    }

    public POP3IMAPHandler(Thing thing, TimeZoneProvider timeZoneProvider) {
        super(thing);
        this.timeZoneProvider = timeZoneProvider;
        this.baseProtocol = thing.getThingTypeUID().getId(); // pop3 or imap
    }

    @Override
    public void handleCommand(ChannelUID channelUID, Command command) {
    }

    @Override
    public synchronized void initialize() {
        disposed = false;
        long generation = lifecycleGeneration.incrementAndGet();
        config = getConfigAs(POP3IMAPConfig.class);
        messageParser = new MailMessageParser(timeZoneProvider.getTimeZone());
        folderUidStates.clear();
        folderHealthMap.clear();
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
            startIdleMonitors(generation);
        } else {
            startPolling(generation);
        }
    }

    @Override
    public void dispose() {
        List<ImapIdleFolderMonitor> monitorsToStop;
        synchronized (this) {
            disposed = true;
            lifecycleGeneration.incrementAndGet();
            monitorsToStop = new ArrayList<>(idleMonitors);
            idleMonitors.clear();
            stopPolling();
            folderHealthMap.clear();
            folderUidStates.clear();
        }
        // Stop monitors outside the handler lock so network cleanup never blocks lifecycle callers
        for (ImapIdleFolderMonitor monitor : monitorsToStop) {
            monitor.stop();
        }
    }

    private boolean isActiveGeneration(long generation) {
        return !disposed && lifecycleGeneration.get() == generation;
    }

    private synchronized void startPolling(long generation) {
        if (!isActiveGeneration(generation) || refreshTask != null) {
            return;
        }
        refreshTask = scheduler.scheduleWithFixedDelay(() -> refresh(generation), 0, config.refresh, TimeUnit.SECONDS);
    }

    private synchronized void stopPolling() {
        ScheduledFuture<?> task = refreshTask;
        if (task != null) {
            task.cancel(true);
            refreshTask = null;
        }
    }

    private synchronized void startIdleMonitors(long generation) {
        if (!isActiveGeneration(generation)) {
            return;
        }

        Map<String, List<Channel>> channelsByFolder = groupChannelsByFolder();
        if (channelsByFolder.isEmpty()) {
            logger.debug("No folder channels configured for '{}', marking ONLINE", thing.getUID());
            updateStatus(ThingStatus.ONLINE);
            return;
        }

        for (String folderName : channelsByFolder.keySet()) {
            folderHealthMap.put(folderName, FolderHealth.CONNECTING);
        }

        for (Map.Entry<String, List<Channel>> entry : channelsByFolder.entrySet()) {
            String folderName = entry.getKey();
            List<Channel> folderChannels = entry.getValue();
            boolean readWrite = requiresReadWrite(folderChannels);

            ImapIdleFolderMonitor monitor = new ImapIdleFolderMonitor(thing.getUID().getId(), folderName, readWrite,
                    config.idleTimeout, scheduler, () -> connectStore(true), new ImapIdleFolderMonitor.Listener() {
                        @Override
                        public void onConnected() {
                            updateFolderHealth(generation, folderName, FolderHealth.ONLINE);
                        }

                        @Override
                        public void onFolderSync(Folder folder) throws MessagingException, IOException {
                            if (!isActiveGeneration(generation)) {
                                return;
                            }
                            syncFolderChannels(generation, folderName, folder, folderChannels, true);
                        }

                        @Override
                        public void onIdleUnsupported() {
                            handleIdleUnsupported(generation);
                        }

                        @Override
                        public void onConnectionError(@Nullable String message) {
                            updateFolderHealth(generation, folderName, FolderHealth.error(message));
                        }
                    });
            idleMonitors.add(monitor);
            monitor.start();
        }
    }

    private void handleIdleUnsupported(long generation) {
        List<ImapIdleFolderMonitor> monitorsToStop;
        long pollingGeneration;
        synchronized (this) {
            if (!isActiveGeneration(generation) || !fellBackToPolling.compareAndSet(false, true)) {
                return;
            }
            pollingGeneration = lifecycleGeneration.incrementAndGet();
            monitorsToStop = new ArrayList<>(idleMonitors);
            idleMonitors.clear();
            folderHealthMap.clear();
        }
        for (ImapIdleFolderMonitor monitor : monitorsToStop) {
            monitor.stop();
        }
        startPolling(pollingGeneration);
    }

    private synchronized void updateFolderHealth(long generation, String folderName, FolderHealth health) {
        if (!isActiveGeneration(generation)) {
            return;
        }
        folderHealthMap.put(folderName, health);

        List<String> errors = new ArrayList<>();
        boolean allOnline = !folderHealthMap.isEmpty();
        for (Map.Entry<String, FolderHealth> entry : folderHealthMap.entrySet()) {
            FolderHealth entryHealth = entry.getValue();
            if (entryHealth.state() == FolderState.ERROR) {
                allOnline = false;
                String msg = entryHealth.errorMessage();
                errors.add(msg != null && !msg.isBlank() ? entry.getKey() + ": " + msg : entry.getKey());
            } else if (entryHealth.state() != FolderState.ONLINE) {
                allOnline = false;
            }
        }

        if (!errors.isEmpty()) {
            updateStatus(ThingStatusDetail.COMMUNICATION_ERROR, String.join("; ", errors));
        } else if (allOnline) {
            updateStatus(ThingStatus.ONLINE);
        }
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

    void refresh(long generation) {
        if (!isActiveGeneration(generation) || Thread.currentThread().isInterrupted()) {
            return;
        }

        try (Store store = connectStore(false)) {
            if (!isActiveGeneration(generation)) {
                return;
            }

            Map<String, List<Channel>> channelsByFolder = groupChannelsByFolder();
            boolean useUidTracking = "imap".equals(baseProtocol) && (config.skipUnread || fellBackToPolling.get());

            for (Map.Entry<String, List<Channel>> entry : channelsByFolder.entrySet()) {
                if (!isActiveGeneration(generation)) {
                    return;
                }
                String folderName = entry.getKey();
                List<Channel> folderChannels = entry.getValue();
                boolean readWrite = requiresReadWrite(folderChannels);

                try (Folder mailbox = store.getFolder(folderName)) {
                    mailbox.open(readWrite ? Folder.READ_WRITE : Folder.READ_ONLY);
                    syncFolderChannels(generation, folderName, mailbox, folderChannels, useUidTracking);
                }
            }

            if (isActiveGeneration(generation)) {
                updateStatus(ThingStatus.ONLINE);
            }
        } catch (MessagingException | IOException e) {
            if (!isActiveGeneration(generation)) {
                return;
            }
            logger.info("Failed refreshing {} for thing '{}': {}", baseProtocol.toUpperCase(Locale.ROOT),
                    thing.getUID(), e.getMessage());
            updateStatus(ThingStatusDetail.COMMUNICATION_ERROR, e.getMessage());
        }
    }

    void syncFolderChannels(long generation, String folderName, Folder mailbox, List<Channel> folderChannels,
            boolean useUidTracking) throws MessagingException, IOException {
        Object folderLock = folderSyncLocks.computeIfAbsent(folderName, key -> new Object());
        synchronized (folderLock) {
            if (!isActiveGeneration(generation)) {
                return;
            }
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
                if (useUidTracking) {
                    ImapFolderUidState uidState = folderUidStates.get(folderName);
                    if (uidState == null) {
                        uidState = new ImapFolderUidState();
                        ImapFolderUidState existing = folderUidStates.putIfAbsent(folderName, uidState);
                        if (existing != null) {
                            uidState = existing;
                        }
                    }
                    List<UidMessage> messages = uidState.fetchNewMessages(mailbox, config.skipUnread);
                    for (UidMessage uidMessage : messages) {
                        if (!isActiveGeneration(generation)) {
                            return;
                        }
                        if (processMessageForChannels(generation, uidMessage.message(), contentChannels)
                                && uidMessage.uid() != ImapFolderUidState.NO_UID) {
                            uidState.markProcessed(uidMessage.uid());
                        }
                    }
                } else {
                    Message[] messages = mailbox.search(new FlagTerm(new Flags(Flags.Flag.SEEN), false));
                    for (Message message : messages) {
                        if (!isActiveGeneration(generation)) {
                            return;
                        }
                        processMessageForChannels(generation, message, contentChannels);
                    }
                }
            }

            for (Channel channel : countChannels) {
                if (!isActiveGeneration(generation)) {
                    return;
                }
                POP3IMAPMailCountChannelConfig channelConfig = channel.getConfiguration()
                        .as(POP3IMAPMailCountChannelConfig.class);
                int count = channelConfig.type == MailCountChannelType.TOTAL ? mailbox.getMessageCount()
                        : mailbox.search(new FlagTerm(new Flags(Flags.Flag.SEEN), false)).length;
                if (!isActiveGeneration(generation)) {
                    return;
                }
                updateState(channel.getUID(), new DecimalType(count));
            }
        }
    }

    private boolean processMessageForChannels(long generation, Message message, List<Channel> contentChannels)
            throws MessagingException, IOException {
        String subject = messageParser.getSubject(message);
        String sender = messageParser.getSender(message);
        if (!isActiveGeneration(generation)) {
            return false;
        }
        boolean shouldMarkAsRead = false;

        for (Channel channel : contentChannels) {
            if (!isActiveGeneration(generation)) {
                return false;
            }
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
            if (!isActiveGeneration(generation)) {
                return false;
            }
            if (contentAsString == null) {
                continue;
            }
            logger.trace("Found content '{}'", contentAsString);
            Optional<String> transformed = new ChannelTransformation(channelConfig.transformation)
                    .apply(contentAsString);
            if (!isActiveGeneration(generation)) {
                return false;
            }
            transformed.ifPresent(result -> updateState(channel.getUID(), new StringType(result)));

            if (channelConfig.markAsRead) {
                shouldMarkAsRead = true;
            }
        }

        if (shouldMarkAsRead) {
            if (!isActiveGeneration(generation)) {
                return false;
            }
            message.setFlag(Flags.Flag.SEEN, true);
        }
        return isActiveGeneration(generation);
    }
}
