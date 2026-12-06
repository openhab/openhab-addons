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
package org.openhab.binding.tapocontrol.internal;

import static org.junit.jupiter.api.Assertions.*;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.junit.jupiter.api.Test;

/**
 * Checks the Thing type definitions in OH-INF/thing.
 *
 * @author Christopher Smith - Initial contribution
 */
@NonNullByDefault
public class ThingTypeDefinitionTest {

    private static final Path THING_DIR = Path.of("src/main/resources/OH-INF/thing");
    private static final Pattern CLOUD_BRIDGE_REF = Pattern.compile("<bridge-type-ref\\s+id=\"bridge\"\\s*/>");
    private static final Pattern ACCOUNT_REF = Pattern
            .compile("<bridge-type-ref\\s+bindingId=\"tplinkbridge\"\\s+id=\"account\"\\s*/>");

    /**
     * Thing types that accept the cloud bridge also accept the shared account. Hub children keep the hub as their
     * only parent.
     */
    @Test
    public void thingTypesWithTheCloudBridgeAcceptTheAccountBridge() throws IOException {
        final List<Path> files;
        try (Stream<Path> paths = Files.list(THING_DIR)) {
            files = paths.filter(p -> p.toString().endsWith(".xml")).toList();
        }
        long bridged = 0;
        for (final Path file : files) {
            final String xml = Files.readString(file);
            final long refs = CLOUD_BRIDGE_REF.matcher(xml).results().count();
            assertEquals(refs, ACCOUNT_REF.matcher(xml).results().count(), file.toString());
            bridged += refs;
        }
        assertTrue(bridged > 0);
    }
}
