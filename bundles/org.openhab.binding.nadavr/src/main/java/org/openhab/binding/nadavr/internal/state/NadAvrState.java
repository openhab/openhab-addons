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
package org.openhab.binding.nadavr.internal.state;

import static org.openhab.binding.nadavr.internal.NadAvrBindingConstants.*;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.Map;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.openhab.binding.nadavr.internal.xml.NadPreset;
import org.openhab.binding.nadavr.internal.xml.NadTunerPresets;
import org.openhab.core.library.types.DecimalType;
import org.openhab.core.library.types.OnOffType;
import org.openhab.core.library.types.PercentType;
import org.openhab.core.library.types.QuantityType;
import org.openhab.core.library.types.StringType;
import org.openhab.core.library.unit.MetricPrefix;
import org.openhab.core.library.unit.Units;
import org.openhab.core.types.State;
import org.openhab.core.types.UnDefType;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The {@link NadAvrState} keeps the state of the channels of a receiver and passes changes to the handler.
 *
 * @author Dave J Schoepel - Initial contribution
 */
@NonNullByDefault
public class NadAvrState {

    private final Logger logger = LoggerFactory.getLogger(NadAvrState.class);
    private volatile Map<String, NadPreset> tunerPresets = Map.of();

    private State tunerBand = StringType.EMPTY;
    private State tunerFMFrequency = UnDefType.UNDEF;
    private State tunerAMFrequency = UnDefType.UNDEF;
    private State tunerFMMute = UnDefType.UNDEF;
    private State tunerPreset = StringType.EMPTY;
    private State tunerPresetDetail = UnDefType.UNDEF;
    private State tunerFMRdsText = StringType.EMPTY;
    private State tunerFMRdsName = StringType.EMPTY;
    private State tunerFMBlend = UnDefType.UNDEF;
    private State tunerXMChannel = UnDefType.UNDEF;
    private State tunerXMChannelName = new StringType(" ");
    private State tunerXMName = new StringType(" ");
    private State tunerXMSongTitle = new StringType(" ");
    private State tunerDABDlsText = StringType.EMPTY;
    private State tunerDABServiceName = StringType.EMPTY;

    private State mainPower = UnDefType.UNDEF;
    private State mainModel = StringType.EMPTY;
    private State mainSleep = UnDefType.UNDEF;
    private State listeningMode = StringType.EMPTY;
    private State mute = UnDefType.UNDEF;
    private State mainVolume = DecimalType.ZERO;
    private State mainVolumeDB = UnDefType.UNDEF;
    private State mainSource = StringType.EMPTY;

    private State zone2Power = UnDefType.UNDEF;
    private State zone2Volume = DecimalType.ZERO;
    private State zone2VolumeDB = UnDefType.UNDEF;
    private State zone2Mute = UnDefType.UNDEF;
    private State zone2Source = StringType.EMPTY;
    private State zone2VolumeFixed = DecimalType.ZERO;
    private State zone2VolumeFixedDB = UnDefType.UNDEF;
    private State zone2VolumeControl = StringType.EMPTY;

    private State zone3Power = UnDefType.UNDEF;
    private State zone3Volume = DecimalType.ZERO;
    private State zone3VolumeDB = UnDefType.UNDEF;
    private State zone3Mute = UnDefType.UNDEF;
    private State zone3Source = StringType.EMPTY;
    private State zone3VolumeFixed = DecimalType.ZERO;
    private State zone3VolumeFixedDB = UnDefType.UNDEF;
    private State zone3VolumeControl = StringType.EMPTY;

    private State zone4Power = UnDefType.UNDEF;
    private State zone4Volume = DecimalType.ZERO;
    private State zone4VolumeDB = UnDefType.UNDEF;
    private State zone4Mute = UnDefType.UNDEF;
    private State zone4Source = StringType.EMPTY;
    private State zone4VolumeFixed = DecimalType.ZERO;
    private State zone4VolumeFixedDB = UnDefType.UNDEF;
    private State zone4VolumeControl = StringType.EMPTY;

    private NadAvrStateChangedListener handler;

    public NadAvrState(NadAvrStateChangedListener handler) {
        this.handler = handler;
    }

    /**
     * @return the current state of a channel, UNDEF for an unknown channel
     */
    public State getStateForChannelID(String channelID) {
        switch (channelID) {
            case CHANNEL_TUNER_BAND:
                return tunerBand;
            case CHANNEL_TUNER_FM_FREQUENCY:
                return tunerFMFrequency;
            case CHANNEL_TUNER_AM_FREQUENCY:
                return tunerAMFrequency;
            case CHANNEL_TUNER_FM_MUTE:
                return tunerFMMute;
            case CHANNEL_TUNER_PRESET:
                return tunerPreset;
            case CHANNEL_TUNER_XM_CHANNEL:
                return tunerXMChannel;
            case CHANNEL_TUNER_XM_CHANNEL_NAME:
                return tunerXMChannelName;
            case CHANNEL_TUNER_XM_NAME:
                return tunerXMName;
            case CHANNEL_TUNER_XM_SONG_TITLE:
                return tunerXMSongTitle;
            case CHANNEL_TUNER_DAB_DLS_TEXT:
                return tunerDABDlsText;
            case CHANNEL_TUNER_DAB_SERVICE_NAME:
                return tunerDABServiceName;
            case CHANNEL_MAIN_POWER:
                return mainPower;
            case CHANNEL_MAIN_MODEL:
                return mainModel;
            case CHANNEL_MAIN_SLEEP:
                return mainSleep;
            case CHANNEL_TUNER_FM_RDS_NAME:
                return tunerFMRdsName;
            case CHANNEL_TUNER_FM_BLEND:
                return tunerFMBlend;
            case CHANNEL_MAIN_LISTENING_MODE:
                return listeningMode;
            case CHANNEL_MAIN_MUTE:
                return mute;
            case CHANNEL_MAIN_VOLUME:
                return mainVolume;
            case CHANNEL_MAIN_VOLUME_DB:
                return mainVolumeDB;
            case CHANNEL_MAIN_SOURCE:
                return mainSource;
            case CHANNEL_ZONE2_POWER:
                return zone2Power;
            case CHANNEL_ZONE2_MUTE:
                return zone2Mute;
            case CHANNEL_ZONE2_VOLUME:
                return zone2Volume;
            case CHANNEL_ZONE2_VOLUME_DB:
                return zone2VolumeDB;
            case CHANNEL_ZONE2_SOURCE:
                return zone2Source;
            case CHANNEL_ZONE2_VOLUME_FIXED_DB:
                return zone2VolumeFixedDB;
            case CHANNEL_ZONE2_VOLUME_FIXED:
                return zone2VolumeFixed;
            case CHANNEL_ZONE2_VOLUME_CONTROL:
                return zone2VolumeControl;
            case CHANNEL_ZONE3_POWER:
                return zone3Power;
            case CHANNEL_ZONE3_MUTE:
                return zone3Mute;
            case CHANNEL_ZONE3_VOLUME:
                return zone3Volume;
            case CHANNEL_ZONE3_VOLUME_DB:
                return zone3VolumeDB;
            case CHANNEL_ZONE3_SOURCE:
                return zone3Source;
            case CHANNEL_ZONE3_VOLUME_FIXED_DB:
                return zone3VolumeFixedDB;
            case CHANNEL_ZONE3_VOLUME_FIXED:
                return zone3VolumeFixed;
            case CHANNEL_ZONE3_VOLUME_CONTROL:
                return zone3VolumeControl;
            case CHANNEL_ZONE4_POWER:
                return zone4Power;
            case CHANNEL_ZONE4_MUTE:
                return zone4Mute;
            case CHANNEL_ZONE4_VOLUME:
                return zone4Volume;
            case CHANNEL_ZONE4_VOLUME_DB:
                return zone4VolumeDB;
            case CHANNEL_ZONE4_SOURCE:
                return zone4Source;
            case CHANNEL_ZONE4_VOLUME_FIXED_DB:
                return zone4VolumeFixedDB;
            case CHANNEL_ZONE4_VOLUME_FIXED:
                return zone4VolumeFixed;
            case CHANNEL_ZONE4_VOLUME_CONTROL:
                return zone4VolumeControl;
            default:
                return UnDefType.UNDEF;
        }
    }

    public void setPower(String prefix, boolean powerSetting) {
        OnOffType newVal = powerSetting ? OnOffType.ON : OnOffType.OFF;
        switch (prefix) {
            case ZONE1:
                if (newVal != mainPower) {
                    this.mainPower = newVal;
                    handler.stateChanged(CHANNEL_MAIN_POWER, this.mainPower);
                }
                break;
            case ZONE2:
                if (newVal != zone2Power) {
                    this.zone2Power = newVal;
                    handler.stateChanged(CHANNEL_ZONE2_POWER, this.zone2Power);
                }
                break;
            case ZONE3:
                if (newVal != zone3Power) {
                    this.zone3Power = newVal;
                    handler.stateChanged(CHANNEL_ZONE3_POWER, this.zone3Power);
                }
                break;
            case ZONE4:
                if (newVal != zone4Power) {
                    this.zone4Power = newVal;
                    handler.stateChanged(CHANNEL_ZONE4_POWER, this.zone4Power);
                }
                break;
            default:
                break;
        }
    }

    public void setModelName(String prefix, String modelName) {
        StringType newVal = StringType.valueOf(modelName);
        switch (prefix) {
            case ZONE1:
                if (!newVal.equals(mainModel)) {
                    this.mainModel = newVal;
                    handler.stateChanged(CHANNEL_MAIN_MODEL, this.mainModel);
                }
                break;
            default:
                break;
        }
    }

    public void setListeningMode(String prefix, String listeningMode) {
        StringType newVal = StringType.valueOf(listeningMode);
        switch (prefix) {
            case ZONE1:
                if (!newVal.equals(this.listeningMode)) {
                    this.listeningMode = newVal;
                    handler.stateChanged(CHANNEL_MAIN_LISTENING_MODE, this.listeningMode);
                }
                break;
            default:
                break;
        }
    }

    public void setTunerBand(String prefix, String tunerBand) {
        StringType newVal = StringType.valueOf(tunerBand);
        switch (prefix) {
            case TUNER:
                if (!newVal.equals(this.tunerBand)) {
                    this.tunerBand = newVal;
                    handler.stateChanged(CHANNEL_TUNER_BAND, this.tunerBand);
                }
                break;
            default:
                break;
        }
    }

    /**
     * Sets the minutes left on the sleep timer of the main zone, 0 when it is off.
     */
    public void setSleep(String prefix, int minutes) {
        if (ZONE1.equals(prefix)) {
            QuantityType<?> newVal = new QuantityType<>(minutes, Units.MINUTE);
            if (!newVal.equals(mainSleep)) {
                mainSleep = newVal;
                handler.stateChanged(CHANNEL_MAIN_SLEEP, mainSleep);
            }
        }
    }

    /**
     * Sets FM blend, which trades stereo separation for less noise on weak stations.
     */
    public void setTunerFMBlend(String prefix, boolean on) {
        if (TUNER.equals(prefix)) {
            OnOffType newVal = OnOffType.from(on);
            if (!newVal.equals(tunerFMBlend)) {
                tunerFMBlend = newVal;
                handler.stateChanged(CHANNEL_TUNER_FM_BLEND, tunerFMBlend);
            }
        }
    }

    public void setTunerFMRdsName(String prefix, String name) {
        if (TUNER.equals(prefix)) {
            StringType newVal = StringType.valueOf(name);
            if (!newVal.equals(tunerFMRdsName)) {
                tunerFMRdsName = newVal;
                handler.stateChanged(CHANNEL_TUNER_FM_RDS_NAME, tunerFMRdsName);
            }
        }
    }

    public void setTunerFMRdsText(String prefix, String tunerFMRdsText) {
        StringType newVal = StringType.valueOf(tunerFMRdsText);
        switch (prefix) {
            case TUNER:
                if (!newVal.equals(this.tunerFMRdsText)) {
                    this.tunerFMRdsText = newVal;
                    handler.stateChanged(CHANNEL_TUNER_FM_RDS_TEXT, this.tunerFMRdsText);
                } else if (this.tunerFMRdsText.equals(StringType.EMPTY)) {
                    handler.stateChanged(CHANNEL_TUNER_FM_RDS_TEXT, StringType.valueOf(""));
                }
                break;
            default:
                break;
        }
    }

    /**
     * Sets FM mute, which skips stations with a weak signal.
     */
    public void setTunerFMMute(String prefix, boolean tunerFMMute) {
        OnOffType newVal = tunerFMMute ? OnOffType.ON : OnOffType.OFF;
        switch (prefix) {
            case TUNER:
                if (!newVal.equals(this.tunerFMMute)) {
                    this.tunerFMMute = newVal;
                    handler.stateChanged(CHANNEL_TUNER_FM_MUTE, this.tunerFMMute);
                }
                break;
            default:
                break;
        }
    }

    public void setTunerFMFrequency(String prefix, BigDecimal tunerFMFrequency) {
        QuantityType<?> newVal = new QuantityType<>(tunerFMFrequency, MetricPrefix.MEGA(Units.HERTZ));
        switch (prefix) {
            case TUNER:
                if (!newVal.equals(this.tunerFMFrequency)) {
                    this.tunerFMFrequency = newVal;
                    handler.stateChanged(CHANNEL_TUNER_FM_FREQUENCY, this.tunerFMFrequency);
                }
                break;
            default:
                break;
        }
    }

    /**
     * Sets the preset, and its band, frequency and name from the preset file.
     */
    public void setTunerPreset(String prefix, String tunerPreset) {
        if (!TUNER.equals(prefix)) {
            return;
        }
        StringType newVal = new StringType(tunerPreset);
        if (!newVal.equals(this.tunerPreset)) {
            this.tunerPreset = newVal;
            handler.stateChanged(CHANNEL_TUNER_PRESET, this.tunerPreset);
        }
        String detail = getPresetDetail(tunerPreset);
        State newDetail = detail != null ? new StringType(detail) : UnDefType.UNDEF;
        if (!newDetail.equals(this.tunerPresetDetail)) {
            this.tunerPresetDetail = newDetail;
            handler.stateChanged(CHANNEL_TUNER_PRESET_DETAIL, newDetail);
        }
    }

    public void setTunerAMFrequency(String prefix, BigDecimal tunerAMFrequency) {
        QuantityType<?> newVal = new QuantityType<>(tunerAMFrequency, MetricPrefix.KILO(Units.HERTZ));
        switch (prefix) {
            case TUNER:
                if (!newVal.equals(this.tunerAMFrequency)) {
                    this.tunerAMFrequency = newVal;
                    handler.stateChanged(CHANNEL_TUNER_AM_FREQUENCY, this.tunerAMFrequency);
                }
                break;
            default:
                break;
        }
    }

    /**
     * Sets the XM channel, or UNDEF for null when the tuner reports no channel.
     */
    public void setTunerXMChannel(String prefix, @Nullable Integer tunerXMChannel) {
        State newVal = tunerXMChannel != null ? new DecimalType(tunerXMChannel) : UnDefType.UNDEF;
        switch (prefix) {
            case TUNER:
                if (!newVal.equals(this.tunerXMChannel)) {
                    this.tunerXMChannel = newVal;
                    handler.stateChanged(CHANNEL_TUNER_XM_CHANNEL, this.tunerXMChannel);
                }
        }
    }

    public void setTunerXMChannelName(String prefix, String tunerXMChannelName) {
        StringType newVal = new StringType(tunerXMChannelName);
        switch (prefix) {
            case TUNER:
                if (!newVal.equals(this.tunerXMChannelName)) {
                    this.tunerXMChannelName = newVal;
                    handler.stateChanged(CHANNEL_TUNER_XM_CHANNEL_NAME, this.tunerXMChannelName);
                }
        }
    }

    public void setTunerXMName(String prefix, String tunerXMName) {
        StringType newVal = new StringType(tunerXMName);
        if (tunerXMName.isBlank()) {
            newVal = StringType.valueOf("  ");
        }
        switch (prefix) {
            case TUNER:
                if (!newVal.equals(this.tunerXMName)) {
                    this.tunerXMName = newVal;
                    handler.stateChanged(CHANNEL_TUNER_XM_NAME, this.tunerXMName);
                }
        }
    }

    public void setTunerXMSongTitle(String prefix, String tunerXMSongTitle) {
        StringType newVal = new StringType(tunerXMSongTitle);
        switch (prefix) {
            case TUNER:
                if (!newVal.equals(this.tunerXMSongTitle)) {
                    this.tunerXMSongTitle = newVal;
                    handler.stateChanged(CHANNEL_TUNER_XM_SONG_TITLE, this.tunerXMSongTitle);
                }
        }
    }

    /**
     * Sets the DAB Dynamic Label Segment text: title, program or station information.
     */
    public void setTunerDABDlsText(String prefix, String tunerDABDlsText) {
        StringType newVal = StringType.valueOf(tunerDABDlsText);
        switch (prefix) {
            case TUNER:
                if (!newVal.equals(this.tunerDABDlsText)) {
                    this.tunerDABDlsText = newVal;
                    handler.stateChanged(CHANNEL_TUNER_DAB_DLS_TEXT, this.tunerDABDlsText);
                } else if (this.tunerDABDlsText.equals(StringType.EMPTY)) {
                    handler.stateChanged(CHANNEL_TUNER_DAB_DLS_TEXT, StringType.valueOf(""));
                }
                break;
            default:
                break;
        }
    }

    public void setTunerDABServiceName(String prefix, String tunerDABServiceName) {
        StringType newVal = new StringType(tunerDABServiceName);
        switch (prefix) {
            case TUNER:
                if (!newVal.equals(this.tunerDABServiceName)) {
                    this.tunerDABServiceName = newVal;
                    handler.stateChanged(CHANNEL_TUNER_DAB_SERVICE_NAME, this.tunerDABServiceName);
                }
        }
    }

    /**
     * Sets the input number of a zone, the value of the source channel's options.
     */
    public void setSource(String prefix, int input) {
        StringType newVal = new StringType(String.valueOf(input));
        switch (prefix) {
            case ZONE1:
                if (!newVal.equals(this.mainSource)) {
                    this.mainSource = newVal;
                    handler.stateChanged(CHANNEL_MAIN_SOURCE, this.mainSource);
                }
                break;
            case ZONE2:
                if (!newVal.equals(this.zone2Source)) {
                    this.zone2Source = newVal;
                    handler.stateChanged(CHANNEL_ZONE2_SOURCE, this.zone2Source);
                }
                break;
            case ZONE3:
                if (!newVal.equals(this.zone3Source)) {
                    this.zone3Source = newVal;
                    handler.stateChanged(CHANNEL_ZONE3_SOURCE, this.zone3Source);
                }
                break;
            case ZONE4:
                if (!newVal.equals(this.zone4Source)) {
                    this.zone4Source = newVal;
                    handler.stateChanged(CHANNEL_ZONE4_SOURCE, this.zone4Source);
                }
                break;
            default:
                break;
        }
    }

    public void setMute(String prefix, boolean mute) {
        OnOffType newVal = mute ? OnOffType.ON : OnOffType.OFF;
        switch (prefix) {
            case ZONE1:
                if (newVal != this.mute) {
                    this.mute = newVal;
                    handler.stateChanged(CHANNEL_MAIN_MUTE, this.mute);
                }
                break;
            case ZONE2:
                if (newVal != this.zone2Mute) {
                    this.zone2Mute = newVal;
                    handler.stateChanged(CHANNEL_ZONE2_MUTE, this.zone2Mute);
                }
                break;
            case ZONE3:
                if (newVal != this.zone3Mute) {
                    this.zone3Mute = newVal;
                    handler.stateChanged(CHANNEL_ZONE3_MUTE, this.zone3Mute);
                }
                break;
            case ZONE4:
                if (newVal != this.zone4Mute) {
                    this.zone4Mute = newVal;
                    handler.stateChanged(CHANNEL_ZONE4_MUTE, this.zone4Mute);
                }
                break;
            default:
                break;
        }
    }

    /**
     * Sets the volume of a zone in dB, and the volume as a percentage.
     */
    public void setVolume(String prefix, BigDecimal volume) {
        QuantityType<?> newVal = new QuantityType<>(volume, Units.DECIBEL);
        switch (prefix) {
            case ZONE1:
                if (!newVal.equals(this.mainVolumeDB)) {
                    this.mainVolumeDB = newVal;
                    handler.stateChanged(CHANNEL_MAIN_VOLUME_DB, this.mainVolumeDB);
                    PercentType newVolumePercent = new PercentType(calculateVolumePercent(volume));
                    if (!newVolumePercent.equals(this.mainVolume)) {
                        this.mainVolume = newVolumePercent;
                        handler.stateChanged(CHANNEL_MAIN_VOLUME, this.mainVolume);
                    }
                }
                break;
            case ZONE2:
                if (!newVal.equals(this.zone2VolumeDB)) {
                    this.zone2VolumeDB = newVal;
                    handler.stateChanged(CHANNEL_ZONE2_VOLUME_DB, this.zone2VolumeDB);
                    PercentType newVolumePercent = new PercentType(calculateVolumePercent(volume));
                    if (!newVolumePercent.equals(this.zone2Volume)) {
                        this.zone2Volume = newVolumePercent;
                        handler.stateChanged(CHANNEL_ZONE2_VOLUME, this.zone2Volume);
                    }
                }
                break;
            case ZONE3:
                if (!newVal.equals(this.zone3VolumeDB)) {
                    this.zone3VolumeDB = newVal;
                    handler.stateChanged(CHANNEL_ZONE3_VOLUME_DB, this.zone3VolumeDB);
                    PercentType newVolumePercent = new PercentType(calculateVolumePercent(volume));
                    if (!newVolumePercent.equals(this.zone3Volume)) {
                        this.zone3Volume = newVolumePercent;
                        handler.stateChanged(CHANNEL_ZONE3_VOLUME, this.zone3Volume);
                    }
                }
                break;
            case ZONE4:
                if (!newVal.equals(this.zone4VolumeDB)) {
                    this.zone4VolumeDB = newVal;
                    handler.stateChanged(CHANNEL_ZONE4_VOLUME_DB, this.zone4VolumeDB);
                    PercentType newVolumePercent = new PercentType(calculateVolumePercent(volume));
                    if (!newVolumePercent.equals(this.zone4Volume)) {
                        this.zone4Volume = newVolumePercent;
                        handler.stateChanged(CHANNEL_ZONE4_VOLUME, this.zone4Volume);
                    }
                }
                break;
            default:
                break;
        }
    }

    /**
     * Sets the fixed volume of zones 2 to 4 in dB, and the fixed volume as a percentage.
     */
    public void setVolumeFixed(String prefix, BigDecimal volume) {
        QuantityType<?> newVal = new QuantityType<>(volume, Units.DECIBEL);
        switch (prefix) {
            case ZONE2:
                if (!newVal.equals(this.zone2VolumeFixedDB)) {
                    this.zone2VolumeFixedDB = newVal;
                    handler.stateChanged(CHANNEL_ZONE2_VOLUME_FIXED_DB, this.zone2VolumeFixedDB);
                    PercentType newVolumePercent = new PercentType(calculateVolumePercent(volume));
                    if (!newVolumePercent.equals(this.zone2VolumeFixed)) {
                        this.zone2VolumeFixed = newVolumePercent;
                        handler.stateChanged(CHANNEL_ZONE2_VOLUME_FIXED, this.zone2VolumeFixed);
                    }
                }
                break;
            case ZONE3:
                if (!newVal.equals(this.zone3VolumeFixedDB)) {
                    this.zone3VolumeFixedDB = newVal;
                    handler.stateChanged(CHANNEL_ZONE3_VOLUME_FIXED_DB, this.zone3VolumeFixedDB);
                    PercentType newVolumePercent = new PercentType(calculateVolumePercent(volume));
                    if (!newVolumePercent.equals(this.zone3VolumeFixed)) {
                        this.zone3VolumeFixed = newVolumePercent;
                        handler.stateChanged(CHANNEL_ZONE3_VOLUME_FIXED, this.zone3VolumeFixed);
                    }
                }
                break;
            case ZONE4:
                if (!newVal.equals(this.zone4VolumeFixedDB)) {
                    this.zone4VolumeFixedDB = newVal;
                    handler.stateChanged(CHANNEL_ZONE4_VOLUME_FIXED_DB, this.zone4VolumeFixedDB);
                    PercentType newVolumePercent = new PercentType(calculateVolumePercent(volume));
                    if (!newVolumePercent.equals(this.zone4VolumeFixed)) {
                        this.zone4VolumeFixed = newVolumePercent;
                        handler.stateChanged(CHANNEL_ZONE4_VOLUME_FIXED, this.zone4VolumeFixed);
                    }
                }
                break;
            default:
                break;
        }
    }

    /**
     * Sets the volume control mode of zones 2 to 4: Variable or Fixed.
     */
    public void setVolumeControl(String prefix, String volumeControl) {
        StringType newVal = StringType.valueOf(volumeControl);
        switch (prefix) {
            case ZONE2:
                if (!newVal.equals(this.zone2VolumeControl)) {
                    this.zone2VolumeControl = newVal;
                    handler.stateChanged(CHANNEL_ZONE2_VOLUME_CONTROL, this.zone2VolumeControl);
                }
                break;
            case ZONE3:
                if (!newVal.equals(this.zone3VolumeControl)) {
                    this.zone3VolumeControl = newVal;
                    handler.stateChanged(CHANNEL_ZONE3_VOLUME_CONTROL, this.zone3VolumeControl);
                }
                break;
            case ZONE4:
                if (!newVal.equals(this.zone4VolumeControl)) {
                    this.zone4VolumeControl = newVal;
                    handler.stateChanged(CHANNEL_ZONE4_VOLUME_CONTROL, this.zone4VolumeControl);
                }
                break;
            default:
                break;
        }
    }

    private BigDecimal calculateVolumePercent(BigDecimal volume) {
        BigDecimal volumePct = volume.subtract(VOLUME_DB_MIN);
        BigDecimal volFactor = ONE_HUNDRED.divide(VOLUME_DB_RANGE, 8, RoundingMode.HALF_UP);
        BigDecimal volumePercent = volumePct.multiply(volFactor).divide(new BigDecimal(1), 0, RoundingMode.HALF_EVEN);
        return volumePercent;
    }

    /**
     * Sets the presets from the preset file by two-digit number, or none when preset names are not used.
     */
    public void setTunerPresets(Map<String, NadPreset> tunerPresets) {
        this.tunerPresets = Map.copyOf(tunerPresets);
    }

    /**
     * @return "band frequency name" of a preset from the preset file, or null if the file does not have it
     */
    public @Nullable String getPresetDetail(String presetNumber) {
        NadPreset preset = tunerPresets.get(NadTunerPresets.presetKey(presetNumber));
        if (preset == null) {
            logger.debug("Preset {} is not in the preset file", presetNumber);
            return null;
        }
        return preset.getBand() + " " + preset.getFrequency() + " " + preset.getName();
    }
}
