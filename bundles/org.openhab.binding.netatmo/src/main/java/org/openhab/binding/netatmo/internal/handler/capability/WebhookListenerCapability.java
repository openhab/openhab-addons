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

import java.util.Objects;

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
    protected void afterNewData(Object newData) {
        register();
    }

    public synchronized void register() {
        WebhookServlet currentServlet = (handler.getAccountHandler() instanceof ApiBridgeHandler accountHandler
                && accountHandler.getWebhookServlet() instanceof WebhookServlet webhookServlet) ? webhookServlet : null;
        if (!Objects.equals(currentServlet, servlet)) {
            unregister();
            servlet = currentServlet;
            if (currentServlet != null) {
                currentServlet.registerDataListener(handler);
            }
        }
    }

    @Override
    public synchronized boolean inPushMode() {
        if (servlet instanceof WebhookServlet local) {
            return local.hookInstalled();
        }
        return false;
    }

    @Override
    public synchronized void dispose() {
        unregister();
        super.dispose();
    }

    private void unregister() {
        if (servlet instanceof WebhookServlet local) {
            local.unregisterDataListener(handler.getId());
            servlet = null;
        }
    }
}
