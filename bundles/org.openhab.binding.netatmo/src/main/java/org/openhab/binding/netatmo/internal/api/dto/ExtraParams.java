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
package org.openhab.binding.netatmo.internal.api.dto;

import java.time.ZonedDateTime;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.function.Predicate;
import java.util.stream.Collectors;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.openhab.binding.netatmo.internal.api.data.EventType;
import org.openhab.binding.netatmo.internal.api.data.ModuleType;

/**
 * The {@link WebhookExtraParams} holds
 * extra data provided in a webhook event
 *
 * @author Gaël L'hopital - Initial contribution
 *
 */
@NonNullByDefault
public class ExtraParams {
    public int correlationId;
    public int sequenceId;
    public String source = "";
    public ModuleType deviceType = ModuleType.UNKNOWN;
    public EventType eventType = EventType.UNKNOWN;
    public @Nullable String mode;
    public String roomId = "";
    public @Nullable Double setpoint;
    public @Nullable Double temperature;
    public @Nullable String boilerStatus;
    public @Nullable List<Dashboard> modules;
    public @Nullable ZonedDateTime ts;

    public Set<String> getNAObjects() {
        Set<String> result = new LinkedHashSet<>();
        result.add(roomId);
        List<Dashboard> localModules = modules;
        if (localModules != null) {
            localModules.forEach(module -> result.add(module.getId()));
        }
        return result.stream().filter(Predicate.not(String::isBlank)).collect(Collectors.toSet());
    }

    public @Nullable Dashboard getDashboard(String id) {
        List<Dashboard> localModules = modules;
        return localModules == null ? null
                : localModules.stream().filter(module -> id.equals(module.getId())).findFirst().orElse(null);
    }
}
