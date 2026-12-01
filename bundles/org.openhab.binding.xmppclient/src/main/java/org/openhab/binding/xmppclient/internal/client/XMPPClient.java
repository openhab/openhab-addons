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
package org.openhab.binding.xmppclient.internal.client;

import java.io.BufferedInputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLConnection;
import java.util.HashSet;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.jivesoftware.smack.AbstractXMPPConnection;
import org.jivesoftware.smack.ConnectionConfiguration.SecurityMode;
import org.jivesoftware.smack.ConnectionListener;
import org.jivesoftware.smack.ReconnectionManager;
import org.jivesoftware.smack.SmackException;
import org.jivesoftware.smack.XMPPConnection;
import org.jivesoftware.smack.XMPPException;
import org.jivesoftware.smack.chat2.Chat;
import org.jivesoftware.smack.chat2.ChatManager;
import org.jivesoftware.smack.chat2.IncomingChatMessageListener;
import org.jivesoftware.smack.packet.Message;
import org.jivesoftware.smack.sasl.SASLMechanism;
import org.jivesoftware.smack.sasl.core.SCRAMSHA1Mechanism;
import org.jivesoftware.smack.tcp.XMPPTCPConnection;
import org.jivesoftware.smack.tcp.XMPPTCPConnectionConfiguration;
import org.jivesoftware.smackx.disco.ServiceDiscoveryManager;
import org.jivesoftware.smackx.disco.packet.DiscoverInfo.Identity;
import org.jivesoftware.smackx.httpfileupload.HttpFileUploadManager;
import org.jivesoftware.smackx.httpfileupload.element.Slot;
import org.jivesoftware.smackx.muc.MultiUserChat;
import org.jivesoftware.smackx.muc.MultiUserChatManager;
import org.jxmpp.jid.EntityBareJid;
import org.jxmpp.jid.impl.JidCreate;
import org.jxmpp.jid.parts.Resourcepart;
import org.jxmpp.stringprep.XmppStringprepException;
import org.openhab.binding.xmppclient.internal.handler.XMPPClientMessageSubscriber;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The {@link XMPPClient} is lib for handling XMPP connection and messaging
 *
 * @author Pavel Gololobov - Initial contribution
 * @author Leo Siepel - Add reconnection logic
 * @author Chaz Kettleson - Add group image publish
 */
@NonNullByDefault
public class XMPPClient implements IncomingChatMessageListener, ConnectionListener {
    private final Logger logger = LoggerFactory.getLogger(XMPPClient.class);
    private @Nullable AbstractXMPPConnection connection;
    private @Nullable ChatManager chatManager;
    private @Nullable MultiUserChatManager multiUserChatManager;
    private @Nullable HttpFileUploadManager httpFileUploadManager;
    private Set<XMPPClientMessageSubscriber> subscribers = new HashSet<>();
    private final XMPPClientEventlistener eventListener;
    private String nickname = "";

    public XMPPClient(XMPPClientEventlistener eventListener) {
        this.eventListener = eventListener;
    }

    public void subscribe(XMPPClientMessageSubscriber channel) {
        logger.debug("Channel {} subscribed", channel.getName());
        subscribers.add(channel);
    }

    public void unsubscribe(XMPPClientMessageSubscriber channel) {
        logger.debug("Channel {} unsubscribed", channel.getName());
        subscribers.remove(channel);
    }

    public void connect(String host, Integer port, String login, String nick, String domain, String password,
            SecurityMode securityMode) throws XMPPClientConfigException, XMPPClientException {
        disconnect();
        String serverHost = domain;
        if (!host.isBlank()) {
            serverHost = host;
        }

        if (!nick.isBlank()) {
            nickname = nick;
        } else {
            nickname = login;
        }

        XMPPTCPConnectionConfiguration config;

        try {
            var configBuilder = XMPPTCPConnectionConfiguration.builder() //
                    .setHost(serverHost) //
                    .setPort(port) //
                    .setUsernameAndPassword(login, password) //
                    .setXmppDomain(domain) //
                    .setSecurityMode(securityMode) //
                    .addEnabledSaslMechanism(SCRAMSHA1Mechanism.NAME);

            if (securityMode == SecurityMode.required) {
                configBuilder.addEnabledSaslMechanism(SASLMechanism.PLAIN);
            }

            config = configBuilder.build();
        } catch (XmppStringprepException e) {
            throw new XMPPClientConfigException(Objects.requireNonNullElse(e.getMessage(), "Unknown error message"));
        }

        AbstractXMPPConnection connectionLocal = new XMPPTCPConnection(config);
        connection = connectionLocal;
        connectionLocal.addConnectionListener(this);

        ReconnectionManager reconnectionManager = ReconnectionManager.getInstanceFor(connectionLocal);
        reconnectionManager.enableAutomaticReconnection();

        Identity identity = new Identity("client", "openHAB", "bot");
        ServiceDiscoveryManager sdm = ServiceDiscoveryManager.getInstanceFor(connection);
        sdm.setIdentity(identity);

        try {
            connectionLocal.connect().login();
        } catch (InterruptedException | XMPPException | SmackException | IOException | IllegalStateException e) {
            throw new XMPPClientException(Objects.requireNonNullElse(e.getMessage(), "Unknown error message"),
                    e.getCause());
        }

        ChatManager chatManager = ChatManager.getInstanceFor(connection);
        chatManager.addIncomingListener(this);
        this.chatManager = chatManager;

        MultiUserChatManager multiUserChatManager = MultiUserChatManager.getInstanceFor(connection);
        multiUserChatManager.setAutoJoinOnReconnect(true);
        this.multiUserChatManager = multiUserChatManager;
    }

    public void disconnect() {
        AbstractXMPPConnection connection = this.connection;
        if (connection != null) {
            connection.disconnect();
        }
    }

    public void sendMessage(String to, String message) {
        if (connection == null) {
            eventListener.onErrorEvent("XMPP connection is null");
            return;
        }

        ChatManager chatManager = this.chatManager;
        if (chatManager == null) {
            eventListener.onErrorEvent("XMPP chatManager is null");
            return;
        }
        try {
            EntityBareJid jid = JidCreate.entityBareFrom(to);
            Chat chat = chatManager.chatWith(jid);
            chat.send(message);
        } catch (XmppStringprepException | SmackException.NotConnectedException | InterruptedException e) {
            logger.warn("XMPP message sending error", e);
        }
    }

    public void sendGroupMessage(String to, String message) {
        if (connection == null) {
            eventListener.onErrorEvent("XMPP connection is null");
            return;
        }

        MultiUserChatManager chatManager = this.multiUserChatManager;
        if (chatManager == null) {
            eventListener.onErrorEvent("XMPP chatManager is null");
            return;
        }
        try {
            EntityBareJid jid = JidCreate.entityBareFrom(to);
            MultiUserChat chat = chatManager.getMultiUserChat(jid);

            if (!chat.isJoined()) {
                chat.join(Resourcepart.from(nickname));
            }

            chat.sendMessage(message);
        } catch (XmppStringprepException | SmackException.NotConnectedException | InterruptedException e) {
            logger.warn("XMPP message sending error", e);
        } catch (SmackException | XMPPException e) {
            logger.warn("XMPP message group join error", e);
        }
    }

    public void sendImageByHTTP(String to, String filename) {
        if (connection == null || !connection.isAuthenticated()) {
            logger.warn("XMPP connection is null or not authenticated");
            return;
        }

        ChatManager chatManager = this.chatManager;
        if (chatManager == null) {
            eventListener.onErrorEvent("XMPP chatManager is null");
            return;
        }

        File file = new File(filename);
        if (!file.isFile() || !file.canRead()) {
            logger.warn("XMPP image file does not exist or is not readable: {}", filename);
            return;
        }

        URL url = uploadFile(file);
        if (url == null) {
            return;
        }

        try {
            EntityBareJid jid = JidCreate.entityBareFrom(to);

            Message message = connection.getStanzaFactory().buildMessageStanza() //
                    .to(jid) //
                    .ofType(Message.Type.chat) //
                    .setBody(url.toString()) //
                    .addExtension(new OobExtension(url.toString(), file.getName())) //
                    .build();

            chatManager.chatWith(jid).send(message);
        } catch (XmppStringprepException | SmackException.NotConnectedException | InterruptedException e) {
            logger.warn("XMPP image sending error", e);
        }
    }

    public void sendGroupImageByHTTP(String to, String filename) {
        if (connection == null || !connection.isAuthenticated()) {
            logger.warn("XMPP connection is null or not authenticated");
            return;
        }

        MultiUserChatManager chatManager = this.multiUserChatManager;
        if (chatManager == null) {
            eventListener.onErrorEvent("XMPP multiUserChatManager is null");
            return;
        }

        File file = new File(filename);
        if (!file.isFile() || !file.canRead()) {
            logger.warn("XMPP image file does not exist or is not readable: {}", filename);
            return;
        }

        try {
            EntityBareJid jid = JidCreate.entityBareFrom(to);
            MultiUserChat chat = chatManager.getMultiUserChat(jid);

            if (!chat.isJoined()) {
                chat.join(Resourcepart.from(nickname));
            }

            URL url = uploadFile(file);
            if (url == null) {
                return;
            }

            chat.sendMessage(chat.buildMessage() //
                    .setBody(url.toString()) //
                    .addExtension(new OobExtension(url.toString(), file.getName())));
        } catch (XmppStringprepException | SmackException.NotConnectedException | InterruptedException e) {
            logger.warn("XMPP group image sending error", e);
        } catch (SmackException | XMPPException e) {
            logger.warn("XMPP group image join or sending error", e);
        }
    }

    private @Nullable URL uploadFile(File file) {
        HttpFileUploadManager uploadManager = httpFileUploadManager;
        if (uploadManager == null) {
            httpFileUploadManager = uploadManager = HttpFileUploadManager.getInstanceFor(connection);
        }

        if (uploadManager == null) {
            logger.warn("XMPP HttpFileUploadManager is null");
            return null;
        }

        try {
            // Force discovery instead of assuming it already happened
            if (!uploadManager.isUploadServiceDiscovered()) {
                boolean discovered = uploadManager.discoverUploadService();
                logger.debug("XMPP HTTP upload discovered: {}", discovered);
            }

            if (!uploadManager.isUploadServiceDiscovered()) {
                logger.warn("XMPP server does not provide XEP-0363 HTTP File Upload");
                return null;
            }

            logger.debug("XMPP HTTP upload service: {}", uploadManager.getDefaultUploadService());

            String contentType = URLConnection.guessContentTypeFromName(file.getName());
            if (contentType == null) {
                contentType = "application/octet-stream";
            }

            Slot slot = uploadManager.requestSlot(file.getName(), file.length(), contentType);
            HttpURLConnection http = (HttpURLConnection) slot.getPutUrl().openConnection();

            try {
                http.setRequestMethod("PUT");
                http.setDoOutput(true);
                http.setUseCaches(false);
                http.setFixedLengthStreamingMode(file.length());

                for (Map.Entry<String, String> header : slot.getHeaders().entrySet()) {
                    http.setRequestProperty(header.getKey(), header.getValue());
                }

                http.setRequestProperty("Content-Type", contentType);

                try (InputStream input = new BufferedInputStream(new FileInputStream(file));
                        OutputStream output = http.getOutputStream()) {
                    input.transferTo(output);
                }
                int responseCode = http.getResponseCode();
                if (responseCode < 200 || responseCode >= 300) {
                    logger.warn("XMPP HTTP upload failed: {} ({})", responseCode, http.getResponseMessage());
                    return null;
                }

                return slot.getGetUrl();
            } finally {
                http.disconnect();
            }
        } catch (XMPPException.XMPPErrorException e) {
            logger.warn("XMPP HTTP upload rejected by server: {}", e.getMessage(), e);
        } catch (SmackException.NoResponseException e) {
            logger.warn("XMPP HTTP upload timed out while discovering service or requesting slot", e);
        } catch (SmackException.NotConnectedException e) {
            logger.warn("XMPP HTTP upload failed because connection is not active", e);
        } catch (SmackException e) {
            logger.warn("XMPP HTTP upload failed: {}", e.getMessage(), e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            logger.warn("XMPP HTTP upload interrupted", e);
        } catch (IOException e) {
            logger.warn("XMPP HTTP upload I/O error", e);
        }

        return null;
    }

    @Override
    public void newIncomingMessage(@Nullable EntityBareJid from, @Nullable Message message, @Nullable Chat chat) {
        if (from == null || message == null || chat == null) {
            logger.debug("newIncomingMessage with atleast one null argument, should not happen");
            return;
        }

        logger.debug("XMPP {} says {}", from.asBareJid().toString(), message.getBody());
        for (XMPPClientMessageSubscriber subscriber : subscribers) {
            logger.debug("Push to subscriber {}", subscriber.getName());
            subscriber.processMessage(from.asBareJid().toString(), message.getBody());
        }
    }

    @Override
    public void connected(@Nullable XMPPConnection connection) {
        logger.debug("Connected to XMPP server.");
        eventListener.onAllOk();
    }

    @Override
    public void authenticated(@Nullable XMPPConnection connection, boolean resumed) {
        logger.debug("Authenticated to XMPP server.");
        eventListener.onAllOk();
    }

    @Override
    public void connectionClosed() {
        logger.debug("XMPP connection was closed.");
        eventListener.onErrorEvent("XMPP connection was closed.");
    }

    @Override
    public void connectionClosedOnError(@Nullable Exception e) {
        logger.debug("Connection to XMPP server was lost.");
        eventListener.onErrorEvent("XMPP connection was closed.");
    }
}
