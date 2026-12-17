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
package org.openhab.binding.icloud.internal;

import java.io.IOException;
import java.time.Duration;
import java.util.Map;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.openhab.binding.icloud.internal.auth.AuthResult;
import org.openhab.binding.icloud.internal.auth.CodeResult;
import org.openhab.binding.icloud.internal.auth.SignInException;
import org.openhab.binding.icloud.internal.auth.SignInFlow;
import org.openhab.binding.icloud.internal.auth.TwoFactorChallenge;
import org.openhab.binding.icloud.internal.auth.TwoFactorMethod;
import org.openhab.binding.icloud.internal.auth.bridge.ApnsConnector;
import org.openhab.binding.icloud.internal.auth.bridge.JdkApnsConnector;
import org.openhab.binding.icloud.internal.utilities.Pair;
import org.openhab.core.storage.Storage;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Facade to the Apple iCloud API for the handler. It owns the session, the sign-in flow and the Find My manager of the
 * current login. {@link #openChallenge()}, {@link #closeChallenge()} and {@link #close()} never block and take no
 * lock, so a disposed handler does not wait for a running request.
 *
 * The implementation of this class is inspired by https://github.com/picklepete/pyicloud.
 *
 * @author Simon Spielmann - Initial contribution
 * @author Simon Spielmann - Facade over session and sign-in flow
 */
@NonNullByDefault
public class ICloudService {

    private static final Duration PUSH_WAIT = Duration.ofSeconds(10);
    private static final Duration CONNECT_WAIT = Duration.ofSeconds(10);

    private final Logger logger = LoggerFactory.getLogger(ICloudService.class);

    private final ICloudSession session;
    private final SignInFlow flow;
    private final Object managerLock = new Object();
    private @Nullable FindMyIPhoneServiceManager findMyManager;

    /**
     * The constructor.
     *
     * @param appleId Apple id (e-mail address) for authentication
     * @param password Password used for authentication
     * @param stateStorage Storage to save authentication state
     * @param method how the 2-FA code is delivered
     */
    public ICloudService(String appleId, String password, Storage<String> stateStorage, TwoFactorMethod method) {
        this(new ICloudSession(stateStorage), new JdkApnsConnector(), appleId, password, method);
    }

    ICloudService(ICloudSession session, ApnsConnector connector, String appleId, String password,
            TwoFactorMethod method) {
        this.session = session;
        this.session.setDefaultHeaders(Pair.of("Origin", IdmsaHeaders.HOME_ENDPOINT),
                Pair.of("Referer", IdmsaHeaders.HOME_ENDPOINT + "/"));
        // Data of another Apple ID is discarded before the first request.
        this.session.bindAccount(ICloudSession.accountHash(appleId));
        this.flow = new SignInFlow(session, appleId, password, method, connector, PUSH_WAIT, CONNECT_WAIT);
    }

    /**
     * Restores the session or signs in.
     *
     * @return {@link AuthResult.Authenticated} or {@link AuthResult.CodeRequired}
     * @throws IOException if I/O error occurred
     * @throws InterruptedException if request was interrupted
     * @throws ICloudApiResponseException for HTTP 5xx
     * @throws SignInException for an outcome that needs a user action
     */
    public AuthResult authenticate()
            throws IOException, InterruptedException, ICloudApiResponseException, SignInException {
        synchronized (managerLock) {
            findMyManager = null;
        }
        return flow.authenticate();
    }

    /**
     * Signs in again with the stored trust token, without restoring the session first.
     *
     * @return {@link AuthResult.Authenticated} or {@link AuthResult.CodeRequired}
     * @throws IOException if I/O error occurred
     * @throws InterruptedException if request was interrupted
     * @throws ICloudApiResponseException for HTTP 5xx
     * @throws SignInException for an outcome that needs a user action
     */
    public AuthResult signInAgain()
            throws IOException, InterruptedException, ICloudApiResponseException, SignInException {
        synchronized (managerLock) {
            findMyManager = null;
        }
        return flow.signInAgain();
    }

    /**
     * Validates a code and completes the login.
     *
     * @param challenge the challenge the user saw
     * @param code the code
     * @return the outcome
     * @throws InterruptedException if the thread was interrupted
     */
    public CodeResult submitCode(TwoFactorChallenge challenge, String code) throws InterruptedException {
        return flow.submitCode(challenge, code);
    }

    /**
     * Starts a new challenge without a new sign-in.
     *
     * @return the pending challenge
     * @throws InterruptedException if the thread was interrupted
     * @throws SignInException if no route delivers a code
     */
    public AuthResult startNewChallenge() throws InterruptedException, SignInException {
        return flow.startNewChallenge();
    }

    /**
     * @return the open challenge, if any
     */
    public @Nullable TwoFactorChallenge openChallenge() {
        return flow.openChallenge();
    }

    /**
     * Ends the open challenge.
     */
    public void closeChallenge() {
        flow.closeChallenge();
    }

    /**
     * Ends the challenge and the session. Idempotent.
     */
    public void close() {
        flow.close();
        session.close();
    }

    /**
     * Deletes the stored session data and stops further writes, also of a request that is still running.
     */
    public void deleteSessionData() {
        session.deleteData();
    }

    /**
     * Get access to find my iPhone service.
     *
     * @return Instance of {@link FindMyIPhoneServiceManager} for this login.
     * @throws IOException if I/O error occurred
     * @throws InterruptedException if this request was interrupted
     */
    public FindMyIPhoneServiceManager getDevices() throws IOException, InterruptedException {
        synchronized (managerLock) {
            FindMyIPhoneServiceManager manager = findMyManager;
            if (manager == null) {
                String webserviceUrl = getWebserviceUrl("findme");
                if (webserviceUrl == null) {
                    throw new IllegalStateException("Webservice URLs not set. Need to authenticate first.");
                }
                manager = new FindMyIPhoneServiceManager(session, webserviceUrl);
                findMyManager = manager;
            }
            return manager;
        }
    }

    private @Nullable String getWebserviceUrl(String wsKey) {
        Map<String, Object> data = flow.accountData();
        if (data == null || !(data.get("webservices") instanceof Map<?, ?> webservices)) {
            return null;
        }
        if (webservices.get(wsKey) instanceof Map<?, ?> wsMap && wsMap.get("url") instanceof String url) {
            return url;
        }
        logger.error("Webservices result map has not expected format.");
        return null;
    }
}
