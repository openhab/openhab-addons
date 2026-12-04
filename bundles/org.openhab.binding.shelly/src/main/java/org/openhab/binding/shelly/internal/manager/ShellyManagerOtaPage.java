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

import static org.openhab.binding.shelly.internal.ShellyBindingConstants.SHELLY_API_TIMEOUT_MS;
import static org.openhab.binding.shelly.internal.manager.ShellyManagerConstants.*;
import static org.openhab.binding.shelly.internal.util.ShellyUtils.*;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.eclipse.jetty.client.ContentResponse;
import org.eclipse.jetty.client.HttpClient;
import org.eclipse.jetty.client.Request;
import org.eclipse.jetty.http.HttpFields;
import org.eclipse.jetty.http.HttpMethod;
import org.eclipse.jetty.http.HttpStatus;
import org.openhab.binding.shelly.internal.ShellyBindingConstants;
import org.openhab.binding.shelly.internal.ShellyHandlerFactory;
import org.openhab.binding.shelly.internal.api.ShellyApiException;
import org.openhab.binding.shelly.internal.api.ShellyApiInterface;
import org.openhab.binding.shelly.internal.api.ShellyDeviceProfile;
import org.openhab.binding.shelly.internal.api1.Shelly1ApiJsonDTO.ShellySettingsUpdate;
import org.openhab.binding.shelly.internal.handler.ShellyManagerInterface;
import org.openhab.binding.shelly.internal.provider.ShellyTranslationProvider;
import org.openhab.core.thing.ThingStatusDetail;
import org.osgi.service.cm.ConfigurationAdmin;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * {@link ShellyManagerOtaPage} implements the Shelly Manager's download proxy for images (load them from bundle)
 *
 * @author Markus Michels - Initial contribution
 * @author Leo Siepel - Scope device firmware downloads to authorized updates
 * @author Leo Siepel - Restrict firmware proxy sources
 */
@NonNullByDefault
public class ShellyManagerOtaPage extends ShellyManagerPage {
    protected final Logger logger = LoggerFactory.getLogger(ShellyManagerOtaPage.class);
    private static final String TICKET_PARAMETER = "ticket";
    private final ShellyManagerCache<String, String> firmwareDownloads = new ShellyManagerCache<>();

    public ShellyManagerOtaPage(ConfigurationAdmin configurationAdmin, ShellyTranslationProvider translationProvider,
            HttpClient httpClient, String localIp, int localPort, ShellyHandlerFactory handlerFactory,
            ShellyManagerCache<String, FwRepoEntry> firmwareRepo, ShellyManagerCache<String, FwArchList> firmwareArch) {
        super(configurationAdmin, translationProvider, httpClient, localIp, localPort, handlerFactory, firmwareRepo,
                firmwareArch);
    }

    void dispose() {
        firmwareDownloads.dispose();
    }

    @Override
    public ShellyMgrResponse generateContent(String path, Map<String, String[]> parameters) throws ShellyApiException {
        if (path.contains(SHELLY_MGR_OTA_URI)) {
            return loadFirmware(path, parameters);
        } else {
            return generatePage(path, parameters);
        }
    }

    public ShellyMgrResponse generatePage(String path, Map<String, String[]> parameters) throws ShellyApiException {
        String uid = getUrlParm(parameters, URLPARM_UID);
        String version = getUrlParm(parameters, URLPARM_VERSION);
        String update = getUrlParm(parameters, URLPARM_UPDATE);
        String connection = switch (getUrlParm(parameters, URLPARM_CONNECTION)) {
            case CONNECTION_TYPE_LOCAL -> CONNECTION_TYPE_LOCAL;
            case CONNECTION_TYPE_INTERNET -> CONNECTION_TYPE_INTERNET;
            case CONNECTION_TYPE_CUSTOM -> CONNECTION_TYPE_CUSTOM;
            default -> "";
        };
        String url = getUrlParm(parameters, URLPARM_URL);
        if (uid.isEmpty() || (version.isEmpty() && connection.isEmpty()) || !getThingHandlers().containsKey(uid)) {
            return new ShellyMgrResponse("Invalid firmware update parameters.", HttpStatus.BAD_REQUEST_400);
        }

        Map<String, String> properties = new HashMap<>();
        String html = loadHTML(HEADER_HTML, properties);
        ShellyManagerInterface th = getThingHandlers().get(uid);
        if (th != null) {
            properties = fillProperties(new HashMap<>(), uid, th);
            ShellyDeviceProfile profile = th.getProfile();
            String deviceType = getDeviceType(properties);

            String mode = getString(profile.device.mode);
            String uri;
            switch (connection) {
                case CONNECTION_TYPE_INTERNET:
                    uri = getFirmwareUrl(deviceType, mode, version, false);
                    url = uri.contains("update=") || uri.contains("beta=") ? uri : URLPARM_URL + "=" + uri;
                    break;
                case CONNECTION_TYPE_LOCAL:
                    uri = getFirmwareUrl(deviceType, mode, version, true);
                    if ("yes".equalsIgnoreCase(update)) {
                        String ticket = issueDownloadTicket(uri);
                        if (ticket == null) {
                            return new ShellyMgrResponse(getHtmlMessage("fwupdate.notfound", deviceType, version, ""),
                                    HttpStatus.BAD_REQUEST_400);
                        }
                        url = URLPARM_URL + "=http://" + localIp + ":" + localPort + SHELLY_MGR_OTA_URI
                                + urlEncode("?" + TICKET_PARAMETER + "=" + ticket);
                    }
                    break;
                case CONNECTION_TYPE_CUSTOM:
                    uri = url;
                    url = URLPARM_URL + "=" + uri;
                    break;
                default:
                    if ("yes".equalsIgnoreCase(update)) {
                        return new ShellyMgrResponse("Select a firmware connection type.", HttpStatus.BAD_REQUEST_400);
                    }
                    uri = getFirmwareUrl(deviceType, mode, version, false);
                    break;
            }
            String updateUrl = url;

            properties.put(ATTRIBUTE_VERSION, version);
            properties.put(ATTRIBUTE_FW_URL, uri);
            properties.put(URLPARM_CONNECTION, connection);

            if ("yes".equalsIgnoreCase(update)) {
                // do the update
                th.setThingOfflineAndDisconnect(ThingStatusDetail.FIRMWARE_UPDATING, "offline.status-error-fwupgrade");
                html += loadHTML(FWUPDATE2_HTML, properties);

                new Thread(() -> { // schedule asynchronous reboot
                    try {
                        ShellyApiInterface api = th.getApi();
                        ShellySettingsUpdate result = api.firmwareUpdate(updateUrl);
                        String status = getString(result.status);
                        logger.info("{}: {}", th.getThingName(), getMessage("fwupdate.initiated", status));

                        // Shelly Motion needs almost 2min for upgrade
                        scheduleUpdate(th, uid + "_upgrade", profile.isMotion ? 110 : 30);
                    } catch (ShellyApiException e) {
                        // maybe the device restarts before returning the http response
                        logger.warn("{}: {}", th.getThingName(),
                                getMessage("fwupdate.failed", e.getClass().getSimpleName()));
                    }
                }, "OH-binding-" + ShellyBindingConstants.BINDING_ID + "-" + uid + "-scheduleUpdate").start();
            } else {
                html += loadHTML(FWUPDATE1_HTML, properties,
                        Map.of(ATTRIBUTE_MESSAGE, getMessageP("fwupdate.confirm", MCINFO)));
            }
        }

        html += loadHTML(FOOTER_HTML, properties);
        return new ShellyMgrResponse(html, HttpStatus.OK_200);
    }

    @Nullable
    String issueDownloadTicket(String url) {
        if (!isApprovedFirmwareDownload(url)) {
            return null;
        }
        String ticket = ShellyManagerAuth.randomToken();
        firmwareDownloads.put(ticket, url);
        return ticket;
    }

    protected ShellyMgrResponse loadFirmware(String path, Map<String, String[]> parameters) throws ShellyApiException {
        String url = firmwareDownloads.get(getUrlParm(parameters, TICKET_PARAMETER));
        if (url == null) {
            return new ShellyMgrResponse("Firmware download link is invalid or expired.", HttpStatus.FORBIDDEN_403);
        }
        String failure = getMessage("fwupdate.failed", "download");
        try {
            Request request = httpClient.newRequest(url).followRedirects(false).method(HttpMethod.GET)
                    .timeout(SHELLY_API_TIMEOUT_MS, TimeUnit.MILLISECONDS);
            ContentResponse contentResponse = request.send();
            if (contentResponse.getStatus() != HttpStatus.OK_200) {
                logger.debug("ShellyManager: Firmware download returned {}", contentResponse.getStatus());
                return new ShellyMgrResponse(failure, HttpStatus.BAD_GATEWAY_502);
            }
            HttpFields fields = contentResponse.getHeaders();
            Map<String, String> headers = new TreeMap<>();
            String etag = getString(fields.get("ETag"));
            String ranges = getString(fields.get("accept-ranges"));
            String modified = getString(fields.get("Last-Modified"));
            headers.put("ETag", etag);
            headers.put("accept-ranges", ranges);
            headers.put("Last-Modified", modified);
            byte[] data = contentResponse.getContent();
            logger.info("ShellyManager: {}", getMessage("fwupdate.success", data.length, etag, modified));
            return new ShellyMgrResponse(data, HttpStatus.OK_200, contentResponse.getMediaType(), headers);
        } catch (ExecutionException | TimeoutException | InterruptedException | RuntimeException e) {
            logger.info("ShellyManager: {}", failure, e);
            return new ShellyMgrResponse(failure, HttpStatus.BAD_REQUEST_400);

        }
    }

    protected String getFirmwareUrl(String deviceType, String mode, String version, boolean local)
            throws ShellyApiException {
        switch (version) {
            case FWPROD:
            case FWBETA:
                boolean prod = version.equals(FWPROD);
                if (!local) {
                    // run regular device update
                    return prod ? "update=true" : "beta=true";
                } else {
                    // convert prod/beta to full url
                    FwRepoEntry fw = getFirmwareRepoEntry(deviceType, mode);
                    String url = getString(prod ? fw.url : fw.betaUrl);
                    logger.debug("ShellyManager: Map {} release to url {}, version {}", url, prod ? fw.url : fw.betaUrl,
                            prod ? fw.version : fw.betaVer);
                    return url;
                }
            default: // Update from firmware archive
                FwArchList list = getFirmwareArchiveList(deviceType);
                ArrayList<FwArchEntry> versions = list.versions;
                if (versions != null) {
                    for (FwArchEntry e : versions) {
                        String catalogVersion = getString(e.version);
                        if (catalogVersion.equalsIgnoreCase(version)) {
                            return FWREPO_ARCFILE_URL + catalogVersion + "/" + getString(e.file);
                        }
                    }
                }
        }
        return "";
    }
}
