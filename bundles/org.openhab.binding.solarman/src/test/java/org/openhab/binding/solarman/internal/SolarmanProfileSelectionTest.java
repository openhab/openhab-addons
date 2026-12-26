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
package org.openhab.binding.solarman.internal;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import java.io.IOException;
import java.math.BigDecimal;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.FutureTask;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import javax.xml.parsers.DocumentBuilderFactory;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.openhab.binding.solarman.internal.defmodel.Request;
import org.openhab.binding.solarman.internal.sunsynk.SunsynkProfile;
import org.openhab.binding.solarman.internal.updater.SolarmanChannelUpdater;
import org.openhab.binding.solarman.internal.updater.SolarmanProcessResult;
import org.openhab.binding.solarman.internal.util.SolarmanWorkQueue;
import org.openhab.core.config.core.Configuration;
import org.openhab.core.thing.ChannelUID;
import org.openhab.core.thing.Thing;
import org.openhab.core.thing.ThingStatus;
import org.openhab.core.thing.ThingStatusDetail;
import org.openhab.core.thing.ThingStatusInfo;
import org.openhab.core.thing.ThingUID;
import org.openhab.core.thing.binding.ThingHandlerCallback;
import org.openhab.core.thing.binding.builder.ChannelBuilder;
import org.openhab.core.thing.binding.builder.ThingBuilder;
import org.openhab.core.thing.type.ChannelKind;
import org.openhab.core.thing.type.ChannelTypeUID;
import org.w3c.dom.Element;

/**
 * Verifies opt-in profile selection, legacy channel construction and one lifecycle owner across reconfiguration.
 *
 * @author Ricardo Costa - Initial contribution
 */
@NonNullByDefault
class SolarmanProfileSelectionTest {
    private static Stream<String> advancedSelections() {
        return SolarmanBindingConstants.SUNSYNK_INVERTER_TYPES.keySet().stream().sorted();
    }

    private static List<String> selectorValues() throws Exception {
        var factory = DocumentBuilderFactory.newInstance();
        factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
        try (var stream = Objects.requireNonNull(
                SolarmanProfileSelectionTest.class.getResourceAsStream("/OH-INF/thing/thing-types.xml"))) {
            var parameters = factory.newDocumentBuilder().parse(stream).getElementsByTagName("parameter");
            List<String> names = new ArrayList<>();
            for (int index = 0; index < parameters.getLength(); index++) {
                Element parameter = (Element) parameters.item(index);
                if ("inverterType".equals(parameter.getAttribute("name"))) {
                    var options = parameter.getElementsByTagName("option");
                    for (int option = 0; option < options.getLength(); option++) {
                        names.add(((Element) options.item(option)).getAttribute("value"));
                    }
                }
            }
            return names;
        }
    }

    private static Stream<String> legacySelections() throws Exception {
        return selectorValues().stream()
                .filter(value -> !SolarmanBindingConstants.SUNSYNK_INVERTER_TYPES.containsKey(value));
    }

    @Test
    void publishedSelectorsUseTheLoggerAndRetiredThingTypesAreRejected() throws Exception {
        var names = selectorValues();
        assertEquals(names.size(), new HashSet<>(names).size(), "Duplicate inverter type selectors");
        assertTrue(names.containsAll(SolarmanBindingConstants.SUNSYNK_INVERTER_TYPES.keySet()));
        SolarmanHandlerFactory factory = new SolarmanHandlerFactory(() -> ZoneOffset.UTC);
        for (String name : names) {
            assertInstanceOf(SolarmanLoggerHandler.class, factory.createHandler(thing(name)));
        }
        assertTrue(factory.supportsThingType(SolarmanBindingConstants.THING_TYPE_SOLARMAN_LOGGER));
        for (String profile : SolarmanBindingConstants.SUNSYNK_INVERTER_TYPES.values()) {
            var type = new org.openhab.core.thing.ThingTypeUID("solarman", "sunsynk-" + profile.replace('_', '-'));
            assertFalse(factory.supportsThingType(type));
            assertNull(factory.createHandler(ThingBuilder.create(type, new ThingUID(type, "retired")).build()));
        }
    }

    @ParameterizedTest
    @MethodSource("advancedSelections")
    void advancedSelectionBuildsEveryTypedChannelOnTheLogger(String selection) throws IOException {
        TestHandler handler = new TestHandler(thing(selection));
        try {
            handler.initialize();
            var profile = new SunsynkProfile(
                    Objects.requireNonNull(SolarmanBindingConstants.SUNSYNK_INVERTER_TYPES.get(selection)));
            assertEquals(profile.sensors().size(), handler.getThing().getChannels().size());
            for (var sensor : profile.sensors()) {
                var channel = Objects.requireNonNull(handler.getThing().getChannel(sensor.channelId()));
                assertEquals(sensor.itemType(), channel.getAcceptedItemType());
                assertEquals(sensor.definition().path("name").asString(), channel.getLabel());
                assertEquals(sensor.definition().has("description") ? sensor.definition().path("description").asString()
                        : null, channel.getDescription());
                assertEquals(SolarmanBindingConstants.sunsynkChannelType(profileName(selection), sensor.id()),
                        Objects.requireNonNull(channel.getChannelTypeUID()).getId());
                assertTrue(channel.getProperties().containsKey(SolarmanBindingConstants.DYNAMIC_CHANNEL));
                assertEquals(handler.getThing().getUID(), channel.getUID().getThingUID());
            }
            assertEquals(1, handler.futures.size());
            handler.handleCommand(new ChannelUID(handler.getThing().getUID(), "unknown"),
                    org.openhab.core.types.RefreshType.REFRESH);
        } finally {
            handler.dispose();
        }
        verify(handler.futures.getFirst()).cancel(true);
        verify(handler.testScheduler, never()).shutdown();
    }

    @ParameterizedTest
    @MethodSource("legacySelections")
    void everyPublishedLegacySelectionBuildsItsDefinedChannels(String selection) {
        TestHandler handler = new TestHandler(thing(selection));
        try {
            handler.initialize();
            var definition = Objects.requireNonNull(new DefinitionParser().parseDefinition(selection));
            var expected = new org.openhab.binding.solarman.internal.channel.SolarmanChannelManager()
                    .generateItemChannelMap(thing(selection), definition).values().stream()
                    .map(channel -> channel.getUID().getId()).sorted().toList();
            assertEquals(expected, handler.getThing().getChannels().stream().map(channel -> channel.getUID().getId())
                    .sorted().toList());
            assertEquals(1, handler.futures.size());
        } finally {
            handler.dispose();
        }
    }

    @Test
    void legacyDefinitionCreatesChannels() {
        Thing initial = thing("test-profile");
        var handler = new TestHandler(initial);
        try {
            handler.initialize();
            Thing actual = handler.getThing();
            assertEquals(
                    Map.ofEntries(Map.entry("battery-charge-limit", "Number:Dimensionless"),
                            Map.entry("battery-mode", "String"), Map.entry("battery-operating-time", "Number:Time"),
                            Map.entry("battery-total-energy", "Number:Energy"), Map.entry("device-clock", "DateTime"),
                            Map.entry("device-serial-number", "String"), Map.entry("device-signed-value", "Number"),
                            Map.entry("device-signed-total", "Number"), Map.entry("device-text", "String"),
                            Map.entry("device-raw", "String"), Map.entry("device-version", "String"),
                            Map.entry("device-time", "String"), Map.entry("grid-total-energy-bought", "Number:Energy")),
                    actual.getChannels().stream().collect(Collectors.toMap(channel -> channel.getUID().getId(),
                            channel -> Objects.requireNonNull(channel.getAcceptedItemType()))));
            var energy = Objects.requireNonNull(actual.getChannel("battery-total-energy"));
            assertEquals(new ChannelTypeUID("solarman", "test-profile-battery-total-energy"),
                    energy.getChannelTypeUID());
            assertEquals("Total Energy", energy.getLabel());
            assertEquals(ChannelKind.STATE, energy.getKind());
            assertEquals(initial.getUID(), energy.getUID().getThingUID());
            assertEquals("true", energy.getProperties().get(SolarmanBindingConstants.DYNAMIC_CHANNEL));
            var configuration = energy.getConfiguration();
            assertEquals("[0x00E1,0x00E0]", configuration.get("registers"));
            assertEquals("kWh", configuration.get("uom"));
            assertEquals("[0x004E,0x0050]", Objects.requireNonNull(actual.getChannel("grid-total-energy-bought"))
                    .getConfiguration().get("registers"));
            assertEquals(new BigDecimal("0.1"), configuration.get("scale"));
            assertEquals(new BigDecimal("-2"), configuration.get("offset"));
            assertEquals(new BigDecimal("3"), configuration.get("rule"));
            assertEquals(true, configuration.get("readOnly"));
            assertEquals(false, Objects.requireNonNull(actual.getChannel("battery-charge-limit")).getConfiguration()
                    .get("readOnly"));
            assertEquals(new BigDecimal("5"),
                    Objects.requireNonNull(actual.getChannel("battery-mode")).getConfiguration().get("rule"));
            assertEquals(new BigDecimal("5"),
                    Objects.requireNonNull(actual.getChannel("device-serial-number")).getConfiguration().get("rule"));
        } finally {
            handler.dispose();
        }
    }

    @ParameterizedTest
    @ValueSource(booleans = { false, true })
    void legacyPollingPreservesConfiguredReads(boolean additional) {
        Thing initial = thing("test-profile");
        var custom = ChannelBuilder.create(new ChannelUID(initial.getUID(), "custom-power"), "Number:Power")
                .withType(new ChannelTypeUID("solarman", "custom-power")).withLabel("Custom power")
                .withConfiguration(new Configuration(Map.of("registers", "[0xFFFA]", "uom", "W"))).build();
        var expected = new ArrayList<>(
                List.of(List.of(4, 32, 40), List.of(3, 78, 80), List.of(3, 100, 223), List.of(3, 224, 250)));
        if (additional) {
            initial.getConfiguration().put("additionalRequests", "4:32-40,3:65530-65535,4:65530-65535");
            initial = ThingBuilder.create(initial).withChannel(custom).build();
            expected.addAll(List.of(List.of(4, 32, 40), List.of(3, 65530, 65535), List.of(4, 65530, 65535)));
        }
        var handler = new TestHandler(initial);
        try (var updaters = mockConstruction(SolarmanChannelUpdater.class,
                (updater, context) -> when(updater.fetchDataFromLogger(anyList(), any(), any(), anyMap()))
                        .thenReturn(new SolarmanProcessResult()))) {
            handler.initialize();
            if (additional) {
                assertEquals(custom, handler.getThing().getChannel("custom-power"));
            }
            ArgumentCaptor<Runnable> cycle = ArgumentCaptor.forClass(Runnable.class);
            verify(handler.testScheduler).scheduleWithFixedDelay(cycle.capture(), anyLong(), anyLong(), any());
            cycle.getValue().run();
            ArgumentCaptor<List<Request>> requests = ArgumentCaptor.captor();
            verify(updaters.constructed().getFirst()).fetchDataFromLogger(requests.capture(), any(), any(), anyMap());
            assertEquals(expected,
                    requests.getValue().stream()
                            .map(request -> List.of(request.getMbFunctioncode(), request.getStart(), request.getEnd()))
                            .toList());
        } finally {
            handler.dispose();
        }
    }

    @Test
    void switchingProfilesCancelsEachOldWorkerAndRemovesObsoleteDynamicChannels() {
        TestHandler handler = new TestHandler(thing("deye_hybrid"));
        try {
            handler.initialize();
            List<String> original = handler.getThing().getChannels().stream().map(channel -> channel.getUID().getId())
                    .sorted().toList();
            handler.select("sunsynk_single_phase");
            assertNotNull(handler.getThing().getChannel("prog6-capacity"));
            assertNull(handler.getThing().getChannel("time-of-use-time-of-use-soc-6"));
            verify(handler.futures.get(0)).cancel(true);
            handler.select("sunsynk_micro_hybrid_ess");
            assertEquals(86, handler.getThing().getChannels().size());
            verify(handler.futures.get(1)).cancel(true);
            handler.select("deye_hybrid");
            assertEquals(original, handler.getThing().getChannels().stream().map(channel -> channel.getUID().getId())
                    .sorted().toList());
            verify(handler.futures.get(2)).cancel(true);
        } finally {
            handler.dispose();
        }
        verify(handler.futures.get(3)).cancel(true);
        assertEquals(4, handler.futures.size());
    }

    @Test
    void disposalDuringUnifiedProfileLoadingPreventsChannelPublicationAndScheduling() throws Exception {
        CountDownLatch entered = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        TestHandler handler = new TestHandler(thing("sunsynk_single_phase")) {
            @Override
            protected SunsynkProfile loadProfile(String name) throws IOException {
                entered.countDown();
                try {
                    if (!release.await(5, TimeUnit.SECONDS)) {
                        throw new IOException("Profile loading test timed out");
                    }
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    throw new IOException("Profile loading interrupted", e);
                }
                return super.loadProfile(name);
            }
        };
        FutureTask<@Nullable Void> task = new FutureTask<>(() -> {
            handler.initialize();
            return null;
        });
        Thread thread = Thread.ofVirtual().name("solarman-selector-test").start(task);
        try {
            assertTrue(entered.await(5, TimeUnit.SECONDS));
            handler.dispose();
            clearInvocations(handler.callback);
            release.countDown();
            task.get(5, TimeUnit.SECONDS);
            assertTrue(handler.futures.isEmpty());
            verifyNoInteractions(handler.callback);
        } finally {
            release.countDown();
            task.cancel(true);
            thread.join(5000);
            handler.dispose();
            assertFalse(thread.isAlive());
        }
    }

    @Test
    void disposalFromChannelCallbackPreventsAdoptingTheNewWorker() {
        TestHandler handler = new TestHandler(thing("sunsynk_single_phase"));
        doAnswer(invocation -> {
            handler.dispose();
            return null;
        }).when(handler.callback).thingUpdated(any());
        try {
            handler.initialize();
            assertTrue(handler.futures.isEmpty());
        } finally {
            handler.dispose();
        }
    }

    @Test
    void advancedSelectionRejectsLegacyAdditionalRequestsWithoutScheduling() {
        Thing initial = thing("sunsynk_single_phase");
        initial.getConfiguration().put("additionalRequests", "0x03:0x0000-0x0001");
        TestHandler handler = new TestHandler(initial);
        try {
            handler.initialize();
            assertTrue(handler.futures.isEmpty());
            var status = org.mockito.ArgumentCaptor.forClass(ThingStatusInfo.class);
            verify(handler.callback).statusUpdated(any(), status.capture());
            assertEquals(ThingStatus.OFFLINE, status.getValue().getStatus());
            assertEquals(ThingStatusDetail.CONFIGURATION_ERROR, status.getValue().getStatusDetail());
        } finally {
            handler.dispose();
        }
    }

    @Test
    void legacyOneSecondRefreshIsAccepted() {
        Thing initial = thing("test-profile");
        initial.getConfiguration().put("refreshInterval", 1);
        var handler = new TestHandler(initial);
        try {
            handler.initialize();
            assertEquals(1, handler.futures.size());
            assertFalse(handler.getThing().getChannels().isEmpty());
        } finally {
            handler.dispose();
        }
    }

    @ParameterizedTest
    @ValueSource(ints = { -1, 0, 1, 4, 5 })
    void advancedRefreshAcceptsOneSecondAndRejectsNonPositiveIntervals(int interval) {
        Thing initial = thing("sunsynk_single_phase");
        initial.getConfiguration().put("refreshInterval", interval);
        var handler = new TestHandler(initial);
        try {
            handler.initialize();
            if (interval < 1) {
                assertTrue(handler.futures.isEmpty());
                var status = org.mockito.ArgumentCaptor.forClass(ThingStatusInfo.class);
                verify(handler.callback).statusUpdated(any(), status.capture());
                assertEquals(ThingStatus.OFFLINE, status.getValue().getStatus());
                assertEquals(ThingStatusDetail.CONFIGURATION_ERROR, status.getValue().getStatusDetail());
            } else {
                assertEquals(1, handler.futures.size());
                assertNotNull(handler.getThing().getChannel("prog6-capacity"));
            }
        } finally {
            handler.dispose();
        }
    }

    private static String profileName(String selection) {
        return Objects.requireNonNull(SolarmanBindingConstants.SUNSYNK_INVERTER_TYPES.get(selection));
    }

    private static Thing thing(String selection) {
        var type = SolarmanBindingConstants.THING_TYPE_SOLARMAN_LOGGER;
        return ThingBuilder
                .create(type, new ThingUID(type, "example")).withConfiguration(new Configuration(Map.of("hostname",
                        "127.0.0.1", "serialNumber", "1234567890", "inverterType", selection, "timeZone", "UTC")))
                .build();
    }

    private static class TestHandler extends SolarmanLoggerHandler {
        final ScheduledExecutorService testScheduler = mock(ScheduledExecutorService.class);
        final List<ScheduledFuture<?>> futures = new ArrayList<>();
        final ThingHandlerCallback callback = mock(ThingHandlerCallback.class);

        TestHandler(Thing thing) {
            super(thing, () -> ZoneOffset.UTC);
            doAnswer(invocation -> {
                setThing(invocation.getArgument(0));
                return null;
            }).when(callback).thingUpdated(any());
            doAnswer(invocation -> {
                ScheduledFuture<?> future = mock(ScheduledFuture.class);
                futures.add(future);
                return future;
            }).when(testScheduler).scheduleWithFixedDelay(any(Runnable.class), anyLong(), anyLong(),
                    any(TimeUnit.class));
            setCallback(callback);
        }

        @Override
        protected SolarmanWorkQueue createWorkQueue(Runnable poll, int interval, Consumer<Exception> errors) {
            return new SolarmanWorkQueue(testScheduler, poll, interval, errors);
        }

        void select(String selection) {
            var config = new Configuration(getThing().getConfiguration().getProperties());
            config.put("inverterType", selection);
            setThing(ThingBuilder.create(getThing()).withConfiguration(config).build());
            initialize();
        }
    }
}
