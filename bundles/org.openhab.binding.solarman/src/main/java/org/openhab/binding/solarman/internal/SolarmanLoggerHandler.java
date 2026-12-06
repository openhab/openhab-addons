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

import static org.openhab.binding.solarman.internal.SolarmanBindingConstants.DYNAMIC_CHANNEL;

import java.util.AbstractMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Consumer;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.openhab.binding.solarman.internal.channel.BaseChannelConfig;
import org.openhab.binding.solarman.internal.channel.SolarmanChannelManager;
import org.openhab.binding.solarman.internal.defmodel.InverterDefinition;
import org.openhab.binding.solarman.internal.defmodel.ParameterItem;
import org.openhab.binding.solarman.internal.defmodel.Request;
import org.openhab.binding.solarman.internal.defmodel.Validation;
import org.openhab.binding.solarman.internal.modbus.SolarmanLoggerConnector;
import org.openhab.binding.solarman.internal.modbus.SolarmanProtocol;
import org.openhab.binding.solarman.internal.modbus.SolarmanProtocolFactory;
import org.openhab.binding.solarman.internal.updater.SolarmanChannelUpdater;
import org.openhab.binding.solarman.internal.updater.SolarmanProcessResult;
import org.openhab.binding.solarman.internal.updater.SolarmanRegisterUpdater;
import org.openhab.binding.solarman.internal.util.ModbusReadPlan;
import org.openhab.binding.solarman.internal.util.ParserUtils;
import org.openhab.binding.solarman.internal.util.SolarmanWorkQueue;
import org.openhab.core.library.types.DateTimeType;
import org.openhab.core.library.types.DecimalType;
import org.openhab.core.library.types.OnOffType;
import org.openhab.core.library.types.QuantityType;
import org.openhab.core.library.types.StringType;
import org.openhab.core.thing.Channel;
import org.openhab.core.thing.ChannelUID;
import org.openhab.core.thing.Thing;
import org.openhab.core.thing.ThingStatus;
import org.openhab.core.thing.ThingStatusDetail;
import org.openhab.core.thing.binding.BaseThingHandler;
import org.openhab.core.thing.binding.builder.ThingBuilder;
import org.openhab.core.types.Command;
import org.openhab.core.types.RefreshType;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The {@link SolarmanLoggerHandler} is responsible for handling commands, which are
 * sent to one of the channels.
 *
 * @author Catalin Sanda - Initial contribution
 * @author Ricardo Costa - Advanced profiles and shared compatibility corrections
 */
@NonNullByDefault
public class SolarmanLoggerHandler extends BaseThingHandler {
    private final Logger logger = LoggerFactory.getLogger(SolarmanLoggerHandler.class);

    private final DefinitionParser definitionParser;
    private final SolarmanChannelManager solarmanChannelManager;
    @Nullable
    private volatile SolarmanWorkQueue workQueue;
    @Nullable
    private volatile SolarmanRegisterUpdater solarmanRegisterUpdater;
    private final Object lifecycleLock = new Object();
    private long generation;
    private boolean disposed;
    private @Nullable SolarmanLoggerConnector connector;

    public SolarmanLoggerHandler(Thing thing) {
        super(thing);
        this.definitionParser = new DefinitionParser();
        this.solarmanChannelManager = new SolarmanChannelManager();
    }

    @Override
    public void handleCommand(ChannelUID channelUID, Command command) {
        logger.trace("Received command {} in channel {}", command, channelUID);
        SolarmanWorkQueue queue;
        SolarmanRegisterUpdater registerUpdater;
        synchronized (lifecycleLock) {
            if (disposed) {
                return;
            }
            queue = workQueue;
            registerUpdater = solarmanRegisterUpdater;
        }
        if (queue == null || registerUpdater == null) {
            return;
        }
        if (command instanceof RefreshType) {
            queue.requestRefresh();
        } else if (command instanceof DecimalType || command instanceof QuantityType<?> || command instanceof OnOffType
                || command instanceof StringType || command instanceof DateTimeType) {
            if (!queue.submit(() -> {
                try {
                    registerUpdater.updateLoggerRegisters(channelUID, command);
                } catch (RuntimeException e) {
                    logger.warn("Command {} failed for {}: {}", command, channelUID, e.getMessage());
                    throw e;
                }
            })) {
                logger.warn("Command queue is full or disposed; rejected command for {}", channelUID);
            }
        } else {
            logger.warn("Unsupported command type for {}: {}", channelUID, command.getClass().getSimpleName());
        }
    }

    @Override
    public void initialize() {
        long currentGeneration = resetWork(false);
        SolarmanLoggerConfiguration config = getConfigAs(SolarmanLoggerConfiguration.class);
        synchronized (lifecycleLock) {
            if (!disposed && generation == currentGeneration) {
                updateStatus(ThingStatus.UNKNOWN);
            }
        }

        if (config.refreshInterval < 1) {
            reportConfigurationError("Refresh interval must be positive", currentGeneration);
            return;
        }

        List<Channel> staticChannels = thing.getChannels().stream()
                .filter(channel -> !channel.getProperties().containsKey(DYNAMIC_CHANNEL)).toList();

        InverterDefinition inverterDefinition = definitionParser.parseDefinition(config.inverterType);

        if (inverterDefinition == null) {
            reportConfigurationError("Unable to find a definition for the provided inverter type", currentGeneration);
            return;
        } else {
            if (logger.isDebugEnabled()) {
                logger.debug("Found definition for {}", config.inverterType);
            }
        }

        logger.debug("Raw Type {}", config.solarmanLoggerMode);

        SolarmanProtocol solarmanProtocol = SolarmanProtocolFactory.createSolarmanProtocol(config);

        String additionalRequests = Objects.requireNonNullElse(config.getAdditionalRequests(), "");

        List<Request> configuredRequests = !additionalRequests.isBlank()
                ? mergeRequests(inverterDefinition.getRequests(), extractAdditionalRequests(additionalRequests))
                : inverterDefinition.getRequests();

        Map<ParameterItem, ChannelUID> staticMapping = extractChannelMappingFromChannels(staticChannels);
        List<ParameterItem> readChannels = Stream
                .concat(staticMapping.keySet().stream(),
                        inverterDefinition.getParameters().stream().flatMap(parameter -> parameter.getItems().stream()))
                .toList();
        List<Request> mergedRequests;
        try {
            mergedRequests = ModbusReadPlan.normalize(configuredRequests, readChannels);
        } catch (IllegalArgumentException e) {
            reportConfigurationError(e.getMessage(), currentGeneration);
            return;
        }

        Map<ParameterItem, ChannelUID> paramToChannelMapping = mergeMaps(staticMapping,
                setupChannelsForInverterDefinition(inverterDefinition, currentGeneration));

        SolarmanLoggerConnector solarmanLoggerConnector = new SolarmanLoggerConnector(config);
        SolarmanChannelUpdater solarmanChannelUpdater = new SolarmanChannelUpdater((uid, state) -> {
            synchronized (lifecycleLock) {
                if (!disposed && generation == currentGeneration) {
                    updateState(uid, state);
                }
            }
        });
        synchronized (lifecycleLock) {
            if (disposed || generation != currentGeneration) {
                solarmanLoggerConnector.close();
                return;
            }
            connector = solarmanLoggerConnector;
            solarmanRegisterUpdater = new SolarmanRegisterUpdater(paramToChannelMapping, solarmanLoggerConnector,
                    solarmanProtocol);
            workQueue = createWorkQueue(
                    () -> queryLoggerAndUpdateState(solarmanLoggerConnector, solarmanProtocol, mergedRequests,
                            paramToChannelMapping, solarmanChannelUpdater, currentGeneration),
                    config.refreshInterval, e -> {
                        if (e instanceof IllegalArgumentException || e instanceof ArithmeticException) {
                            logger.warn("Rejected command: {}", e.getMessage());
                        } else {
                            reportCommunicationError(e.getMessage(), currentGeneration);
                        }
                    });
        }
    }

    protected SolarmanWorkQueue createWorkQueue(Runnable poll, int interval, Consumer<Exception> errors) {
        return new SolarmanWorkQueue(scheduler, poll, interval, errors);
    }

    private void queryLoggerAndUpdateState(SolarmanLoggerConnector solarmanLoggerConnector,
            SolarmanProtocol solarmanProtocol, List<Request> mergedRequests,
            Map<ParameterItem, ChannelUID> paramToChannelMapping, SolarmanChannelUpdater solarmanChannelUpdater,
            long currentGeneration) {
        try {
            SolarmanProcessResult solarmanProcessResult = solarmanChannelUpdater.fetchDataFromLogger(mergedRequests,
                    solarmanLoggerConnector, solarmanProtocol, paramToChannelMapping);

            synchronized (lifecycleLock) {
                if (!disposed && generation == currentGeneration) {
                    if (solarmanProcessResult.hasSuccessfulResponses()) {
                        updateStatus(ThingStatus.ONLINE);
                    } else {
                        updateStatus(ThingStatusDetail.COMMUNICATION_ERROR, solarmanProcessResult.toString());
                    }
                }
            }
        } catch (Exception e) {
            reportCommunicationError(e.getMessage(), currentGeneration);
        }
    }

    private void reportCommunicationError(@Nullable String message, long currentGeneration) {
        synchronized (lifecycleLock) {
            if (!disposed && generation == currentGeneration) {
                updateStatus(ThingStatusDetail.COMMUNICATION_ERROR, message);
            }
        }
    }

    private void reportConfigurationError(@Nullable String message, long currentGeneration) {
        synchronized (lifecycleLock) {
            if (!disposed && generation == currentGeneration) {
                updateStatus(ThingStatusDetail.CONFIGURATION_ERROR, message);
            }
        }
    }

    private <K, V> Map<K, V> mergeMaps(Map<K, V> map1, Map<K, V> map2) {
        return Stream.concat(map1.entrySet().stream(), map2.entrySet().stream())
                .collect(Collectors.toMap(Map.Entry::getKey, Map.Entry::getValue, (v1, v2) -> v1));
    }

    private Map<ParameterItem, ChannelUID> extractChannelMappingFromChannels(List<Channel> channels) {
        return channels.stream().map(channel -> {
            BaseChannelConfig bcc = channel.getConfiguration().as(BaseChannelConfig.class);

            @Nullable
            String label = channel.getLabel();
            if (label == null) {
                throw new IllegalStateException("Channel label should not be null");
            }

            // Static channels use their configured conversion rule without a lookup table.
            return new AbstractMap.SimpleEntry<>(new ParameterItem(label, "N/A", "N/A", bcc.uom, bcc.scale, bcc.rule,
                    ParserUtils.parseRegisters(bcc.registers), "N/A", new Validation(), bcc.offset, Boolean.FALSE,
                    bcc.readOnly, null), channel.getUID());
        }).collect(Collectors.toMap(Map.Entry::getKey, Map.Entry::getValue));
    }

    // Keep configured request boundaries; oversized reads are split before polling.
    private List<Request> mergeRequests(List<Request> requestList1, List<Request> requestList2) {
        return Stream.concat(requestList1.stream(), requestList2.stream()).collect(Collectors.toList());
    }

    private List<Request> extractAdditionalRequests(String channels) {
        String[] tokens = channels.split(",");
        Pattern pattern = Pattern.compile(
                "\\s*(0x[\\da-fA-F]+|[\\d]+)\\s*:\\s*(0x[\\da-fA-F]+|[\\d]+)\\s*-\\s*(0x[\\da-fA-F]+|[\\d]+)\\s*");

        return Stream.of(tokens).map(pattern::matcher).filter(Matcher::matches).map(matcher -> {
            try {
                int functionCode = ParserUtils.parseNumber(matcher.group(1));
                int start = ParserUtils.parseNumber(matcher.group(2));
                int end = ParserUtils.parseNumber(matcher.group(3));
                return new Request(functionCode, start, end);
            } catch (NumberFormatException e) {
                logger.debug("Invalid number format in token: {} , ignoring additional requests", matcher.group(), e);
                return Request.NONE;
            }
        }).filter(request -> !Request.NONE.equals(request)).collect(Collectors.toList());
    }

    private Map<ParameterItem, ChannelUID> setupChannelsForInverterDefinition(InverterDefinition inverterDefinition,
            long currentGeneration) {
        ThingBuilder thingBuilder = editThing();

        List<Channel> oldDynamicChannels = thing.getChannels().stream()
                .filter(channel -> channel.getProperties().containsKey(DYNAMIC_CHANNEL)).toList();

        Map<ParameterItem, Channel> newDynamicItemChannelMap = solarmanChannelManager.generateItemChannelMap(thing,
                inverterDefinition);

        // Remove old dynamic channels
        thingBuilder.withoutChannels(oldDynamicChannels);

        // Add new dynamic channels
        newDynamicItemChannelMap.values().forEach(thingBuilder::withChannel);

        synchronized (lifecycleLock) {
            if (!disposed && generation == currentGeneration) {
                updateThing(thingBuilder.build());
            }
        }

        logger.debug("Updated thing with id {} and {} channels", thing.getThingTypeUID(), thing.getChannels().size());

        return newDynamicItemChannelMap.entrySet().stream()
                .map(entry -> new AbstractMap.SimpleEntry<>(entry.getKey(), entry.getValue().getUID()))
                .collect(Collectors.toMap(Map.Entry::getKey, Map.Entry::getValue));
    }

    @Override
    public void dispose() {
        resetWork(true);
        super.dispose();
    }

    private long resetWork(boolean markDisposed) {
        SolarmanWorkQueue queue;
        SolarmanLoggerConnector currentConnector;
        long currentGeneration;
        synchronized (lifecycleLock) {
            disposed = markDisposed;
            currentGeneration = ++generation;
            queue = workQueue;
            workQueue = null;
            currentConnector = connector;
            connector = null;
            solarmanRegisterUpdater = null;
        }
        if (queue != null) {
            queue.close();
        }
        if (currentConnector != null) {
            currentConnector.close();
        }
        return currentGeneration;
    }
}
