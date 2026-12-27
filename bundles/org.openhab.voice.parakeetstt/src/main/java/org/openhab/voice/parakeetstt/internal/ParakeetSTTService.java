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
package org.openhab.voice.parakeetstt.internal;

import static org.openhab.voice.parakeetstt.internal.ParakeetSTTConstants.*;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Future;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.stream.Collectors;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.openhab.core.audio.AudioFormat;
import org.openhab.core.audio.AudioStream;
import org.openhab.core.audio.utils.AudioWaveUtils;
import org.openhab.core.common.ThreadPoolManager;
import org.openhab.core.config.core.ConfigUtil;
import org.openhab.core.config.core.ConfigurableService;
import org.openhab.core.config.core.Configuration;
import org.openhab.core.i18n.LocaleProvider;
import org.openhab.core.i18n.TranslationProvider;
import org.openhab.core.voice.stt.RecognitionStartEvent;
import org.openhab.core.voice.stt.RecognitionStopEvent;
import org.openhab.core.voice.stt.STTException;
import org.openhab.core.voice.stt.STTListener;
import org.openhab.core.voice.stt.STTService;
import org.openhab.core.voice.stt.STTServiceHandle;
import org.openhab.core.voice.stt.SpeechRecognitionErrorEvent;
import org.openhab.core.voice.stt.SpeechRecognitionEvent;
import org.osgi.framework.Bundle;
import org.osgi.framework.BundleContext;
import org.osgi.framework.Constants;
import org.osgi.service.component.annotations.Activate;
import org.osgi.service.component.annotations.Component;
import org.osgi.service.component.annotations.Deactivate;
import org.osgi.service.component.annotations.Modified;
import org.osgi.service.component.annotations.Reference;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import io.github.jvoiceproject.parakeet.Parakeet;
import io.github.jvoiceproject.parakeet.ParakeetException;
import io.github.jvoiceproject.parakeet.transcribe.TranscribeStream;
import io.github.jvoiceproject.parakeet.util.GgufMetadata;
import io.github.jvoiceproject.parakeet.util.GgufMetadataReader;

/**
 * The {@link ParakeetSTTService} class is a service implementation to use NVIDIA Parakeet and NeMo models via
 * parakeet.cpp for Speech-to-Text.
 *
 * @author Florian Hotze - Initial contribution
 */
@NonNullByDefault
@Component(configurationPid = SERVICE_PID, service = STTService.class, property = Constants.SERVICE_PID + "="
        + SERVICE_PID)
@ConfigurableService(category = SERVICE_CATEGORY, label = SERVICE_NAME
        + " Speech-to-Text", description_uri = CONFIG_URI)
public class ParakeetSTTService implements STTService {
    private final Logger logger = LoggerFactory.getLogger(ParakeetSTTService.class);
    private final LocaleProvider localeProvider;
    private final TranslationProvider i18nProvider;
    private final Bundle bundle;
    private final Path parakeetFolder;
    private final GgufMetadataReader ggufMetadataReader;
    private final ParakeetModelManager modelManager;

    private final ScheduledExecutorService executor = ThreadPoolManager.getScheduledPool(THREAD_POOL);

    /**
     * Cancellation flags and audio streams of all currently running recognition tasks, used to abort in-flight jobs
     * on deactivation.
     */
    private final Map<AtomicBoolean, AudioStream> activeRecognitions = new ConcurrentHashMap<>();

    private volatile ParakeetSTTConfiguration config = new ParakeetSTTConfiguration();
    private @Nullable Future<?> backgroundTask;

    @Activate
    public ParakeetSTTService(final @Reference LocaleProvider localeProvider,
            final @Reference TranslationProvider i18nProvider, BundleContext bundleContext) {
        this(localeProvider, i18nProvider, bundleContext.getBundle(), PARAKEET_FOLDER, new GgufMetadataReader());
    }

    // Constructor for unit tests
    ParakeetSTTService(LocaleProvider localeProvider, TranslationProvider i18nProvider, Bundle bundle,
            Path parakeetFolder) {
        this(localeProvider, i18nProvider, bundle, parakeetFolder, new GgufMetadataReader());
    }

    private ParakeetSTTService(LocaleProvider localeProvider, TranslationProvider i18nProvider, Bundle bundle,
            Path parakeetFolder, GgufMetadataReader ggufMetadataReader) {
        this.localeProvider = localeProvider;
        this.i18nProvider = i18nProvider;
        this.bundle = bundle;
        this.parakeetFolder = parakeetFolder;
        this.ggufMetadataReader = ggufMetadataReader;
        this.modelManager = new ParakeetModelManager(parakeetFolder);
    }

    @Activate
    protected void activate(Map<String, Object> config) {
        ensureModelDirectoryExists();
        ParakeetSTTConfiguration newConfig = parseConfig(config);
        this.config = newConfig;
        modelManager.activate(newConfig);
        backgroundTask = executor.submit(() -> {
            try {
                Parakeet.loadLibrary();
                logger.debug("Using parakeet.cpp version {} (ABI {})", Parakeet.version(), Parakeet.abiVersion());
            } catch (RuntimeException | IOException | LinkageError e) {
                logger.warn("Unable to initialize Parakeet native library: {}", e.getMessage());
                logger.debug("Stack trace:", e);
                return;
            }
            modelManager.preload(newConfig);
        });
    }

    @Modified
    protected void modified(Map<String, Object> config) {
        ParakeetSTTConfiguration newConfig = parseConfig(config);
        this.config = newConfig;
        modelManager.updateConfig(newConfig);
        if (newConfig.preloadModel && !newConfig.modelName.isBlank()) {
            backgroundTask = executor.submit(() -> modelManager.preload(newConfig));
        }
    }

    @Deactivate
    protected void deactivate() {
        Future<?> backgroundTask = this.backgroundTask;
        if (backgroundTask != null && !backgroundTask.isDone()) {
            backgroundTask.cancel(true);
        }

        activeRecognitions.forEach(this::abortRecognition);
        activeRecognitions.clear();
        modelManager.deactivate();
    }

    private void ensureModelDirectoryExists() {
        if (!Files.exists(parakeetFolder)) {
            try {
                Files.createDirectories(parakeetFolder);
                logger.info("Parakeet model directory created at {}", parakeetFolder);
            } catch (IOException e) {
                logger.warn("Unable to create Parakeet model directory at {}: {}", parakeetFolder, e.getMessage());
            }
        }
    }

    private ParakeetSTTConfiguration parseConfig(Map<String, Object> configMap) {
        logger.debug("Parakeet configuration updated: {}", configMap);
        return ConfigUtil.resolveVariables(new Configuration(configMap)).as(ParakeetSTTConfiguration.class);
    }

    @Override
    public String getId() {
        return SERVICE_ID;
    }

    @Override
    public String getLabel(@Nullable Locale locale) {
        return SERVICE_NAME;
    }

    @Override
    public Set<Locale> getSupportedLocales() {
        String modelName = config.modelName;
        Set<Locale> locales = null;
        if (!modelName.isBlank()) {
            try {
                locales = readModelLanguages(modelName).stream() //
                        .map(Locale::forLanguageTag) //
                        .filter(loc -> !loc.getLanguage().isEmpty()) //
                        .collect(Collectors.toSet());
            } catch (IOException e) {
                logger.debug("Could not determine model supported locales for '{}': {}", modelName, e.getMessage());
            }
        }
        logger.debug("Supported locales for model '{}': {}", modelName, locales);
        return locales != null && !locales.isEmpty() ? locales : Set.of(localeProvider.getLocale());
    }

    /**
     * Reads the language tags supported by a model from its metadata.
     *
     * @return the language tags as spelled by the model, empty if the model does not declare its languages
     * @throws IOException if the model file is missing or its metadata cannot be read
     */
    private List<String> readModelLanguages(String modelName) throws IOException {
        GgufMetadata metadata = ggufMetadataReader.read(modelManager.resolveModelPath(modelName));
        return metadata.languages().stream().map(String::trim).filter(lang -> !lang.isEmpty()).toList();
    }

    /**
     * Resolves the locale of a recognition to the language tag of the model to transcribe in.
     *
     * <p>
     * parakeet.cpp only accepts tags exactly as spelled by the model and rejects all others, so prefer the tag of the
     * locale, then the tag of its language and country, then the tag of its language, then the first regional variant
     * of its language.
     *
     * @param modelName name of the ASR model
     * @param locale requested locale
     * @return the language tag, or null if the model does not declare its languages
     * @throws IOException if the model metadata cannot be read
     * @throws STTException if the model does not support the language of the locale
     */
    private @Nullable String resolveLanguage(String modelName, Locale locale) throws IOException, STTException {
        List<String> languages = readModelLanguages(modelName);
        if (languages.isEmpty()) {
            logger.debug(
                    "Model '{}' has no target language support and detects the language itself, ignoring locale '{}'",
                    modelName, locale);
            return null;
        }
        String languageAndCountry = locale.getLanguage() + "-" + locale.getCountry();
        for (String tag : List.of(locale.toLanguageTag(), languageAndCountry, locale.getLanguage())) {
            for (String language : languages) {
                if (language.equalsIgnoreCase(tag)) {
                    return language;
                }
            }
        }
        for (String language : languages) {
            if (Locale.forLanguageTag(language).getLanguage().equals(locale.getLanguage())) {
                return language;
            }
        }
        throw new STTException("Model '" + modelName + "' does not support locale '" + locale.toLanguageTag() + "'");
    }

    @Override
    public Set<AudioFormat> getSupportedFormats() {
        return Set.of(AUDIO_FORMAT_PCM, AUDIO_FORMAT_WAVE);
    }

    @Override
    public STTServiceHandle recognize(STTListener sttListener, AudioStream audioStream, Locale locale)
            throws STTException {
        AudioFormat format = audioStream.getFormat();
        if (!isSupportedFormat(format)) {
            throw new STTException("Unsupported audio format: " + format);
        }
        ParakeetSTTConfiguration currentConfig = this.config;
        if (currentConfig.modelName.isBlank()) {
            throw new STTException("Model name configuration is missing");
        }

        AtomicBoolean aborted = new AtomicBoolean(false);
        activeRecognitions.put(aborted, audioStream);
        executor.submit(() -> {
            sttListener.sttEventReceived(new RecognitionStartEvent());
            runRecognition(currentConfig, sttListener, audioStream, locale, aborted);
        });
        return () -> abortRecognition(aborted, audioStream);
    }

    /**
     * Aborts a recognition task and closes its audio stream to unblock a pending read.
     *
     * @param aborted cancellation flag of the recognition task
     * @param audioStream audio stream of the recognition task
     */
    private void abortRecognition(AtomicBoolean aborted, AudioStream audioStream) {
        aborted.set(true);
        try {
            audioStream.close();
        } catch (IOException e) {
            logger.debug("Failed to close audio stream of aborted recognition: {}", e.getMessage());
        }
    }

    private boolean isSupportedFormat(AudioFormat format) {
        return AUDIO_FORMAT_PCM.isCompatible(format) || AUDIO_FORMAT_WAVE.isCompatible(format);
    }

    /**
     * Executes the speech recognition workflow.
     *
     * @apiNote Execute this method asynchronously on a background thread with
     *          {@link java.util.concurrent.ExecutorService}.
     *
     * @param currentConfig configuration snapshot for this recognition task
     * @param sttListener listener to send recognition events to
     * @param audioStream incoming audio stream
     * @param locale locale to transcribe in and to localize error messages to
     * @param aborted cancellation flag for this recognition task
     */
    private void runRecognition(final ParakeetSTTConfiguration currentConfig, final STTListener sttListener,
            final AudioStream audioStream, final Locale locale, final AtomicBoolean aborted) {
        LoadedModels models = null;
        try (audioStream) {
            // Skip loading the models for recognitions aborted while queued or loading
            if (aborted.get()) {
                return;
            }
            if (AudioFormat.CONTAINER_WAVE.equals(audioStream.getFormat().getContainer())) {
                AudioWaveUtils.removeFMT(audioStream);
            }
            String language = resolveLanguage(currentConfig.modelName, locale);
            if (language != null) {
                logger.debug("Transcribing in language '{}' for locale '{}'", language, locale);
            }
            models = modelManager.acquire(currentConfig);
            if (aborted.get()) {
                return;
            }
            String transcription = switch (currentConfig.mode) {
                case STREAMING -> recognizeStreaming(currentConfig, models, audioStream, language, aborted);
                case OFFLINE ->
                    new OfflineTranscriber(currentConfig, models, audioStream, language, aborted).transcribe();
                case AUTO -> recognizeAuto(currentConfig, models, audioStream, language, aborted);
            };
            if (!aborted.get()) {
                sttListener.sttEventReceived(new RecognitionStopEvent());
                String trimmed = transcription.trim();
                logger.debug("Final transcript: '{}'", trimmed);
                if (!trimmed.isEmpty()) {
                    sttListener.sttEventReceived(new SpeechRecognitionEvent(trimmed, 1.0f));
                } else {
                    sttListener.sttEventReceived(new SpeechRecognitionErrorEvent(noResultsMessage(locale)));
                }
            }
        } catch (STTException | IOException | ParakeetException e) {
            logger.warn("Error running Parakeet speech-to-text: {}", e.getMessage());
            if (!aborted.get()) {
                sttListener.sttEventReceived(new SpeechRecognitionErrorEvent(errorMessage(locale)));
            }
        } catch (LinkageError e) {
            logger.warn("Missing or incompatible Parakeet native library: {}", e.getMessage());
            if (!aborted.get()) {
                sttListener.sttEventReceived(new SpeechRecognitionErrorEvent(errorMessage(locale)));
            }
        } catch (RuntimeException e) {
            logger.warn("Unexpected error running Parakeet speech-to-text: {}", e.getMessage(), e);
            if (!aborted.get()) {
                sttListener.sttEventReceived(new SpeechRecognitionErrorEvent(errorMessage(locale)));
            }
        } finally {
            activeRecognitions.remove(aborted);
            if (models != null) {
                modelManager.release(models);
            }
        }
    }

    /**
     * Returns the message sent when no speech could be recognized, translated to the locale of the recognition.
     */
    private String noResultsMessage(Locale locale) {
        return getText(MESSAGE_NO_RESULTS, "No speech recognized", locale);
    }

    /**
     * Returns the message sent when speech recognition failed, translated to the locale of the recognition.
     */
    private String errorMessage(Locale locale) {
        return getText(MESSAGE_ERROR, "Speech recognition failed", locale);
    }

    private String getText(String key, String defaultText, Locale locale) {
        String text = i18nProvider.getText(bundle, key, defaultText, locale);
        return text != null ? text : defaultText;
    }

    /**
     * Attempts streaming recognition first and automatically falls back to offline recognition if streaming is
     * unsupported by the loaded model.
     *
     * @param currentConfig configuration snapshot
     * @param models loaded ASR and optional VAD models
     * @param audioStream incoming audio stream
     * @param language language tag to transcribe in, or null for the default of the model
     * @param aborted cancellation flag
     * @return transcribed text
     * @throws STTException if reading audio fails, or offline fallback fails due to missing VAD
     */
    private String recognizeAuto(ParakeetSTTConfiguration currentConfig, LoadedModels models, AudioStream audioStream,
            @Nullable String language, AtomicBoolean aborted) throws STTException {
        TranscribeStream stream = null;
        try {
            stream = models.asrModel().startTranscribeStream(language);
        } catch (ParakeetException e) {
            logger.debug("Failed to start streaming session for model '{}' ({}), falling back to offline mode",
                    currentConfig.modelName, e.getMessage());
        }
        if (stream != null) {
            try (TranscribeStream transcribeStream = stream) {
                return new StreamingTranscriber(currentConfig, models, audioStream, aborted)
                        .transcribe(transcribeStream);
            }
        }
        return new OfflineTranscriber(currentConfig, models, audioStream, language, aborted).transcribe();
    }

    /**
     * Transcribes an audio stream in real-time streaming mode using a streaming ASR session.
     *
     * @param currentConfig configuration snapshot
     * @param models loaded ASR and optional VAD models
     * @param audioStream incoming audio stream
     * @param language language tag to transcribe in, or null for the default of the model
     * @param aborted cancellation flag
     * @return transcribed text
     * @throws STTException if starting the ASR stream fails, or reading audio fails
     */
    private String recognizeStreaming(ParakeetSTTConfiguration currentConfig, LoadedModels models,
            AudioStream audioStream, @Nullable String language, AtomicBoolean aborted) throws STTException {
        try (TranscribeStream stream = models.asrModel().startTranscribeStream(language)) {
            return new StreamingTranscriber(currentConfig, models, audioStream, aborted).transcribe(stream);
        } catch (ParakeetException e) {
            throw new STTException("Failed to start streaming session for model '" + currentConfig.modelName + "'", e);
        }
    }
}
