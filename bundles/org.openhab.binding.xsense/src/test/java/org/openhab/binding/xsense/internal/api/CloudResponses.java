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
package org.openhab.binding.xsense.internal.api;

import org.eclipse.jdt.annotation.NonNullByDefault;

/**
 * Cloud responses shared by the tests. All values are made up, nothing has been captured from a real login. The mocked
 * server doesn't verify the signature, so the challenge only has to be well-formed.
 *
 * @author Andreas Rothstein - Initial contribution
 */
@NonNullByDefault
public class CloudResponses {

    public static final String SRP_B = "5a7b9c1d3e5f7a9b";

    public static final String CLIENT_INFO_OK = """
            {"reCode":200,"reData":{"clientId":"cid","clientSecret":"AAECA215c2VjcmV0/w==",
             "cgtRegion":"us-east-1","userPoolId":"us-east-1_pool"}}
            """;

    // SECRET_BLOCK is the Base64 encoded text "secret-block"
    public static final String CHALLENGE_OK = """
            {"ChallengeName":"PASSWORD_VERIFIER","ChallengeParameters":{"USERNAME":"user-id","USER_ID_FOR_SRP":"user-id",
             "SALT":"a1b2c3d4e5f6","SRP_B":"%s","SECRET_BLOCK":"c2VjcmV0LWJsb2Nr"}}
            """
            .formatted(SRP_B);

    private CloudResponses() {
    }

    public static String authenticationResult(String accessToken, String refreshToken, String expiresInJson) {
        return "{\"AuthenticationResult\":{\"AccessToken\":\"%s\",\"RefreshToken\":\"%s\",\"ExpiresIn\":%s}}"
                .formatted(accessToken, refreshToken, expiresInJson);
    }

    public static String apiResponse(String reDataJson) {
        return "{\"reCode\":200,\"reData\":" + reDataJson + "}";
    }
}
