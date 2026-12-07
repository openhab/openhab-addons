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
package org.openhab.binding.verisure.internal.handler;

import static org.openhab.binding.verisure.internal.VerisureBindingConstants.*;

import java.math.BigDecimal;
import java.time.DateTimeException;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.openhab.binding.verisure.internal.VerisureThingConfiguration;
import org.openhab.binding.verisure.internal.action.VerisureAlarmActions;
import org.openhab.binding.verisure.internal.api.VerisureApiClient.GraphQLResult;
import org.openhab.binding.verisure.internal.api.VerisureGraphQL;
import org.openhab.binding.verisure.internal.api.VerisureGraphQL.GraphQLOperation;
import org.openhab.binding.verisure.internal.api.exception.VerisureApiException;
import org.openhab.binding.verisure.internal.api.exception.VerisureRateLimitException;
import org.openhab.binding.verisure.internal.dto.VerisureAlarmsDTO;
import org.openhab.binding.verisure.internal.dto.VerisureAlarmsDTO.ArmState;
import org.openhab.binding.verisure.internal.dto.VerisureArmCheckDTO;
import org.openhab.binding.verisure.internal.dto.VerisureArmCheckDTO.Violation;
import org.openhab.binding.verisure.internal.dto.VerisureInstallationInfoDTO.VacationMode;
import org.openhab.binding.verisure.internal.dto.VerisureThingDTO;
import org.openhab.binding.verisure.internal.session.VerisureInstallation;
import org.openhab.binding.verisure.internal.session.VerisureSession;
import org.openhab.binding.verisure.internal.session.VerisureSession.MutationResult;
import org.openhab.core.library.types.DateTimeType;
import org.openhab.core.library.types.OnOffType;
import org.openhab.core.library.types.StringType;
import org.openhab.core.thing.Channel;
import org.openhab.core.thing.ChannelUID;
import org.openhab.core.thing.Thing;
import org.openhab.core.thing.ThingStatus;
import org.openhab.core.thing.ThingTypeUID;
import org.openhab.core.thing.binding.ThingHandlerService;
import org.openhab.core.types.Command;
import org.openhab.core.types.RefreshType;
import org.openhab.core.types.State;
import org.openhab.core.types.UnDefType;

import com.google.gson.Gson;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;
import com.google.gson.JsonSyntaxException;

/**
 * Handler for the Alarm Device thing type that Verisure provides.
 *
 * @author Jan Gustafsson - Initial contribution
 * @author Pauli Anttila - Thing actions, Thing properties, GraphQL refactoring, and trigger fix
 */
@NonNullByDefault
public class VerisureAlarmThingHandler extends VerisureThingHandler<VerisureAlarmsDTO> {

    public static final Set<ThingTypeUID> SUPPORTED_THING_TYPES = Set.of(THING_TYPE_ALARM);

    private static final int REFRESH_DELAY_SECONDS = 10;
    private static final String ARM_CHECK_OK = "OK";
    private static final String ARM_CHECK_FAILED = "FAILED";
    private static final String ARM_CHECK_TIMEOUT = "TIMEOUT";
    private static final String ARM_CHECK_THROTTLED = "THROTTLED";
    private static final int ARM_CHECK_POLL_SECONDS = 3;
    private static final int ARM_CHECK_MAX_POLLS = 40;

    private static final Set<String> SEPARATELY_UPDATED_CHANNELS = Set.of(CHANNEL_TIMESTAMP, CHANNEL_ARM_CHECK,
            CHANNEL_ARM_CHECK_RESULT, CHANNEL_VACATION_MODE_START, CHANNEL_VACATION_MODE_END, CHANNEL_INSTALLATION_ID,
            CHANNEL_INSTALLATION_NAME);

    private final Gson gson = new Gson();
    private @Nullable ScheduledFuture<?> armCheckJob;
    private int armCheckSession;

    public VerisureAlarmThingHandler(Thing thing) {
        super(thing);
    }

    @Override
    public Collection<Class<? extends ThingHandlerService>> getServices() {
        return Set.of(VerisureAlarmActions.class);
    }

    @Override
    public void dispose() {
        synchronized (this) {
            armCheckSession++;
            ScheduledFuture<?> job = armCheckJob;
            if (job != null) {
                job.cancel(true);
                armCheckJob = null;
            }
        }
        super.dispose();
    }

    @Override
    public void handleCommand(ChannelUID channelUID, Command command) {
        logger.debug("handleCommand, channel: {}, command: {}", channelUID, command);
        if (command instanceof RefreshType) {
            super.handleCommand(channelUID, command);
        } else if (CHANNEL_ALARM_STATUS.equals(channelUID.getId())) {
            scheduler.execute(() -> handleAlarmState(command.toString(), null, false));
        } else if (CHANNEL_ARM_CHECK.equals(channelUID.getId())) {
            if (command == OnOffType.ON) {
                startArmCheck();
            }
        } else {
            logger.warn("Unknown command! {}", command);
        }
    }

    public MutationResult armAway(@Nullable String pinOverride) {
        return armAway(pinOverride, false);
    }

    public MutationResult armAway(@Nullable String pinOverride, boolean forceArm) {
        return handleAlarmState("ARMED_AWAY", pinOverride, forceArm);
    }

    public MutationResult armHome(@Nullable String pinOverride) {
        return armHome(pinOverride, false);
    }

    public MutationResult armHome(@Nullable String pinOverride, boolean forceArm) {
        return handleAlarmState("ARMED_HOME", pinOverride, forceArm);
    }

    public MutationResult disarm(@Nullable String pinOverride) {
        return handleAlarmState("DISARMED", pinOverride, false);
    }

    public String performArmCheck() {
        VerisureSession session = getSession();
        VerisureAlarmsDTO alarm = session != null
                ? session.getVerisureThing(config.getDeviceId(), getVerisureThingClass())
                : null;
        if (session == null || alarm == null) {
            return ARM_CHECK_FAILED;
        }
        String giid = alarm.getSiteId().toString();
        try {
            GraphQLResult startResult = session.executeOperation(VerisureGraphQL.armStateDryRun(giid));
            if (startResult.hasError() || startResult.data() == null
                    || !(startResult.data().get("armStateDryRun") instanceof JsonPrimitive txElem)) {
                logger.debug("Arm check dry-run could not be started: {}", startResult.errorMessage());
                return ARM_CHECK_FAILED;
            }
            String transactionId = txElem.getAsString();
            for (int attempt = 1; attempt <= ARM_CHECK_MAX_POLLS; attempt++) {
                JsonObject data = session.executeQueryData(VerisureGraphQL.armStateDryRunStatus(giid, transactionId));
                if (data == null || !(data.get("installation") instanceof JsonObject inst)
                        || !(inst.get("armState") instanceof JsonObject armState)
                        || !(armState.get("dryRunStatus") instanceof JsonObject dryRunStatus)) {
                    return ARM_CHECK_FAILED;
                }
                String status = dryRunStatus.get("status") instanceof JsonObject statusObj
                        && statusObj.get("status") instanceof JsonPrimitive statusPrim ? statusPrim.getAsString()
                                : null;
                if ("DONE".equals(status) || "COMPLETED".equals(status)) {
                    return extractDryRunViolations(dryRunStatus);
                }
                if ("FAILED".equals(status) || "ERROR".equals(status)) {
                    return ARM_CHECK_FAILED;
                }
                if (attempt < ARM_CHECK_MAX_POLLS) {
                    Thread.sleep(TimeUnit.SECONDS.toMillis(ARM_CHECK_POLL_SECONDS));
                }
            }
            return ARM_CHECK_TIMEOUT;
        } catch (VerisureRateLimitException e) {
            return ARM_CHECK_THROTTLED;
        } catch (VerisureApiException e) {
            logger.debug("Arm check dry-run failed: {}", e.getMessage());
            return ARM_CHECK_FAILED;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return ARM_CHECK_FAILED;
        }
    }

    private String extractDryRunViolations(JsonObject dryRunStatus) {
        if (dryRunStatus.get("result") instanceof JsonObject resObj
                && resObj.get("deviceViolations") instanceof JsonArray violations && !violations.isEmpty()) {
            List<String> items = new java.util.ArrayList<>();
            for (JsonElement elem : violations) {
                if (elem instanceof JsonObject v) {
                    String label = v.get("deviceLabel") instanceof JsonPrimitive p ? p.getAsString() : "";
                    String reason = v.get("violation") instanceof JsonPrimitive p ? p.getAsString() : "";
                    items.add(label.isBlank() ? reason : label + (reason.isBlank() ? "" : " (" + reason + ")"));
                }
            }
            if (!items.isEmpty()) {
                return String.join(", ", items);
            }
        }
        return ARM_CHECK_OK;
    }

    private MutationResult handleAlarmState(String targetState, @Nullable String pinOverride, boolean forceArm) {
        VerisureSession session = getSession();
        if (session == null) {
            return new MutationResult(false, "Bridge session is not initialized");
        }
        VerisureAlarmsDTO alarm = session.getVerisureThing(config.getDeviceId(), getVerisureThingClass());
        if (alarm == null) {
            return new MutationResult(false, "Alarm state not yet loaded from Verisure");
        }
        BigDecimal installationId = alarm.getSiteId();
        boolean hasPinOverride = pinOverride != null && !pinOverride.isBlank();
        String pinCode = hasPinOverride && pinOverride != null ? pinOverride.trim()
                : session.getPinCode(installationId);
        if (pinCode == null || pinCode.isBlank()) {
            logger.warn("PIN code is not configured; cannot control Verisure Alarm");
            return new MutationResult(false, "PIN code is not configured");
        }
        String giid = installationId.toString();
        GraphQLOperation operation = switch (targetState) {
            case "DISARMED" -> VerisureGraphQL.disarm(giid, pinCode);
            case "ARMED_HOME" -> VerisureGraphQL.armHome(giid, pinCode, forceArm);
            case "ARMED_AWAY" -> VerisureGraphQL.armAway(giid, pinCode, forceArm);
            default -> {
                logger.warn("Unknown alarm command: {}", targetState);
                yield null;
            }
        };
        if (operation == null) {
            return new MutationResult(false, "Unknown alarm command: " + targetState);
        }
        logger.debug("Sending alarm state change {} for installation {} (pinSource={}, forceArm={})",
                operation.operationName(), installationId, hasPinOverride ? "action" : "configured", forceArm);
        MutationResult result = session.executeMutationWithResult(operation);
        logger.debug("Alarm state change {} for installation {} completed: success={}, message={}",
                operation.operationName(), installationId, result.success(), result.message());
        if (result.success()) {
            scheduleImmediateRefresh(REFRESH_DELAY_SECONDS);
        }
        return result;
    }

    private synchronized void startArmCheck() {
        ScheduledFuture<?> job = armCheckJob;
        if (job != null && !job.isDone()) {
            logger.debug("Arm check is already running");
            return;
        }
        int checkSession = armCheckSession;
        armCheckJob = scheduler.schedule(() -> requestArmCheck(checkSession), 0, TimeUnit.SECONDS);
    }

    private void requestArmCheck(int checkSession) {
        VerisureSession session = getSession();
        VerisureAlarmsDTO alarm = session != null
                ? session.getVerisureThing(config.getDeviceId(), getVerisureThingClass())
                : null;
        if (session == null || alarm == null) {
            finishArmCheck(checkSession, ARM_CHECK_FAILED);
            return;
        }
        BigDecimal installationId = alarm.getSiteId();
        try {
            GraphQLResult result = session.executeOperation(VerisureGraphQL.armStateDryRun(installationId.toString()));
            if (!result.hasError() && result.data() != null
                    && result.data().get("armStateDryRun") instanceof JsonPrimitive transactionId) {
                scheduleArmCheckPoll(checkSession, installationId, transactionId.getAsString(), 1);
            } else {
                logger.debug("Arm check could not be started: {}", result.errorMessage());
                finishArmCheck(checkSession, ARM_CHECK_FAILED);
            }
        } catch (VerisureRateLimitException e) {
            finishArmCheck(checkSession, ARM_CHECK_THROTTLED);
        } catch (VerisureApiException e) {
            logger.debug("Arm check could not be started: {}", e.getMessage());
            finishArmCheck(checkSession, ARM_CHECK_FAILED);
        }
    }

    private synchronized void scheduleArmCheckPoll(int checkSession, BigDecimal installationId, String transactionId,
            int attempt) {
        if (checkSession != armCheckSession) {
            return;
        }
        armCheckJob = scheduler.schedule(() -> pollArmCheck(checkSession, installationId, transactionId, attempt),
                ARM_CHECK_POLL_SECONDS, TimeUnit.SECONDS);
    }

    private void pollArmCheck(int checkSession, BigDecimal installationId, String transactionId, int attempt) {
        VerisureSession session = getSession();
        if (session == null) {
            finishArmCheck(checkSession, ARM_CHECK_FAILED);
            return;
        }
        JsonObject data = session
                .executeQueryData(VerisureGraphQL.armStateDryRunStatus(installationId.toString(), transactionId));
        VerisureArmCheckDTO armCheck = null;
        if (data != null) {
            JsonObject wrapper = new JsonObject();
            wrapper.add("data", data);
            try {
                armCheck = gson.fromJson(wrapper, VerisureArmCheckDTO.class);
            } catch (JsonSyntaxException e) {
                logger.debug("Failed to parse arm check status: {}", e.getMessage());
            }
        }
        String status = armCheck != null ? armCheck.getStatus() : null;
        logger.debug("Arm check status {} after {} polls", status, attempt);
        if (armCheck != null && VerisureArmCheckDTO.STATUS_DONE.equals(status)) {
            List<Violation> violations = armCheck.getViolations();
            if (violations != null) {
                finishArmCheck(checkSession, formatViolations(session, violations));
            } else {
                finishArmCheck(checkSession, ARM_CHECK_FAILED);
            }
        } else if (VerisureArmCheckDTO.STATUS_FAILED.equals(status)
                || VerisureArmCheckDTO.STATUS_STATE_CHANGE_FAILED.equals(status)) {
            finishArmCheck(checkSession, ARM_CHECK_FAILED);
        } else if (attempt >= ARM_CHECK_MAX_POLLS) {
            finishArmCheck(checkSession, ARM_CHECK_TIMEOUT);
        } else {
            scheduleArmCheckPoll(checkSession, installationId, transactionId, attempt + 1);
        }
    }

    private String formatViolations(VerisureSession session, List<Violation> violations) {
        if (violations.isEmpty()) {
            return ARM_CHECK_OK;
        }
        return violations.stream().map(violation -> {
            String deviceLabel = violation.getDeviceLabel();
            String name = deviceLabel;
            if (deviceLabel != null) {
                VerisureThingDTO device = session
                        .getVerisureThing(VerisureThingConfiguration.normalizeDeviceId(deviceLabel));
                String location = device != null ? device.getLocation() : null;
                name = location != null ? location : deviceLabel;
            }
            return name + ": " + violation.getViolation();
        }).collect(Collectors.joining(", "));
    }

    private void finishArmCheck(int checkSession, String result) {
        synchronized (this) {
            if (checkSession != armCheckSession) {
                return;
            }
            armCheckJob = null;
        }
        logger.debug("Arm check result: {}", result);
        updateState(CHANNEL_ARM_CHECK_RESULT, new StringType(result));
        updateState(CHANNEL_ARM_CHECK, OnOffType.OFF);
    }

    @Override
    public Class<VerisureAlarmsDTO> getVerisureThingClass() {
        return VerisureAlarmsDTO.class;
    }

    @Override
    public void update(VerisureAlarmsDTO thing) {
        updateAlarmState(thing);
        updateAlarmProperties(thing);
        updateStatus(ThingStatus.ONLINE);
    }

    private void updateAlarmProperties(VerisureAlarmsDTO dto) {
        Map<String, String> extra = new HashMap<>();
        VerisureSession session = getSession();
        if (session != null) {
            VerisureInstallation inst = session.getInstallation(dto.getSiteId());
            if (inst != null) {
                String customerType = inst.getCustomerType();
                if (customerType != null) {
                    extra.put(PROPERTY_CUSTOMER_TYPE, customerType);
                }
                String subsidiary = inst.getSubsidiary();
                if (subsidiary != null) {
                    extra.put(PROPERTY_SUBSIDIARY, subsidiary);
                }
                String locale = inst.getLocale();
                if (locale != null) {
                    extra.put(PROPERTY_LOCALE, locale);
                }
                Integer pinCodeLength = inst.getPinCodeLength();
                if (pinCodeLength != null) {
                    extra.put(PROPERTY_PIN_CODE_LENGTH, pinCodeLength.toString());
                }
                String address = inst.getAddress();
                if (address != null) {
                    extra.put(PROPERTY_ADDRESS, address);
                }
            }
        }
        updateCommonProperties(dto, extra);
    }

    private void updateAlarmState(VerisureAlarmsDTO alarmsJSON) {
        ArmState armState = alarmsJSON.getData().getInstallation().getArmState();
        String alarmStatus = armState.getStatusType();
        if (alarmStatus != null) {
            getThing().getChannels().stream().map(Channel::getUID).filter(
                    channelUID -> isLinked(channelUID) && !SEPARATELY_UPDATED_CHANNELS.contains(channelUID.getId()))
                    .forEach(channelUID -> {
                        State state = getValue(channelUID.getId(), armState, alarmsJSON);
                        updateState(channelUID, state);
                    });
            updateTimeStamp(armState.getDate());
            VacationMode vacationMode = alarmsJSON.getVacationMode();
            updateState(CHANNEL_VACATION_MODE_START,
                    toDateTime(vacationMode != null ? vacationMode.getFromDate() : null));
            updateState(CHANNEL_VACATION_MODE_END, toDateTime(vacationMode != null ? vacationMode.getToDate() : null));
            updateInstallationChannels(alarmsJSON);
        } else {
            logger.warn("Alarm status is null!");
        }
    }

    private State toDateTime(@Nullable String date) {
        if (date == null || date.isBlank()) {
            return UnDefType.UNDEF;
        }
        try {
            return new DateTimeType(ZonedDateTime.parse(date).withZoneSameInstant(ZoneId.systemDefault()));
        } catch (DateTimeException e) {
            // Not a date with time and zone
        }
        try {
            return new DateTimeType(LocalDate.parse(date).atStartOfDay(ZoneId.systemDefault()));
        } catch (DateTimeException e) {
            logger.debug("Unknown date format: {}", date);
            return UnDefType.UNDEF;
        }
    }

    public State getValue(String channelId, ArmState armState, VerisureAlarmsDTO alarmsJSON) {
        switch (channelId) {
            case CHANNEL_VACATION_MODE:
                VacationMode vacationMode = alarmsJSON.getVacationMode();
                return vacationMode != null ? OnOffType.from(vacationMode.isActive()) : UnDefType.UNDEF;
            case CHANNEL_SYSTEM_HEALTH:
                String systemHealth = alarmsJSON.getSystemHealth();
                return systemHealth != null ? new StringType(systemHealth) : UnDefType.UNDEF;
            case CHANNEL_SYSTEM_HEALTH_ALERTS:
                String systemHealthAlerts = alarmsJSON.getSystemHealthAlerts();
                return systemHealthAlerts != null ? new StringType(systemHealthAlerts) : UnDefType.UNDEF;
            case CHANNEL_ALARM_STATUS:
                String statusType = armState.getStatusType();
                return statusType != null ? new StringType(statusType) : UnDefType.UNDEF;
            case CHANNEL_CHANGED_BY_USER:
                String name = armState.getName();
                return name != null ? new StringType(name) : UnDefType.UNDEF;
            case CHANNEL_CHANGED_VIA:
                String changedVia = armState.getChangedVia();
                return changedVia != null ? new StringType(changedVia) : UnDefType.UNDEF;
        }
        return UnDefType.UNDEF;
    }

    @Override
    public void updateTriggerChannel(String event) {
        logger.debug("AlarmThingHandler trigger event {}", event);
        triggerChannel(CHANNEL_ALARM_TRIGGER_CHANNEL, event);
    }
}
