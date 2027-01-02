/*
 * Copyright (c) 2010-2027 Contributors to the openHAB project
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
package org.openhab.voice.openaitts.internal;

import java.net.URI;
import java.net.URISyntaxException;
import java.util.Set;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;

/**
 * @author Artur Fedjukevits - Initial contribution
 */
@NonNullByDefault
public class OpenAITTSConfiguration {

    static final String OPENAI_SPEECH_URL = "https://api.openai.com/v1/audio/speech";
    static final String OPENAI_CHAT_COMPLETIONS_URL = "https://api.openai.com/v1/chat/completions";
    private static final String OPENAI_HOST = "api.openai.com";
    private static final String OPENAI_SPEECH_PATH = "/v1/audio/speech";
    private static final String OPENAI_CHAT_COMPLETIONS_PATH = "/v1/chat/completions";
    static final String CHAT_MODEL = "gpt-audio-1.5";
    static final String SPEECH_MODEL = "tts-1";

    // OpenAI shuts these down on January 6, 2027 and has no successor on its speech endpoint
    private static final Set<String> RETIRED_OPENAI_MODELS = Set.of(SPEECH_MODEL, "tts-1-hd", "gpt-4o-mini-tts",
            "gpt-4o-mini-tts-2025-03-20", "gpt-4o-mini-tts-2025-12-15");

    public String apiKey = "";
    public String apiUrl = OPENAI_CHAT_COMPLETIONS_URL;
    public String availableVoices = "nova:en,alloy:en,ash:en,ballad:en,coral:en,sage:en,echo:en,fable:en,onyx:en,shimmer:en,verse:en";
    public String model = "";
    public Double speed = 1.0;
    public String instructions = "";

    /**
     * Sets the model if none is configured. Other servers know the model names of the speech endpoint, so the default
     * depends on the endpoint.
     */
    void setDefaultModel() {
        if (model.isBlank()) {
            model = usesChatCompletions() ? CHAT_MODEL : SPEECH_MODEL;
        }
    }

    /**
     * Moves a configuration that uses a retired OpenAI speech model to the chat completions endpoint. Other servers are
     * left as configured, because they can keep offering the speech endpoint under the same model names.
     *
     * @return true if the configuration was changed
     */
    boolean replaceRetiredOpenAIModel() {
        URI uri = parseApiUrl();
        if (uri == null || !isOpenAI(uri)) {
            return false;
        }
        boolean speechUrl = OPENAI_SPEECH_PATH.equals(uri.getPath());
        if (!speechUrl && !OPENAI_CHAT_COMPLETIONS_PATH.equals(uri.getPath())) {
            return false;
        }
        if (RETIRED_OPENAI_MODELS.contains(model) || (speechUrl && CHAT_MODEL.equals(model))) {
            if (speechUrl) {
                apiUrl = OPENAI_CHAT_COMPLETIONS_URL;
            }
            model = CHAT_MODEL;
            return true;
        }
        return false;
    }

    /**
     * Tells whether the API URL is OpenAI's own API.
     */
    boolean usesOpenAI() {
        URI uri = parseApiUrl();
        return uri != null && isOpenAI(uri);
    }

    /**
     * Picks the request format from the path of the API URL, so a query string does not change it.
     */
    boolean usesChatCompletions() {
        URI uri = parseApiUrl();
        String path = uri == null ? null : uri.getPath();
        return path != null && path.endsWith("/chat/completions");
    }

    private @Nullable URI parseApiUrl() {
        try {
            return new URI(apiUrl.trim());
        } catch (URISyntaxException e) {
            return null;
        }
    }

    private static boolean isOpenAI(URI uri) {
        return "https".equalsIgnoreCase(uri.getScheme()) && OPENAI_HOST.equalsIgnoreCase(uri.getHost())
                && (uri.getPort() == -1 || uri.getPort() == 443);
    }
}
