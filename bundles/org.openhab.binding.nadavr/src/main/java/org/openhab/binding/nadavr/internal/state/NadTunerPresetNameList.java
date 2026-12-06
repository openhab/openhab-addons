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
package org.openhab.binding.nadavr.internal.state;

import java.util.Arrays;
import java.util.List;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.openhab.binding.nadavr.internal.nadcp.NadCommand;

/**
 * The {@link NadTunerPresetNameList} holds the default tuner preset names "P01" to "P40", used when a preset has no
 * name in the user's preset file.
 *
 * @author Dave J Schoepel - Initial contribution
 */
@NonNullByDefault
public final class NadTunerPresetNameList {

    private static final List<String> PRESET_NAMES = Arrays.stream(NadCommand.DefaultPresetNames.values())
            .map(Enum::name).toList();

    private NadTunerPresetNameList() {
    }

    public static int size() {
        return PRESET_NAMES.size();
    }

    /**
     * @param index zero-based preset index
     * @return the default name of the preset
     */
    public static String getTunerPresetName(int index) {
        return PRESET_NAMES.get(index);
    }
}
