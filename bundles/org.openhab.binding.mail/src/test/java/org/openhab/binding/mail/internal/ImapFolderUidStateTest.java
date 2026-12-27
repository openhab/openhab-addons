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

import java.util.List;

import javax.mail.Flags;
import javax.mail.Folder;
import javax.mail.Message;
import javax.mail.MessagingException;
import javax.mail.UIDFolder;
import javax.mail.search.SearchTerm;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.junit.jupiter.api.Test;
import org.openhab.binding.mail.internal.ImapFolderUidState.UidMessage;

import com.sun.mail.imap.IMAPFolder;

/**
 * Unit tests for {@link ImapFolderUidState}.
 *
 * @author Pauli Anttila - Initial contribution
 */
@NonNullByDefault
public class ImapFolderUidStateTest {

    @Test
    public void skipUnreadSkipsExistingMessagesAndCheckpointsPerMessage() throws MessagingException {
        IMAPFolder folder = mock(IMAPFolder.class);
        when(folder.getFullName()).thenReturn("INBOX");
        when(folder.getUIDValidity()).thenReturn(100L);
        when(folder.getUIDNext()).thenReturn(11L);

        ImapFolderUidState state = new ImapFolderUidState();

        // First sync skips existing unread (UIDs 1..10)
        List<UidMessage> initial = state.fetchNewMessages(folder, true);
        assertTrue(initial.isEmpty());
        assertTrue(state.isInitialized());
        assertEquals(10L, state.getLastSeenUid());

        // Two new unread messages arrive (UIDs 11, 12) while getUIDNext() stays stale at 11;
        // also simulate RFC 3501 server returning UID 10 alongside them
        Message oldMsg = mock(Message.class);
        Message newMsg1 = mock(Message.class);
        Message newMsg2 = mock(Message.class);
        when(folder.getMessageCount()).thenReturn(12);
        when(folder.getMessagesByUID(11L, UIDFolder.LASTUID)).thenReturn(new Message[] { oldMsg, newMsg1, newMsg2 });
        when(folder.getUID(oldMsg)).thenReturn(10L);
        when(folder.getUID(newMsg1)).thenReturn(11L);
        when(folder.getUID(newMsg2)).thenReturn(12L);
        when(newMsg1.isSet(Flags.Flag.SEEN)).thenReturn(false);
        when(newMsg2.isSet(Flags.Flag.SEEN)).thenReturn(false);

        List<UidMessage> arrived = state.fetchNewMessages(folder, true);
        assertEquals(2, arrived.size());
        assertSame(newMsg1, arrived.get(0).message());
        assertSame(newMsg2, arrived.get(1).message());

        // Checkpoint must NOT advance before processing completes
        assertEquals(10L, state.getLastSeenUid());

        // Simulate processing first message succeeding and second message failing
        state.markProcessed(arrived.get(0).uid());
        assertEquals(11L, state.getLastSeenUid());

        // Next sync resumes at UID 12 so the failed message is retried
        when(folder.getMessagesByUID(12L, UIDFolder.LASTUID)).thenReturn(new Message[] { newMsg2 });
        List<UidMessage> retried = state.fetchNewMessages(folder, true);
        assertEquals(1, retried.size());
        assertSame(newMsg2, retried.get(0).message());

        state.markProcessed(retried.get(0).uid());
        assertEquals(12L, state.getLastSeenUid());
    }

    @Test
    public void skipsAlreadySeenMessagesDuringIncrementalFetch() throws MessagingException {
        IMAPFolder folder = mock(IMAPFolder.class);
        when(folder.getFullName()).thenReturn("INBOX");
        when(folder.getUIDValidity()).thenReturn(100L);
        when(folder.getUIDNext()).thenReturn(11L);

        ImapFolderUidState state = new ImapFolderUidState();
        state.fetchNewMessages(folder, true);
        assertEquals(10L, state.getLastSeenUid());

        // UID 11 arrived already marked \Seen, UID 12 is unread
        Message readMsg = mock(Message.class);
        Message unreadMsg = mock(Message.class);
        when(folder.getMessageCount()).thenReturn(12);
        when(folder.getMessagesByUID(11L, UIDFolder.LASTUID)).thenReturn(new Message[] { readMsg, unreadMsg });
        when(folder.getUID(readMsg)).thenReturn(11L);
        when(folder.getUID(unreadMsg)).thenReturn(12L);
        when(readMsg.isSet(Flags.Flag.SEEN)).thenReturn(true);
        when(unreadMsg.isSet(Flags.Flag.SEEN)).thenReturn(false);

        List<UidMessage> arrived = state.fetchNewMessages(folder, true);
        assertEquals(1, arrived.size());
        assertSame(unreadMsg, arrived.get(0).message());
        // Cursor advanced past the skipped \Seen message (11), but not past unprocessed unread message (12)
        assertEquals(11L, state.getLastSeenUid());

        state.markProcessed(arrived.get(0).uid());
        assertEquals(12L, state.getLastSeenUid());
    }

    @Test
    public void doesNotSkipUnreadWhenSkipUnreadIsFalse() throws MessagingException {
        IMAPFolder folder = mock(IMAPFolder.class);
        when(folder.getFullName()).thenReturn("INBOX");
        when(folder.getUIDValidity()).thenReturn(100L);
        when(folder.getUIDNext()).thenReturn(6L);

        Message existingUnread = mock(Message.class);
        when(folder.search(any(SearchTerm.class))).thenReturn(new Message[] { existingUnread });
        when(folder.getUID(existingUnread)).thenReturn(5L);

        ImapFolderUidState state = new ImapFolderUidState();
        List<UidMessage> initial = state.fetchNewMessages(folder, false);
        assertEquals(1, initial.size());
        assertSame(existingUnread, initial.get(0).message());
        // Checkpoint stays before UID 5 until marked processed
        assertEquals(4L, state.getLastSeenUid());

        state.markProcessed(initial.get(0).uid());
        assertEquals(5L, state.getLastSeenUid());
    }

    @Test
    public void uidValidityChangeResetsState() throws MessagingException {
        IMAPFolder folder = mock(IMAPFolder.class);
        when(folder.getFullName()).thenReturn("INBOX");
        when(folder.getUIDValidity()).thenReturn(100L);
        when(folder.getUIDNext()).thenReturn(50L);

        ImapFolderUidState state = new ImapFolderUidState();
        state.fetchNewMessages(folder, true);
        assertEquals(49L, state.getLastSeenUid());

        // Server changes UIDVALIDITY
        when(folder.getUIDValidity()).thenReturn(200L);
        when(folder.getUIDNext()).thenReturn(3L);

        List<UidMessage> afterReset = state.fetchNewMessages(folder, true);
        assertTrue(afterReset.isEmpty());
        assertEquals(200L, state.getUidValidity());
        assertEquals(2L, state.getLastSeenUid());
    }

    @Test
    public void uidValidityChangeRecoversAfterFailedLookup() throws MessagingException {
        IMAPFolder folder = mock(IMAPFolder.class);
        when(folder.getFullName()).thenReturn("INBOX");
        when(folder.getUIDValidity()).thenReturn(100L);
        when(folder.getUIDNext()).thenReturn(50L);

        ImapFolderUidState state = new ImapFolderUidState();
        state.fetchNewMessages(folder, true);
        assertEquals(100L, state.getUidValidity());
        assertEquals(49L, state.getLastSeenUid());

        // Server recreates mailbox with new UIDVALIDITY=200 and lower UIDs, but initial unread search fails
        Message newMsg = mock(Message.class);
        when(folder.getUIDValidity()).thenReturn(200L);
        when(folder.getUIDNext()).thenReturn(2L);
        when(folder.search(any(SearchTerm.class))).thenThrow(new MessagingException("Temporary error"))
                .thenReturn(new Message[] { newMsg });
        when(folder.getUID(newMsg)).thenReturn(1L);

        assertThrows(MessagingException.class, () -> state.fetchNewMessages(folder, false));
        // Previous validity and baseline must remain unchanged after failed lookup
        assertEquals(100L, state.getUidValidity());
        assertEquals(49L, state.getLastSeenUid());

        // Next sync re-runs initialization for UIDVALIDITY=200 and delivers UID 1
        List<UidMessage> recovered = state.fetchNewMessages(folder, false);
        assertEquals(1, recovered.size());
        assertSame(newMsg, recovered.get(0).message());
        assertEquals(200L, state.getUidValidity());
        assertEquals(0L, state.getLastSeenUid());

        state.markProcessed(recovered.get(0).uid());
        assertEquals(1L, state.getLastSeenUid());
    }

    @Test
    public void nonUidFolderFallsBackToUnseenSearch() throws MessagingException {
        Folder pop3Folder = mock(Folder.class);
        Message msg = mock(Message.class);
        when(pop3Folder.search(any(SearchTerm.class))).thenReturn(new Message[] { msg });

        ImapFolderUidState state = new ImapFolderUidState();
        List<UidMessage> result = state.fetchNewMessages(pop3Folder, true);
        assertEquals(1, result.size());
        assertEquals(ImapFolderUidState.NO_UID, result.get(0).uid());
        assertSame(msg, result.get(0).message());
    }
}
