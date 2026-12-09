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
package org.openhab.binding.homeassistant.internal;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.graalvm.polyglot.Context;
import org.graalvm.polyglot.HostAccess;
import org.graalvm.polyglot.PolyglotException;
import org.graalvm.polyglot.Value;
import org.graalvm.polyglot.proxy.ProxyExecutable;
import org.graalvm.python.embedding.GraalPyResources;
import org.graalvm.python.embedding.VirtualFileSystem;
import org.openhab.binding.homeassistant.internal.config.dto.MqttComponentConfig;
import org.openhab.binding.homeassistant.internal.exception.ConfigurationException;
import org.openhab.core.OpenHAB;
import org.osgi.service.component.annotations.Activate;
import org.osgi.service.component.annotations.Component;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Centralizes all calls into python to ensure thread safety and a single cached context
 *
 * @author Cody Cutrer - Initial contribution
 * @author Cody Cutrer - MQTT payload encoding
 */
@NonNullByDefault
@Component(service = HomeAssistantPythonBridge.class)
public class HomeAssistantPythonBridge {
    private static final String PYTHON = "python";
    private final Logger logger = LoggerFactory.getLogger(HomeAssistantPythonBridge.class);
    private final Context context;
    private final Value newRawTemplateMeth, newCommandTemplateMeth, newValueTemplateMeth, renderCommandTemplateMeth,
            renderValueTemplateMeth, renderCommandTemplateWithVariablesMeth, parseTemporalStateMeth,
            parseSirenStateMeth, processDiscoveryConfigMeth, listMeth, decodePayloadMeth, encodePayloadMeth;

    @Activate
    public HomeAssistantPythonBridge() {
        VirtualFileSystem vfs = VirtualFileSystem.newBuilder().resourceLoadingClass(HomeAssistantPythonBridge.class)
                .build();

        // Set cache path if not already configured (e.g., by test environment)
        if (System.getProperty("polyglot.engine.userResourceCache") == null) {
            File cachePath = Path.of(OpenHAB.getUserDataFolder(), "cache", "org.graalvm.polyglot").toFile();
            System.setProperty("polyglot.engine.userResourceCache", cachePath.getAbsolutePath());
        }
        // Templates come from MQTT messages, so they must not be able to use Java objects. GraalPy allows access to all
        // public members by default, which includes reflection. Only the maps with the template variables and the
        // elements of lists are needed.
        HostAccess hostAccess = HostAccess.newBuilder().allowMapAccess(true).allowListAccess(true).build();
        context = GraalPyResources.contextBuilder(vfs).allowHostAccess(hostAccess).logHandler(new LogHandler(logger))
                .option("engine.WarnInterpreterOnly", "false").build();

        Value bindings = context.getBindings(PYTHON);

        context.eval(PYTHON,
                """
                        # we need to set up the path just like it would have been set up on Linux, even if we're
                        # on Windows
                        from datetime import date, datetime, time
                        import os
                        import sys

                        try:
                            import requests
                            requests.urllib3.disable_warnings(requests.urllib3.exceptions.InsecureRequestWarning)
                        except Exception:
                            pass

                        if os.sep != '/':
                            sys.path.append(os.path.join(sys.prefix, "lib", "python%d.%d" % sys.version_info[:2], "site-packages"))

                        # dateutil.tz only tolerates an ImportError from its Windows registry support, but on GraalPy
                        # for Windows that module fails otherwise (ctypes needs the NFI native backend, and winreg
                        # lacks ConnectRegistry). Blocking it makes dateutil fall back as it does on other platforms.
                        sys.modules['dateutil.tz.win'] = None

                        from dateutil.parser import parse
                        from homeassistant.helpers.template import Template
                        from homeassistant.components.mqtt.models import MqttCommandTemplate, MqttValueTemplate
                        from homeassistant.components.mqtt.discovery import process_discovery_config
                        from homeassistant.components.mqtt.siren import parse_siren_state

                        def new_raw_template(template):
                            return Template(template)

                        def new_command_template(template):
                            return MqttCommandTemplate(template)

                        def render_command_template(template, value, raw, temporal_type=None):
                            variables = None
                            if temporal_type is not None:
                                parser = {"date": date, "datetime": datetime, "time": time}[temporal_type]
                                variables = {"value": parser.fromisoformat(str(value))}
                            return render_command_template_with_variables(template, value, raw, variables)

                        def parse_temporal_state(payload, temporal_type):
                            try:
                                value = parse(payload)
                            except (ValueError, OverflowError):
                                return None
                            if temporal_type == "DATE":
                                value = value.date()
                            elif temporal_type == "TIME":
                                value = value.time()
                            return value.isoformat()

                        def render_command_template_with_variables(template, value, raw, variables):
                            result = template.render(value=value, variables=variables)
                            if raw:
                                return result.decode("latin-1") if isinstance(result, bytes) else None
                            return result

                        def new_value_template(template):
                            return MqttValueTemplate(template)

                        def render_value_template(template, payload, default, raw, variables=None):
                            if raw:
                                payload = payload.encode("latin-1")
                            result = template.render_with_possible_json_value(payload=payload, default=default, variables=variables)
                            return result.decode("latin-1") if isinstance(result, (bytes, bytearray)) else result

                        def decode_payload(payload, encoding):
                            try:
                                return payload.encode("latin-1").decode(encoding)
                            except (LookupError, UnicodeError):
                                return None

                        def encode_payload(payload, encoding):
                            try:
                                return payload.encode(encoding).decode("latin-1")
                            except (LookupError, UnicodeError):
                                return None
                        """);

        newRawTemplateMeth = bindings.getMember("new_raw_template");
        newCommandTemplateMeth = bindings.getMember("new_command_template");
        renderCommandTemplateMeth = bindings.getMember("render_command_template");
        renderCommandTemplateWithVariablesMeth = bindings.getMember("render_command_template_with_variables");
        newValueTemplateMeth = bindings.getMember("new_value_template");
        renderValueTemplateMeth = bindings.getMember("render_value_template");
        decodePayloadMeth = bindings.getMember("decode_payload");
        encodePayloadMeth = bindings.getMember("encode_payload");
        parseSirenStateMeth = bindings.getMember("parse_siren_state");
        parseTemporalStateMeth = bindings.getMember("parse_temporal_state");
        processDiscoveryConfigMeth = bindings.getMember("process_discovery_config");
        listMeth = bindings.getMember("list");
    }

    public Value newRawTemplate(String template) {
        return newRawTemplateMeth.execute(template);
    }

    public Value newCommandTemplate(Value template) {
        return newCommandTemplateMeth.execute(template);
    }

    @Nullable
    Object renderCommandTemplate(Value template, Object value, boolean raw, @Nullable String temporalType) {
        return commandResult(renderCommandTemplateMeth.execute(template, value, raw, temporalType), raw);
    }

    @SuppressWarnings("unchecked")
    public Map<String, @Nullable Object> parseSirenState(String payload, String stateOn, String stateOff) {
        return (Map<String, @Nullable Object>) Objects
                .requireNonNull(toJava(parseSirenStateMeth.execute(payload, stateOn, stateOff)));
    }

    public @Nullable String parseTemporalState(String payload, String temporalType) {
        Value parsed = parseTemporalStateMeth.execute(payload, temporalType);
        return parsed.isNull() ? null : parsed.asString();
    }

    @Nullable
    Object renderCommandTemplate(Value template, Object value, boolean raw, Map<String, @Nullable Object> variables) {
        return commandResult(renderCommandTemplateWithVariablesMeth.execute(template, value, raw, variables), raw);
    }

    private static @Nullable Object commandResult(Value result, boolean raw) {
        if (result.isNull()) {
            return null;
        }
        // Python uses Latin-1 to carry verified bytes through the polyglot string API.
        String text = result.asString();
        return raw ? text.getBytes(StandardCharsets.ISO_8859_1) : text;
    }

    public Value newValueTemplate(Value template) {
        return newValueTemplateMeth.execute(template);
    }

    String renderValueTemplate(Value template, Object payload, String defaultValue, boolean raw) {
        return renderValueTemplateMeth.execute(template, payload, defaultValue, raw).asString();
    }

    @Nullable
    String decodePayload(String payload, String encoding) {
        return decodePayloadMeth.execute(payload, encoding).asString();
    }

    @Nullable
    String encodePayload(String payload, String encoding) {
        return encodePayloadMeth.execute(payload, encoding).asString();
    }

    String renderValueTemplate(Value template, Object payload, String defaultValue, boolean raw,
            Map<String, @Nullable Object> variables) {
        return renderValueTemplateMeth.execute(template, payload, defaultValue, raw, variables).asString();
    }

    public List<MqttComponentConfig> processDiscoveryConfig(String topic, String payload) {
        ProxyExecutable onUnsupportedComponent = args -> {
            logger.debug("Skipping component {} with unsupported type {} in Home Assistant device discovery on {}",
                    args[0].asString(), args[1].asString(), topic);
            return null;
        };
        try {
            @SuppressWarnings("unchecked")
            List<Value> configs = (List<Value>) toJava(
                    processDiscoveryConfigMeth.execute(topic, payload, onUnsupportedComponent));
            if (configs == null || configs.isEmpty()) {
                throw new ConfigurationException("Invalid configuration");
            }
            return configs.stream().map(c -> new MqttComponentConfig(this, c)).toList();
        } catch (PolyglotException e) {
            throw new ConfigurationException("Failed to process discovery config for " + topic + ": " + e.getMessage());
        }
    }

    public @Nullable Object toJava(Value value) {
        if (value.isNull()) {
            return null;
        }
        if (value.isBoolean()) {
            return value.asBoolean();
        }
        if (value.isString()) {
            return value.asString();
        }
        if (value.hasArrayElements()) {
            List<@Nullable Object> list = new ArrayList<>();
            for (long i = 0; i < value.getArraySize(); i++) {
                list.add(toJava(value.getArrayElement(i)));
            }
            return list;
        }
        if (value.hasHashEntries()) {
            Map<String, @Nullable Object> map = new LinkedHashMap<>();
            Value iterator = value.getHashKeysIterator();
            while (iterator.hasIteratorNextElement()) {
                Value key = iterator.getIteratorNextElement();
                map.put(key.asString(), toJava(Objects.requireNonNull(value.getHashValue(key))));
            }
            return map;
        }
        // This is a bit of a pain, but Python sets don't act like Arrays, nor
        // can you use `as(List.class)` to have Graal convert them
        if (value.getMetaObject().getMetaSimpleName().equals("set")) {
            Value pyList = listMeth.execute(value);
            @SuppressWarnings("unchecked")
            List<@Nullable Object> list = (List<@Nullable Object>) Objects.requireNonNull(toJava(pyList));
            Set<@Nullable Object> set = new HashSet<@Nullable Object>(list);
            return set;
        }
        // All Python objects "have members", and it's not useful to convert them to a PolyglotMap,
        // so just return the Value directly
        if (value.hasMembers()) {
            return value;
        }
        Object r = value.as(Object.class);
        return r;
    }
}
