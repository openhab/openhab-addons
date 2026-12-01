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
package org.openhab.binding.netatmo.internal.handler.capability;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.openhab.binding.netatmo.internal.handler.ApiBridgeHandler;
import org.openhab.binding.netatmo.internal.handler.CommonInterface;
import org.openhab.binding.netatmo.internal.servlet.WebhookServlet;

/**
 * {@link WebhookListenerCapability} registers Things for push updates wia
 * webhooks
 *
 * @author Gaël L'hopital - Initial contribution
 *
 */
@NonNullByDefault
public class WebhookListenerCapability extends Capability {
    private @Nullable WebhookServlet servlet;

    public WebhookListenerCapability(CommonInterface handler) {
        super(handler);
    }

    @Override
    protected void internalSetNewData(Object newData) {
        register();
    }

    public void register() {
        if (servlet == null && handler.getAccountHandler() instanceof ApiBridgeHandler accountHandler
                && accountHandler.getWebhookServlet() instanceof WebhookServlet webhookServlet) {
            webhookServlet.registerDataListener(handler);
            servlet = webhookServlet;
        }
    }

    @Override
    public boolean inPushMode() {
        return servlet != null;
    }

    @Override
    public void dispose() {
        if (servlet instanceof WebhookServlet local) {
            local.unregisterDataListener(handler.getId());
            servlet = null;
        }
        super.dispose();
    }
}
