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
package org.openhab.binding.hue.internal.api.dto.clip2;

import java.math.BigDecimal;
import java.math.MathContext;
import java.math.RoundingMode;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.openhab.binding.hue.internal.api.dto.clip2.enums.ActionType;
import org.openhab.binding.hue.internal.api.dto.clip2.enums.ButtonEventType;
import org.openhab.binding.hue.internal.api.dto.clip2.enums.CategoryType;
import org.openhab.binding.hue.internal.api.dto.clip2.enums.ChimeType;
import org.openhab.binding.hue.internal.api.dto.clip2.enums.ContactStateType;
import org.openhab.binding.hue.internal.api.dto.clip2.enums.ContentType;
import org.openhab.binding.hue.internal.api.dto.clip2.enums.EffectType;
import org.openhab.binding.hue.internal.api.dto.clip2.enums.MuteType;
import org.openhab.binding.hue.internal.api.dto.clip2.enums.ResourceType;
import org.openhab.binding.hue.internal.api.dto.clip2.enums.SceneRecallAction;
import org.openhab.binding.hue.internal.api.dto.clip2.enums.SmartSceneRecallAction;
import org.openhab.binding.hue.internal.api.dto.clip2.enums.SmartSceneState;
import org.openhab.binding.hue.internal.api.dto.clip2.enums.SoundValue;
import org.openhab.binding.hue.internal.api.dto.clip2.enums.TamperStateType;
import org.openhab.binding.hue.internal.api.dto.clip2.enums.UpdateStatusV2;
import org.openhab.binding.hue.internal.api.dto.clip2.enums.ZigbeeStatus;
import org.openhab.binding.hue.internal.exceptions.CriticalFieldMissingException;
import org.openhab.core.library.types.DateTimeType;
import org.openhab.core.library.types.DecimalType;
import org.openhab.core.library.types.HSBType;
import org.openhab.core.library.types.IncreaseDecreaseType;
import org.openhab.core.library.types.OnOffType;
import org.openhab.core.library.types.OpenClosedType;
import org.openhab.core.library.types.PercentType;
import org.openhab.core.library.types.QuantityType;
import org.openhab.core.library.types.StringType;
import org.openhab.core.library.unit.SIUnits;
import org.openhab.core.library.unit.Units;
import org.openhab.core.types.Command;
import org.openhab.core.types.State;
import org.openhab.core.types.UnDefType;
import org.openhab.core.util.ColorUtil;
import org.openhab.core.util.ColorUtil.Gamut;

import com.google.gson.Gson;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;
import com.google.gson.JsonSyntaxException;
import com.google.gson.annotations.SerializedName;

/**
 * Complete Resource information DTO for CLIP 2.
 *
 * Note: all fields are @Nullable because some cases do not (must not) use them.
 *
 * @author Andrew Fiddian-Green - Initial contribution
 */
@NonNullByDefault
public class Resource {

    public static final MathContext PERCENT_MATH_CONTEXT = new MathContext(4, RoundingMode.HALF_UP);

    private static final double MIN_BRIGHTNESS_WHEN_ON = 0.01;
    private static final Gson GSON = new Gson();

    /**
     * The SSE event mechanism sends resources in a sparse (skeleton) format that only includes state fields whose
     * values have changed. A sparse resource does not contain the full state of the resource. And the absence of any
     * field from such a resource does not indicate that the field value is UNDEF, but rather that the value is the same
     * as what it was previously set to by the last non-sparse resource.
     * <p>
     * The following content types are defined:
     *
     * <li><b>ADD</b> resource being added; contains (assumed) all fields</li>
     * <li><b>DELETE</b> resource being deleted; contains id and type only</li>
     * <li><b>UPDATE</b> resource being updated; contains id, type and changed fields</li>
     * <li><b>ERROR</b> resource with error; contents unknown</li>
     * <li><b>FULL_STATE</b> existing resource being downloaded; contains all fields</li>
     */
    private transient ContentType contentType;

    private @Nullable String type;
    private @Nullable String id;
    private @Nullable @SerializedName("bridge_id") String bridgeId;
    private @Nullable @SerializedName("id_v1") String idV1;
    private @Nullable ResourceReference owner;
    private @Nullable MetaData metadata;
    private @Nullable @SerializedName("product_data") ProductData productData;
    private @Nullable List<ResourceReference> services;
    private @Nullable OnState on;
    private @Nullable Dimming dimming;
    private @Nullable @SerializedName("color_temperature") ColorTemperature colorTemperature;
    private @Nullable ColorXy color;
    private @Nullable JsonElement alert;
    private @Nullable Effects effects;
    private @Nullable @SerializedName("timed_effects") TimedEffects timedEffects;
    private @Nullable ResourceReference group;
    private @Nullable List<ActionEntry> actions;
    private @Nullable Recall recall;
    private @Nullable Boolean enabled;
    private @Nullable LightLevel light;
    private @Nullable Button button;
    private @Nullable Temperature temperature;
    private @Nullable Motion motion;
    private @Nullable @SerializedName("power_state") Power powerState;
    private @Nullable @SerializedName("relative_rotary") RelativeRotary relativeRotary;
    private @Nullable List<ResourceReference> children;
    private @Nullable JsonElement status;
    private @Nullable Dynamics dynamics;
    private @Nullable @SerializedName("contact_report") ContactReport contactReport;
    private @Nullable @SerializedName("tamper_reports") List<TamperReport> tamperReports;
    private @Nullable JsonElement state;
    private @Nullable @SerializedName("script_id") String scriptId;
    private @Nullable Sound alarm;
    private @Nullable Sound chime;
    private @Nullable Mute mute;
    private @Nullable @SerializedName("dimming_delta") DimmingDelta dimmingDelta;
    private @Nullable @SerializedName("color_temperature_delta") ColorTemperatureDelta colorTemperatureDelta;
    private @Nullable Gradient gradient;

    /**
     * Constructor
     */
    public Resource() {
        contentType = ContentType.FULL_STATE;
    }

    /**
     * Constructor
     *
     * @param resourceType
     */
    public Resource(@Nullable ResourceType resourceType) {
        this();
        if (Objects.nonNull(resourceType)) {
            setType(resourceType);
        }
    }

    /**
     * Check if <code>light</code> or <code>grouped_light</code> resource contains any
     * relevant fields to process according to its type.
     *
     * As an example, {@link #colorTemperature} is relevant for a <code>light</code>
     * resource because it's needed for updating the color-temperature channels.
     *
     * @return true is resource contains any relevant field
     */
    public boolean hasAnyRelevantField() {
        return switch (getType()) {
            // https://developers.meethue.com/develop/hue-api-v2/api-reference/#resource_light_get
            case LIGHT -> hasHSBField() || colorTemperature != null || dynamics != null || effects != null
                    || timedEffects != null || gradient != null;
            // https://developers.meethue.com/develop/hue-api-v2/api-reference/#resource_grouped_light_get
            case GROUPED_LIGHT -> on != null || dimming != null || alert != null;
            default -> throw new IllegalStateException(type + " is not supported by hasAnyRelevantField()");
        };
    }

    /**
     * Check if resource contains any field which is needed to represent an HSB value
     * (<code>on</code>, <code>dimming</code> or <code>color</code>).
     *
     * @return true if resource has any HSB field
     */
    public boolean hasHSBField() {
        return on != null || dimming != null || color != null;
    }

    public @Nullable List<ActionEntry> getActions() {
        return actions;
    }

    /**
     * Get the alerts setting. We need to disambiguate between an alert setting and an alerts setting, because
     * both are represented by the same 'alert' JSON element. If the JSON element contains a 'status' field it is
     * an alert setting, if it contains an 'action' or 'action_values' field it is an alerts setting.
     */
    public @Nullable Alerts getAlerts() {
        JsonElement alert = this.alert;
        if (Objects.nonNull(alert) && alert.isJsonObject() && (alert.getAsJsonObject().get("action") != null
                || alert.getAsJsonObject().get("action_values") != null)) {
            return GSON.fromJson(alert, Alerts.class);
        }
        return null;
    }

    public State getAlertState() {
        Alerts alerts = getAlerts();
        if (Objects.nonNull(alerts)) {
            if (!alerts.getActionValues().isEmpty()) {
                ActionType alertType = alerts.getAction();
                if (Objects.nonNull(alertType)) {
                    return new StringType(alertType.name());
                }
                return new StringType(ActionType.NO_ACTION.name());
            }
        }
        return UnDefType.NULL;
    }

    public String getArchetype() {
        MetaData metaData = getMetaData();
        if (Objects.nonNull(metaData)) {
            return metaData.getArchetype().toString();
        }
        return getType().toString();
    }

    public State getBatteryLevelState() {
        Power powerState = this.powerState;
        return Objects.nonNull(powerState) ? powerState.getBatteryLevelState() : UnDefType.NULL;
    }

    public State getBatteryLowState() {
        Power powerState = this.powerState;
        return Objects.nonNull(powerState) ? powerState.getBatteryLowState() : UnDefType.NULL;
    }

    public @Nullable String getBridgeId() {
        String bridgeId = this.bridgeId;
        return Objects.isNull(bridgeId) || bridgeId.isBlank() ? null : bridgeId;
    }

    /**
     * Returns the brightness as a percentage.
     * If the light is explicitly off, the brightness is {@link PercentType#ZERO}.
     * If the light is explicitly on, a zero brightness is represented as {@code 0.01%}
     * so that the on state takes precedence.
     *
     * @return {@link UnDefType#NULL} if dimming is not supported, otherwise the brightness as a
     *         {@link PercentType}
     * @throws CriticalFieldMissingException if the brightness value is missing
     */
    public State getBrightnessState() throws CriticalFieldMissingException {
        Dimming dimming = this.dimming;
        if (Objects.nonNull(dimming)) {
            Double brightness = dimming.getBrightness();
            if (brightness == null) {
                throw new CriticalFieldMissingException("'brightness' is missing");
            }
            OnState on = this.on;
            if (on != null && on.getOn() instanceof Boolean on2 && !on2) {
                return PercentType.ZERO;
            }
            brightness = Math.max(on != null ? MIN_BRIGHTNESS_WHEN_ON : 0.0, Math.min(100.0, brightness));
            return new PercentType(new BigDecimal(brightness, PERCENT_MATH_CONTEXT));
        }
        return UnDefType.NULL;
    }

    public @Nullable Button getButton() {
        return button;
    }

    /**
     * Get the state corresponding to a button's last event value multiplied by the controlId found for it in the given
     * controlIds map. States are decimal values formatted like '1002' where the first digit is the button's controlId
     * and the last digit is the ordinal value of the button's last event.
     *
     * @param controlIds the map of control ids to be referenced.
     * @return the state.
     */
    public State getButtonEventState(Map<String, Integer> controlIds) {
        Button button = this.button;
        if (button == null) {
            return UnDefType.NULL;
        }
        ButtonEventType event;
        ButtonReport buttonReport = button.getButtonReport();
        if (buttonReport == null) {
            event = button.getLastEvent();
        } else {
            event = buttonReport.getLastEvent();
        }
        if (event == null) {
            return UnDefType.NULL;
        }
        return new DecimalType((controlIds.getOrDefault(getId(), 0).intValue() * 1000) + event.ordinal());
    }

    public State getButtonLastUpdatedState() {
        Button button = this.button;
        if (button == null) {
            return UnDefType.NULL;
        }
        ButtonReport buttonReport = button.getButtonReport();
        if (buttonReport == null) {
            return UnDefType.UNDEF;
        }
        Instant lastChanged = buttonReport.getLastChanged();
        if (Instant.EPOCH.equals(lastChanged)) {
            return UnDefType.UNDEF;
        }
        return new DateTimeType(lastChanged);
    }

    public List<ResourceReference> getChildren() {
        List<ResourceReference> children = this.children;
        return Objects.nonNull(children) ? children : List.of();
    }

    /**
     * Returns the color as an {@link HSBType}, combining the hue and saturation from the color XY value
     * with the brightness from the dimming and on/off values. If the light is explicitly off, the
     * brightness is {@link PercentType#ZERO}; otherwise, the dimming brightness is used, with a minimum
     * of {@code 0.01%} when an on state is available.
     * <p>
     * This method is intended for cached state DTOs that already have a defined color gamut.
     *
     * @return {@link UnDefType#NULL} if the color is not supported, otherwise the color as an
     *         {@link HSBType}
     * @throws CriticalFieldMissingException if a required color, gamut, or brightness value is missing
     */
    public State getColorState() throws CriticalFieldMissingException {
        ColorXy color = this.color;
        if (Objects.nonNull(color)) {
            Dimming dimming = this.dimming;
            if (dimming == null) {
                throw new CriticalFieldMissingException("'dimming' is missing");
            }
            PairXy xy = color.getXY();
            Gamut gamut = (ResourceType.LIGHT == getType()) ? color.getGamut() : ColorUtil.DEFAULT_GAMUT;
            Double brightness = dimming.getBrightness();
            if (xy == null || gamut == null || brightness == null) {
                throw new CriticalFieldMissingException("'xy', 'gamut', or 'brightness' missing");
            }
            brightness = Math.max(on != null ? MIN_BRIGHTNESS_WHEN_ON : 0.0, Math.min(100.0, brightness));
            HSBType hsb = ColorUtil.xyToHsb(xy.getXY(), gamut);
            PercentType percent = (on instanceof OnState on && on.getOn() instanceof Boolean on2 && !on2) //
                    ? PercentType.ZERO
                    : new PercentType(new BigDecimal(brightness, PERCENT_MATH_CONTEXT));
            return new HSBType(hsb.getHue(), hsb.getSaturation(), percent);
        }
        return UnDefType.NULL;
    }

    public @Nullable ColorTemperature getColorTemperature() {
        return colorTemperature;
    }

    /**
     * Gets the absolute color temperature as a QuantityType in Kelvin.
     * 
     * @return UnDefType.NULL if the channel is not supported, or a QuantityType if the value is good, or
     *         UnDefType.UNDEF if the value is bad
     */
    public State getColorTemperatureAbsoluteState() {
        ColorTemperature colorTemp = colorTemperature;
        if (Objects.nonNull(colorTemp)) {
            QuantityType<?> colorTemperature = colorTemp.getAbsolute();
            if (Objects.nonNull(colorTemperature)) {
                return colorTemperature;
            }
            return UnDefType.UNDEF;
        }
        return UnDefType.NULL;
    }

    /**
     * Get the colour temperature in percent. Note: this method is only to be used on cached state DTOs which already
     * have a defined mirek schema.
     *
     * @return UnDefType.NULL if the channel is not supported, or a PercentType if the value is good
     * @throws CriticalFieldMissingException if a critical element is missing
     */
    public State getColorTemperaturePercentState() throws CriticalFieldMissingException {
        ColorTemperature colorTemperature = this.colorTemperature;
        if (Objects.nonNull(colorTemperature)) {
            Long mirek = colorTemperature.getMirek();
            if (mirek == null) {
                return UnDefType.UNDEF;
            }
            MirekSchema mirekSchema = colorTemperature.getMirekSchema();
            if (mirekSchema == null || mirekSchema.invalid()) {
                throw new CriticalFieldMissingException("'mirek_schema' is missing or invalid");
            }
            double min = mirekSchema.getMirekMinimum();
            double max = mirekSchema.getMirekMaximum();
            double percent = 100.0 * (mirek.doubleValue() - min) / (max - min);
            percent = Math.max(0.0, Math.min(100.0, percent));
            return new PercentType(new BigDecimal(percent, PERCENT_MATH_CONTEXT));
        }
        return UnDefType.NULL;
    }

    public @Nullable ColorXy getColorXy() {
        return color;
    }

    /**
     * Return the resource's metadata category.
     */
    public CategoryType getCategory() {
        MetaData metaData = getMetaData();
        return Objects.nonNull(metaData) ? metaData.getCategory() : CategoryType.NULL;
    }

    /**
     * Return an HSB where the HS part is derived from the color xy JSON element (only), so the B part is 100%
     * 
     * @return UnDefType.NULL if the channel is not supported, or an HSBType if the value is good
     * @throws CriticalFieldMissingException if a critical element is missing
     */
    public State getColorXyState() throws CriticalFieldMissingException {
        ColorXy color = this.color;
        if (Objects.nonNull(color)) {
            PairXy xy = color.getXY();
            Gamut gamut = (ResourceType.LIGHT == getType()) ? color.getGamut() : ColorUtil.DEFAULT_GAMUT;
            if (xy == null || gamut == null) {
                throw new CriticalFieldMissingException("'xy' or 'gamut' is missing");
            }
            HSBType hsb = ColorUtil.xyToHsb(xy.getXY(), gamut);
            return new HSBType(hsb.getHue(), hsb.getSaturation(), PercentType.HUNDRED);
        }
        return UnDefType.NULL;
    }

    public State getContactLastUpdatedState() {
        ContactReport contactReport = this.contactReport;
        return Objects.nonNull(contactReport) ? new DateTimeType(contactReport.getLastChanged()) : UnDefType.NULL;
    }

    public State getContactState() {
        ContactReport contactReport = this.contactReport;
        return Objects.isNull(contactReport) ? UnDefType.NULL
                : ContactStateType.CONTACT == contactReport.getContactState() ? OpenClosedType.CLOSED
                        : OpenClosedType.OPEN;
    }

    public ContentType getContentType() {
        return contentType;
    }

    public int getControlId() {
        MetaData metadata = this.metadata;
        return Objects.nonNull(metadata) ? metadata.getControlId() : 0;
    }

    public @Nullable Dimming getDimming() {
        return dimming;
    }

    /**
     * Return a PercentType which is derived from the dimming JSON element (only).
     *
     * @return UnDefType.NULL if the channel is not supported, or a PercentType if the value is good
     * @throws CriticalFieldMissingException if a critical element is missing
     */
    public State getDimmingState() throws CriticalFieldMissingException {
        Dimming dimming = this.dimming;
        if (Objects.nonNull(dimming)) {
            Double brightness = dimming.getBrightness();
            if (brightness == null) {
                throw new CriticalFieldMissingException("'brightness' is missing");
            }
            brightness = Math.max(0.0, Math.min(100.0, brightness));
            return new PercentType(new BigDecimal(brightness, PERCENT_MATH_CONTEXT));
        }
        return UnDefType.NULL;
    }

    public @Nullable Double getDimmingValue() {
        Dimming dimming = this.dimming;
        if (Objects.nonNull(dimming)) {
            return dimming.getBrightness();
        }
        return null;
    }

    public @Nullable Dynamics getDynamics() {
        return dynamics;
    }

    public @Nullable Effects getFixedEffects() {
        return effects;
    }

    /**
     * Get the amalgamated effect state. The result may be either from an 'effects' field or from a 'timedEffects'
     * field. If both fields are missing it returns UnDefType.NULL, otherwise if either field is present and has an
     * active value (other than EffectType.NO_EFFECT) it returns a StringType of the name of the respective active
     * effect; and if none of the above apply, it returns a StringType of 'NO_EFFECT'.
     *
     * @return either a StringType value or UnDefType.NULL
     */
    public State getEffectState() {
        Effects effects = this.effects;
        TimedEffects timedEffects = this.timedEffects;
        if (Objects.isNull(effects) && Objects.isNull(timedEffects)) {
            return UnDefType.NULL;
        }
        EffectType effect = Objects.nonNull(effects) ? effects.getStatus() : null;
        if (Objects.nonNull(effect) && effect != EffectType.NO_EFFECT) {
            return new StringType(effect.name());
        }
        EffectType timedEffect = Objects.nonNull(timedEffects) ? timedEffects.getStatus() : null;
        if (Objects.nonNull(timedEffect) && timedEffect != EffectType.NO_EFFECT) {
            return new StringType(timedEffect.name());
        }
        return new StringType(EffectType.NO_EFFECT.name());
    }

    public @Nullable Boolean getEnabled() {
        return enabled;
    }

    public State getEnabledState() {
        Boolean enabled = this.enabled;
        return Objects.nonNull(enabled) ? OnOffType.from(enabled.booleanValue()) : UnDefType.NULL;
    }

    public @Nullable Gamut getGamut() {
        ColorXy color = this.color;
        return Objects.nonNull(color) ? color.getGamut() : null;
    }

    public @Nullable Gradient getGradient() {
        return gradient;
    }

    /**
     * Return the state of the gradient point at the specified index. The returned state is an HSBType where
     * the HS part is derived from the color xy JSON element and the B part is 100%.
     * 
     * @param index the index of the gradient point to retrieve
     * @return UnDefType.NULL if the channel is not supported, or an HSBType if the value is good
     * @throws CriticalFieldMissingException if a required point, or gamut is missing
     */
    public State getGradientState(int index) throws CriticalFieldMissingException {
        Gradient gradient = this.gradient;
        if (Objects.nonNull(gradient)) {
            List<PairXy> points = gradient.getXyPoints();
            if (index < 0 || index >= points.size()) {
                throw new CriticalFieldMissingException("'point' %d is missing".formatted(index));
            }
            ColorXy color = this.color;
            Gamut gamut = color != null ? color.getGamut() : ColorUtil.DEFAULT_GAMUT;
            if (gamut == null) {
                throw new CriticalFieldMissingException("'gamut' is missing");
            }
            PairXy xy = points.get(index);
            HSBType hsb = ColorUtil.xyToHsb(xy.getXY(), gamut);
            return new HSBType(hsb.getHue(), hsb.getSaturation(), PercentType.HUNDRED);
        }
        return UnDefType.NULL;
    }

    public @Nullable ResourceReference getGroup() {
        return group;
    }

    public String getId() {
        String id = this.id;
        return Objects.nonNull(id) ? id : "";
    }

    public String getIdV1() {
        String idV1 = this.idV1;
        return Objects.nonNull(idV1) ? idV1 : "";
    }

    public @Nullable LightLevel getLightLevel() {
        return light;
    }

    public State getLightLevelState() {
        LightLevel lightLevel = this.light;
        if (lightLevel == null) {
            return UnDefType.NULL;
        }
        LightLevelReport lightLevelReport = lightLevel.getLightLevelReport();
        if (lightLevelReport == null) {
            return lightLevel.getLightLevelState();
        }
        return new QuantityType<>(Math.pow(10f, (double) lightLevelReport.getLightLevel() / 10000f) - 1f, Units.LUX);
    }

    public State getLightLevelLastUpdatedState() {
        LightLevel lightLevel = this.light;
        if (lightLevel == null) {
            return UnDefType.NULL;
        }
        LightLevelReport lightLevelReport = lightLevel.getLightLevelReport();
        if (lightLevelReport == null) {
            return UnDefType.UNDEF;
        }
        Instant lastChanged = lightLevelReport.getLastChanged();
        if (Instant.EPOCH.equals(lastChanged)) {
            return UnDefType.UNDEF;
        }
        return new DateTimeType(lastChanged);
    }

    public @Nullable MetaData getMetaData() {
        return metadata;
    }

    public @Nullable MirekSchema getMirekSchema() {
        ColorTemperature colorTemp = this.colorTemperature;
        return Objects.nonNull(colorTemp) ? colorTemp.getMirekSchema() : null;
    }

    public @Nullable Motion getMotion() {
        return motion;
    }

    public State getMotionState() {
        Motion motion = this.motion;
        if (motion == null) {
            return UnDefType.NULL;
        }
        MotionReport motionReport = motion.getMotionReport();
        if (motionReport == null) {
            return motion.getMotionState();
        }
        return OnOffType.from(motionReport.isMotion());
    }

    public State getMotionLastUpdatedState() {
        Motion motion = this.motion;
        if (motion == null) {
            return UnDefType.NULL;
        }
        MotionReport motionReport = motion.getMotionReport();
        if (motionReport == null) {
            return UnDefType.UNDEF;
        }
        Instant lastChanged = motionReport.getLastChanged();
        if (Instant.EPOCH.equals(lastChanged)) {
            return UnDefType.UNDEF;
        }
        return new DateTimeType(lastChanged);
    }

    public State getMotionValidState() {
        Motion motion = this.motion;
        return Objects.nonNull(motion) ? motion.getMotionValidState() : UnDefType.NULL;
    }

    public String getName() {
        MetaData metaData = getMetaData();
        if (Objects.nonNull(metaData)) {
            String name = metaData.getName();
            if (Objects.nonNull(name)) {
                return name;
            }
        }
        return getType().toString();
    }

    /**
     * Returns the switch state, treating a zero brightness as off.
     * For dimmable devices, the switch is on only when the device is explicitly on or has a
     * brightness greater than zero.
     *
     * @return {@link UnDefType#NULL} if the channel is not supported, otherwise the switch state
     * @throws CriticalFieldMissingException if the {@code on} or {@code brightness} value is missing
     */
    public State getSwitchState() throws CriticalFieldMissingException {
        OnState on = this.on;
        if (on == null) {
            return UnDefType.NULL;
        }
        Boolean onValue = on.getOn();
        if (onValue == null) {
            throw new CriticalFieldMissingException("'on' is missing");
        }
        if (onValue == Boolean.FALSE) {
            return OnOffType.OFF;
        }
        Dimming dimming = getDimming();
        if (dimming == null) {
            // simple on/off device so if not off it is on
            return OnOffType.ON;
        }
        // we have dimming so handle "soft off" by treating brightness > 0.0 as ON
        Double brightness = dimming.getBrightness();
        if (brightness == null) {
            throw new CriticalFieldMissingException("'brightness' missing");
        }
        return OnOffType.from(onValue.booleanValue() || brightness > 0.0);
    }

    /**
     * Return the state of the On/Off element (only).
     * 
     * @return UnDefType.NULL if the channel is not supported, or an OnOffType if the value is good
     * @throws CriticalFieldMissingException if a critical element is missing
     */
    public State getOnOffState() throws CriticalFieldMissingException {
        OnState onState = this.on;
        if (onState == null) {
            return UnDefType.NULL;
        }
        Boolean on = onState.getOn();
        if (on == null) {
            throw new CriticalFieldMissingException("'on' is missing");
        }
        return OnOffType.from(on);
    }

    public @Nullable OnState getOnState() {
        return on;
    }

    public @Nullable ResourceReference getOwner() {
        return owner;
    }

    public @Nullable Power getPowerState() {
        return powerState;
    }

    public @Nullable ProductData getProductData() {
        return productData;
    }

    public String getProductName() {
        ProductData productData = getProductData();
        if (Objects.nonNull(productData) && productData.getProductName() instanceof String productName) {
            return productName;
        }
        return getTypeAsString();
    }

    public @Nullable Recall getRecall() {
        return recall;
    }

    public @Nullable RelativeRotary getRelativeRotary() {
        return relativeRotary;
    }

    public State getRotaryStepsState() {
        RelativeRotary relativeRotary = this.relativeRotary;
        if (relativeRotary == null) {
            return UnDefType.NULL;
        }
        RotaryReport rotaryReport = relativeRotary.getRotaryReport();
        if (rotaryReport == null) {
            return relativeRotary.getStepsState();
        }
        Rotation rotation = rotaryReport.getRotation();
        if (rotation == null) {
            return UnDefType.NULL;
        }
        return rotation.getStepsState();
    }

    public State getRotaryStepsLastUpdatedState() {
        RelativeRotary relativeRotary = this.relativeRotary;
        if (relativeRotary == null) {
            return UnDefType.NULL;
        }
        RotaryReport rotaryReport = relativeRotary.getRotaryReport();
        if (rotaryReport == null) {
            return UnDefType.UNDEF;
        }
        Instant lastChanged = rotaryReport.getLastChanged();
        if (Instant.EPOCH.equals(lastChanged)) {
            return UnDefType.UNDEF;
        }
        return new DateTimeType(lastChanged);
    }

    /**
     * Check if the scene resource contains a 'status.active' element. Returns a Boolean if such an element is present,
     * whose value depends on the value of that element, or null if it is not.
     *
     * @return true, false, or null.
     */
    public @Nullable Boolean getSceneActive() {
        if (ResourceType.SCENE == getType()) {
            JsonElement status = this.status;
            if (Objects.nonNull(status) && status.isJsonObject()) {
                JsonElement active = ((JsonObject) status).get("active");
                if (Objects.nonNull(active) && active.isJsonPrimitive()) {
                    return !"inactive".equalsIgnoreCase(active.getAsString());
                }
            }
        }
        return null;
    }

    /**
     * Return the scriptId if any.
     */
    public @Nullable String getScriptId() {
        return scriptId;
    }

    /**
     * Depending on the returned value from getSceneActive() this method returns 'UnDefType.NULL' for 'null',
     * 'UnDefType.UNDEF' for 'false' or when 'true' (i.e. the scene is active) return the scene name.
     *
     * @return either a StringType containing the (active) scene name, 'UnDefType.UNDEF' or 'UnDefType.NULL'.
     */
    public State getSceneState() {
        Boolean sceneActive = getSceneActive();
        return sceneActive != null ? sceneActive ? new StringType(getName()) : UnDefType.UNDEF : UnDefType.NULL;
    }

    /**
     * Check if the smart scene resource contains a 'state' element. If such an element is present, returns a Boolean
     * whose value depends on the value of that element, or null if it is not. Disambiguate between a software update
     * status and a smart scene state, because both are represented by the 'state' JSON element. If the resource type
     * is 'device_software_update' it is a software update status, if it is 'smart_scene' it is a smart scene state.
     *
     * @return true, false, or null.
     */
    public @Nullable Boolean getSmartSceneActive() {
        if (ResourceType.SMART_SCENE == getType() && (state instanceof JsonPrimitive statePrimitive)) {
            String state = statePrimitive.getAsString();
            if (Objects.nonNull(state)) {
                return SmartSceneState.ACTIVE == SmartSceneState.of(state);
            }
        }
        return null;
    }

    /**
     * Depending on the returned value from getSmartSceneActive() this method returns 'UnDefType.NULL' for 'null',
     * 'UnDefType.UNDEF' for 'false' or when 'true' (i.e. the scene is active) return the scene name.
     *
     * @return either a StringType containing the (active) scene name, 'UnDefType.UNDEF' or 'UnDefType.NULL'.
     */
    public State getSmartSceneState() {
        Boolean smartSceneActive = getSmartSceneActive();
        return smartSceneActive != null ? smartSceneActive ? new StringType(getName()) : UnDefType.UNDEF
                : UnDefType.NULL;
    }

    public List<ResourceReference> getServiceReferences() {
        List<ResourceReference> services = this.services;
        return Objects.nonNull(services) ? services : List.of();
    }

    public JsonObject getStatus() {
        JsonElement status = this.status;
        if (Objects.nonNull(status) && status.isJsonObject()) {
            return status.getAsJsonObject();
        }
        return new JsonObject();
    }

    public State getTamperLastUpdatedState() {
        TamperReport report = getTamperReportsLatest();
        return Objects.nonNull(report) ? new DateTimeType(report.getLastChanged()) : UnDefType.NULL;
    }

    /**
     * The Hue bridge could return its raw list of tamper reports in any order, so sort the list (latest entry
     * first) according to the respective 'changed' instant and return the first entry i.e. the latest changed entry.
     *
     * @return the latest changed tamper report
     */
    private @Nullable TamperReport getTamperReportsLatest() {
        List<TamperReport> reports = this.tamperReports;
        return Objects.nonNull(reports)
                ? reports.stream().sorted((e1, e2) -> e2.getLastChanged().compareTo(e1.getLastChanged())).findFirst()
                        .orElse(null)
                : null;
    }

    public State getTamperState() {
        TamperReport report = getTamperReportsLatest();
        return Objects.nonNull(report)
                ? TamperStateType.TAMPERED == report.getTamperState() ? OpenClosedType.OPEN : OpenClosedType.CLOSED
                : UnDefType.NULL;
    }

    public @Nullable Temperature getTemperature() {
        return temperature;
    }

    public State getTemperatureState() {
        Temperature temperature = this.temperature;
        if (temperature == null) {
            return UnDefType.NULL;
        }
        TemperatureReport temperatureReport = temperature.getTemperatureReport();
        if (temperatureReport == null) {
            return temperature.getTemperatureState();
        }
        return new QuantityType<>(temperatureReport.getTemperature(), SIUnits.CELSIUS);
    }

    public State getTemperatureLastUpdatedState() {
        Temperature temperature = this.temperature;
        if (temperature == null) {
            return UnDefType.NULL;
        }
        TemperatureReport temperatureReport = temperature.getTemperatureReport();
        if (temperatureReport == null) {
            return UnDefType.UNDEF;
        }
        Instant lastChanged = temperatureReport.getLastChanged();
        if (Instant.EPOCH.equals(lastChanged)) {
            return UnDefType.UNDEF;
        }
        return new DateTimeType(lastChanged);
    }

    public State getTemperatureValidState() {
        Temperature temperature = this.temperature;
        return Objects.nonNull(temperature) ? temperature.getTemperatureValidState() : UnDefType.NULL;
    }

    public @Nullable TimedEffects getTimedEffects() {
        return timedEffects;
    }

    public ResourceType getType() {
        return ResourceType.of(type);
    }

    public String getTypeAsString() {
        return getType().toString();
    }

    public State getZigbeeState() {
        ZigbeeStatus zigbeeStatus = getZigbeeStatus();
        return Objects.nonNull(zigbeeStatus) ? new StringType(zigbeeStatus.toString()) : UnDefType.NULL;
    }

    public @Nullable ZigbeeStatus getZigbeeStatus() {
        String value = getZigbeeStatusValue();
        return Objects.nonNull(value) ? ZigbeeStatus.of(value) : null;
    }

    /**
     * Get the Zigbee status value exactly as the bridge reported it, or null if the resource does not contain one.
     * Note that {@link ZigbeeStatus#of(String)} maps any unrecognised value to {@link ZigbeeStatus#DISCONNECTED}, so
     * a caller that must not confuse an unrecognised value with a genuine disconnect has to consult this method.
     */
    public @Nullable String getZigbeeStatusValue() {
        JsonElement status = this.status;
        return Objects.nonNull(status) && status.isJsonPrimitive() ? status.getAsString() : null;
    }

    public boolean hasFullState() {
        return ContentType.FULL_STATE == contentType;
    }

    public boolean hasName() {
        MetaData metaData = getMetaData();
        return Objects.nonNull(metaData) && Objects.nonNull(metaData.getName());
    }

    /**
     * Set the alerts parameter. Note: this method sets the 'alert' JSON element. The 'alert' JSON element is used for
     * both alert and alerts settings, so this method should only be used when setting an alerts element.
     */
    public Resource setAlerts(Alerts alert) {
        this.alert = GSON.toJsonTree(alert);
        return this;
    }

    public Resource setBrightness(Command command) {
        if (command instanceof PercentType brightness) {
            Dimming dimming = this.dimming;
            dimming = Objects.nonNull(dimming) ? dimming : new Dimming();
            dimming.setBrightness(brightness.doubleValue());
            setDimming(dimming);
        }
        return this;
    }

    public Resource setColorTemperature(@Nullable ColorTemperature colorTemperature) {
        this.colorTemperature = colorTemperature;
        return this;
    }

    public Resource setColorXy(@Nullable ColorXy color) {
        this.color = color;
        return this;
    }

    public Resource setContactReport(ContactReport contactReport) {
        this.contactReport = contactReport;
        return this;
    }

    public Resource setContentType(ContentType contentType) {
        this.contentType = contentType;
        return this;
    }

    public Resource setDimming(@Nullable Dimming dimming) {
        this.dimming = dimming;
        return this;
    }

    public Resource setDimmingDelta(IncreaseDecreaseType action, double delta) {
        dimmingDelta = new DimmingDelta().setAction(action).setDelta(delta);
        return this;
    }

    public Resource setDynamicsDuration(Duration duration) {
        dynamics = new Dynamics().setDuration(duration);
        return this;
    }

    public Resource setFixedEffects(Effects effect) {
        this.effects = effect;
        return this;
    }

    public Resource setEnabled(Command command) {
        if (command instanceof OnOffType onOffCommand) {
            this.enabled = onOffCommand == OnOffType.ON;
        }
        return this;
    }

    public Resource setGradient(@Nullable Gradient gradient) {
        this.gradient = gradient;
        return this;
    }

    public Resource setId(String id) {
        this.id = id;
        return this;
    }

    public Resource setMetadata(MetaData metadata) {
        this.metadata = metadata;
        return this;
    }

    public Resource setMirekDelta(IncreaseDecreaseType action, int delta) {
        colorTemperatureDelta = new ColorTemperatureDelta().setAction(action).setDelta(delta);
        return this;
    }

    public Resource setMirekSchema(@Nullable MirekSchema schema) {
        ColorTemperature colorTemperature = this.colorTemperature;
        if (Objects.nonNull(colorTemperature)) {
            colorTemperature.setMirekSchema(schema);
        }
        return this;
    }

    /**
     * Set the on/off JSON element (only).
     *
     * @param command an OnOffType command value.
     * @return this resource instance.
     */
    public Resource setOnOff(Command command) {
        if (command instanceof OnOffType onOffCommand) {
            OnState on = Objects.requireNonNullElse(this.on, new OnState());
            on.setOn(OnOffType.ON.equals(onOffCommand));
            this.on = on;
        }
        return this;
    }

    public Resource setOnState(@Nullable OnState on) {
        this.on = on;
        return this;
    }

    public Resource setRecallAction(SceneRecallAction recallAction) {
        Recall recall = Objects.requireNonNullElse(this.recall, new Recall());
        recall.setAction(recallAction);
        this.recall = recall;
        return this;
    }

    public Resource setRecallAction(SmartSceneRecallAction recallAction) {
        Recall recall = Objects.requireNonNullElse(this.recall, new Recall());
        recall.setAction(recallAction);
        this.recall = recall;
        return this;
    }

    public Resource setRecallDuration(Duration recallDuration) {
        Recall recall = Objects.requireNonNullElse(this.recall, new Recall());
        recall.setDuration(recallDuration);
        this.recall = recall;
        return this;
    }

    public Resource setTamperReports(List<TamperReport> tamperReports) {
        this.tamperReports = tamperReports;
        return this;
    }

    public Resource setTimedEffects(TimedEffects timedEffects) {
        this.timedEffects = timedEffects;
        return this;
    }

    public Resource setTimedEffectsDuration(Duration dynamicsDuration) {
        TimedEffects timedEffects = this.timedEffects;
        if (Objects.nonNull(timedEffects)) {
            timedEffects.setDuration(dynamicsDuration);
        }
        return this;
    }

    public Resource setType(ResourceType resourceType) {
        this.type = resourceType.name().toLowerCase(Locale.ROOT);
        return this;
    }

    @Override
    public String toString() {
        String id = this.id;
        return String.format("id:%s, type:%s", Objects.nonNull(id) ? id : "?" + " ".repeat(35),
                getType().name().toLowerCase(Locale.ROOT));
    }

    /**
     * Get the speaker sound field for the given chime type.
     */
    public @Nullable Sound getSound(ChimeType chimeType) {
        switch (chimeType) {
            case ALARM:
                return alarm;
            case CHIME:
                return chime;
            case ALERT:
                /*
                 * We need to disambiguate between an alert setting and an alerts setting, because both are represented
                 * by the same 'alert' JSON element. If the JSON element contains a 'status' field it is an alert
                 * setting, if it contains an 'action' or 'action_values' field it is an alerts setting.
                 */
                if (alert instanceof JsonElement alert && alert.isJsonObject()
                        && alert.getAsJsonObject().get("status") != null) {
                    try {
                        return GSON.fromJson(alert, Sound.class);
                    } catch (JsonSyntaxException e) {
                        // fall through
                    }
                }
        }
        return null;
    }

    /**
     * Get the speaker sound state for the given chime type.
     */
    public State getSoundState(ChimeType chimeType) {
        return getSound(chimeType) instanceof Sound sound && sound.getSoundValue() instanceof SoundValue soundValue
                ? StringType.valueOf(soundValue.name())
                : UnDefType.NULL;
    }

    /**
     * Get the speaker mute state.
     */
    public State getSoundMuteState() {
        return mute instanceof Mute m && m.getMuteType() instanceof MuteType mt ? OnOffType.from(mt == MuteType.MUTE)
                : UnDefType.NULL;
    }

    /**
     * Get the software update status if any. Disambiguate between a software update status and a smart scene state,
     * because both are represented by the 'state' JSON element. If the resource type is 'device_software_update' it
     * is a software update status, if it is 'smart_scene' it is a smart scene state.
     */
    public @Nullable UpdateStatusV2 getUpdateStatus() {
        if (ResourceType.DEVICE_SOFTWARE_UPDATE == getType() && state instanceof JsonPrimitive statePrimitive) {
            try {
                return GSON.fromJson(statePrimitive, UpdateStatusV2.class);
            } catch (JsonSyntaxException e) {
                return null;
            }
        }
        return null;
    }

    /**
     * Depending on the returned value from getUpdateStatus() this method returns a StringType of the status
     * name, or 'UnDefType.NULL' if there is no such status.
     */
    public State getUpdateState() {
        UpdateStatusV2 updateStatus = getUpdateStatus();
        return updateStatus != null ? new StringType(updateStatus.toString()) : UnDefType.NULL;
    }

    /**
     * Set the speaker sound type, volume and duration for the given chime type.
     */
    public Resource setSound(ChimeType chimeType, @Nullable SoundValue soundValue, @Nullable PercentType volume,
            @Nullable QuantityType<?> duration) {
        Sound sound = soundValue != null ? new Sound().setSoundValue(soundValue).setVolume(volume) : null;
        switch (chimeType) {
            case ALARM:
                alarm = sound == null ? null : sound.setDuration(duration); // only alarm may set a duration
                break;
            case ALERT:
                alert = GSON.toJsonTree(sound);
                break;
            case CHIME:
                chime = sound;
                break;
        }
        return this;
    }

    /**
     * Set the speaker mute state.
     */
    public Resource setMuteType(@Nullable MuteType muteType) {
        mute = muteType == null ? null : new Mute().setMuteType(muteType);
        return this;
    }
}
