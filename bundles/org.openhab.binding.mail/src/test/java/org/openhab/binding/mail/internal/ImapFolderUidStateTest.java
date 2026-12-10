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

import javax.mail.Folder;
import javax.mail.Message;
import javax.mail.MessagingException;
import javax.mail.UIDFolder;
import javax.mail.search.SearchTerm;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.junit.jupiter.api.Test;

import com.sun.mail.imap.IMAPFolder;

/**
 * Unit tests for {@link ImapFolderUidState}.
 *
 * @author Pauli Anttila - Initial contribution
 */
@NonNullByDefault
public class ImapFolderUidStateTest {

    @Test
    public void skipUnreadSkipsExistingMessagesAndFetchesOnlyNewOnes() throws MessagingException {
        IMAPFolder folder = mock(IMAPFolder.class);
        when(folder.getFullName()).thenReturn("INBOX");
        when(folder.getUIDValidity()).thenReturn(100L);
        when(folder.getUIDNext()).thenReturn(11L);

        ImapFolderUidState state = new ImapFolderUidState();

        // First sync skips existing unread (UIDs 1..10)
        Message[] initial = state.fetchNewMessages(folder, true);
        assertEquals(0, initial.length);
        assertTrue(state.isInitialized());
        assertEquals(10L, state.getLastSeenUid());

        // New message arrives with UID 11 while getUIDNext() stays stale at 11 (as in JavaMail IMAPFolder during IDLE);
        // also simulate RFC 3501 server returning UID 10 alongside UID 11
        Message oldMsg = mock(Message.class);
        Message newMsg = mock(Message.class);
        when(folder.getMessageCount()).thenReturn(11);
        when(folder.getMessagesByUID(11L, UIDFolder.LASTUID)).thenReturn(new Message[] { oldMsg, newMsg });
        when(folder.getUID(oldMsg)).thenReturn(10L);
        when(folder.getUID(newMsg)).thenReturn(11L);

        Message[] arrived = state.fetchNewMessages(folder, true);
        assertEquals(1, arrived.length);
        assertSame(newMsg, arrived[0]);
        assertEquals(11L, state.getLastSeenUid());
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
        Message[] initial = state.fetchNewMessages(folder, false);
        assertEquals(1, initial.length);
        assertSame(existingUnread, initial[0]);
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

        Message[] afterReset = state.fetchNewMessages(folder, true);
        assertEquals(0, afterReset.length);
        assertEquals(200L, state.getUidValidity());
        assertEquals(2L, state.getLastSeenUid());
    }

    @Test
    public void nonUidFolderFallsBackToUnseenSearch() throws MessagingException {
        Folder pop3Folder = mock(Folder.class);
        Message msg = mock(Message.class);
        when(pop3Folder.search(any(SearchTerm.class))).thenReturn(new Message[] { msg });

        ImapFolderUidState state = new ImapFolderUidState();
        Message[] result = state.fetchNewMessages(pop3Folder, true);
        assertEquals(1, result.length);
        assertSame(msg, result[0]);
    }
}
