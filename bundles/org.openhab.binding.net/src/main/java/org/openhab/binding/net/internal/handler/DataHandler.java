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
package org.openhab.binding.net.internal.handler;

import static org.openhab.binding.net.internal.NetBindingConstants.PROTOCOL_ACTION;

import java.nio.charset.StandardCharsets;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.regex.Pattern;
import java.util.regex.PatternSyntaxException;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.openhab.binding.net.internal.ChecksumCalculator;
import org.openhab.binding.net.internal.DataListener;
import org.openhab.binding.net.internal.ReceivedFrame;
import org.openhab.binding.net.internal.action.NetThingActions;
import org.openhab.binding.net.internal.config.DataChannelConfiguration;
import org.openhab.binding.net.internal.config.DataHandlerConfiguration;
import org.openhab.core.library.types.DateTimeType;
import org.openhab.core.library.types.OpenClosedType;
import org.openhab.core.library.types.PointType;
import org.openhab.core.library.types.StringType;
import org.openhab.core.thing.Bridge;
import org.openhab.core.thing.Channel;
import org.openhab.core.thing.ChannelUID;
import org.openhab.core.thing.Thing;
import org.openhab.core.thing.ThingStatus;
import org.openhab.core.thing.ThingStatusDetail;
import org.openhab.core.thing.ThingStatusInfo;
import org.openhab.core.thing.ThingUID;
import org.openhab.core.thing.binding.BaseThingHandler;
import org.openhab.core.thing.binding.ThingHandlerService;
import org.openhab.core.thing.binding.generic.ChannelHandler;
import org.openhab.core.thing.binding.generic.ChannelHandlerContent;
import org.openhab.core.thing.binding.generic.ChannelMode;
import org.openhab.core.thing.binding.generic.ChannelTransformation;
import org.openhab.core.thing.binding.generic.ChannelValueConverterConfig;
import org.openhab.core.thing.binding.generic.converter.ColorChannelHandler;
import org.openhab.core.thing.binding.generic.converter.DimmerChannelHandler;
import org.openhab.core.thing.binding.generic.converter.FixedValueMappingChannelHandler;
import org.openhab.core.thing.binding.generic.converter.GenericChannelHandler;
import org.openhab.core.thing.binding.generic.converter.ImageChannelHandler;
import org.openhab.core.thing.binding.generic.converter.NumberChannelHandler;
import org.openhab.core.thing.binding.generic.converter.PlayerChannelHandler;
import org.openhab.core.thing.binding.generic.converter.RollershutterChannelHandler;
import org.openhab.core.types.Command;
import org.openhab.core.types.State;
import org.openhab.core.util.HexUtils;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Generic data parser thing handler. Subscribes to any {@link AbstractDataSourceBridge} (or runs standalone via
 * {@link NetThingActions#injectData(String)}), applies optional source/pattern filters and Thing-level
 * {@link ChannelTransformation}, and dispatches values to extensible channels via openHAB core's generic channel
 * converters.
 *
 * @author Pauli Anttila - Initial contribution
 */
@NonNullByDefault
public class DataHandler extends BaseThingHandler implements DataListener {

    private final Logger logger = LoggerFactory.getLogger(DataHandler.class);

    private final Map<ChannelUID, ChannelHandler> channelHandlers = new ConcurrentHashMap<>();
    private final Map<ChannelUID, Boolean> imageChannels = new ConcurrentHashMap<>();

    private volatile boolean disposed;
    private @Nullable AbstractDataSourceBridge bridgeHandler;
    private List<Pattern> sourceFilters = List.of();
    private @Nullable Pattern patternFilter;
    private @Nullable ChecksumCalculator checksumCalculator;
    private boolean checksumLittleEndian = false;
    private int checksumStartOffset = 0;
    private int checksumOffset = -1;
    private ChannelTransformation thingTransformation = new ChannelTransformation((String) null);

    public DataHandler(Thing thing) {
        super(thing);
    }

    @Override
    public void handleCommand(ChannelUID channelUID, Command command) {
        logger.debug("Unsupported command '{}' received for channel '{}'", command, channelUID);
    }

    @Override
    public void initialize() {
        disposed = false;
        DataHandlerConfiguration config = getConfigAs(DataHandlerConfiguration.class);

        try {
            sourceFilters = compileSourceFilters(config.sourceFilter);
            patternFilter = compileOptionalPattern(config.patternFilter);
        } catch (PatternSyntaxException e) {
            updateStatus(ThingStatusDetail.CONFIGURATION_ERROR, "Invalid regex filter: " + e.getMessage());
            return;
        }

        String checksumAlgo = config.checksumAlgorithm;
        if (checksumAlgo != null && !checksumAlgo.isBlank() && !"NONE".equalsIgnoreCase(checksumAlgo.trim())) {
            try {
                checksumCalculator = new ChecksumCalculator(checksumAlgo);
            } catch (IllegalArgumentException e) {
                updateStatus(ThingStatusDetail.CONFIGURATION_ERROR, "Invalid checksumAlgorithm: " + e.getMessage());
                return;
            }
            checksumLittleEndian = "LITTLE_ENDIAN".equalsIgnoreCase(config.checksumByteOrder.trim());
            checksumStartOffset = config.checksumStartOffset;
            checksumOffset = config.checksumOffset;
        } else {
            checksumCalculator = null;
        }

        thingTransformation = new ChannelTransformation(config.transform);

        channelHandlers.clear();
        imageChannels.clear();
        for (Channel channel : getThing().getChannels()) {
            registerChannel(channel);
        }

        initializeBridge(getBridge());
    }

    @Override
    public void bridgeStatusChanged(ThingStatusInfo bridgeStatusInfo) {
        if (!disposed) {
            initializeBridge(getBridge());
        }
    }

    @Override
    public void dispose() {
        disposed = true;
        AbstractDataSourceBridge handler = this.bridgeHandler;
        if (handler != null) {
            handler.unregisterDataListener(this);
            this.bridgeHandler = null;
        }
        channelHandlers.clear();
        imageChannels.clear();
        sourceFilters = List.of();
        patternFilter = null;
        checksumCalculator = null;
        super.dispose();
    }

    @Override
    public Collection<Class<? extends ThingHandlerService>> getServices() {
        return List.of(NetThingActions.class);
    }

    @Override
    public void onDataReceived(ThingUID bridgeUID, ReceivedFrame frame) {
        logger.debug("Thing '{}' received {} frame from bridge '{}'", getThing().getUID(), frame.protocol(), bridgeUID);
        processFrame(frame);
    }

    /**
     * Injects a string payload directly into the parsing pipeline (used by {@link NetThingActions}).
     */
    public void injectData(String data) {
        ReceivedFrame frame = new ReceivedFrame(data.getBytes(StandardCharsets.UTF_8), data, null, null,
                PROTOCOL_ACTION);
        processFrame(frame);
    }

    /**
     * Injects a hexadecimal string payload, decoding it to binary {@code rawBytes} (so {@code checksumAlgorithm} and
     * {@code image} channels work on the decoded bytes) and normalizing to uppercase hex for transformations.
     */
    public void injectHexData(String hexData) {
        String cleaned = hexData.replaceAll("\\s+", "");
        byte[] decoded = HexUtils.hexToBytes(cleaned);
        ReceivedFrame frame = new ReceivedFrame(decoded, HexUtils.bytesToHex(decoded), null, null, PROTOCOL_ACTION);
        processFrame(frame);
    }

    public void processFrame(ReceivedFrame frame) {
        if (!matchesSourceFilter(frame)) {
            logger.trace("Thing '{}' ignored frame from source '{}' / '{}'", getThing().getUID(), frame.sourceAddress(),
                    frame.sourceMetadata());
            return;
        }

        Pattern payloadPattern = this.patternFilter;
        if (payloadPattern != null && !payloadPattern.matcher(frame.payload()).matches()) {
            logger.trace("Thing '{}' ignored frame not matching patternFilter", getThing().getUID());
            return;
        }

        ChecksumCalculator checker = this.checksumCalculator;
        if (checker != null
                && !checker.verify(frame.rawBytes(), checksumStartOffset, checksumOffset, checksumLittleEndian)) {
            logger.debug("Thing '{}' dropped frame failing checksum verification", getThing().getUID());
            return;
        }

        String transformedPayload;
        if (thingTransformation.isPresent()) {
            Optional<String> result = thingTransformation.apply(frame.payload());
            if (result.isEmpty()) {
                logger.debug("Thing '{}' transformation returned empty result for payload '{}'", getThing().getUID(),
                        frame.payload());
                return;
            }
            transformedPayload = result.get();
        } else {
            transformedPayload = frame.payload();
        }

        ChannelHandlerContent textContent = new ChannelHandlerContent(
                transformedPayload.getBytes(StandardCharsets.UTF_8), StandardCharsets.UTF_8.name(), null);
        ChannelHandlerContent rawContent = new ChannelHandlerContent(frame.rawBytes(), StandardCharsets.UTF_8.name(),
                null);

        for (Map.Entry<ChannelUID, ChannelHandler> entry : channelHandlers.entrySet()) {
            ChannelUID channelUID = entry.getKey();
            if (!isLinked(channelUID)) {
                continue;
            }
            ChannelHandler handler = entry.getValue();
            boolean isImage = Boolean.TRUE.equals(imageChannels.get(channelUID));
            handler.process(isImage ? rawContent : textContent);
        }
    }

    private synchronized void initializeBridge(@Nullable Bridge bridge) {
        AbstractDataSourceBridge previous = this.bridgeHandler;
        if (previous != null) {
            previous.unregisterDataListener(this);
            this.bridgeHandler = null;
        }

        if (disposed) {
            return;
        }

        if (bridge == null) {
            logger.debug("Thing '{}' initialized in standalone mode (no bridge)", getThing().getUID());
            updateStatus(ThingStatus.ONLINE);
            return;
        }

        if (bridge.getHandler() instanceof AbstractDataSourceBridge sourceBridge) {
            this.bridgeHandler = sourceBridge;
            sourceBridge.registerDataListener(this);
            if (bridge.getStatus() == ThingStatus.ONLINE) {
                updateStatus(ThingStatus.ONLINE);
            } else {
                updateStatus(ThingStatusDetail.BRIDGE_OFFLINE);
            }
        } else {
            updateStatus(ThingStatusDetail.BRIDGE_UNINITIALIZED);
        }
    }

    private boolean matchesSourceFilter(ReceivedFrame frame) {
        if (sourceFilters.isEmpty()) {
            return true;
        }
        String address = frame.sourceAddress();
        String metadata = frame.sourceMetadata();
        for (Pattern filter : sourceFilters) {
            if (address != null && filter.matcher(address).matches()) {
                return true;
            }
            if (metadata != null && filter.matcher(metadata).matches()) {
                return true;
            }
        }
        return false;
    }

    private void registerChannel(Channel channel) {
        String acceptedItemType = channel.getAcceptedItemType();
        if (acceptedItemType == null) {
            logger.warn("Cannot determine item type for channel '{}'", channel.getUID());
            return;
        }

        ChannelUID channelUID = channel.getUID();
        DataChannelConfiguration channelConfig = channel.getConfiguration().as(DataChannelConfiguration.class);
        channelConfig.mode = ChannelMode.READONLY;

        ChannelHandler handler;
        switch (acceptedItemType) {
            case "Color":
                handler = createChannelHandler(ColorChannelHandler::new, channelUID, channelConfig);
                break;
            case "DateTime":
                handler = createGenericChannelHandler(channelUID, channelConfig, DateTimeType::new);
                break;
            case "Dimmer":
                handler = createChannelHandler(DimmerChannelHandler::new, channelUID, channelConfig);
                break;
            case "Contact":
                handler = createGenericChannelHandler(channelUID, channelConfig,
                        value -> parseContactState(value, channelConfig));
                break;
            case "Switch":
                handler = createChannelHandler(FixedValueMappingChannelHandler::new, channelUID, channelConfig);
                break;
            case "Image":
                handler = new ImageChannelHandler(state -> updateState(channelUID, state));
                imageChannels.put(channelUID, Boolean.TRUE);
                break;
            case "Location":
                handler = createGenericChannelHandler(channelUID, channelConfig, PointType::new);
                break;
            case "Number":
                handler = createChannelHandler(NumberChannelHandler::new, channelUID, channelConfig);
                break;
            case "Player":
                handler = createChannelHandler(PlayerChannelHandler::new, channelUID, channelConfig);
                break;
            case "Rollershutter":
                handler = createChannelHandler(RollershutterChannelHandler::new, channelUID, channelConfig);
                break;
            case "String":
                handler = createGenericChannelHandler(channelUID, channelConfig, StringType::new);
                break;
            default:
                logger.warn("Unsupported item type '{}' for channel '{}'", acceptedItemType, channelUID);
                return;
        }

        channelHandlers.put(channelUID, handler);
    }

    @FunctionalInterface
    private interface ChannelHandlerFactory {
        ChannelHandler create(Consumer<State> updateState, Consumer<Command> postCommand,
                @Nullable Consumer<String> sendValue, ChannelTransformation stateTransformations,
                ChannelTransformation commandTransformations, ChannelValueConverterConfig channelConfig);
    }

    private ChannelHandler createChannelHandler(ChannelHandlerFactory factory, ChannelUID channelUID,
            DataChannelConfiguration channelConfig) {
        return factory.create(state -> updateState(channelUID, state), command -> postCommand(channelUID, command),
                null, new ChannelTransformation(channelConfig.stateTransformation),
                new ChannelTransformation((String) null), channelConfig);
    }

    private ChannelHandler createGenericChannelHandler(ChannelUID channelUID, DataChannelConfiguration channelConfig,
            Function<String, State> toState) {
        ChannelHandlerFactory factory = (state, command, value, stateTrans, commandTrans,
                config) -> new GenericChannelHandler(toState, state, command, value, stateTrans, commandTrans, config);
        return createChannelHandler(factory, channelUID, channelConfig);
    }

    private static State parseContactState(String value, DataChannelConfiguration config) {
        if (config.openValue != null && config.openValue.equals(value)) {
            return OpenClosedType.OPEN;
        }
        if (config.closedValue != null && config.closedValue.equals(value)) {
            return OpenClosedType.CLOSED;
        }
        return OpenClosedType.valueOf(value.trim().toUpperCase(java.util.Locale.ROOT));
    }

    private static List<Pattern> compileSourceFilters(@Nullable String sourceFilterSpec) {
        if (sourceFilterSpec == null || sourceFilterSpec.isBlank()) {
            return List.of();
        }
        String trimmed = sourceFilterSpec.trim();
        if (trimmed.startsWith("REGEX:")) {
            return List.of(Pattern.compile(trimmed.substring("REGEX:".length())));
        }
        return java.util.Arrays.stream(trimmed.split(",")) //
                .map(String::trim) //
                .filter(s -> !s.isEmpty()) //
                .map(DataHandler::globToPattern) //
                .toList();
    }

    private static Pattern globToPattern(String glob) {
        StringBuilder regex = new StringBuilder();
        StringBuilder literal = new StringBuilder();
        for (int i = 0; i < glob.length(); i++) {
            char ch = glob.charAt(i);
            if (ch == '*' || ch == '?') {
                if (literal.length() > 0) {
                    regex.append(Pattern.quote(literal.toString()));
                    literal.setLength(0);
                }
                regex.append(ch == '*' ? ".*" : ".");
            } else {
                literal.append(ch);
            }
        }
        if (literal.length() > 0) {
            regex.append(Pattern.quote(literal.toString()));
        }
        return Pattern.compile(regex.toString());
    }

    private static @Nullable Pattern compileOptionalPattern(@Nullable String regex) {
        if (regex == null || regex.isBlank()) {
            return null;
        }
        return Pattern.compile(regex);
    }
}
