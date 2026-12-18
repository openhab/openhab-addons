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
package org.openhab.binding.amazonechocontrol.internal.util;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.is;
import static org.hamcrest.Matchers.not;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jetty.http.HttpFields;
import org.eclipse.jetty.http.HttpHeader;
import org.junit.jupiter.api.Test;

/**
 * The {@link HttpUtilTest} contains tests for the log redaction of the {@link HttpUtil} class
 *
 * @author Martin Littkovsky - Initial contribution
 */
@NonNullByDefault
public class HttpUtilTest {

    @Test
    public void testCredentialHeadersAreHiddenAndOtherHeadersKept() {
        HttpFields headers = HttpFields.build().put(HttpHeader.AUTHORIZATION, "Bearer Atna|secret")
                .put(HttpHeader.COOKIE, "session-id=123-4567890").put("csrf", "-1234567890")
                .put(HttpHeader.ACCEPT_LANGUAGE, "de-DE");

        assertThat(HttpUtil.logToString(headers), is("[Authorization=***,Cookie=***,csrf=***,Accept-Language=de-DE]"));
    }

    @Test
    public void testSetCookieHidesOnlyTheCookieValue() {
        HttpFields headers = HttpFields.build().add(HttpHeader.SET_COOKIE,
                "at-acbde=Atza|secret; Domain=.amazon.de; Path=/; Secure; HttpOnly");

        assertThat(HttpUtil.logToString(headers),
                is("[Set-Cookie=at-acbde=***; Domain=.amazon.de; Path=/; Secure; HttpOnly]"));
    }

    @Test
    public void testLocationHeaderHidesTheAuthorizationCodeAndTheAccessToken() {
        HttpFields headers = HttpFields.build().put(HttpHeader.LOCATION,
                "https://www.amazon.de/ap/maplanding?openid.oa2.authorization_code=ANsecret"
                        + "&openid.oa2.access_token=Atna%7Csecret&openid.mode=id_res");

        assertThat(HttpUtil.logToString(headers), is("[Location=https://www.amazon.de/ap/maplanding?"
                + "openid.oa2.authorization_code=***&openid.oa2.access_token=***&openid.mode=id_res]"));
    }

    @Test
    public void testRegisterRequestHidesTheAuthorizationCodeAndTheCodeVerifier() {
        String json = "{\"auth_data\":{\"client_id\":\"abc\",\"authorization_code\":\"ANsecret1\","
                + "\"code_verifier\":\"secret2\"},\"requested_token_type\":[\"bearer\",\"mac_dms\"]}";

        assertThat(HttpUtil.redact(json), is("{\"auth_data\":{\"client_id\":\"abc\",\"authorization_code\":\"***\","
                + "\"code_verifier\":\"***\"},\"requested_token_type\":[\"bearer\",\"mac_dms\"]}"));
    }

    @Test
    public void testSignInFormHidesEmailAndPassword() {
        String form = "appActionToken=abc&email=owner%40example.com&password=hunter2&rememberMe=true";

        assertThat(HttpUtil.redact(form), is("appActionToken=abc&email=***&password=***&rememberMe=true"));
    }

    @Test
    public void testTokenRequestHidesTheRefreshToken() {
        String form = "app_name=Amazon%20Alexa&source_token=Atnr|secret&requested_token_type=access_token"
                + "&source_token_type=refresh_token";

        assertThat(HttpUtil.redact(form), is("app_name=Amazon%20Alexa&source_token=***"
                + "&requested_token_type=access_token&source_token_type=refresh_token"));
    }

    @Test
    public void testRedirectLocationHidesTheAuthorizationCode() {
        String location = "https://www.amazon.de/ap/maplanding?openid.assoc_handle=amzn_dp_project_dee_ios"
                + "&openid.oa2.authorization_code=ANsecret&openid.mode=id_res";

        assertThat(HttpUtil.redact(location), is("https://www.amazon.de/ap/maplanding?"
                + "openid.assoc_handle=amzn_dp_project_dee_ios&openid.oa2.authorization_code=***&openid.mode=id_res"));
    }

    @Test
    public void testRegisterResponseHidesTokensCookiesAndPrivateKeyAtAnyDepth() {
        String json = """
                {"response":{"success":{"tokens":{"website_cookies":[{"Name":"session-id","Value":"secret1"}],\
                "mac_dms":{"device_private_key":"secret2","adp_token":"secret3"},\
                "bearer":{"access_token":"secret4","refresh_token":"secret5","expires_in":"3600"}},\
                "extensions":{"device_info":{"device_name":"openHAB"}}}}}""";

        String redacted = HttpUtil.redact(json);

        assertThat(redacted, not(containsString("secret")));
        assertThat(redacted, containsString("\"expires_in\":\"3600\""));
        assertThat(redacted, containsString("\"device_name\":\"openHAB\""));
    }

    @Test
    public void testExchangeTokenResponseHidesTheCookies() {
        String json = "{\"response\":{\"tokens\":{\"cookies\":{\".amazon.de\":[{\"Name\":\"at-acbde\","
                + "\"Value\":\"secret\"}]}}},\"request_id\":\"a1b2\"}";

        assertThat(HttpUtil.redact(json),
                is("{\"response\":{\"tokens\":{\"cookies\":\"***\"}},\"request_id\":\"a1b2\"}"));
    }

    @Test
    public void testTokenResponseHidesBothCopiesOfTheAccessToken() {
        String json = "{\"access_token\":\"Atna|secret1\",\"response\":{\"token_expires_in\":\"3600\","
                + "\"token\":\"Atna|secret2\"},\"expires_in\":3600}";

        assertThat(HttpUtil.redact(json), is("{\"access_token\":\"***\",\"response\":{\"token_expires_in\":\"3600\","
                + "\"token\":\"***\"},\"expires_in\":3600}"));
    }

    @Test
    public void testAmazonTokensAreHiddenUnderAnyName() {
        assertThat(HttpUtil.redact("{\"unknown\":{\"value\":\"Atza|IwEBIA-x_y+z/0=\"}}"),
                is("{\"unknown\":{\"value\":\"***\"}}"));
        assertThat(HttpUtil.redact("grant=Atnr%7CEwICIA-x&mode=refresh"), is("grant=***&mode=refresh"));
    }

    @Test
    public void testOtherContentIsLeftUnchanged() {
        String json = "{\"devices\":[{\"serialNumber\":\"G0911234\",\"online\":true}]}";
        String html = "<html><body>Sign-In</body></html>";

        assertThat(HttpUtil.redact(json), is(json));
        assertThat(HttpUtil.redact(html), is(html));
        assertThat(HttpUtil.redact(null), is("null"));
    }

    @Test
    public void testMalformedJsonFallsBackToParameterRedaction() {
        String text = "{not json&password=hunter2";

        assertThat(HttpUtil.redact(text), is("{not json&password=***"));
    }
}
