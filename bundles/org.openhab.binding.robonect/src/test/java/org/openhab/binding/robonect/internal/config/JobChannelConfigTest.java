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
package org.openhab.binding.robonect.internal.config;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import java.math.BigDecimal;
import java.net.URI;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;

import javax.xml.parsers.DocumentBuilderFactory;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.junit.jupiter.api.Test;
import org.openhab.core.config.core.ConfigDescriptionBuilder;
import org.openhab.core.config.core.ConfigDescriptionParameter;
import org.openhab.core.config.core.ConfigDescriptionParameterBuilder;
import org.openhab.core.config.core.ConfigDescriptionRegistry;
import org.openhab.core.config.core.ConfigUtil;
import org.openhab.core.config.core.Configuration;
import org.openhab.core.config.core.internal.validation.ConfigDescriptionValidatorImpl;
import org.openhab.core.config.core.validation.ConfigValidationException;
import org.openhab.core.i18n.TranslationProvider;
import org.osgi.framework.Bundle;
import org.osgi.framework.BundleContext;
import org.w3c.dom.Element;

/**
 * Tests compatibility with the job channel's legacy duration configuration.
 *
 * @author Nico Brüttner - Initial contribution
 */
@NonNullByDefault
class JobChannelConfigTest {
    @Test
    void shouldValidateLegacyAndCurrentFileConfigurationAgainstMetadata() throws Exception {
        var factory = DocumentBuilderFactory.newInstance();
        factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
        List<ConfigDescriptionParameter> parameters = new ArrayList<>();
        try (var input = Objects.requireNonNull(getClass().getResourceAsStream("/OH-INF/config/config.xml"))) {
            var descriptions = factory.newDocumentBuilder().parse(input).getElementsByTagName("config-description");
            for (int i = 0; i < descriptions.getLength(); i++) {
                Element description = (Element) descriptions.item(i);
                if (!"channel-type:robonect:jobType".equals(description.getAttribute("uri"))) {
                    continue;
                }
                var elements = description.getElementsByTagName("parameter");
                for (int j = 0; j < elements.getLength(); j++) {
                    Element element = (Element) elements.item(j);
                    String name = element.getAttribute("name");
                    if (!"duration".equals(name) && !"durationMinutes".equals(name)) {
                        continue;
                    }
                    assertEquals("integer", element.getAttribute("type"));
                    assertEquals(0, element.getElementsByTagName("default").getLength());
                    parameters
                            .add(ConfigDescriptionParameterBuilder.create(name, ConfigDescriptionParameter.Type.INTEGER)
                                    .withMinimum(new BigDecimal(element.getAttribute("min")))
                                    .withMaximum(new BigDecimal(element.getAttribute("max"))).build());
                }
            }
        }
        assertEquals(2, parameters.size());
        URI uri = URI.create("channel-type:robonect:jobType");
        var description = ConfigDescriptionBuilder.create(uri).withParameters(parameters).build();
        ConfigDescriptionRegistry registry = mock(ConfigDescriptionRegistry.class);
        when(registry.getConfigDescription(uri)).thenReturn(description);
        BundleContext context = mock(BundleContext.class);
        when(context.getBundle()).thenReturn(mock(Bundle.class));
        var validator = new ConfigDescriptionValidatorImpl(context, registry, mock(TranslationProvider.class));

        // The Thing DSL supplies numeric values as BigDecimal in the channel configuration.
        var legacy = new Configuration(Map.of("duration", new BigDecimal("180")));
        assertDoesNotThrow(() -> validator.validate(legacy.getProperties(), uri));
        ConfigUtil.applyDefaultConfiguration(legacy, description);
        assertEquals(180, Objects.requireNonNull(legacy.as(JobChannelConfig.class)).getDurationMinutes());
        assertDoesNotThrow(() -> validator.validate(Map.of("duration", BigDecimal.ZERO), uri));
        assertDoesNotThrow(() -> validator.validate(Map.of("durationMinutes", BigDecimal.ONE), uri));
        assertDoesNotThrow(() -> validator
                .validate(Map.of("duration", new BigDecimal("180"), "durationMinutes", new BigDecimal("90")), uri));
        assertThrows(ConfigValidationException.class,
                () -> validator.validate(Map.of("duration", new BigDecimal("1440")), uri));
        assertThrows(ConfigValidationException.class,
                () -> validator.validate(Map.of("durationMinutes", BigDecimal.ZERO), uri));
    }
}
