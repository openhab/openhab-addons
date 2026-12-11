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
package org.openhab.binding.hassbridge.internal.entity;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.is;

import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.openhab.binding.hassbridge.internal.ItemType;
import org.openhab.binding.hassbridge.internal.api.dto.EntityState;
import org.openhab.binding.hassbridge.internal.entity.impl.InputButtonEntity;
import org.openhab.core.library.types.StringType;
import org.openhab.core.thing.type.ChannelKind;

/**
 * Tests discovery and event dispatch for Home Assistant input button entities.
 *
 * @author Jimmy Tanagra - Initial contribution
 */
@DisplayName("Input button entity contracts")
class InputButtonEntityTest extends AbstractEntityTest {

    private static final String ENTITY_ID = "input_button.notify";
    private static final String PRESSED_AT = "2026-12-11T10:00:00+00:00";

    private final InputButtonEntity entity = new InputButtonEntity();
    private final EntityContext context = new EntityContext(mockBridgeForEntity(entity), attr -> true, null);
    private final EntityState state = new EntityState(ENTITY_ID, PRESSED_AT, Map.of());

    @Test
    @DisplayName("resolves input_button domain to its own entity type")
    void registersEntityType() {
        assertThat(new EntityTypeRegistry().getByType("input_button").getType(), is("input_button"));
    }

    @Test
    @DisplayName("discovers a primary String trigger channel")
    void discoversTriggerChannel() {
        List<ChannelSpec> specs = entity.getChannelSpecs(state, context);

        assertThat(specs, hasSize(1));
        assertThat(specs.get(0).attribute(), is(EntityType.PRIMARY_ATTR));
        assertThat(specs.get(0).itemType(), is(ItemType.STRING));
        assertThat(specs.get(0).kind(), is(ChannelKind.TRIGGER));
    }

    @Test
    @DisplayName("dispatches the last-pressed timestamp as the trigger payload")
    void dispatchesPressedTimestamp() {
        assertThat(entity.parseState(state, context).get(EntityType.PRIMARY_ATTR),
                is(new ParsedData.StateData(new StringType(PRESSED_AT))));
    }
}
