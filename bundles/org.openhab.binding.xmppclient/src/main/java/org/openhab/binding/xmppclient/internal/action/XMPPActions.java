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
package org.openhab.binding.xmppclient.internal.action;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.openhab.binding.xmppclient.internal.client.XMPPClient;
import org.openhab.binding.xmppclient.internal.handler.XMPPClientHandler;
import org.openhab.core.automation.annotation.ActionInput;
import org.openhab.core.automation.annotation.RuleAction;
import org.openhab.core.thing.binding.ThingActions;
import org.openhab.core.thing.binding.ThingActionsScope;
import org.openhab.core.thing.binding.ThingHandler;
import org.osgi.service.component.annotations.Component;
import org.osgi.service.component.annotations.ServiceScope;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * This is the automation engine action handler service for the publishXMPP action.
 *
 * @author Pavel Gololobov - Initial contribution
 * @author Chaz Kettleson - Add group image publish
 */
@Component(scope = ServiceScope.PROTOTYPE, service = XMPPActions.class)
@ThingActionsScope(name = "xmppclient")
@NonNullByDefault
public class XMPPActions implements ThingActions {
    private final Logger logger = LoggerFactory.getLogger(XMPPActions.class);
    private @Nullable XMPPClientHandler handler;

    @Override
    public void setThingHandler(@Nullable ThingHandler handler) {
        this.handler = (XMPPClientHandler) handler;
    }

    @Override
    public @Nullable ThingHandler getThingHandler() {
        return handler;
    }

    @RuleAction(label = "publish a message", description = "Publish a message using XMPP.")
    public void publishXMPP(@ActionInput(name = "to", label = "To", description = "Send to") @Nullable String to,
            @ActionInput(name = "text", label = "Text", description = "Message text") @Nullable String text) {
        XMPPClientHandler clientHandler = handler;
        if (clientHandler == null) {
            logger.warn("XMPP ThingHandler is null");
            return;
        }

        XMPPClient connection = clientHandler.getXMPPClient();
        if (to == null || text == null) {
            logger.warn("Skipping XMPP messaging to {} value {}", to, text);
            return;
        }
        connection.sendMessage(to, text);
    }

    @RuleAction(label = "publish a group message", description = "Publish a group message using XMPP.")
    public void publishGroupXMPP(@ActionInput(name = "to", label = "To", description = "Send to") @Nullable String to,
            @ActionInput(name = "text", label = "Text", description = "Message text") @Nullable String text) {
        XMPPClientHandler clientHandler = handler;
        if (clientHandler == null) {
            logger.warn("XMPP ThingHandler is null");
            return;
        }

        XMPPClient connection = clientHandler.getXMPPClient();
        if (to == null || text == null) {
            logger.warn("Skipping XMPP messaging to {} value {}", to, text);
            return;
        }
        connection.sendGroupMessage(to, text);
    }

    @RuleAction(label = "publish an image by HTTP", description = "Publish an image by HTTP using XMPP.")
    public void publishXMPPImageByHTTP(
            @ActionInput(name = "to", label = "To", description = "Send to") @Nullable String to,
            @ActionInput(name = "filename", label = "Filename", description = "Image Filename") @Nullable String filename) {
        XMPPClientHandler clientHandler = handler;
        if (clientHandler == null) {
            logger.warn("XMPP ThingHandler is null");
            return;
        }

        XMPPClient connection = clientHandler.getXMPPClient();
        if (to == null || filename == null) {
            logger.warn("Skipping XMPP messaging to {} value {}", to, filename);
            return;
        }
        connection.sendImageByHTTP(to, filename);
    }

    @RuleAction(label = "publish a group image by HTTP", description = "Publish an image to a group by HTTP using XMPP.")
    public void publishGroupXMPPImageByHTTP(
            @ActionInput(name = "to", label = "To", description = "Group JID") @Nullable String to,
            @ActionInput(name = "filename", label = "Filename", description = "Image Filename") @Nullable String filename) {
        XMPPClientHandler clientHandler = handler;
        if (clientHandler == null) {
            logger.warn("XMPP ThingHandler is null");
            return;
        }

        XMPPClient connection = clientHandler.getXMPPClient();
        if (to == null || filename == null) {
            logger.warn("Skipping XMPP messaging to {} value {}", to, filename);
            return;
        }
        connection.sendGroupImageByHTTP(to, filename);
    }

    public static void publishXMPP(ThingActions actions, @Nullable String to, @Nullable String text) {
        ((XMPPActions) actions).publishXMPP(to, text);
    }

    public static void publishGroupXMPP(ThingActions actions, @Nullable String to, @Nullable String text) {
        ((XMPPActions) actions).publishGroupXMPP(to, text);
    }

    public static void publishXMPPImageByHTTP(ThingActions actions, @Nullable String to, @Nullable String filename) {
        ((XMPPActions) actions).publishXMPPImageByHTTP(to, filename);
    }

    public static void publishGroupXMPPImageByHTTP(ThingActions actions, @Nullable String to,
            @Nullable String filename) {
        ((XMPPActions) actions).publishGroupXMPPImageByHTTP(to, filename);
    }
}
