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
package org.openhab.binding.mercedesme.internal.handler;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.*;
import static org.openhab.binding.mercedesme.internal.Constants.*;

import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.BiConsumer;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.openhab.binding.mercedesme.internal.Constants;
import org.openhab.binding.mercedesme.internal.MercedesMeCommandOptionProvider;
import org.openhab.binding.mercedesme.internal.MercedesMeStateOptionProvider;
import org.openhab.binding.mercedesme.internal.config.VehicleConfiguration;
import org.openhab.binding.mercedesme.internal.utils.Mapper;
import org.openhab.core.config.core.Configuration;
import org.openhab.core.thing.Bridge;
import org.openhab.core.thing.ChannelUID;
import org.openhab.core.thing.Thing;
import org.openhab.core.thing.ThingUID;
import org.openhab.core.types.State;

import com.daimler.mbcarkit.proto.Client.ClientMessage;
import com.daimler.mbcarkit.proto.VehicleCommands.CommandRequest;
import com.daimler.mbcarkit.proto.VehicleEvents.AttributeStatus;
import com.daimler.mbcarkit.proto.VehicleEvents.DoubleTemperatureAttribute;
import com.daimler.mbcarkit.proto.VehicleEvents.TemperaturePointsArrayAttribute;
import com.daimler.mbcarkit.proto.VehicleEvents.TemperaturePointsArrayAttribute.TemperaturePoint.Zone;
import com.daimler.mbcarkit.proto.VehicleEvents.VSUMetadata;
import com.daimler.mbcarkit.proto.VehicleEvents.VehicleAttributeStatus;
import com.daimler.mbcarkit.proto.VehicleEvents.VehicleStatusUpdate;

/**
 * {@link VehicleFixture} is a {@link VehicleHandler} of a BEV with an {@link AccountHandlerMock} that records the sent
 * messages, a callback that records the state updates in order and manual timers for the command limits. It also
 * builds the vehicle status updates of the climate and command tests.
 *
 * @author Simon Spielmann - Initial contribution
 */
@NonNullByDefault
class VehicleFixture {

    record ZonePoint(Zone zone, double celsius) {
    }

    /** Records every state update in order as {@code channel=state}, can run a hook inside the update. */
    static class RecordingListener extends ThingCallbackListener {
        private final List<String> updates = new CopyOnWriteArrayList<>();
        volatile @Nullable BiConsumer<String, State> hook;
        volatile @Nullable Bridge bridge;

        @Override
        public void stateUpdated(ChannelUID channelUID, State state) {
            super.stateUpdated(channelUID, state);
            updates.add(channelUID.getId() + "=" + state);
            BiConsumer<String, State> localHook = hook;
            if (localHook != null) {
                localHook.accept(channelUID.getId(), state);
            }
        }

        @Override
        public @Nullable Bridge getBridge(ThingUID bridgeUID) {
            return bridge;
        }

        /** The updates of the given channel ids as {@code id=state} texts, in the order received. */
        List<String> updates(String... channelIds) {
            List<String> wanted = List.of(channelIds);
            return updates.stream().filter(update -> wanted.contains(update.substring(0, update.indexOf('='))))
                    .toList();
        }

        void clearUpdates() {
            updates.clear();
        }
    }

    static final Map<String, String> ALL_COMMANDS = Map.of(MB_KEY_COMMAND_ZEV_PRECONDITIONING_START, "true",
            MB_KEY_COMMAND_ZEV_PRECONDITION_CONFIGURE, "true", MB_KEY_COMMAND_ZEV_PRECONDITION_CONFIGURE_SEATS, "true",
            MB_KEY_COMMAND_TEMPERATURE_CONFIGURE, "true");

    final VehicleHandler handler;
    final AccountHandlerMock account = new AccountHandlerMock();
    final RecordingListener listener = new RecordingListener();
    final ManualScheduler scheduler = new ManualScheduler();
    final ThingUID thingUid = new ThingUID("test", Constants.BEV);
    final MercedesMeCommandOptionProvider commandOptions = mock(MercedesMeCommandOptionProvider.class);
    final MercedesMeStateOptionProvider stateOptions = mock(MercedesMeStateOptionProvider.class);

    VehicleFixture(Map<String, String> properties) {
        Thing thing = mock(Thing.class);
        when(thing.getThingTypeUID()).thenReturn(Constants.THING_TYPE_BEV);
        when(thing.getUID()).thenReturn(thingUid);
        when(thing.getProperties()).thenReturn(properties);
        handler = new VehicleHandler(thing, new LocationProviderMock(), commandOptions, stateOptions);
        handler.accountHandler = account;
        handler.config = new VehicleConfiguration();
        handler.setCallback(listener);
        handler.setCommandTimers(scheduler.executor, scheduler::nanoTime);
    }

    /** Runs {@code initialize()} with the account mock as bridge handler, as the framework does after a dispose. */
    void initialize() {
        Bridge bridge = mock(Bridge.class);
        when(bridge.getHandler()).thenReturn(account);
        Thing thing = handler.getThing();
        when(thing.getBridgeUID()).thenReturn(new ThingUID("test", "account", "bridge"));
        when(thing.getConfiguration()).thenReturn(new Configuration());
        listener.bridge = bridge;
        handler.initialize();
    }

    ChannelUID channel(String group, String id) {
        return new ChannelUID(thingUid, group, id);
    }

    State state(String group, String id) {
        return listener.getResponse(thingUid + ":" + group + "#" + id);
    }

    List<ClientMessage> sent() {
        return account.getSentMessages();
    }

    CommandRequest request(int index) {
        return sent().get(index).getCommandRequest();
    }

    CommandRequest onlyRequest() {
        assertEquals(1, sent().size(), "Number of requests sent");
        return request(0);
    }

    /** Full update that reports the given zones in Celsius, none if no point is given. */
    static VehicleStatusAttributes temperatureUpdate(boolean full, ZonePoint... points) {
        VehicleStatusUpdate.Builder vsu = VehicleStatusUpdate.newBuilder().setFinOrVin("UNIT_TEST_VIN")
                .setFullUpdate(full);
        if (points.length > 0) {
            vsu.setTemperaturePoints(temperaturePoints(points));
        }
        return attributes(full, vsu);
    }

    /** Full update with a temperature point list that has no entry. */
    static VehicleStatusAttributes emptyTemperaturePointList() {
        return attributes(true,
                VehicleStatusUpdate.newBuilder().setFullUpdate(true).setTemperaturePoints(temperaturePoints()));
    }

    /** Front left 22 °C and front right 19 °C, as in the vehicles with two zones. */
    static VehicleStatusAttributes twoZones() {
        return temperatureUpdate(true, new ZonePoint(Zone.FRONT_LEFT, 22.0), new ZonePoint(Zone.FRONT_RIGHT, 19.0));
    }

    private static TemperaturePointsArrayAttribute temperaturePoints(ZonePoint... points) {
        TemperaturePointsArrayAttribute.Builder result = TemperaturePointsArrayAttribute.newBuilder()
                .setMetadata(VSUMetadata.newBuilder().setStatus(AttributeStatus.VALUE_VALID));
        for (ZonePoint point : points) {
            result.addValue(TemperaturePointsArrayAttribute.TemperaturePoint.newBuilder().setZone(point.zone())
                    .setTemperature(DoubleTemperatureAttribute.newBuilder().setValue(point.celsius())
                            .setUnit(VehicleAttributeStatus.TemperatureUnit.CELSIUS)
                            .setDisplayValue(Double.toString(point.celsius())))
                    .setActive(true));
        }
        return result.build();
    }

    private static VehicleStatusAttributes attributes(boolean full, VehicleStatusUpdate.Builder vsu) {
        return new VehicleStatusAttributes(full, Mapper.fromVehicleStatusUpdate(vsu.build()));
    }
}
