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

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;

/**
 * An audio input of the soundbar.
 *
 * @param id the input ID as reported by the device's current input
 * @param label the name shown to the user
 * @param path the data path that activates the input (Plus and Mini only)
 * @param selectable whether the input can be selected; streaming sources such as AirPlay can only be started from
 *            the sending device
 *
 * @author Alex Goll - Initial contribution
 */
@NonNullByDefault
public record AmbeoSource(String id, String label, @Nullable String path, boolean selectable) {
}
