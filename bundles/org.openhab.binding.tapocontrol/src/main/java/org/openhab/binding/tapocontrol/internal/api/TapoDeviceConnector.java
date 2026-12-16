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
package org.openhab.binding.tapocontrol.internal.api;

import static org.openhab.binding.tapocontrol.internal.TapoControlHandlerFactory.GSON;
import static org.openhab.binding.tapocontrol.internal.constants.TapoBindingSettings.*;
import static org.openhab.binding.tapocontrol.internal.constants.TapoComConstants.*;
import static org.openhab.binding.tapocontrol.internal.constants.TapoErrorCode.*;

import java.net.InetAddress;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.eclipse.jetty.client.HttpClient;
import org.openhab.binding.tapocontrol.internal.api.protocol.TapoProtocolEnum;
import org.openhab.binding.tapocontrol.internal.api.protocol.TapoProtocolInterface;
import org.openhab.binding.tapocontrol.internal.api.protocol.aes.SecurePassthrough;
import org.openhab.binding.tapocontrol.internal.api.protocol.kasa.KasaXorProtocol;
import org.openhab.binding.tapocontrol.internal.api.protocol.klap.KlapProtocol;
import org.openhab.binding.tapocontrol.internal.api.protocol.passthrough.PassthroughProtocol;
import org.openhab.binding.tapocontrol.internal.api.protocol.tpap.TtapProtocol;
import org.openhab.binding.tapocontrol.internal.devices.bridge.TapoBridgeHandler;
import org.openhab.binding.tapocontrol.internal.devices.dto.TapoChildDeviceData;
import org.openhab.binding.tapocontrol.internal.devices.wifi.TapoBaseDeviceHandler;
import org.openhab.binding.tapocontrol.internal.dto.TapoBaseRequestInterface;
import org.openhab.binding.tapocontrol.internal.dto.TapoChildRequest;
import org.openhab.binding.tapocontrol.internal.dto.TapoChildResponse;
import org.openhab.binding.tapocontrol.internal.dto.TapoMultipleRequest;
import org.openhab.binding.tapocontrol.internal.dto.TapoRequest;
import org.openhab.binding.tapocontrol.internal.dto.TapoResponse;
import org.openhab.binding.tapocontrol.internal.helpers.TapoErrorHandler;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;

/**
 * Connection handler class for TAPO wifi devices.
 * This class uses asynchronous HttpClient-Requests
 *
 * @author Christian Wild - Initial contribution
 * @author Manfred Kraemer - Add childId for child log request/response
 */
@NonNullByDefault
public class TapoDeviceConnector implements TapoConnectorInterface {
    private final Logger logger = LoggerFactory.getLogger(TapoDeviceConnector.class);
    private final TapoBaseDeviceHandler device;
    private final TapoBridgeHandler bridge;
    private final String uid;
    private TapoProtocolInterface protocolHandler;
    private TapoResponse queryResponse = new TapoResponse();
    private TapoChildResponse queryChildResponse = new TapoChildResponse();
    private long lastQuery = 0L;
    private long lastSent = 0L;
    private long lastLogin = 0L;
    private long tpapBackoffUntil = 0L;
    private boolean queryAfterCommand = false;
    /* the error that triggered the TPAP backoff, re-reported while the backoff is active */
    private TapoErrorHandler tpapPausedError = new TapoErrorHandler(ERR_BINDING_LOGIN,
            "TPAP login paused after authentication failures");

    /***********************
     * Init Class
     **********************/

    public TapoDeviceConnector(TapoBaseDeviceHandler tapoDeviceHandler, TapoBridgeHandler bridgeThingHandler) {
        bridge = bridgeThingHandler;
        device = tapoDeviceHandler;
        uid = device.getThingUID().toString() + " / DeviceConnector";
        protocolHandler = setProtocol(device.getDeviceConfig().protocol);
    }

    /**
     * Set DeviceProtocol which is used for communication
     */
    protected TapoProtocolInterface setProtocol(String protocol) {
        switch (TapoProtocolEnum.valueOfString(protocol)) {
            case PASSTHROUGH:
                logger.trace("({}) selected passtrough-protocol '{}'", uid, protocol);
                return new PassthroughProtocol(this);
            case SECUREPASSTROUGH:
                logger.trace("({}) selected secure-passtrough-protocol '{}'", uid, protocol);
                return new SecurePassthrough(this);
            case KLAP:
                logger.trace("({}) selected klap-protocol '{}'", uid, protocol);
                return new KlapProtocol(this);
            case KASA:
                logger.trace("({}) selected kasa xor-protocol '{}'", uid, protocol);
                return new KasaXorProtocol(this, device.getIpAddress(), device.isDimmerSwitch());
            default:
                logger.debug("({}) unknown protocol '{}'", uid, protocol);
                handleError(new TapoErrorHandler(NO_ERROR, protocol));
                return new PassthroughProtocol(this);
        }
    }

    /***********************
     * LOGIN FUNCTIONS
     **********************/

    public boolean login() {
        if (pingDevice()) {
            long now = System.currentTimeMillis();
            if (protocolHandler instanceof TtapProtocol && now < tpapBackoffUntil) {
                /*
                 * Authentication or lockout failures on the active TPAP session are backed off - retrying the full
                 * SPAKE2+ handshake on every poll would count towards the device's failed-login lockout. Re-report
                 * the failure that started the backoff, because connect() resets the device error before logging in.
                 */
                logger.debug("({}) skipping TPAP login, backoff active until {}", uid, tpapBackoffUntil);
                handleError(tpapPausedError);
                return protocolHandler.isLoggedIn();
            }
            if (now > lastLogin + TAPO_LOGIN_MIN_GAP_MS) {
                lastLogin = now;
                try {
                    protocolHandler.login(bridge.getCredentials());
                } catch (TapoErrorHandler tapoError) {
                    logger.debug("({}) exception while login '{}'", uid, tapoError.toString());
                    if (!tryTtapFallback(tapoError)) {
                        handleError(tapoError);
                    }
                }
            }
        } else {
            logger.debug("({}) no ping while login '{}'", uid, device.getIpAddress());
            handleError(new TapoErrorHandler(ERR_BINDING_DEVICE_OFFLINE, "no ping while login"));
        }
        return protocolHandler.isLoggedIn();
    }

    /**
     * Try to log in with the TPAP protocol when a KLAP or AES login failed: newer firmware (SMART.* since 1.4.0)
     * replaced the old logins with TPAP. The probe is unauthenticated and does not count towards the device's
     * failed-login lockout, so it can be run on every login attempt - except while a backoff from an earlier
     * failure is active. Returns true if the error was handled by the fallback (success or new failure).
     */
    private boolean tryTtapFallback(TapoErrorHandler originalError) {
        TapoProtocolInterface currentHandler = protocolHandler;
        if (!(currentHandler instanceof KlapProtocol || currentHandler instanceof SecurePassthrough)) {
            return false;
        }
        // the device is not reachable - probing would only add delay
        if (originalError.getError() == ERR_BINDING_CONNECT_TIMEOUT
                || originalError.getError() == ERR_BINDING_SEND_REQUEST) {
            return false;
        }
        long now = System.currentTimeMillis();
        if (now < tpapBackoffUntil) {
            logger.debug("({}) skipping TPAP fallback, backoff active", uid);
            return false;
        }
        TtapProtocol tpapProtocol = new TtapProtocol(this);
        try {
            if (!tpapProtocol.login(bridge.getCredentials())) {
                throw new TapoErrorHandler(ERR_BINDING_LOGIN, "TPAP login did not complete");
            }
        } catch (TapoErrorHandler tapoError) {
            tpapProtocol.logout();
            if (tapoError.getError() == ERR_BINDING_CREDENTIALS || tapoError.getError() == ERR_BINDING_DEVICE_BLOCKED) {
                // repeated attempts count towards the device's failed-login lockout - wait a long time
                tpapBackoffUntil = now + TAPO_TPAP_AUTH_BACKOFF_MS;
                logger.error(
                        "({}) TPAP login failed: '{}'. Not trying again for {} hours, as repeated failures lock the device.",
                        uid, tapoError.getExtendedInfo(), TAPO_TPAP_AUTH_BACKOFF_MS / 3_600_000);
            } else {
                tpapBackoffUntil = now + TAPO_TPAP_PROBE_BACKOFF_MS;
            }
            return false;
        }
        protocolHandler = tpapProtocol;
        currentHandler.logout();
        logger.warn("({}) device no longer accepts {} login ({}); logged in with TPAP instead", uid,
                device.getDeviceConfig().protocol, originalError.getCode());
        return true;
    }

    public void logout() {
        protocolHandler.logout();
    }

    public boolean isLoggedIn() {
        return protocolHandler.isLoggedIn();
    }

    /***********************
     * DEVICE ACTIONS
     **********************/

    /**
     * Send raw (unsecured) request to device
     */
    public void sendRawCommand(TapoRequest request) {
        try {
            PassthroughProtocol passtrhough = new PassthroughProtocol(this);
            passtrhough.sendAsyncRequest(request);
        } catch (TapoErrorHandler tapoError) {
            logger.debug("({}) send raw command failed '{}'", uid, tapoError.toString());
            handleError(tapoError);
        }
    }

    /**
     * Send DeviceQueryCommand to Device
     *
     * @param queryCommand Command to be queried
     */
    public void sendQueryCommand(String queryCommand) {
        sendQueryCommand(queryCommand, false);
    }

    /**
     * Send Custom DeviceQuery
     *
     * @param queryCommand Command to be queried
     * @param ignoreGap ignore gap to last query. query anyway
     */
    public void sendQueryCommand(String queryCommand, boolean ignoreGap) {
        queryAfterCommand = false;
        long now = System.currentTimeMillis();
        if (ignoreGap || now > lastQuery + TAPO_QUERY_MIN_GAP_MS) {
            lastQuery = now;
            sendAsyncRequest(new TapoRequest(queryCommand));
        } else {
            logger.debug("({}) command not sent because of min_gap: {} <- {}", uid, now, lastQuery);
        }
    }

    /**
     * Send "set_device_info" command to device and query info immediately
     *
     * @param deviceDataClass clazz contains devicedata which should be sent
     */
    public void sendDeviceCommand(Object deviceDataClass) {
        sendDeviceCommand(DEVICE_CMD_SETINFO, deviceDataClass);
    }

    /**
     * Send command to device with params and query info immediately
     *
     * @param command command
     * @param deviceDataClass clazz contains devicedata which should be sent
     */
    public void sendDeviceCommand(String command, Object deviceDataClass) {
        sendDeviceCommand(command, deviceDataClass, false);
    }

    /**
     * Send command to device with params
     *
     * @param command command
     * @param deviceDataClass clazz contains devicedata which should be sent
     * @param ignoreGap ignore gap to last query. query anyway
     */
    public void sendDeviceCommand(String command, Object deviceDataClass, boolean ignoreGap) {
        queryAfterCommand = false;
        long now = System.currentTimeMillis();
        if (ignoreGap || now > lastSent + TAPO_SEND_MIN_GAP_MS) {
            sendAsyncRequest(new TapoRequest(command, deviceDataClass));
        } else {
            logger.debug("({}) command not sent because of min_gap: {} <- {}", uid, now, lastSent);
        }
    }

    /**
     * Send command to device with params and query info immediately
     *
     * @param deviceDataClass clazz contains devicedata which should be sent
     * @param multipleRequestSupported set to true if device supports multipleRequests
     */
    public void sendCommandAndQuery(Object deviceDataClass, boolean multipleRequestSupported) {
        sendCommandAndQuery(DEVICE_CMD_SETINFO, deviceDataClass, multipleRequestSupported);
    }

    /**
     * Send command to device with params and query info immediately
     *
     * @param command command
     * @param deviceDataClass clazz contains devicedata which should be sent
     * @param multipleRequestSupported set to true if device supports multipleRequests
     */
    public void sendCommandAndQuery(String command, Object deviceDataClass, boolean multipleRequestSupported) {
        if (multipleRequestSupported) {
            List<TapoRequest> requests = new ArrayList<>();
            requests.add(new TapoRequest(command, deviceDataClass));
            requests.add(new TapoRequest(DEVICE_CMD_GETINFO));
            sendAsyncRequest(new TapoMultipleRequest(requests));
        } else {
            sendDeviceCommand(command, deviceDataClass, true);
            queryAfterCommand = true;
        }
    }

    /**
     * Send command to child device
     *
     * @param childData ChildDeviceData-Class
     */
    public void sendChildCommand(TapoChildDeviceData childData) {
        sendChildCommand(childData, false);
    }

    /**
     * Send command to child device
     *
     * @param childData ChildDeviceData-Class
     * @param ignoreGap ignore gap to last query. query anyway
     */
    public void sendChildCommand(TapoChildDeviceData childData, boolean ignoreGap) {
        long now = System.currentTimeMillis();
        if (ignoreGap || now > lastSent + TAPO_SEND_MIN_GAP_MS) {
            lastSent = now;
            sendAsyncRequest(new TapoChildRequest(childData));
        } else {
            logger.debug("({}) command not sent because of min_gap: {} <- {}", uid, now, lastSent);
        }
    }

    /**
     * Send child log request to hub
     *
     * @param request control request to hub to get child logs
     */
    public void sendChildLogRequest(TapoRequest request) {
        sendAsyncRequest(request);
    }

    /**
     * send asynchronous multi-request
     *
     * @param requests list of TapoRequests should be sent to device
     */
    public void sendMultipleRequest(List<TapoRequest> requests) {
        sendMultipleRequest(requests, false);
    }

    /**
     * send asynchronous multi-request igrnoring min-gap
     *
     * @param requests list of TapoRequests should be sent to device
     * @param ignoreGap ignoreGap ignore gap to last query. query anyway
     */
    public void sendMultipleRequest(List<TapoRequest> requests, boolean ignoreGap) {
        queryAfterCommand = false;
        long now = System.currentTimeMillis();
        if (ignoreGap || now > lastQuery + TAPO_QUERY_MIN_GAP_MS) {
            lastQuery = now;
            sendAsyncRequest(new TapoMultipleRequest(requests));
        } else {
            logger.debug("({}) command not sent because of min_gap: {} <- {}", uid, now, lastSent);
        }
    }

    /**
     * send asynchron multi-request
     *
     * @param requests array of TapoRequest
     */
    public void sendMultipleRequest(TapoRequest... requests) {
        sendMultipleRequest(requests);
    }

    /**
     * send asynchron request to protocol handler
     *
     * @param tapoRequest Request inherits TapoBaseRequestInterface
     */
    public void sendAsyncRequest(TapoBaseRequestInterface tapoRequest) {
        try {
            protocolHandler.sendAsyncRequest(tapoRequest);
        } catch (TapoErrorHandler tapoError) {
            handleError(tapoError);
        }
    }

    /**
     * Runs blocking legacy protocol I/O on the handler scheduler.
     */
    public void executeAsync(Runnable task) {
        device.executeAsync(task);
    }

    /***********************
     * Response-Handling
     **********************/

    /**
     * Return class object from json formated string
     *
     * @param json json formatted string
     * @param clazz class string should parsed to
     */
    private <T> T getObjectFromJson(String json, Class<T> clazz) {
        try {
            @Nullable
            T result = GSON.fromJson(json, clazz);
            if (result == null) {
                throw new JsonParseException("result is null");
            }
            return result;
        } catch (Exception e) {
            logger.debug("({}) error parsing string {} to class: {}", uid, json, clazz.getName());
            device.setError(new TapoErrorHandler(ERR_API_JSON_DECODE_FAIL));
            return Objects.requireNonNull(GSON.fromJson(json, clazz));
        }
    }

    /**
     * Return class object from JsonObject
     *
     * @param jso JsonOject
     * @param clazz class string should parsed to
     */
    public <T> T getObjectFromJson(JsonObject jso, Class<T> clazz) {
        return getObjectFromJson(jso.toString(), clazz);
    }

    /**
     * handle and decrypt response from device
     *
     * @param response TapoResponse was received
     * @param command was sent to device belonging to response
     */
    @Override
    public void handleResponse(TapoResponse response, String command, @Nullable String childId) {
        if (!response.hasError()) {
            // real MultiresposeRequest
            if (DEVICE_CMD_MULTIPLE_REQ.equals(command)) {
                handleMultipleRespone(response, childId);
            }
            // control child request !Attention, could respond a multi response (get triggerlogs) or a single response
            // (set values)
            else if (DEVICE_CMD_CONTROL_CHILD.equals(command)) {
                // childId is set for trigger logs
                if (childId != null) {
                    handleMultipleRespone(response, childId);
                } else {
                    handleSingleResponse(response, command, childId);
                }
            } else {
                handleSingleResponse(response, command, childId);
            }
        } else {
            device.setError(new TapoErrorHandler(response.errorCode()));
        }
    }

    /**
     * Handle response got from single-request
     *
     * @param response response from request
     * @param command command was sent
     */
    private void handleSingleResponse(TapoResponse response, String command, @Nullable String childId) {
        logger.trace("({}) handle singleResponse from command '{}'", uid, command);
        if (DEVICE_CMDLIST_QUERY.contains(command)) {
            handleQueryResult(response, command, childId);
        } else if (DEVICE_CMDLIST_SET.contains(command)) {
            handleSuccessResponse(response);
        } else {
            device.responsePasstrough(response);
        }
    }

    /**
     * Handle response got from multiple-request
     *
     * @param response response from request
     */
    private void handleMultipleRespone(TapoResponse response, @Nullable String childId) {
        logger.trace("({}) handle multipleResponse '{}'", uid, response);
        for (TapoResponse results : response.responses()) {
            handleSingleResponse(results, results.method(), childId);
        }
    }

    /**
     * Parse responsedata from result to object and inform device about new data
     *
     * @param response response from request
     * @param command command was sent
     */
    private void handleQueryResult(TapoResponse response, String command, @Nullable String childId) {
        if (!response.hasError()) {
            logger.trace("({}) queryResponse successfull for Child {} '{}'", uid, childId, response);
            queryResponse = response;
            if (childId != null) {
                queryChildResponse = new TapoChildResponse(childId, response);
                device.newDataResult(command);
            } else {
                queryResponse = response;
                device.newDataResult(command);
            }
        } else {
            logger.debug("({}) query response returned error: {}", uid, response);
            device.setError(new TapoErrorHandler(queryResponse.errorCode()));
        }
    }

    /**
     * Handle SuccessResponse (setDeviceInfo)
     *
     * @param response response from request
     */
    private void handleSuccessResponse(TapoResponse response) {
        if (response.hasError()) {
            logger.debug("({}) set deviceInfo not successful: {}", uid, response);
            device.setError(new TapoErrorHandler(response.errorCode()));
        } else {
            logger.trace("({}) setcommand successful '{}'", uid, response);
            if (queryAfterCommand) {
                sendQueryCommand(DEVICE_CMD_GETINFO, true);
            }
        }
        queryAfterCommand = false;
        this.device.responsePasstrough(response);
    }

    /**
     * Handle custom response
     *
     * @param response response from request
     */
    protected void handleCustomResponse(TapoResponse response) {
        logger.trace("({}) handle custom response '{}'", uid, response);
        this.device.responsePasstrough(response);
    }

    /**
     * handle error
     */
    @Override
    public void handleError(TapoErrorHandler tapoError) {
        long now = System.currentTimeMillis();
        if (protocolHandler instanceof TtapProtocol && (tapoError.getError() == ERR_BINDING_CREDENTIALS
                || tapoError.getError() == ERR_BINDING_DEVICE_BLOCKED) && now >= tpapBackoffUntil) {
            /*
             * A rejected or blocking login on the active TPAP session must cool down as well: the backoff in
             * tryTtapFallback() only covers the probe from KLAP or AES. Otherwise every poll retries the full
             * SPAKE2+ handshake - including session recovery - and counts towards the device's failed-login lockout.
             */
            tpapBackoffUntil = now + TAPO_TPAP_AUTH_BACKOFF_MS;
            tpapPausedError = tapoError;
            logger.error(
                    "({}) TPAP authentication failed: '{}'. Not trying again for {} hours, as repeated failures lock the device.",
                    uid, tapoError.getExtendedInfo(), TAPO_TPAP_AUTH_BACKOFF_MS / 3_600_000);
        }
        logger.debug("({}) handle error '{}'", uid, tapoError.getMessage());
        device.setError(tapoError);
    }

    /***********************
     * Get Values
     **********************/

    /**
     * Check if device is online
     *
     * @return true if device is online
     */
    public boolean isOnline() {
        return isOnline(false);
    }

    /**
     * Check if device is online
     *
     * @param raiseError if true - if false it will be only logout();
     */
    public boolean isOnline(boolean raiseError) {
        if (pingDevice()) {
            return true;
        } else {
            logger.trace("({})  device is offline (no ping)", uid);
            if (raiseError) {
                handleError(new TapoErrorHandler(ERR_BINDING_DEVICE_OFFLINE));
            }
            protocolHandler.logout();
            return false;
        }
    }

    /**
     * Get Dataobject from response
     *
     * @param clazz object class response should be transformed
     */
    public <T> T getResponseData(Class<T> clazz) {
        return getObjectFromJson(queryResponse.result(), clazz);
    }

    /**
     * Get Child Logs from response
     *
     * @return Child Logs
     */

    public TapoChildResponse getChildLogReponse() {
        return queryChildResponse;
    }

    /**
     * Ping to IP of device - return true if successful
     */
    public boolean pingDevice() {
        try {
            InetAddress address = InetAddress.getByName(device.getIpAddress());
            return address.isReachable(TAPO_PING_TIMEOUT_MS);
        } catch (Exception e) {
            logger.debug("({}) InetAdress throws: {}", uid, e.getMessage());
            return false;
        }
    }

    @Override
    public HttpClient getHttpClient() {
        return bridge.getHttpClient();
    }

    @Override
    public void responsePasstrough(String response, String command) {
        throw new UnsupportedOperationException("Unimplemented method 'responsePasstrough'");
    }

    @Override
    public String getBaseUrl() {
        return device.getIpAddress() + ":" + device.getDeviceConfig().httpPort;
    }

    @Override
    public String getThingUID() {
        return device.getThingUID().toString();
    }

    @Override
    public TapoBridgeHandler getBridge() {
        return bridge;
    }
}
