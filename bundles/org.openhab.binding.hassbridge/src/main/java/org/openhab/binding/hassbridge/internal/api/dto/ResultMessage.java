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
package org.openhab.binding.hassbridge.internal.api.dto;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;

import com.google.gson.JsonElement;

/**
 * The {@link ResultMessage} DTO represents an incoming {@code result} frame, sent by Home Assistant in
 * response to a command previously sent by openHAB (e.g. {@code openhab_bridge/get_entities}).
 *
 * @author Jimmy Tanagra - Initial contribution
 */
@NonNullByDefault
public class ResultMessage {

    public @Nullable Integer id;
    public boolean success;
    public @Nullable JsonElement result;
    public @Nullable ResultError error;

    public static class ResultError {
        public @Nullable String code;
        public @Nullable String message;
    }
}
