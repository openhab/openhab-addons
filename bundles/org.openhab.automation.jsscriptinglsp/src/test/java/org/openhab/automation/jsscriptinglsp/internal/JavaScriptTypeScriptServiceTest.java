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
package org.openhab.automation.jsscriptinglsp.internal;

import static org.junit.jupiter.api.Assertions.assertTrue;

import org.eclipse.lsp4j.Hover;
import org.eclipse.lsp4j.MarkupContent;
import org.eclipse.lsp4j.Position;
import org.junit.jupiter.api.Test;

class JavaScriptTypeScriptServiceTest {
    @Test
    void providesOpenhabCompletionsAndDocumentation() {
        try (JavaScriptTypeScriptService service = new JavaScriptTypeScriptService()) {
            service.warmUp();
            String uri = "file:///example.js";
            String completionSource = "items.";
            service.updateDocument(uri, completionSource, 1);

            assertTrue(service.completions(uri, new Position(0, completionSource.length())).stream()
                    .anyMatch(item -> "getItem".equals(item.getLabel())));

            String hoverSource = "items.getItem";
            service.updateDocument(uri, hoverSource, 2);
            Hover hover = service.hover(uri, new Position(0, hoverSource.indexOf("getItem") + 2));
            if (hover == null) {
                throw new AssertionError("Expected type information for items.getItem");
            }
            var contents = hover.getContents();
            if (contents == null || !contents.isRight()) {
                throw new AssertionError("Expected Markdown hover content");
            }
            MarkupContent content = contents.getRight();
            if (content == null) {
                throw new AssertionError("Expected Markdown hover content");
            }
            assertTrue(content.getValue().contains("Gets an openHAB Item."));
        }
    }
}
