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
package org.openhab.binding.verisure.internal.session;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import java.math.BigDecimal;
import java.util.List;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.junit.jupiter.api.Test;
import org.openhab.binding.verisure.internal.api.VerisureApiClient;
import org.openhab.binding.verisure.internal.api.VerisureApiClient.GraphQLResult;
import org.openhab.binding.verisure.internal.api.VerisureAuthManager;
import org.openhab.binding.verisure.internal.api.VerisureGraphQL;
import org.openhab.binding.verisure.internal.dto.VerisureGatewayDTO;

import com.google.gson.JsonParser;

/**
 * Unit tests for {@link VerisureSession}.
 *
 * @author Pauli Anttila - Initial contribution
 */
@NonNullByDefault
class VerisureSessionTest {

    @Test
    void assignsCommaSeparatedPinsPerInstallationAndDiscoversGatewayFromFirmwareFallback() throws Exception {
        VerisureApiClient apiClient = mock(VerisureApiClient.class);
        VerisureAuthManager authManager = mock(VerisureAuthManager.class);

        String installationsData = """
                {
                  "account": {
                    "installations": [
                      {"giid": "1001", "alias": "Home"},
                      {"giid": "2002", "alias": "Cabin"}
                    ]
                  }
                }
                """;
        when(apiClient.executeGraphQLSingle(any()))
                .thenReturn(new GraphQLResult(VerisureGraphQL.OP_FETCH_ALL_INSTALLATIONS,
                        JsonParser.parseString(installationsData).getAsJsonObject(), null, null));

        String firmwareData = """
                {
                  "installation": {
                    "firmware": {
                      "status": {
                        "latestFirmware": "2.5.0",
                        "gateways": [{
                          "deviceLabel": "GW 1234",
                          "reportedRunningFirmware": "2.4.0"
                        }]
                      }
                    }
                  }
                }
                """;
        when(apiClient.executeGraphQL(anyList())).thenReturn(List.of(
                new GraphQLResult(VerisureGraphQL.OP_FIRMWARE, JsonParser.parseString(firmwareData).getAsJsonObject(),
                        null, null),
                new GraphQLResult(VerisureGraphQL.OP_COMMUNICATION_STATE, null, "GRAPHQL_VALIDATION_FAILED",
                        "Field unavailable")));
        when(apiClient.executeMyPagesGraphQL(any())).thenReturn(new GraphQLResult("optional", null, "ERR", "ignored"));

        VerisureSession session = new VerisureSession(apiClient, authManager);
        session.configure("user@example.com", "secret", "111111, 2222", 0);
        session.initialize();

        assertEquals("111111", session.getPinCode(new BigDecimal("1001")));
        assertEquals("2222", session.getPinCode(new BigDecimal("2002")));

        session.refresh();

        VerisureGatewayDTO gateway = session.getVerisureThing("GW1234", VerisureGatewayDTO.class);
        assertNotNull(gateway);
        assertEquals("GW 1234", gateway.getRawDeviceLabel());
        assertEquals("2.4.0", gateway.getFirmwareVersion());
        assertEquals("2.5.0", gateway.getLatestFirmwareVersion());
    }
}
