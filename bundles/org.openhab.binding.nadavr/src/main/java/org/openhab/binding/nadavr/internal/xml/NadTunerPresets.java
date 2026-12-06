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
package org.openhab.binding.nadavr.internal.xml;

import static org.openhab.binding.nadavr.internal.NadAvrBindingConstants.*;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;

import javax.xml.namespace.QName;
import javax.xml.stream.XMLEventReader;
import javax.xml.stream.XMLInputFactory;
import javax.xml.stream.XMLStreamException;
import javax.xml.stream.events.Attribute;
import javax.xml.stream.events.StartElement;
import javax.xml.stream.events.XMLEvent;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.openhab.binding.nadavr.internal.NadException;
import org.openhab.core.OpenHAB;

/**
 * The {@link NadTunerPresets} class reads the user's tuner preset names from an XML file, for example:
 *
 * <pre>
 * &lt;preset id="01"&gt;&lt;band&gt;FM&lt;/band&gt;&lt;frequency&gt;106.7&lt;/frequency&gt;&lt;name&gt;WKRU&lt;/name&gt;&lt;/preset&gt;
 * </pre>
 *
 * @author Dave J Schoepel - Initial contribution
 */
@NonNullByDefault
public final class NadTunerPresets {

    private NadTunerPresets() {
    }

    /**
     * Resolves the configured file name. A relative name is taken from the openHAB configuration folder.
     *
     * @param fileName file name from the thing configuration
     * @return the path of the preset file
     */
    public static Path resolve(String fileName) {
        Path path = Path.of(fileName);
        return path.isAbsolute() ? path : Path.of(OpenHAB.getConfigFolder()).resolve(path);
    }

    /**
     * Reads all presets from the file. A preset with an empty band, frequency or name makes the file invalid.
     *
     * @param file the preset file
     * @return the presets by two-digit preset number, e.g. "01"
     * @throws NadException if the file cannot be read or is not valid, with a message for the user
     */
    public static Map<String, NadPreset> load(Path file) throws NadException {
        XMLInputFactory factory = XMLInputFactory.newInstance();
        // The file comes from the user, so it may not pull in other files or URLs
        factory.setProperty(XMLInputFactory.SUPPORT_DTD, false);
        factory.setProperty(XMLInputFactory.IS_SUPPORTING_EXTERNAL_ENTITIES, false);

        Map<String, NadPreset> presets = new HashMap<>();
        try (InputStream input = Files.newInputStream(file)) {
            XMLEventReader reader = factory.createXMLEventReader(input);
            try {
                NadPreset preset = new NadPreset("", "", "", "");
                while (reader.hasNext()) {
                    XMLEvent event = reader.nextEvent();
                    if (event.isStartElement()) {
                        StartElement element = event.asStartElement();
                        switch (element.getName().getLocalPart()) {
                            case "preset" -> {
                                preset = new NadPreset("", "", "", "");
                                Attribute id = element.getAttributeByName(new QName("id"));
                                if (id != null) {
                                    preset.setId(id.getValue());
                                }
                            }
                            case "band" -> preset.setBand(readText(reader));
                            case "frequency" -> preset.setFrequency(readText(reader));
                            case "name" -> preset.setName(readText(reader));
                            default -> {
                            }
                        }
                    } else if (event.isEndElement()
                            && NAD_PRESET.equalsIgnoreCase(event.asEndElement().getName().getLocalPart())) {
                        if (NOT_SET.equals(preset.getBand()) || NOT_SET.equals(preset.getFrequency())
                                || NOT_SET.equals(preset.getName())) {
                            throw new NadException("Preset " + preset.getID() + " in " + file
                                    + " has an empty band, frequency or name");
                        }
                        presets.put(presetKey(preset.getID()), preset);
                    }
                }
            } finally {
                reader.close();
            }
        } catch (NoSuchFileException e) {
            throw new NadException("The tuner preset file " + file + " was not found", e);
        } catch (IOException e) {
            throw new NadException("The tuner preset file " + file + " could not be read: " + e.getMessage(), e);
        } catch (XMLStreamException e) {
            throw new NadException("The tuner preset file " + file + " is not valid: " + e.getMessage(), e);
        }
        return presets;
    }

    /**
     * Returns the key for a preset number, so that "1" and "01" both find preset 1.
     *
     * @param id preset number
     * @return the number with at least two digits
     */
    public static String presetKey(String id) {
        return id.length() < 2 ? "0" + id : id;
    }

    private static String readText(XMLEventReader reader) throws XMLStreamException {
        XMLEvent next = reader.nextEvent();
        return next.isCharacters() ? next.asCharacters().getData() : NOT_SET;
    }
}
