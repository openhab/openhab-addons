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
package org.openhab.binding.amazonechocontrol.internal.types;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;

/**
 * The {@link Announcement} encapsulates the information for an announcement command via the
 * {@link org.openhab.binding.amazonechocontrol.internal.AmazonEchoControlBindingConstants#CHANNEL_ANNOUNCEMENT}
 * channel.
 *
 * @author Jan N. Klug - Initial contribution
 */
@NonNullByDefault
public class Announcement {
    public @Nullable Boolean sound;
    public @Nullable String title;
    public @Nullable String body;
    public @Nullable String speak;
    public @Nullable Integer volume;
}
