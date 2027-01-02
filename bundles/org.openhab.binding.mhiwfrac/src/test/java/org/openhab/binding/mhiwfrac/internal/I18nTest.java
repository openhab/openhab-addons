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
package org.openhab.binding.mhiwfrac.internal;

import static org.junit.jupiter.api.Assertions.*;

import java.io.IOException;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.Properties;
import java.util.TreeMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import javax.xml.parsers.DocumentBuilderFactory;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.junit.jupiter.api.Test;
import org.openhab.binding.mhiwfrac.internal.handler.MhiWfracHandlerTestAccess;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;

/**
 * The default translation file matches the XML descriptors and holds every status text key the code uses.
 *
 * @author Thomas May - Initial contribution
 */
@NonNullByDefault
class I18nTest {
    private static final Path OH_INF = Path.of("src/main/resources/OH-INF");
    private static final String B = "mhiwfrac";

    private static Properties translations() throws IOException {
        Properties p = new Properties();
        try (Reader r = Files.newBufferedReader(OH_INF.resolve("i18n/" + B + ".properties"), StandardCharsets.UTF_8)) {
            p.load(r);
        }
        return p;
    }

    private static Document xml(String file) throws Exception {
        return DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(OH_INF.resolve(file).toFile());
    }

    private static @Nullable String text(Element parent, String tag) {
        for (Node n = parent.getFirstChild(); n != null; n = n.getNextSibling()) {
            if (n instanceof Element e && tag.equals(e.getLocalName() != null ? e.getLocalName() : e.getTagName())) {
                return e.getTextContent().replaceAll("\\s+", " ").trim();
            }
        }
        return null;
    }

    private static void put(Map<String, String> m, String key, @Nullable String value) {
        if (value != null) {
            m.put(key, value);
        }
    }

    private static Iterable<Element> elements(NodeList list) {
        return () -> Stream.iterate(0, i -> i < list.getLength(), i -> i + 1).map(i -> (Element) list.item(i))
                .iterator();
    }

    /** All keys the XML descriptors define, with their English text. */
    private static Map<String, String> expected() throws Exception {
        Map<String, String> m = new TreeMap<>();
        Element addon = xml("addon/addon.xml").getDocumentElement();
        put(m, "addon." + B + ".name", text(addon, "name"));
        put(m, "addon." + B + ".description", text(addon, "description"));

        Document things = xml("thing/thing-types.xml");
        for (String tag : new String[] { "thing-type" }) {
            for (Element t : elements(things.getElementsByTagName(tag))) {
                String id = t.getAttribute("id");
                put(m, "thing-type." + B + "." + id + ".label", text(t, "label"));
                put(m, "thing-type." + B + "." + id + ".description", text(t, "description"));
                for (Element g : elements(t.getElementsByTagName("parameter-group"))) {
                    String k = "thing-type.config." + B + "." + id + ".group." + g.getAttribute("name");
                    put(m, k + ".label", text(g, "label"));
                    put(m, k + ".description", text(g, "description"));
                }
                for (Element p : elements(t.getElementsByTagName("parameter"))) {
                    String k = "thing-type.config." + B + "." + id + "." + p.getAttribute("name");
                    put(m, k + ".label", text(p, "label"));
                    put(m, k + ".description", text(p, "description"));
                }
            }
        }
        for (Element c : elements(things.getElementsByTagName("channel-type"))) {
            String k = "channel-type." + B + "." + c.getAttribute("id");
            put(m, k + ".label", text(c, "label"));
            put(m, k + ".description", text(c, "description"));
            for (Element o : elements(c.getElementsByTagName("option"))) {
                put(m, k + ".state.option." + o.getAttribute("value"), o.getTextContent().trim());
            }
        }
        return m;
    }

    @Test
    void translationsMatchDescriptors() throws Exception {
        Properties p = translations();
        Map<String, String> expected = expected();
        for (Map.Entry<String, String> e : expected.entrySet()) {
            assertEquals(e.getValue(), p.getProperty(e.getKey()), "translation of " + e.getKey());
        }
        for (String key : p.stringPropertyNames()) {
            assertTrue(expected.containsKey(key) || key.startsWith("offline.") || key.startsWith("online.")
                    || key.startsWith("discovery."), "unused key " + key);
        }
    }

    @Test
    void statusTextKeysExist() throws Exception {
        Properties p = translations();
        Pattern use = Pattern.compile("\"(?:@text/)?((?:offline|online|discovery)\\.[a-z0-9.-]+)");
        int found = 0;
        try (Stream<Path> files = Files.walk(Path.of("src/main/java"))) {
            for (Path f : files.filter(x -> x.toString().endsWith(".java")).toList()) {
                Matcher m = use.matcher(Files.readString(f));
                while (m.find()) {
                    found++;
                    assertNotNull(p.getProperty(m.group(1)), m.group(1) + " used in " + f.getFileName());
                }
            }
        }
        assertEquals(4, found, "status and discovery text keys used in the code");
    }

    @Test
    void statusTextArgumentIsSafe() {
        assertEquals("@text/offline.x [\"a; 'b'\"]", MhiWfracHandlerTestAccess.statusText("offline.x", "a, \"b\""));
        assertEquals("@text/offline.x [\"\"]", MhiWfracHandlerTestAccess.statusText("offline.x", null));
    }
}
