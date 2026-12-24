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

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

import javax.mail.Flags;
import javax.mail.Folder;
import javax.mail.Message;
import javax.mail.MessagingException;
import javax.mail.UIDFolder;
import javax.mail.search.FlagTerm;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Tracks IMAP {@link UIDFolder} state ({@code UIDVALIDITY} and highest processed UID) for a single folder so newly
 * arriving unread messages can be fetched incrementally and existing unread messages can be skipped on startup.
 *
 * @author Pauli Anttila - Initial contribution
 */
@NonNullByDefault
public class ImapFolderUidState {
    public static final long NO_UID = -1L;

    private final Logger logger = LoggerFactory.getLogger(ImapFolderUidState.class);

    private long uidValidity = -1;
    private long lastSeenUid = 0;
    private boolean initialized = false;

    /**
     * Pairs a JavaMail {@link Message} with its IMAP UID ({@link #NO_UID} if the folder does not support UIDs).
     */
    public record UidMessage(long uid, Message message) {
    }

    /**
     * Fetch new unread messages from the given open folder without advancing the UID checkpoint past unprocessed
     * messages. Callers must call {@link #markProcessed(long)} after each returned message is processed successfully.
     *
     * @param folder open JavaMail folder
     * @param skipUnread whether to skip existing unread messages on initial sync
     * @return unread messages to process in ascending UID order
     */
    public synchronized List<UidMessage> fetchNewMessages(Folder folder, boolean skipUnread) throws MessagingException {
        if (!(folder instanceof UIDFolder uidFolder)) {
            Message[] unread = folder.search(new FlagTerm(new Flags(Flags.Flag.SEEN), false));
            List<UidMessage> result = new ArrayList<>(unread.length);
            for (Message message : unread) {
                result.add(new UidMessage(NO_UID, message));
            }
            return result;
        }

        long currentValidity = uidFolder.getUIDValidity();

        if (!initialized || uidValidity != currentValidity) {
            if (initialized) {
                logger.debug("UIDVALIDITY changed for folder '{}' ({} -> {}), resetting UID state",
                        folder.getFullName(), uidValidity, currentValidity);
            }

            long uidNext = uidFolder.getUIDNext();
            long baselineUid = Math.max(0, uidNext > 0 ? uidNext - 1 : resolveHighestUid(folder, uidFolder));

            if (skipUnread) {
                uidValidity = currentValidity;
                lastSeenUid = baselineUid;
                initialized = true;
                logger.debug("Skipping existing unread messages in folder '{}' (baseline UID={})", folder.getFullName(),
                        lastSeenUid);
                return List.of();
            }

            Message[] unread = folder.search(new FlagTerm(new Flags(Flags.Flag.SEEN), false));
            if (unread.length == 0) {
                uidValidity = currentValidity;
                lastSeenUid = baselineUid;
                initialized = true;
                return List.of();
            }

            List<UidMessage> result = new ArrayList<>(unread.length);
            long minUnreadUid = Long.MAX_VALUE;
            for (Message message : unread) {
                long uid = uidFolder.getUID(message);
                result.add(new UidMessage(uid, message));
                if (uid < minUnreadUid) {
                    minUnreadUid = uid;
                }
            }
            result.sort(Comparator.comparingLong(UidMessage::uid));
            uidValidity = currentValidity;
            lastSeenUid = Math.max(0, minUnreadUid - 1);
            initialized = true;
            return result;
        }

        if (folder.getMessageCount() == 0) {
            return List.of();
        }

        long startUid = lastSeenUid + 1;
        Message[] candidates = uidFolder.getMessagesByUID(startUid, UIDFolder.LASTUID);
        List<UidMessage> newMessages = new ArrayList<>();
        for (Message message : candidates) {
            long uid = uidFolder.getUID(message);
            // Per RFC 3501, UID FETCH start:* may still return the last message even if its UID < startUid
            if (uid <= lastSeenUid) {
                continue;
            }
            if (message.isSet(Flags.Flag.SEEN)) {
                // Skip already-read messages; advance cursor only if no earlier unread message is still pending
                if (newMessages.isEmpty()) {
                    lastSeenUid = uid;
                }
                continue;
            }
            newMessages.add(new UidMessage(uid, message));
        }
        return newMessages;
    }

    /**
     * Advance the UID checkpoint after a message has been successfully processed.
     */
    public synchronized void markProcessed(long uid) {
        if (uid > lastSeenUid) {
            lastSeenUid = uid;
        }
    }

    private long resolveHighestUid(Folder folder, UIDFolder uidFolder) throws MessagingException {
        int count = folder.getMessageCount();
        if (count <= 0) {
            return 0;
        }
        Message lastMessage = folder.getMessage(count);
        return uidFolder.getUID(lastMessage);
    }

    long getUidValidity() {
        return uidValidity;
    }

    long getLastSeenUid() {
        return lastSeenUid;
    }

    boolean isInitialized() {
        return initialized;
    }
}
