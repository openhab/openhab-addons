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
package org.openhab.binding.immich.internal.api;

import java.io.IOException;
import java.net.URI;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.eclipse.jetty.client.ContentResponse;
import org.eclipse.jetty.client.HttpClient;
import org.eclipse.jetty.client.MultiPartRequestContent;
import org.eclipse.jetty.client.PathRequestContent;
import org.eclipse.jetty.client.Request;
import org.eclipse.jetty.client.StringRequestContent;
import org.eclipse.jetty.http.HttpFields;
import org.eclipse.jetty.http.HttpHeader;
import org.eclipse.jetty.http.HttpMethod;
import org.eclipse.jetty.http.HttpStatus;
import org.eclipse.jetty.http.MultiPart;
import org.openhab.binding.immich.internal.api.dto.ImmichAlbumSummary;
import org.openhab.binding.immich.internal.api.dto.ImmichServerAbout;
import org.openhab.binding.immich.internal.api.dto.ImmichServerStatistics;
import org.openhab.binding.immich.internal.api.dto.ImmichServerStorage;
import org.openhab.binding.immich.internal.api.dto.ImmichServerVersionCheck;
import org.openhab.core.library.types.RawType;

import com.google.gson.Gson;
import com.google.gson.JsonSyntaxException;

/**
 * HTTP client for the Immich REST API.
 *
 * @author Zachary Christiansen - Initial contribution
 * @author Zachary Christiansen - Server diagnostic channels
 * @author Zachary Christiansen - Album slideshow
 * @author Zachary Christiansen - File upload action
 */
@NonNullByDefault
public class ImmichApiClient {

    private static final int REQUEST_TIMEOUT_SECONDS = 15;
    private static final int UPLOAD_TIMEOUT_SECONDS = 60;
    private static final String HEADER_API_KEY = "x-api-key";
    private static final String DEFAULT_IMAGE_MIME = "image/jpeg";
    private static final String THUMBNAIL_SIZE = "preview";
    private static final String DEVICE_ID = "openhab";
    private static final String PERMISSION_ASSET_UPLOAD = "asset.upload";
    private static final String PERMISSION_ALBUM_ASSET_CREATE = "albumAsset.create";
    private static final String PERMISSION_ASSET_READ = "asset.read";

    private final HttpClient httpClient;
    private final Gson gson;
    private final String baseUrl;
    private final String apiKey;

    public ImmichApiClient(HttpClient httpClient, Gson gson, String baseUrl, String apiKey) {
        this.httpClient = httpClient;
        this.gson = gson;
        this.baseUrl = trimTrailingSlash(baseUrl);
        this.apiKey = apiKey;
    }

    public String getAboutVersion() throws ImmichApiException {
        String body = getJson("/api/server/about");
        try {
            ImmichServerAbout about = gson.fromJson(body, ImmichServerAbout.class);
            if (about == null) {
                return "";
            }
            String version = about.version;
            if (version == null || version.isBlank()) {
                return "";
            }
            return version;
        } catch (JsonSyntaxException e) {
            throw new ImmichApiException("Could not parse Immich server about response", e);
        }
    }

    /**
     * Storage usage from {@code GET /api/server/storage}. Missing permission (HTTP 403) returns empty.
     */
    public Optional<ImmichServerStorage> getStorage() throws ImmichApiException {
        return getOptionalJson("/api/server/storage", ImmichServerStorage.class,
                "Could not parse Immich server storage response");
    }

    /**
     * Library statistics from {@code GET /api/server/statistics}. Missing admin permission (HTTP 403) returns empty.
     */
    public Optional<ImmichServerStatistics> getStatistics() throws ImmichApiException {
        return getOptionalJson("/api/server/statistics", ImmichServerStatistics.class,
                "Could not parse Immich server statistics response");
    }

    /**
     * Latest release from {@code GET /api/server/version-check}. Missing permission or older servers return empty.
     */
    public Optional<ImmichServerVersionCheck> getVersionCheck() throws ImmichApiException {
        return getOptionalJson("/api/server/version-check", ImmichServerVersionCheck.class,
                "Could not parse Immich server version-check response");
    }

    public List<ImmichSlide> getOnThisDaySlides(LocalDate date) throws ImmichApiException {
        String path = "/api/memories?for=" + date + "&type=on_this_day";
        return ImmichMemoryParser.parse(gson, getJson(path), date.getYear());
    }

    /**
     * Albums from {@code GET /api/albums}. Missing {@code album.read} (HTTP 403) returns an empty list so discovery
     * cannot take the server offline.
     */
    public List<ImmichAlbumSummary> getAlbums() throws ImmichApiException {
        ContentResponse response = send(newJsonRequest("/api/albums"), false);
        if (response == null) {
            return List.of();
        }
        String body = response.getContentAsString();
        if (body.isBlank()) {
            return List.of();
        }
        return ImmichAlbumParser.parseSummaries(gson, body);
    }

    /**
     * Image asset IDs for an album. Immich v4 removed nested assets from {@code GET /api/albums/{id}}, so this uses
     * {@code POST /api/search/metadata}. HTTP 401/403 surface as configuration errors on the album thing
     * ({@code asset.read}).
     */
    public List<String> getAlbumAssets(String albumId) throws ImmichApiException {
        String json = ImmichAlbumParser.searchAlbumRequestJson(albumId);
        Request request = httpClient.newRequest(URI.create(baseUrl + "/api/search/metadata")).method(HttpMethod.POST)
                .timeout(REQUEST_TIMEOUT_SECONDS, TimeUnit.SECONDS).headers(headers -> {
                    headers.put(HEADER_API_KEY, apiKey);
                    headers.put(HttpHeader.ACCEPT, "application/json");
                    headers.put(HttpHeader.CONTENT_TYPE, "application/json");
                }).body(new StringRequestContent("application/json", json));
        String body = sendMutating(request, PERMISSION_ASSET_READ).getContentAsString();
        return ImmichAlbumParser.parseSearchImageAssetIds(gson, body);
    }

    public RawType getThumbnail(String assetId) throws ImmichApiException {
        URI uri = URI.create(baseUrl + "/api/assets/" + assetId + "/thumbnail?size=" + THUMBNAIL_SIZE);
        ContentResponse response = sendRequired(newRequest(uri, "image/*"));
        String contentType = response.getHeaders().get(HttpHeader.CONTENT_TYPE);
        if (contentType == null || contentType.isBlank() || contentType.startsWith("application/")) {
            contentType = DEFAULT_IMAGE_MIME;
        } else {
            int separator = contentType.indexOf(';');
            if (separator > 0) {
                contentType = contentType.substring(0, separator).trim();
            }
        }
        return new RawType(response.getContent(), contentType);
    }

    /**
     * Upload a local file with {@code POST /api/assets}. Accepts HTTP 200 and 201. Requires {@code asset.upload}.
     *
     * @return the Immich asset id
     */
    public String uploadAsset(ImmichUploadFile file) throws ImmichApiException {
        String timestamp = file.isoTimestamp();
        MultiPartRequestContent content = new MultiPartRequestContent();
        try {
            addTextPart(content, "filename", file.filename());
            addTextPart(content, "deviceAssetId", file.deviceAssetId());
            addTextPart(content, "deviceId", DEVICE_ID);
            addTextPart(content, "fileCreatedAt", timestamp);
            addTextPart(content, "fileModifiedAt", timestamp);
            content.addPart(new MultiPart.ContentSourcePart("assetData", file.filename(), HttpFields.EMPTY,
                    new PathRequestContent(file.path())));
            content.close();

            Request request = httpClient.newRequest(URI.create(baseUrl + "/api/assets")).method(HttpMethod.POST)
                    .timeout(UPLOAD_TIMEOUT_SECONDS, TimeUnit.SECONDS).headers(headers -> {
                        headers.put(HEADER_API_KEY, apiKey);
                        headers.put(HttpHeader.ACCEPT, "application/json");
                    }).body(content);
            String body = sendMutating(request, PERMISSION_ASSET_UPLOAD).getContentAsString();
            return ImmichUploadParser.parseAssetId(gson, body);
        } catch (IOException e) {
            throw new ImmichApiException("Upload file is not readable: " + file.path(), e);
        } finally {
            content.close();
        }
    }

    /**
     * Add an asset to an album with {@code PUT /api/albums/{id}/assets}. Requires {@code albumAsset.create}.
     */
    public void addAssetToAlbum(String albumId, String assetId) throws ImmichApiException {
        String json = ImmichUploadParser.albumAttachRequestJson(gson, assetId);
        Request request = httpClient.newRequest(URI.create(baseUrl + "/api/albums/" + albumId + "/assets"))
                .method(HttpMethod.PUT).timeout(REQUEST_TIMEOUT_SECONDS, TimeUnit.SECONDS).headers(headers -> {
                    headers.put(HEADER_API_KEY, apiKey);
                    headers.put(HttpHeader.ACCEPT, "application/json");
                    headers.put(HttpHeader.CONTENT_TYPE, "application/json");
                }).body(new StringRequestContent("application/json", json));
        String body = sendMutating(request, PERMISSION_ALBUM_ASSET_CREATE).getContentAsString();
        ImmichUploadParser.parseAlbumAttach(gson, body);
    }

    public static String trimTrailingSlash(String url) {
        String trimmed = url.trim();
        while (trimmed.endsWith("/")) {
            trimmed = trimmed.substring(0, trimmed.length() - 1);
        }
        return trimmed;
    }

    private String getJson(String path) throws ImmichApiException {
        return sendRequired(newJsonRequest(path)).getContentAsString();
    }

    private ContentResponse sendRequired(Request request) throws ImmichApiException {
        ContentResponse response = send(request, true);
        if (response == null) {
            throw new ImmichApiException("Immich request returned no body");
        }
        return response;
    }

    private <T> Optional<T> getOptionalJson(String path, Class<T> type, String parseErrorMessage)
            throws ImmichApiException {
        ContentResponse response = send(newJsonRequest(path), false);
        if (response == null) {
            return Optional.empty();
        }
        String body = response.getContentAsString();
        if (body.isBlank()) {
            return Optional.empty();
        }
        try {
            return Optional.ofNullable(gson.fromJson(body, type));
        } catch (JsonSyntaxException e) {
            throw new ImmichApiException(parseErrorMessage, e);
        }
    }

    private Request newJsonRequest(String path) {
        return newRequest(URI.create(baseUrl + path), "application/json");
    }

    private Request newRequest(URI uri, String accept) {
        return httpClient.newRequest(uri).method(HttpMethod.GET).timeout(REQUEST_TIMEOUT_SECONDS, TimeUnit.SECONDS)
                .headers(headers -> {
                    headers.put(HEADER_API_KEY, apiKey);
                    headers.put(HttpHeader.ACCEPT, accept);
                });
    }

    private static void addTextPart(MultiPartRequestContent content, String name, String value) {
        @Nullable
        String fileName = null;
        content.addPart(
                new MultiPart.ContentSourcePart(name, fileName, HttpFields.EMPTY, new StringRequestContent(value)));
    }

    private ContentResponse sendMutating(Request request, String permission) throws ImmichApiException {
        ContentResponse response = sendRaw(request);
        acceptMutatingStatus(response.getStatus(), permission);
        return response;
    }

    private @Nullable ContentResponse send(Request request, boolean required) throws ImmichApiException {
        ContentResponse response = sendRaw(request);
        if (!acceptStatus(response.getStatus(), required)) {
            return null;
        }
        return response;
    }

    private ContentResponse sendRaw(Request request) throws ImmichApiException {
        try {
            return request.send();
        } catch (TimeoutException e) {
            throw new ImmichApiException("Immich request timed out", e);
        } catch (ExecutionException e) {
            throw new ImmichApiException("Immich request failed: " + e.getMessage(), e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new ImmichApiException("Immich request interrupted", e);
        }
    }

    /**
     * @return {@code true} when the HTTP status is usable, {@code false} when an optional endpoint is unavailable
     */
    static boolean acceptStatus(int status, boolean required) throws ImmichApiException {
        if (status == HttpStatus.OK_200) {
            return true;
        }
        if (!required) {
            // Optional endpoints (storage, statistics, version-check, album list) may 403 without
            // extra API key permissions. Do not treat that as a dead key for the whole binding.
            return false;
        }
        if (status == HttpStatus.UNAUTHORIZED_401 || status == HttpStatus.FORBIDDEN_403) {
            throw new ImmichApiException("Immich rejected the API key (HTTP " + status + ")", true, status);
        }
        throw new ImmichApiException("Immich request failed with HTTP " + status, status);
    }

    /**
     * Upload and album-attach accept HTTP 200 and 201. HTTP 401/403 are configuration errors naming the missing
     * permission.
     */
    static void acceptMutatingStatus(int status, String permission) throws ImmichApiException {
        if (status == HttpStatus.OK_200 || status == HttpStatus.CREATED_201) {
            return;
        }
        if (status == HttpStatus.UNAUTHORIZED_401) {
            throw new ImmichApiException("Immich rejected the API key (HTTP 401)", true, status);
        }
        if (status == HttpStatus.FORBIDDEN_403) {
            throw new ImmichApiException("Immich API key is missing the " + permission + " permission (HTTP 403)", true,
                    status);
        }
        throw new ImmichApiException("Immich request failed with HTTP " + status, status);
    }
}
