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
package org.openhab.binding.verisure.internal.dto;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.openhab.binding.verisure.internal.dto.VerisureBaseThingDTO.Installation;

import com.google.gson.annotations.SerializedName;

/**
 * The installation(s) of the Verisure System returned by {@code fetchAllInstallations}.
 *
 * @author Jan Gustafsson - Initial contribution
 * @author Pauli Anttila - Updated for fetchAllInstallations schema and address metadata
 */
@NonNullByDefault
public class VerisureInstallationsDTO {

    private Data data = new Data();

    public Data getData() {
        return data;
    }

    @Override
    public int hashCode() {
        return Objects.hash(data);
    }

    @Override
    public boolean equals(@Nullable Object obj) {
        if (this == obj) {
            return true;
        }
        if (!(obj instanceof VerisureInstallationsDTO other)) {
            return false;
        }
        return Objects.equals(data, other.data);
    }

    @Override
    public String toString() {
        return "VerisureInstallationsDTO [data=" + data + "]";
    }

    public static class Data {
        private Installation installation = new Installation();
        private Account account = new Account();

        public Account getAccount() {
            return account;
        }

        public Installation getInstallation() {
            return installation;
        }

        public void setInstallation(Installation installation) {
            this.installation = installation;
        }

        @Override
        public int hashCode() {
            return Objects.hash(account, installation);
        }

        @Override
        public boolean equals(@Nullable Object obj) {
            if (this == obj) {
                return true;
            }
            if (!(obj instanceof Data other)) {
                return false;
            }
            return Objects.equals(account, other.account) && Objects.equals(installation, other.installation);
        }

        @Override
        public String toString() {
            return "Data [installation=" + installation + ", account=" + account + "]";
        }
    }

    public static class Account {

        @SerializedName("__typename")
        private @Nullable String typename;
        @SerializedName(value = "installations", alternate = { "owainstallations" })
        private List<Owainstallation> owainstallations = new ArrayList<>();

        public @Nullable String getTypename() {
            return typename;
        }

        public List<Owainstallation> getOwainstallations() {
            return owainstallations;
        }

        public List<Owainstallation> getInstallations() {
            return owainstallations;
        }

        @Override
        public int hashCode() {
            return Objects.hash(owainstallations, typename);
        }

        @Override
        public boolean equals(@Nullable Object obj) {
            if (this == obj) {
                return true;
            }
            if (!(obj instanceof Account other)) {
                return false;
            }
            return Objects.equals(owainstallations, other.owainstallations) && Objects.equals(typename, other.typename);
        }

        @Override
        public String toString() {
            return "Account [typename=" + typename + ", installations=" + owainstallations + "]";
        }
    }

    public static class Address {
        private @Nullable String street;
        private @Nullable String city;
        @SerializedName(value = "postalNumber", alternate = { "postalCode" })
        private @Nullable String postalCode;

        public @Nullable String getStreet() {
            return street;
        }

        public @Nullable String getCity() {
            return city;
        }

        public @Nullable String getPostalCode() {
            return postalCode;
        }

        public @Nullable String formatAddress() {
            List<String> parts = new ArrayList<>();
            if (street != null && !street.isBlank()) {
                parts.add(street.trim());
            }
            StringBuilder cityPart = new StringBuilder();
            if (postalCode != null && !postalCode.isBlank()) {
                cityPart.append(postalCode.trim());
            }
            if (city != null && !city.isBlank()) {
                if (!cityPart.isEmpty()) {
                    cityPart.append(' ');
                }
                cityPart.append(city.trim());
            }
            if (!cityPart.isEmpty()) {
                parts.add(cityPart.toString());
            }
            return parts.isEmpty() ? null : String.join(", ", parts);
        }

        @Override
        public int hashCode() {
            return Objects.hash(street, city, postalCode);
        }

        @Override
        public boolean equals(@Nullable Object obj) {
            if (this == obj) {
                return true;
            }
            if (!(obj instanceof Address other)) {
                return false;
            }
            return Objects.equals(street, other.street) && Objects.equals(city, other.city)
                    && Objects.equals(postalCode, other.postalCode);
        }

        @Override
        public String toString() {
            return "Address [street=" + street + ", city=" + city + ", postalCode=" + postalCode + "]";
        }
    }

    public static class Owainstallation {

        @SerializedName("__typename")
        private @Nullable String typename;
        private @Nullable String alias;
        private @Nullable String dealerId;
        private @Nullable String giid;
        private @Nullable String subsidiary;
        @SerializedName(value = "customerType", alternate = { "type" })
        private @Nullable String type;
        private @Nullable String locale;
        private @Nullable Integer pinCodeLength;
        private @Nullable Address address;

        public @Nullable String getTypename() {
            return typename;
        }

        public @Nullable String getAlias() {
            return alias;
        }

        public @Nullable String getDealerId() {
            return dealerId;
        }

        public @Nullable String getGiid() {
            return giid;
        }

        public @Nullable String getSubsidiary() {
            return subsidiary;
        }

        public @Nullable String getType() {
            return type;
        }

        public @Nullable String getLocale() {
            return locale;
        }

        public @Nullable Integer getPinCodeLength() {
            return pinCodeLength;
        }

        public @Nullable Address getAddress() {
            return address;
        }

        @Override
        public int hashCode() {
            return Objects.hash(alias, dealerId, giid, subsidiary, type, locale, pinCodeLength, address, typename);
        }

        @Override
        public boolean equals(@Nullable Object obj) {
            if (this == obj) {
                return true;
            }
            if (!(obj instanceof Owainstallation other)) {
                return false;
            }
            return Objects.equals(alias, other.alias) && Objects.equals(dealerId, other.dealerId)
                    && Objects.equals(giid, other.giid) && Objects.equals(subsidiary, other.subsidiary)
                    && Objects.equals(type, other.type) && Objects.equals(locale, other.locale)
                    && Objects.equals(pinCodeLength, other.pinCodeLength) && Objects.equals(address, other.address)
                    && Objects.equals(typename, other.typename);
        }

        @Override
        public String toString() {
            return "Owainstallation [typename=" + typename + ", alias=" + alias + ", dealerId=" + dealerId + ", giid="
                    + giid + ", subsidiary=" + subsidiary + ", customerType=" + type + ", locale=" + locale + "]";
        }
    }
}
