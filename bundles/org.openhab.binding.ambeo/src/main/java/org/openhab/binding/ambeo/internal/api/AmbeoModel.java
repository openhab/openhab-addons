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
package org.openhab.binding.ambeo.internal.api;

import static org.openhab.binding.ambeo.internal.api.AmbeoApiConstants.*;

import java.util.Arrays;
import java.util.List;
import java.util.Optional;

import org.eclipse.jdt.annotation.NonNullByDefault;

/**
 * The supported AMBEO soundbar models.
 * <p>
 * The Max runs the "espresso" platform, while the Plus and the Mini share the "popcorn" platform; the platforms use
 * different data paths for inputs, playback and standby.
 *
 * @author Alex Goll - Initial contribution
 */
@NonNullByDefault
public enum AmbeoModel {
    MAX(PRODUCT_NAME_MAX, true, true, 2),
    PLUS(PRODUCT_NAME_PLUS, false, true, 1),
    MINI(PRODUCT_NAME_MINI, false, false, 1);

    private final String productName;
    private final boolean espresso;
    private final boolean standbySupported;
    private final int volumeStep;

    AmbeoModel(String productName, boolean espresso, boolean standbySupported, int volumeStep) {
        this.productName = productName;
        this.espresso = espresso;
        this.standbySupported = standbySupported;
        this.volumeStep = volumeStep;
    }

    public String getProductName() {
        return productName;
    }

    /**
     * @return whether the model runs the espresso platform (Max) instead of the popcorn platform (Plus, Mini)
     */
    public boolean isEspresso() {
        return espresso;
    }

    /**
     * The Mini probably accepts the same requests as the Plus, but this has not been verified on a device.
     *
     * @return whether the model can be put into standby and woken up through the API
     */
    public boolean supportsStandby() {
        return standbySupported;
    }

    /**
     * @return the volume step of one press on the remote control, in percent
     */
    public int getVolumeStep() {
        return volumeStep;
    }

    public String getCurrentSourcePath() {
        return espresso ? PATH_MAX_AUDIO_INPUT : PATH_POPCORN_SELECTED_INPUT;
    }

    public String getCurrentSourceType() {
        return espresso ? TYPE_I32 : TYPE_POPCORN_INPUT_ID;
    }

    /**
     * @return the data paths whose changes the binding subscribes to
     */
    public List<String> getEventPaths() {
        return List.of(PATH_VOLUME, PATH_MUTE, PATH_PLAYER_DATA, PATH_POWER_TARGET, getCurrentSourcePath());
    }

    public static Optional<AmbeoModel> fromProductName(String productName) {
        return Arrays.stream(values()).filter(model -> model.productName.equals(productName)).findFirst();
    }
}
