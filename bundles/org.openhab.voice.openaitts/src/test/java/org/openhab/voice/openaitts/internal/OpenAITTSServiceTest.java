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

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.stream.Stream;

import javax.sound.sampled.AudioFileFormat;
import javax.sound.sampled.AudioInputStream;
import javax.sound.sampled.AudioSystem;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jetty.client.HttpClient;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.openhab.core.audio.AudioFormat;
import org.openhab.core.audio.AudioStream;
import org.openhab.core.io.net.http.HttpClientFactory;
import org.openhab.core.voice.tts.TTSCache;
import org.openhab.core.voice.tts.TTSException;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.sun.net.httpserver.HttpServer;

/**
 * Tests for {@link OpenAITTSService}.
 *
 * @author Dan Cunningham - Initial contribution
 */
@NonNullByDefault
public class OpenAITTSServiceTest {
    private static final AudioFormat MP3 = new AudioFormat(AudioFormat.CONTAINER_NONE, AudioFormat.CODEC_MP3, null, 16,
            64000, 44100L);
    private static final AudioFormat WAV_44K = new AudioFormat(AudioFormat.CONTAINER_WAVE, AudioFormat.CODEC_PCM_SIGNED,
            false, 16, 705600, 44100L, 1);

    private final HttpClient httpClient = new HttpClient();
    private final HttpClient openAIClient = mock(HttpClient.class);
    private @NonNullByDefault({}) HttpServer server;
    private @NonNullByDefault({}) OpenAITTSService service;
    private volatile byte[] responseBody = new byte[0];
    private volatile String requestBody = "";
    private volatile String requestPath = "";

    @BeforeEach
    public void setUp() throws Exception {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            requestPath = exchange.getRequestURI().getPath();
            requestBody = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200, responseBody.length);
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(responseBody);
            }
        });
        server.start();
        httpClient.start();

        HttpClientFactory httpClientFactory = mock(HttpClientFactory.class);
        when(httpClientFactory.getCommonHttpClient()).thenReturn(httpClient);
        service = new OpenAITTSService(httpClientFactory, mock(TTSCache.class), Map.of());
        service.activate(Map.of("apiUrl", serverUrl("/v1/audio/speech")));
    }

    @AfterEach
    public void tearDown() throws Exception {
        httpClient.stop();
        server.stop(0);
    }

    @Test
    public void wavRequestAsksForWavAndReturnsActualFormat() throws Exception {
        responseBody = wav(24000, 100);

        AudioStream stream = service.synthesizeForCache("hello", new OpenAITTSVoice("nova", Locale.ENGLISH), WAV_44K);

        assertEquals("wav", requestedFormat());
        assertEquals(AudioFormat.CONTAINER_WAVE, stream.getFormat().getContainer());
        assertEquals(24000L, stream.getFormat().getFrequency());
    }

    @Test
    public void wavResponseLargerThanJettyDefaultBufferIsReturned() throws Exception {
        responseBody = wav(24000, 50_000);
        assertTrue(responseBody.length > 2 * 1024 * 1024);

        AudioStream stream = service.synthesizeForCache("hello", new OpenAITTSVoice("nova", Locale.ENGLISH), WAV_44K);

        assertEquals(responseBody.length, stream.readAllBytes().length);
    }

    @Test
    public void wavRequestWithNonWavResponseReturnsMp3() throws Exception {
        responseBody = new byte[] { 'I', 'D', '3', 4, 0 };

        AudioStream stream = service.synthesizeForCache("hello", new OpenAITTSVoice("nova", Locale.ENGLISH), WAV_44K);

        assertEquals(MP3, stream.getFormat());
    }

    @Test
    public void mp3RequestAsksForMp3() throws Exception {
        responseBody = new byte[] { 1, 2, 3 };

        AudioStream stream = service.synthesizeForCache("hello", new OpenAITTSVoice("nova", Locale.ENGLISH), MP3);

        assertEquals("mp3", requestedFormat());
        assertEquals(MP3, stream.getFormat());
    }

    @Test
    public void speechServerStillGetsSpeechRequest() throws Exception {
        responseBody = new byte[] { 1, 2, 3 };
        service.modified(Map.of("apiUrl", serverUrl("/v1/audio/speech"), "model", "tts-1", "speed", 1.5));

        service.synthesizeForCache("hello", new OpenAITTSVoice("nova", Locale.ENGLISH), MP3);

        assertEquals("/v1/audio/speech", requestPath);
        JsonObject request = JsonParser.parseString(requestBody).getAsJsonObject();
        assertEquals(Set.of("model", "input", "voice", "speed", "response_format"), request.keySet());
        assertEquals("tts-1", request.get("model").getAsString());
        assertEquals("hello", request.get("input").getAsString());
        assertEquals(1.5, request.get("speed").getAsDouble());
    }

    @Test
    public void chatRequestAsksModelToReadText() throws Exception {
        responseBody = chatResponse(new byte[] { 1, 2, 3 });
        service.modified(Map.of("apiUrl", serverUrl("/v1/chat/completions"), "instructions", "Whisper."));

        AudioStream stream = service.synthesizeForCache("What time is it?", new OpenAITTSVoice("nova", Locale.ENGLISH),
                MP3);

        assertEquals(MP3, stream.getFormat());
        assertArrayEquals(new byte[] { 1, 2, 3 }, stream.readAllBytes());
        assertEquals("/v1/chat/completions", requestPath);
        JsonObject request = JsonParser.parseString(requestBody).getAsJsonObject();
        assertEquals(Set.of("model", "modalities", "audio", "messages"), request.keySet());
        assertEquals("gpt-audio-1.5", request.get("model").getAsString());
        assertEquals(JsonParser.parseString("[\"text\", \"audio\"]"), request.get("modalities"));
        assertEquals(JsonParser.parseString("{\"voice\": \"nova\", \"format\": \"mp3\"}"), request.get("audio"));
        JsonArray messages = request.getAsJsonArray("messages");
        assertEquals(2, messages.size());
        JsonObject system = messages.get(0).getAsJsonObject();
        assertEquals("system", system.get("role").getAsString());
        String prompt = system.get("content").getAsString();
        assertTrue(prompt.contains("between <read> and </read> exactly as written"));
        assertTrue(prompt.endsWith("Whisper."));
        assertEquals(JsonParser.parseString("{\"role\": \"user\", \"content\": \"<read>What time is it?</read>\"}"),
                messages.get(1));
    }

    @Test
    public void speechServerWithoutModelGetsSpeechModel() throws Exception {
        responseBody = new byte[] { 1, 2, 3 };

        service.synthesizeForCache("hello", new OpenAITTSVoice("nova", Locale.ENGLISH), MP3);

        assertEquals("/v1/audio/speech", requestPath);
        assertEquals("tts-1", JsonParser.parseString(requestBody).getAsJsonObject().get("model").getAsString());
    }

    @Test
    public void chatWavResponseIsDecoded() throws Exception {
        byte[] wav = wav(24000, 50_000);
        responseBody = chatResponse(wav);
        service.modified(Map.of("apiUrl", serverUrl("/v1/chat/completions")));

        AudioStream stream = service.synthesizeForCache("hello", new OpenAITTSVoice("nova", Locale.ENGLISH), WAV_44K);

        assertEquals("wav", JsonParser.parseString(requestBody).getAsJsonObject().getAsJsonObject("audio").get("format")
                .getAsString());
        assertEquals(AudioFormat.CONTAINER_WAVE, stream.getFormat().getContainer());
        assertEquals(24000L, stream.getFormat().getFrequency());
        assertArrayEquals(wav, stream.readAllBytes());
    }

    @ParameterizedTest
    @ValueSource(strings = { "", "not json", "{}", "{\"choices\": []}", "{\"choices\": [null]}",
            "{\"choices\": [{\"message\": {\"content\": \"Hi\"}}]}",
            "{\"choices\": [{\"message\": {\"audio\": null}}]}",
            "{\"choices\": [{\"message\": {\"audio\": {\"data\": \"\"}}}]}",
            "{\"choices\": [{\"message\": {\"audio\": {\"data\": \"%\"}}}]}" })
    public void chatResponseWithoutUsableAudioFails(String response) {
        responseBody = response.getBytes(StandardCharsets.UTF_8);
        service.modified(Map.of("apiUrl", serverUrl("/v1/chat/completions")));

        assertThrows(TTSException.class,
                () -> service.synthesizeForCache("hello", new OpenAITTSVoice("nova", Locale.ENGLISH), MP3));
    }

    @ParameterizedTest
    @MethodSource("savedOpenAIConfigurations")
    public void savedOpenAIConfigurationUsesChatCompletions(Map<String, Object> savedConfig) throws Exception {
        responseBody = chatResponse(new byte[] { 1, 2, 3 });
        // sends the request for OpenAI to the local server
        when(openAIClient.newRequest(anyString())).thenReturn(httpClient.newRequest(serverUrl("/v1/chat/completions")));
        HttpClientFactory httpClientFactory = mock(HttpClientFactory.class);
        when(httpClientFactory.getCommonHttpClient()).thenReturn(openAIClient);
        service = new OpenAITTSService(httpClientFactory, mock(TTSCache.class), Map.of());
        service.activate(savedConfig);

        AudioStream stream = service.synthesizeForCache("hello", new OpenAITTSVoice("nova", Locale.ENGLISH), MP3);

        assertArrayEquals(new byte[] { 1, 2, 3 }, stream.readAllBytes());
        JsonObject request = JsonParser.parseString(requestBody).getAsJsonObject();
        assertEquals("gpt-audio-1.5", request.get("model").getAsString());
        assertFalse(request.get("store").getAsBoolean());
    }

    private static Stream<Map<String, Object>> savedOpenAIConfigurations() {
        String speechUrl = "https://api.openai.com/v1/audio/speech";
        return Stream.of(Map.of(), Map.of("apiUrl", speechUrl), Map.of("model", "tts-1"),
                Map.of("apiUrl", speechUrl, "model", "tts-1"), Map.of("apiUrl", speechUrl, "model", "tts-1-hd"),
                Map.of("apiUrl", speechUrl, "model", "gpt-4o-mini-tts"),
                Map.of("apiUrl", speechUrl, "model", "gpt-4o-mini-tts-2025-12-15"),
                Map.of("apiUrl", speechUrl, "model", "gpt-audio-1.5"),
                Map.of("apiUrl", "https://api.openai.com:443/v1/audio/speech", "model", "tts-1"),
                Map.of("apiUrl", "https://API.OpenAI.com/v1/audio/speech", "model", "gpt-4o-mini-tts"),
                Map.of("apiUrl", "https://api.openai.com:443/v1/chat/completions", "model", "tts-1"));
    }

    @Test
    public void chatUrlWithQueryStringGetsChatRequest() throws Exception {
        responseBody = chatResponse(new byte[] { 1, 2, 3 });
        service.modified(Map.of("apiUrl", serverUrl("/v1/chat/completions?api-version=2025-01-01")));

        AudioStream stream = service.synthesizeForCache("hello", new OpenAITTSVoice("nova", Locale.ENGLISH), MP3);

        assertArrayEquals(new byte[] { 1, 2, 3 }, stream.readAllBytes());
        assertEquals("/v1/chat/completions", requestPath);
        JsonObject request = JsonParser.parseString(requestBody).getAsJsonObject();
        assertEquals(Set.of("model", "modalities", "audio", "messages"), request.keySet());
        assertEquals("gpt-audio-1.5", request.get("model").getAsString());
    }

    @ParameterizedTest
    @ValueSource(strings = { "length", "content_filter" })
    public void chatResponseThatEndedEarlyFails(String finishReason) throws Exception {
        responseBody = """
                {"choices": [{"finish_reason": "%s", "message": {"audio": {"data": "%s"}}}]}
                """.formatted(finishReason, Base64.getEncoder().encodeToString(wav(24000, 100)))
                .getBytes(StandardCharsets.UTF_8);
        service.modified(Map.of("apiUrl", serverUrl("/v1/chat/completions")));

        assertThrows(TTSException.class,
                () -> service.synthesizeForCache("hello", new OpenAITTSVoice("nova", Locale.ENGLISH), WAV_44K));
    }

    @Test
    public void chatResponseThatStoppedIsReturned() throws Exception {
        responseBody = """
                {"choices": [{"finish_reason": "stop", "message": {"audio": {"data": "AQID"}}}]}
                """.getBytes(StandardCharsets.UTF_8);
        service.modified(Map.of("apiUrl", serverUrl("/v1/chat/completions")));

        AudioStream stream = service.synthesizeForCache("hello", new OpenAITTSVoice("nova", Locale.ENGLISH), MP3);

        assertArrayEquals(new byte[] { 1, 2, 3 }, stream.readAllBytes());
    }

    @Test
    public void chatResponseWithRefusalFails() throws Exception {
        responseBody = """
                {"choices": [{"finish_reason": "stop", "message": {"refusal": "I can't help with that.",
                "audio": {"data": "AQID", "transcript": "I can't help with that."}}}]}
                """.getBytes(StandardCharsets.UTF_8);
        service.modified(Map.of("apiUrl", serverUrl("/v1/chat/completions")));

        assertThrows(TTSException.class,
                () -> service.synthesizeForCache("hello", new OpenAITTSVoice("nova", Locale.ENGLISH), MP3));
    }

    @Test
    public void chatResponseThatAnswersTheTextFails() throws Exception {
        responseBody = chatResponse(new byte[] { 1, 2, 3 }, "It is half past eight.");
        service.modified(Map.of("apiUrl", serverUrl("/v1/chat/completions")));

        assertThrows(TTSException.class,
                () -> service.synthesizeForCache("What time is it?", new OpenAITTSVoice("nova", Locale.ENGLISH), MP3));
    }

    @Test
    public void chatResponseThatReadsTheTextIsReturned() throws Exception {
        responseBody = chatResponse(new byte[] { 1, 2, 3 }, "what time is it");
        service.modified(Map.of("apiUrl", serverUrl("/v1/chat/completions")));

        AudioStream stream = service.synthesizeForCache("What time is it?", new OpenAITTSVoice("nova", Locale.ENGLISH),
                MP3);

        assertArrayEquals(new byte[] { 1, 2, 3 }, stream.readAllBytes());
    }

    private String serverUrl(String path) {
        return "http://127.0.0.1:" + server.getAddress().getPort() + path;
    }

    private static byte[] chatResponse(byte[] audio, String transcript) {
        return """
                {"choices": [{"finish_reason": "stop", "message": {"role": "assistant", "content": null,
                "audio": {"id": "audio_1", "data": "%s", "transcript": "%s"}}}]}
                """.formatted(Base64.getEncoder().encodeToString(audio), transcript).getBytes(StandardCharsets.UTF_8);
    }

    private static byte[] chatResponse(byte[] audio) {
        return """
                {"choices": [{"message": {"role": "assistant", "content": null, "audio": {"id": "audio_1", "data": "%s"}}}]}
                """
                .formatted(Base64.getEncoder().encodeToString(audio)).getBytes(StandardCharsets.UTF_8);
    }

    private String requestedFormat() {
        return JsonParser.parseString(requestBody).getAsJsonObject().get("response_format").getAsString();
    }

    private static byte[] wav(int sampleRate, int durationMs) throws IOException {
        byte[] pcm = new byte[sampleRate / 1000 * durationMs * 2];
        javax.sound.sampled.AudioFormat format = new javax.sound.sampled.AudioFormat(sampleRate, 16, 1, true, false);
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        AudioSystem.write(new AudioInputStream(new ByteArrayInputStream(pcm), format, pcm.length / 2),
                AudioFileFormat.Type.WAVE, out);
        return out.toByteArray();
    }
}
