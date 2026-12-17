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

import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.openhab.binding.hassbridge.internal.ItemType;
import org.openhab.binding.hassbridge.internal.api.dto.EntityState;
import org.openhab.binding.hassbridge.internal.api.dto.ServiceCall;
import org.openhab.binding.hassbridge.internal.entity.ChannelSpec;
import org.openhab.binding.hassbridge.internal.entity.EntityContext;
import org.openhab.binding.hassbridge.internal.entity.EntityType;
import org.openhab.binding.hassbridge.internal.entity.ParsedData;
import org.openhab.binding.hassbridge.internal.entity.util.ChannelSpecsBuilder;
import org.openhab.binding.hassbridge.internal.entity.util.CommandMapper;
import org.openhab.binding.hassbridge.internal.entity.util.StateMapBuilder;
import org.openhab.core.types.Command;

/**
 * The {@link RadioFrequencyEntity} class represents a {@code radio_frequency} entity type in Home Assistant.
 * It provides channels for state monitoring, operating frequency, RF protocol metadata, and sending raw RF payload
 * commands.
 *
 * @author Jimmy Tanagra - Initial contribution
 */
@NonNullByDefault
public class RadioFrequencyEntity implements EntityType {

    @Override
    public String getType() {
        return "radio_frequency";
    }

    @Override
    public List<ChannelSpec> getChannelSpecs(EntityState entityState, EntityContext context) {
        return ChannelSpecsBuilder.create(entityState, context) //
                .addPrimaryChannel(ItemType.DATETIME) //
                .add("send_command", ItemType.STRING) //
                .addAttr("frequency", ItemType.number("Frequency")) //
                .addAttr("protocol", ItemType.STRING) //
                .build();
    }

    @Override
    public Map<String, ParsedData> parseState(EntityState entityState, EntityContext context) {
        return StateMapBuilder.create(entityState, context) //
                .putPrimaryDateTimeState() //
                .putDecimal("frequency") //
                .putString("protocol") //
                .build();
    }

    @Override
    public Optional<ServiceCall> toServiceCall(String entityId, String attribute, Command command,
            @Nullable EntityState entityState, EntityContext context) {
        return switch (attribute) {
            case "send_command" ->
                CommandMapper.onString(command, "radio_frequency", "send_command", "command", entityId);
            default -> Optional.empty();
        };
    }
}
