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
package org.openhab.binding.icloud.internal.testing;

import java.time.Duration;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.openhab.binding.icloud.internal.ICloudSession;
import org.openhab.binding.icloud.internal.auth.SignInFlow;
import org.openhab.binding.icloud.internal.auth.TwoFactorMethod;
import org.openhab.core.storage.Storage;
import org.openhab.core.test.storage.VolatileStorage;

/**
 * Wires a {@link SignInFlow} to a scripted transport and a fake push service.
 *
 * @author Simon Spielmann - Initial contribution
 */
@NonNullByDefault
@SuppressWarnings("null")
public class FlowFixture {

    public static final String AUTH = "https://idmsa.apple.com/appleauth/auth";

    public final Storage<String> storage = new VolatileStorage<>();
    public final ScriptedTransport transport = new ScriptedTransport();
    public final FakeApnsConnector connector = new FakeApnsConnector();
    public ICloudSession session = new ICloudSession(storage, transport, Duration.ofSeconds(5));

    public SignInFlow flow(TwoFactorMethod method) {
        session.bindAccount(ICloudSession.accountHash(Fixtures.APPLE_ID));
        return new SignInFlow(session, Fixtures.APPLE_ID, Fixtures.PASSWORD, method, connector, Duration.ofMillis(300),
                Duration.ofMillis(300));
    }

    /** A stored, trusted session as a previous run leaves it. */
    public FlowFixture withStoredSession() {
        storage.put(ICloudSession.SESSION_DATA_KEY, "{\"sessionToken\":\"" + Fixtures.SESSION_TOKEN
                + "\",\"trustToken\":\"" + Fixtures.TRUST_TOKEN + "\",\"version\":2}");
        session = new ICloudSession(storage, transport, Duration.ofSeconds(5));
        return this;
    }

    /**
     * Adds the rules of a normal sign-in for everything the test did not script before. Rules added earlier win.
     *
     * @param complete answer of {@code signin/complete}
     */
    public FlowFixture defaults(FakeResponse complete) {
        transport.on("GET", "/authorize/signin",
                FakeResponse.of(200, Fixtures.signInPage(null, 0)).header("scnt", "scnt-0")
                        .header("X-Apple-ID-Session-Id", "sid-0").header("X-Apple-Auth-Attributes", "attrs-0"));
        transport.on("POST", "/signin/init", FakeResponse.of(200, Fixtures.signInInit(1000)));
        transport.on("POST", "/signin/complete", complete);
        transport.on("POST", "/accountLogin", FakeResponse.of(200, Fixtures.accountData(true, false)));
        return this;
    }

    public static FakeResponse signedIn() {
        return FakeResponse.of(200, "{\"authType\":\"hsa2\"}").header("X-Apple-Session-Token", "session-2")
                .header("X-Apple-TwoSV-Trust-Token", "trust-2");
    }

    public static FakeResponse twoFactorRequired() {
        return FakeResponse.of(409, "{\"authType\":\"hsa2\"}").header("X-Apple-TwoSV-Trust-Eligible", "true")
                .header("scnt", "scnt-1");
    }
}
