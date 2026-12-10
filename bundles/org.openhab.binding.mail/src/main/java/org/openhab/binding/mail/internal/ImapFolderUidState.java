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
 * Tracks IMAP {@link UIDFolder} state ({@code UIDVALIDITY} and highest seen UID) for a single folder so newly
 * arriving messages can be fetched incrementally and existing unread messages can be skipped on startup.
 *
 * @author Pauli Anttila - Initial contribution
 */
@NonNullByDefault
public class ImapFolderUidState {
    private final Logger logger = LoggerFactory.getLogger(ImapFolderUidState.class);

    private long uidValidity = -1;
    private long lastSeenUid = 0;
    private boolean initialized = false;

    /**
     * Fetch new messages from the given open folder.
     *
     * @param folder open JavaMail folder
     * @param skipUnread whether to skip existing unread messages on initial sync
     * @return messages to process
     */
    public synchronized Message[] fetchNewMessages(Folder folder, boolean skipUnread) throws MessagingException {
        if (!(folder instanceof UIDFolder uidFolder)) {
            return folder.search(new FlagTerm(new Flags(Flags.Flag.SEEN), false));
        }

        long currentValidity = uidFolder.getUIDValidity();

        if (!initialized || uidValidity != currentValidity) {
            if (initialized) {
                logger.debug("UIDVALIDITY changed for folder '{}' ({} -> {}), resetting UID state",
                        folder.getFullName(), uidValidity, currentValidity);
            }
            uidValidity = currentValidity;
            initialized = true;

            long uidNext = uidFolder.getUIDNext();
            long baselineUid = uidNext > 0 ? uidNext - 1 : resolveHighestUid(folder, uidFolder);
            lastSeenUid = Math.max(0, baselineUid);

            if (skipUnread) {
                logger.debug("Skipping existing unread messages in folder '{}' (baseline UID={})", folder.getFullName(),
                        lastSeenUid);
                return new Message[0];
            }

            Message[] unread = folder.search(new FlagTerm(new Flags(Flags.Flag.SEEN), false));
            updateLastSeenUid(uidFolder, unread);
            return unread;
        }

        if (folder.getMessageCount() == 0) {
            return new Message[0];
        }

        long startUid = lastSeenUid + 1;
        Message[] candidates = uidFolder.getMessagesByUID(startUid, UIDFolder.LASTUID);
        List<Message> newMessages = new ArrayList<>();
        for (Message message : candidates) {
            long uid = uidFolder.getUID(message);
            // Per RFC 3501, UID FETCH start:* may still return the last message even if its UID < startUid
            if (uid > lastSeenUid) {
                newMessages.add(message);
                lastSeenUid = uid;
            }
        }
        return newMessages.toArray(new Message[0]);
    }

    private long resolveHighestUid(Folder folder, UIDFolder uidFolder) throws MessagingException {
        int count = folder.getMessageCount();
        if (count <= 0) {
            return 0;
        }
        Message lastMessage = folder.getMessage(count);
        return uidFolder.getUID(lastMessage);
    }

    private void updateLastSeenUid(UIDFolder uidFolder, Message[] messages) throws MessagingException {
        for (Message message : messages) {
            long uid = uidFolder.getUID(message);
            if (uid > lastSeenUid) {
                lastSeenUid = uid;
            }
        }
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
