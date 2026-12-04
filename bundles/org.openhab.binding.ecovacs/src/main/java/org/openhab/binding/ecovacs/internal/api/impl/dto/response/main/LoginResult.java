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
package org.openhab.binding.ecovacs.internal.api.impl.dto.response.main;

import com.google.gson.annotations.SerializedName;

/**
 * @author Andreas Rothstein - Initial contribution
 */
public class LoginResult {
    public static final String RESULT_SUCCESS = "SUCCESS";
    public static final String RESULT_HIGH_RISK = "HIGH_RISK";

    @SerializedName("loginResult")
    private final String result;

    @SerializedName("riskTicket")
    private final String riskTicket;

    @SerializedName("loginRiskScene")
    private final String riskScene;

    @SerializedName("uid")
    private final String uid;

    @SerializedName("accessToken")
    private final String accessToken;

    public LoginResult(String result, String riskTicket, String riskScene, String uid, String accessToken) {
        this.result = result;
        this.riskTicket = riskTicket;
        this.riskScene = riskScene;
        this.uid = uid;
        this.accessToken = accessToken;
    }

    public String getResult() {
        return result;
    }

    public String getRiskTicket() {
        return riskTicket;
    }

    public String getRiskScene() {
        return riskScene;
    }

    public String getUid() {
        return uid;
    }

    public String getAccessToken() {
        return accessToken;
    }
}
