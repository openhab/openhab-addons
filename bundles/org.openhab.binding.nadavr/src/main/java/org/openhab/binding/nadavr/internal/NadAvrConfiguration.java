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
package org.openhab.binding.nadavr.internal;

import org.eclipse.jdt.annotation.NonNullByDefault;

/**
 * The {@link NadAvrConfiguration} class contains fields mapping thing configuration parameters.
 *
 * @author Dave J Schoepel - Initial contribution
 */
@NonNullByDefault
public class NadAvrConfiguration {

    public int refreshInterval = 0;

    public String ipAddress = "";

    public int telnetPort = 23;

    public int zoneCount = 1;

    public boolean enableTunerSupport = false;

    public boolean enablePresetNames = false;

    public String presetNamesFilePath = "";

    @Override
    public String toString() {
        return "NadAvrConfiguration [ipAddress=" + ipAddress + ", telnetPort=" + telnetPort + ", refreshInterval="
                + refreshInterval + ", zoneCount=" + zoneCount + ", enableTunerSupport=" + enableTunerSupport
                + ", enablePresetNames=" + enablePresetNames + ", presetNamesFilePath=" + presetNamesFilePath + "]";
    }
}
