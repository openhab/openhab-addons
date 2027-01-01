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
package org.openhab.binding.worxlandroid.internal.protocol;

import java.time.ZoneId;
import java.util.List;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.openhab.binding.worxlandroid.internal.api.dto.ProductItemStatus;
import org.openhab.binding.worxlandroid.internal.cloud.CloudType;
import org.openhab.binding.worxlandroid.internal.codes.WorxLandroidActionCodes;
import org.openhab.binding.worxlandroid.internal.model.MowerSnapshot;
import org.openhab.binding.worxlandroid.internal.model.ScheduleModel;

import com.google.gson.JsonObject;

/**
 * Abstraction for decoding Positec telemetry payloads and encoding MQTT commands per protocol version.
 *
 * @author Pauli Anttila - Initial contribution
 */
@NonNullByDefault
public interface ProtocolCodec {

    MowerSnapshot decodeFromRest(ProductItemStatus product, CloudType cloudType, ZoneId fallbackZone,
            @Nullable MowerSnapshot previous);

    MowerSnapshot decodeFromMqtt(JsonObject payload, MowerSnapshot previous, CloudType cloudType);

    String encodeAction(WorxLandroidActionCodes action);

    String encodeLock(boolean locked);

    String encodeRainDelay(int minutes);

    String encodeTorque(int torque);

    String encodePartyMode(boolean enabled);

    String encodeOneTimeSchedule(boolean edgecut, int durationMinutes);

    String encodeEdgeCut();

    String encodeSchedule(ScheduleModel schedule, boolean twoSlotsSupported);

    String encodeZones(List<Integer> zoneMeters);

    String encodeZoneAllocations(List<Integer> allocations);

    String encodeAcs(boolean enabled);

    String encodeOffLimits(boolean enabled, boolean shortcut);

    String encodePositionLight(boolean enabled);

    String encodeCuttingHeight(int heightMm);
}
