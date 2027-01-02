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
package org.openhab.binding.huesync.internal.connection;

import java.io.IOException;
import java.math.BigDecimal;
import java.net.URISyntaxException;
import java.security.cert.CertificateException;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.function.Function;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.eclipse.jetty.client.HttpClient;
import org.eclipse.jetty.http.HttpMethod;
import org.openhab.binding.huesync.internal.HueSyncConstants;
import org.openhab.binding.huesync.internal.HueSyncConstants.ENDPOINTS;
import org.openhab.binding.huesync.internal.api.dto.device.HueSyncDevice;
import org.openhab.binding.huesync.internal.api.dto.device.HueSyncDeviceDetailed;
import org.openhab.binding.huesync.internal.api.dto.device.HueSyncDeviceDetailedWifiInfo;
import org.openhab.binding.huesync.internal.api.dto.execution.HueSyncExecution;
import org.openhab.binding.huesync.internal.api.dto.hdmi.HueSyncHdmi;
import org.openhab.binding.huesync.internal.api.dto.registration.HueSyncRegistration;
import org.openhab.binding.huesync.internal.api.dto.registration.HueSyncRegistrationRequest;
import org.openhab.binding.huesync.internal.config.HueSyncConfiguration;
import org.openhab.binding.huesync.internal.exceptions.HueSyncConnectionException;
import org.openhab.binding.huesync.internal.types.HueSyncExceptionHandler;
import org.openhab.core.library.types.OnOffType;
import org.openhab.core.library.types.PercentType;
import org.openhab.core.library.types.QuantityType;
import org.openhab.core.library.types.StringType;
import org.openhab.core.library.unit.Units;
import org.openhab.core.thing.Channel;
import org.openhab.core.types.Command;
import org.openhab.core.types.RefreshType;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import tools.jackson.core.JacksonException;
import tools.jackson.databind.node.ObjectNode;

/**
 * Handles the connection to a Hue HDMI Sync Box using the official API.
 * 
 * @author Patrik Gfeller - Initial Contribution
 * @author Patrik Gfeller - Issue #18376, Exception message is not resolved using language resource strings
 * @author Rouven Weiler - Added device information, command, intensity, and background lighting channel support
 */
@NonNullByDefault
public class HueSyncDeviceConnection {
    private final Logger logger = LoggerFactory.getLogger(HueSyncDeviceConnection.class);

    private final HueSyncConnection connection;
    private final HueSyncExceptionHandler exceptionHandler;

    private final Map<String, Function<Command, Boolean>> deviceCommandExecutors = new HashMap<>();

    public HueSyncDeviceConnection(HttpClient httpClient, HueSyncConfiguration configuration,
            HueSyncExceptionHandler exceptionHandler) throws CertificateException, IOException, URISyntaxException {
        this.exceptionHandler = exceptionHandler;
        try {
            this.connection = new HueSyncConnection(httpClient, configuration);

            registerCommandHandlers();
        } catch (IOException | URISyntaxException | CertificateException e) {
            exceptionHandler.handle(e);
            throw e;
        }
    }

    // #region private

    private void registerCommandHandlers() {
        this.deviceCommandExecutors.put(HueSyncConstants.CHANNELS.COMMANDS.MODE,
                defaultHandler(HueSyncConstants.ENDPOINTS.DATA.MODE));
        this.deviceCommandExecutors.put(HueSyncConstants.CHANNELS.COMMANDS.HDMISOURCE,
                defaultHandler(HueSyncConstants.ENDPOINTS.DATA.HDMISOURCE));
        this.deviceCommandExecutors.put(HueSyncConstants.CHANNELS.COMMANDS.BRIGHTNESS,
                defaultHandler(HueSyncConstants.ENDPOINTS.DATA.BRIGHTNESS));
        this.deviceCommandExecutors.put(HueSyncConstants.CHANNELS.COMMANDS.SYNCACTIVE,
                defaultHandler(HueSyncConstants.ENDPOINTS.DATA.SYNCACTIVE));
        this.deviceCommandExecutors.put(HueSyncConstants.CHANNELS.COMMANDS.HDMIACTIVE,
                defaultHandler(HueSyncConstants.ENDPOINTS.DATA.HDMIACTIVE));
        this.deviceCommandExecutors.put(HueSyncConstants.CHANNELS.COMMANDS.POWER, command -> {
            if (command instanceof OnOffType) {
                return execute(HueSyncConstants.ENDPOINTS.DATA.MODE,
                        new StringType(command == OnOffType.ON ? "passthrough" : "powersave"));
            }
            return false;
        });
        this.deviceCommandExecutors.put(HueSyncConstants.CHANNELS.COMMANDS.INTENSITY,
                defaultHandler(HueSyncConstants.ENDPOINTS.DATA.INTENSITY));
        this.deviceCommandExecutors.put(HueSyncConstants.CHANNELS.COMMANDS.BRIGHTNESS_DIMMER, command -> {
            if (command instanceof PercentType percent) {
                return execute(HueSyncConstants.ENDPOINTS.DATA.BRIGHTNESS,
                        new QuantityType<>(percent.intValue() * 2, Units.ONE));
            } else if (command instanceof OnOffType) {
                return execute(HueSyncConstants.ENDPOINTS.DATA.SYNCACTIVE, command);
            }
            this.logger.debug("Unsupported brightness dimmer command {}: use a percentage or ON/OFF", command);
            return false;
        });
        this.deviceCommandExecutors.put(HueSyncConstants.CHANNELS.COMMANDS.GAME.INTENSITY, defaultHandler(
                HueSyncConstants.ENDPOINTS.DATA.GAME.ROOT, HueSyncConstants.ENDPOINTS.DATA.GAME.INTENSITY));
        this.deviceCommandExecutors.put(HueSyncConstants.CHANNELS.COMMANDS.GAME.BACKGROUNDLIGHTING, defaultHandler(
                HueSyncConstants.ENDPOINTS.DATA.GAME.ROOT, HueSyncConstants.ENDPOINTS.DATA.GAME.BACKGROUNDLIGHTING));
        this.deviceCommandExecutors.put(HueSyncConstants.CHANNELS.COMMANDS.MUSIC.INTENSITY, defaultHandler(
                HueSyncConstants.ENDPOINTS.DATA.MUSIC.ROOT, HueSyncConstants.ENDPOINTS.DATA.MUSIC.INTENSITY));
        this.deviceCommandExecutors.put(HueSyncConstants.CHANNELS.COMMANDS.MUSIC.PALETTE, defaultHandler(
                HueSyncConstants.ENDPOINTS.DATA.MUSIC.ROOT, HueSyncConstants.ENDPOINTS.DATA.MUSIC.PALETTE));
        this.deviceCommandExecutors.put(HueSyncConstants.CHANNELS.COMMANDS.VIDEO.INTENSITY, defaultHandler(
                HueSyncConstants.ENDPOINTS.DATA.VIDEO.ROOT, HueSyncConstants.ENDPOINTS.DATA.VIDEO.INTENSITY));
        this.deviceCommandExecutors.put(HueSyncConstants.CHANNELS.COMMANDS.VIDEO.BACKGROUNDLIGHTING, defaultHandler(
                HueSyncConstants.ENDPOINTS.DATA.VIDEO.ROOT, HueSyncConstants.ENDPOINTS.DATA.VIDEO.BACKGROUNDLIGHTING));
    }

    private Function<Command, Boolean> defaultHandler(String endpoint) {
        return command -> execute(endpoint, command);
    }

    private Function<Command, Boolean> defaultHandler(String group, String endpoint) {
        return command -> execute(group, endpoint, command);
    }

    private boolean execute(String key, Command command) {
        return execute(ENDPOINTS.EXECUTION, new String[] { key }, command);
    }

    private boolean execute(String group, String key, Command command) {
        return execute(ENDPOINTS.EXECUTION, new String[] { group, key }, command);
    }

    private boolean execute(String resource, String[] path, Command command) {
        this.logger.debug("Command executor: {} - {}", String.join("/", path), command);

        if (!this.connection.isRegistered()) {
            this.logger.warn("Device is not registered - ignoring command: {}", command);
            return false;
        }

        String key = path[path.length - 1];
        if (ENDPOINTS.DATA.BRIGHTNESS.equals(key) && command instanceof QuantityType quantityCommand
                && (quantityCommand.toBigDecimal().signum() < 0
                        || quantityCommand.toBigDecimal().compareTo(BigDecimal.valueOf(200)) > 0)) {
            this.logger.debug("Brightness has to be between 0 and 200 - ignoring command: {}", command);
            return false;
        }

        ObjectNode payload = HueSyncConnection.OBJECT_MAPPER.createObjectNode();
        ObjectNode target = payload;
        for (int index = 0; index < path.length - 1; index++) {
            target = target.putObject(path[index]);
        }

        if (command instanceof QuantityType quantityCommand) {
            target.put(key, quantityCommand.intValue());
        } else if (command instanceof OnOffType) {
            target.put(key, command == OnOffType.ON);
        } else if (command instanceof StringType stringCommand) {
            if (!isSupportedEnumValue(key, stringCommand.toString())) {
                this.logger.warn("Unsupported enum value [{}] for channel key [{}]", stringCommand.toString(), key);
                return false;
            }
            target.put(key, stringCommand.toString());
        } else {
            this.logger.warn("Type [{}] not supported by this connection", command.getClass().getCanonicalName());
            return false;
        }

        try {
            String json = HueSyncConnection.OBJECT_MAPPER.writeValueAsString(payload);
            this.connection.executeRequest(HttpMethod.PUT, resource, json, null);
            return true;
        } catch (JacksonException exception) {
            this.logger.warn("Unable to serialize Hue Sync command for {}", key, exception);
            return false;
        } catch (HueSyncConnectionException exception) {
            exceptionHandler.handle(exception);
            return false;
        }
    }

    // #endregion

    private boolean isSupportedEnumValue(String key, String value) {
        return switch (key) {
            case "mode" ->
                org.openhab.binding.huesync.internal.api.dto.execution.HueSyncExecution.KNOWN_MODES.contains(value);
            case "hdmiSource" ->
                org.openhab.binding.huesync.internal.api.dto.execution.HueSyncExecution.KNOWN_HDMI_SOURCES
                        .contains(value);
            case "intensity" ->
                org.openhab.binding.huesync.internal.api.dto.execution.HueSyncExecutionGame.KNOWN_INTENSITIES
                        .contains(value);
            case "palette" ->
                org.openhab.binding.huesync.internal.api.dto.execution.HueSyncExecutionMusic.KNOWN_PALETTES
                        .contains(value);
            default -> true;
        };
    }

    public boolean executeCommand(Channel channel, Command command) {
        String uid = channel.getUID().getAsString();
        String commandId = channel.getUID().getId();

        this.logger.debug("Channel UID: {} - Command: {}", uid, command.toFullString());

        if (RefreshType.REFRESH.equals(command)) {
            return false;
        }

        if (this.deviceCommandExecutors.containsKey(commandId)) {
            return Objects.requireNonNull(this.deviceCommandExecutors.get(commandId)).apply(command);
        }
        this.logger.error("No executor registered for command {} - please report as an issue", commandId);
        return false;
    }

    public @Nullable HueSyncDevice getDeviceInfo() throws Exception {
        return this.connection.executeGetRequest(ENDPOINTS.DEVICE, HueSyncDevice.class);
    }

    public @Nullable HueSyncDeviceDetailed getDetailedDeviceInfo() throws Exception {
        return this.connection.isRegistered()
                ? this.connection.executeRequest(HttpMethod.GET, ENDPOINTS.DEVICE, "", HueSyncDeviceDetailed.class)
                : null;
    }

    public @Nullable HueSyncDeviceDetailedWifiInfo getWifiInfo() throws Exception {
        return this.connection.isRegistered() ? this.connection.executeRequest(HttpMethod.GET,
                ENDPOINTS.DEVICE + "/" + ENDPOINTS.DATA.WIFI.ROOT, "", HueSyncDeviceDetailedWifiInfo.class) : null;
    }

    public @Nullable HueSyncHdmi getHdmiInfo() throws Exception {
        return this.connection.isRegistered()
                ? this.connection.executeRequest(HttpMethod.GET, ENDPOINTS.HDMI, "", HueSyncHdmi.class)
                : null;
    }

    public @Nullable HueSyncExecution getExecutionInfo() throws Exception {
        return this.connection.isRegistered()
                ? this.connection.executeRequest(HttpMethod.GET, ENDPOINTS.EXECUTION, "", HueSyncExecution.class)
                : null;
    }

    public @Nullable HueSyncRegistration registerDevice(String id) throws Exception {
        if (!id.isBlank()) {
            try {
                HueSyncRegistrationRequest dto = new HueSyncRegistrationRequest();
                dto.appName = HueSyncConstants.APPLICATION_NAME;
                dto.instanceName = id;

                String payload = HueSyncConnection.OBJECT_MAPPER.writeValueAsString(dto);

                HueSyncRegistration registration = this.connection.executeRequest(HttpMethod.POST,
                        ENDPOINTS.REGISTRATIONS, payload, HueSyncRegistration.class);
                if (registration != null) {
                    this.connection.updateAuthentication(id, registration.accessToken);

                    return registration;
                }
            } catch (JacksonException e) {
                this.logger.warn("Unable to parse registration response: {}", e.getMessage(), e);
            }
        }
        return null;
    }

    public boolean isRegistered() {
        return this.connection.isRegistered();
    }

    public void unregisterDevice() {
        try {
            this.connection.unregisterDevice();
        } catch (HueSyncConnectionException e) {
            this.logger.warn("Error while unregistering device: {}", e.getMessage(), e);
        }
    }

    public void dispose() {
        this.connection.dispose();
    }

    public void updateAuthentication(HueSyncConfiguration config) {
        this.logger.debug("Configure authentication for device {}:{} - Registration Id [{}]", config.host, config.port,
                config.registrationId);

        this.connection.updateAuthentication(config.registrationId, config.apiAccessToken);
    }
}
