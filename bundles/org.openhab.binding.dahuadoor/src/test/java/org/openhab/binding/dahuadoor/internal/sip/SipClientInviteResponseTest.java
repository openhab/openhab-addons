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

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

import java.util.List;

import javax.sip.Dialog;
import javax.sip.RequestEvent;
import javax.sip.ServerTransaction;
import javax.sip.SipFactory;
import javax.sip.SipProvider;
import javax.sip.SipStack;
import javax.sip.header.ToHeader;
import javax.sip.header.UserAgentHeader;
import javax.sip.message.Request;
import javax.sip.message.Response;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.MockedStatic;

import gov.nist.javax.sip.address.AddressFactoryImpl;
import gov.nist.javax.sip.header.HeaderFactoryImpl;
import gov.nist.javax.sip.message.MessageFactoryImpl;

/**
 * Unit tests for the responses of {@link SipClient} to an incoming call.
 *
 * @author Robert Danzmayr - Initial contribution
 */
@NonNullByDefault
class SipClientInviteResponseTest {

    private static final String LOCALHOST = "127.0.0.1";

    private final ServerTransaction transaction = mock(ServerTransaction.class);
    private @NonNullByDefault({}) SipClient client;

    @BeforeEach
    void setUp() throws Exception {
        SipStack stack = mock(SipStack.class);
        when(stack.createSipProvider(any())).thenReturn(mock(SipProvider.class));
        SipFactory sipFactory = mock(SipFactory.class);
        when(sipFactory.createSipStack(any())).thenReturn(stack);
        when(sipFactory.createHeaderFactory()).thenReturn(new HeaderFactoryImpl());
        when(sipFactory.createAddressFactory()).thenReturn(new AddressFactoryImpl());
        when(sipFactory.createMessageFactory()).thenReturn(new MessageFactoryImpl());

        try (MockedStatic<SipFactory> factories = mockStatic(SipFactory.class)) {
            factories.when(SipFactory::getInstance).thenReturn(sipFactory);
            client = new SipClient(LOCALHOST, "9901#1", "user", "password", 5060, LOCALHOST, "VDP", 0, null,
                    mock(SipEventListener.class), message -> {
                    });
        }
    }

    @AfterEach
    void tearDown() {
        client.dispose();
    }

    @Test
    void ringingAndOkHaveSameToTagAndIdentifyAsVth() throws Exception {
        receiveInvite("first-call@vto");
        assertTrue(client.sendOkResponse());

        List<Response> responses = sentResponses();
        assertEquals(List.of(Response.TRYING, Response.RINGING, Response.OK),
                responses.stream().map(Response::getStatusCode).toList());
        assertNull(toTag(responses.get(0)));
        assertNotNull(toTag(responses.get(1)));
        assertEquals(toTag(responses.get(1)), toTag(responses.get(2)));
        assertEquals("openHAB VTH", userAgent(responses.get(1)));
        assertEquals("openHAB VTH", userAgent(responses.get(2)));
    }

    @Test
    void ringingAndBusyHereHaveSameToTag() throws Exception {
        receiveInvite("first-call@vto");
        assertTrue(client.sendBye());

        List<Response> responses = sentResponses();
        assertEquals(Response.BUSY_HERE, responses.get(2).getStatusCode());
        assertNotNull(toTag(responses.get(1)));
        assertEquals(toTag(responses.get(1)), toTag(responses.get(2)));
    }

    @Test
    void newCallGetsNewToTag() throws Exception {
        receiveInvite("first-call@vto");
        assertTrue(client.sendBye());
        receiveInvite("second-call@vto");

        List<Response> responses = sentResponses();
        assertEquals(Response.RINGING, responses.get(4).getStatusCode());
        assertNotEquals(toTag(responses.get(1)), toTag(responses.get(4)));
    }

    private List<Response> sentResponses() throws Exception {
        ArgumentCaptor<Response> captor = ArgumentCaptor.forClass(Response.class);
        verify(transaction, atLeastOnce()).sendResponse(captor.capture());
        return captor.getAllValues();
    }

    private @Nullable String toTag(Response response) {
        return ((ToHeader) response.getHeader(ToHeader.NAME)).getTag();
    }

    private String userAgent(Response response) {
        return response.getHeader(UserAgentHeader.NAME).toString().replaceFirst("^User-Agent: ", "").trim();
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
        client.processRequest(new RequestEvent(this, transaction, mock(Dialog.class), invite));
        assertEquals("RINGING", client.getCallState());
    }
}
