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

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.openhab.binding.hassbridge.internal.api.dto.EntityState;
import org.openhab.binding.hassbridge.internal.entity.ChannelSpec;
import org.openhab.binding.hassbridge.internal.entity.EntityContext;
import org.openhab.binding.hassbridge.internal.entity.EntityType;
import org.openhab.binding.hassbridge.internal.entity.ParsedData;
import org.openhab.binding.hassbridge.internal.entity.util.ChannelSpecsBuilder;
import org.openhab.binding.hassbridge.internal.entity.util.StateMapBuilder;
import org.openhab.core.thing.type.AutoUpdatePolicy;
import org.openhab.core.types.StateDescriptionFragment;
import org.openhab.core.types.StateDescriptionFragmentBuilder;

/**
 * The {@link BinarySensorEntity} class represents a binary sensor entity type in the Home Assistant binding.
 * It provides methods to build channels and update states specific to binary sensors.
 *
 * @author Jimmy Tanagra - Initial contribution
 */
@NonNullByDefault
public class BinarySensorEntity implements EntityType {

    @Override
    public String getType() {
        return "binary_sensor";
    }

    @Override
    public boolean appendsDomainToLabel() {
        return false;
    }

    @Override
    public List<ChannelSpec> getChannelSpecs(EntityState entityState, EntityContext context) {
        // We want to infer the primary channel since it can be a Switch or Contact depending on the device_class
        return ChannelSpecsBuilder.create(entityState, context) //
                .addPrimaryInferredChannel(AutoUpdatePolicy.VETO) //
                .build();
    }

    @Override
    public @Nullable StateDescriptionFragment getStateDescriptionFragment(EntityState entityState, String attribute,
            EntityContext context) {
        return StateDescriptionFragmentBuilder.create().withReadOnly(true).build();
    }

    @Override
    public Map<String, ParsedData> parseState(EntityState entityState, EntityContext context) {
        return StateMapBuilder.create(entityState, context) //
                .putPrimaryInferredState() //
                .build();
    }
}
