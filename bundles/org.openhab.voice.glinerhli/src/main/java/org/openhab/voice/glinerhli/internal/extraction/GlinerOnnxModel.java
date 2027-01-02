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
import java.nio.FloatBuffer;
import java.nio.LongBuffer;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.openhab.voice.glinerhli.internal.Intent;
import org.openhab.voice.glinerhli.internal.extraction.GlinerPromptBuilder.EncodedPrompt;
import org.openhab.voice.glinerhli.internal.extraction.GlinerPromptBuilder.WordSpan;
import org.openhab.voice.glinerhli.internal.model.ModelPaths;
import org.openhab.voice.glinerhli.internal.model.OnnxRuntimeSupport;
import org.openhab.voice.glinerhli.internal.model.OnnxRuntimeSupport.ContextClassLoaderScope;
import org.openhab.voice.glinerhli.internal.model.dto.Gliner2ConfigDTO;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import ai.djl.huggingface.tokenizers.HuggingFaceTokenizer;
import ai.onnxruntime.OnnxTensor;
import ai.onnxruntime.OnnxValue;
import ai.onnxruntime.OrtEnvironment;
import ai.onnxruntime.OrtException;
import ai.onnxruntime.OrtSession;

/**
 * The GLiNER 2.5 tokenizer and ONNX Runtime sessions ({@code encoder.onnx}, {@code boundary.onnx}, and optional
 * {@code classifier.onnx}), and the decoding of their outputs into entity slots and an intent.
 *
 * @author Florian Hotze - Initial contribution
 */
@NonNullByDefault
class GlinerOnnxModel implements AutoCloseable {

    /**
     * Minimum number of words of an utterance: a single word cannot name both an action and its target; the exported
     * boundary head also fails to broadcast its span tensors for single-word input.
     */
    static final int MIN_WORDS = 2;

    private static final float NER_THRESHOLD = 0.30f;

    private static final String INPUT_IDS = "input_ids";
    private static final String ATTENTION_MASK = "attention_mask";
    private static final String TOKEN_TYPE_IDS = "token_type_ids";

    /**
     * An entity span proposed by the boundary head.
     *
     * @param startWord index of the first word of the span
     * @param endWord index after the last word of the span
     * @param score sigmoid probability of the span being an entity of the label
     */
    record CandidateSpan(int startWord, int endWord, float score) {
    }

    /**
     * The best intent of the classifier head.
     *
     * @param score sigmoid probability of the intent
     */
    record ClassificationScore(Intent intent, float score) {
    }

    /**
     * @param markerStates hidden states at the label markers, per schema
     * @param tokenStates hidden states at the first sub-token of each text word
     */
    record EncoderOutputs(List<float[]> markerStates, float[] tokenStates, int hiddenSize) {
    }

    private final Logger logger = LoggerFactory.getLogger(GlinerOnnxModel.class);
    private final OrtEnvironment environment;
    private final HuggingFaceTokenizer tokenizer;
    private final OrtSession encoderSession;
    private final Set<String> encoderInputNames;
    private final OrtSession boundarySession;
    private final @Nullable OrtSession classifierSession;
    private final @Nullable String classifierInputName;
    private final long bosTokenId;
    private final long eosTokenId;

    /**
     * Loads the tokenizer and the ONNX Runtime sessions.
     *
     * @param modelDir directory containing {@code tokenizer.json} and the ONNX models
     * @param onnxFiles the ONNX files of the precision variant, relative to the model directory
     * @param loadClassifier whether to load the classifier head
     * @throws IOException if a model path is invalid or tokenizer loading fails
     * @throws OrtException if ONNX Runtime session creation fails
     */
    GlinerOnnxModel(Path modelDir, Gliner2ConfigDTO.OnnxFiles onnxFiles, boolean loadClassifier)
            throws IOException, OrtException {
        Path encoderPath = resolveModelFile(modelDir, onnxFiles.encoder());
        Path boundaryPath = resolveModelFile(modelDir, onnxFiles.boundary());
        Path classifierPath = loadClassifier ? resolveModelFile(modelDir, onnxFiles.classifier()) : null;

        HuggingFaceTokenizer loadedTokenizer = null;
        OrtSession loadedEncoder = null;
        OrtSession loadedBoundary = null;
        OrtSession loadedClassifier = null;
        ContextClassLoaderScope classLoaderScope = OnnxRuntimeSupport.useBundleClassLoader(GlinerOnnxModel.class);
        try {
            // The environment is a JVM-wide singleton shared with the embedder and must not be closed here
            this.environment = OrtEnvironment.getEnvironment();
            loadedTokenizer = OnnxRuntimeSupport.loadTokenizer(modelDir,
                    Map.of("padding", "false", "truncation", "false"));

            long[] emptyIds = loadedTokenizer.encode("", true, false).getIds();
            this.bosTokenId = emptyIds.length >= 1 ? emptyIds[0] : 1L;
            this.eosTokenId = emptyIds.length >= 2 ? emptyIds[emptyIds.length - 1] : 2L;

            try (OrtSession.SessionOptions options = OnnxRuntimeSupport.createSessionOptions()) {
                loadedEncoder = environment.createSession(encoderPath.toAbsolutePath().toString(), options);
                loadedBoundary = environment.createSession(boundaryPath.toAbsolutePath().toString(), options);
                if (classifierPath != null) {
                    loadedClassifier = environment.createSession(classifierPath.toAbsolutePath().toString(), options);
                }
            }

            this.tokenizer = loadedTokenizer;
            this.encoderSession = loadedEncoder;
            this.encoderInputNames = Set.copyOf(loadedEncoder.getInputNames());
            this.boundarySession = loadedBoundary;
            this.classifierSession = loadedClassifier;
            this.classifierInputName = loadedClassifier != null ? loadedClassifier.getInputNames().iterator().next()
                    : null;
        } catch (IOException | OrtException | RuntimeException | Error e) {
            OnnxRuntimeSupport.closeOnFailure(e, loadedClassifier, loadedBoundary, loadedEncoder, loadedTokenizer);
            throw e;
        } finally {
            classLoaderScope.restore();
        }
    }

    HuggingFaceTokenizer tokenizer() {
        return tokenizer;
    }

    long bosTokenId() {
        return bosTokenId;
    }

    long eosTokenId() {
        return eosTokenId;
    }

    boolean hasClassifier() {
        return classifierSession != null;
    }

    /**
     * Runs the encoder over the prompt and gathers the hidden states at the label markers and the text words.
     */
    EncoderOutputs encode(EncodedPrompt prompt) throws OrtException {
        int seqLen = prompt.inputIds().length;
        long[] shape = new long[] { 1, seqLen };
        long[] mask = new long[seqLen];
        Arrays.fill(mask, 1L);

        Map<String, OnnxTensor> feeds = new HashMap<>();
        List<OnnxTensor> created = new ArrayList<>();
        try {
            OnnxTensor idsTensor = OnnxTensor.createTensor(environment, LongBuffer.wrap(prompt.inputIds()), shape);
            created.add(idsTensor);
            feeds.put(INPUT_IDS, idsTensor);

            if (encoderInputNames.contains(ATTENTION_MASK)) {
                OnnxTensor maskTensor = OnnxTensor.createTensor(environment, LongBuffer.wrap(mask), shape);
                created.add(maskTensor);
                feeds.put(ATTENTION_MASK, maskTensor);
            }
            if (encoderInputNames.contains(TOKEN_TYPE_IDS)) {
                OnnxTensor typeTensor = OnnxTensor.createTensor(environment, LongBuffer.wrap(new long[seqLen]), shape);
                created.add(typeTensor);
                feeds.put(TOKEN_TYPE_IDS, typeTensor);
            }

            try (OrtSession.Result result = encoderSession.run(feeds)) {
                OnnxValue outValue = result.get("last_hidden_state").orElse(result.get(0));
                if (!(outValue instanceof OnnxTensor hiddenTensor)) {
                    throw new OrtException("Expected OnnxTensor from GLiNER encoder");
                }
                long[] dims = hiddenTensor.getInfo().getShape();
                int hiddenSize = (int) dims[2];
                float[] allHidden = OnnxRuntimeSupport.readFloats(hiddenTensor);

                List<float[]> markerStates = new ArrayList<>();
                for (int[] positions : prompt.markerPositions()) {
                    markerStates.add(gather(allHidden, positions, hiddenSize));
                }
                return new EncoderOutputs(markerStates, gather(allHidden, prompt.wordPositions(), hiddenSize),
                        hiddenSize);
            }
        } finally {
            for (OnnxTensor tensor : created) {
                tensor.close();
            }
        }
    }

    /**
     * Runs the boundary head and returns the text of the best non-overlapping span per entity label.
     *
     * @param originalText the utterance
     * @param words the words of the prompt
     * @param schemaIndex index of the entity schema in the prompt
     */
    Map<EntityType, String> extractEntities(String originalText, List<WordSpan> words, EncodedPrompt prompt,
            EncoderOutputs encoded, int schemaIndex) throws OrtException {
        EntityType[] entityTypes = EntityType.values();
        int nWords = prompt.wordPositions().length;
        int nLabels = prompt.markerPositions().get(schemaIndex).length;
        if (nWords < MIN_WORDS || nLabels == 0) {
            return Map.of();
        }
        boolean[][] textMask = new boolean[1][nWords];
        Arrays.fill(textMask[0], true);
        boolean[][] queryMask = new boolean[1][nLabels];
        Arrays.fill(queryMask[0], true);

        try (OnnxTensor tokenTensor = OnnxTensor.createTensor(environment, FloatBuffer.wrap(encoded.tokenStates()),
                new long[] { 1, nWords, encoded.hiddenSize() });
                OnnxTensor textMaskTensor = OnnxTensor.createTensor(environment, textMask);
                OnnxTensor queryTensor = OnnxTensor.createTensor(environment,
                        FloatBuffer.wrap(encoded.markerStates().get(schemaIndex)),
                        new long[] { 1, nLabels, encoded.hiddenSize() });
                OnnxTensor queryMaskTensor = OnnxTensor.createTensor(environment, queryMask)) {
            Map<String, OnnxTensor> feeds = Map.of("token_states", tokenTensor, "text_mask", textMaskTensor,
                    "query_states", queryTensor, "query_mask", queryMaskTensor);

            // OrtSession.Results automatically closes OrtSession.Result children on close()
            try (OrtSession.Result result = boundarySession.run(feeds)) {
                OnnxTensor pairLogitsTensor = (OnnxTensor) result.get("pair_logits").orElseThrow();
                long[] logitsShape = pairLogitsTensor.getInfo().getShape();
                int nCandidates = (int) logitsShape[2];
                float[] pairLogits = new float[nLabels * nCandidates];
                pairLogitsTensor.getFloatBuffer().get(pairLogits);

                long[][][][] candidateIndices = (long[][][][]) result.get("candidate_indices").orElseThrow().getValue();
                boolean[][][] candidateValid = (boolean[][][]) result.get("candidate_valid").orElseThrow().getValue();

                Map<EntityType, String> extracted = new HashMap<>();
                for (int l = 0; l < nLabels; l++) {
                    List<CandidateSpan> kept = decodeBoundaryCandidates(pairLogits, l, nCandidates,
                            candidateIndices[0][l], candidateValid[0][l], nWords, NER_THRESHOLD);
                    if (!kept.isEmpty()) {
                        CandidateSpan best = kept.getFirst();
                        String rawSpan = originalText.substring(words.get(best.startWord()).startChar(),
                                words.get(best.endWord() - 1).endChar()).trim();
                        String spanText = GlinerPromptBuilder.stripTrailingPunctuation(rawSpan).trim();
                        if (!spanText.isEmpty()) {
                            extracted.put(entityTypes[l], spanText);
                        }
                    }
                }
                return extracted;
            }
        }
    }

    /**
     * Runs the classifier head and returns the best intent, or {@code null} if no classifier is loaded.
     */
    @Nullable
    ClassificationScore classifyIntent(EncoderOutputs encoded) throws OrtException {
        OrtSession localClassifier = this.classifierSession;
        String inputName = this.classifierInputName;
        float[] states = encoded.markerStates().getFirst();
        int nLabels = states.length / encoded.hiddenSize();
        if (localClassifier == null || inputName == null || nLabels == 0) {
            return null;
        }
        Intent[] intents = Intent.values();
        try (OnnxTensor hiddenTensor = OnnxTensor.createTensor(environment, FloatBuffer.wrap(states),
                new long[] { nLabels, encoded.hiddenSize() });
                OrtSession.Result result = localClassifier.run(Map.of(inputName, hiddenTensor))) {
            OnnxValue output = result.get(0);
            if (!(output instanceof OnnxTensor logitTensor)) {
                return null;
            }
            float[] logits = OnnxRuntimeSupport.readFloats(logitTensor);

            int bestIdx = -1;
            float bestScore = Float.NEGATIVE_INFINITY;
            int limit = Math.min(intents.length, logits.length);
            for (int i = 0; i < limit; i++) {
                float score = sigmoid(logits[i]);
                if (score > bestScore) {
                    bestScore = score;
                    bestIdx = i;
                }
            }
            return bestIdx >= 0 ? new ClassificationScore(intents[bestIdx], bestScore) : null;
        }
    }

    private static float[] gather(float[] allHidden, int[] positions, int hiddenSize) {
        float[] states = new float[positions.length * hiddenSize];
        for (int i = 0; i < positions.length; i++) {
            System.arraycopy(allHidden, positions[i] * hiddenSize, states, i * hiddenSize, hiddenSize);
        }
        return states;
    }

    static List<CandidateSpan> decodeBoundaryCandidates(float[] pairLogits, int labelIdx, int nCandidates,
            long[][] candidateIndices, boolean[] candidateValid, int nWords, float threshold) {
        List<CandidateSpan> candidates = new ArrayList<>();
        int offset = labelIdx * nCandidates;
        int limit = Math.min(nCandidates, Math.min(candidateIndices.length, candidateValid.length));
        for (int c = 0; c < limit; c++) {
            if (!candidateValid[c]) {
                continue;
            }
            int start = (int) candidateIndices[c][0];
            int end = (int) candidateIndices[c][1];
            if (start < 0 || end <= start || end > nWords) {
                continue;
            }
            float score = sigmoid(pairLogits[offset + c]);
            if (score >= threshold) {
                candidates.add(new CandidateSpan(start, end, score));
            }
        }

        candidates.sort(Comparator.comparingDouble(CandidateSpan::score).reversed());
        List<CandidateSpan> kept = new ArrayList<>();
        for (CandidateSpan candidate : candidates) {
            boolean overlaps = false;
            for (CandidateSpan existing : kept) {
                if (candidate.startWord() < existing.endWord() && existing.startWord() < candidate.endWord()) {
                    overlaps = true;
                    break;
                }
            }
            if (!overlaps) {
                kept.add(candidate);
            }
        }
        return kept;
    }

    static float sigmoid(float logit) {
        return (float) (1.0 / (1.0 + Math.exp(-logit)));
    }

    private static Path resolveModelFile(Path modelDir, @Nullable String relPath) throws IOException {
        return ModelPaths.resolveSafeChild(modelDir,
                ModelPaths.normalizeRelativePath(Objects.requireNonNullElse(relPath, "")));
    }

    /**
     * Releases the native tokenizer and sessions. The shared {@link OrtEnvironment} stays open.
     */
    @Override
    public void close() {
        OnnxRuntimeSupport.closeQuietly(logger, classifierSession, boundarySession, encoderSession, tokenizer);
    }
}
