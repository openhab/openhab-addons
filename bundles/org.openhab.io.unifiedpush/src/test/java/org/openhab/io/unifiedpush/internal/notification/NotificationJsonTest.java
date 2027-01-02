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
package org.openhab.io.unifiedpush.internal.notification;

import static org.junit.jupiter.api.Assertions.*;

import java.nio.charset.StandardCharsets;
import java.time.Instant;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.junit.jupiter.api.Test;
import org.openhab.io.unifiedpush.internal.crypto.WebPushEncryptor;
import org.openhab.io.unifiedpush.internal.notification.Notification.Action;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

/**
 * Tests for {@link NotificationJson} and the factory methods of {@link Notification}.
 *
 * @author Dominik Heidinger - Initial contribution
 */
@NonNullByDefault
class NotificationJsonTest {

    private static final Instant T0 = Instant.parse("2026-11-25T10:02:00Z");
    private static final int MAX = WebPushEncryptor.MAX_PLAINTEXT_LENGTH;

    private static Notification full(String message) {
        return Notification.notification(T0, "alice", message, "garage", "warning", "Garage", "garage-door",
                "ui:/basicui/app?sitemap=home&w=0100", "item:Cam_Snapshot", "Close=command:GarageDoor:DOWN", null,
                "invalid");
    }

    private static JsonObject parse(byte[] json) {
        return JsonParser.parseString(new String(json, StandardCharsets.UTF_8)).getAsJsonObject();
    }

    @Test
    void notificationHasCloudFormat() {
        Notification notification = full("Garage door open");

        JsonObject json = NotificationJson.toJson(notification);

        assertEquals(notification.id(), json.get("_id").getAsString());
        assertEquals("2026-11-25T10:02:00.000Z", json.get("created").getAsString());
        assertEquals("Garage door open", json.get("message").getAsString());
        assertEquals("garage", json.get("icon").getAsString());
        assertEquals("warning", json.get("severity").getAsString());
        assertNull(json.get("broadcast"));
        assertNull(json.get("truncated"));
        JsonObject payload = json.getAsJsonObject("payload");
        assertEquals("notification", payload.get("type").getAsString());
        assertEquals("Garage door open", payload.get("message").getAsString());
        assertEquals("Garage", payload.get("title").getAsString());
        assertEquals("garage", payload.get("icon").getAsString());
        assertEquals("warning", payload.get("tag").getAsString());
        assertEquals("garage-door", payload.get("reference-id").getAsString());
        assertEquals("ui:/basicui/app?sitemap=home&w=0100", payload.get("on-click").getAsString());
        assertEquals("item:Cam_Snapshot", payload.get("media-attachment-url").getAsString());
        assertEquals(1, payload.getAsJsonArray("actions").size(), "invalid and missing buttons are skipped");
        JsonObject action = payload.getAsJsonArray("actions").get(0).getAsJsonObject();
        assertEquals("Close", action.get("title").getAsString());
        assertEquals("command:GarageDoor:DOWN", action.get("action").getAsString());
    }

    @Test
    void optionalFieldsAreOmitted() {
        JsonObject json = NotificationJson
                .toJson(Notification.notification(T0, null, "Hello", "", null, null, null, null, null));

        assertTrue(json.get("broadcast").getAsBoolean());
        assertNull(json.get("icon"));
        JsonObject payload = json.getAsJsonObject("payload");
        assertEquals(2, payload.size(), payload.toString());
    }

    @Test
    void hideCommand() {
        JsonObject json = NotificationJson.toJson(Notification.hide(T0, "alice", "garage-door", null));

        assertNull(json.get("message"));
        JsonObject payload = json.getAsJsonObject("payload");
        assertEquals("hideNotification", payload.get("type").getAsString());
        assertEquals("garage-door", payload.get("reference-id").getAsString());
        assertNull(payload.get("tag"));
    }

    @Test
    void logNotificationHasNoPayload() {
        JsonObject json = NotificationJson.toJson(Notification.log(T0, "Backup done", "info", "info"));

        assertEquals("Backup done", json.get("message").getAsString());
        assertEquals("info", json.get("severity").getAsString());
        assertTrue(json.get("broadcast").getAsBoolean());
        assertNull(json.get("payload"));
    }

    @Test
    void smallPayloadIsComplete() {
        Notification notification = full("Garage door open");

        byte[] payload = NotificationJson.toPayload(notification, MAX);

        assertEquals(NotificationJson.toJson(notification), parse(payload));
    }

    @Test
    void buttonsAndMediaAreDroppedFirst() {
        Notification notification = Notification.notification(T0, "alice", "Garage door open", null, null, "Garage",
                null, null, "https://example.org/" + "x".repeat(MAX), "Close=command:GarageDoor:DOWN");

        JsonObject json = parse(NotificationJson.toPayload(notification, MAX));

        assertTrue(json.get("truncated").getAsBoolean());
        JsonObject payload = json.getAsJsonObject("payload");
        assertNull(payload.get("actions"));
        assertNull(payload.get("media-attachment-url"));
        assertEquals(notification.message(), payload.get("message").getAsString(), "message is kept");
        assertEquals("Garage", payload.get("title").getAsString());
    }

    @Test
    void longMessageIsShortened() {
        String message = "Ä€😀".repeat(2000);
        Notification notification = full(message);

        byte[] bytes = NotificationJson.toPayload(notification, MAX);

        assertTrue(bytes.length <= MAX, String.valueOf(bytes.length));
        assertTrue(bytes.length > MAX - 20, "uses the available space: " + bytes.length);
        JsonObject json = parse(bytes);
        assertTrue(json.get("truncated").getAsBoolean());
        String shortened = json.get("message").getAsString();
        assertTrue(shortened.endsWith(NotificationJson.ELLIPSIS));
        String prefix = shortened.substring(0, shortened.length() - NotificationJson.ELLIPSIS.length());
        assertTrue(message.startsWith(prefix), "no code point is cut in half");
        assertEquals(shortened, json.getAsJsonObject("payload").get("message").getAsString());
        assertEquals("Garage", json.getAsJsonObject("payload").get("title").getAsString());
    }

    @Test
    void hugeOptionalFieldsFallBackToMinimalEntry() {
        Notification notification = Notification.notification(T0, "alice", "Garage door open", null, null,
                "t".repeat(5000), null, null, null);

        byte[] bytes = NotificationJson.toPayload(notification, MAX);

        assertTrue(bytes.length <= MAX);
        JsonObject json = parse(bytes);
        assertEquals(notification.id(), json.get("_id").getAsString());
        assertTrue(json.get("truncated").getAsBoolean());
        JsonObject payload = json.getAsJsonObject("payload");
        assertEquals("Garage door open", payload.get("message").getAsString());
        assertNull(payload.get("title"));
    }

    @Test
    void smallerLimitForRetry() {
        Notification notification = full("x".repeat(3000));

        byte[] bytes = NotificationJson.toPayload(notification, 1000);

        assertTrue(bytes.length <= 1000);
        assertTrue(parse(bytes).get("truncated").getAsBoolean());
    }

    @Test
    void actionButtonParsing() {
        assertEquals(new Action("Open", "ui:/page/x"), Action.parse(" Open = ui:/page/x "));
        assertEquals(new Action("Link", "https://example.org/?a=b"), Action.parse("Link=https://example.org/?a=b"));
        assertNull(Action.parse(null));
        assertNull(Action.parse("no separator"));
        assertNull(Action.parse("=missing label"));
        assertNull(Action.parse("missing action="));
    }
}
