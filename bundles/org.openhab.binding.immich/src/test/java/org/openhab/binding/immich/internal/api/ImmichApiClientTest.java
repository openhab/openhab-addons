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

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.is;
import static org.junit.jupiter.api.Assertions.assertThrows;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jetty.http.HttpStatus;
import org.junit.jupiter.api.Test;

/**
 * Tests for {@link ImmichApiClient} helpers.
 *
 * @author Zachary Christiansen - Initial contribution
 * @author Zachary Christiansen - Server diagnostic channels
 * @author Zachary Christiansen - File upload action
 */
@NonNullByDefault
public class ImmichApiClientTest {

    @Test
    public void stripsTrailingSlashesFromBaseUrl() {
        assertThat(ImmichApiClient.trimTrailingSlash("http://192.168.1.10:2283/"), is("http://192.168.1.10:2283"));
        assertThat(ImmichApiClient.trimTrailingSlash("http://192.168.1.10:2283///"), is("http://192.168.1.10:2283"));
        assertThat(ImmichApiClient.trimTrailingSlash(" https://immich.example "), is("https://immich.example"));
    }

    @Test
    public void optionalForbiddenDoesNotFailTheApiKey() throws Exception {
        assertThat(ImmichApiClient.acceptStatus(HttpStatus.FORBIDDEN_403, false), is(false));
        assertThat(ImmichApiClient.acceptStatus(HttpStatus.NOT_FOUND_404, false), is(false));
        assertThat(ImmichApiClient.acceptStatus(HttpStatus.OK_200, false), is(true));
    }

    @Test
    public void requiredForbiddenIsStillAConfigurationError() {
        ImmichApiException forbidden = assertThrows(ImmichApiException.class,
                () -> ImmichApiClient.acceptStatus(HttpStatus.FORBIDDEN_403, true));
        assertThat(forbidden.isConfigurationError(), is(true));

        ImmichApiException unauthorized = assertThrows(ImmichApiException.class,
                () -> ImmichApiClient.acceptStatus(HttpStatus.UNAUTHORIZED_401, true));
        assertThat(unauthorized.isConfigurationError(), is(true));
    }

    @Test
    public void uploadAcceptsCreatedAndNamesMissingPermission() throws Exception {
        ImmichApiClient.acceptMutatingStatus(HttpStatus.OK_200, "asset.upload");
        ImmichApiClient.acceptMutatingStatus(HttpStatus.CREATED_201, "asset.upload");

        ImmichApiException forbidden = assertThrows(ImmichApiException.class,
                () -> ImmichApiClient.acceptMutatingStatus(HttpStatus.FORBIDDEN_403, "asset.upload"));
        assertThat(forbidden.isConfigurationError(), is(true));
        assertThat(forbidden.getMessage(), is("Immich API key is missing the asset.upload permission (HTTP 403)"));

        ImmichApiException albumForbidden = assertThrows(ImmichApiException.class,
                () -> ImmichApiClient.acceptMutatingStatus(HttpStatus.FORBIDDEN_403, "albumAsset.create"));
        assertThat(albumForbidden.getMessage(),
                is("Immich API key is missing the albumAsset.create permission (HTTP 403)"));

        ImmichApiException unauthorized = assertThrows(ImmichApiException.class,
                () -> ImmichApiClient.acceptMutatingStatus(HttpStatus.UNAUTHORIZED_401, "asset.upload"));
        assertThat(unauthorized.isConfigurationError(), is(true));
    }

    @Test
    public void requiredNotFoundIsSkippableAndNotAConfigurationError() {
        ImmichApiException notFound = assertThrows(ImmichApiException.class,
                () -> ImmichApiClient.acceptStatus(HttpStatus.NOT_FOUND_404, true));
        assertThat(notFound.isConfigurationError(), is(false));
        assertThat(notFound.isSkippableAsset(), is(true));
        assertThat(notFound.getHttpStatus(), is(HttpStatus.NOT_FOUND_404));

        ImmichApiException serverError = assertThrows(ImmichApiException.class,
                () -> ImmichApiClient.acceptStatus(HttpStatus.INTERNAL_SERVER_ERROR_500, true));
        assertThat(serverError.isSkippableAsset(), is(false));
    }
}
