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

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.openhab.core.events.Event;
import org.openhab.core.events.EventPublisher;
import org.openhab.core.items.events.ItemCommandEvent;

/**
 * Forwards events to openHAB's real {@link EventPublisher} while recording them synchronously, so tests can assert
 * exactly which commands an interpreter posted.
 *
 * @author Florian Hotze - Initial contribution
 */
@NonNullByDefault
public class RecordingEventPublisher implements EventPublisher {

    private final EventPublisher delegate;
    private final List<Event> events = new CopyOnWriteArrayList<>();

    public RecordingEventPublisher(EventPublisher delegate) {
        this.delegate = delegate;
    }

    @Override
    public void post(Event event) {
        events.add(event);
        delegate.post(event);
    }

    public List<ItemCommandEvent> getCommandEvents() {
        return events.stream().filter(ItemCommandEvent.class::isInstance).map(ItemCommandEvent.class::cast).toList();
    }

    public void clear() {
        events.clear();
    }
}
