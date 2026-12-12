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
import java.util.Collection;
import java.util.List;
import java.util.Set;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.openhab.binding.verisure.internal.action.VerisureSmartLockActions;
import org.openhab.binding.verisure.internal.api.VerisureGraphQL;
import org.openhab.binding.verisure.internal.api.VerisureGraphQL.GraphQLOperation;
import org.openhab.binding.verisure.internal.dto.VerisureBatteryStatusDTO;
import org.openhab.binding.verisure.internal.dto.VerisureSmartLockConfigurationDTO.Configuration;
import org.openhab.binding.verisure.internal.dto.VerisureSmartLocksDTO;
import org.openhab.binding.verisure.internal.dto.VerisureSmartLocksDTO.Doorlock;
import org.openhab.binding.verisure.internal.session.VerisureSession;
import org.openhab.binding.verisure.internal.session.VerisureSession.MutationResult;
import org.openhab.core.library.types.DecimalType;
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

/**
 * Handler for the Smart Lock Device thing type that Verisure provides.
 *
 * @author Jan Gustafsson - Initial contribution
 * @author Pauli Anttila - Thing actions, raw deviceLabel mutations, and Thing properties
 */
@NonNullByDefault
public class VerisureSmartLockThingHandler extends VerisureThingHandler<VerisureSmartLocksDTO> {

    public static final Set<ThingTypeUID> SUPPORTED_THING_TYPES = Set.of(THING_TYPE_SMARTLOCK);

    private static final int REFRESH_DELAY_SECONDS = 10;
    private static final Set<String> VOLUMES = Set.of("SILENCE", "LOW", "HIGH");
    private static final Set<String> VOICE_LEVELS = Set.of("ESSENTIAL", "NORMAL");

    public VerisureSmartLockThingHandler(Thing thing) {
        super(thing);
    }

    @Override
    public Collection<Class<? extends ThingHandlerService>> getServices() {
        return Set.of(VerisureSmartLockActions.class);
    }

    @Override
    public void handleCommand(ChannelUID channelUID, Command command) {
        logger.debug("handleCommand, channel: {}, command: {}", channelUID, command);
        if (command instanceof RefreshType) {
            super.handleCommand(channelUID, command);
            return;
        }
        switch (channelUID.getId()) {
            case CHANNEL_SMARTLOCK_STATUS:
                if (command == OnOffType.ON) {
                    scheduler.execute(() -> lock(null));
                } else if (command == OnOffType.OFF) {
                    scheduler.execute(() -> unlock(null));
                } else {
                    logger.warn("Unsupported command {} for SmartLock status", command);
                }
                break;
            case CHANNEL_AUTO_RELOCK:
                scheduler.execute(() -> handleAutoRelock(command));
                break;
            case CHANNEL_SMARTLOCK_VOLUME:
                scheduler.execute(() -> handleSmartLockVolumeAndVoiceLevel(command, true));
                break;
            case CHANNEL_SMARTLOCK_VOICE_LEVEL:
                scheduler.execute(() -> handleSmartLockVolumeAndVoiceLevel(command, false));
                break;
            default:
                logger.warn("Unknown command! {}", command);
        }
    }

    public MutationResult lock(@Nullable String pinOverride) {
        return handleSmartLockState(true, pinOverride);
    }

    public MutationResult unlock(@Nullable String pinOverride) {
        return handleSmartLockState(false, pinOverride);
    }

    private MutationResult handleSmartLockState(boolean lock, @Nullable String pinOverride) {
        VerisureSession session = getSession();
        if (session == null) {
            return new MutationResult(false, "Bridge session is not initialized");
        }
        VerisureSmartLocksDTO smartLock = session.getVerisureThing(config.getDeviceId(), getVerisureThingClass());
        if (smartLock == null) {
            return new MutationResult(false, "SmartLock state not yet loaded from Verisure");
        }
        BigDecimal installationId = smartLock.getSiteId();
        boolean hasPinOverride = pinOverride != null && !pinOverride.isBlank();
        String pinCode = hasPinOverride && pinOverride != null ? pinOverride.trim()
                : session.getPinCode(installationId);
        if (pinCode == null || pinCode.isBlank()) {
            logger.warn("PIN code is not configured; cannot control SmartLock");
            return new MutationResult(false, "PIN code is not configured");
        }
        String deviceLabel = resolveDeviceLabel(smartLock);
        GraphQLOperation operation = lock ? VerisureGraphQL.doorLock(installationId.toString(), deviceLabel, pinCode)
                : VerisureGraphQL.doorUnlock(installationId.toString(), deviceLabel, pinCode);
        logger.debug("Sending SmartLock {} command for installation {} device {} (pinSource={})",
                operation.operationName(), installationId, deviceLabel, hasPinOverride ? "action" : "configured");
        MutationResult result = session.executeMutationWithResult(operation);
        logger.debug("SmartLock {} command for installation {} device {} completed: success={}, message={}",
                operation.operationName(), installationId, deviceLabel, result.success(), result.message());
        if (result.success()) {
            scheduleImmediateRefresh(REFRESH_DELAY_SECONDS);
        }
        return result;
    }

    private void handleAutoRelock(Command command) {
        if (command instanceof OnOffType onOff) {
            updateSmartLockConfiguration(onOff == OnOffType.ON, null, null);
        } else {
            logger.warn("Unknown command! {}", command);
        }
    }

    private void handleSmartLockVolumeAndVoiceLevel(Command command, boolean setVolume) {
        String setting = command.toString();
        if (setVolume) {
            if (!VOLUMES.contains(setting)) {
                logger.warn("Failed to change volume, setting not allowed {}", setting);
                return;
            }
            updateSmartLockConfiguration(null, null, setting);
        } else {
            if (!VOICE_LEVELS.contains(setting)) {
                logger.warn("Failed to change voice level, setting not allowed {}", setting);
                return;
            }
            updateSmartLockConfiguration(null, setting, null);
        }
    }

    private void updateSmartLockConfiguration(@Nullable Boolean autoLockEnabled, @Nullable String voiceLevel,
            @Nullable String volume) {
        VerisureSession session = getSession();
        if (session == null) {
            return;
        }
        VerisureSmartLocksDTO smartLock = session.getVerisureThing(config.getDeviceId(), getVerisureThingClass());
        if (smartLock == null) {
            return;
        }
        String deviceLabel = resolveDeviceLabel(smartLock);
        boolean ok = session.executeMutation(VerisureGraphQL.doorLockChangeConfig(smartLock.getSiteId().toString(),
                deviceLabel, autoLockEnabled, voiceLevel, volume));
        if (ok) {
            scheduleImmediateRefresh(REFRESH_DELAY_SECONDS);
        }
    }

    private String resolveDeviceLabel(VerisureSmartLocksDTO smartLock) {
        String raw = smartLock.getRawDeviceLabel();
        if (raw != null && !raw.isBlank()) {
            return raw;
        }
        List<Doorlock> doorLocks = smartLock.getData().getInstallation().getDoorlocks();
        if (doorLocks != null && !doorLocks.isEmpty()) {
            String label = doorLocks.get(0).getDevice().getDeviceLabel();
            if (label != null && !label.isBlank()) {
                return label;
            }
        }
        return config.getDeviceId();
    }

    @Override
    public Class<VerisureSmartLocksDTO> getVerisureThingClass() {
        return VerisureSmartLocksDTO.class;
    }

    @Override
    public void update(VerisureSmartLocksDTO thing) {
        updateSmartLockState(thing);
        updateCommonProperties(thing);
        updateStatus(ThingStatus.ONLINE);
    }

    private void updateSmartLockState(VerisureSmartLocksDTO smartLocksJSON) {
        List<Doorlock> doorLockList = smartLocksJSON.getData().getInstallation().getDoorlocks();
        if (doorLockList != null && !doorLockList.isEmpty()) {
            Doorlock doorlock = doorLockList.get(0);
            String smartLockStatus = doorlock.getCurrentLockState();
            Configuration smartLockJSON = smartLocksJSON.getConfiguration();
            if (smartLockStatus != null) {
                getThing().getChannels().stream().map(Channel::getUID)
                        .filter(channelUID -> isLinked(channelUID) && !CHANNEL_TIMESTAMP.equals(channelUID.getId())
                                && !CHANNEL_INSTALLATION_ID.equals(channelUID.getId())
                                && !CHANNEL_INSTALLATION_NAME.equals(channelUID.getId()))
                        .forEach(channelUID -> {
                            State state = getValue(channelUID.getId(), doorlock, smartLockStatus, smartLockJSON,
                                    smartLocksJSON);
                            updateState(channelUID, state);
                        });
                updateTimeStamp(doorlock.getEventTime());
                updateInstallationChannels(smartLocksJSON);
            } else {
                logger.debug("Smart lock status is null");
            }
        } else {
            logger.debug("DoorLock list is empty!");
        }
    }

    public State getValue(String channelId, Doorlock doorlock, String smartLockStatus,
            @Nullable Configuration smartLockJSON, VerisureSmartLocksDTO smartLocksJSON) {
        switch (channelId) {
            case CHANNEL_BATTERY_STATUS:
                return OnOffType.from(VerisureBatteryStatusDTO.isLowBattery(smartLocksJSON.getBatteryStatus()));
            case CHANNEL_BATTERY_LEVEL:
                Integer batteryLevel = smartLocksJSON.getBatteryLevel();
                return batteryLevel != null ? new DecimalType(batteryLevel) : UnDefType.UNDEF;
            case CHANNEL_SMARTLOCK_STATUS:
                if ("LOCKED".equals(smartLockStatus)) {
                    return OnOffType.ON;
                } else if ("UNLOCKED".equals(smartLockStatus)) {
                    return OnOffType.OFF;
                } else if ("PENDING".equals(smartLockStatus)) {
                    logger.debug("Issuing another immediate refresh since SmartLock status is still PENDING");
                    this.scheduleImmediateRefresh(REFRESH_DELAY_SECONDS);
                }
                break;
            case CHANNEL_CHANGED_BY_USER:
                String user = doorlock.getUserString();
                return user != null ? new StringType(user) : UnDefType.NULL;
            case CHANNEL_CHANGED_VIA:
                String method = doorlock.getMethod();
                return method != null ? new StringType(method) : UnDefType.NULL;
            case CHANNEL_MOTOR_JAM:
                Boolean motorJam = doorlock.getMotorJam();
                return motorJam != null ? OnOffType.from(motorJam) : UnDefType.UNDEF;
            case CHANNEL_LOCATION:
                String location = doorlock.getDevice().getArea();
                return location != null ? new StringType(location) : UnDefType.NULL;
            case CHANNEL_AUTO_RELOCK:
                Boolean autoLockEnabled = smartLockJSON != null ? smartLockJSON.getAutoLockEnabled() : null;
                return autoLockEnabled != null ? OnOffType.from(autoLockEnabled) : UnDefType.NULL;
            case CHANNEL_SMARTLOCK_VOLUME:
                String volume = smartLockJSON != null ? smartLockJSON.getVolume() : null;
                return volume != null ? new StringType(volume) : UnDefType.NULL;
            case CHANNEL_SMARTLOCK_VOICE_LEVEL:
                String voiceLevel = smartLockJSON != null ? smartLockJSON.getVoiceLevel() : null;
                return voiceLevel != null ? new StringType(voiceLevel) : UnDefType.NULL;
        }
        return UnDefType.UNDEF;
    }

    @Override
    public void updateTriggerChannel(String event) {
        logger.debug("SmartLockThingHandler trigger event {}", event);
        triggerChannel(CHANNEL_SMARTLOCK_TRIGGER_CHANNEL, event);
    }
}
