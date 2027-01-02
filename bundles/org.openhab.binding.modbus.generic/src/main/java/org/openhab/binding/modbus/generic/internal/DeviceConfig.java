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
package org.openhab.binding.modbus.generic.internal;

import java.math.BigDecimal;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;

/**
 * Configuration of a {@code modbus:generic} Thing. Parameter names follow the Home Assistant Modbus integration in
 * camelCase where an equivalent exists.
 *
 * @author Robert Danzmayr - Initial contribution
 */
@NonNullByDefault
public class DeviceConfig {
    /** Unit id; null means the id of the bridge. */
    public @Nullable Integer slave;
    /** Default poll interval in seconds, 0 polls only on a refresh command. */
    public BigDecimal scanInterval = BigDecimal.valueOf(30);
    /** 0: addresses are protocol addresses, 1: addresses are 1-based register numbers. */
    public int addressing = 0;
    public String swap = "none";
    public String blocks = "auto";
    public int maxBlockRegisters = 120;
    public int maxGap = 0;
    public int maxTries = 3;
    /** Null means {@link #maxTries}. */
    public @Nullable Integer writeMaxTries;
    /** Write single registers and coils with the functions for several (15 and 16). */
    public boolean writeMultiple = false;
    /** Seconds after which an unchanged value is posted again, 0 posts the result of every poll. */
    public BigDecimal updateUnchangedInterval = BigDecimal.valueOf(600);
}
