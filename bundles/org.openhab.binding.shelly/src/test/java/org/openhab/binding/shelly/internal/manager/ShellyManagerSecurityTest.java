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
package org.openhab.binding.shelly.internal.manager;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.openhab.binding.shelly.internal.ShellyDevices.SHELLYDT_RGBW2;
import static org.openhab.binding.shelly.internal.ShellyDevices.THING_TYPE_SHELLYUNKNOWN;
import static org.openhab.binding.shelly.internal.manager.ShellyManagerConstants.*;

import java.util.Arrays;
import java.util.HashMap;
import java.util.Map;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jetty.client.ContentResponse;
import org.eclipse.jetty.client.HttpClient;
import org.eclipse.jetty.client.Request;
import org.eclipse.jetty.http.HttpFields;
import org.eclipse.jetty.http.HttpStatus;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.openhab.binding.shelly.internal.ShellyHandlerFactory;
import org.openhab.binding.shelly.internal.api.ShellyApiInterface;
import org.openhab.binding.shelly.internal.api.ShellyDeviceProfile;
import org.openhab.binding.shelly.internal.api1.Shelly1ApiJsonDTO.ShellySettingsLogin;
import org.openhab.binding.shelly.internal.config.ShellyApiConfiguration;
import org.openhab.binding.shelly.internal.handler.ShellyManagerInterface;
import org.openhab.binding.shelly.internal.manager.ShellyManagerPage.FwArchList;
import org.openhab.binding.shelly.internal.manager.ShellyManagerPage.FwRepoEntry;
import org.openhab.binding.shelly.internal.manager.ShellyManagerPage.ShellyMgrResponse;
import org.openhab.binding.shelly.internal.provider.ShellyTranslationProvider;
import org.osgi.service.cm.ConfigurationAdmin;

/**
 * Tests credential redaction and authorized firmware downloads.
 *
 * @author Leo Siepel - Initial contribution
 */
@NonNullByDefault
class ShellyManagerSecurityTest {
    private static final String DEVICE_ID = "test-thing";
    private static final String DEVICE_USER = "test-device-username";
    private static final String DEVICE_PASSWORD = "test-device-password";
    private static final String FIRMWARE_URL = "https://repo.shelly.cloud/firmware/SHRGBW2.zip";

    private final HttpClient client = mock(HttpClient.class);
    private final ConfigurationAdmin configuration = mock(ConfigurationAdmin.class);
    private final ShellyTranslationProvider translations = mock(ShellyTranslationProvider.class);
    private final ShellyHandlerFactory factory = mock(ShellyHandlerFactory.class);
    private final ShellyManagerCache<String, FwRepoEntry> catalog = new ShellyManagerCache<>();
    private final ShellyManagerCache<String, FwArchList> archive = new ShellyManagerCache<>();
    private final ShellyManagerOtaPage ota = new ShellyManagerOtaPage(configuration, translations, client, "192.0.2.10",
            8080, factory, catalog, archive);

    @AfterEach
    void closeCaches() {
        ota.dispose();
        catalog.dispose();
        archive.dispose();
    }

    @Test
    void protectPreviewAndResultOmitDeviceCredentials() throws Exception {
        ShellyManagerInterface handler = mock(ShellyManagerInterface.class);
        ShellyApiConfiguration apiConfiguration = mock(ShellyApiConfiguration.class);
        ShellyApiInterface api = mock(ShellyApiInterface.class);
        ShellySettingsLogin login = new ShellySettingsLogin();
        login.enabled = true;
        login.username = DEVICE_USER;
        when(handler.getApiConfig()).thenReturn(apiConfiguration);
        when(handler.getApi()).thenReturn(api);
        when(handler.getProfile()).thenReturn(new ShellyDeviceProfile(THING_TYPE_SHELLYUNKNOWN));
        when(apiConfiguration.getUserId()).thenReturn(DEVICE_USER);
        when(apiConfiguration.getPassword()).thenReturn(DEVICE_PASSWORD);
        when(api.getLoginSettings()).thenReturn(login);
        ShellyManagerActionPage page = spy(new ShellyManagerActionPage(configuration, translations, client,
                "192.0.2.10", 8080, factory, catalog, archive));
        doReturn(handler).when(page).getThingHandler(DEVICE_ID);
        doAnswer(call -> call.getArgument(0)).when(page).fillProperties(anyMap(), eq(DEVICE_ID), eq(handler));
        doAnswer(call -> Arrays.toString(call.getArguments())).when(page).getMessage(anyString(), any(Object[].class));

        for (String update : new String[] { "no", "yes" }) {
            ShellyMgrResponse response = page.generateContent(SHELLY_MGR_ACTION_URI,
                    Map.of(URLPARM_UID, new String[] { DEVICE_ID }, URLPARM_ACTION, new String[] { ACTION_PROTECT },
                            URLPARM_UPDATE, new String[] { update }));
            assertEquals(HttpStatus.OK_200, response.code);
            String body = assertInstanceOf(String.class, response.data);
            assertFalse(body.contains(DEVICE_USER));
            assertFalse(body.contains(DEVICE_PASSWORD));
        }
        verify(api).setLoginCredentials(DEVICE_USER, DEVICE_PASSWORD);
    }

    @Test
    void rendersDeviceNamesAsTextAndInQuotedAttributes() throws Exception {
        ShellyManagerOverviewPage overview = new ShellyManagerOverviewPage(configuration, translations, client,
                "192.0.2.10", 8080, factory, catalog, archive);
        String name = "Office <east> & \"north\"";
        String escaped = "Office &lt;east&gt; &amp; &quot;north&quot;";
        Map<String, String> properties = new HashMap<>(Map.of(ATTRIBUTE_DISPLAY_NAME, name, "deviceName", name));

        String html = overview.loadHTML(OVERVIEW_DEVICE, properties);

        assertFalse(html.contains(name));
        assertTrue(html.contains(">" + escaped + "</span>"));
        assertTrue(html.contains("title=\"" + escaped + "\""));
    }

    @Test
    void debugLogDisplaysEscapedTextAndLineBreaks() throws Exception {
        ShellyManagerInterface handler = mock(ShellyManagerInterface.class);
        ShellyApiConfiguration apiConfiguration = mock(ShellyApiConfiguration.class);
        ShellyApiInterface api = mock(ShellyApiInterface.class);
        when(handler.getApiConfig()).thenReturn(apiConfiguration);
        when(handler.getApi()).thenReturn(api);
        when(handler.getProfile()).thenReturn(new ShellyDeviceProfile(THING_TYPE_SHELLYUNKNOWN));
        when(api.getDebugLog("log")).thenReturn("Status <ready> & waiting\r\nCost $5 \\ recorded");
        ShellyManagerActionPage page = spy(new ShellyManagerActionPage(configuration, translations, client,
                "192.0.2.10", 8080, factory, catalog, archive));
        doReturn(handler).when(page).getThingHandler(DEVICE_ID);
        doAnswer(call -> call.getArgument(0)).when(page).fillProperties(anyMap(), eq(DEVICE_ID), eq(handler));

        ShellyMgrResponse response = page.generateContent(SHELLY_MGR_ACTION_URI,
                Map.of(URLPARM_UID, new String[] { DEVICE_ID }, URLPARM_ACTION, new String[] { ACTION_GETDEB }));

        assertEquals(HttpStatus.OK_200, response.code);
        String html = assertInstanceOf(String.class, response.data);
        assertFalse(html.contains("Status <ready>"));
        assertTrue(html.contains("Status &lt;ready&gt; &amp; waiting<br>Cost $5 \\ recorded"));
    }

    @Test
    void officialLegacyCatalogLinksUseTheHttpsRepository() throws Exception {
        ShellyManagerOtaPage page = spy(ota);
        doReturn("""
                {"SHRGBW2":{
                  "url":"http://firmware.shelly.cloud/gen1/SHRGBW2.zip",
                  "beta_url":"http://firmware.shelly.cloud/gen1/rc/SHRGBW2.zip"
                },"SHMOS-01":{
                  "url":"http://shelly-136-eu.shelly.cloud/firmware/SHMOS-01_build.gbl"
                }}
                """).when(page).httpGet(FWREPO_PROD_URL);

        assertEquals(FIRMWARE_URL, page.getFirmwareUrl(SHELLYDT_RGBW2, "", FWPROD, true));
        assertEquals("https://repo.shelly.cloud/firmware/rc/SHRGBW2.zip",
                page.getFirmwareUrl(SHELLYDT_RGBW2, "", FWBETA, true));
        assertEquals("https://repo.shelly.cloud/firmware/SHMOS-01_build.gbl",
                page.getFirmwareUrl("SHMOS-01", "", FWPROD, true));
    }

    @Test
    void archiveCatalogUsesHttps() throws Exception {
        ShellyManagerOtaPage page = spy(ota);
        String catalogUrl = "https://archive.shelly-tools.de/archive.php?type=SHRGBW2";
        doReturn("[]").when(page).httpGet(catalogUrl);

        assertEquals("", page.getFirmwareUrl(SHELLYDT_RGBW2, "", "1.0", true));
        verify(page).httpGet(catalogUrl);
    }

    @ParameterizedTest
    @ValueSource(strings = { "http://repo.shelly.cloud/firmware/SHRGBW2.zip", "https://example.invalid/firmware.zip",
            "https://repo.shelly.cloud:8443/firmware/SHRGBW2.zip", "not-a-url" })
    void refusesToIssueTicketsForUnapprovedDestinations(String url) {
        assertNull(ota.issueDownloadTicket(url));
        verifyNoInteractions(client);
    }

    @Test
    void firmwareProxyRequiresAnIssuedTicket() throws Exception {
        ShellyMgrResponse response = ota.generateContent(SHELLY_MGR_OTA_URI, Map.of(URLPARM_URL,
                new String[] { "https://example.invalid/firmware.zip" }, "ticket", new String[] { "unknown-ticket" }));

        assertEquals(HttpStatus.FORBIDDEN_403, response.code);
        verifyNoInteractions(client);
    }

    @Test
    void firmwareTicketUsesOnlyItsStoredDownloadTarget() throws Exception {
        Request request = mock(Request.class, RETURNS_SELF);
        ContentResponse firmware = mock(ContentResponse.class);
        byte[] contents = { 1, 2, 3 };
        when(client.newRequest(FIRMWARE_URL)).thenReturn(request);
        when(request.send()).thenReturn(firmware);
        when(firmware.getStatus()).thenReturn(HttpStatus.OK_200);
        when(firmware.getHeaders()).thenReturn(HttpFields.EMPTY);
        when(firmware.getContent()).thenReturn(contents);
        when(firmware.getMediaType()).thenReturn("application/zip");
        String ticket = ota.issueDownloadTicket(FIRMWARE_URL);
        assertNotNull(ticket);

        ShellyMgrResponse response = ota.generateContent(SHELLY_MGR_OTA_URI, Map.of("ticket", new String[] { ticket },
                URLPARM_URL, new String[] { "https://example.invalid/firmware.zip" }));

        assertEquals(HttpStatus.OK_200, response.code);
        assertArrayEquals(contents, assertInstanceOf(byte[].class, response.data));
        verify(request).followRedirects(false);
        verify(client).newRequest(FIRMWARE_URL);
        verifyNoMoreInteractions(client);
    }
}
