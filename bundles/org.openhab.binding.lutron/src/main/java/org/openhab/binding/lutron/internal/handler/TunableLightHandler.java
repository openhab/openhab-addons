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
package org.openhab.binding.lutron.internal.handler;

import static org.openhab.binding.lutron.internal.LutronBindingConstants.*;

import java.math.BigDecimal;
import java.util.function.IntFunction;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.openhab.binding.lutron.internal.config.TunableLightConfig;
import org.openhab.binding.lutron.internal.protocol.OutputCommand;
import org.openhab.binding.lutron.internal.protocol.TunableLightCommand;
import org.openhab.binding.lutron.internal.protocol.TunableLightCommand.Setting;
import org.openhab.binding.lutron.internal.protocol.leap.Request;
import org.openhab.binding.lutron.internal.protocol.leap.dto.ColorTuningStatus;
import org.openhab.binding.lutron.internal.protocol.lip.LutronCommandType;
import org.openhab.binding.lutron.internal.protocol.lip.TargetType;
import org.openhab.core.library.types.DecimalType;
import org.openhab.core.library.types.HSBType;
import org.openhab.core.library.types.OnOffType;
import org.openhab.core.library.types.PercentType;
import org.openhab.core.library.types.QuantityType;
import org.openhab.core.library.unit.Units;
import org.openhab.core.thing.Bridge;
import org.openhab.core.thing.ChannelUID;
import org.openhab.core.thing.DefaultSystemChannelTypeProvider;
import org.openhab.core.thing.Thing;
import org.openhab.core.thing.ThingStatus;
import org.openhab.core.thing.ThingStatusDetail;
import org.openhab.core.thing.binding.ThingHandlerCallback;
import org.openhab.core.types.Command;
import org.openhab.core.types.RefreshType;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Handler for a LEAP zone with color or white tuning: a Ketra lamp (SpectrumTune), Lumaris RGB and tunable white
 * tape light (ColorTune) or Lumaris tunable white tape light (WhiteTune). The commands follow pylutron-caseta.
 *
 * @author Christopher Smith - Initial contribution
 */
@NonNullByDefault
public class TunableLightHandler extends LutronHandler {
    private static final String WHITE_TUNE = "WhiteTune";

    private final Logger logger = LoggerFactory.getLogger(TunableLightHandler.class);

    private TunableLightConfig config = new TunableLightConfig();

    // The color channel combines the last hue and saturation with the last level. Guarded by this.
    private int hue;
    private int saturation;
    private int level;

    public TunableLightHandler(Thing thing) {
        super(thing);
    }

    @Override
    public int getIntegrationId() {
        return config.integrationId;
    }

    private boolean isWhiteTune() {
        return WHITE_TUNE.equals(config.controlType);
    }

    @Override
    public void initialize() {
        config = getConfigAs(TunableLightConfig.class);
        if (config.integrationId <= 0) {
            updateStatus(ThingStatusDetail.CONFIGURATION_ERROR, "No integrationId configured");
            return;
        }
        LutronBridgeHandler bridgeHandler = getBridgeHandler();
        if (bridgeHandler != null && !(bridgeHandler instanceof LeapBridgeHandler)) {
            updateStatus(ThingStatusDetail.CONFIGURATION_ERROR, "Only a LEAP bridge can control color tuning");
            return;
        }
        // WhiteTune zones have a color temperature but no color
        ChannelUID colorChannel = new ChannelUID(getThing().getUID(), CHANNEL_COLOR);
        ThingHandlerCallback callback = getCallback();
        if (isWhiteTune() && getThing().getChannel(CHANNEL_COLOR) != null) {
            updateThing(editThing().withoutChannel(colorChannel).build());
        } else if (!isWhiteTune() && getThing().getChannel(CHANNEL_COLOR) == null && callback != null) {
            updateThing(editThing().withChannel(callback
                    .createChannelBuilder(colorChannel, DefaultSystemChannelTypeProvider.SYSTEM_CHANNEL_TYPE_UID_COLOR)
                    .build()).build());
        }
        initDeviceState();
    }

    @Override
    protected void initDeviceState() {
        Bridge bridge = getBridge();
        if (bridge == null) {
            logger.debug("Bridge unavailable for Thing: {}", thing.getUID());
        } else if (bridge.getStatus() == ThingStatus.ONLINE) {
            if (getBridgeHandler() instanceof LeapBridgeHandler leapBridge && leapBridge.isKnownNonProcessor()) {
                updateStatus(ThingStatusDetail.CONFIGURATION_ERROR, "@text/offline.config-error-needs-processor");
                return;
            }
            updateStatus(ThingStatus.UNKNOWN, "Awaiting initial response");
            queryOutput(TargetType.DIMMER, OutputCommand.ACTION_ZONELEVEL);
        } else {
            updateStatus(ThingStatusDetail.BRIDGE_OFFLINE);
        }
    }

    @Override
    public void channelLinked(ChannelUID channelUID) {
        queryOutput(TargetType.DIMMER, OutputCommand.ACTION_ZONELEVEL);
    }

    @Override
    public void handleCommand(ChannelUID channelUID, Command command) {
        if (command instanceof RefreshType) {
            queryOutput(TargetType.DIMMER, OutputCommand.ACTION_ZONELEVEL);
            return;
        }
        switch (channelUID.getId()) {
            case CHANNEL_LIGHTLEVEL -> handleLevelCommand(command);
            case CHANNEL_COLOR -> handleColorCommand(command);
            case CHANNEL_COLORTEMPERATURE -> handleColorTemperatureCommand(command);
            case CHANNEL_WARMDIM -> {
                if (command instanceof OnOffType onOff) {
                    boolean enabled = onOff == OnOffType.ON;
                    send(Setting.WARM_DIM, zone -> isWhiteTune() ? Request.goToWarmDim(zone, enabled)
                            : Request.goToSpectrumTuningLevel(zone, null, Request.warmDimTuning(enabled)));
                }
            }
            default -> logger.debug("Ignoring command on unknown channel {}", channelUID);
        }
    }

    private void handleLevelCommand(Command command) {
        if (command instanceof PercentType percent) {
            sendLevel(percent.intValue());
        } else if (command instanceof OnOffType onOff) {
            sendLevel(onOff == OnOffType.ON ? 100 : 0);
        }
    }

    private void sendLevel(int level) {
        send(Setting.LEVEL, zone -> isWhiteTune() ? Request.goToWhiteTuningLevel(zone, level, null)
                : Request.goToSpectrumTuningLevel(zone, level, null));
    }

    private void handleColorCommand(Command command) {
        if (command instanceof HSBType hsb) {
            int brightness = hsb.getBrightness().intValue();
            send(Setting.COLOR, zone -> Request.goToSpectrumTuningLevel(zone, brightness,
                    Request.hsvTuning(hsb.getHue().intValue(), hsb.getSaturation().intValue())));
        } else if (command instanceof PercentType percent) {
            sendLevel(percent.intValue());
        } else if (command instanceof OnOffType onOff) {
            sendLevel(onOff == OnOffType.ON ? 100 : 0);
        }
    }

    private void handleColorTemperatureCommand(Command command) {
        Integer kelvin = null;
        if (command instanceof QuantityType<?> quantity) {
            QuantityType<?> inKelvin = quantity.toInvertibleUnit(Units.KELVIN);
            kelvin = inKelvin == null ? null : inKelvin.intValue();
        } else if (command instanceof DecimalType decimal) {
            kelvin = decimal.intValue();
        }
        if (kelvin == null) {
            logger.debug("Ignoring color temperature command {}", command);
            return;
        }
        int k = kelvin;
        send(Setting.COLOR_TEMPERATURE, zone -> isWhiteTune() ? Request.goToWhiteTuningLevel(zone, null, k)
                : Request.goToSpectrumTuningLevel(zone, null, Request.kelvinTuning(k)));
    }

    private void send(Setting setting, IntFunction<String> request) {
        sendCommand(new TunableLightCommand(getIntegrationId(), setting, request));
    }

    @Override
    public void handleUpdate(LutronCommandType type, String... parameters) {
        if (type == LutronCommandType.OUTPUT && parameters.length > 1
                && OutputCommand.ACTION_ZONELEVEL.toString().equals(parameters[0])) {
            if (getThing().getStatus() == ThingStatus.UNKNOWN) {
                updateStatus(ThingStatus.ONLINE);
            }
            PercentType percent = new PercentType(new BigDecimal(parameters[1]));
            updateState(CHANNEL_LIGHTLEVEL, percent);
            synchronized (this) {
                level = percent.intValue();
            }
            updateColor();
        }
    }

    /**
     * Updates the color, color temperature and warm dim channels from the color tuning that a zone reports.
     */
    public void handleColorTuning(ColorTuningStatus status) {
        ColorTuningStatus.WhiteTuningLevel white = status.whiteTuningLevel;
        if (white != null) {
            updateState(CHANNEL_COLORTEMPERATURE, new QuantityType<>(white.kelvin, Units.KELVIN));
        }
        ColorTuningStatus.HsvTuningLevel hsv = status.hsvTuningLevel;
        if (hsv != null) {
            synchronized (this) {
                hue = hsv.hue;
                saturation = hsv.saturation;
            }
            updateColor();
        }
        // The bridge sends CurveDimming only while warm dim is on, so color tuning without it means warm dim is off
        updateState(CHANNEL_WARMDIM, OnOffType.from(status.isWarmDimOn()));
    }

    private void updateColor() {
        if (isWhiteTune()) {
            return;
        }
        HSBType color;
        synchronized (this) {
            color = new HSBType(new DecimalType(Math.floorMod(hue, 360)), clamp(saturation), clamp(level));
        }
        updateState(CHANNEL_COLOR, color);
    }

    private static PercentType clamp(int value) {
        return new PercentType(Math.max(0, Math.min(100, value)));
    }
}
