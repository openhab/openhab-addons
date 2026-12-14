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
package org.openhab.voice.openaitts.internal;

import java.util.Set;

import org.eclipse.jdt.annotation.NonNullByDefault;

/**
 * @author Artur Fedjukevits - Initial contribution
 */
@NonNullByDefault
public class OpenAITTSConfiguration {

    static final String OPENAI_SPEECH_URL = "https://api.openai.com/v1/audio/speech";
    static final String OPENAI_CHAT_COMPLETIONS_URL = "https://api.openai.com/v1/chat/completions";
    static final String CHAT_MODEL = "gpt-audio-1.5";
    static final String SPEECH_MODEL = "tts-1";

    // OpenAI shuts these down on January 6, 2027 and has no successor on its speech endpoint
    private static final Set<String> RETIRED_OPENAI_MODELS = Set.of(SPEECH_MODEL, "tts-1-hd", "gpt-4o-mini-tts",
            "gpt-4o-mini-tts-2025-03-20", "gpt-4o-mini-tts-2025-12-15");

    public String apiKey = "";
    public String apiUrl = OPENAI_CHAT_COMPLETIONS_URL;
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
        boolean speechUrl = OPENAI_SPEECH_URL.equals(apiUrl);
        if (!speechUrl && !OPENAI_CHAT_COMPLETIONS_URL.equals(apiUrl)) {
            return false;
        }
        if (RETIRED_OPENAI_MODELS.contains(model) || (speechUrl && CHAT_MODEL.equals(model))) {
            apiUrl = OPENAI_CHAT_COMPLETIONS_URL;
            model = CHAT_MODEL;
            return true;
        }
        return false;
    }

    boolean usesChatCompletions() {
        return apiUrl.endsWith("/chat/completions");
    }
}
