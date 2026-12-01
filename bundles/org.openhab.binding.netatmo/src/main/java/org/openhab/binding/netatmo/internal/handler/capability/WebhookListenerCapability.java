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
import org.openhab.binding.netatmo.internal.handler.CommonInterface;

/** Registers non-security Things for push updates. */
@NonNullByDefault
public class WebhookListenerCapability extends Capability {
    private final WebhookRegistration webhookRegistration;

    public WebhookListenerCapability(CommonInterface handler) {
        super(handler);
        webhookRegistration = new WebhookRegistration(handler);
    }

    @Override
    protected void internalSetNewData(Object newData) {
        webhookRegistration.register();
    }

    @Override
    public void dispose() {
        webhookRegistration.unregister();
        super.dispose();
    }
}
