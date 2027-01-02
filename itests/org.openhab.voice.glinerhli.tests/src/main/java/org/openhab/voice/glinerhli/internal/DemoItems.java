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
package org.openhab.voice.glinerhli.internal;

import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.List;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.openhab.core.items.GenericItem;
import org.openhab.core.items.Item;
import org.openhab.core.items.ItemBuilderFactory;
import org.openhab.core.items.dto.GroupItemDTO;
import org.openhab.core.items.dto.ItemDTOMapper;
import org.openhab.core.types.CommandDescriptionBuilder;
import org.openhab.core.types.CommandOption;
import org.openhab.core.types.State;
import org.openhab.core.types.StateDescriptionFragmentBuilder;
import org.openhab.core.types.StateOption;
import org.openhab.core.types.TypeParser;

import com.google.gson.Gson;

/**
 * Loads the {@code /demo-items.json} snapshot of {@code demo.openhab.org} (items, states, semantic tags, and
 * state/command descriptions) into a {@link TestItemProvider}.
 *
 * @author Florian Hotze - Initial contribution
 */
@NonNullByDefault
final class DemoItems {

    /**
     * An item of the REST API's enriched item list, limited to the members of the snapshot. It extends core's
     * {@link GroupItemDTO} rather than using {@code EnrichedItemDTO}, which would add the REST bundle and its JAX-RS
     * dependencies to the test runtime.
     */
    private static class DemoItemDTO extends GroupItemDTO {
        @Nullable
        String state;
        @Nullable
        StateDescriptionDTO stateDescription;
        @Nullable
        CommandDescriptionDTO commandDescription;
    }

    private record StateDescriptionDTO(@Nullable String pattern, @Nullable List<StateOptionDTO> options) {
    }

    private record StateOptionDTO(String value, @Nullable String label) {
    }

    private record CommandDescriptionDTO(@Nullable List<CommandOptionDTO> commandOptions) {
    }

    private record CommandOptionDTO(String command, @Nullable String label) {
    }

    private DemoItems() {
    }

    static TestItemProvider load(ItemBuilderFactory itemBuilderFactory) throws IOException {
        TestItemProvider provider = new TestItemProvider();
        try (InputStream is = DemoItems.class.getResourceAsStream("/demo-items.json")) {
            if (is == null) {
                throw new IOException("Missing /demo-items.json resource");
            }
            DemoItemDTO[] dtos = new Gson().fromJson(new InputStreamReader(is, StandardCharsets.UTF_8),
                    DemoItemDTO[].class);
            for (DemoItemDTO dto : dtos) {
                addItem(provider, dto, itemBuilderFactory);
            }
        }
        return provider;
    }

    private static void addItem(TestItemProvider provider, DemoItemDTO dto, ItemBuilderFactory itemBuilderFactory)
            throws IOException {
        // Maps the group base item and function (e.g. AND, OR, SUM) as openHAB does for managed items
        Item item = ItemDTOMapper.map(dto, itemBuilderFactory);
        if (!(item instanceof GenericItem genericItem)) {
            throw new IOException("Cannot create item '" + dto.name + "' of type '" + dto.type + "'");
        }
        String rawState = dto.state;
        if (rawState != null && !"NULL".equals(rawState) && !"UNDEF".equals(rawState)) {
            State state = TypeParser.parseState(genericItem.getAcceptedDataTypes(), rawState);
            if (state != null) {
                genericItem.setState(state);
            }
        }
        provider.add(genericItem);

        StateDescriptionDTO stateDescription = dto.stateDescription;
        if (stateDescription != null) {
            StateDescriptionFragmentBuilder builder = StateDescriptionFragmentBuilder.create();
            String pattern = stateDescription.pattern();
            if (pattern != null && !pattern.isEmpty()) {
                builder.withPattern(pattern);
            }
            List<StateOptionDTO> options = stateDescription.options();
            builder.withOptions(options == null ? List.of()
                    : options.stream().map(o -> new StateOption(o.value(), emptyToNull(o.label()))).toList());
            provider.withStateDescription(dto.name, builder.build());
        }
        CommandDescriptionDTO commandDescription = dto.commandDescription;
        if (commandDescription != null) {
            CommandDescriptionBuilder builder = CommandDescriptionBuilder.create();
            List<CommandOptionDTO> options = commandDescription.commandOptions();
            if (options != null) {
                options.forEach(o -> builder.withCommandOption(new CommandOption(o.command(), emptyToNull(o.label()))));
            }
            provider.withCommandDescription(dto.name, builder.build());
        }
    }

    private static @Nullable String emptyToNull(@Nullable String text) {
        return text == null || text.isEmpty() ? null : text;
    }
}
