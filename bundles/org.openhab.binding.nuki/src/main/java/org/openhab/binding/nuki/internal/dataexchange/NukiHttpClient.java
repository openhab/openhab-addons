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
package org.openhab.binding.nuki.internal.dataexchange;

import java.io.InterruptedIOException;
import java.net.SocketException;
import java.net.URI;
import java.util.Arrays;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.BooleanSupplier;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.eclipse.jetty.client.ContentResponse;
import org.eclipse.jetty.client.HttpClient;
import org.eclipse.jetty.client.HttpResponseException;
import org.eclipse.jetty.client.Request;
import org.eclipse.jetty.http.HttpStatus;
import org.openhab.binding.nuki.internal.constants.NukiBindingConstants;
import org.openhab.binding.nuki.internal.constants.NukiLinkBuilder;
import org.openhab.binding.nuki.internal.constants.OpenerAction;
import org.openhab.binding.nuki.internal.constants.SmartLockAction;
import org.openhab.binding.nuki.internal.dto.BridgeApiCallbackAddDto;
import org.openhab.binding.nuki.internal.dto.BridgeApiCallbackListCallbackDto;
import org.openhab.binding.nuki.internal.dto.BridgeApiCallbackListDto;
import org.openhab.binding.nuki.internal.dto.BridgeApiCallbackRemoveDto;
import org.openhab.binding.nuki.internal.dto.BridgeApiInfoDto;
import org.openhab.binding.nuki.internal.dto.BridgeApiListDeviceDto;
import org.openhab.binding.nuki.internal.dto.BridgeApiLockActionDto;
import org.openhab.binding.nuki.internal.dto.BridgeApiLockStateDto;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.google.gson.Gson;
import com.google.gson.JsonParseException;

/**
 * The {@link NukiHttpClient} class is responsible for getting data from the Nuki Bridge.
 *
 * @author Markus Katter - Initial contribution
 * @author Jan Vybíral - Hashed token authentication
 * @author Reto Hui - Bound bridge request time
 * @author Leo Siepel - Bound callback cleanup during shutdown
 */
@NonNullByDefault
public class NukiHttpClient {

    // Lock actions and direct state reads wait for Bluetooth.
    private static final long REQUEST_TIMEOUT_MS = 45_000;
    private static final long CLEANUP_TIMEOUT_MS = 2_000;

    private final Logger logger = LoggerFactory.getLogger(NukiHttpClient.class);

    private final HttpClient httpClient;
    private final Gson gson;
    private final NukiLinkBuilder linkBuilder;
    private final long requestTimeoutMs;
    private final ReentrantLock requestLock = new ReentrantLock();
    private volatile boolean closed;
    private @Nullable Request inFlight;

    public NukiHttpClient(HttpClient httpClient, NukiLinkBuilder linkBuilder) {
        this(httpClient, linkBuilder, REQUEST_TIMEOUT_MS);
    }

    NukiHttpClient(HttpClient httpClient, NukiLinkBuilder linkBuilder, long requestTimeoutMs) {
        logger.debug("Instantiating NukiHttpClient");
        this.httpClient = httpClient;
        this.linkBuilder = linkBuilder;
        this.requestTimeoutMs = requestTimeoutMs;
        gson = new Gson();
    }

    private ContentResponse executeRequest(URI uri) throws InterruptedException, ExecutionException, TimeoutException {
        return executeRequest(uri, () -> true);
    }

    private ContentResponse executeRequest(URI uri, BooleanSupplier active)
            throws InterruptedException, ExecutionException, TimeoutException {
        if (closed || !active.getAsBoolean()) {
            throw new TimeoutException("Nuki request is no longer active");
        }
        requestLock.lockInterruptibly();
        try {
            Request request = httpClient.newRequest(uri).timeout(requestTimeoutMs, TimeUnit.MILLISECONDS);
            synchronized (this) {
                // A child handler can be disposed while its request is waiting behind another bridge call.
                if (closed || !active.getAsBoolean()) {
                    throw new TimeoutException("Nuki request is no longer active");
                }
                inFlight = request;
            }
            try {
                logger.debug("executeRequest({})", uri.getPath());
                ContentResponse response = request.send();
                logger.debug("contentResponseAsString[{}]", response.getContentAsString());
                return response;
            } finally {
                synchronized (this) {
                    inFlight = null;
                }
            }
        } finally {
            requestLock.unlock();
        }
    }

    /**
     * Prevents child handlers that still hold this client from starting a request during disposal.
     */
    public synchronized void stopAcceptingRequests() {
        closed = true;
    }

    /**
     * Aborts the active request and removes the matching callback if this can finish within the cleanup budget.
     */
    public void close(@Nullable String callbackUrl) {
        long deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(CLEANUP_TIMEOUT_MS);
        Request request;
        synchronized (this) {
            closed = true;
            request = inFlight;
        }
        if (request != null) {
            request.abort(new TimeoutException("Nuki HTTP client is closed"));
        }
        if (callbackUrl == null) {
            return;
        }
        try {
            if (requestLock.tryLock(deadline - System.nanoTime(), TimeUnit.NANOSECONDS)) {
                try {
                    BridgeCallbackListResponse response = parseCallbackList(
                            executeCleanupRequest(linkBuilder.callbackList(), deadline));
                    for (BridgeApiCallbackListCallbackDto callback : response.getCallbacks()) {
                        if (callbackUrl.equals(callback.getUrl())) {
                            ContentResponse removed = executeCleanupRequest(
                                    linkBuilder.callbackRemove(callback.getId()), deadline);
                            if (removed.getStatus() != HttpStatus.OK_200) {
                                logger.debug("Nuki bridge rejected callback removal with HTTP {}", removed.getStatus());
                            }
                        }
                    }
                } finally {
                    requestLock.unlock();
                }
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (ExecutionException | TimeoutException | JsonParseException e) {
            logger.debug("Could not finish Nuki callback cleanup: {}", e.getMessage());
        }
    }

    private ContentResponse executeCleanupRequest(URI uri, long deadline)
            throws InterruptedException, ExecutionException, TimeoutException {
        long remainingMs = TimeUnit.NANOSECONDS.toMillis(deadline - System.nanoTime());
        if (remainingMs <= 0) {
            throw new TimeoutException("Nuki callback cleanup deadline elapsed");
        }
        return httpClient.newRequest(uri).timeout(remainingMs, TimeUnit.MILLISECONDS).send();
    }

    private NukiBaseResponse handleException(Exception e) {
        if (e instanceof InterruptedException) {
            Thread.currentThread().interrupt();
            return new NukiBaseResponse(HttpStatus.REQUEST_TIMEOUT_408, "Nuki bridge request interrupted");
        }
        if (e instanceof TimeoutException) {
            logger.debug("Nuki bridge request timed out: {}", e.getMessage());
            return new NukiBaseResponse(HttpStatus.REQUEST_TIMEOUT_408, "Timeout while calling the Nuki bridge");
        }
        if (e instanceof ExecutionException) {
            Throwable cause = e.getCause();
            if (cause instanceof HttpResponseException causeException) {
                int status = causeException.getResponse().getStatus();
                String reason = causeException.getResponse().getReason();
                logger.debug("HTTP Response Exception! Status[{}] - Reason[{}]! Check your API Token!", status, reason);
                return new NukiBaseResponse(status, reason);
            } else if (cause instanceof InterruptedIOException) {
                logger.debug(
                        "InterruptedIOException! Exception[{}]! Check IP/Port configuration and if Nuki Bridge is powered on!",
                        e.getMessage());
                return new NukiBaseResponse(HttpStatus.REQUEST_TIMEOUT_408,
                        "InterruptedIOException! Check IP/Port configuration and if Nuki Bridge is powered on!");
            } else if (cause instanceof SocketException) {
                logger.debug(
                        "SocketException! Exception[{}]! Check IP/Port configuration and if Nuki Bridge is powered on!",
                        e.getMessage());
                return new NukiBaseResponse(HttpStatus.NOT_FOUND_404,
                        "SocketException! Check IP/Port configuration and if Nuki Bridge is powered on!");
            }
        }
        logger.error("Could not handle Exception! Exception[{}]", e.getMessage(), e);
        return new NukiBaseResponse(HttpStatus.INTERNAL_SERVER_ERROR_500, e.getMessage());
    }

    public BridgeInfoResponse getBridgeInfo() {
        logger.debug("getBridgeInfo() in thread {}", Thread.currentThread().threadId());
        try {
            ContentResponse contentResponse = executeRequest(linkBuilder.info());
            int status = contentResponse.getStatus();
            String response = contentResponse.getContentAsString();
            logger.debug("getBridgeInfo status[{}] response[{}]", status, response);
            if (status == HttpStatus.OK_200) {
                BridgeApiInfoDto bridgeApiInfoDto = gson.fromJson(response, BridgeApiInfoDto.class);
                logger.debug("getBridgeInfo OK");
                return new BridgeInfoResponse(status, contentResponse.getReason(), bridgeApiInfoDto);
            } else {
                logger.debug("Could not get Bridge Info! Status[{}] - Response[{}]", status, response);
                return new BridgeInfoResponse(status, contentResponse.getReason(), null);
            }
        } catch (Exception e) {
            logger.debug("Could not get Bridge Info! Exception[{}]", e.getMessage());
            return new BridgeInfoResponse(handleException(e));
        }
    }

    public BridgeListResponse getList(BooleanSupplier active) {
        logger.debug("getList() in thread {}", Thread.currentThread().threadId());
        try {
            ContentResponse contentResponse = executeRequest(linkBuilder.list(), active);
            int status = contentResponse.getStatus();
            String response = contentResponse.getContentAsString();
            logger.debug("getList status[{}] response[{}]", status, response);
            if (status == HttpStatus.OK_200) {
                BridgeApiListDeviceDto[] bridgeApiInfoDtoArray = gson.fromJson(response,
                        BridgeApiListDeviceDto[].class);
                logger.debug("getList OK");
                return new BridgeListResponse(status, contentResponse.getReason(),
                        Arrays.asList(bridgeApiInfoDtoArray));
            } else {
                logger.debug("Could not get Bridge Info! Status[{}] - Response[{}]", status, response);
                return new BridgeListResponse(status, contentResponse.getReason(), null);
            }
        } catch (Exception e) {
            logger.debug("Could not get List! Exception[{}]", e.getMessage());
            return new BridgeListResponse(handleException(e));
        }
    }

    public BridgeLockStateResponse getBridgeLockState(String nukiId, int deviceType, BooleanSupplier active) {
        logger.debug("getBridgeLockState({}) in thread {}", nukiId, Thread.currentThread().threadId());

        try {
            ContentResponse contentResponse = executeRequest(linkBuilder.lockState(nukiId, deviceType), active);
            int status = contentResponse.getStatus();
            String response = contentResponse.getContentAsString();
            logger.debug("getBridgeLockState status[{}] response[{}]", status, response);
            if (status == HttpStatus.OK_200) {
                BridgeApiLockStateDto bridgeApiLockStateDto = gson.fromJson(response, BridgeApiLockStateDto.class);
                logger.debug("getBridgeLockState OK");
                return new BridgeLockStateResponse(status, contentResponse.getReason(), bridgeApiLockStateDto);
            } else {
                logger.debug("Could not get Lock State! Status[{}] - Response[{}]", status, response);
                return new BridgeLockStateResponse(status, contentResponse.getReason(), null);
            }
        } catch (Exception e) {
            logger.debug("Could not get Bridge Lock State!", e);
            return new BridgeLockStateResponse(handleException(e));
        }
    }

    public BridgeLockActionResponse getSmartLockAction(String nukiId, SmartLockAction action, int deviceType,
            BooleanSupplier active) {
        return getBridgeLockAction(nukiId, action.getAction(), deviceType, active);
    }

    public BridgeLockActionResponse getOpenerAction(String nukiId, OpenerAction action, BooleanSupplier active) {
        return getBridgeLockAction(nukiId, action.getAction(), NukiBindingConstants.DEVICE_OPENER, active);
    }

    private BridgeLockActionResponse getBridgeLockAction(String nukiId, int lockAction, int deviceType,
            BooleanSupplier active) {
        logger.debug("getBridgeLockAction({}, {}) in thread {}", nukiId, lockAction, Thread.currentThread().threadId());
        try {
            ContentResponse contentResponse = executeRequest(linkBuilder.lockAction(nukiId, deviceType, lockAction),
                    active);
            int status = contentResponse.getStatus();
            String response = contentResponse.getContentAsString();
            logger.debug("getBridgeLockAction status[{}] response[{}]", status, response);
            if (status == HttpStatus.OK_200) {
                BridgeApiLockActionDto bridgeApiLockActionDto = gson.fromJson(response, BridgeApiLockActionDto.class);
                logger.debug("getBridgeLockAction OK");
                return new BridgeLockActionResponse(status, contentResponse.getReason(), bridgeApiLockActionDto);
            } else {
                logger.debug("Could not execute Lock Action! Status[{}] - Response[{}]", status, response);
                return new BridgeLockActionResponse(status, contentResponse.getReason(), null);
            }
        } catch (Exception e) {
            logger.debug("Could not execute Lock Action! Exception[{}]", e.getMessage());
            return new BridgeLockActionResponse(handleException(e));
        }
    }

    public BridgeCallbackAddResponse getBridgeCallbackAdd(String callbackUrl) {
        logger.debug("getBridgeCallbackAdd({}) in thread {}", callbackUrl, Thread.currentThread().threadId());
        try {
            ContentResponse contentResponse = executeRequest(linkBuilder.callbackAdd(callbackUrl));
            int status = contentResponse.getStatus();
            String response = contentResponse.getContentAsString();
            logger.debug("getBridgeCallbackAdd status[{}] response[{}]", status, response);
            if (status == HttpStatus.OK_200) {
                BridgeApiCallbackAddDto bridgeApiCallbackAddDto = gson.fromJson(response,
                        BridgeApiCallbackAddDto.class);
                logger.debug("getBridgeCallbackAdd OK");
                return new BridgeCallbackAddResponse(status, contentResponse.getReason(), bridgeApiCallbackAddDto);
            } else {
                logger.debug("Could not execute Callback Add! Status[{}] - Response[{}]", status, response);
                return new BridgeCallbackAddResponse(status, contentResponse.getReason(), null);
            }
        } catch (Exception e) {
            logger.debug("Could not execute Callback Add! Exception[{}]", e.getMessage());
            return new BridgeCallbackAddResponse(handleException(e));
        }
    }

    public BridgeCallbackListResponse getBridgeCallbackList() {
        logger.debug("getBridgeCallbackList() in thread {}", Thread.currentThread().threadId());
        try {
            return parseCallbackList(executeRequest(linkBuilder.callbackList()));
        } catch (Exception e) {
            logger.debug("Could not execute Callback List! Exception[{}]", e.getMessage());
            return new BridgeCallbackListResponse(handleException(e));
        }
    }

    private BridgeCallbackListResponse parseCallbackList(ContentResponse response) {
        int status = response.getStatus();
        String body = response.getContentAsString();
        logger.debug("getBridgeCallbackList status[{}] response[{}]", status, body);
        BridgeApiCallbackListDto callbacks = status == HttpStatus.OK_200
                ? gson.fromJson(body, BridgeApiCallbackListDto.class)
                : null;
        return new BridgeCallbackListResponse(status, response.getReason(), callbacks);
    }

    public BridgeCallbackRemoveResponse getBridgeCallbackRemove(int id) {
        logger.debug("getBridgeCallbackRemove({}) in thread {}", id, Thread.currentThread().threadId());
        try {
            ContentResponse contentResponse = executeRequest(linkBuilder.callbackRemove(id));
            int status = contentResponse.getStatus();
            String response = contentResponse.getContentAsString();
            logger.debug("getBridgeCallbackRemove status[{}] response[{}]", status, response);
            if (status == HttpStatus.OK_200) {
                BridgeApiCallbackRemoveDto bridgeApiCallbackRemoveDto = gson.fromJson(response,
                        BridgeApiCallbackRemoveDto.class);
                logger.debug("getBridgeCallbackRemove OK");
                return new BridgeCallbackRemoveResponse(status, contentResponse.getReason(),
                        bridgeApiCallbackRemoveDto);
            } else {
                logger.debug("Could not execute Callback Remove! Status[{}] - Response[{}]", status, response);
                return new BridgeCallbackRemoveResponse(status, contentResponse.getReason(), null);
            }
        } catch (Exception e) {
            logger.debug("Could not execute Callback Remove! Exception[{}]", e.getMessage());
            return new BridgeCallbackRemoveResponse(handleException(e));
        }
    }
}
