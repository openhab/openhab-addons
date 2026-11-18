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

import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArraySet;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.openhab.core.common.registry.ProviderChangeListener;
import org.openhab.core.items.Item;
import org.openhab.core.items.ItemProvider;
import org.openhab.core.types.CommandDescription;
import org.openhab.core.types.CommandDescriptionProvider;
import org.openhab.core.types.StateDescriptionFragment;
import org.openhab.core.types.StateDescriptionFragmentProvider;

/**
 * Provides a set of test items together with their state and command descriptions, so they reach the
 * interpreter through openHAB's real {@link org.openhab.core.items.ItemRegistry} and description services.
 *
 * @author Florian Hotze - Initial contribution
 */
@NonNullByDefault
public class TestItemProvider implements ItemProvider, StateDescriptionFragmentProvider, CommandDescriptionProvider {

    static final String[] SERVICE_INTERFACES = { ItemProvider.class.getName(),
            StateDescriptionFragmentProvider.class.getName(), CommandDescriptionProvider.class.getName() };

    private final Map<String, Item> items = new LinkedHashMap<>();
    private final Map<String, StateDescriptionFragment> stateDescriptions = new HashMap<>();
    private final Map<String, CommandDescription> commandDescriptions = new HashMap<>();
    private final Set<ProviderChangeListener<Item>> listeners = new CopyOnWriteArraySet<>();

    public TestItemProvider add(Item item) {
        items.put(item.getName(), item);
        listeners.forEach(listener -> listener.added(this, item));
        return this;
    }

    /**
     * Removes the item and notifies the item registry, as a provider would on a configuration change.
     */
    public void remove(String itemName) {
        Item item = items.remove(itemName);
        if (item != null) {
            listeners.forEach(listener -> listener.removed(this, item));
        }
    }

    public TestItemProvider withStateDescription(String itemName, StateDescriptionFragment fragment) {
        stateDescriptions.put(itemName, fragment);
        return this;
    }

    public TestItemProvider withCommandDescription(String itemName, CommandDescription description) {
        commandDescriptions.put(itemName, description);
        return this;
    }

    public Collection<String> getItemNames() {
        return items.keySet();
    }

    @Override
    public Collection<Item> getAll() {
        return List.copyOf(items.values());
    }

    @Override
    public void addProviderChangeListener(ProviderChangeListener<Item> listener) {
        listeners.add(listener);
    }

    @Override
    public void removeProviderChangeListener(ProviderChangeListener<Item> listener) {
        listeners.remove(listener);
    }

    @Override
    public @Nullable StateDescriptionFragment getStateDescriptionFragment(String itemName, @Nullable Locale locale) {
        return stateDescriptions.get(itemName);
    }

    @Override
    public Integer getRank() {
        return 0;
    }

    @Override
    public @Nullable CommandDescription getCommandDescription(String itemName, @Nullable Locale locale) {
        return commandDescriptions.get(itemName);
    }
}
