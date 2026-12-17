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
package org.openhab.binding.icloud.internal.handler;

import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.text.MessageFormat;
import java.util.Properties;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.openhab.binding.icloud.internal.utilities.JsonUtils;

/**
 * Resolves a status description of the form {@code @text/key ["arg", ...]} against the default English texts, as the
 * framework does for the user interface. Nested {@code @text/} arguments are resolved too.
 *
 * @author Simon Spielmann - Initial contribution
 */
@NonNullByDefault
@SuppressWarnings("null")
public final class StatusTextResolver {

    private static final String PREFIX = "@text/";
    private static final Properties TEXTS = load();

    private StatusTextResolver() {
    }

    private static Properties load() {
        Properties properties = new Properties();
        try (InputStream in = StatusTextResolver.class.getResourceAsStream("/OH-INF/i18n/iCloud.properties")) {
            if (in == null) {
                throw new IllegalStateException("iCloud.properties not found");
            }
            properties.load(new InputStreamReader(in, StandardCharsets.UTF_8));
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
        return properties;
    }

    /** @return {@code true} if the default file has a text for the key */
    public static boolean hasKey(String key) {
        return TEXTS.containsKey(key);
    }

    /**
     * @param description description as the handler reports it
     * @return the English sentence, or the description itself if it is a literal
     */
    public static String resolve(String description) {
        if (!description.startsWith(PREFIX)) {
            return description;
        }
        String rest = description.substring(PREFIX.length());
        int space = rest.indexOf(' ');
        String key = space < 0 ? rest : rest.substring(0, space);
        String text = TEXTS.getProperty(key);
        if (text == null) {
            throw new IllegalArgumentException("No text for key " + key);
        }
        if (space < 0) {
            return text;
        }
        String[] args = JsonUtils.fromJson(rest.substring(space + 1), String[].class);
        Object[] resolved = new Object[args.length];
        for (int i = 0; i < args.length; i++) {
            resolved[i] = resolve(args[i]);
        }
        return MessageFormat.format(text, resolved);
    }
}
