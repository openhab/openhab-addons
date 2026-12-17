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
package org.openhab.binding.airparif.internal.api;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.Set;
import java.util.stream.Stream;

import javax.measure.Unit;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.openhab.binding.airparif.internal.api.AirParifApi.Appreciation;
import org.openhab.binding.airparif.internal.api.AirParifApi.Scope;
import org.openhab.core.library.types.DateTimeType;
import org.openhab.core.library.types.DecimalType;
import org.openhab.core.library.types.QuantityType;
import org.openhab.core.library.types.StringType;
import org.openhab.core.types.State;
import org.openhab.core.types.UnDefType;

import com.google.gson.annotations.SerializedName;

/**
 * {@link AirParifDto} class defines DTO used to interact with server api
 * Response schema : https://api.airparif.fr/openapi.json
 *
 * @author Gaël L'hopital - Initial contribution
 *
 */
@NonNullByDefault
public class AirParifDto {
    public static final ZoneId DEFAULT_TZ = ZoneId.of("Europe/Paris");

    public record Version(//
            String version) {
    }

    public record KeyInfo(//
            Instant expiration, //
            @SerializedName("droits") Set<Scope> scopes) {
    }

    public record Message(//
            String fr, //
            @Nullable String en) {
    }

    public record PollutantConcentration(//
            Pollutant pollutant, //
            int min, //
            int max) {

        private State getQuantity(int value) {
            Unit<?> unit = pollutant.unit;
            if (unit != null) {
                return new QuantityType<>(value, unit);
            }
            return UnDefType.NULL;
        }

        public State getMin() {
            return getQuantity(min);
        }

        public State getMax() {
            return getQuantity(max);
        }
    }

    public record PollutantEpisode(//
            @SerializedName("nom") Pollutant pollutant, //
            @SerializedName("niveau") String level) {
    }

    public record DailyBulletin(//
            @SerializedName("date") LocalDate previsionDate, //
            @SerializedName("date_previ") LocalDate productionDate, //
            @SerializedName("disponible") boolean available, //
            Message bulletin, //
            @Nullable Set<PollutantConcentration> concentrations) {
        public String dayDescription() {
            return bulletin.fr;
        }

        public boolean isToday() {
            return previsionDate.equals(LocalDate.now(DEFAULT_TZ));
        }

        public Set<PollutantConcentration> concentrations() {
            Set<PollutantConcentration> local = concentrations;
            return local == null ? Set.of() : local;
        }
    }

    public record DailyEpisode(//
            @SerializedName("actif") boolean active, //
            @SerializedName("polluants") Set<PollutantEpisode> pollutants) {
    }

    public record Bulletin( //
            @SerializedName("jour") DailyBulletin today, //
            @SerializedName("demain") DailyBulletin tomorrow) {

        public Stream<DailyBulletin> days() {
            return Set.of(today, tomorrow).stream();
        }
    }

    public record Episode( //
            @SerializedName("actif") boolean active, //
            Message message, //
            @SerializedName("jour") DailyEpisode today, //
            @SerializedName("demain") DailyEpisode tomorrow) {
    }

    public record Concentration(//
            @SerializedName("polluant") Pollutant pollutant, //
            @Nullable Instant date, //
            @SerializedName("valeurs") @Nullable Double @Nullable [] values, //
            @Nullable String message) {

        public State getMessage() {
            return message != null ? new StringType(message) : UnDefType.NULL;
        }

        public State getQuantity() {
            Unit<?> unit = pollutant.unit;
            Double value = getValue();
            return unit != null && value != null ? new QuantityType<>(value, unit) : UnDefType.NULL;
        }

        public State getDate() {
            @Nullable
            Instant localDate = date;
            return localDate != null ? new DateTimeType(localDate) : UnDefType.NULL;
        }

        public @Nullable Double getValue() {
            Double[] localValues = values;
            return localValues != null && localValues.length > 0 ? localValues[0] : null;
        }

        public @Nullable Integer getAlertLevel() {
            Appreciation appreciation = pollutant.getAppreciation(getValue());
            return Appreciation.UNKNOWN.equals(appreciation) ? null : appreciation.ordinal();
        }

        public State getAlertState() {
            Appreciation appreciation = pollutant.getAppreciation(getValue());
            return Appreciation.UNKNOWN.equals(appreciation) ? UnDefType.NULL : new DecimalType(appreciation.ordinal());
        }
    }

    public record Route(//
            @SerializedName("dateRequise") Instant requestedDate, //
            double[][] longlats, //
            @SerializedName("resultats") List<Concentration> concentrations) {

    }

    public record ItineraireResponse(@SerializedName("itineraires") @Nullable Route @Nullable [] routes) {
    }
}
