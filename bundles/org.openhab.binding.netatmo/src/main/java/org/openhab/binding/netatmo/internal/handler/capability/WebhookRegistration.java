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

@NonNullByDefault
final class WebhookRegistration {
    private final CommonInterface handler;
    private @Nullable WebhookServlet servlet;

    WebhookRegistration(CommonInterface handler) {
        this.handler = handler;
    }

    void register() {
        if (servlet == null && handler.getAccountHandler() instanceof ApiBridgeHandler accountHandler
                && accountHandler.getWebhookServlet() instanceof WebhookServlet webhookServlet) {
            servlet = webhookServlet;
            webhookServlet.registerDataListener(handler);
        }
    }

    boolean isRegistered() {
        return servlet != null;
    }

    void unregister() {
        if (servlet instanceof WebhookServlet webhookServlet) {
            webhookServlet.unregisterDataListener(handler.getId());
            servlet = null;
        }
    }
}
