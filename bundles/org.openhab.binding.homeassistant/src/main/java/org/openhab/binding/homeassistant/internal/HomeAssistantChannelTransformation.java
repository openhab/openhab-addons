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
package org.openhab.binding.homeassistant.internal;

import java.util.Map;
import java.util.Optional;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.graalvm.polyglot.PolyglotException;
import org.graalvm.polyglot.Value;
import org.openhab.binding.homeassistant.internal.component.AbstractComponent;
import org.openhab.core.thing.binding.generic.ChannelTransformation;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Provides a channel transformation for a Home Assistant channel with a
 * Jinja2 template, providing the additional context and extensions required by Home Assistant
 *
 * @author Cody Cutrer - Initial contribution
 * @author Cody Cutrer - Preserve raw command template results
 */
@NonNullByDefault
public class HomeAssistantChannelTransformation extends ChannelTransformation {
    // These map to PayloadSentinen.NONE and PayloadSentinel.DEFAULT in mqtt/models.py
    // NONE is used to indicate that errors should be ignored, and if any happen the original
    // payload should be returned directly
    public static final String PAYLOAD_SENTINEL_NONE = "none";
    public static final String PAYLOAD_SENTINEL_DEFAULT = "default";

    private final Logger logger = LoggerFactory.getLogger(HomeAssistantChannelTransformation.class);

    private final HomeAssistantPythonBridge python;
    private final AbstractComponent<?> component;
    private final Value template;
    private final boolean command;
    private final boolean raw;
    private final String defaultValue;
    private final boolean parseValueAsInteger;
    private final @Nullable String temporalValueType;
    private final Map<String, @Nullable Object> variables;

    public HomeAssistantChannelTransformation(HomeAssistantPythonBridge python, AbstractComponent<?> component,
            Value template, boolean command) {
        this(python, component, template, command, PAYLOAD_SENTINEL_NONE, false, null);
    }

    public HomeAssistantChannelTransformation(HomeAssistantPythonBridge python, AbstractComponent<?> component,
            Value template, boolean command, boolean parseValueAsInteger) {
        this(python, component, template, command, PAYLOAD_SENTINEL_NONE, parseValueAsInteger, null);
    }

    HomeAssistantChannelTransformation(HomeAssistantPythonBridge python, AbstractComponent<?> component, Value template,
            boolean parseValueAsInteger, @Nullable String temporalValueType) {
        this(python, component, template, true, PAYLOAD_SENTINEL_NONE, parseValueAsInteger, temporalValueType);
    }

    public HomeAssistantChannelTransformation(HomeAssistantPythonBridge python, AbstractComponent<?> component,
            Value template, String defaultValue) {
        this(python, component, template, false, defaultValue, false, null);
    }

    HomeAssistantChannelTransformation(HomeAssistantPythonBridge python, AbstractComponent<?> component, Value template,
            String defaultValue, Map<String, @Nullable Object> variables) {
        this(python, component, template, false, defaultValue, false, null,
                component.getConfig().getEncoding().isEmpty(), variables);
    }

    public HomeAssistantChannelTransformation(HomeAssistantPythonBridge python, AbstractComponent<?> component,
            Value template, String defaultValue, boolean rawInput) {
        this(python, component, template, false, defaultValue, false, null, rawInput, Map.of());
    }

    private HomeAssistantChannelTransformation(HomeAssistantPythonBridge python, AbstractComponent<?> component,
            Value template, boolean command, String defaultValue, boolean parseValueAsInteger,
            @Nullable String temporalValueType) {
        this(python, component, template, command, defaultValue, parseValueAsInteger, temporalValueType,
                component.getConfig().getEncoding().isEmpty(), Map.of());
    }

    private HomeAssistantChannelTransformation(HomeAssistantPythonBridge python, AbstractComponent<?> component,
            Value template, boolean command, String defaultValue, boolean parseValueAsInteger,
            @Nullable String temporalValueType, boolean raw, Map<String, @Nullable Object> variables) {
        super((String) null);
        this.python = python;
        this.component = component;
        this.command = command;
        this.raw = raw;
        this.template = command ? python.newCommandTemplate(template) : python.newValueTemplate(template);
        this.defaultValue = defaultValue;
        this.parseValueAsInteger = parseValueAsInteger;
        this.temporalValueType = temporalValueType;
        this.variables = variables;
    }

    @Override
    public boolean isEmpty() {
        return false;
    }

    @Override
    public Optional<String> apply(String value) {
        return transformChannelValue(value) instanceof String text ? Optional.of(text) : Optional.empty();
    }

    @Nullable
    Object transformChannelValue(String value) {
        Object objValue = value;
        if (parseValueAsInteger) {
            try {
                objValue = (int) Float.parseFloat(value);
            } catch (NumberFormatException e) {
                logger.warn("Failed to parse value {} as integer: {}", value, e.getMessage());
                return null;
            }
        }
        return variables.isEmpty() ? transform(objValue) : transform(objValue, variables);
    }

    public @Nullable Object transform(Object value) {
        try {
            return command ? python.renderCommandTemplate(template, value, raw, temporalValueType)
                    : python.renderValueTemplate(template, value, defaultValue, raw);
        } catch (PolyglotException e) {
            logger.warn("Applying template for component {} failed: {}", component.getHaID().toShortTopic(),
                    e.getMessage());
            return null;
        }
    }

    public @Nullable Object transform(Object value, Map<String, @Nullable Object> variables) {
        try {
            return command ? python.renderCommandTemplate(template, value, raw, variables)
                    : python.renderValueTemplate(template, value, defaultValue, raw, variables);
        } catch (PolyglotException e) {
            logger.warn("Applying template for component {} failed: {}", component.getHaID().toShortTopic(),
                    e.getMessage());
            return null;
        }
    }
}
