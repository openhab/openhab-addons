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
package org.openhab.binding.ocpp.internal.transport;

import java.time.ZoneOffset;
import java.time.ZonedDateTime;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;

import eu.chargetime.ocpp.model.core.ChargingProfile;
import eu.chargetime.ocpp.model.core.ChargingProfileKindType;
import eu.chargetime.ocpp.model.core.ChargingProfilePurposeType;
import eu.chargetime.ocpp.model.core.ChargingRateUnitType;
import eu.chargetime.ocpp.model.core.ChargingSchedule;
import eu.chargetime.ocpp.model.core.ChargingSchedulePeriod;
import eu.chargetime.ocpp.model.smartcharging.ClearChargingProfileRequest;
import eu.chargetime.ocpp.model.smartcharging.SetChargingProfileRequest;

/**
 * Builds a SetChargingProfile request that caps a connector to a fixed current.
 *
 * @author Stamate Viorel - Initial contribution
 */
@NonNullByDefault
public final class ChargingProfileBuilder {

    static final int TX_DEFAULT_SUFFIX = 1;
    static final int TX_PROFILE_SUFFIX = 2;
    private static final int CHARGE_POINT_MAX_PROFILE_ID = 3;
    private static final long ABSOLUTE_START_LEAD_SECONDS = 60;
    private static final int PROFILE_ID_STRIDE = 10;
    private static final int STACK_LEVEL = 0;

    private ChargingProfileBuilder() {
    }

    public static SetChargingProfileRequest limit(int connectorId, ChargingRateUnitType unit, double value,
            @Nullable Integer numberPhases, boolean forceTxDefault, @Nullable Integer transactionId) {
        boolean useTxProfile = transactionId != null && !forceTxDefault;
        ChargingProfilePurposeType purpose = useTxProfile ? ChargingProfilePurposeType.TxProfile
                : ChargingProfilePurposeType.TxDefaultProfile;

        ChargingProfile profile = new ChargingProfile(profileId(connectorId, useTxProfile), STACK_LEVEL, purpose,
                ChargingProfileKindType.Relative, schedule(unit, value, numberPhases));
        if (useTxProfile) {
            profile.setTransactionId(transactionId);
        }
        return new SetChargingProfileRequest(connectorId, profile);
    }

    /** The cap for the whole charge point, which also bounds a running transaction on every connector. */
    public static SetChargingProfileRequest chargePointMaxLimit(ChargingRateUnitType unit, double value,
            @Nullable Integer numberPhases, ZonedDateTime now) {
        ChargingSchedule schedule = schedule(unit, value, numberPhases);
        // Absolute needs a startSchedule; set in the past so a charger clock running a little behind still applies it.
        schedule.setStartSchedule(
                now.withZoneSameInstant(ZoneOffset.UTC).withNano(0).minusSeconds(ABSOLUTE_START_LEAD_SECONDS));
        ChargingProfile profile = new ChargingProfile(CHARGE_POINT_MAX_PROFILE_ID, STACK_LEVEL,
                ChargingProfilePurposeType.ChargePointMaxProfile, ChargingProfileKindType.Absolute, schedule);
        return new SetChargingProfileRequest(0, profile);
    }

    /**
     * The limit as it goes on the wire: OCPP 1.6 allows one decimal in a schedule period limit.
     */
    public static double wireLimit(double value) {
        return Double.isNaN(value) ? value : Math.round(value * 10) / 10.0;
    }

    private static ChargingSchedule schedule(ChargingRateUnitType unit, double value, @Nullable Integer numberPhases) {
        ChargingSchedulePeriod period = new ChargingSchedulePeriod(0, wireLimit(value));
        if (numberPhases != null) {
            period.setNumberPhases(numberPhases);
        }
        return new ChargingSchedule(unit, new ChargingSchedulePeriod[] { period });
    }

    /** Removes this binding's cap from a connector, by connector and stack level. */
    public static ClearChargingProfileRequest clearLimit(int connectorId) {
        ClearChargingProfileRequest request = new ClearChargingProfileRequest();
        request.setConnectorId(connectorId);
        request.setStackLevel(STACK_LEVEL);
        return request;
    }

    /** Only the binding's TxDefaultProfile, so a transaction's own cap stays. */
    public static ClearChargingProfileRequest clearDefaultLimit(int connectorId) {
        ClearChargingProfileRequest request = clearLimit(connectorId);
        request.setChargingProfilePurpose(ChargingProfilePurposeType.TxDefaultProfile);
        return request;
    }

    public static ClearChargingProfileRequest clearChargePointMaxLimit() {
        ClearChargingProfileRequest request = clearLimit(0);
        request.setChargingProfilePurpose(ChargingProfilePurposeType.ChargePointMaxProfile);
        return request;
    }

    static int profileId(int connectorId, boolean txProfile) {
        return connectorId * PROFILE_ID_STRIDE + (txProfile ? TX_PROFILE_SUFFIX : TX_DEFAULT_SUFFIX);
    }
}
