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
package org.openhab.binding.nikohomecontrol.internal.handler;

import java.security.cert.CertificateException;
import java.text.DateFormat;
import java.util.Base64;
import java.util.Calendar;
import java.util.Date;
import java.util.NoSuchElementException;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.eclipse.jetty.client.HttpClient;
import org.eclipse.jetty.util.ssl.SslContextFactory;
import org.openhab.binding.nikohomecontrol.internal.NikoHomeControlBindingConstants;
import org.openhab.binding.nikohomecontrol.internal.SslContextProvider;
import org.openhab.binding.nikohomecontrol.internal.protocol.nhc2.NikoHomeControlCommunication2;
import org.openhab.core.i18n.TimeZoneProvider;
import org.openhab.core.io.net.http.HttpClientFactory;
import org.openhab.core.net.NetworkAddressService;
import org.openhab.core.thing.Bridge;
import org.openhab.core.thing.ThingStatusDetail;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonSyntaxException;

/**
 * {@link NikoHomeControlBridgeHandler2} is the handler for a Niko Home Control II Connected Controller and connects it
 * to the framework.
 *
 * @author Mark Herwege - Initial Contribution
 * @author Mark Herwege - Add http connection to controller
 */
@NonNullByDefault
public class NikoHomeControlBridgeHandler2 extends NikoHomeControlBridgeHandler {

    private final Logger logger = LoggerFactory.getLogger(NikoHomeControlBridgeHandler2.class);

    private final Gson gson = new GsonBuilder().create();

    private HttpClientFactory httpClientFactory;
    private @Nullable HttpClient httpClient;

    public NikoHomeControlBridgeHandler2(Bridge nikoHomeControlBridge, NetworkAddressService networkAddressService,
            TimeZoneProvider timeZoneProvider, HttpClientFactory httpClientFactory) {
        super(nikoHomeControlBridge, networkAddressService, timeZoneProvider);
        this.httpClientFactory = httpClientFactory;
    }

    @Override
    public void initialize() {
        logger.debug("initializing NHC II bridge handler");

        scheduler.submit(() -> getControllerId());

        Date expiryDate = getTokenExpiryDate();
        if (expiryDate == null) {
            if (getToken().isEmpty()) {
                // We allow a not well formed token (no expiry date) to pass through.
                // This allows the user to use this as a password on a profile, with the profile UUID defined in an
                // advanced configuration, skipping token validation.
                // This behavior would allow the same logic to be used (with profile UUID) as before token validation
                // was introduced.
                updateStatus(ThingStatusDetail.OFFLINE.CONFIGURATION_ERROR,
                        "@text/offline.configuration-error.tokenEmpty");
                return;
            }
        } else {
            Date now = new Date();
            if (expiryDate.before(now)) {
                updateStatus(ThingStatusDetail.OFFLINE.CONFIGURATION_ERROR,
                        "@text/offline.configuration-error.tokenExpired");
                return;
            }
        }

        String addr = networkAddressService.getPrimaryIpv4HostAddress();
        addr = (addr == null) ? "unknown" : addr.replace(".", "_");
        String clientId = addr + "-" + thing.getUID().toString().replace(":", "_");
        try {
            HttpClient httpClient = this.httpClient;
            if (httpClient == null) {
                SslContextFactory.Client sslContextFactory = SslContextProvider.getSslContextFactory();
                httpClient = httpClientFactory.createHttpClient(NikoHomeControlBindingConstants.BINDING_ID,
                        sslContextFactory);
                this.httpClient = httpClient;
            }
            nhcComm = new NikoHomeControlCommunication2(this, clientId, scheduler, httpClient);
            startCommunication();
        } catch (CertificateException e) {
            // this should not happen unless there is a programming error
            updateStatus(ThingStatusDetail.OFFLINE.COMMUNICATION_ERROR, "@text/offline.communication-error");
            return;
        }
    }

    @Override
    public void dispose() {
        // stop the communication first, it uses the http client
        super.dispose();
        HttpClient httpClient = this.httpClient;
        if (httpClient != null) {
            try {
                httpClient.stop();
            } catch (Exception e) {
                // Nothing to do
            }
        }
        this.httpClient = null;
    }

    @Override
    protected void updateProperties() {
        NikoHomeControlCommunication2 comm = (NikoHomeControlCommunication2) nhcComm;
        if (comm == null) {
            return;
        }
        Date expiry = getTokenExpiryDate();
        updateProperty("tokenExpiryDate", expiry != null ? DateFormat.getDateInstance().format(expiry) : null);
        String nhcVersion = comm.getSystemInfo().getNhcVersion();
        updateProperty("nhcVersion", !nhcVersion.isEmpty() ? nhcVersion : null);
        String cocoImage = comm.getSystemInfo().getCocoImage();
        updateProperty("cocoImage", !cocoImage.isEmpty() ? cocoImage : null);
        String language = comm.getSystemInfo().getLanguage();
        updateProperty("language", !language.isEmpty() ? language : null);
        String currency = comm.getSystemInfo().getCurrency();
        updateProperty("currency", !currency.isEmpty() ? currency : null);
        String units = comm.getSystemInfo().getUnits();
        updateProperty("units", !units.isEmpty() ? units : null);
        String lastConfig = comm.getSystemInfo().getLastConfig();
        updateProperty("lastConfig", !lastConfig.isEmpty() ? lastConfig : null);
        String electricityTariff = comm.getSystemInfo().getElectricityTariff();
        updateProperty("electricityTariff", !electricityTariff.isEmpty() ? electricityTariff : null);
        String gasTariff = comm.getSystemInfo().getGasTariff();
        updateProperty("gasTariff", !gasTariff.isEmpty() ? gasTariff : null);
        String waterTariff = comm.getSystemInfo().getWaterTariff();
        updateProperty("waterTariff", !waterTariff.isEmpty() ? waterTariff : null);
        String timezone = comm.getTimeInfo().getTimezone();
        updateProperty("timezone", !timezone.isEmpty() ? timezone : null);
        String isDst = comm.getTimeInfo().getIsDst();
        updateProperty("isDST", !isDst.isEmpty() ? isDst : null);
        String services = comm.getServices();
        updateProperty("services", !services.isEmpty() ? services : null);
    }

    @Override
    public String getProfile() {
        return getConfig().as(NikoHomeControlBridgeConfig2.class).profile;
    }

    @Override
    public String getToken() {
        String token = getConfig().as(NikoHomeControlBridgeConfig2.class).password;
        if (token.isEmpty()) {
            logger.debug("no JWT token set.");
        }
        return token;
    }

    /**
     * Extract the expiry date in the user provided token for the hobby API. Log warnings and errors if the token is
     * close to expiry or expired.
     *
     * @return Hobby API token expiry date, null if no valid token.
     */
    private @Nullable Date getTokenExpiryDate() {
        NhcJwtToken2 jwtToken = null;

        String token = getToken();
        String[] tokenArray = token.split("\\.");

        if (tokenArray.length == 3) {
            String tokenPayload = new String(Base64.getDecoder().decode(tokenArray[1]));

            try {
                jwtToken = gson.fromJson(tokenPayload, NhcJwtToken2.class);
            } catch (JsonSyntaxException e) {
                logger.debug("unexpected token payload {}", tokenPayload);
            } catch (NoSuchElementException ignore) {
                // Ignore if exp not present in response, this should not happen in token payload response
                logger.trace("no expiry date found in payload {}", tokenPayload);
            }
        }

        if (jwtToken != null) {
            Date expiryDate;
            try {
                String expiryEpoch = jwtToken.exp;
                long epoch = Long.parseLong(expiryEpoch) * 1000; // convert to milliseconds
                expiryDate = new Date(epoch);
            } catch (NumberFormatException e) {
                logger.debug("token expiry not valid {}", jwtToken.exp);
                return null;
            }

            Date now = new Date();
            if (expiryDate.before(now)) {
                logger.warn("hobby API token expired, was valid until {}",
                        DateFormat.getDateInstance().format(expiryDate));
            } else {
                Calendar c = Calendar.getInstance();
                c.setTime(expiryDate);
                c.add(Calendar.DATE, -14);
                if (c.getTime().before(now)) {
                    logger.info("hobby API token will expire in less than 14 days, valid until {}",
                            DateFormat.getDateInstance().format(expiryDate));
                }
            }
            return expiryDate;
        }

        return null;
    }
}
