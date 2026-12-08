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

import java.util.Base64;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.openhab.binding.mqtt.generic.values.ImageValue;
import org.openhab.core.library.types.RawType;
import org.openhab.core.types.UnDefType;

/**
 * Decodes MQTT image payloads and uses the configured MIME type when present.
 *
 * @author Cody Cutrer - Initial contribution
 */
@NonNullByDefault
final class ImagePayloadValue extends ImageValue {
    private final boolean base64;
    private final @Nullable String contentType;

    ImagePayloadValue(@Nullable String imageEncoding, @Nullable String contentType) {
        this.base64 = "b64".equals(imageEncoding);
        this.contentType = contentType;
    }

    @Override
    public void update(byte[] payload) {
        if (base64) {
            try {
                payload = Base64.getMimeDecoder().decode(payload);
            } catch (IllegalArgumentException e) {
                update(UnDefType.UNDEF);
                return;
            }
        }
        String mimeType = contentType;
        if (mimeType == null) {
            super.update(payload);
        } else {
            update(new RawType(payload, mimeType));
        }
    }
}
