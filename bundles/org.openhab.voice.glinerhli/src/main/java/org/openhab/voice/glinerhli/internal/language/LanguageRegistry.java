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
package org.openhab.voice.glinerhli.internal.language;

import java.util.Locale;
import java.util.Map;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import org.eclipse.jdt.annotation.NonNullByDefault;

/**
 * Registry of supported {@link LanguageSupport} implementations, keyed by ISO language code.
 *
 * @author Florian Hotze - Initial contribution
 */
@NonNullByDefault
public final class LanguageRegistry {

    private static final LanguageSupport DEFAULT_LANGUAGE = new EnglishLanguageSupport();
    private static final Map<String, LanguageSupport> BY_LANGUAGE = Stream
            .of(DEFAULT_LANGUAGE, new GermanLanguageSupport())
            .collect(Collectors.toUnmodifiableMap(lang -> lang.locale().getLanguage(), lang -> lang));

    private LanguageRegistry() {
    }

    /**
     * Returns the locale to interpret and index in for the given system locale: the system locale if it is supported,
     * otherwise English.
     */
    public static Locale effectiveLocale(Locale systemLocale) {
        return BY_LANGUAGE.containsKey(systemLocale.getLanguage()) ? systemLocale : Locale.ENGLISH;
    }

    public static LanguageSupport forLocale(Locale locale) {
        return BY_LANGUAGE.getOrDefault(locale.getLanguage(), DEFAULT_LANGUAGE);
    }
}
