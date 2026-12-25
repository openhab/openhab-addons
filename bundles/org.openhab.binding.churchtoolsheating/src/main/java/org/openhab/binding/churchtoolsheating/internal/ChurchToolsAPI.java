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
package org.openhab.binding.churchtoolsheating.internal;

import java.io.IOException;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URI;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

/**
 * The {@link ChurchToolsAPI} handles HTTP communication with the ChurchTools
 * REST API.
 *
 * @author itseogo - Initial contribution
 */
@NonNullByDefault
public class ChurchToolsAPI {

    private static final int HTTP_TIMEOUT_MS = 10_000;

    private final String baseUrl;
    private final String token;

    public ChurchToolsAPI(String baseUrl, String token) {
        this.baseUrl = baseUrl.endsWith("/") ? baseUrl.substring(0, baseUrl.length() - 1) : baseUrl;
        this.token = token;
    }

    public List<Resource> getResources(@Nullable Integer filterTypeId) throws Exception {
        URL url = URI.create(baseUrl + "/api/resources").toURL();
        HttpURLConnection conn = (HttpURLConnection) url.openConnection();
        try {
            conn.setConnectTimeout(HTTP_TIMEOUT_MS);
            conn.setReadTimeout(HTTP_TIMEOUT_MS);
            conn.setRequestMethod("GET");
            conn.setRequestProperty("Authorization", "Login " + token);
            conn.setRequestProperty("Accept", "application/json");

            if (conn.getResponseCode() != 200) {
                throw new IOException("Failed : HTTP error code : " + conn.getResponseCode());
            }

            JsonObject jsonResponse;
            try (InputStreamReader reader = new InputStreamReader(conn.getInputStream(), StandardCharsets.UTF_8)) {
                jsonResponse = JsonParser.parseReader(reader).getAsJsonObject();
            }
            JsonArray data = jsonResponse.getAsJsonArray("data");

            List<Resource> resources = new ArrayList<>();
            if (data != null) {
                for (JsonElement el : data) {
                    JsonObject obj = el.getAsJsonObject();
                    Resource res = new Resource();
                    res.id = obj.get("id").getAsInt();
                    res.name = obj.get("name").getAsString();
                    if (obj.has("resourceTypeId") && !obj.get("resourceTypeId").isJsonNull()) {
                        res.resourceTypeId = obj.get("resourceTypeId").getAsInt();
                    }
                    if (filterTypeId == null || filterTypeId.equals(res.resourceTypeId)) {
                        resources.add(res);
                    }
                }
            }
            return resources;
        } finally {
            conn.disconnect();
        }
    }

    public List<Booking> getBookings(int resourceId, boolean onlyConfirmed) throws Exception {
        // Look back 1 day to catch overnight/early morning bookings and events
        // currently in progress
        LocalDate startDate = LocalDate.now().minusDays(1);
        LocalDate nextYear = startDate.plusYears(1);
        String dateStr = startDate.format(DateTimeFormatter.ISO_LOCAL_DATE);
        String toDateStr = nextYear.format(DateTimeFormatter.ISO_LOCAL_DATE);

        // Pass both from_date / to_date and from / to for cross-version compatibility
        String urlString = baseUrl + "/api/bookings?resource_ids[]=" + resourceId + "&from_date=" + dateStr
                + "&to_date=" + toDateStr + "&from=" + dateStr + "&to=" + toDateStr;
        if (onlyConfirmed) {
            urlString += "&status_ids[]=2";
        }
        URL url = URI.create(urlString).toURL();
        HttpURLConnection conn = (HttpURLConnection) url.openConnection();
        try {
            conn.setConnectTimeout(HTTP_TIMEOUT_MS);
            conn.setReadTimeout(HTTP_TIMEOUT_MS);
            conn.setRequestMethod("GET");
            conn.setRequestProperty("Authorization", "Login " + token);
            conn.setRequestProperty("Accept", "application/json");

            if (conn.getResponseCode() != 200) {
                throw new IOException("Failed to fetch bookings: HTTP error code : " + conn.getResponseCode());
            }

            JsonObject jsonResponse;
            try (InputStreamReader reader = new InputStreamReader(conn.getInputStream(), StandardCharsets.UTF_8)) {
                jsonResponse = JsonParser.parseReader(reader).getAsJsonObject();
            }
            JsonArray data = jsonResponse.getAsJsonArray("data");

            List<Booking> bookings = new ArrayList<>();
            if (data != null) {
                for (JsonElement el : data) {
                    JsonObject bookingObj = el.getAsJsonObject();

                    JsonObject base = bookingObj.getAsJsonObject("base");
                    JsonObject calculated = bookingObj.has("calculated") && !bookingObj.get("calculated").isJsonNull()
                            ? bookingObj.getAsJsonObject("calculated")
                            : base;

                    Booking b = new Booking();
                    b.id = base != null && base.has("id") ? base.get("id").getAsInt() : bookingObj.get("id").getAsInt();

                    if (base != null && base.has("title") && !base.get("title").isJsonNull()) {
                        b.caption = base.get("title").getAsString();
                    } else if (bookingObj.has("caption") && !bookingObj.get("caption").isJsonNull()) {
                        b.caption = bookingObj.get("caption").getAsString();
                    } else {
                        b.caption = "Termin";
                    }

                    if (base != null && base.has("subtitle") && !base.get("subtitle").isJsonNull()) {
                        b.subtitle = base.get("subtitle").getAsString();
                    } else if (bookingObj.has("subtitle") && !bookingObj.get("subtitle").isJsonNull()) {
                        b.subtitle = bookingObj.get("subtitle").getAsString();
                    }

                    if (base != null && base.has("note") && !base.get("note").isJsonNull()) {
                        b.note = base.get("note").getAsString();
                    } else if (base != null && base.has("description") && !base.get("description").isJsonNull()) {
                        b.note = base.get("description").getAsString();
                    } else if (bookingObj.has("note") && !bookingObj.get("note").isJsonNull()) {
                        b.note = bookingObj.get("note").getAsString();
                    } else if (bookingObj.has("description") && !bookingObj.get("description").isJsonNull()) {
                        b.note = bookingObj.get("description").getAsString();
                    }

                    String startStr = calculated != null && calculated.has("startDate")
                            && !calculated.get("startDate").isJsonNull() ? calculated.get("startDate").getAsString()
                                    : null;
                    String endStr = calculated != null && calculated.has("endDate")
                            && !calculated.get("endDate").isJsonNull() ? calculated.get("endDate").getAsString() : null;

                    ZonedDateTime parsedStart = parseDate(startStr);
                    ZonedDateTime parsedEnd = parseDate(endStr);

                    if (parsedStart != null && parsedEnd != null) {
                        b.startDate = parsedStart;
                        b.endDate = parsedEnd;
                        bookings.add(b);
                    }
                }
            }
            return bookings;
        } finally {
            conn.disconnect();
        }
    }

    @Nullable
    ZonedDateTime parseDate(@Nullable String dateStr) {
        if (dateStr == null || dateStr.trim().isEmpty()) {
            return null;
        }
        try {
            String trimmed = dateStr.trim();
            if (trimmed.length() == 10) {
                // all day event like "2025-12-27"
                LocalDate ld = LocalDate.parse(trimmed);
                return ld.atStartOfDay(ZoneId.systemDefault());
            } else if (trimmed.endsWith("Z") || trimmed.contains("+")
                    || (trimmed.contains("-") && trimmed.lastIndexOf('-') > 10)) {
                return ZonedDateTime.parse(trimmed);
            } else {
                // local datetime string like "2026-11-01 10:00:00" or "2026-11-01T10:00:00"
                String normalized = trimmed.replace(' ', 'T');
                LocalDateTime ldt = LocalDateTime.parse(normalized);
                return ldt.atZone(ZoneId.systemDefault());
            }
        } catch (Exception e) {
            return null;
        }
    }

    public static class Resource {
        public int id;
        public String name = "";
        public int resourceTypeId;
    }

    public static class Booking {
        public int id;
        public ZonedDateTime startDate = ZonedDateTime.now();
        public ZonedDateTime endDate = ZonedDateTime.now();
        public String caption = "";
        public @Nullable String subtitle;
        public @Nullable String note;

        public boolean containsIgnoreKeyword(@Nullable String keyword) {
            if (keyword == null) {
                return false;
            }
            String trimmed = keyword.trim().toLowerCase(Locale.ROOT);
            if (trimmed.isEmpty()) {
                return false;
            }
            if (caption.toLowerCase(Locale.ROOT).contains(trimmed)) {
                return true;
            }
            String localSubtitle = subtitle;
            if (localSubtitle != null && localSubtitle.toLowerCase(Locale.ROOT).contains(trimmed)) {
                return true;
            }
            String localNote = note;
            if (localNote != null && localNote.toLowerCase(Locale.ROOT).contains(trimmed)) {
                return true;
            }
            return false;
        }
    }
}
