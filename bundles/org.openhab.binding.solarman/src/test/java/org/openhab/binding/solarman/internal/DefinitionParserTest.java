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
package org.openhab.binding.solarman.internal;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.math.BigDecimal;
import java.net.JarURLConnection;
import java.net.URISyntaxException;
import java.net.URL;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Enumeration;
import java.util.List;
import java.util.Objects;
import java.util.jar.JarEntry;
import java.util.stream.Stream;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.junit.jupiter.api.Test;
import org.openhab.binding.solarman.internal.defmodel.InverterDefinition;
import org.openhab.binding.solarman.internal.defmodel.ParameterItem;
import org.openhab.binding.solarman.internal.defmodel.Validation;

/**
 * @author Catalin Sanda - Initial contribution
 */
@NonNullByDefault
public class DefinitionParserTest {
    private static final String YAML_EXTENSION = ".yaml";
    private static final String DIRECTORY_PREFIX = "definitions/";

    private final DefinitionParser definitionParser = new DefinitionParser();

    @Test
    void testInverterDefinitionsCanBeLoaded() throws IOException, URISyntaxException {
        List<String> yamlFiles = scanForYamlFiles(DIRECTORY_PREFIX);
        List<String> definitionIds = extractDefinitionIdFromYamlFiles(yamlFiles);

        assertTrue(definitionIds.contains("test-profile"), "Synthetic profile was not discovered");
        assertTrue(definitionIds.stream().anyMatch(id -> !"test-profile".equals(id)),
                "No bundled device definitions were discovered");
        assertEquals(definitionIds.size(), definitionIds.stream().distinct().count(),
                "Duplicate device definition resources");

        definitionIds.forEach(definitionId -> {
            @Nullable
            InverterDefinition inverterDefinition = definitionParser.parseDefinition(definitionId);
            assertNotNull(inverterDefinition, "Failed to parse inverter definition: " + definitionId);
        });
    }

    @Test
    void testDefinitionFields() {
        InverterDefinition definition = Objects.requireNonNull(definitionParser.parseDefinition("test-profile"));
        assertEquals("test-profile", definition.getInverterDefinitionId());
        assertEquals(List.of(List.of(4, 32, 40), List.of(3, 78, 80), List.of(3, 100, 250)),
                definition.getRequests().stream()
                        .map(request -> List.of(request.getMbFunctioncode(), request.getStart(), request.getEnd()))
                        .toList());

        var battery = definition.getParameters().getFirst();
        assertEquals("Battery", battery.getGroup());
        assertEquals(4, battery.getItems().size());
        ParameterItem energy = battery.getItems().getFirst();
        assertEquals("Total Energy", energy.getName());
        assertEquals("kWh", energy.getUom());
        assertEquals(new BigDecimal("0.1"), energy.getScale());
        assertEquals(new BigDecimal("-2"), energy.getOffset());
        assertEquals(3, energy.getRule());
        assertEquals(List.of(225, 224), energy.getRegisters());
        Validation validation = Objects.requireNonNull(energy.getValidation());
        assertEquals(new BigDecimal("0.1"), validation.getMin());
        assertEquals(new BigDecimal("100.5"), validation.getMax());

        ParameterItem time = battery.getItems().get(1);
        assertEquals("h", time.getUom());
        assertEquals(1, time.getRule());
        assertEquals(List.of(32), time.getRegisters());
        assertNull(time.getIsReadOnly());
        assertEquals(new BigDecimal("0.1"), Objects.requireNonNull(time.getValidation()).getMin());
        assertNull(Objects.requireNonNull(time.getValidation()).getMax());

        ParameterItem chargeLimit = battery.getItems().get(2);
        assertEquals(Boolean.FALSE, chargeLimit.getIsReadOnly());
        assertEquals(List.of(33), chargeLimit.getRegisters());
        ParameterItem mode = battery.getItems().get(3);
        assertTrue(mode.hasLookup());
        assertEquals(List.of(0, 1, 2), mode.getLookup().stream().map(lookup -> lookup.getKey()).toList());
        assertEquals(List.of("Disabled", "Enabled", "Enabled"),
                mode.getLookup().stream().map(lookup -> lookup.getValue()).toList());

        var device = definition.getParameters().get(1);
        assertEquals("Device", device.getGroup());
        assertEquals(Boolean.TRUE, device.getItems().getFirst().getIsstr());
        assertEquals(Boolean.TRUE, device.getItems().getFirst().getIsReadOnly());
        assertEquals(List.of(1, 8, 2, 4, 5, 6, 7, 9), device.getItems().stream().map(ParameterItem::getRule).toList());

        var grid = definition.getParameters().getLast();
        assertEquals("Grid", grid.getGroup());
        assertEquals(List.of(78, 80), grid.getItems().getFirst().getRegisters());
    }

    @Test
    void missingDefinitionIsRejected() {
        assertNull(definitionParser.parseDefinition("nonexistent-test-profile"));
    }

    @Test
    void malformedDefinitionIsRejected() {
        assertNotNull(getClass().getResource("/definitions/invalid/malformed.yaml"));
        assertNull(definitionParser.parseDefinition("invalid/malformed"));
    }

    private static List<String> extractDefinitionIdFromYamlFiles(List<String> yamlFiles) {
        return yamlFiles.stream()
                .map(file -> file.substring(DIRECTORY_PREFIX.length(), file.length() - YAML_EXTENSION.length()))
                .toList();
    }

    public List<String> scanForYamlFiles(String directoryPath) throws IOException, URISyntaxException {
        List<String> yamlFiles = new ArrayList<>();
        ClassLoader classLoader = Objects.requireNonNull(DefinitionParserTest.class.getClassLoader());
        Enumeration<URL> resources = classLoader.getResources(directoryPath);
        for (URL resource : Collections.list(resources)) {
            if ("file".equals(resource.getProtocol())) {
                try (Stream<Path> files = Files.list(Paths.get(resource.toURI()))) {
                    files.filter(Files::isRegularFile).map(path -> path.getFileName().toString())
                            .filter(name -> name.endsWith(YAML_EXTENSION)).map(name -> directoryPath + name)
                            .forEach(yamlFiles::add);
                }
            } else if (resource.openConnection() instanceof JarURLConnection connection) {
                connection.setUseCaches(false);
                try (var jar = connection.getJarFile()) {
                    jar.stream().filter(entry -> !entry.isDirectory()).map(JarEntry::getName)
                            .filter(name -> name.startsWith(directoryPath) && name.endsWith(YAML_EXTENSION))
                            .filter(name -> !name.substring(directoryPath.length()).contains("/"))
                            .forEach(yamlFiles::add);
                }
            }
        }
        return yamlFiles;
    }
}
