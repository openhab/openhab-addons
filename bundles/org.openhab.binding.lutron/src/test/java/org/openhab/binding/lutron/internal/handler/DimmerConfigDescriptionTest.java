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
package org.openhab.binding.lutron.internal.handler;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import java.io.InputStream;
import java.math.BigDecimal;
import java.net.URI;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;

import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilderFactory;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.openhab.binding.lutron.internal.protocol.LutronDuration;
import org.openhab.core.config.core.ConfigDescription;
import org.openhab.core.config.core.ConfigDescriptionBuilder;
import org.openhab.core.config.core.ConfigDescriptionParameter;
import org.openhab.core.config.core.ConfigDescriptionParameterBuilder;
import org.openhab.core.config.core.ConfigDescriptionRegistry;
import org.openhab.core.config.core.internal.validation.ConfigDescriptionValidatorImpl;
import org.openhab.core.config.core.validation.ConfigDescriptionValidator;
import org.openhab.core.config.core.validation.ConfigValidationException;
import org.openhab.core.i18n.TranslationProvider;
import org.osgi.framework.Bundle;
import org.osgi.framework.BundleContext;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.NodeList;

/**
 * Runs openHAB core's configuration validator against the dimmer's fade time parameters from thing-types.xml. Core
 * applies these bounds before the handler is initialized and when Main UI saves a configuration, so they must reject
 * exactly the fade times that {@link LutronDuration} rejects.
 *
 * @author Peter J Wojciechowski - Initial contribution
 */
@NonNullByDefault
public class DimmerConfigDescriptionTest {

    private static final URI DIMMER_CONFIG = URI.create("thing-type:lutron:dimmer");
    private static final List<String> FADE_PARAMETERS = List.of("fadeInTime", "fadeOutTime");

    private @NonNullByDefault({}) ConfigDescription description;
    private @NonNullByDefault({}) ConfigDescriptionValidator validator;

    @BeforeEach
    public void setUp() throws Exception {
        description = ConfigDescriptionBuilder.create(DIMMER_CONFIG).withParameters(dimmerFadeParameters()).build();

        ConfigDescriptionRegistry registry = mock(ConfigDescriptionRegistry.class);
        when(registry.getConfigDescription(DIMMER_CONFIG)).thenReturn(description);
        BundleContext context = mock(BundleContext.class);
        when(context.getBundle()).thenReturn(mock(Bundle.class));
        validator = new ConfigDescriptionValidatorImpl(context, registry, mock(TranslationProvider.class));
    }

    @Test
    public void fadeTimeBoundsAreZeroToTheLongestDuration() {
        assertEquals(FADE_PARAMETERS.size(), description.getParameters().size());
        for (ConfigDescriptionParameter parameter : description.getParameters()) {
            assertEquals(0, BigDecimal.ZERO.compareTo(Objects.requireNonNull(parameter.getMinimum())),
                    parameter.getName());
            assertEquals(0, BigDecimal.valueOf(LutronDuration.MAX_SECONDS)
                    .compareTo(Objects.requireNonNull(parameter.getMaximum())), parameter.getName());
        }
    }

    @Test
    public void coreRejectsFadeTimesThatTheDimmerCannotSend() {
        for (String parameter : FADE_PARAMETERS) {
            for (String seconds : List.of("-2", "-0.01", "14400.01", "18000")) {
                BigDecimal value = new BigDecimal(seconds);
                ConfigValidationException e = assertThrows(ConfigValidationException.class,
                        () -> validator.validate(Map.of(parameter, value), DIMMER_CONFIG), parameter + "=" + seconds);
                assertTrue(e.getValidationMessages().containsKey(parameter), parameter + "=" + seconds);
                assertThrows(IllegalArgumentException.class, () -> new LutronDuration(value),
                        parameter + "=" + seconds);
            }
        }
    }

    @Test
    public void coreAcceptsFadeTimesThatTheDimmerCanSend() {
        for (String parameter : FADE_PARAMETERS) {
            for (String seconds : List.of("0", "0.25", "1", "14400")) {
                BigDecimal value = new BigDecimal(seconds);
                assertDoesNotThrow(() -> validator.validate(Map.of(parameter, value), DIMMER_CONFIG),
                        parameter + "=" + seconds);
                assertDoesNotThrow(() -> new LutronDuration(value), parameter + "=" + seconds);
            }
        }
    }

    private static List<ConfigDescriptionParameter> dimmerFadeParameters() throws Exception {
        DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
        factory.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true);
        factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
        Document document;
        try (InputStream in = Objects.requireNonNull(
                DimmerConfigDescriptionTest.class.getResourceAsStream("/OH-INF/thing/thing-types.xml"))) {
            document = factory.newDocumentBuilder().parse(in);
        }

        NodeList thingTypes = document.getElementsByTagName("thing-type");
        for (int i = 0; i < thingTypes.getLength(); i++) {
            Element thingType = (Element) thingTypes.item(i);
            if (!"dimmer".equals(thingType.getAttribute("id"))) {
                continue;
            }
            List<ConfigDescriptionParameter> parameters = new ArrayList<>();
            NodeList elements = thingType.getElementsByTagName("parameter");
            for (int j = 0; j < elements.getLength(); j++) {
                Element element = (Element) elements.item(j);
                String name = element.getAttribute("name");
                if (!FADE_PARAMETERS.contains(name)) {
                    continue;
                }
                ConfigDescriptionParameterBuilder builder = ConfigDescriptionParameterBuilder.create(name,
                        ConfigDescriptionParameter.Type.valueOf(element.getAttribute("type").toUpperCase(Locale.ROOT)));
                if (element.hasAttribute("min")) {
                    builder.withMinimum(new BigDecimal(element.getAttribute("min")));
                }
                if (element.hasAttribute("max")) {
                    builder.withMaximum(new BigDecimal(element.getAttribute("max")));
                }
                parameters.add(builder.build());
            }
            return parameters;
        }
        throw new IllegalStateException("No dimmer thing type in thing-types.xml");
    }
}
