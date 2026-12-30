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
package org.openhab.binding.tedee.internal.configuration;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.openhab.binding.tedee.internal.TedeeBindingConstants;

/**
 * 
 * Configuration for a Tedee lock.
 *
 * @author Alex Goll - Initial contribution
 */
@NonNullByDefault
public class TedeeLockConfiguration {

    public int deviceId;

    public int pollInterval = 300;

    /** The action sent when the {@code lock} channel receives {@code OFF}. */
    public String unlockMode = TedeeBindingConstants.ACTION_UNLOCK;
}
