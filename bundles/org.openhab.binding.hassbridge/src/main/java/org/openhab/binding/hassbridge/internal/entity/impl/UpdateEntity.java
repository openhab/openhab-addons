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
import org.openhab.binding.hassbridge.internal.ItemType;
import org.openhab.binding.hassbridge.internal.api.dto.EntityState;
import org.openhab.binding.hassbridge.internal.entity.ChannelSpec;
import org.openhab.binding.hassbridge.internal.entity.EntityContext;
import org.openhab.binding.hassbridge.internal.entity.EntityType;
import org.openhab.binding.hassbridge.internal.entity.ParsedData;
import org.openhab.binding.hassbridge.internal.entity.util.ChannelSpecsBuilder;
import org.openhab.binding.hassbridge.internal.entity.util.StateMapBuilder;

/**
 * The {@link UpdateEntity} class represents an update entity type in the Home Assistant binding.
 * Maps software or firmware update availability to openHAB Contact and String channels.
 *
 * @author Jimmy Tanagra - Initial contribution
 */
@NonNullByDefault
public class UpdateEntity implements EntityType {

    @Override
    public String getType() {
        return "update";
    }

    @Override
    public List<ChannelSpec> getChannelSpecs(EntityState entityState, EntityContext context) {
        return ChannelSpecsBuilder.create(entityState, context) //
                .addPrimaryChannel(ItemType.SWITCH) //
                .addAttr("installed_version", ItemType.STRING) //
                .addAttr("latest_version", ItemType.STRING) //
                .build();
    }

    @Override
    public Map<String, ParsedData> parseState(EntityState entityState, EntityContext context) {
        return StateMapBuilder.create(entityState, context) //
                .putPrimaryOnOffState() //
                .putString("installed_version") //
                .putString("latest_version") //
                .build();
    }
}
