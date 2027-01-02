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
package org.openhab.binding.immich.internal.config;

import org.eclipse.jdt.annotation.NonNullByDefault;

/**
 * Configuration for an Immich album slideshow thing.
 *
 * @author Zachary Christiansen - Initial contribution
 */
@NonNullByDefault
public class ImmichAlbumConfiguration {

    public String albumId = "";
    public int slideshowInterval = 20;
    public boolean shuffle = false;
}
