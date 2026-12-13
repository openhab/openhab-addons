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
import java.util.concurrent.CancellationException;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jetty.client.ContentResponse;
import org.eclipse.jetty.client.HttpClient;
import org.eclipse.jetty.client.HttpResponseException;
import org.eclipse.jetty.client.Request;
import org.eclipse.jetty.http.HttpMethod;
import org.eclipse.jetty.http.HttpStatus;
import org.openhab.binding.nuki.internal.constants.NukiBindingConstants;
import org.openhab.binding.nuki.internal.constants.NukiLinkBuilder;
import org.openhab.binding.nuki.internal.constants.OpenerAction;
import org.openhab.binding.nuki.internal.constants.SmartLockAction;
import org.openhab.binding.nuki.internal.dto.BridgeApiCallbackAddDto;
import org.openhab.binding.nuki.internal.dto.BridgeApiCallbackListDto;
import org.openhab.binding.nuki.internal.dto.BridgeApiCallbackRemoveDto;
import org.openhab.binding.nuki.internal.dto.BridgeApiInfoDto;
import org.openhab.binding.nuki.internal.dto.BridgeApiListDeviceDto;
import org.openhab.binding.nuki.internal.dto.BridgeApiLockActionDto;
import org.openhab.binding.nuki.internal.dto.BridgeApiLockStateDto;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.google.gson.Gson;

/**
 * The {@link NukiHttpClient} class is responsible for getting data from the Nuki Bridge.
 * <p>
 * Failed requests are reported by the returned response. The exception is a request cancelled by
 * {@link #close()}, or whose thread was interrupted while waiting for the Bridge: every
 * request method then throws {@link CancellationException}. Callers that are not expected to run during shutdown
 * must catch it, as an exception escaping a periodic task stops that task.
 *
 * @author Markus Katter - Initial contribution
 * @author Jan Vybíral - Hashed token authentication
 * @author Jan Vybíral - Request timeout, cancellation of pending requests
 */
@NonNullByDefault
public class NukiHttpClient implements AutoCloseable {

    private final Logger logger = LoggerFactory.getLogger(NukiHttpClient.class);

    private final HttpClient httpClient;
    private final Gson gson;
    private final NukiLinkBuilder linkBuilder;
    private final int requestTimeoutSeconds;

    /**
     * The Bridge only accepts a single HTTP connection at a time, so requests are executed one by one. Waiting
     * requests can be released by cancelling the lock.
     */
    private final CancellableLock requestLock = new CancellableLock();
    /** Taken by {@link #close()} to mark the client closed and while publishing results, see {@link #runIfOpen} */
    private final Object publishLock = new Object();
    private volatile boolean closed;

    /**
     * @param requestTimeoutSeconds total time limit for a single Bridge request. Lock actions are answered by the
     *            Bridge only after the lock has finished moving, so this must be comfortably above that.
     */
    public NukiHttpClient(HttpClient httpClient, NukiLinkBuilder linkBuilder, int requestTimeoutSeconds) {
        logger.debug("Instantiating NukiHttpClient with timeout {}s", requestTimeoutSeconds);
        this.httpClient = httpClient;
        this.linkBuilder = linkBuilder;
        this.requestTimeoutSeconds = requestTimeoutSeconds;
        gson = new Gson();
    }

    /**
     * Shuts this client down for good: aborts the request being executed, fails all requests which are waiting for it
     * and rejects all new ones. They throw {@link CancellationException}.
     */
    @Override
    public void close() {
        // Only marking the client is done under the lock, aborting the request is not needed to stop publishing
        synchronized (publishLock) {
            closed = true;
        }
        requestLock.close();
    }

    /**
     * @return true if {@link #close()} was called, i.e. the owner of this client is gone and results received through
     *         it must not be used anymore
     */
    public boolean isClosed() {
        return closed;
    }

    /**
     * Runs the given action unless this client is closed. Results of requests have to be published this way, as
     * checking {@link #isClosed()} and publishing right after would leave a gap in which the client can be closed.
     * {@link #close()} waits for an action which is running, so nothing is published after it returned.
     *
     * <p>
     * The action must be quick and must not make requests, as it blocks {@link #close()}.
     *
     * @return true if the action was run
     */
    public boolean runIfOpen(Runnable action) {
        synchronized (publishLock) {
            if (closed) {
                return false;
            }
            action.run();
            return true;
        }
    }

    private ContentResponse executeRequest(URI uri) throws InterruptedException, ExecutionException, TimeoutException {
        try (CancellableLock.Permit permit = requestLock.acquire()) {
            logger.debug("executeRequest({})", uri);
            Request request = httpClient.newRequest(uri).method(HttpMethod.GET).timeout(requestTimeoutSeconds,
                    TimeUnit.SECONDS);
            permit.onCancel(() -> request.abort(new CancellationException("Request cancelled")));
            ContentResponse contentResponse = request.send();
            logger.debug("contentResponseAsString[{}]", contentResponse.getContentAsString());
            return contentResponse;
        }
    }

    /**
     * Translates a failed request to a response. Cancellation is not a failure of the request but a decision to stop
     * waiting for its result, so it is not translated.
     *
     * @throws CancellationException if the request was cancelled or the waiting thread was interrupted
     */
    private NukiBaseResponse handleException(Exception e) {
        if (e instanceof InterruptedException) {
            Thread.currentThread().interrupt();
            throw (CancellationException) new CancellationException("Request interrupted").initCause(e);
        } else if (e instanceof CancellationException cancellation) {
            throw cancellation;
        } else if (e instanceof ExecutionException && e.getCause() instanceof CancellationException cancellation) {
            throw cancellation;
        } else if (e instanceof TimeoutException) {
            logger.debug("Request timed out after {}s! Check IP/Port configuration and if Nuki Bridge is powered on!",
                    requestTimeoutSeconds);
            return new NukiBaseResponse(HttpStatus.REQUEST_TIMEOUT_408,
                    "Request timed out! Check IP/Port configuration and if Nuki Bridge is powered on!");
        } else if (e instanceof ExecutionException) {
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

    public BridgeListResponse getList() {
        logger.debug("getList() in thread {}", Thread.currentThread().threadId());
        try {
            ContentResponse contentResponse = executeRequest(linkBuilder.list());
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

    public BridgeLockStateResponse getBridgeLockState(String nukiId, int deviceType) {
        logger.debug("getBridgeLockState({}) in thread {}", nukiId, Thread.currentThread().threadId());

        try {
            ContentResponse contentResponse = executeRequest(linkBuilder.lockState(nukiId, deviceType));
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

    public BridgeLockActionResponse getSmartLockAction(String nukiId, SmartLockAction action, int deviceType) {
        return getBridgeLockAction(nukiId, action.getAction(), deviceType);
    }

    public BridgeLockActionResponse getOpenerAction(String nukiId, OpenerAction action) {
        return getBridgeLockAction(nukiId, action.getAction(), NukiBindingConstants.DEVICE_OPENER);
    }

    private BridgeLockActionResponse getBridgeLockAction(String nukiId, int lockAction, int deviceType) {
        logger.debug("getBridgeLockAction({}, {}) in thread {}", nukiId, lockAction, Thread.currentThread().threadId());
        try {
            ContentResponse contentResponse = executeRequest(linkBuilder.lockAction(nukiId, deviceType, lockAction));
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
            ContentResponse contentResponse = executeRequest(linkBuilder.callbackList());
            int status = contentResponse.getStatus();
            String response = contentResponse.getContentAsString();
            logger.debug("getBridgeCallbackList status[{}] response[{}]", status, response);
            if (status == HttpStatus.OK_200) {
                BridgeApiCallbackListDto bridgeApiCallbackListDto = gson.fromJson(response,
                        BridgeApiCallbackListDto.class);
                logger.debug("getBridgeCallbackList OK");
                return new BridgeCallbackListResponse(status, contentResponse.getReason(), bridgeApiCallbackListDto);
            } else {
                logger.debug("Could not execute Callback List! Status[{}] - Response[{}]", status, response);
                return new BridgeCallbackListResponse(status, contentResponse.getReason(), null);
            }
        } catch (Exception e) {
            logger.debug("Could not execute Callback List! Exception[{}]", e.getMessage());
            return new BridgeCallbackListResponse(handleException(e));
        }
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
