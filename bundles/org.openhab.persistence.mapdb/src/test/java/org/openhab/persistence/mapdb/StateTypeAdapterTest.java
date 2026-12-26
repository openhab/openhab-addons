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
package org.openhab.persistence.mapdb;

import static org.hamcrest.CoreMatchers.*;
import static org.hamcrest.MatcherAssert.assertThat;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.math.BigDecimal;
import java.util.List;
import java.util.Objects;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.openhab.core.library.types.DateTimeType;
import org.openhab.core.library.types.DecimalType;
import org.openhab.core.library.types.HSBType;
import org.openhab.core.library.types.OnOffType;
import org.openhab.core.library.types.OpenClosedType;
import org.openhab.core.library.types.PercentType;
import org.openhab.core.library.types.PlayPauseType;
import org.openhab.core.library.types.PointType;
import org.openhab.core.library.types.QuantityType;
import org.openhab.core.library.types.RawType;
import org.openhab.core.library.types.RewindFastforwardType;
import org.openhab.core.library.types.StringListType;
import org.openhab.core.library.types.StringType;
import org.openhab.core.library.types.UpDownType;
import org.openhab.core.library.unit.ImperialUnits;
import org.openhab.core.library.unit.SIUnits;
import org.openhab.core.library.unit.Units;
import org.openhab.core.types.State;
import org.openhab.core.types.UnDefType;
import org.openhab.persistence.mapdb.internal.StateTypeAdapter;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;

/**
 *
 * @author Martin Kühl - Initial contribution
 */
@NonNullByDefault
public class StateTypeAdapterTest {
    private Gson mapper = new GsonBuilder().setDateFormat(DateTimeType.DATE_PATTERN_JSON_COMPAT)
            .registerTypeHierarchyAdapter(State.class, new StateTypeAdapter()).create();

    private static final List<DecimalType> DECIMAL_TYPE_VALUES = List.of(DecimalType.ZERO, new DecimalType(1.123),
            new DecimalType(10000000));

    private static final List<HSBType> HSB_TYPE_VALUES = List.of(HSBType.BLACK, HSBType.GREEN, HSBType.WHITE,
            HSBType.fromRGB(1, 2, 3), HSBType.fromRGB(11, 22, 33), HSBType.fromRGB(0, 0, 255));

    private static final List<OnOffType> ON_OFF_TYPE_VALUES = List.of(OnOffType.ON, OnOffType.OFF);

    private static final List<PercentType> PERCENT_TYPE_VALUES = List.of(PercentType.ZERO, PercentType.HUNDRED,
            PercentType.valueOf("0.0000001"), PercentType.valueOf("12"), PercentType.valueOf("99.999"));

    private static final List<QuantityType<?>> QUANTITY_TYPE_VALUES = List.of(QuantityType.valueOf("0 W"),
            QuantityType.valueOf("1 kW"), QuantityType.valueOf(20, Units.AMPERE),
            new QuantityType<>(new BigDecimal("21.23"), SIUnits.CELSIUS),
            new QuantityType<>(new BigDecimal("75"), ImperialUnits.MILES_PER_HOUR),
            QuantityType.valueOf(1000, Units.KELVIN), QuantityType.valueOf(100, Units.METRE_PER_SQUARE_SECOND));

    private static final List<StringType> STRING_TYPE_VALUES = List.of(StringType.valueOf("test"),
            StringType.valueOf("a b c 1 2 3"), StringType.valueOf(""), StringType.valueOf("@@@###   @@@"));

    private static final List<DateTimeType> DATE_TIME_TYPE_VALUES = List
            .of(new DateTimeType("2026-12-18T19:00:00.000+0200"), new DateTimeType("2020-01-01T00:00:00.123Z"));

    private static final List<OpenClosedType> OPEN_CLOSED_TYPE_VALUES = List.of(OpenClosedType.OPEN,
            OpenClosedType.CLOSED);

    private static final List<UpDownType> UP_DOWN_TYPE_VALUES = List.of(UpDownType.UP, UpDownType.DOWN);

    private static final List<PlayPauseType> PLAY_PAUSE_TYPE_VALUES = List.of(PlayPauseType.PLAY, PlayPauseType.PAUSE);

    private static final List<RewindFastforwardType> REWIND_FASTFORWARD_TYPE_VALUES = List
            .of(RewindFastforwardType.REWIND, RewindFastforwardType.FASTFORWARD);

    private static final List<PointType> POINT_TYPE_VALUES = List.of(new PointType("52.520008,13.404954"),
            new PointType("52.520008,13.404954,34"));

    private static final List<StringListType> STRING_LIST_TYPE_VALUES = List.of(new StringListType("foo", "bar", "baz"),
            new StringListType("single"));

    private static final List<RawType> RAW_TYPE_VALUES = List
            .of(new RawType(new byte[] { 1, 2, 3, 4 }, "application/octet-stream"));

    private static final List<UnDefType> UNDEF_TYPE_VALUES = List.of(UnDefType.NULL, UnDefType.UNDEF);

    private static final List<State> VALUES = Stream.of(DECIMAL_TYPE_VALUES, HSB_TYPE_VALUES, ON_OFF_TYPE_VALUES,
            PERCENT_TYPE_VALUES, QUANTITY_TYPE_VALUES, STRING_TYPE_VALUES, DATE_TIME_TYPE_VALUES,
            OPEN_CLOSED_TYPE_VALUES, UP_DOWN_TYPE_VALUES, PLAY_PAUSE_TYPE_VALUES, REWIND_FASTFORWARD_TYPE_VALUES,
            POINT_TYPE_VALUES, STRING_LIST_TYPE_VALUES, RAW_TYPE_VALUES, UNDEF_TYPE_VALUES)
            .flatMap(list -> list.stream()).collect(Collectors.toList());

    @ParameterizedTest
    @MethodSource
    public void readWriteRoundtripShouldRecreateTheWrittenState(State state) {
        String json = mapper.toJson(state);
        State actual = Objects.requireNonNull(mapper.fromJson(json, State.class));
        assertThat(actual, is(equalTo(state)));
    }

    public static Stream<State> readWriteRoundtripShouldRecreateTheWrittenState() {
        return VALUES.stream();
    }

    @Test
    void readReturnsNullForJsonNull() {
        assertNull(mapper.fromJson("null", State.class));
    }

    @Test
    void readReturnsNullForJsonObject() {
        assertNull(mapper.fromJson("{\"field\": 1}", State.class));
    }

    @Test
    void readReturnsNullForNonStringPrimitivesAndArrays() {
        assertNull(mapper.fromJson("123", State.class));
        assertNull(mapper.fromJson("true", State.class));
        assertNull(mapper.fromJson("[1, 2, 3]", State.class));
    }

    @Test
    void writeNullStateProducesJsonNull() {
        assertThat(mapper.toJson(null, State.class), is(equalTo("null")));
    }

    @Test
    void readReturnsNullForNonStateClass() {
        assertNull(mapper.fromJson("\"java.lang.String@@@hello\"", State.class));
    }

    @Test
    void readReturnsNullWhenTypeSeparatorMissing() {
        // Simulates a corrupted or otherwise malformed record with no "@@@" separator.
        assertNull(mapper.fromJson("\"not-a-valid-encoded-state\"", State.class));
    }

    @Test
    void readReturnsNullForUnresolvableStateClass() {
        // Simulates disk corruption in the class-name bytes, or a class renamed/removed
        // since the record was written by an older openHAB version.
        assertNull(mapper.fromJson("\"org.openhab.core.library.types.NoSuchType@@@23.5\"", State.class));
    }

    @Test
    void readReturnsNullWhenValueCannotBeParsedIntoResolvedType() {
        // Class resolves fine, but the value string is not parsable into it.
        assertNull(mapper.fromJson("\"org.openhab.core.library.types.DecimalType@@@not-a-number\"", State.class));
    }
}
