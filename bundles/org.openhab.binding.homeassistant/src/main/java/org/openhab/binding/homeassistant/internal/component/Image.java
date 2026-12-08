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
import org.openhab.binding.homeassistant.internal.ImageDownload;
import org.openhab.binding.homeassistant.internal.config.dto.EntityConfiguration;
import org.openhab.binding.mqtt.generic.values.ImageValue;
import org.openhab.binding.mqtt.generic.values.TextValue;

/**
 * A Home Assistant MQTT image entity, with either an image payload or an image URL.
 *
 * @author Cody Cutrer - Initial contribution
 */
@NonNullByDefault
class Image extends AbstractComponent<Image.Configuration> {
    static final String IMAGE_CHANNEL_ID = "image";
    static final String URL_CHANNEL_ID = "url";

    static class Configuration extends EntityConfiguration {
        Configuration(Map<String, @Nullable Object> config) {
            super(config, "MQTT Image");
        }
    }

    Image(ComponentFactory.ComponentContext componentContext) {
        super(componentContext, new Configuration(componentContext.getDiscoveryPayload()));

        String urlTopic = config.getOptionalString("url_topic");
        if (urlTopic != null) {
            ImageDownload imageDownload = componentContext.getImageDownload();
            org.graalvm.polyglot.Value template = config.getOptionalValue("url_template");
            buildChannel(URL_CHANNEL_ID, ComponentChannelType.STRING, new TextValue(), "Image URL",
                    componentContext.getUpdateListener()).stateTopic(urlTopic, template)
                    .isAdvanced(imageDownload != null).build();
            if (imageDownload != null) {
                buildChannel(IMAGE_CHANNEL_ID, ComponentChannelType.IMAGE, new ImageValue(), "Image",
                        componentContext.getUpdateListener()).stateTopic(urlTopic, template)
                        .withImageDownload(imageDownload).build();
            }
        } else {
            String contentType = config.getOptionalString("content_type");
            buildChannel(IMAGE_CHANNEL_ID, ComponentChannelType.IMAGE,
                    new ImagePayloadValue(config.getOptionalString("image_encoding"),
                            contentType == null ? "image/jpeg" : contentType),
                    "Image", componentContext.getUpdateListener()).stateTopic(config.getString("image_topic")).build();
        }
        // Keep the URL channel UID stable when the download setting changes.
        finalizeChannels(urlTopic != null);
    }
}
