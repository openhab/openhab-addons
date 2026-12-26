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
package org.openhab.persistence.mvstore.internal;

import java.io.IOException;
import java.util.List;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.openhab.core.types.State;
import org.openhab.core.types.TypeParser;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.google.gson.TypeAdapter;
import com.google.gson.stream.JsonReader;
import com.google.gson.stream.JsonToken;
import com.google.gson.stream.JsonWriter;

/**
 * A Gson {@link TypeAdapter} for openHAB {@link State} values.
 *
 * @author Pauli Anttila - Initial contribution
 */
@NonNullByDefault
class StateTypeAdapter extends TypeAdapter<State> {
    private static final String TYPE_SEPARATOR = "@@@";

    private final Logger logger = LoggerFactory.getLogger(StateTypeAdapter.class);

    @Override
    public @Nullable State read(JsonReader reader) throws IOException {
        JsonToken token = reader.peek();
        if (token != JsonToken.STRING) {
            logger.debug("Couldn't deserialize state: expected a string but was '{}'", token);
            reader.skipValue();
            return null;
        }
        String value = reader.nextString();
        String valueTypeName = null;
        try {
            int index = value.indexOf(TYPE_SEPARATOR);
            if (index == -1) {
                logger.debug("Couldn't deserialize state '{}': type separator '{}' not found", value, TYPE_SEPARATOR);
                return null;
            }
            valueTypeName = value.substring(0, index);
            String valueAsString = value.substring(index + TYPE_SEPARATOR.length());

            Class<?> clazz = Class.forName(valueTypeName);
            if (!State.class.isAssignableFrom(clazz)) {
                logger.debug("Couldn't deserialize state '{}': persisted type '{}' not a State", value, valueTypeName);
                return null;
            }
            @SuppressWarnings("unchecked")
            Class<? extends State> valueType = (Class<? extends State>) clazz;
            State state = TypeParser.parseState(List.of(valueType), valueAsString);
            if (state == null) {
                logger.debug("Couldn't deserialize state '{}': value could not be parsed into '{}'", value,
                        valueTypeName);
                return null;
            }
            return state;
        } catch (ClassNotFoundException e) {
            logger.debug("Couldn't deserialize state '{}': persisted type '{}' not a class", value, valueTypeName);
            return null;
        }
    }

    @Override
    public void write(JsonWriter writer, @Nullable State state) throws IOException {
        if (state == null) {
            writer.nullValue();
            return;
        }
        String value = state.getClass().getName() + TYPE_SEPARATOR + state.toFullString();
        writer.value(value);
    }
}
