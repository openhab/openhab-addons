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
package org.openhab.voice.glinerhli.internal.mapping;

import static org.openhab.core.items.ItemUtil.getMainItemType;
import static org.openhab.voice.glinerhli.internal.item.ItemCapabilities.hasDescriptionOptions;
import static org.openhab.voice.glinerhli.internal.item.ItemCapabilities.isReadOnly;
import static org.openhab.voice.glinerhli.internal.item.ItemCapabilities.supports;
import static org.openhab.voice.glinerhli.internal.item.ItemSupport.effectiveItem;
import static org.openhab.voice.glinerhli.internal.item.ValueParser.extractNumber;
import static org.openhab.voice.glinerhli.internal.item.ValueParser.parseNumber;
import static org.openhab.voice.glinerhli.internal.item.ValueParser.parseQuantity;
import static org.openhab.voice.glinerhli.internal.item.ValueParser.textBeforeNumber;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.text.NumberFormat;
import java.time.ZoneId;
import java.util.Arrays;
import java.util.Collection;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

import javax.measure.Quantity;
import javax.measure.Unit;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.openhab.core.items.Item;
import org.openhab.core.library.CoreItemFactory;
import org.openhab.core.library.items.NumberItem;
import org.openhab.core.library.types.DecimalType;
import org.openhab.core.library.types.HSBType;
import org.openhab.core.library.types.IncreaseDecreaseType;
import org.openhab.core.library.types.NextPreviousType;
import org.openhab.core.library.types.OnOffType;
import org.openhab.core.library.types.OpenClosedType;
import org.openhab.core.library.types.PercentType;
import org.openhab.core.library.types.PlayPauseType;
import org.openhab.core.library.types.QuantityType;
import org.openhab.core.library.types.StopMoveType;
import org.openhab.core.library.types.StringType;
import org.openhab.core.library.types.UpDownType;
import org.openhab.core.library.unit.Units;
import org.openhab.core.transform.util.ItemDisplayStateUtil;
import org.openhab.core.types.Command;
import org.openhab.core.types.CommandDescription;
import org.openhab.core.types.CommandOption;
import org.openhab.core.types.State;
import org.openhab.core.types.StateDescription;
import org.openhab.core.types.StateOption;
import org.openhab.core.types.TypeParser;
import org.openhab.core.types.UnDefType;
import org.openhab.core.types.util.UnitUtils;
import org.openhab.core.voice.text.InterpretationException;
import org.openhab.core.voice.text.UnrecoverableInterpretationException;
import org.openhab.voice.glinerhli.internal.I18nSupport;
import org.openhab.voice.glinerhli.internal.Intent;
import org.openhab.voice.glinerhli.internal.extraction.ParsedUtterance;
import org.openhab.voice.glinerhli.internal.item.ValueParser.NumberWithUnit;
import org.openhab.voice.glinerhli.internal.language.LanguageRegistry;
import org.openhab.voice.glinerhli.internal.language.LanguageSupport;

/**
 * Deterministic Stage 3 command mapper and localized state formatter.
 * Delegates language-specific value/color parsing to
 * {@link org.openhab.voice.glinerhli.internal.language.LanguageSupport} and user-facing messages to
 * {@link I18nSupport}.
 *
 * @author Florian Hotze - Initial contribution
 */
@NonNullByDefault
public class CommandMapper {

    private static final int DIMMER_STEP_PERCENT = 10;
    // Linear time RegEx
    private static final Pattern INTEGER_CONVERSION_PATTERN = Pattern.compile("%(?:\\d+\\$)?[-#+ 0,(]*\\d*d");
    private static final Pattern NUMBER_CONVERSION_PATTERN = Pattern
            .compile("%(?:\\d+\\$)?[-#+ 0,(]*\\d*(?:\\.(?<precision>\\d+))?[df]");
    private static final int MAX_FRACTION_DIGITS = 2;
    private static final Pattern SEPARATE_NUMBER = Pattern.compile("\\b\\d");

    private final I18nSupport i18n;
    private final SpokenNames spokenNames;

    public CommandMapper(I18nSupport i18n, SpokenNames spokenNames) {
        this.i18n = i18n;
        this.spokenNames = spokenNames;
    }

    /**
     * Maps a {@link ParsedUtterance} and target {@link Item} to an openHAB {@link Command}.
     *
     * @param parsed Stage 1 extraction result
     * @param item target openHAB Item
     * @param locale active user locale
     * @return resolved openHAB Command
     * @throws InterpretationException if the intent cannot be mapped to a valid command for the item
     */
    public Command mapCommand(ParsedUtterance parsed, Item item, Locale locale) throws InterpretationException {
        Item effective = effectiveItem(item);
        if (effective == null) {
            throw new InterpretationException(i18n.getText(locale, "glinerhli.error.cannot_accept_commands",
                    "Item ''{0}'' cannot accept commands.", spokenNames.nameOf(item)));
        }
        Intent intent = parsed.intent();
        if (intent == null) {
            throw new InterpretationException(
                    i18n.getText(locale, "glinerhli.error.no_action_recognized", "No action was recognized."));
        }
        if (intent != Intent.QUERY_STATE && isReadOnly(effective)) {
            throw new UnrecoverableInterpretationException(i18n.getText(locale, "glinerhli.error.read_only",
                    "{0} is read-only and cannot be controlled.", spokenNames.nameOf(item)));
        }
        String baseType = getMainItemType(effective.getType());

        return switch (intent) {
            case TURN_ON -> mapOnOff(item, OnOffType.ON, locale);
            case TURN_OFF -> mapOnOff(item, OnOffType.OFF, locale);
            case SET_VALUE -> mapSetValue(parsed.value(), item, effective, baseType, locale);
            case INCREASE -> mapIncreaseDecrease(parsed.value(), item, baseType, true, locale);
            case DECREASE -> mapIncreaseDecrease(parsed.value(), item, baseType, false, locale);
            case OPEN -> mapOpenClose(item, baseType, true, locale);
            case CLOSE -> mapOpenClose(item, baseType, false, locale);
            case STOP -> mapStop(item, baseType, locale);
            case TOGGLE -> mapToggle(item, locale);
            case PLAY -> mapPlayPause(item, PlayPauseType.PLAY, locale);
            case PAUSE -> mapPlayPause(item, PlayPauseType.PAUSE, locale);
            case NEXT -> mapNextPrevious(item, NextPreviousType.NEXT, locale);
            case PREVIOUS -> mapNextPrevious(item, NextPreviousType.PREVIOUS, locale);
            case LOCK, UNLOCK -> mapLock(intent, item, locale);
            case QUERY_STATE -> throw new InterpretationException(
                    i18n.getText(locale, "glinerhli.error.query_no_command", "State queries do not produce commands."));
        };
    }

    private Command mapOnOff(Item targetItem, OnOffType command, Locale locale) throws InterpretationException {
        if (supports(Intent.TURN_ON, targetItem)) {
            return command;
        }
        Command optionCommand = matchOnOffOption(targetItem, command, locale);
        if (optionCommand == null) {
            throw new InterpretationException(i18n.getText(locale, "glinerhli.error.on_off_unsupported",
                    "{0} does not support switching on or off.", spokenNames.nameOf(targetItem)));
        }
        return optionCommand;
    }

    /**
     * Returns the item's "On" or "Off" option, e.g. the "Off" mode of a thermostat, or {@code null}.
     */
    public static @Nullable Command matchOnOffOption(Item item, OnOffType state, Locale locale) {
        for (String word : LanguageRegistry.forLocale(locale).onOffWords(state)) {
            Command command = matchDescriptionOption(word, item, locale);
            if (command != null) {
                return command;
            }
        }
        return null;
    }

    private Command mapLock(Intent intent, Item targetItem, Locale locale) throws InterpretationException {
        Command command = lockCommand(targetItem, intent, locale);
        if (command == null) {
            throw new InterpretationException(i18n.getText(locale, "glinerhli.error.lock_unsupported",
                    "{0} cannot be locked or unlocked.", spokenNames.nameOf(targetItem)));
        }
        return command;
    }

    private static @Nullable Command lockCommand(Item item, Intent intent, Locale locale) {
        Command optionCommand = matchLockOption(item, intent, locale);
        if (optionCommand != null) {
            return optionCommand;
        }
        // With only one of the options labeled, it is unclear what the other value does
        return supports(intent, item) && !hasLockOption(item, locale) ? OnOffType.from(intent == Intent.LOCK) : null;
    }

    /**
     * Returns whether the item has an option to lock or one to unlock, even if it is unclear what its other values do.
     */
    public static boolean hasLockOption(Item item, Locale locale) {
        return findLockOption(item, true, locale) != null || findLockOption(item, false, locale) != null;
    }

    /**
     * Returns the command of the item's option that locks or unlocks, e.g. "Unlocked", or {@code null} if the item does
     * not have distinct options for both.
     */
    public static @Nullable Command matchLockOption(Item item, Intent intent, Locale locale) {
        Command lock = findLockOption(item, true, locale);
        Command unlock = findLockOption(item, false, locale);
        if (lock == null || unlock == null || lock.equals(unlock)) {
            return null;
        }
        return intent == Intent.LOCK ? lock : unlock;
    }

    private static @Nullable Command findLockOption(Item item, boolean lock, Locale locale) {
        for (String label : LanguageRegistry.forLocale(locale).lockWords(lock)) {
            Command command = matchDescriptionOption(label, item, locale);
            if (command != null) {
                return command;
            }
        }
        return null;
    }

    private Command mapSetValue(@Nullable String rawValue, Item targetItem, Item effectiveItem, String baseType,
            Locale locale) throws InterpretationException {
        if (rawValue == null || rawValue.isBlank()) {
            throw new InterpretationException(
                    i18n.getText(locale, "glinerhli.error.no_target_value", "No target value was specified."));
        }

        if (!supports(Intent.SET_VALUE, targetItem)) {
            throw new InterpretationException(i18n.getText(locale, "glinerhli.error.set_value_unsupported",
                    "{0} cannot be set to a value.", spokenNames.nameOf(targetItem)));
        }
        String trimmed = rawValue.trim();

        // 1. Match localized CommandDescription / StateDescription option labels (StandardInterpreter pattern)
        Command optionCommand = matchDescriptionOption(trimmed, targetItem, locale);
        if (optionCommand != null) {
            return optionCommand;
        }

        // 2. Color items: match localized color names, brightness percentages, or HSB strings
        if (CoreItemFactory.COLOR.equals(baseType)) {
            HSBType hsb = LanguageRegistry.forLocale(locale).parseColor(trimmed);
            if (hsb != null) {
                return hsb;
            }
            String normalizedColor = normalizeLocalizedValue(locale, trimmed);
            if (!normalizedColor.contains(",") && extractNumber(normalizedColor) != null) {
                return parsePercent(normalizedColor, trimmed, targetItem, locale);
            }
            Command parsedColor = TypeParser.parseCommand(targetItem.getAcceptedCommandTypes(), trimmed);
            if (parsedColor != null) {
                return parsedColor;
            }
            throw new InterpretationException(
                    i18n.getText(locale, "glinerhli.error.unknown_color", "Unknown color value: {0}", trimmed));
        }

        String normalized = normalizeLocalizedValue(locale, trimmed);

        // 3. Dimmer / Rollershutter: percentage
        if (CoreItemFactory.DIMMER.equals(baseType) || CoreItemFactory.ROLLERSHUTTER.equals(baseType)) {
            return parsePercent(normalized, trimmed, targetItem, locale);
        }

        // 4. Number / Number:* items: parse QuantityType when unit present or item has dimension/unit
        if (CoreItemFactory.NUMBER.equals(baseType)) {
            return mapNumberCommand(normalized, trimmed, effectiveItem, locale);
        }

        // 5. String items with options only take those. Without options, they take the text as it was heard.
        if (CoreItemFactory.STRING.equals(baseType)) {
            if (hasDescriptionOptions(effectiveItem)) {
                throw new InterpretationException(i18n.getText(locale, "glinerhli.error.unknown_option",
                        "{0} has no option ''{1}''.", spokenNames.nameOf(targetItem), trimmed));
            }
            return new StringType(trimmed);
        }

        // 6. Generic TypeParser fallback (e.g. custom command types)
        Command genericCommand = TypeParser.parseCommand(targetItem.getAcceptedCommandTypes(), normalized);
        if (genericCommand != null) {
            return genericCommand;
        }
        throw new InterpretationException(i18n.getText(locale, "glinerhli.error.unparsed_command",
                "Could not parse command ''{0}'' for {1}.", trimmed, spokenNames.nameOf(targetItem)));
    }

    /**
     * Parses a percentage, rejecting values outside 0-100 % or with another unit (e.g. a color temperature in K)
     * instead of silently clamping or misinterpreting them.
     */
    private PercentType parsePercent(String normalized, String rawValue, Item targetItem, Locale locale)
            throws InterpretationException {
        NumberWithUnit spoken = parseNumber(normalized);
        BigDecimal numeric = spoken != null ? spoken.decimal() : null;
        if (spoken == null || numeric == null || hasExtraNumber(normalized, locale)
                || hasTextBeforeNumber(normalized, locale)) {
            throw new InterpretationException(i18n.getText(locale, "glinerhli.error.invalid_percentage",
                    "Could not parse percentage from: {0}", rawValue));
        }
        String unit = spoken.unit();
        if ((!unit.isEmpty() && !"%".equals(unit)) || numeric.signum() < 0
                || numeric.compareTo(BigDecimal.valueOf(100)) > 0) {
            throw new InterpretationException(i18n.getText(locale, "glinerhli.error.percentage_out_of_range",
                    "{0} cannot be set to {1}, it accepts percentages from 0 to 100.", spokenNames.nameOf(targetItem),
                    rawValue));
        }
        return new PercentType(numeric.setScale(0, RoundingMode.HALF_UP));
    }

    private Command mapNumberCommand(String normalized, String rawValue, Item effectiveItem, Locale locale)
            throws InterpretationException {
        NumberWithUnit spoken = parseNumber(normalized);
        if (spoken == null || hasExtraNumber(normalized, locale) || hasTextBeforeNumber(normalized, locale)) {
            throw new InterpretationException(i18n.getText(locale, "glinerhli.error.invalid_number",
                    "Could not parse numeric value from: {0}", rawValue));
        }

        BigDecimal decimal;
        try {
            decimal = new BigDecimal(spoken.number());
        } catch (NumberFormatException e) {
            throw new InterpretationException(i18n.getText(locale, "glinerhli.error.invalid_number_syntax",
                    "Invalid numeric value: {0}", rawValue), e);
        }

        QuantityType<?> quantity = parseQuantity(normalized);
        if (quantity != null) {
            Unit<? extends Quantity<?>> unit = effectiveItem instanceof NumberItem numberItem ? numberItem.getUnit()
                    : null;
            // Invertible units are accepted, e.g. a color temperature in K for an item in mired
            if (unit != null && quantity.toInvertibleUnit(unit) == null) {
                throw new InterpretationException(i18n.getText(locale, "glinerhli.error.incompatible_unit",
                        "{0} cannot be set to {1}, the unit does not fit.", spokenNames.nameOf(effectiveItem),
                        rawValue));
            }
            return quantity;
        }
        // Not taken in the item's unit: "30 minutes" are not 30 seconds
        if (!spoken.unit().isEmpty()) {
            throw new InterpretationException(
                    i18n.getText(locale, "glinerhli.error.unknown_unit", "Unknown unit in: {0}", rawValue));
        }

        if (effectiveItem instanceof NumberItem numberItem) {
            Unit<? extends Quantity<?>> itemUnit = numberItem.getUnit();
            // Dimensionless items are commonly held in the system unit "one", where 50 would mean 5000 %. A spoken
            // number is a percentage, as these items are presented and stepped in percent.
            if (Units.ONE.equals(itemUnit)) {
                return new QuantityType<>(decimal, Units.PERCENT);
            }
            if (itemUnit != null) {
                return new QuantityType<>(decimal, itemUnit);
            }
        }
        return new DecimalType(decimal);
    }

    /**
     * Maps a relative change. A spoken amount (e.g. "5 degrees warmer", "20 % brighter") is applied to the current
     * state; without an amount, or with a value that has no number (e.g. "a bit"), the item is changed by one step.
     * An amount whose number cannot be read (e.g. "2,5" in English) is rejected instead.
     *
     * @param rawValue spoken amount, or {@code null} if none was given
     */
    private Command mapIncreaseDecrease(@Nullable String rawValue, Item targetItem, String baseType, boolean increase,
            Locale locale) throws InterpretationException {
        String normalized = rawValue != null ? normalizeLocalizedValue(locale, rawValue.trim()) : "";
        NumberWithUnit spoken = parseNumber(normalized);
        BigDecimal amount = spoken != null ? spoken.decimal() : null;
        if ((spoken != null && amount == null) || (amount != null && amount.signum() < 0)
                || hasExtraNumber(normalized, locale) || hasTextBeforeNumber(normalized, locale)) {
            throw invalidAmount(targetItem, Objects.requireNonNull(rawValue), locale);
        }
        switch (baseType) {
            case CoreItemFactory.DIMMER, CoreItemFactory.COLOR -> {
                if (amount == null && targetItem.getAcceptedCommandTypes().contains(IncreaseDecreaseType.class)) {
                    return increase ? IncreaseDecreaseType.INCREASE : IncreaseDecreaseType.DECREASE;
                }
                PercentType current = targetItem.getStateAs(PercentType.class);
                if (amount == null) {
                    int basePercent = current != null ? current.intValue() : (increase ? 0 : 100);
                    return new PercentType(
                            Math.clamp(basePercent + (increase ? DIMMER_STEP_PERCENT : -DIMMER_STEP_PERCENT), 0, 100));
                }
                return adjustPercent(current, percentAmount(normalized, amount, targetItem, rawValue, locale), increase,
                        targetItem, locale);
            }
            case CoreItemFactory.ROLLERSHUTTER -> {
                if (amount == null) {
                    return increase ? UpDownType.UP : UpDownType.DOWN;
                }
                // Raising a rollershutter (UP) lowers its percentage, as 0 % is fully open
                return adjustPercent(targetItem.getStateAs(PercentType.class),
                        percentAmount(normalized, amount, targetItem, rawValue, locale), !increase, targetItem, locale);
            }
            case CoreItemFactory.NUMBER -> {
                State state = targetItem.getState();
                if (state instanceof QuantityType<?> quantityState) {
                    QuantityType<?> base = quantityState;
                    // Dimensionless states are commonly held in the system unit "one" (e.g. 0.25 for 25 %), where
                    // a step of 1 would mean 100 %, so step them in percent as they are presented
                    if (Units.ONE.equals(quantityState.getUnit())) {
                        QuantityType<?> percent = quantityState.toUnit(Units.PERCENT);
                        if (percent != null) {
                            base = percent;
                        }
                    }
                    BigDecimal delta = amount == null ? BigDecimal.ONE
                            : quantityDelta(base, normalized, amount, targetItem, rawValue, locale);
                    return new QuantityType<>(base.toBigDecimal().add(increase ? delta : delta.negate()),
                            base.getUnit());
                }
                if (state instanceof DecimalType decimalState) {
                    BigDecimal delta = amount == null ? BigDecimal.ONE : amount;
                    return new DecimalType(decimalState.toBigDecimal().add(increase ? delta : delta.negate()));
                }
                throw new InterpretationException(i18n.getText(locale, "glinerhli.error.adjust_unknown_state",
                        "Cannot adjust {0} because its current value is unknown.", spokenNames.nameOf(targetItem)));
            }
        }

        throw new InterpretationException(i18n.getText(locale, "glinerhli.error.adjust_unsupported",
                "{0} cannot be increased or decreased.", spokenNames.nameOf(targetItem)));
    }

    /**
     * Returns the spoken amount as a percentage, rejecting amounts with another unit than percent.
     */
    private BigDecimal percentAmount(String normalized, BigDecimal amount, Item targetItem, @Nullable String rawValue,
            Locale locale) throws InterpretationException {
        NumberWithUnit spoken = parseNumber(normalized);
        String unit = spoken != null ? spoken.unit() : "";
        if (!unit.isEmpty() && !"%".equals(unit)) {
            throw invalidAmount(targetItem, Objects.requireNonNull(rawValue), locale);
        }
        return amount;
    }

    private PercentType adjustPercent(@Nullable PercentType current, BigDecimal amount, boolean add, Item targetItem,
            Locale locale) throws InterpretationException {
        if (current == null) {
            throw new InterpretationException(i18n.getText(locale, "glinerhli.error.adjust_unknown_state",
                    "Cannot adjust {0} because its current value is unknown.", spokenNames.nameOf(targetItem)));
        }
        BigDecimal next = current.toBigDecimal().add(add ? amount : amount.negate());
        return new PercentType(
                next.max(BigDecimal.ZERO).min(BigDecimal.valueOf(100)).setScale(0, RoundingMode.HALF_UP));
    }

    /**
     * Converts the spoken amount into a difference in the unit of the current state. An amount without unit is taken
     * in the state's unit; an amount with unit is converted as a difference, so that "2 °F" on a °C item adds 1.1 °C
     * rather than the absolute temperature of 2 °F.
     */
    @SuppressWarnings({ "rawtypes", "unchecked" })
    private BigDecimal quantityDelta(QuantityType<?> base, String normalized, BigDecimal amount, Item targetItem,
            @Nullable String rawValue, Locale locale) throws InterpretationException {
        QuantityType<?> spoken = parseQuantity(normalized);
        if (spoken == null) {
            NumberWithUnit parsed = parseNumber(normalized);
            if (parsed != null && !parsed.unit().isEmpty()) {
                throw invalidAmount(targetItem, Objects.requireNonNull(rawValue), locale);
            }
            return amount;
        }
        QuantityType<?> converted = spoken.getUnit().isCompatible(base.getUnit())
                ? ((QuantityType) spoken).toUnitRelative(base.getUnit())
                : null;
        if (converted == null) {
            throw invalidAmount(targetItem, Objects.requireNonNull(rawValue), locale);
        }
        return converted.toBigDecimal();
    }

    private InterpretationException invalidAmount(Item targetItem, String rawValue, Locale locale) {
        return new InterpretationException(i18n.getText(locale, "glinerhli.error.adjust_invalid_amount",
                "{0} cannot be adjusted by {1}.", spokenNames.nameOf(targetItem), rawValue.trim()));
    }

    private Command mapOpenClose(Item targetItem, String baseType, boolean open, Locale locale)
            throws InterpretationException {
        if (CoreItemFactory.CONTACT.equals(baseType)) {
            throw new UnrecoverableInterpretationException(i18n.getText(locale, "glinerhli.error.contact_read_only",
                    "{0} is a read-only contact sensor and cannot be controlled.", spokenNames.nameOf(targetItem)));
        }
        if (supports(Intent.OPEN, targetItem)) {
            return open ? UpDownType.UP : UpDownType.DOWN;
        }
        throw new InterpretationException(i18n.getText(locale, "glinerhli.error.open_close_unsupported",
                "{0} cannot be opened or closed.", spokenNames.nameOf(targetItem)));
    }

    private Command mapStop(Item targetItem, String baseType, Locale locale) throws InterpretationException {
        if (CoreItemFactory.ROLLERSHUTTER.equals(baseType)
                || targetItem.getAcceptedCommandTypes().contains(StopMoveType.class)) {
            return StopMoveType.STOP;
        }
        if (supports(Intent.PAUSE, targetItem)) {
            return PlayPauseType.PAUSE;
        }
        throw new InterpretationException(i18n.getText(locale, "glinerhli.error.stop_unsupported",
                "{0} cannot be stopped.", spokenNames.nameOf(targetItem)));
    }

    private Command mapToggle(Item targetItem, Locale locale) throws InterpretationException {
        if (supports(Intent.TURN_ON, targetItem)) {
            OnOffType current = targetItem.getStateAs(OnOffType.class);
            if (current != null) {
                return current == OnOffType.ON ? OnOffType.OFF : OnOffType.ON;
            }
            throw new InterpretationException(i18n.getText(locale, "glinerhli.error.toggle_unknown_state",
                    "Cannot toggle {0} because its current state is unknown.", spokenNames.nameOf(targetItem)));
        }
        if (supports(Intent.PLAY, targetItem)) {
            State state = targetItem.getState();
            if (state instanceof PlayPauseType playPause) {
                return playPause == PlayPauseType.PLAY ? PlayPauseType.PAUSE : PlayPauseType.PLAY;
            }
            throw new InterpretationException(i18n.getText(locale, "glinerhli.error.toggle_unknown_state",
                    "Cannot toggle {0} because its current state is unknown.", spokenNames.nameOf(targetItem)));
        }
        throw new InterpretationException(i18n.getText(locale, "glinerhli.error.toggle_unsupported",
                "{0} cannot be toggled.", spokenNames.nameOf(targetItem)));
    }

    private Command mapPlayPause(Item targetItem, PlayPauseType command, Locale locale) throws InterpretationException {
        if (!supports(Intent.PLAY, targetItem)) {
            throw new InterpretationException(i18n.getText(locale, "glinerhli.error.play_pause_unsupported",
                    "{0} does not support play or pause.", spokenNames.nameOf(targetItem)));
        }
        return command;
    }

    private Command mapNextPrevious(Item targetItem, NextPreviousType command, Locale locale)
            throws InterpretationException {
        if (!supports(Intent.NEXT, targetItem)) {
            throw new InterpretationException(i18n.getText(locale, "glinerhli.error.next_prev_unsupported",
                    "{0} does not support skipping tracks.", spokenNames.nameOf(targetItem)));
        }
        return command;
    }

    /**
     * Checks {@link CommandDescription} and {@link StateDescription} options for a case-insensitive label match and
     * parses the corresponding command via {@link TypeParser#parseCommand(List, String)}.
     */
    static @Nullable Command matchDescriptionOption(String extractedValue, Item item, Locale locale) {
        CommandDescription cmdDesc = item.getCommandDescription(locale);
        if (cmdDesc != null) {
            for (CommandOption option : cmdDesc.getCommandOptions()) {
                String label = option.getLabel();
                if ((label != null && label.trim().equalsIgnoreCase(extractedValue))
                        || option.getCommand().trim().equalsIgnoreCase(extractedValue)) {
                    Command parsed = TypeParser.parseCommand(item.getAcceptedCommandTypes(), option.getCommand());
                    if (parsed != null) {
                        return parsed;
                    }
                }
            }
        }

        StateDescription stateDesc = item.getStateDescription(locale);
        if (stateDesc != null) {
            for (StateOption option : stateDesc.getOptions()) {
                String label = option.getLabel();
                if ((label != null && label.trim().equalsIgnoreCase(extractedValue))
                        || option.getValue().trim().equalsIgnoreCase(extractedValue)) {
                    Command parsed = TypeParser.parseCommand(item.getAcceptedCommandTypes(), option.getValue());
                    if (parsed != null) {
                        return parsed;
                    }
                }
            }
        }
        return null;
    }

    static String normalizeLocalizedValue(Locale locale, String rawValue) {
        return LanguageRegistry.forLocale(locale).normalizeValue(rawValue);
    }

    /**
     * Returns {@code true} if the value has a second number or a number word that is not part of a number, e.g. "21 5"
     * or "21 point" when speech recognition stopped early, or "21 and a half". Such a value is rejected rather than cut
     * short.
     */
    private static boolean hasExtraNumber(String normalized, Locale locale) {
        NumberWithUnit spoken = parseNumber(normalized);
        if (spoken != null && SEPARATE_NUMBER.matcher(spoken.unit()).find()) {
            return true;
        }
        LanguageSupport language = LanguageRegistry.forLocale(locale);
        return Arrays.stream(normalized.split("[^\\p{L}]+")).anyMatch(language::isNumberWord);
    }

    /**
     * Returns {@code true} if words that may change the number's meaning precede it, e.g. "below 18". Action words
     * such as "to" may be part of the value slot.
     */
    private static boolean hasTextBeforeNumber(String normalized, Locale locale) {
        LanguageSupport language = LanguageRegistry.forLocale(locale);
        return Arrays.stream(textBeforeNumber(normalized).toLowerCase(Locale.ROOT).split("[^\\p{L}]+"))
                .anyMatch(word -> !word.isEmpty() && !language.isActionWord(word));
    }

    /**
     * Formats an Item's current state into a natural, localized spoken response for {@code query_state}.
     *
     * @param item item whose state to report
     * @param locale active user locale
     * @param zoneId timezone used for {@code DateTimeType} formatting
     * @return spoken response sentence
     */
    public String formatStateResponse(Item item, Locale locale, ZoneId zoneId) {
        State state = item.getState();
        String name = state instanceof OnOffType ? spokenNames.nameOfSwitched(item) : spokenNames.nameOf(item);

        if (state instanceof UnDefType) {
            return i18n.getText(locale, "glinerhli.state.unavailable", "{0} is currently unavailable.", name);
        }

        String formattedValue = formatLocalizedStateValue(item, state, locale, zoneId, i18n, false);
        return i18n.getText(locale, "glinerhli.state.format", "{0} is {1}", name, formattedValue);
    }

    /**
     * Formats an Item state value for a spoken response in the requested locale.
     * <p>
     * Numbers with a format pattern are formatted here in the requested locale, as {@link ItemDisplayStateUtil}
     * formats them in the default locale of the JVM. State options, transformations, and other patterns (e.g. dates or
     * durations) are delegated to {@link ItemDisplayStateUtil}. States without pattern or option are spoken naturally
     * rather than as raw values such as {@code ON} or {@code 21.481577496826375 °C}.
     *
     * @param exact whether a pattern may not round the number, as for a value that was just sent
     */
    static String formatLocalizedStateValue(Item item, State state, Locale locale, ZoneId zoneId, I18nSupport i18n,
            boolean exact) {
        StateDescription stateDesc = item.getStateDescription(locale);
        if (stateDesc != null) {
            String pattern = stateDesc.getPattern();
            boolean hasPattern = pattern != null && !pattern.isBlank();
            boolean hasOption = hasMatchingOption(stateDesc, state);
            if (pattern != null && hasPattern && !hasOption) {
                String formatted = formatNumber(state, pattern, locale, exact);
                if (formatted != null) {
                    return formatted;
                }
            }
            if (hasPattern || hasOption) {
                String displayState = ItemDisplayStateUtil.formatState(item.getName(), pattern, stateDesc.getOptions(),
                        state, zoneId);
                if (displayState != null && !displayState.isBlank()) {
                    return displayState;
                }
            }
        }

        State presentationState = toPresentationUnit(state);
        switch (presentationState) {
            case OnOffType onOff -> {
                return onOff == OnOffType.ON ? i18n.getText(locale, "glinerhli.state.on", "on")
                        : i18n.getText(locale, "glinerhli.state.off", "off");
            }
            case OpenClosedType openClosed -> {
                return openClosed == OpenClosedType.OPEN ? i18n.getText(locale, "glinerhli.state.open", "open")
                        : i18n.getText(locale, "glinerhli.state.closed", "closed");
            }
            case PlayPauseType playPause -> {
                return playPause == PlayPauseType.PLAY ? i18n.getText(locale, "glinerhli.state.playing", "playing")
                        : i18n.getText(locale, "glinerhli.state.paused", "paused");
            }
            case PercentType percent -> {
                return percent.intValue() + "%";
            }
            case QuantityType<?> quantity -> {
                NumberFormat nf = NumberFormat.getNumberInstance(locale);
                nf.setGroupingUsed(false);
                nf.setMaximumFractionDigits(MAX_FRACTION_DIGITS);
                String numStr = nf.format(quantity.toBigDecimal());
                String unitStr = quantity.getUnit().toString();
                return unitStr.isEmpty() || "one".equalsIgnoreCase(unitStr) ? numStr : numStr + " " + unitStr;
            }
            case DecimalType decimal -> {
                NumberFormat nf = NumberFormat.getNumberInstance(locale);
                nf.setGroupingUsed(false);
                nf.setMaximumFractionDigits(MAX_FRACTION_DIGITS);
                return nf.format(decimal.toBigDecimal());
            }
            default -> {
            }
        }
        return presentationState.toFullString();
    }

    private static boolean hasMatchingOption(StateDescription stateDesc, State state) {
        String value = state.toString();
        return stateDesc.getOptions().stream()
                .anyMatch(option -> option.getLabel() != null && option.getValue().equals(value));
    }

    /**
     * Formats a number or quantity with a plain format pattern in the given locale, converting quantities to the
     * pattern unit and substituting {@code %unit%} like {@link QuantityType#format(String)}. Returns {@code null} for
     * other states and patterns, e.g. transformations, {@code %s}, or time patterns of durations.
     *
     * @param exact whether to show the fraction digits that the pattern would round away, e.g. 22.5 for {@code %.0f}
     */
    private static @Nullable String formatNumber(State state, String pattern, Locale locale, boolean exact) {
        if (ItemDisplayStateUtil.EXTRACT_TRANSFORM_FUNCTION_PATTERN.matcher(pattern).find() || pattern.contains("%s")
                || pattern.contains("%S")) {
            return null;
        }
        String formatPattern = pattern;
        BigDecimal value;
        if (state instanceof QuantityType<?> quantity) {
            boolean unitPlaceholder = pattern.contains(UnitUtils.UNIT_PLACEHOLDER);
            if (quantity.getUnit().isCompatible(Units.SECOND) && !unitPlaceholder) {
                return null;
            }
            QuantityType<?> effective = quantity;
            Unit<?> patternUnit = UnitUtils.parseUnit(pattern);
            if (patternUnit != null && !quantity.getUnit().equals(patternUnit)) {
                QuantityType<?> converted = quantity.toInvertibleUnit(patternUnit);
                if (converted != null) {
                    effective = converted;
                }
            } else if (patternUnit == null && toPresentationUnit(quantity) instanceof QuantityType<?> presentation) {
                effective = presentation;
            }
            if (unitPlaceholder) {
                String unitSymbol = Units.PERCENT.equals(effective.getUnit()) ? "%%" : effective.getUnit().toString();
                formatPattern = pattern.replace(UnitUtils.UNIT_PLACEHOLDER, unitSymbol);
            }
            value = effective.toBigDecimal();
        } else if (state instanceof DecimalType decimal) {
            value = decimal.toBigDecimal();
        } else {
            return null;
        }
        int fractionDigits = Math.min(value.stripTrailingZeros().scale(), MAX_FRACTION_DIGITS);
        if (exact && fractionDigits > 0) {
            formatPattern = NUMBER_CONVERSION_PATTERN.matcher(formatPattern).replaceAll(conversion -> {
                String precision = conversion.group("precision");
                boolean rounds = conversion.group().endsWith("d")
                        || (precision != null && Integer.parseInt(precision) < fractionDigits);
                return Matcher.quoteReplacement(rounds ? "%." + fractionDigits + "f" : conversion.group());
            });
        }
        try {
            return String.format(locale, formatPattern, formatArgument(formatPattern, value));
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    /**
     * Dimensionless states are commonly held in the system unit "one" (e.g. 0.25), but presented as percent (25 %).
     */
    private static State toPresentationUnit(State state) {
        if (state instanceof QuantityType<?> quantity && Units.ONE.equals(quantity.getUnit())) {
            QuantityType<?> percent = quantity.toUnit(Units.PERCENT);
            if (percent != null) {
                return percent;
            }
        }
        return state;
    }

    /**
     * Returns the value as formatting argument; integer conversions such as {@code %d} reject {@link BigDecimal}.
     */
    private static Object formatArgument(String pattern, BigDecimal value) {
        return INTEGER_CONVERSION_PATTERN.matcher(pattern).find()
                ? value.setScale(0, RoundingMode.HALF_UP).toBigInteger()
                : value;
    }

    /**
     * Formats a concise spoken confirmation after dispatching one or more commands.
     * A new value is said by the label of the first Item's command option for it, e.g. "Morning Jazz", otherwise the
     * same way as its state, e.g. "30%", but without rounding it.
     */
    public String formatCommandConfirmation(List<Item> items, Command command, Locale locale, ZoneId zoneId) {
        String names = items.stream()
                .map(command instanceof OnOffType ? spokenNames::nameOfSwitched : spokenNames::nameOf)
                .collect(Collectors.joining(", "));
        return switch (command) {
            case OnOffType onOff ->
                onOff == OnOffType.ON ? i18n.getText(locale, "glinerhli.confirm.turned_on", "Turned on {0}.", names)
                        : i18n.getText(locale, "glinerhli.confirm.turned_off", "Turned off {0}.", names);
            case UpDownType upDown ->
                upDown == UpDownType.UP ? i18n.getText(locale, "glinerhli.confirm.opened", "Opened {0}.", names)
                        : i18n.getText(locale, "glinerhli.confirm.closed", "Closed {0}.", names);
            case StopMoveType.STOP, StopMoveType.MOVE ->
                i18n.getText(locale, "glinerhli.confirm.stopped", "Stopped {0}.", names);
            case PlayPauseType playPause -> playPause == PlayPauseType.PLAY
                    ? i18n.getText(locale, "glinerhli.confirm.playing", "Started playback on {0}.", names)
                    : i18n.getText(locale, "glinerhli.confirm.paused", "Paused {0}.", names);
            case NextPreviousType nextPrev -> nextPrev == NextPreviousType.NEXT
                    ? i18n.getText(locale, "glinerhli.confirm.next", "Skipped to next on {0}.", names)
                    : i18n.getText(locale, "glinerhli.confirm.previous", "Skipped to previous on {0}.", names);
            case IncreaseDecreaseType increaseDecrease -> increaseDecrease == IncreaseDecreaseType.INCREASE
                    ? i18n.getText(locale, "glinerhli.confirm.turned_up", "Turned up {0}.", names)
                    : i18n.getText(locale, "glinerhli.confirm.turned_down", "Turned down {0}.", names);
            // HSBType is a PercentType. Its value would be spoken as the brightness.
            case PercentType percent when percent instanceof HSBType ->
                i18n.getText(locale, "glinerhli.confirm.color", "Changed the color of {0}.", names);
            case State state -> i18n.getText(locale, "glinerhli.confirm.set", "Set {0} to {1}.", names,
                    Objects.requireNonNullElseGet(commandOptionLabel(items.getFirst(), command, locale),
                            () -> formatLocalizedStateValue(items.getFirst(), state, locale, zoneId, i18n, true)));
            default -> i18n.getText(locale, "glinerhli.confirm.set", "Set {0} to {1}.", names, command.toFullString());
        };
    }

    /**
     * Formats the spoken confirmation after locking or unlocking the items.
     */
    public String formatLockConfirmation(Collection<Item> items, Intent intent, Locale locale) {
        String names = items.stream().map(spokenNames::nameOf).collect(Collectors.joining(", "));
        return intent == Intent.LOCK ? i18n.getText(locale, "glinerhli.confirm.locked", "Locked {0}.", names)
                : i18n.getText(locale, "glinerhli.confirm.unlocked", "Unlocked {0}.", names);
    }

    /**
     * Returns true if you can see or hear the result of the command right away. Then the short response is enough.
     * This is the case for switching, opening, closing, stopping, turning up or down, media control, colors and
     * percentages such as brightness or volume. For other values, e.g. modes or temperatures, the answer says the new
     * value.
     */
    public static boolean isNoticeable(Command command) {
        // HSBType is a PercentType
        return command instanceof OnOffType || command instanceof UpDownType || command instanceof StopMoveType
                || command instanceof PlayPauseType || command instanceof NextPreviousType
                || command instanceof IncreaseDecreaseType || command instanceof PercentType
                || (command instanceof QuantityType<?> quantity && Units.PERCENT.equals(quantity.getUnit()));
    }

    /**
     * Returns the label of the item's command option for the command, e.g. "Morning Jazz" for "fav1", or
     * {@code null} if it has none. State options are spoken by {@link #formatLocalizedStateValue}.
     */
    private static @Nullable String commandOptionLabel(Item item, Command command, Locale locale) {
        CommandDescription cmdDesc = item.getCommandDescription(locale);
        if (cmdDesc != null) {
            String value = command.toFullString();
            for (CommandOption option : cmdDesc.getCommandOptions()) {
                String label = option.getLabel();
                if (label != null && !label.isBlank() && option.getCommand().equals(value)) {
                    return label.trim();
                }
            }
        }
        return null;
    }
}
