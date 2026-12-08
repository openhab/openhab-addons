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
package org.openhab.binding.homeassistant.internal.component;

import java.util.Map;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.openhab.binding.homeassistant.internal.ComponentChannelType;
import org.openhab.binding.homeassistant.internal.config.dto.EntityConfiguration;
import org.openhab.binding.mqtt.generic.values.TextValue;
import org.openhab.core.thing.type.AutoUpdatePolicy;

/**
 * An MQTT notify entity, following the https://www.home-assistant.io/integrations/notify.mqtt/ specification.
 *
 * @author Cody Cutrer - Initial contribution
 */
@NonNullByDefault
class Notify extends AbstractComponent<Notify.Configuration> {
    static final String MESSAGE_CHANNEL_ID = "message";

    public static class Configuration extends EntityConfiguration {
        public Configuration(Map<String, @Nullable Object> config) {
            super(config, "MQTT notify");
        }
    }

    Notify(ComponentFactory.ComponentContext componentContext) {
        super(componentContext, Configuration.class);

        buildChannel(MESSAGE_CHANNEL_ID, ComponentChannelType.STRING, new TextValue(), "Message",
                componentContext.getUpdateListener())
                .commandTopic(config.getString("command_topic"), config.getBoolean("retain"), config.getQos(),
                        config.getOptionalValue("command_template"))
                .withAutoUpdatePolicy(AutoUpdatePolicy.VETO).build();
        finalizeChannels();
    }
}
