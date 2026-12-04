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
package org.openhab.binding.worxlandroid.internal.cloud;

import java.lang.reflect.Type;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.eclipse.jetty.client.ContentResponse;
import org.eclipse.jetty.client.HttpClient;
import org.eclipse.jetty.client.Request;
import org.eclipse.jetty.client.StringRequestContent;
import org.eclipse.jetty.http.HttpHeader;
import org.eclipse.jetty.http.HttpMethod;
import org.eclipse.jetty.http.HttpStatus;
import org.openhab.binding.worxlandroid.internal.api.WebApiException;
import org.openhab.binding.worxlandroid.internal.api.WorxApiDeserializer;
import org.openhab.binding.worxlandroid.internal.api.dto.ProductItemStatus;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.google.gson.JsonSyntaxException;
import com.google.gson.reflect.TypeToken;

/**
 * REST API v2 client for Positec clouds (Worx, Kress, Landxcape) with automatic 401 token refresh retry.
 *
 * @author Pauli Anttila - Initial contribution
 */
@NonNullByDefault
public class PositecApiClient {
    private static final long TIMEOUT_SECONDS = 15L;
    private static final Type PRODUCT_ITEM_STATUS_LIST = new TypeToken<List<ProductItemStatus>>() {
    }.getType();

    private final Logger logger = LoggerFactory.getLogger(PositecApiClient.class);
    private final HttpClient httpClient;
    private final PositecAuthService authService;
    private final WorxApiDeserializer deserializer;

    private volatile @Nullable JsonElement cachedProducts;

    public PositecApiClient(HttpClient httpClient, PositecAuthService authService, WorxApiDeserializer deserializer) {
        this.httpClient = httpClient;
        this.authService = authService;
        this.deserializer = deserializer;
    }

    private String getApiBaseUrl() {
        String override = System.getProperty("worxlandroid.apiBaseUrl");
        return override != null && !override.isBlank() ? override : authService.getCloudType().getApiBaseUrl();
    }

    public List<ProductItemStatus> getProductItems() throws WebApiException {
        String url = getApiBaseUrl() + "/product-items?status=1";
        String body = executeRequest(HttpMethod.GET, url, null);
        return deserializer.deserialize(PRODUCT_ITEM_STATUS_LIST, body);
    }

    public ProductItemStatus getProductItem(String serialNumber) throws WebApiException {
        String url = "%s/product-items/%s?status=1".formatted(getApiBaseUrl(), serialNumber);
        String body = executeRequest(HttpMethod.GET, url, null);
        return deserializer.deserialize(ProductItemStatus.class, body);
    }

    public JsonElement getProducts() throws PositecApiException {
        JsonElement cached = cachedProducts;
        if (cached != null) {
            return cached;
        }
        String url = getApiBaseUrl() + "/products";
        String body = executeRequest(HttpMethod.GET, url, null);
        try {
            JsonElement parsed = JsonParser.parseString(body);
            cachedProducts = parsed;
            return parsed;
        } catch (JsonSyntaxException e) {
            throw new PositecApiException("Failed to parse products catalog: " + e.getMessage(), e);
        }
    }

    public void updateProductItem(String serialNumber, String jsonBody) throws PositecApiException {
        String url = "%s/product-items/%s".formatted(getApiBaseUrl(), serialNumber);
        executeRequest(HttpMethod.PUT, url, jsonBody);
    }

    public @Nullable JsonObject getFirmwareUpgradeInfo(String serialNumber) throws PositecApiException {
        String url = "%s/product-items/%s/firmware-upgrade".formatted(getApiBaseUrl(), serialNumber);
        try {
            String body = executeRequest(HttpMethod.GET, url, null);
            return JsonParser.parseString(body).getAsJsonObject();
        } catch (PositecApiException e) {
            if (e.isNotFound()) {
                return null;
            }
            throw e;
        } catch (JsonSyntaxException | IllegalStateException e) {
            throw new PositecApiException("Failed to parse firmware upgrade info: " + e.getMessage(), e);
        }
    }

    public void startFirmwareUpgrade(String serialNumber) throws PositecApiException {
        String url = "%s/product-items/%s/firmware-upgrade".formatted(getApiBaseUrl(), serialNumber);
        executeRequest(HttpMethod.POST, url, "");
    }

    public boolean resetBladeTime(String serialNumber) {
        String url = "%s/product-items/%s/counters/blade/reset".formatted(getApiBaseUrl(), serialNumber);
        try {
            executeRequest(HttpMethod.POST, url, null);
            return true;
        } catch (PositecApiException e) {
            logger.warn("Failed to reset blade time for {}: {}", serialNumber, e.getMessage());
            return false;
        }
    }

    public boolean resetBatteryCycles(String serialNumber) {
        String url = "%s/product-items/%s/counters/battery/reset".formatted(getApiBaseUrl(), serialNumber);
        try {
            executeRequest(HttpMethod.POST, url, null);
            return true;
        } catch (PositecApiException e) {
            logger.warn("Failed to reset battery cycles for {}: {}", serialNumber, e.getMessage());
            return false;
        }
    }

    private String executeRequest(HttpMethod method, String url, @Nullable String jsonBody) throws PositecApiException {
        String token = authService.getValidAccessToken();
        try {
            return sendOnce(method, url, token, jsonBody);
        } catch (PositecApiException e) {
            if (e.isUnauthorized()) {
                logger.debug("Received HTTP 401 for {} {}, refreshing token and retrying once", method, url);
                String refreshedToken = authService.forceRefresh();
                return sendOnce(method, url, refreshedToken, jsonBody);
            }
            throw e;
        }
    }

    private String sendOnce(HttpMethod method, String url, String token, @Nullable String jsonBody)
            throws PositecApiException {
        Request request = httpClient.newRequest(url).method(method).timeout(TIMEOUT_SECONDS, TimeUnit.SECONDS);
        request.headers(h -> {
            h.add(HttpHeader.AUTHORIZATION, "Bearer " + token);
            h.add(HttpHeader.ACCEPT, "application/json");
            h.add(HttpHeader.CONTENT_TYPE, "application/json");
        });
        if (jsonBody != null) {
            request.body(new StringRequestContent("application/json", jsonBody, StandardCharsets.UTF_8));
        }

        logger.debug("Positec API {} {}", method, url);
        try {
            ContentResponse response = request.send();
            int status = response.getStatus();
            String content = response.getContentAsString();
            if (status >= HttpStatus.OK_200 && status < 300) {
                logger.trace("Positec API response ({}): {}", status, content);
                return content;
            }
            throw new PositecApiException("Positec API %s %s failed with HTTP %d".formatted(method, url, status),
                    status);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new PositecApiException("Positec API request interrupted", e);
        } catch (TimeoutException | ExecutionException e) {
            throw new PositecApiException("Positec API request failed: " + e.getMessage(), e);
        }
    }
}
