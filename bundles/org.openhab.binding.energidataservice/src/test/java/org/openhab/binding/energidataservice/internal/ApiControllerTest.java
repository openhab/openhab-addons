/*
 * Copyright (c) 2010-2027 Contributors to the openHAB project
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
package org.openhab.binding.energidataservice.internal;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.containsInAnyOrder;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

import java.time.ZoneOffset;
import java.util.HashMap;
import java.util.Set;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jetty.client.ContentResponse;
import org.eclipse.jetty.client.HttpClient;
import org.eclipse.jetty.client.Request;
import org.eclipse.jetty.http.HttpFields;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.openhab.binding.energidataservice.internal.api.ChargeType;
import org.openhab.binding.energidataservice.internal.api.ChargeTypeCode;
import org.openhab.binding.energidataservice.internal.api.DatahubTariffFilter;
import org.openhab.binding.energidataservice.internal.api.GlobalLocationNumber;
import org.osgi.framework.Bundle;
import org.osgi.framework.FrameworkUtil;
import org.osgi.framework.Version;

import com.google.gson.JsonParser;
import com.google.gson.JsonPrimitive;

/**
 * Tests for {@link ApiController}.
 *
 * @author Jacob Laursen - Initial contribution
 */
@NonNullByDefault
public class ApiControllerTest {

    @ParameterizedTest
    @ValueSource(strings = { "Nettarif C Flex - time", "Tariff \"special\"", "Path\\tariff",
            "Line one\nLine two\tvalue", "Tariff æøå & <value>" })
    void datahubPriceListFilterSerializesAllParameters(String note) throws Exception {
        HttpClient httpClient = mock(HttpClient.class);
        Request request = mock(Request.class, RETURNS_SELF);
        ContentResponse response = mock(ContentResponse.class);
        Bundle bundle = mock(Bundle.class);
        when(httpClient.newRequest(anyString())).thenReturn(request);
        when(request.send()).thenReturn(response);
        when(response.getStatus()).thenReturn(200);
        when(response.getHeaders()).thenReturn(HttpFields.EMPTY);
        when(response.getContentAsString()).thenReturn("{\"records\":[]}");
        when(bundle.getVersion()).thenReturn(Version.emptyVersion);

        try (var framework = mockStatic(FrameworkUtil.class)) {
            framework.when(() -> FrameworkUtil.getBundle(ApiController.class)).thenReturn(bundle);
            ApiController controller = new ApiController(httpClient, () -> ZoneOffset.UTC);
            controller.getDatahubPriceLists(new GlobalLocationNumber("5790001095444"), ChargeType.Tariff,
                    new DatahubTariffFilter(Set.of(ChargeTypeCode.of("SEF-NT-05"), ChargeTypeCode.of("SEF-NT-05R")),
                            Set.of(note)),
                    new HashMap<>());
        }

        ArgumentCaptor<String> filter = ArgumentCaptor.forClass(String.class);
        verify(request).param(eq("filter"), filter.capture());
        var json = JsonParser.parseString(filter.getValue()).getAsJsonObject();
        assertThat(json.keySet(), containsInAnyOrder("Note", "GLN_Number", "ChargeType", "ChargeTypeCode"));
        assertThat(json.getAsJsonArray("Note"), contains(new JsonPrimitive(note)));
        assertThat(json.getAsJsonArray("GLN_Number"), contains(new JsonPrimitive("5790001095444")));
        assertThat(json.getAsJsonArray("ChargeType"), contains(new JsonPrimitive("D03")));
        assertThat(json.getAsJsonArray("ChargeTypeCode"),
                containsInAnyOrder(new JsonPrimitive("SEF-NT-05"), new JsonPrimitive("SEF-NT-05R")));
    }
}
