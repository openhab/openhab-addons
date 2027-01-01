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
package org.openhab.binding.dahuadoor.internal.sip;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import javax.sip.ClientTransaction;
import javax.sip.Dialog;
import javax.sip.DialogTerminatedEvent;
import javax.sip.RequestEvent;
import javax.sip.ResponseEvent;
import javax.sip.ServerTransaction;
import javax.sip.SipFactory;
import javax.sip.SipProvider;
import javax.sip.SipStack;
import javax.sip.header.CallIdHeader;
import javax.sip.message.Request;
import javax.sip.message.Response;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;

import gov.nist.javax.sip.address.AddressFactoryImpl;
import gov.nist.javax.sip.header.HeaderFactoryImpl;
import gov.nist.javax.sip.message.MessageFactoryImpl;

/**
 * Unit tests for {@link SipClient}.
 *
 * @author Robert Danzmayr - Initial contribution
 */
@NonNullByDefault
class SipClientTest {

    private static final String LOCALHOST = "127.0.0.1";
    private static final String FIRST_CALL_ID = "first-call@vto";
    private static final String OUTGOING_CALL_ID = "outgoing-call@openhab";
    private static final String SECOND_CALL_ID = "second-call@vto";

    private final SipEventListener listener = mock(SipEventListener.class);
    private @NonNullByDefault({}) SipClient client;

    @BeforeEach
    void setUp() throws Exception {
        CallIdHeader outgoingCallId = callIdHeader(OUTGOING_CALL_ID);
        SipProvider provider = mock(SipProvider.class);
        when(provider.getNewCallId()).thenReturn(outgoingCallId);
        when(provider.getNewClientTransaction(any())).thenReturn(mock(ClientTransaction.class));
        SipStack stack = mock(SipStack.class);
        when(stack.createSipProvider(any())).thenReturn(provider);
        SipFactory sipFactory = mock(SipFactory.class);
        when(sipFactory.createSipStack(any())).thenReturn(stack);
        when(sipFactory.createHeaderFactory()).thenReturn(new HeaderFactoryImpl());
        when(sipFactory.createAddressFactory()).thenReturn(new AddressFactoryImpl());
        when(sipFactory.createMessageFactory()).thenReturn(new MessageFactoryImpl());

        try (MockedStatic<SipFactory> factories = mockStatic(SipFactory.class)) {
            factories.when(SipFactory::getInstance).thenReturn(sipFactory);
            client = new SipClient(LOCALHOST, "9901#1", "user", "password", 5060, LOCALHOST, "VDP", 0, null, listener,
                    message -> {
                    });
        }
    }

    @AfterEach
    void tearDown() {
        client.dispose();
    }

    @Test
    void lateTerminationOfRejectedCallDoesNotEndOutgoingCall() throws Exception {
        receiveInvite(FIRST_CALL_ID);
        assertTrue(client.sendBye());
        assertTrue(client.sendInvite("8001"));
        clearInvocations(listener);

        client.processDialogTerminated(dialogTerminated(FIRST_CALL_ID));

        assertEquals("OUTGOING_RINGING", client.getCallState());
        verify(listener, never()).onCallEnded();
    }

    @Test
    void lateTerminationOfRejectedCallDoesNotEndIncomingCall() throws Exception {
        receiveInvite(FIRST_CALL_ID);
        assertTrue(client.sendBye());
        receiveInvite(SECOND_CALL_ID);
        clearInvocations(listener);

        client.processDialogTerminated(dialogTerminated(FIRST_CALL_ID));

        assertEquals("RINGING", client.getCallState());
        verify(listener, never()).onCallEnded();
    }

    @Test
    void terminationOfCurrentCallEndsCall() throws Exception {
        receiveInvite(FIRST_CALL_ID);

        client.processDialogTerminated(dialogTerminated(FIRST_CALL_ID));

        assertEquals("IDLE", client.getCallState());
        verify(listener).onCallEnded();
    }

    @Test
    void terminationOfOverlappingIncomingCallDoesNotEndAnsweredOutgoingCall() throws Exception {
        assertTrue(client.sendInvite("8001"));
        receiveInvite(FIRST_CALL_ID);
        answerOutgoingCall();
        clearInvocations(listener);

        client.processDialogTerminated(dialogTerminated(FIRST_CALL_ID));

        assertEquals("ACTIVE", client.getCallState());
        verify(listener, never()).onCallEnded();
    }

    @Test
    void terminationOfAnsweredOutgoingCallEndsCallAfterOverlappingIncomingCall() throws Exception {
        assertTrue(client.sendInvite("8001"));
        receiveInvite(FIRST_CALL_ID);
        answerOutgoingCall();
        clearInvocations(listener);

        client.processDialogTerminated(dialogTerminated(OUTGOING_CALL_ID));

        assertEquals("IDLE", client.getCallState());
        verify(listener).onCallEnded();
    }

    private void answerOutgoingCall() throws Exception {
        String message = """
                SIP/2.0 200 OK
                Via: SIP/2.0/UDP 127.0.0.1:5060;branch=z9hG4bK-outgoing
                From: <sip:9901%%231@127.0.0.1>;tag=openhab
                To: <sip:8001@127.0.0.1>;tag=vto
                Call-ID: %s
                CSeq: 1 INVITE
                Content-Length: 0

                """.formatted(OUTGOING_CALL_ID);
        Response ok = new MessageFactoryImpl().createResponse(message.replace("\n", "\r\n"));
        client.processResponse(new ResponseEvent(this, mock(ClientTransaction.class), dialog(OUTGOING_CALL_ID), ok));
        assertEquals("ACTIVE", client.getCallState());
    }

    private void receiveInvite(String callId) throws Exception {
        String message = """
                INVITE sip:9901%%231@127.0.0.1 SIP/2.0
                Via: SIP/2.0/UDP 127.0.0.1:5060;branch=z9hG4bK-test
                From: <sip:8001@127.0.0.1>;tag=vto
                To: <sip:9901%%231@127.0.0.1>
                Call-ID: %s
                CSeq: 1 INVITE
                Max-Forwards: 70
                Content-Length: 0

                """.formatted(callId);
        Request invite = new MessageFactoryImpl().createRequest(message.replace("\n", "\r\n"));
        ServerTransaction transaction = mock(ServerTransaction.class);
        client.processRequest(new RequestEvent(this, transaction, mock(Dialog.class), invite));
        assertEquals("RINGING", client.getCallState());
    }

    private DialogTerminatedEvent dialogTerminated(String callId) {
        return new DialogTerminatedEvent(this, dialog(callId));
    }

    private Dialog dialog(String callId) {
        CallIdHeader callIdHeader = callIdHeader(callId);
        Dialog dialog = mock(Dialog.class);
        when(dialog.getCallId()).thenReturn(callIdHeader);
        return dialog;
    }

    private CallIdHeader callIdHeader(String callId) {
        CallIdHeader callIdHeader = mock(CallIdHeader.class);
        when(callIdHeader.getCallId()).thenReturn(callId);
        return callIdHeader;
    }
}
