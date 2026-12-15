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
package org.openhab.binding.hassbridge.internal.entity.impl;

import org.eclipse.jdt.annotation.NonNullByDefault;

/**
 * The {@link InputButtonEntity} class exposes Home Assistant input buttons as openHAB trigger channels.
 *
 * @author Jimmy Tanagra - Initial contribution
 */
@NonNullByDefault
public class InputButtonEntity extends EventEntity {

    @Override
    public String getType() {
        return "input_button";
    }
}
