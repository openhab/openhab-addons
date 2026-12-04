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
package org.openhab.binding.zwavejs.internal.handler;

import static org.openhab.binding.zwavejs.internal.BindingConstants.*;
import static org.openhab.binding.zwavejs.internal.CommandClassConstants.EQUIPMENT_MAP;
import static org.openhab.core.thing.Thing.*;

import java.time.Instant;
import java.util.Arrays;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Map.Entry;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import javax.measure.Unit;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.openhab.binding.zwavejs.internal.api.dto.Event;
import org.openhab.binding.zwavejs.internal.api.dto.Node;
import org.openhab.binding.zwavejs.internal.api.dto.Statistics;
import org.openhab.binding.zwavejs.internal.api.dto.Status;
import org.openhab.binding.zwavejs.internal.api.dto.commands.NodeGetValueCommand;
import org.openhab.binding.zwavejs.internal.api.dto.commands.NodeSetValueCommand;
import org.openhab.binding.zwavejs.internal.config.ZwaveJSBridgeConfiguration;
import org.openhab.binding.zwavejs.internal.config.ZwaveJSChannelConfiguration;
import org.openhab.binding.zwavejs.internal.config.ZwaveJSNodeConfiguration;
import org.openhab.binding.zwavejs.internal.conversion.ChannelMetadata;
import org.openhab.binding.zwavejs.internal.conversion.ConfigMetadata;
import org.openhab.binding.zwavejs.internal.type.ZwaveJSTypeGenerator;
import org.openhab.binding.zwavejs.internal.type.ZwaveJSTypeGeneratorResult;
import org.openhab.binding.zwavejs.internal.type.capabilities.ColorCapability;
import org.openhab.binding.zwavejs.internal.type.capabilities.RollerShutterCapability;
import org.openhab.core.config.core.Configuration;
import org.openhab.core.config.core.validation.ConfigValidationException;
import org.openhab.core.library.CoreItemFactory;
import org.openhab.core.library.types.DateTimeType;
import org.openhab.core.library.types.DecimalType;
import org.openhab.core.library.types.HSBType;
import org.openhab.core.library.types.IncreaseDecreaseType;
import org.openhab.core.library.types.NextPreviousType;
import org.openhab.core.library.types.OnOffType;
import org.openhab.core.library.types.PercentType;
import org.openhab.core.library.types.PlayPauseType;
import org.openhab.core.library.types.PointType;
import org.openhab.core.library.types.QuantityType;
import org.openhab.core.library.types.RewindFastforwardType;
import org.openhab.core.library.types.StopMoveType;
import org.openhab.core.library.types.StringListType;
import org.openhab.core.library.types.StringType;
import org.openhab.core.library.types.UpDownType;
import org.openhab.core.library.unit.MetricPrefix;
import org.openhab.core.library.unit.Units;
import org.openhab.core.semantics.SemanticTag;
import org.openhab.core.thing.Bridge;
import org.openhab.core.thing.Channel;
import org.openhab.core.thing.ChannelGroupUID;
import org.openhab.core.thing.ChannelUID;
import org.openhab.core.thing.Thing;
import org.openhab.core.thing.ThingStatus;
import org.openhab.core.thing.ThingStatusDetail;
import org.openhab.core.thing.ThingStatusInfo;
import org.openhab.core.thing.binding.BaseThingHandler;
import org.openhab.core.thing.binding.ThingHandlerCallback;
import org.openhab.core.thing.binding.builder.ChannelBuilder;
import org.openhab.core.thing.binding.builder.ThingBuilder;
import org.openhab.core.thing.type.ChannelGroupTypeUID;
import org.openhab.core.types.Command;
import org.openhab.core.types.RefreshType;
import org.openhab.core.types.State;
import org.openhab.core.types.UnDefType;
import org.openhab.core.types.util.UnitUtils;
import org.openhab.core.util.ColorUtil;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The {@link ZwaveJSNodeHandler} is responsible for handling commands, which are
 * sent to one of the channels.
 *
 * @author Leo Siepel - Initial contribution
 */
@NonNullByDefault
public class ZwaveJSNodeHandler extends BaseThingHandler implements ZwaveNodeListener {

    private static final long NODE_DEFINITION_DEBOUNCE_MILLIS = 250;
    private static final Set<String> GENERATED_CHANNEL_CONFIGURATION = Set.of(CONFIG_CHANNEL_COMMANDCLASS_NAME,
            CONFIG_CHANNEL_COMMANDCLASS_ID, CONFIG_CHANNEL_ENDPOINT, CONFIG_CHANNEL_PROPERTY_KEY_STR,
            CONFIG_CHANNEL_PROPERTY_KEY_INT, CONFIG_CHANNEL_READ_PROPERTY, CONFIG_CHANNEL_WRITE_PROPERTY_STR,
            CONFIG_CHANNEL_WRITE_PROPERTY_INT);

    private static final int MIN_RSSI_ERROR_VALUE = 125;

    private final Logger logger = LoggerFactory.getLogger(ZwaveJSNodeHandler.class);
    private final ZwaveJSTypeGenerator typeGenerator;
    private ZwaveJSNodeConfiguration config = new ZwaveJSNodeConfiguration();
    private boolean configurationAsChannels = false;
    protected ScheduledExecutorService executorService = scheduler;
    private final Object nodeDefinitionUpdateLock = new Object();
    private @Nullable ScheduledFuture<?> pendingNodeDefinitionUpdate;
    private long nodeDefinitionUpdateGeneration;
    private boolean updateStatusAfterNodeDefinitionChange;
    private boolean disposed;

    // Nodes may contain multiple lighting endpoints; this map holds each one's ColorCapability.
    private Map<Integer, ColorCapability> colorCapabilities = new HashMap<>();
    protected Map<Integer, RollerShutterCapability> rollerShutterCapabilities = new HashMap<>();

    public ZwaveJSNodeHandler(final Thing thing, final ZwaveJSTypeGenerator typeGenerator) {
        super(thing);
        this.typeGenerator = typeGenerator;
    }

    protected ZwaveJSChannelConfiguration getChannelConfiguration(@Nullable Channel channel) {
        if (channel == null) {
            return new ZwaveJSChannelConfiguration();
        }
        return channel.getConfiguration().as(ZwaveJSChannelConfiguration.class);
    }

    private ZwaveJSChannelConfiguration getChannelConfiguration(ChannelUID uid) {
        Channel channel = getThing().getChannel(uid);
        return getChannelConfiguration(channel);
    }

    private ZwaveJSChannelConfiguration getChannelConfiguration(String id) {
        return getChannelConfiguration(new ChannelUID(getThing().getUID(), id));
    }

    @Override
    public void handleConfigurationUpdate(Map<String, Object> configurationParameters)
            throws ConfigValidationException {
        super.handleConfigurationUpdate(configurationParameters);
        logger.debug("Node {}. Configuration update: {}", config.id, configurationParameters.keySet());

        ZwaveJSBridgeHandler handler = getBridgeHandler();
        if (handler == null || !handler.getThing().getStatus().equals(ThingStatus.ONLINE)) {
            logger.warn("Node {}. Bridge handler is null or Bridge is offline, cannot process configuration update",
                    config.id);
            return;
        }

        Node node = handler.requestNodeDetails(config.id);
        if (node == null) {
            updateStatus(ThingStatusDetail.CONFIGURATION_ERROR, "@text/offline.conf-error.no-node-details");
            return;
        }
        if (!node.ready) {
            logger.debug("Node {}. Deferring configuration update until the node is ready", config.id);
            return;
        }

        ZwaveJSTypeGeneratorResult result;
        try {
            result = typeGenerator.generate(thing.getUID(), node, true);
        } catch (Exception e) {
            logger.warn("Node {}. Error generating type information during configuration update", config.id, e);
            updateStatus(ThingStatusDetail.CONFIGURATION_ERROR, "@text/offline.conf-error.build-channels-failed");
            return;
        }

        // Process each configuration parameter update
        // TODO are we able to determine the changed parameters? The UI has a hold of 'dirty' parameters
        for (Entry<String, Object> configurationParameter : configurationParameters.entrySet()) {
            String key = configurationParameter.getKey();
            Object newValue = configurationParameter.getValue();

            if (result.channels.containsKey(key)) {
                ZwaveJSChannelConfiguration channelConfig = getChannelConfiguration(result.channels.get(key));
                NodeSetValueCommand zwaveCommand = new NodeSetValueCommand(config.id, channelConfig);
                zwaveCommand.value = newValue;
                handler.sendCommand(zwaveCommand);
            } else {
                logger.debug("Node {}. Configuration key '{}' not found in generated channels, skipping.", config.id,
                        key);
            }
        }
    }

    public void handleCommandRollerShutterCommand(ZwaveJSBridgeHandler bridgeHandler, Channel channel, Command command,
            RollerShutterCapability rollerShutterCapability) {
        ZwaveJSChannelConfiguration rollerShutterConfig = getChannelConfiguration(channel);

        // Handle RefreshType: request current value
        if (command instanceof RefreshType) {
            NodeGetValueCommand zwaveCommand = new NodeGetValueCommand(config.id,
                    getChannelConfiguration(rollerShutterCapability.dimmerChannel));
            bridgeHandler.sendCommand(zwaveCommand);
            return;
        }

        // Handle OnOffType: ON = open (100), OFF = close (0), respect inversion
        if (command instanceof OnOffType onOffCommand) {
            NodeSetValueCommand zwaveCommand = new NodeSetValueCommand(config.id,
                    getChannelConfiguration(rollerShutterCapability.dimmerChannel));
            boolean isOn = OnOffType.ON.equals(onOffCommand);

            int sendValue = isOn ? 99 : 0;
            if (rollerShutterConfig.inverted) {
                sendValue = isOn ? 0 : 99;
            }

            zwaveCommand.value = sendValue;
            rollerShutterCapability.setPosition(isOn ? 100 : 0, rollerShutterConfig.isUpDownInverted);
            bridgeHandler.sendCommand(zwaveCommand);
            return;
        }

        // Handle StopMoveType: only STOP is supported
        if (command instanceof StopMoveType stopMoveCommand) {
            if (StopMoveType.MOVE.equals(stopMoveCommand)) {
                throw new UnsupportedOperationException(stopMoveCommand + " is currently not supported");
            }
            ChannelUID targetChannel = null;
            if (rollerShutterCapability.isMovingUp()) {
                targetChannel = rollerShutterConfig.isUpDownInverted ? rollerShutterCapability.downChannel
                        : rollerShutterCapability.upChannel;
            } else if (rollerShutterCapability.isMovingDown()) {
                targetChannel = rollerShutterConfig.isUpDownInverted ? rollerShutterCapability.upChannel
                        : rollerShutterCapability.downChannel;
            }
            if (targetChannel == null) {
                logger.debug("Node {}. Cannot stop movement, no direction known", config.id);
                return;
            }
            ZwaveJSChannelConfiguration targetChannelConfig = getChannelConfiguration(targetChannel);
            NodeSetValueCommand zwaveCommand = new NodeSetValueCommand(config.id, targetChannelConfig);
            zwaveCommand.value = false;
            rollerShutterCapability.setDirection(false, false);
            bridgeHandler.sendCommand(zwaveCommand);
            return;
        }

        // Handle UpDownType: UP or DOWN, respect inversion
        if (command instanceof UpDownType upDownCommand) {
            boolean usesUpChannel = (UpDownType.UP.equals(upDownCommand) && !rollerShutterConfig.isUpDownInverted)
                    || (UpDownType.DOWN.equals(upDownCommand) && rollerShutterConfig.isUpDownInverted);
            ChannelUID targetChannel = usesUpChannel ? rollerShutterCapability.upChannel
                    : rollerShutterCapability.downChannel;
            ZwaveJSChannelConfiguration targetChannelConfig = getChannelConfiguration(targetChannel);
            NodeSetValueCommand zwaveCommand = new NodeSetValueCommand(config.id, targetChannelConfig);
            zwaveCommand.value = true;
            boolean isMovingUp = UpDownType.UP.equals(upDownCommand);
            rollerShutterCapability.setDirection(isMovingUp, !isMovingUp);
            bridgeHandler.sendCommand(zwaveCommand);
            return;
        }

        // Handle PercentType: set position, respect inversion and Z-Wave 99 convention
        if (command instanceof PercentType percentTypeCommand) {
            NodeSetValueCommand zwaveCommand = new NodeSetValueCommand(config.id,
                    getChannelConfiguration(rollerShutterCapability.dimmerChannel));
            int value = percentTypeCommand.intValue();
            if (rollerShutterConfig.inverted) {
                value = 100 - value;
            }
            if (value == 100) {
                value = 99;
            }
            zwaveCommand.value = value;
            bridgeHandler.sendCommand(zwaveCommand);
            return;
        }

        // Unsupported command type
        logger.debug("Node {}. Unsupported command type {} for roller shutter", config.id,
                command.getClass().getSimpleName());
    }

    @Override
    public void handleCommand(ChannelUID channelUID, Command command) {
        logger.debug("Node {}. Processing command {} type {} for channel {}", config.id, command,
                command.getClass().getSimpleName(), channelUID);
        ZwaveJSBridgeHandler handler = getBridgeHandler();
        if (handler == null || !handler.getThing().getStatus().equals(ThingStatus.ONLINE)) {
            logger.warn("Node {}. Bridge handler is null or Bridge is offline, cannot process command", config.id);
            return;
        }

        Channel channel = thing.getChannel(channelUID);
        if (channel == null) {
            logger.debug("Channel {} not found", channelUID);
            return;
        }

        ZwaveJSChannelConfiguration channelConfig = getChannelConfiguration(channel);
        ColorCapability colorCap = colorCapabilities.get(channelConfig.endpoint);
        if (colorCap == null) {
            processCommand(handler, channel, channelConfig, null, command);
        } else {
            // Keep color and brightness writes together so a later OFF cannot be overtaken.
            synchronized (colorCap) {
                processCommand(handler, channel, channelConfig, colorCap, command);
            }
        }
    }

    private void processCommand(ZwaveJSBridgeHandler handler, Channel channel,
            ZwaveJSChannelConfiguration channelConfig, @Nullable ColorCapability colorCap, Command command) {
        ChannelUID channelUID = channel.getUID();
        RollerShutterCapability rollerShutterCapability = rollerShutterCapabilities.get(channelConfig.endpoint);
        if (rollerShutterCapability != null
                && rollerShutterCapability.rollerShutterChannelId.equals(channel.getUID().getId())) {
            handleCommandRollerShutterCommand(handler, channel, command, rollerShutterCapability);
            return;
        }

        NodeSetValueCommand zwaveCommand = new NodeSetValueCommand(config.id, channelConfig);
        // Handle RefreshType
        if (command instanceof RefreshType) {
            if (channelConfig.readProperty == null) {
                logger.debug("Node {}. Channel {} is not readable, ignoring refresh", config.id, channelUID);
                return;
            }
            handler.sendCommand(new NodeGetValueCommand(config.id, channelConfig));
            return;
        }

        if (colorCap != null && colorCap.colorChannels.contains(channelUID)
                && colorCap.dimmerChannel instanceof ChannelUID dimmerChannel) {
            if (command instanceof HSBType colorCommand) {
                // Resending full RGB values for dimming or OFF can turn the light back on.
                if (PercentType.ZERO.equals(colorCommand.getBrightness())
                        || isSameColor(colorCap, channelUID, colorCommand)) {
                    handleCommand(dimmerChannel, colorCommand.getBrightness());
                    return;
                }
            } else if (command instanceof OnOffType || command instanceof PercentType) {
                handleCommand(dimmerChannel, command);
                return;
            }
        }

        if (command instanceof OnOffType onOffCommand) {
            zwaveCommand.value = handleOnOffTypeCommand(channelConfig.inverted, channel, colorCap, onOffCommand);
        } else if (command instanceof HSBType hsbTypeCommand) {
            zwaveCommand.value = handleHSBTypeCommand(channel, colorCap, hsbTypeCommand);
        } else if (command instanceof QuantityType<?> quantityCommand) {
            zwaveCommand.value = handleQuantityTypeCommand(channelConfig, quantityCommand);
        } else if (command instanceof PercentType percentTypeCommand) {
            zwaveCommand.value = handlePercentTypeCommand(channel, colorCap, channelConfig, percentTypeCommand);
        } else if (command instanceof DecimalType decimalCommand) {
            zwaveCommand.value = decimalCommand.doubleValue() / channelConfig.factor;
        } else if (command instanceof DateTimeType dateTimeCommand) {
            throw new UnsupportedOperationException(dateTimeCommand.toString() + " is currently not supported");
        } else if (command instanceof IncreaseDecreaseType increaseDecreaseCommand) {
            throw new UnsupportedOperationException(increaseDecreaseCommand.toString() + " is currently not supported");
        } else if (command instanceof NextPreviousType nextPreviousCommand) {
            throw new UnsupportedOperationException(nextPreviousCommand.toString() + " is currently not supported");
        } else if (command instanceof PlayPauseType playPauseCommand) {
            throw new UnsupportedOperationException(playPauseCommand.toString() + " is currently not supported");
        } else if (command instanceof PointType pointCommand) {
            throw new UnsupportedOperationException(pointCommand.toString() + " is currently not supported");
        } else if (command instanceof RewindFastforwardType rewindFastforwardCommand) {
            throw new UnsupportedOperationException(
                    rewindFastforwardCommand.toString() + " is currently not supported");
        } else if (command instanceof StopMoveType stopMoveCommand) {
            throw new UnsupportedOperationException(stopMoveCommand + " is currently not supported");
        } else if (command instanceof StringListType stringListCommand) {
            throw new UnsupportedOperationException(stringListCommand.toString() + " is currently not supported");
        } else if (command instanceof UpDownType upDownCommand) {
            throw new UnsupportedOperationException(upDownCommand.toString() + " is currently not supported");
        } else if (command instanceof StringType stringCommand) {
            zwaveCommand.value = stringCommand.toString();
        }
        if (zwaveCommand.value != null) {
            handler.sendCommand(zwaveCommand);
            if (command instanceof HSBType colorCommand && colorCap != null
                    && colorCap.colorChannels.contains(channelUID)
                    && colorCap.dimmerChannel instanceof ChannelUID dimmerChannel) {
                handleCommand(dimmerChannel, colorCommand.getBrightness());
            }
        }
    }

    private boolean isSameColor(ColorCapability colorCap, ChannelUID channelUID, HSBType command) {
        HSBType reportedColor = colorCap.cachedColors.get(channelUID);
        return reportedColor != null && colorCap.confirmedRgbChannels.contains(channelUID)
                && Arrays.equals(fullBrightnessRgb(reportedColor), fullBrightnessRgb(command));
    }

    private int[] fullBrightnessRgb(HSBType color) {
        return ColorUtil.hsbToRgb(new HSBType(color.getHue(), color.getSaturation(), PercentType.HUNDRED));
    }

    private @Nullable Object handleOnOffTypeCommand(boolean isInverted, Channel channel,
            @Nullable ColorCapability colorCapability, OnOffType onOffCommand) {
        // If this is a color channel, delegate to percent type logic (0% or 100%)
        if (colorCapability != null && colorCapability.colorChannels.contains(channel.getUID())) {
            PercentType percent = switch (onOffCommand) {
                case OFF -> PercentType.ZERO;
                case ON -> PercentType.HUNDRED;
            };
            return handlePercentTypeCommand(channel, colorCapability, getChannelConfiguration(channel), percent);
        }

        // For non-inverted dimmers, ON restores the last value.
        if (CoreItemFactory.DIMMER.equals(channel.getAcceptedItemType())) {
            return switch (onOffCommand) {
                case ON -> isInverted ? 0 : 255;
                case OFF -> isInverted ? 99 : 0;
            };
        }

        // For other types, handle inversion if needed.
        return switch (onOffCommand) {
            case ON -> !isInverted;
            case OFF -> isInverted;
        };
    }

    private @Nullable Object handlePercentTypeCommand(Channel channel, @Nullable ColorCapability colorCap,
            ZwaveJSChannelConfiguration channelConfiguration, PercentType percentTypeCommand) {
        if (colorCap != null && colorCap.colorChannels.contains(channel.getUID())) {
            // Color channel: delegate to HSB handler
            HSBType color = colorCap.cachedColors.getOrDefault(channel.getUID(), HSBType.BLACK);
            return handleHSBTypeCommand(channel, colorCap,
                    new HSBType(color.getHue(), color.getSaturation(), percentTypeCommand));
        }

        if (colorCap != null && channel.getUID().equals(colorCap.colorTempChannel)) {
            int byteValue = Math.max(0, Math.min(255, percentTypeCommand.intValue() * 255 / 100));
            if (colorCap.warmWhiteChannel instanceof ChannelUID warmWhiteChannel) {
                scheduler.submit(() -> handleCommand(warmWhiteChannel, new DecimalType(byteValue)));
            }
            if (colorCap.coldWhiteChannel instanceof ChannelUID coldWhiteChannel) {
                scheduler.submit(() -> handleCommand(coldWhiteChannel, new DecimalType(255 - byteValue)));
            }
            return null;
        }

        // For non-color channels:
        int value = percentTypeCommand.intValue();

        // Apply inversion if needed (invert value for inverted channels)
        if (channelConfiguration.inverted) {
            value = 100 - value;
        }

        // For dimmer item types, 100% is mapped to 99 (Z-Wave convention / zero based value)
        if (CoreItemFactory.DIMMER.equals(channel.getAcceptedItemType()) && value == 100) {
            return 99;
        }
        return value;
    }

    private @Nullable Object handleHSBTypeCommand(Channel channel, @Nullable ColorCapability colorCap,
            HSBType hsbTypeCommand) {
        int[] rgb = fullBrightnessRgb(hsbTypeCommand);
        if (colorCap != null && colorCap.colorChannels.contains(channel.getUID())) {
            colorCap.pendingRgb = rgb;
            colorCap.confirmedRgbChannels.clear();
        }

        if (channel.getUID().getId().contains(HEX)) {
            return "%02X%02X%02X".formatted(rgb[0], rgb[1], rgb[2]);
        } else {
            Map<String, Integer> colorMap = new HashMap<>();
            colorMap.put(RED, rgb[0]);
            colorMap.put(GREEN, rgb[1]);
            colorMap.put(BLUE, rgb[2]);

            if (colorCap != null) {
                if (colorCap.coldWhiteChannel != null) {
                    colorMap.put(COLD_WHITE, 0);
                }
                if (colorCap.warmWhiteChannel != null) {
                    colorMap.put(WARM_WHITE, 0);
                }
            }

            return colorMap;
        }
    }

    private @Nullable Object handleQuantityTypeCommand(ZwaveJSChannelConfiguration channelConfig,
            QuantityType<?> quantityCommand) {
        Unit<?> unit = UnitUtils.parseUnit(channelConfig.incomingUnit);
        if (unit == null) {
            logger.warn("Invalid unit '{}', unable to process.", channelConfig.incomingUnit);
            return null;
        }

        return Objects.requireNonNull(quantityCommand.toUnit(unit)).doubleValue() / channelConfig.factor;
    }

    @Override
    public void initialize() {
        long initializationGeneration;
        synchronized (nodeDefinitionUpdateLock) {
            disposed = false;
            initializationGeneration = ++nodeDefinitionUpdateGeneration;
            updateStatusAfterNodeDefinitionChange = false;
            cancelPendingNodeDefinitionUpdate();
        }
        ZwaveJSNodeConfiguration config = this.config = getConfigAs(ZwaveJSNodeConfiguration.class);

        if (!config.isValid()) {
            updateStatus(ThingStatusDetail.CONFIGURATION_ERROR, "@text/offline.conf-error.id-invalid");
            return;
        }

        if (getBridge() == null) {
            logger.debug("Bridge unavailable while initializing Thing: {}", thing.getUID());
            return;
        }
        updateStatus(ThingStatus.UNKNOWN);

        executorService.execute(() -> internalInitialize(initializationGeneration));
    }

    public @Nullable ZwaveJSBridgeHandler getBridgeHandler() {
        Bridge bridge = getBridge();
        if (bridge == null) {
            logger.trace("Node {}. Prevented initialisation as bridge is null", config.id);
            return null;
        }
        if (bridge.getHandler() instanceof ZwaveJSBridgeHandler handler) {
            return handler;
        }
        return null;
    }

    private void internalInitialize() {
        long generation;
        synchronized (nodeDefinitionUpdateLock) {
            if (disposed) {
                return;
            }
            generation = ++nodeDefinitionUpdateGeneration;
            updateStatusAfterNodeDefinitionChange = false;
            cancelPendingNodeDefinitionUpdate();
        }
        internalInitialize(generation);
    }

    private void internalInitialize(long generation) {
        if (!isNodeDefinitionUpdateCurrent(generation)) {
            return;
        }
        ZwaveJSBridgeHandler handler = getBridgeHandler();
        if (handler == null) {
            updateStatusIfCurrent(generation, ThingStatus.OFFLINE, ThingStatusDetail.BRIDGE_OFFLINE, null);
            return;
        }

        if (!handler.getThing().getStatus().equals(ThingStatus.ONLINE)) {
            updateStatusIfCurrent(generation, ThingStatus.OFFLINE, ThingStatusDetail.BRIDGE_OFFLINE, null);
            return;
        }
        synchronized (nodeDefinitionUpdateLock) {
            if (!isNodeDefinitionUpdateCurrentLocked(generation)) {
                return;
            }
            handler.registerNodeListener(this);
        }
        Node nodeDetails = handler.requestNodeDetails(config.id);
        if (nodeDetails == null) {
            updateStatusIfCurrent(generation, ThingStatus.OFFLINE, ThingStatusDetail.CONFIGURATION_ERROR,
                    "@text/offline.conf-error.no-node-details");
            return;
        }
        if (Status.DEAD == nodeDetails.status) {
            updateStatusIfCurrent(generation, ThingStatus.OFFLINE, ThingStatusDetail.COMMUNICATION_ERROR,
                    "@text/offline.comm-error.dead-node");
            return;
        }
        if (!nodeDetails.ready) {
            logger.debug("Node {}. Deferring setup until the node is ready", config.id);
            return;
        }
        if (!setupThing(nodeDetails, generation)) {
            updateStatusIfCurrent(generation, ThingStatus.OFFLINE, ThingStatusDetail.CONFIGURATION_ERROR,
                    "@text/offline.conf-error.build-channels-failed");
            return;
        }
        updateStatusIfCurrent(generation, ThingStatus.ONLINE, ThingStatusDetail.NONE, null);
    }

    @Override
    public void bridgeStatusChanged(ThingStatusInfo bridgeStatusInfo) {
        internalInitialize();
    }

    @Override
    public boolean onNodeStateChanged(Event event) {
        logger.trace("Node {}. State changed event", config.id);

        // Handle configuration value updates
        if (!configurationAsChannels && CONFIGURATION_COMMAND_CLASSES.contains(event.args.commandClass)) {
            if (event.args.newValue == null) {
                logger.debug("Node {}. Configuration value not set, because it is null.", config.id);
                return false;
            }
            ConfigMetadata details = new ConfigMetadata(getId(), event);
            Configuration configuration = editConfiguration();
            configuration.put(details.id, event.args.newValue);
            updateConfiguration(configuration);
            return true;
        }

        // Handle channel state updates
        ChannelMetadata metadata = new ChannelMetadata(getId(), event);
        if (metadata.isIgnoredCommandClass(event.args.commandClassName)) {
            return true;
        }
        // ZUI reports value changes for both read and write channels. Only process the first.
        if (!ChannelMetadata.isFirstOrNotMapped(event.args.propertyName)) {
            return true;
        }

        String channelId = metadata.id;
        logger.trace("Getting the configuration for linked channel {}", metadata.id);
        Channel channel = thing.getChannel(metadata.id);
        if (channel == null) {
            logger.debug("Node {}. Channel {} not found, ignoring event", config.id, channelId);
            return false;
        }

        ZwaveJSChannelConfiguration channelConfig = getChannelConfiguration(channel);

        RollerShutterCapability rollerShutterCapability = rollerShutterCapabilities.get(channelConfig.endpoint);
        boolean isRollerShutterRelatedCommand = (rollerShutterCapability != null
                && (channelId.equals(rollerShutterCapability.dimmerChannel.getId())
                        || channelId.equals(rollerShutterCapability.upChannel.getId())
                        || channelId.equals(rollerShutterCapability.downChannel.getId())));

        ColorCapability colorCap = colorCapabilities.get(channelConfig.endpoint);
        if (!isRollerShutterRelatedCommand && !isLinked(channelId)
                && !isColorRelatedChannel(channel.getUID(), colorCap)) {
            return true;
        }

        State state = metadata.setState(event.args.newValue, Objects.requireNonNull(channel.getAcceptedItemType()),
                channelConfig.incomingUnit, channelConfig.inverted, channelConfig.factor);

        if (state == null) {
            return true;
        }

        // Handle color and color temperature state updates
        if (colorCap != null) {
            state = handleColorUpdate(colorCap, state, channel, event.args.newValue);
            state = handleColorTemperatureUpdate(colorCap, state, channel, channelConfig);
        }

        if (isRollerShutterRelatedCommand && rollerShutterCapability != null) {
            State rollerShutterState = null;
            ZwaveJSChannelConfiguration rollerShutterConfig = getChannelConfiguration(
                    rollerShutterCapability.rollerShutterChannelId);
            boolean isUpDownInverted = rollerShutterConfig.isUpDownInverted;
            if (event.args.newValue instanceof Number newValue) {
                rollerShutterCapability.setPosition(newValue.intValue(), isUpDownInverted);
                rollerShutterState = metadata.setState(event.args.newValue,
                        Objects.requireNonNull(channel.getAcceptedItemType()), channelConfig.incomingUnit,
                        rollerShutterConfig.inverted, channelConfig.factor);
            } else if (event.args.newValue instanceof Boolean newValue) {
                boolean isCommandForUp = channelId.equals(rollerShutterCapability.upChannel.getId());
                boolean isCommandForDown = channelId.equals(rollerShutterCapability.downChannel.getId());

                if (isCommandForUp && !isUpDownInverted || isCommandForDown && isUpDownInverted) {
                    rollerShutterCapability.setDirectionUp(newValue);
                    if (newValue) {
                        rollerShutterState = UpDownType.UP;
                    }
                } else if (isCommandForDown && !isUpDownInverted || isCommandForUp && isUpDownInverted) {
                    rollerShutterCapability.setDirectionDown(newValue);
                    if (newValue) {
                        rollerShutterState = UpDownType.DOWN;
                    }
                }
            }
            if (rollerShutterState != null) {
                try {
                    updateState(rollerShutterCapability.rollerShutterChannelId, rollerShutterState);
                } catch (IllegalArgumentException e) {
                    logger.warn("Node {}. Error updating state for channel {} with value {}:{}. {}", event.nodeId,
                            channelId, state.getClass().getSimpleName(), state.toFullString(), e.getMessage());
                }
            }
        }

        try {
            updateState(channelId, state);
        } catch (IllegalArgumentException e) {
            logger.warn("Node {}. Error updating state for channel {} with value {}:{}. {}", event.nodeId, channelId,
                    state.getClass().getSimpleName(), state.toFullString(), e.getMessage());
        }

        return true;
    }

    private boolean isColorRelatedChannel(ChannelUID channelUID, @Nullable ColorCapability colorCapability) {
        return colorCapability != null && (colorCapability.colorChannels.contains(channelUID)
                || channelUID.equals(colorCapability.dimmerChannel)
                || channelUID.equals(colorCapability.warmWhiteChannel)
                || channelUID.equals(colorCapability.coldWhiteChannel));
    }

    /**
     * If the channel has a matching {@link ColorCapability} that supports color channel then either:
     *
     * <li>If the new {@link State} is an {@link HSBType} and the target channel is in the {@link ColorCapability}'s set
     * of color channels then return a new {@link HSBType} derived from the new HS parts plus the cached B part, or</li>
     *
     * <li>If the new {@link State} is a {@link PercentType} and the channel's accepted item type is 'Dimmer' then
     * update the {@link ColorCapability}'s cached B part, and notify all other channel's whose accepted item type is
     * 'Color' with the new HSB value.</li>
     * <p>
     *
     * @param colorCapability the colorCapability for this endpoint, which may be null
     * @param newState the incoming state from the web socket
     * @param targetChannel the target channel
     * @param channelConfig the target channelconfiguration
     *
     * @return either the incoming state or the newly updated one
     */
    private State handleColorUpdate(@Nullable ColorCapability colorCapability, State newState, Channel targetChannel,
            @Nullable Object rawValue) {
        if (colorCapability == null || colorCapability.colorChannels.isEmpty()) {
            return newState;
        }

        synchronized (colorCapability) {
            ChannelUID targetUID = targetChannel.getUID();
            if (colorCapability.colorChannels.contains(targetUID)) {
                if (newState instanceof HSBType color) {
                    colorCapability.cachedColors.put(targetUID, color);
                    boolean hasRgb = rawValue instanceof String || rawValue instanceof Map<?, ?> map
                            && Stream.of(RED, GREEN, BLUE).anyMatch(
                                    component -> map.get(component) instanceof Number value && value.intValue() > 0)
                            && Stream.of(WARM_WHITE, COLD_WHITE).noneMatch(
                                    component -> map.get(component) instanceof Number value && value.intValue() > 0);
                    int @Nullable [] pendingRgb = colorCapability.pendingRgb;
                    if (hasRgb && !PercentType.ZERO.equals(color.getBrightness())
                            && (pendingRgb == null || Arrays.equals(pendingRgb, fullBrightnessRgb(color)))) {
                        colorCapability.pendingRgb = null;
                        colorCapability.confirmedRgbChannels.add(targetUID);
                    } else {
                        colorCapability.confirmedRgbChannels.remove(targetUID);
                    }
                    return new HSBType(color.getHue(), color.getSaturation(), colorCapability.cachedBrightness);
                }
                colorCapability.cachedColors.remove(targetUID);
                colorCapability.confirmedRgbChannels.remove(targetUID);
            } else if (targetUID.equals(colorCapability.dimmerChannel) && newState instanceof PercentType brightness) {
                colorCapability.cachedBrightness = brightness;
                colorCapability.cachedColors.forEach((channelUID, color) -> updateState(channelUID,
                        new HSBType(color.getHue(), color.getSaturation(), brightness)));
            }
        }
        return newState;
    }

    /**
     * If the channel has a matching {@link ColorCapability} that supports color temperature commands, the target
     * channel UID matches the ColorCapability's warm or cold white UID, and new {@link State} is a {@link Number}
     * then update the color temperature cache with the appropriate new value, and update the color temperature channel
     * respectively.
     *
     * @param colorCapability the colorCapability for this endpoint, which may be null
     * @param newState the incoming state from the web socket
     * @param targetChannel the target channel
     * @param channelConfig the target channelconfiguration
     *
     * @return the incoming state
     */
    private State handleColorTemperatureUpdate(@Nullable ColorCapability colorCapability, State newState,
            Channel targetChannel, ZwaveJSChannelConfiguration channelConfig) {
        if (colorCapability == null || colorCapability.colorTempChannel == null) {
            return newState;
        }

        synchronized (colorCapability) {
            boolean isWarmTarget = targetChannel.getUID().equals(colorCapability.warmWhiteChannel);
            boolean isColdTarget = targetChannel.getUID().equals(colorCapability.coldWhiteChannel);

            if ((isWarmTarget || isColdTarget) && newState instanceof Number number) {
                if (isWarmTarget) {
                    colorCapability.cachedWarmWhite = number;
                }
                if (isColdTarget) {
                    colorCapability.cachedColdWhite = number;
                }

                State colorTemp = UnDefType.UNDEF;
                int warm = colorCapability.cachedWarmWhite.intValue();
                int cold = colorCapability.cachedColdWhite.intValue();

                int colorTempPercent = -1;
                if (warm > 0 && cold > 0) {
                    colorTempPercent = warm * 100 / (warm + cold);
                } else if (warm >= 0) {
                    colorTempPercent = warm * 100 / 255;
                } else if (cold >= 0) {
                    colorTempPercent = (255 - cold) * 100 / 255;
                }

                if (colorTempPercent >= 0) {
                    colorTemp = new PercentType(Math.max(0, Math.min(100, colorTempPercent)));
                    updateState(Objects.requireNonNull(colorCapability.colorTempChannel), colorTemp);
                } else {
                    updateState(Objects.requireNonNull(colorCapability.colorTempChannel), UnDefType.UNDEF);
                }
            }
        }

        return newState;
    }

    @Override
    public void onNodeDead(Event event) {
        logger.trace("Node {}. Dead", config.id);
        updateStatus(ThingStatusDetail.COMMUNICATION_ERROR, "@text/offline.comm-error.dead-node");
    }

    @Override
    public void onNodeRemoved(Event event) {
        logger.trace("Node {}. Removed", config.id);
        synchronized (nodeDefinitionUpdateLock) {
            nodeDefinitionUpdateGeneration++;
            updateStatusAfterNodeDefinitionChange = false;
            cancelPendingNodeDefinitionUpdate();
            updateStatus(ThingStatusDetail.GONE, "@text/offline.conf-error.node-removed");
        }
    }

    @Override
    public void onNodeAlive(Event event) {
        logger.trace("Node {}. Alive", config.id);
        updateStatus(ThingStatus.ONLINE);
    }

    @Override
    public void onNodeReady(Node node) {
        logger.debug("Node {}. Ready, rebuilding channels and configuration", config.id);
        if (node.nodeId != config.id || !node.ready) {
            logger.debug("Node {}. Ignoring invalid ready state for node {}", config.id, node.nodeId);
            return;
        }
        scheduleNodeDefinitionUpdate(node, 0, true);
    }

    @Override
    public void onNodeDefinitionChanged(Node node) {
        logger.debug("Node {}. Definition changed, reconciling channels and configuration", config.id);
        if (node.nodeId != config.id || !node.ready) {
            logger.debug("Node {}. Ignoring invalid definition update for node {}", config.id, node.nodeId);
            return;
        }
        scheduleNodeDefinitionUpdate(node, NODE_DEFINITION_DEBOUNCE_MILLIS, false);
    }

    @Override
    public void onNodeAwake(Event event) {
        logger.trace("Node {}. Awake", config.id);
        updateState(getStatisticsChannelUID(CHANNEL_STATISTICS_LAST_AWAKE), new DateTimeType(Instant.now()));
    }

    private void scheduleNodeDefinitionUpdate(Node node, long delayMillis, boolean updateStatus) {
        synchronized (nodeDefinitionUpdateLock) {
            if (disposed) {
                return;
            }
            updateStatusAfterNodeDefinitionChange |= updateStatus;
            long generation = ++nodeDefinitionUpdateGeneration;
            cancelPendingNodeDefinitionUpdate();
            pendingNodeDefinitionUpdate = executorService.schedule(() -> reconcileNodeDefinition(node, generation),
                    delayMillis, TimeUnit.MILLISECONDS);
        }
    }

    private void reconcileNodeDefinition(Node node, long generation) {
        if (!isNodeDefinitionUpdateCurrent(generation)) {
            return;
        }
        boolean successful = setupThing(node, generation);
        NodeDefinitionUpdateCompletion completion = completeNodeDefinitionUpdate(generation);
        if (!completion.current()) {
            return;
        }
        if (!successful) {
            if (completion.updateStatus()) {
                updateStatusIfCurrent(generation, ThingStatus.OFFLINE, ThingStatusDetail.CONFIGURATION_ERROR,
                        "@text/offline.conf-error.build-channels-failed");
                return;
            }
            logger.debug("Node {}. Unable to reconcile updated definition", config.id);
            return;
        }
        if (completion.updateStatus()) {
            updateStatusIfCurrent(generation, ThingStatus.ONLINE, ThingStatusDetail.NONE, null);
        }
    }

    private NodeDefinitionUpdateCompletion completeNodeDefinitionUpdate(long generation) {
        synchronized (nodeDefinitionUpdateLock) {
            if (disposed || generation != nodeDefinitionUpdateGeneration) {
                return new NodeDefinitionUpdateCompletion(false, false);
            }
            pendingNodeDefinitionUpdate = null;
            boolean updateStatus = updateStatusAfterNodeDefinitionChange;
            return new NodeDefinitionUpdateCompletion(true, updateStatus);
        }
    }

    private void updateStatusIfCurrent(long generation, ThingStatus status, ThingStatusDetail statusDetail,
            @Nullable String description) {
        synchronized (nodeDefinitionUpdateLock) {
            if (!isNodeDefinitionUpdateCurrentLocked(generation)) {
                return;
            }
            updateStatusAfterNodeDefinitionChange = false;
            updateStatus(status, statusDetail, description);
        }
    }

    private boolean isNodeDefinitionUpdateCurrent(long generation) {
        synchronized (nodeDefinitionUpdateLock) {
            return isNodeDefinitionUpdateCurrentLocked(generation);
        }
    }

    private boolean isNodeDefinitionUpdateCurrentLocked(long generation) {
        return !disposed && generation == nodeDefinitionUpdateGeneration;
    }

    private void cancelPendingNodeDefinitionUpdate() {
        ScheduledFuture<?> pendingUpdate = pendingNodeDefinitionUpdate;
        if (pendingUpdate != null) {
            pendingUpdate.cancel(false);
            pendingNodeDefinitionUpdate = null;
        }
    }

    private record NodeDefinitionUpdateCompletion(boolean current, boolean updateStatus) {
    }

    @Override
    public void onStatisticsUpdated(Statistics statistics) {
        updateState(getStatisticsChannelUID(CHANNEL_STATISTICS_COMMANDS_TX), new DecimalType(statistics.commandsTX));
        updateState(getStatisticsChannelUID(CHANNEL_STATISTICS_COMMANDS_RX), new DecimalType(statistics.commandsRX));
        updateState(getStatisticsChannelUID(CHANNEL_STATISTICS_COMMANDS_DROPPED_TX),
                new DecimalType(statistics.commandsDroppedTX));
        updateState(getStatisticsChannelUID(CHANNEL_STATISTICS_COMMANDS_DROPPED_RX),
                new DecimalType(statistics.commandsDroppedRX));
        updateState(getStatisticsChannelUID(CHANNEL_STATISTICS_TIMEOUT_RESPONSE),
                new DecimalType(statistics.timeoutResponse));

        Instant lastSeen = statistics.lastSeen;
        if (lastSeen != null) {
            updateState(getStatisticsChannelUID(CHANNEL_STATISTICS_LAST_SEEN), new DateTimeType(lastSeen));
        }
        Double rtt = statistics.rtt;
        if (rtt != null) {
            updateState(getStatisticsChannelUID(CHANNEL_STATISTICS_RTT),
                    new QuantityType<>(rtt, MetricPrefix.MILLI(Units.SECOND)));
        }
        Integer rssi = statistics.rssi;
        if (rssi != null) {
            updateState(getStatisticsChannelUID(CHANNEL_STATISTICS_RSSI), rssi >= MIN_RSSI_ERROR_VALUE ? UnDefType.UNDEF
                    : new QuantityType<>(rssi, Units.DECIBEL_MILLIWATTS));
        }
    }

    private ChannelUID getStatisticsChannelUID(String channelId) {
        return new ChannelUID(thing.getUID(), CHANNEL_GROUP_STATISTICS, channelId);
    }

    @Override
    public Integer getId() {
        return this.config.id;
    }

    private boolean setupThing(Node node, long generation) {
        logger.debug("Node {}. Building channels and configuration, containing {} values", node.nodeId,
                node.values.size());

        boolean generatedConfigurationAsChannels = Objects.requireNonNull(getBridge()).getConfiguration()
                .as(ZwaveJSBridgeConfiguration.class).configurationChannels;

        ZwaveJSTypeGeneratorResult result;
        try {
            result = typeGenerator.generate(thing.getUID(), node, generatedConfigurationAsChannels);
        } catch (Exception e) {
            logger.warn("Node {}. Error generating type information", node.nodeId, e);
            return false;
        }

        // Definition events and disposal invalidate generations under this lock. Keep the publication phase under the
        // same lock so a generation cannot be revoked between validation and a framework update.
        synchronized (nodeDefinitionUpdateLock) {
            if (!isNodeDefinitionUpdateCurrentLocked(generation)) {
                return true;
            }

            configurationAsChannels = generatedConfigurationAsChannels;
            ThingBuilder builder = editThing();
            boolean thingChanged = false;

            // Update location if needed
            if (!result.location.equals(getThing().getLocation()) && !result.location.isBlank()) {
                builder.withLocation(result.location);
                thingChanged = true;
            }

            // Update channels
            ChannelUpdate channelUpdate = updateChannels(builder, result);
            builder = channelUpdate.builder();
            thingChanged |= channelUpdate.changed();

            colorCapabilities = result.colorCapabilities;
            if (logger.isDebugEnabled()) {
                colorCapabilities.forEach((e, c) -> logger.debug("Node {}. Endpoint {}, {}", node.nodeId, e, c));
            }
            rollerShutterCapabilities = result.rollerShutterCapabilities;
            if (logger.isDebugEnabled()) {
                rollerShutterCapabilities
                        .forEach((e, c) -> logger.debug("Node {}. Endpoint {}, {}", node.nodeId, e, c));
            }
            if (thingChanged) {
                updateThing(builder.build());
            }

            if (!isNodeDefinitionUpdateCurrentLocked(generation)) {
                return true;
            }

            // Initialize state for channels and configuration
            initializeChannelAndConfigState(node, result);
            initializeStatisticsState(node);

            if (!isNodeDefinitionUpdateCurrentLocked(generation)) {
                return true;
            }

            // Update properties in case the device had a firmware update or something
            updateNodeProperties(node);

            return true;
        }
    }

    /**
     * Updates the channels of a ThingBuilder based on the provided ZwaveJSTypeGeneratorResult.
     * Replaces changed generated channel definitions while preserving user-controlled configuration.
     * 
     * <p>
     * This method performs the following actions:
     * <ul>
     * <li>Removes channels from the ThingBuilder that are no longer part of the result.</li>
     * <li>Adds new channels from the result that are not already present in the ThingBuilder.</li>
     * <li>Replaces channels whose generated definition changed, retaining user configuration.</li>
     * <li>Sets a semantic equipment tag for the ThingBuilder if applicable.</li>
     * </ul>
     * 
     * @param builder The {@link ThingBuilder} to update.
     * @param result The {@link ZwaveJSTypeGeneratorResult} containing the updated channel information.
     * @return The updated {@link ThingBuilder}.
     */
    private ChannelUpdate updateChannels(ThingBuilder builder, ZwaveJSTypeGeneratorResult result) {
        Map<String, Channel> existingChannelEntries = thing.getChannels().stream()
                .collect(Collectors.toMap(channel -> channel.getUID().getId(), channel -> channel));
        boolean changed = false;
        ThingHandlerCallback callback = getCallback();
        if (callback != null) {
            changed = addMissingStatisticsChannels(builder, existingChannelEntries, callback);
        }

        // remove channels that are no longer part of the thing
        for (Map.Entry<String, Channel> existingEntry : existingChannelEntries.entrySet()) {
            if (!CHANNEL_GROUP_STATISTICS.equals(existingEntry.getValue().getUID().getGroupId())
                    && !result.channels.containsKey(existingEntry.getKey())) {
                logger.trace("Node {}. Removing {} channel", this.config.id, existingEntry.getKey());
                builder.withoutChannel(existingEntry.getValue().getUID());
                changed = true;
            }
        }

        // Add new channels that are not already present
        for (Map.Entry<String, Channel> newEntry : result.channels.entrySet()) {
            Channel existingChannel = existingChannelEntries.get(newEntry.getKey());
            if (existingChannel == null) {
                logger.trace("Node {}. Adding {} channel", this.config.id, newEntry.getKey());
                builder.withChannel(newEntry.getValue());
                changed = true;
            } else {
                Channel updatedChannel = preserveUserConfiguration(existingChannel, newEntry.getValue());
                if (!existingChannel.equals(updatedChannel)) {
                    logger.trace("Node {}. Updating {} channel", this.config.id, newEntry.getKey());
                    builder.withoutChannel(existingChannel.getUID());
                    builder.withChannel(updatedChannel);
                    changed = true;
                }
            }
        }

        SemanticTag equipmentTag = getEquipmentTag(result.channels.values());
        if (equipmentTag != null) {
            logger.debug("Node {}. Setting semantic equipment tag {}", this.config.id, equipmentTag);
            if (!equipmentTag.getName().equals(thing.getSemanticEquipmentTag())) {
                builder.withSemanticEquipmentTag(equipmentTag);
                changed = true;
            }
        } else {
            logger.debug("Node {}. No semantic equipment tag set", this.config.id);
        }

        return new ChannelUpdate(builder, changed);
    }

    private boolean addMissingStatisticsChannels(ThingBuilder builder, Map<String, Channel> existingChannelEntries,
            ThingHandlerCallback callback) {
        boolean changed = false;
        ChannelGroupUID groupUID = new ChannelGroupUID(thing.getUID(), CHANNEL_GROUP_STATISTICS);
        ChannelGroupTypeUID groupTypeUID = new ChannelGroupTypeUID(BINDING_ID, CHANNEL_GROUP_STATISTICS);
        for (ChannelBuilder channelBuilder : callback.createChannelBuilders(groupUID, groupTypeUID)) {
            Channel channel = channelBuilder.build();
            if (!existingChannelEntries.containsKey(channel.getUID().getId())) {
                builder.withChannel(channel);
                changed = true;
            }
        }
        return changed;
    }

    private Channel preserveUserConfiguration(Channel existingChannel, Channel generatedChannel) {
        Configuration configuration = new Configuration(existingChannel.getConfiguration());
        Configuration generatedConfiguration = generatedChannel.getConfiguration();

        for (String key : GENERATED_CHANNEL_CONFIGURATION) {
            configuration.remove(key);
            if (generatedConfiguration.containsKey(key)) {
                configuration.put(key, generatedConfiguration.get(key));
            }
        }

        return ChannelBuilder.create(generatedChannel).withConfiguration(configuration).build();
    }

    private record ChannelUpdate(ThingBuilder builder, boolean changed) {
    }

    private void initializeChannelAndConfigState(Node node, ZwaveJSTypeGeneratorResult result) {
        // Initialize light source channels even when only their composite channels are linked.
        for (Channel channel : thing.getChannels()) {
            String channelId = channel.getUID().getId();
            if (result.values.containsKey(channelId)) {
                ZwaveJSChannelConfiguration channelConfig = getChannelConfiguration(channel);
                ColorCapability colorCap = colorCapabilities.get(channelConfig.endpoint);
                if (!isLinked(channel.getUID()) && !isColorRelatedChannel(channel.getUID(), colorCap)) {
                    continue;
                }
                ChannelMetadata metadata = result.channelMetadata.get(channelId);
                if (metadata == null) {
                    logger.debug("Node {}. Channel {} has a value but no metadata, skipping initial state", node.nodeId,
                            channelId);
                    continue;
                }
                State state = metadata.setState(Objects.requireNonNull(result.values.get(channelId)),
                        Objects.requireNonNull(channel.getAcceptedItemType()), channelConfig.incomingUnit,
                        channelConfig.inverted, channelConfig.factor);
                if (state != null) {
                    // Initialize color and color temperature channels
                    state = handleColorUpdate(colorCap, state, channel,
                            Objects.requireNonNull(result.values.get(channelId)));
                    state = handleColorTemperatureUpdate(colorCap, state, channel, channelConfig);
                    try {
                        updateState(channel.getUID(), state);
                    } catch (IllegalArgumentException e) {
                        logger.warn("Node {}. Error initializing state for channel {} with value {}:{}. {}",
                                node.nodeId, channel.getUID().getId(), state.getClass().getSimpleName(),
                                state.toFullString(), e.getMessage());
                    }
                }
            }
        }

        // Set configuration items if not using configurationAsChannels
        if (!configurationAsChannels) {
            Configuration configuration = editConfiguration();
            List<String> channelIds = thing.getChannels().stream().map(c -> c.getUID().getId()).toList();

            for (Entry<String, Object> entry : result.values.entrySet()) {
                if (!channelIds.contains(entry.getKey())) {
                    logger.trace("Node {}. Setting configuration item {} to {}", node.nodeId, entry.getKey(),
                            entry.getValue());
                    try {
                        Object entryValue = entry.getValue();
                        if (entryValue instanceof Map map) {
                            entryValue = map.toString();
                        }
                        configuration.put(entry.getKey(), entryValue);
                    } catch (IllegalArgumentException e) {
                        logger.warn("Node {}. Error setting configuration item {} to {}: {}", node.nodeId,
                                entry.getKey(), entry.getValue(), e.getMessage());
                    }
                }
            }
            updateConfiguration(configuration);
            logger.debug("Node {}. Done values to configuration items", node.nodeId);
        }
    }

    private void initializeStatisticsState(Node node) {
        Statistics statistics = node.statistics;
        if (statistics != null) {
            onStatisticsUpdated(statistics);
        }

        if ((statistics == null || statistics.lastSeen == null) && node.lastSeen != null) {
            updateState(getStatisticsChannelUID(CHANNEL_STATISTICS_LAST_SEEN), new DateTimeType(node.lastSeen));
        }
    }

    private void updateNodeProperties(Node node) {
        Map<String, String> origProperties = thing.getProperties();
        Map<String, String> properties = new HashMap<>(origProperties);

        properties.put(PROPERTY_NODE_IS_LISTENING, String.valueOf(node.isListening));
        properties.put(PROPERTY_NODE_IS_ROUTING, String.valueOf(node.isRouting));
        properties.put(PROPERTY_NODE_IS_SECURE, String.valueOf(node.isSecure));
        properties.put(PROPERTY_VENDOR, node.deviceConfig != null ? node.deviceConfig.manufacturer : "Unknown");
        properties.put(PROPERTY_MODEL_ID, node.deviceConfig != null ? node.deviceConfig.label : "");
        properties.remove(PROPERTY_NODE_LASTSEEN);
        properties.put(PROPERTY_NODE_FREQ_LISTENING, String.valueOf(node.isFrequentListening));
        properties.put(PROPERTY_FIRMWARE_VERSION, node.firmwareVersion != null ? node.firmwareVersion : "");

        if (!properties.equals(origProperties)) {
            updateProperties(properties);
            logger.debug("Node {} updated thing properties", node.nodeId);
        }
    }

    @Override
    public void dispose() {
        synchronized (nodeDefinitionUpdateLock) {
            disposed = true;
            nodeDefinitionUpdateGeneration++;
            updateStatusAfterNodeDefinitionChange = false;
            cancelPendingNodeDefinitionUpdate();
        }
        Bridge bridge = getBridge();
        if (bridge != null && bridge.getHandler() instanceof ZwaveJSBridgeHandler handler) {
            handler.unregisterNodeListener(this);
        }
        super.dispose();
    }

    private @Nullable SemanticTag getEquipmentTag(Collection<Channel> channels) {
        Set<Integer> commandClassIds = channels.stream()
                .map(channel -> channel.getConfiguration().as(ZwaveJSChannelConfiguration.class))
                .filter(Objects::nonNull).map(config -> Integer.valueOf(config.commandClassId))
                .collect(Collectors.toSet());

        // Find the first matching equipment tag based on command class IDs
        for (Map.Entry<Set<Integer>, SemanticTag> entry : EQUIPMENT_MAP.entrySet()) {
            if (commandClassIds.removeAll(entry.getKey())) {
                return entry.getValue();
            }
        }
        return null;
    }
}
