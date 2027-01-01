/*
 * Copyright (c) 2010-2027 Contributors to the openHAB project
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
package org.openhab.io.neeo.internal.servletservices;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import java.io.BufferedReader;
import java.io.PrintWriter;
import java.io.StringReader;
import java.io.StringWriter;
import java.util.List;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jetty.client.HttpClient;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.EnumSource.Mode;
import org.mockito.ArgumentCaptor;
import org.openhab.core.events.Event;
import org.openhab.core.events.EventPublisher;
import org.openhab.core.items.ItemRegistry;
import org.openhab.core.items.events.ItemCommandEvent;
import org.openhab.core.library.items.StringItem;
import org.openhab.core.library.items.SwitchItem;
import org.openhab.core.library.types.OnOffType;
import org.openhab.core.library.types.StringType;
import org.openhab.core.thing.events.ChannelTriggeredEvent;
import org.openhab.io.neeo.internal.NeeoApi;
import org.openhab.io.neeo.internal.NeeoDeviceDefinitions;
import org.openhab.io.neeo.internal.ServiceContext;
import org.openhab.io.neeo.internal.models.ItemSubType;
import org.openhab.io.neeo.internal.models.NeeoCapabilityType;
import org.openhab.io.neeo.internal.models.NeeoDevice;
import org.openhab.io.neeo.internal.models.NeeoDeviceChannel;
import org.openhab.io.neeo.internal.models.NeeoDeviceChannelDirectory;
import org.openhab.io.neeo.internal.models.NeeoDeviceChannelDirectoryListItem;
import org.openhab.io.neeo.internal.models.NeeoDeviceChannelKind;
import org.openhab.io.neeo.internal.models.NeeoDeviceType;
import org.openhab.io.neeo.internal.models.NeeoThingUID;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

/**
 * Tests which commands are accepted from the brain
 *
 * @author Mark Herwege - Initial contribution
 */
@NonNullByDefault
class NeeoBrainServiceTest {

    private static final NeeoThingUID UID = new NeeoThingUID("mqtt:topic:tv");

    private final ServiceContext context = mock(ServiceContext.class);
    private final NeeoDeviceDefinitions definitions = mock(NeeoDeviceDefinitions.class);
    private final EventPublisher eventPublisher = mock(EventPublisher.class);
    private final HttpServletRequest request = mock(HttpServletRequest.class);
    private final HttpServletResponse response = mock(HttpServletResponse.class);

    @BeforeEach
    void setUp() throws Exception {
        final ItemRegistry itemRegistry = mock(ItemRegistry.class);
        when(itemRegistry.getItem("TV_Power")).thenReturn(new SwitchItem("TV_Power"));
        when(itemRegistry.getItem("TV_Source")).thenReturn(new StringItem("TV_Source"));
        when(itemRegistry.getItem("FrontDoor_Lock")).thenReturn(new SwitchItem("FrontDoor_Lock"));
        when(context.getItemRegistry()).thenReturn(itemRegistry);
        when(context.getDefinitions()).thenReturn(definitions);
        when(context.getEventPublisher()).thenReturn(eventPublisher);
        when(response.getWriter()).thenReturn(new PrintWriter(new StringWriter()));
    }

    private NeeoBrainService service(NeeoDeviceChannel... channels) {
        return service(NeeoDeviceType.parse("TV"), channels);
    }

    private NeeoBrainService service(NeeoDeviceType type, NeeoDeviceChannel... channels) {
        when(definitions.getDevice(UID))
                .thenReturn(new NeeoDevice(UID, 1, type, "openHAB", "TV", List.of(channels), null, null, null, null));
        return new NeeoBrainService(mock(NeeoApi.class), context, mock(HttpClient.class));
    }

    private static NeeoDeviceChannel channel(NeeoDeviceChannelKind kind, String name, NeeoCapabilityType type) {
        return new NeeoDeviceChannel(kind, name, 1, type, ItemSubType.NONE, name, "value", null);
    }

    private static NeeoDeviceChannel listChannel() {
        return new NeeoDeviceChannelDirectory(NeeoDeviceChannelKind.ITEM, "TV_Source", 1, NeeoCapabilityType.DIRECTORY,
                ItemSubType.NONE, "Source", null, null, new NeeoDeviceChannelDirectoryListItem[0]);
    }

    private void press(NeeoBrainService service, String name) throws Exception {
        service.handleGet(request,
                new String[] { "device", UID.getNeeoUID(), name, "none", "1", "button", "ON", "default" }, response);
    }

    private void choose(NeeoBrainService service, String name) throws Exception {
        when(request.getReader()).thenReturn(new BufferedReader(new StringReader("{\"actionIdentifier\": \"HDMI1\"}")));
        service.handlePost(request, new String[] { "device", UID.getNeeoUID(), name, "none", "1", "directory", "actor",
                "default", "action" }, response);
    }

    private Event getEvent() {
        final ArgumentCaptor<Event> event = ArgumentCaptor.forClass(Event.class);
        verify(eventPublisher).post(event.capture());
        return event.getValue();
    }

    @ParameterizedTest
    @EnumSource(value = NeeoCapabilityType.class, names = { "BUTTON", "SWITCH", "SLIDER" })
    void exposedItemIsCommanded(NeeoCapabilityType type) throws Exception {
        press(service(channel(NeeoDeviceChannelKind.ITEM, "TV_Power", type)), "TV_Power");

        final ItemCommandEvent event = assertInstanceOf(ItemCommandEvent.class, getEvent());
        assertEquals("TV_Power", event.getItemName());
        assertEquals(OnOffType.ON, event.getItemCommand());
    }

    @ParameterizedTest
    @EnumSource(value = NeeoCapabilityType.class, mode = Mode.EXCLUDE, names = { "BUTTON", "SWITCH", "SLIDER" })
    void itemThatIsNotExposedForCommandsIsIgnored(NeeoCapabilityType type) throws Exception {
        press(service(channel(NeeoDeviceChannelKind.ITEM, "TV_Power", type)), "TV_Power");

        verify(eventPublisher, never()).post(any());
    }

    @Test
    void itemOfAnotherDeviceIsIgnored() throws Exception {
        final NeeoBrainService service = service(
                channel(NeeoDeviceChannelKind.ITEM, "TV_Power", NeeoCapabilityType.BUTTON));
        press(service, "FrontDoor_Lock");
        choose(service, "FrontDoor_Lock");
        choose(service, "TV_Power");

        verify(eventPublisher, never()).post(any());
    }

    @Test
    void excludedDeviceIsIgnored() throws Exception {
        // the definition of a thing that isn't configured for the brain has its trigger channels as buttons
        final NeeoBrainService service = service(NeeoDeviceType.EXCLUDE,
                channel(NeeoDeviceChannelKind.TRIGGER, "movie", NeeoCapabilityType.BUTTON),
                channel(NeeoDeviceChannelKind.ITEM, "TV_Power", NeeoCapabilityType.BUTTON), listChannel());
        press(service, "movie");
        press(service, "TV_Power");
        choose(service, "TV_Source");

        verify(eventPublisher, never()).post(any());
    }

    @Test
    void triggerIsSent() throws Exception {
        press(service(channel(NeeoDeviceChannelKind.TRIGGER, "movie", NeeoCapabilityType.BUTTON)), "movie");

        final ChannelTriggeredEvent event = assertInstanceOf(ChannelTriggeredEvent.class, getEvent());
        assertEquals("mqtt:topic:tv:movie", event.getChannel().toString());
        assertEquals("value", event.getEvent());
    }

    @Test
    void listItemIsCommanded() throws Exception {
        choose(service(listChannel()), "TV_Source");

        final ItemCommandEvent event = assertInstanceOf(ItemCommandEvent.class, getEvent());
        assertEquals(new StringType("HDMI1"), event.getItemCommand());
    }
}
