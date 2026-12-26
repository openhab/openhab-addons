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

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.openhab.voice.glinerhli.internal.model.dto.Gliner2ConfigDTO;

import ai.djl.huggingface.tokenizers.HuggingFaceTokenizer;

/**
 * Splits utterances into words and tokenizes them into the GLiNER 2 multitask prompt.
 * The tokenizer is borrowed from {@link GlinerOnnxModel}, which owns and closes it.
 *
 * @author Florian Hotze - Initial contribution
 */
@NonNullByDefault
class GlinerPromptBuilder {

    private static final int MAX_SEQUENCE_LENGTH = 512;

    // Linear-time RegEx
    private static final Pattern WORD_PATTERN = Pattern.compile("\\S+");

    /**
     * Token IDs of the GLiNER 2 special tokens structuring the prompt.
     *
     * @param sepStruct {@code [SEP_STRUCT]}, separating the task schemas
     * @param sepText {@code [SEP_TEXT]}, separating the schemas from the text
     * @param promptStart {@code [P]}, preceding the task name
     * @param classificationLabel {@code [L]}, preceding each label of a classification task
     * @param entityLabel {@code [E]}, preceding each label of an entity task
     */
    record SpecialTokens(long sepStruct, long sepText, long promptStart, long classificationLabel, long entityLabel) {
    }

    /**
     * A task of the prompt: its name, the marker token preceding each label, and the labels.
     */
    record Schema(String task, long marker, List<String> labels) {
    }

    /**
     * A whitespace-separated word of the utterance.
     *
     * @param startChar index of the first character in the utterance
     * @param endChar index after the last character in the utterance
     * @param lowerText the word in lower case
     */
    record WordSpan(int startChar, int endChar, String lowerText) {
    }

    /**
     * The tokenized GLiNER 2 prompt.
     *
     * @param inputIds token IDs of the whole prompt
     * @param markerPositions positions of the label markers, per schema
     * @param wordPositions positions of the first sub-token of each text word
     */
    record EncodedPrompt(long[] inputIds, List<int[]> markerPositions, int[] wordPositions) {
    }

    private final HuggingFaceTokenizer tokenizer;
    private final SpecialTokens specialTokens;
    private final long bosTokenId;
    private final long eosTokenId;

    /**
     * @param tokenizer the model's tokenizer
     * @param specialTokens the special tokens of the model
     * @param bosTokenId the token ID starting the prompt
     * @param eosTokenId the token ID ending the prompt
     */
    GlinerPromptBuilder(HuggingFaceTokenizer tokenizer, SpecialTokens specialTokens, long bosTokenId, long eosTokenId) {
        this.tokenizer = tokenizer;
        this.specialTokens = specialTokens;
        this.bosTokenId = bosTokenId;
        this.eosTokenId = eosTokenId;
    }

    SpecialTokens specialTokens() {
        return specialTokens;
    }

    /**
     * Splits the text into words, dropping words without tokens (e.g. a stray zero-width character): they have no
     * position in the prompt, so keeping them would misalign the word indices of the entity spans.
     */
    List<WordSpan> splitTokenizableWords(String text) {
        return splitWords(text).stream()
                .filter(word -> tokenizer.encode(word.lowerText(), false, false).getIds().length > 0).toList();
    }

    /**
     * Builds the GLiNER 2 input: the task schemas separated by {@code [SEP_STRUCT]}, then {@code [SEP_TEXT]} and the
     * lowercased text words.
     *
     * @param schemas the tasks of the prompt, each encoded as {@code ( [P] task ( [marker] label ... ) )}; the marker
     *            positions of the result are in the same order
     * @param words the text words, each of which must encode to at least one token, as the word indices of the
     *            entity spans refer to this list
     */
    EncodedPrompt buildPrompt(List<Schema> schemas, List<WordSpan> words) {
        List<Long> ids = new ArrayList<>();
        ids.add(bosTokenId);
        List<int[]> markerPositions = new ArrayList<>(schemas.size());
        for (int s = 0; s < schemas.size(); s++) {
            if (s > 0) {
                ids.add(specialTokens.sepStruct());
            }
            markerPositions.add(appendSchema(ids, schemas.get(s)));
        }
        ids.add(specialTokens.sepText());

        List<Integer> wordPositions = new ArrayList<>(words.size());
        for (WordSpan word : words) {
            long[] wordIds = tokenizer.encode(word.lowerText(), false, false).getIds();
            if (ids.size() + wordIds.length + 1 > MAX_SEQUENCE_LENGTH) {
                break;
            }
            wordPositions.add(ids.size());
            for (long tokenId : wordIds) {
                ids.add(tokenId);
            }
        }
        ids.add(eosTokenId);

        long[] inputIds = ids.stream().mapToLong(Long::longValue).toArray();
        int[] wPos = wordPositions.stream().mapToInt(Integer::intValue).toArray();
        return new EncodedPrompt(inputIds, markerPositions, wPos);
    }

    /**
     * Appends {@code ( [P] task ( [marker] label ... ) )}.
     */
    private int[] appendSchema(List<Long> ids, Schema schema) {
        appendTokens(ids, "(");
        ids.add(specialTokens.promptStart());
        appendTokens(ids, schema.task());
        appendTokens(ids, "(");
        int[] positions = new int[schema.labels().size()];
        for (int i = 0; i < schema.labels().size(); i++) {
            positions[i] = ids.size();
            ids.add(schema.marker());
            appendTokens(ids, schema.labels().get(i));
        }
        appendTokens(ids, ")");
        appendTokens(ids, ")");
        return positions;
    }

    private void appendTokens(List<Long> target, String text) {
        long[] encoded = tokenizer.encode(text, false, false).getIds();
        for (long id : encoded) {
            target.add(id);
        }
    }

    static List<WordSpan> splitWords(String text) {
        List<WordSpan> words = new ArrayList<>();
        Matcher matcher = WORD_PATTERN.matcher(text);
        while (matcher.find()) {
            words.add(new WordSpan(matcher.start(), matcher.end(),
                    text.substring(matcher.start(), matcher.end()).toLowerCase(Locale.ROOT)));
        }
        return words;
    }

    /**
     * Strips trailing punctuation in linear time.
     */
    static String stripTrailingPunctuation(String s) {
        int end = s.length();
        while (end > 0 && "?!.,;:".indexOf(s.charAt(end - 1)) >= 0) {
            end--;
        }
        return s.substring(0, end);
    }

    static SpecialTokens parseSpecialTokens(Gliner2ConfigDTO config) {
        return new SpecialTokens(config.specialToken("[SEP_STRUCT]", 250102L),
                config.specialToken("[SEP_TEXT]", 250103L), config.specialToken("[P]", 250104L),
                config.specialToken("[L]", 250108L), config.specialToken("[E]", 250106L));
    }
}
