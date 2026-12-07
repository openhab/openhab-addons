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

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.openhab.binding.verisure.internal.DeviceStatusListener;
import org.openhab.binding.verisure.internal.VerisureThingConfiguration;
import org.openhab.binding.verisure.internal.api.VerisureApiClient;
import org.openhab.binding.verisure.internal.api.VerisureApiClient.GraphQLResult;
import org.openhab.binding.verisure.internal.api.VerisureApiClient.ImagePayload;
import org.openhab.binding.verisure.internal.api.VerisureAuthManager;
import org.openhab.binding.verisure.internal.api.VerisureGraphQL;
import org.openhab.binding.verisure.internal.api.VerisureGraphQL.GraphQLOperation;
import org.openhab.binding.verisure.internal.api.exception.VerisureApiException;
import org.openhab.binding.verisure.internal.api.exception.VerisureAuthException;
import org.openhab.binding.verisure.internal.api.exception.VerisureMfaRequiredException;
import org.openhab.binding.verisure.internal.api.exception.VerisureRateLimitException;
import org.openhab.binding.verisure.internal.dto.VerisureAlarmsDTO;
import org.openhab.binding.verisure.internal.dto.VerisureBaseThingDTO;
import org.openhab.binding.verisure.internal.dto.VerisureBaseThingDTO.Gui;
import org.openhab.binding.verisure.internal.dto.VerisureBatteryStatusDTO;
import org.openhab.binding.verisure.internal.dto.VerisureBatteryStatusDTO.Battery;
import org.openhab.binding.verisure.internal.dto.VerisureBroadbandConnectionsDTO;
import org.openhab.binding.verisure.internal.dto.VerisureCamerasDTO;
import org.openhab.binding.verisure.internal.dto.VerisureClimatesDTO;
import org.openhab.binding.verisure.internal.dto.VerisureDoorWindowsDTO;
import org.openhab.binding.verisure.internal.dto.VerisureEventLogDTO;
import org.openhab.binding.verisure.internal.dto.VerisureGatewayDTO;
import org.openhab.binding.verisure.internal.dto.VerisureGatewayDTO.CommunicationState;
import org.openhab.binding.verisure.internal.dto.VerisureInstallationInfoDTO;
import org.openhab.binding.verisure.internal.dto.VerisureInstallationsDTO;
import org.openhab.binding.verisure.internal.dto.VerisureInstallationsDTO.Address;
import org.openhab.binding.verisure.internal.dto.VerisureInstallationsDTO.Owainstallation;
import org.openhab.binding.verisure.internal.dto.VerisureMiceDetectionDTO;
import org.openhab.binding.verisure.internal.dto.VerisureSmartLockConfigurationDTO;
import org.openhab.binding.verisure.internal.dto.VerisureSmartLocksDTO;
import org.openhab.binding.verisure.internal.dto.VerisureSmartPlugsDTO;
import org.openhab.binding.verisure.internal.dto.VerisureSystemHealthDTO;
import org.openhab.binding.verisure.internal.dto.VerisureThingDTO;
import org.openhab.binding.verisure.internal.dto.VerisureUserPresencesDTO;
import org.openhab.binding.verisure.internal.handler.VerisureThingHandler;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.google.gson.Gson;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonSyntaxException;

/**
 * Coordinates Verisure installations, batched GraphQL polling, DTO caching,
 * listener notifications,
 * and typed GraphQL command execution.
 *
 * @author Jarle Hjortland - Initial contribution
 * @author Jan Gustafsson - Support for several sites and GraphQL API
 * @author Pauli Anttila - Redesign for batched GraphQL API, MFA support, and
 *         push discovery
 */
@NonNullByDefault
public class VerisureSession {

    private final Logger logger = LoggerFactory.getLogger(VerisureSession.class);
    private final Gson gson = new Gson();
    private final VerisureApiClient apiClient;
    private final VerisureAuthManager authManager;

    private final Map<String, VerisureThingDTO> verisureThings = new ConcurrentHashMap<>();
    private final Map<String, VerisureThingHandler<?>> verisureHandlers = new ConcurrentHashMap<>();
    private final Set<DeviceStatusListener<VerisureThingDTO>> deviceStatusListeners = ConcurrentHashMap.newKeySet();
    private final Set<Consumer<VerisureThingDTO>> discoveryListeners = ConcurrentHashMap.newKeySet();
    private final Map<BigDecimal, VerisureInstallation> installations = new ConcurrentHashMap<>();
    private final Map<BigDecimal, Long> lastClimateRefresh = new ConcurrentHashMap<>();

    private volatile @Nullable Consumer<VerisureApiException> errorListener;
    private volatile String username = "";
    private volatile @Nullable String defaultPinCode;
    private volatile long climateRefreshIntervalMs = 0L;
    private volatile int numberOfEvents = 15;

    public VerisureSession(VerisureApiClient apiClient, VerisureAuthManager authManager) {
        this.apiClient = apiClient;
        this.authManager = authManager;
    }

    public VerisureAuthManager getAuthManager() {
        return authManager;
    }

    public VerisureApiClient getApiClient() {
        return apiClient;
    }

    public void setErrorListener(@Nullable Consumer<VerisureApiException> errorListener) {
        this.errorListener = errorListener;
    }

    public void configure(String username, String password, @Nullable String pinCode, int climateRefreshMinutes) {
        this.username = username;
        this.defaultPinCode = pinCode;
        this.climateRefreshIntervalMs = TimeUnit.MINUTES.toMillis(Math.max(0, climateRefreshMinutes));
        this.authManager.setCredentials(username, password);
    }

    public void setClimateRefreshInterval(int minutes) {
        this.climateRefreshIntervalMs = TimeUnit.MINUTES.toMillis(Math.max(0, minutes));
    }

    public void setNumberOfEvents(int numberOfEvents) {
        this.numberOfEvents = Math.max(1, numberOfEvents);
    }

    public @Nullable String getPinCode() {
        return defaultPinCode;
    }

    public @Nullable String getPinCode(BigDecimal installationId) {
        VerisureInstallation inst = installations.get(installationId);
        if (inst != null && inst.getPinCode() != null) {
            return inst.getPinCode();
        }
        return defaultPinCode;
    }

    public Collection<VerisureInstallation> getInstallations() {
        return Collections.unmodifiableCollection(installations.values());
    }

    public @Nullable VerisureInstallation getInstallation(BigDecimal installationId) {
        return installations.get(installationId);
    }

    /**
     * Authenticates (if needed) and fetches all installations for the configured
     * account.
     */
    public void initialize() throws VerisureApiException {
        authManager.ensureAuthenticated();
        fetchInstallations();
    }

    /**
     * Ensures authentication, loads installations if not yet loaded, and polls all
     * device states.
     */
    public void refresh() throws VerisureApiException {
        authManager.ensureAuthenticated();
        if (installations.isEmpty()) {
            fetchInstallations();
        }
        for (VerisureInstallation installation : installations.values()) {
            pollInstallation(installation);
        }
    }

    /**
     * Executes a single GraphQL query or mutation with automatic single-retry on
     * HTTP 401.
     */
    public GraphQLResult executeOperation(GraphQLOperation operation) throws VerisureApiException {
        authManager.ensureAuthenticated();
        try {
            return apiClient.executeGraphQLSingle(operation);
        } catch (VerisureMfaRequiredException e) {
            throw e;
        } catch (VerisureAuthException e) {
            logger.debug("Operation {} got auth error, refreshing session and retrying once",
                    operation.operationName());
            authManager.handleUnauthorized();
            return apiClient.executeGraphQLSingle(operation);
        }
    }

    /**
     * Outcome of a GraphQL mutation with a human-readable message for Thing Actions
     * and logging.
     */
    public record MutationResult(boolean success, String message) {
        public Map<String, Object> toActionOutputMap() {
            return Map.of("success", success, "message", message);
        }
    }

    /**
     * Executes a GraphQL mutation and returns {@code true} if no GraphQL error was
     * returned.
     */
    public boolean executeMutation(GraphQLOperation operation) {
        return executeMutationWithResult(operation).success();
    }

    /**
     * Executes a GraphQL mutation and returns both success status and a
     * human-readable message.
     */
    public MutationResult executeMutationWithResult(GraphQLOperation operation) {
        logger.debug("Executing Verisure mutation {}", operation.operationName());
        try {
            GraphQLResult result = executeOperation(operation);
            if (result.hasError()) {
                String code = result.errorCode();
                String msg = result.errorMessage();
                String reason = (msg != null ? msg : "Mutation failed") + (code != null ? " (" + code + ")" : "");
                logger.warn("Verisure mutation {} failed: {}", operation.operationName(), reason);
                return new MutationResult(false, reason);
            }
            logger.debug("Verisure mutation {} succeeded", operation.operationName());
            return new MutationResult(true, "OK");
        } catch (VerisureApiException e) {
            String msg = e.getMessage();
            String reason = msg != null ? msg : "Communication error";
            logger.warn("Verisure mutation {} failed: {}", operation.operationName(), reason);
            notifyErrorListener(e);
            return new MutationResult(false, reason);
        }
    }

    /**
     * Executes a GraphQL query and returns its raw {@code data} JSON object, or
     * {@code null} on failure.
     */
    public @Nullable JsonObject executeQueryData(GraphQLOperation operation) {
        try {
            GraphQLResult result = executeOperation(operation);
            if (result.hasError()) {
                logger.debug("Verisure query {} returned error ({}): {}", operation.operationName(), result.errorCode(),
                        result.errorMessage());
                return null;
            }
            return result.data();
        } catch (VerisureApiException e) {
            logger.debug("Verisure query {} failed: {}", operation.operationName(), e.getMessage());
            notifyErrorListener(e);
            return null;
        }
    }

    /**
     * Downloads a camera image with automatic single-retry on HTTP 401 for Verisure-hosted URLs.
     */
    public @Nullable ImagePayload downloadImage(String imageUrl) {
        try {
            authManager.ensureAuthenticated();
            try {
                return apiClient.downloadImage(imageUrl);
            } catch (VerisureAuthException e) {
                logger.debug("Camera image download got auth error, refreshing session and retrying once");
                authManager.handleUnauthorized();
                return apiClient.downloadImage(imageUrl);
            }
        } catch (VerisureAuthException | VerisureRateLimitException e) {
            logger.debug("Camera image download failed: {}", e.getMessage());
            notifyErrorListener(e);
            return null;
        } catch (VerisureApiException e) {
            logger.debug("Camera image download failed: {}", e.getMessage());
            return null;
        }
    }

    private void notifyErrorListener(VerisureApiException e) {
        Consumer<VerisureApiException> listener = this.errorListener;
        if (listener != null) {
            listener.accept(e);
        }
    }

    public boolean unregisterDeviceStatusListener(
            DeviceStatusListener<? extends VerisureThingDTO> deviceStatusListener) {
        return deviceStatusListeners.remove(deviceStatusListener);
    }

    @SuppressWarnings("unchecked")
    public boolean registerDeviceStatusListener(DeviceStatusListener<? extends VerisureThingDTO> deviceStatusListener) {
        return deviceStatusListeners.add((DeviceStatusListener<VerisureThingDTO>) deviceStatusListener);
    }

    public void registerDiscoveryListener(Consumer<VerisureThingDTO> listener) {
        discoveryListeners.add(listener);
    }

    public void unregisterDiscoveryListener(Consumer<VerisureThingDTO> listener) {
        discoveryListeners.remove(listener);
    }

    public <T extends VerisureThingDTO> @Nullable T getVerisureThing(String deviceId, Class<T> thingType) {
        VerisureThingDTO thing = verisureThings.get(VerisureThingConfiguration.normalizeDeviceId(deviceId));
        if (thingType.isInstance(thing)) {
            return thingType.cast(thing);
        }
        return null;
    }

    @SuppressWarnings("unchecked")
    public <T extends VerisureThingDTO> @Nullable T getVerisureThing(String deviceId) {
        VerisureThingDTO thing = verisureThings.get(VerisureThingConfiguration.normalizeDeviceId(deviceId));
        return (T) thing;
    }

    public @Nullable VerisureThingHandler<?> getVerisureThingHandler(String deviceId) {
        return verisureHandlers.get(VerisureThingConfiguration.normalizeDeviceId(deviceId));
    }

    public void setVerisureThingHandler(VerisureThingHandler<?> handler, String deviceId) {
        verisureHandlers.put(VerisureThingConfiguration.normalizeDeviceId(deviceId), handler);
    }

    public void removeVerisureThingHandler(String deviceId) {
        verisureHandlers.remove(VerisureThingConfiguration.normalizeDeviceId(deviceId));
    }

    public Collection<VerisureThingDTO> getVerisureThings() {
        return Collections.unmodifiableCollection(verisureThings.values());
    }

    private void fetchInstallations() throws VerisureApiException {
        GraphQLResult result = executeOperation(VerisureGraphQL.fetchAllInstallations(username));
        if (result.hasError() || result.data() == null) {
            throw new VerisureApiException("Failed to fetch Verisure installations: " + result.errorMessage(), -1,
                    result.errorCode());
        }
        JsonObject wrapper = new JsonObject();
        wrapper.add("data", result.data());
        VerisureInstallationsDTO dto = gson.fromJson(wrapper, VerisureInstallationsDTO.class);
        if (dto == null) {
            throw new VerisureApiException("Failed to deserialize Verisure installations response");
        }
        List<Owainstallation> list = dto.getData().getAccount().getInstallations();
        String[] pins = parsePins(defaultPinCode);
        installations.clear();
        int index = 0;
        for (Owainstallation inst : list) {
            String giid = inst.getGiid();
            if (giid == null || giid.isBlank()) {
                continue;
            }
            try {
                BigDecimal id = new BigDecimal(giid.trim());
                VerisureInstallation vi = new VerisureInstallation(id);
                vi.setInstallationName(inst.getAlias());
                vi.setPinCode(resolveInstallationPin(pins, index));
                vi.setCustomerType(inst.getType());
                vi.setSubsidiary(inst.getSubsidiary());
                vi.setLocale(inst.getLocale());
                vi.setPinCodeLength(inst.getPinCodeLength());
                Address addr = inst.getAddress();
                if (addr != null) {
                    vi.setAddress(addr.formatAddress());
                }
                installations.put(id, vi);
                logger.debug("Loaded installation giid={} alias='{}' type={} subsidiary={} pinConfigured={}", id,
                        vi.getInstallationName(), vi.getCustomerType(), vi.getSubsidiary(), vi.getPinCode() != null);
                index++;
            } catch (NumberFormatException e) {
                logger.warn("Skipping Verisure installation with non-numeric giid '{}'", giid);
            }
        }
        logger.debug("Loaded {} Verisure installation(s)", installations.size());
    }

    private static String[] parsePins(@Nullable String rawPin) {
        if (rawPin == null || rawPin.isBlank()) {
            return new String[0];
        }
        String[] parts = rawPin.split(",");
        for (int i = 0; i < parts.length; i++) {
            parts[i] = parts[i].trim();
        }
        return parts;
    }

    private static @Nullable String resolveInstallationPin(String[] pins, int index) {
        if (pins.length == 0) {
            return null;
        }
        String candidate = index < pins.length ? pins[index] : pins[0];
        return candidate.isBlank() ? null : candidate;
    }

    private void pollInstallation(VerisureInstallation installation) throws VerisureApiException {
        String giid = installation.getInstallationId().toString();
        long startNanos = System.nanoTime();
        logger.debug("Polling Verisure installation {} ('{}')", giid, installation.getInstallationName());

        // 1. Batched core GraphQL query on /graphql
        List<GraphQLOperation> batch = new ArrayList<>();
        batch.add(VerisureGraphQL.armState(giid));
        batch.add(VerisureGraphQL.smartLocks(giid));
        batch.add(VerisureGraphQL.smartLockConfiguration(giid));
        batch.add(VerisureGraphQL.climates(giid));
        batch.add(VerisureGraphQL.climateThresholds(giid));
        batch.add(VerisureGraphQL.doorWindows(giid));
        batch.add(VerisureGraphQL.smartPlugs(giid));
        batch.add(VerisureGraphQL.broadband(giid));
        batch.add(VerisureGraphQL.userTrackings(giid));
        batch.add(VerisureGraphQL.eventLog(giid, 0, numberOfEvents, VerisureGraphQL.DEFAULT_EVENT_CATEGORIES));
        batch.add(VerisureGraphQL.firmware(giid));
        batch.add(VerisureGraphQL.vacationMode(giid));
        batch.add(VerisureGraphQL.communicationState(giid));
        batch.add(VerisureGraphQL.mice(giid));
        batch.add(VerisureGraphQL.cameras(giid));
        batch.add(VerisureGraphQL.camerasLastImage(giid));

        List<GraphQLResult> results = executeBatchWithRetry(batch);
        Map<String, GraphQLResult> byOp = new LinkedHashMap<>();
        int errorCount = 0;
        for (GraphQLResult r : results) {
            byOp.put(r.operationName(), r);
            if (r.hasError()) {
                errorCount++;
            }
        }

        // 2. Fault-isolated optional MyPages queries (system health + battery status)
        VerisureSystemHealthDTO systemHealth = fetchOptionalMyPages(VerisureGraphQL.systemHealth(giid),
                VerisureSystemHealthDTO.class);
        Map<String, Battery> batteryStatus = fetchOptionalBatteryStatus(giid);

        // 3. Optional climate sensor refresh mutation if configured
        maybeRefreshClimateSensors(installation);

        // 4. Parse firmware & vacation mode (kept separate so one failing never breaks
        // the other)
        VerisureInstallationInfoDTO firmwareInfo = parseResult(byOp.get(VerisureGraphQL.OP_FIRMWARE),
                VerisureInstallationInfoDTO.class);
        VerisureInstallationInfoDTO vacationInfo = parseResult(byOp.get(VerisureGraphQL.OP_VACATION_MODE),
                VerisureInstallationInfoDTO.class);

        // 5. Process each device category (mice before climates so climate temp updates
        // mice DTO)
        processAlarm(byOp.get(VerisureGraphQL.OP_ARM_STATE), installation, systemHealth, vacationInfo);
        processSmartLocks(byOp.get(VerisureGraphQL.OP_SMART_LOCK),
                byOp.get(VerisureGraphQL.OP_SMART_LOCK_CONFIGURATION), installation, batteryStatus);
        processMice(byOp.get(VerisureGraphQL.OP_MOUSE), installation);
        processClimates(byOp.get(VerisureGraphQL.OP_CLIMATE), byOp.get(VerisureGraphQL.OP_CLIMATE_THRESHOLDS),
                installation, batteryStatus);
        processDoorWindows(byOp.get(VerisureGraphQL.OP_DOOR_WINDOW), installation, batteryStatus);
        processSmartPlugs(byOp.get(VerisureGraphQL.OP_SMART_PLUG), installation);
        processBroadband(byOp.get(VerisureGraphQL.OP_BROADBAND), installation);
        processUserPresence(byOp.get(VerisureGraphQL.OP_USER_TRACKINGS), installation);
        processEventLog(byOp.get(VerisureGraphQL.OP_EVENT_LOG), installation);
        processGateway(byOp.get(VerisureGraphQL.OP_COMMUNICATION_STATE), installation, firmwareInfo);
        processCameras(byOp.get(VerisureGraphQL.OP_CAMERA), byOp.get(VerisureGraphQL.OP_CAMERAS_LAST_IMAGE),
                installation, batteryStatus);

        long elapsedMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startNanos);
        logger.debug(
                "Completed poll for installation {} in {} ms (batchResults={}, errors={}, systemHealth={}, batteryEntries={}, cachedDevices={})",
                giid, elapsedMs, results.size(), errorCount, systemHealth != null, batteryStatus.size(),
                verisureThings.size());
    }

    private List<GraphQLResult> executeBatchWithRetry(List<GraphQLOperation> batch) throws VerisureApiException {
        try {
            return apiClient.executeGraphQL(batch);
        } catch (VerisureMfaRequiredException e) {
            throw e;
        } catch (VerisureAuthException e) {
            logger.debug("Batched poll got auth error, refreshing session and retrying once");
            authManager.handleUnauthorized();
            return apiClient.executeGraphQL(batch);
        }
    }

    private <T> @Nullable T parseResult(@Nullable GraphQLResult result, Class<T> dtoClass) {
        if (result == null) {
            return null;
        }
        if (result.hasError()) {
            logger.debug("GraphQL operation {} returned error ({}): {}", result.operationName(), result.errorCode(),
                    result.errorMessage());
        }
        JsonObject data = result.data();
        if (data == null) {
            return null;
        }
        JsonObject wrapper = new JsonObject();
        wrapper.add("data", data);
        try {
            return gson.fromJson(wrapper, dtoClass);
        } catch (JsonSyntaxException e) {
            logger.debug("Failed to parse {} DTO: {}", result.operationName(), e.getMessage());
            return null;
        }
    }

    private <T> @Nullable T fetchOptionalMyPages(GraphQLOperation operation, Class<T> dtoClass)
            throws VerisureRateLimitException {
        try {
            GraphQLResult result = apiClient.executeMyPagesGraphQL(operation);
            return parseResult(result, dtoClass);
        } catch (VerisureRateLimitException e) {
            throw e;
        } catch (VerisureApiException e) {
            logger.debug("Optional MyPages query {} failed: {}", operation.operationName(), e.getMessage());
            return null;
        }
    }

    private Map<String, Battery> fetchOptionalBatteryStatus(String giid) throws VerisureRateLimitException {
        VerisureBatteryStatusDTO dto = fetchOptionalMyPages(VerisureGraphQL.batteryStatus(giid),
                VerisureBatteryStatusDTO.class);
        if (dto == null) {
            return Map.of();
        }
        Map<String, Battery> map = new HashMap<>();
        dto.getBatteryByDeviceLabel()
                .forEach((label, battery) -> map.put(VerisureThingConfiguration.normalizeDeviceId(label), battery));
        return map;
    }

    /**
     * Immediately asks all installations' climate sensors to report fresh values.
     */
    public void refreshClimateSensorsNow() {
        for (VerisureInstallation installation : installations.values()) {
            BigDecimal installationId = installation.getInstallationId();
            lastClimateRefresh.put(installationId, System.currentTimeMillis());
            executeMutation(VerisureGraphQL.refreshClimateSensorValues(installationId.toString()));
        }
    }

    private void maybeRefreshClimateSensors(VerisureInstallation installation) {
        long interval = climateRefreshIntervalMs;
        if (interval <= 0) {
            return;
        }
        BigDecimal installationId = installation.getInstallationId();
        long now = System.currentTimeMillis();
        Long last = lastClimateRefresh.get(installationId);
        if (last != null && now - last < interval) {
            return;
        }
        lastClimateRefresh.put(installationId, now);
        logger.debug("Requesting climate sensors to report fresh values for installation {}", installationId);
        executeMutation(VerisureGraphQL.refreshClimateSensorValues(installationId.toString()));
    }

    private void processAlarm(@Nullable GraphQLResult result, VerisureInstallation installation,
            @Nullable VerisureSystemHealthDTO systemHealth, @Nullable VerisureInstallationInfoDTO vacationInfo) {
        VerisureAlarmsDTO thing = parseResult(result, VerisureAlarmsDTO.class);
        if (thing == null) {
            return;
        }
        if (systemHealth != null) {
            thing.setSystemHealth(systemHealth.getUrgency(), systemHealth.getAlertTypes());
        }
        if (vacationInfo != null) {
            thing.setVacationMode(vacationInfo.getVacationMode());
        }
        String deviceId = "alarm" + installation.getInstallationId();
        notifyListenersIfChanged(thing, installation, deviceId, null);
    }

    private void processSmartLocks(@Nullable GraphQLResult lockResult, @Nullable GraphQLResult configResult,
            VerisureInstallation installation, Map<String, Battery> batteryStatus) {
        VerisureSmartLocksDTO dto = parseResult(lockResult, VerisureSmartLocksDTO.class);
        if (dto == null) {
            return;
        }
        List<VerisureSmartLocksDTO.Doorlock> lockList = dto.getData().getInstallation().getDoorlocks();
        if (lockList == null || lockList.isEmpty()) {
            return;
        }
        VerisureSmartLockConfigurationDTO configDto = parseResult(configResult,
                VerisureSmartLockConfigurationDTO.class);
        for (VerisureSmartLocksDTO.Doorlock lock : lockList) {
            String rawLabel = lock.getDevice().getDeviceLabel();
            if (rawLabel == null || rawLabel.isBlank()) {
                continue;
            }
            VerisureSmartLocksDTO item = new VerisureSmartLocksDTO();
            VerisureBaseThingDTO.Installation inst = new VerisureBaseThingDTO.Installation();
            inst.setDoorlocks(Collections.singletonList(lock));
            VerisureBaseThingDTO.Data data = new VerisureBaseThingDTO.Data();
            data.setInstallation(inst);
            item.setData(data);
            item.setLocation(lock.getDevice().getArea());
            if (configDto != null) {
                item.setConfiguration(configDto.getConfiguration(rawLabel));
            }
            item.setBattery(batteryStatus.get(VerisureThingConfiguration.normalizeDeviceId(rawLabel)));
            notifyListenersIfChanged(item, installation, rawLabel, rawLabel);
        }
    }

    private void processMice(@Nullable GraphQLResult result, VerisureInstallation installation) {
        VerisureMiceDetectionDTO dto = parseResult(result, VerisureMiceDetectionDTO.class);
        if (dto == null) {
            return;
        }
        List<VerisureMiceDetectionDTO.Mouse> miceList = dto.getData().getInstallation().getMice();
        if (miceList == null) {
            return;
        }
        for (VerisureMiceDetectionDTO.Mouse mouse : miceList) {
            String rawLabel = mouse.getDevice().getDeviceLabel();
            if (rawLabel == null || rawLabel.isBlank()) {
                continue;
            }
            VerisureMiceDetectionDTO item = new VerisureMiceDetectionDTO();
            VerisureBaseThingDTO.Installation inst = new VerisureBaseThingDTO.Installation();
            inst.setMice(Collections.singletonList(mouse));
            VerisureBaseThingDTO.Data data = new VerisureBaseThingDTO.Data();
            data.setInstallation(inst);
            item.setData(data);
            item.setLocation(mouse.getDevice().getArea());
            notifyListenersIfChanged(item, installation, rawLabel, rawLabel);
        }
    }

    private void processClimates(@Nullable GraphQLResult result, @Nullable GraphQLResult thresholdsResult,
            VerisureInstallation installation, Map<String, Battery> batteryStatus) {
        VerisureClimatesDTO dto = parseResult(result, VerisureClimatesDTO.class);
        if (dto == null) {
            return;
        }
        List<VerisureClimatesDTO.Climate> climateList = dto.getData().getInstallation().getClimates();
        if (climateList == null) {
            return;
        }
        Map<String, List<VerisureClimatesDTO.Threshold>> thresholdsByDevice = new HashMap<>();
        VerisureClimatesDTO thresholdsDto = parseResult(thresholdsResult, VerisureClimatesDTO.class);
        if (thresholdsDto != null) {
            List<VerisureClimatesDTO.Climate> thresholdClimates = thresholdsDto.getData().getInstallation()
                    .getClimates();
            if (thresholdClimates != null) {
                for (VerisureClimatesDTO.Climate tc : thresholdClimates) {
                    String lbl = tc.getDevice().getDeviceLabel();
                    List<VerisureClimatesDTO.Threshold> th = tc.getThresholds();
                    if (lbl != null && !lbl.isBlank() && th != null) {
                        thresholdsByDevice.put(VerisureThingConfiguration.normalizeDeviceId(lbl), th);
                    }
                }
            }
        }
        for (VerisureClimatesDTO.Climate climate : climateList) {
            String rawLabel = climate.getDevice().getDeviceLabel();
            if (rawLabel == null || rawLabel.isBlank()) {
                continue;
            }
            String normalizedLabel = VerisureThingConfiguration.normalizeDeviceId(rawLabel);
            List<VerisureClimatesDTO.Threshold> mergedThresholds = thresholdsByDevice.get(normalizedLabel);
            if (mergedThresholds != null) {
                climate.setThresholds(mergedThresholds);
            }
            Gui gui = climate.getDevice().getGui();
            String type = gui != null ? gui.getLabel() : null;
            if ("MOUSE".equals(type)) {
                String normalizedId = VerisureThingConfiguration.normalizeDeviceId(rawLabel);
                VerisureThingDTO mouseThing = verisureThings.get(normalizedId);
                if (mouseThing instanceof VerisureMiceDetectionDTO existing) {
                    VerisureMiceDetectionDTO updated = new VerisureMiceDetectionDTO();
                    updated.setData(existing.getData());
                    updated.setLocation(existing.getLocation());
                    updated.setTemperatureValue(climate.getTemperatureValue());
                    updated.setTemperatureTime(climate.getTemperatureTimestamp());
                    updated.setThresholds(climate.getThresholds());
                    notifyListenersIfChanged(updated, installation, rawLabel, existing.getRawDeviceLabel());
                }
                continue;
            }
            VerisureClimatesDTO item = new VerisureClimatesDTO();
            VerisureBaseThingDTO.Installation inst = new VerisureBaseThingDTO.Installation();
            inst.setClimates(Collections.singletonList(climate));
            VerisureBaseThingDTO.Data data = new VerisureBaseThingDTO.Data();
            data.setInstallation(inst);
            item.setData(data);
            item.setLocation(climate.getDevice().getArea());
            item.setBattery(batteryStatus.get(VerisureThingConfiguration.normalizeDeviceId(rawLabel)));
            notifyListenersIfChanged(item, installation, rawLabel, rawLabel);
        }
    }

    private void processDoorWindows(@Nullable GraphQLResult result, VerisureInstallation installation,
            Map<String, Battery> batteryStatus) {
        VerisureDoorWindowsDTO dto = parseResult(result, VerisureDoorWindowsDTO.class);
        if (dto == null) {
            return;
        }
        List<VerisureDoorWindowsDTO.DoorWindow> list = dto.getData().getInstallation().getDoorWindows();
        if (list == null) {
            return;
        }
        for (VerisureDoorWindowsDTO.DoorWindow dw : list) {
            String rawLabel = dw.getDevice().getDeviceLabel();
            if (rawLabel == null || rawLabel.isBlank()) {
                continue;
            }
            VerisureDoorWindowsDTO item = new VerisureDoorWindowsDTO();
            VerisureBaseThingDTO.Installation inst = new VerisureBaseThingDTO.Installation();
            inst.setDoorWindows(Collections.singletonList(dw));
            VerisureBaseThingDTO.Data data = new VerisureBaseThingDTO.Data();
            data.setInstallation(inst);
            item.setData(data);
            item.setLocation(dw.getArea());
            item.setBattery(batteryStatus.get(VerisureThingConfiguration.normalizeDeviceId(rawLabel)));
            notifyListenersIfChanged(item, installation, rawLabel, rawLabel);
        }
    }

    private void processSmartPlugs(@Nullable GraphQLResult result, VerisureInstallation installation) {
        VerisureSmartPlugsDTO dto = parseResult(result, VerisureSmartPlugsDTO.class);
        if (dto == null) {
            return;
        }
        List<VerisureSmartPlugsDTO.Smartplug> list = dto.getData().getInstallation().getSmartplugs();
        if (list == null) {
            return;
        }
        for (VerisureSmartPlugsDTO.Smartplug sp : list) {
            String rawLabel = sp.getDevice().getDeviceLabel();
            if (rawLabel == null || rawLabel.isBlank()) {
                continue;
            }
            VerisureSmartPlugsDTO item = new VerisureSmartPlugsDTO();
            VerisureBaseThingDTO.Installation inst = new VerisureBaseThingDTO.Installation();
            inst.setSmartplugs(Collections.singletonList(sp));
            VerisureBaseThingDTO.Data data = new VerisureBaseThingDTO.Data();
            data.setInstallation(inst);
            item.setData(data);
            item.setLocation(sp.getDevice().getArea());
            notifyListenersIfChanged(item, installation, rawLabel, rawLabel);
        }
    }

    private void processBroadband(@Nullable GraphQLResult result, VerisureInstallation installation) {
        VerisureBroadbandConnectionsDTO thing = parseResult(result, VerisureBroadbandConnectionsDTO.class);
        if (thing == null) {
            return;
        }
        String deviceId = "bc" + installation.getInstallationId();
        notifyListenersIfChanged(thing, installation, deviceId, null);
    }

    private void processUserPresence(@Nullable GraphQLResult result, VerisureInstallation installation) {
        VerisureUserPresencesDTO dto = parseResult(result, VerisureUserPresencesDTO.class);
        if (dto == null) {
            return;
        }
        List<VerisureUserPresencesDTO.UserTracking> list = dto.getData().getInstallation().getUserTrackings();
        if (list == null) {
            return;
        }
        for (VerisureUserPresencesDTO.UserTracking ut : list) {
            if (!"ACTIVE".equals(ut.getStatus())) {
                continue;
            }
            VerisureUserPresencesDTO item = new VerisureUserPresencesDTO();
            VerisureBaseThingDTO.Installation inst = new VerisureBaseThingDTO.Installation();
            inst.setUserTrackings(Collections.singletonList(ut));
            VerisureBaseThingDTO.Data data = new VerisureBaseThingDTO.Data();
            data.setInstallation(inst);
            item.setData(data);
            String deviceId = "up" + ut.getWebAccount() + installation.getInstallationId();
            notifyListenersIfChanged(item, installation, deviceId, null);
        }
    }

    private void processEventLog(@Nullable GraphQLResult result, VerisureInstallation installation) {
        VerisureEventLogDTO thing = parseResult(result, VerisureEventLogDTO.class);
        if (thing == null) {
            return;
        }
        String deviceId = "el" + installation.getInstallationId();
        notifyListenersIfChanged(thing, installation, deviceId, null);
    }

    private void processGateway(@Nullable GraphQLResult result, VerisureInstallation installation,
            @Nullable VerisureInstallationInfoDTO firmwareInfo) {
        VerisureGatewayDTO thing = parseResult(result, VerisureGatewayDTO.class);
        List<CommunicationState> list = thing != null ? thing.getData().getInstallation().getCommunicationState()
                : null;
        if (thing != null && list != null && !list.isEmpty()) {
            String rawLabel = list.get(0).getDevice().getDeviceLabel();
            if (rawLabel != null && !rawLabel.isBlank()) {
                if (firmwareInfo != null) {
                    thing.setFirmware(
                            firmwareInfo.getRunningFirmware(VerisureThingConfiguration.normalizeDeviceId(rawLabel)),
                            firmwareInfo.getLatestFirmware());
                }
                thing.setLocation(list.get(0).getDevice().getArea());
                notifyListenersIfChanged(thing, installation, rawLabel, rawLabel);
                return;
            }
        }
        // Fallback: discover gateway(s) from firmware status if communicationState is
        // empty/unavailable
        if (firmwareInfo != null) {
            for (String rawLabel : firmwareInfo.getGatewayDeviceLabels()) {
                VerisureGatewayDTO fallback = new VerisureGatewayDTO();
                fallback.setFirmware(
                        firmwareInfo.getRunningFirmware(VerisureThingConfiguration.normalizeDeviceId(rawLabel)),
                        firmwareInfo.getLatestFirmware());
                notifyListenersIfChanged(fallback, installation, rawLabel, rawLabel);
            }
        }
    }

    private void processCameras(@Nullable GraphQLResult camerasResult, @Nullable GraphQLResult latestImageResult,
            VerisureInstallation installation, Map<String, Battery> batteryStatus) {
        if (camerasResult == null || camerasResult.data() == null) {
            return;
        }
        if (camerasResult.hasError()) {
            logger.debug("GraphQL operation {} returned error ({}): {}", camerasResult.operationName(),
                    camerasResult.errorCode(), camerasResult.errorMessage());
        }
        JsonObject data = camerasResult.data();
        if (data == null || !(data.get("installation") instanceof JsonObject instObj)
                || !(instObj.get("cameras") instanceof JsonArray camerasArray)) {
            return;
        }

        // Index latestImage entries from cameraContentProvider by normalized deviceLabel
        Map<String, JsonObject> latestByLabel = new HashMap<>();
        if (latestImageResult != null && latestImageResult.data() != null) {
            JsonObject imgData = latestImageResult.data();
            if (imgData != null && imgData.get("installation") instanceof JsonObject imgInst
                    && imgInst.get("cameraContentProvider") instanceof JsonObject ccp) {
                JsonElement latestElem = ccp.get("latestImage");
                if (latestElem instanceof JsonObject singleImg) {
                    String lbl = getJsonString(singleImg, "deviceLabel");
                    if (lbl != null && !lbl.isBlank()) {
                        latestByLabel.put(VerisureThingConfiguration.normalizeDeviceId(lbl), singleImg);
                    }
                } else if (latestElem instanceof JsonArray imgArray) {
                    for (JsonElement elem : imgArray) {
                        if (elem instanceof JsonObject imgObj) {
                            String lbl = getJsonString(imgObj, "deviceLabel");
                            if (lbl != null && !lbl.isBlank()) {
                                latestByLabel.put(VerisureThingConfiguration.normalizeDeviceId(lbl), imgObj);
                            }
                        }
                    }
                }
            }
        }

        for (JsonElement elem : camerasArray) {
            if (!(elem instanceof JsonObject camObj)) {
                continue;
            }
            if (!(camObj.get("device") instanceof JsonObject deviceObj)) {
                continue;
            }
            String rawLabel = getJsonString(deviceObj, "deviceLabel");
            if (rawLabel == null || rawLabel.isBlank()) {
                continue;
            }
            String normalized = VerisureThingConfiguration.normalizeDeviceId(rawLabel);

            VerisureCamerasDTO dto = new VerisureCamerasDTO();
            dto.setLocation(getJsonString(deviceObj, "area"));
            dto.setVisibleOnCard(getJsonBoolean(camObj, "visibleOnCard", false));
            dto.setInitiallyConfigured(getJsonBoolean(camObj, "initiallyConfigured", false));
            dto.setImageCaptureAllowed(getJsonBoolean(camObj, "imageCaptureAllowed", true));
            dto.setImageCaptureAllowedByArmstate(getJsonBoolean(camObj, "imageCaptureAllowedByArmstate", true));

            // Fallback image info from Camera.latestCameraSeries.image
            if (camObj.get("latestCameraSeries") instanceof JsonObject series
                    && series.get("image") instanceof JsonElement imgElem) {
                JsonObject imgObj = null;
                if (imgElem instanceof JsonObject single) {
                    imgObj = single;
                } else if (imgElem instanceof JsonArray arr && !arr.isEmpty()
                        && arr.get(0) instanceof JsonObject first) {
                    imgObj = first;
                }
                if (imgObj != null) {
                    dto.setMediaId(getJsonString(imgObj, "imageId"));
                    dto.setContentUrl(getJsonString(imgObj, "url"));
                    dto.setCaptureTime(getJsonString(imgObj, "captureTime"));
                }
            }

            // Prefer richer cameraContentProvider.latestImage metadata when available
            JsonObject latestImg = latestByLabel.get(normalized);
            if (latestImg != null) {
                String mediaId = getJsonString(latestImg, "mediaId");
                String contentUrl = getJsonString(latestImg, "contentUrl");
                if (mediaId != null && !mediaId.isBlank()) {
                    dto.setMediaId(mediaId);
                }
                if (contentUrl != null && !contentUrl.isBlank()) {
                    dto.setContentUrl(contentUrl);
                }
                dto.setThumbnailUrl(getJsonString(latestImg, "thumbnailUrl"));
                dto.setContentType(getJsonString(latestImg, "contentType"));
                String ts = getJsonString(latestImg, "timestamp");
                if (ts != null && !ts.isBlank()) {
                    dto.setCaptureTime(ts);
                }
                dto.setImageWidth(getJsonInteger(latestImg, "width"));
                dto.setImageHeight(getJsonInteger(latestImg, "height"));
            }

            Battery battery = batteryStatus.get(normalized);
            if (battery != null) {
                dto.setBattery(battery);
            }
            notifyListenersIfChanged(dto, installation, rawLabel, rawLabel);
        }
    }

    private static @Nullable String getJsonString(JsonObject obj, String key) {
        JsonElement elem = obj.get(key);
        return elem != null && elem.isJsonPrimitive() ? elem.getAsString() : null;
    }

    private static boolean getJsonBoolean(JsonObject obj, String key, boolean defaultValue) {
        JsonElement elem = obj.get(key);
        return elem != null && elem.isJsonPrimitive() ? elem.getAsBoolean() : defaultValue;
    }

    private static @Nullable Integer getJsonInteger(JsonObject obj, String key) {
        JsonElement elem = obj.get(key);
        if (elem != null && elem.isJsonPrimitive()) {
            try {
                return elem.getAsInt();
            } catch (NumberFormatException ignored) {
                return null;
            }
        }
        return null;
    }

    private void notifyListenersIfChanged(VerisureBaseThingDTO thing, VerisureInstallation installation,
            String deviceId, @Nullable String rawDeviceLabel) {
        String normalizedDeviceId = VerisureThingConfiguration.normalizeDeviceId(deviceId);
        thing.setDeviceId(normalizedDeviceId);
        thing.setRawDeviceLabel(rawDeviceLabel);
        thing.setSiteId(installation.getInstallationId());
        thing.setSiteName(installation.getInstallationName());

        VerisureThingDTO previous = verisureThings.put(normalizedDeviceId, thing);
        if (previous == null) {
            logger.debug("Discovered new Verisure device: type={}, deviceId={}, siteId={}", thing.getThingTypeUID(),
                    normalizedDeviceId, installation.getInstallationId());
            notifyDiscoveryListeners(thing);
        }
        if (!thing.equals(previous)) {
            logger.trace("State changed for device {} ({}); notifying listeners", normalizedDeviceId,
                    thing.getThingTypeUID());
            notifyListeners(thing);
        } else {
            logger.trace("State unchanged for device {} ({})", normalizedDeviceId, thing.getThingTypeUID());
        }
    }

    private <T extends VerisureThingDTO> void notifyListeners(T thing) {
        for (DeviceStatusListener<VerisureThingDTO> listener : deviceStatusListeners) {
            if (listener.getVerisureThingClass().equals(thing.getClass())) {
                listener.onDeviceStateChanged(thing);
            }
        }
    }

    private void notifyDiscoveryListeners(VerisureThingDTO thing) {
        for (Consumer<VerisureThingDTO> listener : discoveryListeners) {
            listener.accept(thing);
        }
    }
}
