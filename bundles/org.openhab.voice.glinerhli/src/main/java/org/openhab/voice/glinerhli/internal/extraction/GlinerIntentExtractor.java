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
package org.openhab.voice.glinerhli.internal.extraction;

import java.io.IOException;
import java.nio.file.Path;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.stream.Stream;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.openhab.voice.glinerhli.internal.Intent;
import org.openhab.voice.glinerhli.internal.extraction.GlinerOnnxModel.ClassificationScore;
import org.openhab.voice.glinerhli.internal.extraction.GlinerOnnxModel.EncoderOutputs;
import org.openhab.voice.glinerhli.internal.extraction.GlinerPromptBuilder.EncodedPrompt;
import org.openhab.voice.glinerhli.internal.extraction.GlinerPromptBuilder.Schema;
import org.openhab.voice.glinerhli.internal.extraction.GlinerPromptBuilder.SpecialTokens;
import org.openhab.voice.glinerhli.internal.extraction.GlinerPromptBuilder.WordSpan;
import org.openhab.voice.glinerhli.internal.model.dto.Gliner2ConfigDTO;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import ai.onnxruntime.OrtException;

/**
 * Stage 1 intent classification and entity slot extraction powered directly by ONNX Runtime and GLiNER 2.5
 * ({@code encoder.onnx}, {@code boundary.onnx}, and optional {@code classifier.onnx}).
 * Supports both {@link GlinerMode#GLINER2_DUAL_HEAD} and {@link GlinerMode#GLINER_NER_ONLY} (delegating fallback
 * intent and quantifier resolution to
 * {@link org.openhab.voice.glinerhli.internal.language.LanguageRegistry}).
 * <p>
 * The prompt is built by {@link GlinerPromptBuilder}, run through {@link GlinerOnnxModel}, and resolved into a
 * {@link ParsedUtterance} by {@link UtteranceResolver}.
 *
 * @author Florian Hotze - Initial contribution
 */
@NonNullByDefault
public class GlinerIntentExtractor implements IntentExtractor {

    private final Logger logger = LoggerFactory.getLogger(GlinerIntentExtractor.class);
    private final GlinerOnnxModel model;
    private final GlinerPromptBuilder promptBuilder;
    private final UtteranceResolver resolver;
    private final boolean dualHeadMode;

    /**
     * Loads GLiNER ONNX Runtime sessions and tokenizer from the given model directory.
     *
     * @param modelDir directory containing {@code gliner2_config.json}, {@code tokenizer.json}, and ONNX models
     * @param variant variant key in {@code gliner2_config.json} (e.g. {@code fp32})
     * @param mode {@link GlinerMode#GLINER2_DUAL_HEAD} or {@link GlinerMode#GLINER_NER_ONLY}
     * @throws IOException if configuration or tokenizer loading fails
     * @throws OrtException if ONNX Runtime session creation fails
     */
    public GlinerIntentExtractor(Path modelDir, String variant, GlinerMode mode) throws IOException, OrtException {
        this.dualHeadMode = mode == GlinerMode.GLINER2_DUAL_HEAD;

        Gliner2ConfigDTO config = Gliner2ConfigDTO.read(modelDir.resolve("gliner2_config.json"));
        SpecialTokens specialTokens = GlinerPromptBuilder.parseSpecialTokens(config);
        this.model = new GlinerOnnxModel(modelDir, config.variant(variant), dualHeadMode);
        this.promptBuilder = new GlinerPromptBuilder(model.tokenizer(), specialTokens, model.bosTokenId(),
                model.eosTokenId());
        this.resolver = new UtteranceResolver(dualHeadMode);

        logger.debug("Initialized GLiNER 2.5 ONNX extractor (mode={}, variant={})", mode, variant);
    }

    @Override
    public ParsedUtterance parse(Locale locale, String text, float confidenceThreshold) {
        List<WordSpan> words = promptBuilder.splitTokenizableWords(text);
        if (words.size() < GlinerOnnxModel.MIN_WORDS) {
            return new ParsedUtterance(null, 0.0f, null, null, null, false);
        }

        // Both tasks share one encoder pass in GLiNER 2's multi-task format
        SpecialTokens specialTokens = promptBuilder.specialTokens();
        Schema entitySchema = new Schema("entities", specialTokens.entityLabel(),
                Stream.of(EntityType.values()).map(EntityType::label).toList());
        boolean classify = dualHeadMode && model.hasClassifier();
        List<Schema> schemas = classify ? List.of(new Schema("intent", specialTokens.classificationLabel(),
                Stream.of(Intent.values()).map(Intent::label).toList()), entitySchema) : List.of(entitySchema);
        Map<EntityType, String> slots;
        ClassificationScore classified;
        try {
            EncodedPrompt prompt = promptBuilder.buildPrompt(schemas, words);
            EncoderOutputs encoded = model.encode(prompt);
            slots = model.extractEntities(text, words, prompt, encoded, schemas.size() - 1);
            classified = classify ? model.classifyIntent(encoded) : null;
        } catch (OrtException e) {
            throw new IllegalStateException("GLiNER inference failed: " + e.getMessage(), e);
        }
        return resolver.resolve(locale, text, words, slots, classified, confidenceThreshold);
    }

    @Override
    public void close() {
        model.close();
    }
}
