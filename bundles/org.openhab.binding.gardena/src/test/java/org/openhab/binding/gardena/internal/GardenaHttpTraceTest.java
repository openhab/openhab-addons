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
package org.openhab.binding.gardena.internal;

import static org.junit.jupiter.api.Assertions.*;

import java.util.Set;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jetty.http.HttpFields;
import org.eclipse.jetty.util.Fields;
import org.junit.jupiter.api.Test;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

/**
 * Tests redaction of the Gardena HTTP trace.
 *
 * @author Leo Siepel - Initial contribution
 */
@NonNullByDefault
public class GardenaHttpTraceTest {
    private final GardenaHttpTrace trace = new GardenaHttpTrace("test-api-key", "test-client-secret");

    @Test
    public void redactsCredentialAndRedirectHeaders() {
        HttpFields headers = HttpFields.build().add("aUtHoRiZaTiOn", "Bearer bearer-value")
                .add("X-Api-Key", "test-api-key").add("Set-Cookie", "session=cookie-value")
                .add("Location", "https://example.test/redirect?signed-value")
                .add("WWW-Authenticate", "Bearer error=invalid_token").add("X-Request-Id", "request-id")
                .add("X-Diagnostic", "received test-client-secret");

        String text = trace.headers(headers);

        assertTrue(text.contains("WWW-Authenticate: Bearer error=invalid_token"));
        assertTrue(text.contains("X-Request-Id: request-id"));
        assertTrue(text.contains("X-Diagnostic: received <redacted>"));
        assertFalse(text.contains("bearer-value"));
        assertFalse(text.contains("test-api-key"));
        assertFalse(text.contains("cookie-value"));
        assertFalse(text.contains("signed-value"));
        assertEquals("Bearer bearer-value", headers.get("Authorization"));
    }

    @Test
    public void showsGrantTypeAndRedactsOtherFormValues() {
        Fields form = new Fields();
        form.add("grant_type", "refresh_token");
        form.add("client_id", "test-api-key");
        form.add("refresh_token", "refresh-value");

        assertEquals(Set.of("grant_type=refresh_token", "client_id=<redacted>", "refresh_token=<redacted>"),
                Set.of(trace.form(form).split("&")));
        assertEquals("refresh-value", form.getValue("refresh_token"));
    }

    @Test
    public void redactsNestedTokensAndWebSocketUrlsWhileKeepingDiagnostics() {
        String body = """
                {"error":"invalid_client","error_description":"Unknown test-api-key",
                 "data":[{"access_token":"access-value","refreshToken":"refresh-value",
                 "attributes":{"url":"wss://example.test/socket?ticket=signed-value","validity":3600}}]}
                """;

        JsonObject logged = JsonParser.parseString(trace.body(body, true)).getAsJsonObject();
        JsonObject item = logged.getAsJsonArray("data").get(0).getAsJsonObject();
        JsonObject attributes = item.getAsJsonObject("attributes");

        assertEquals("invalid_client", logged.get("error").getAsString());
        assertEquals("Unknown <redacted>", logged.get("error_description").getAsString());
        assertEquals("<redacted>", item.get("access_token").getAsString());
        assertEquals("<redacted>", item.get("refreshToken").getAsString());
        assertEquals("<redacted>", attributes.get("url").getAsString());
        assertEquals(3600, attributes.get("validity").getAsInt());
    }

    @Test
    public void handlesEmptyAndNonJsonBodies() {
        assertEquals("(empty)", trace.body("", false));
        assertEquals("Forbidden for <redacted>", trace.body("Forbidden for test-api-key", false));
        assertEquals("(non-JSON body redacted)", trace.body("{\"access_token\":\"token-value\"", true));
    }
}
