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
package org.openhab.binding.verisure.internal.session;

import java.math.BigDecimal;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;

/**
 * Holds metadata for a single Verisure installation (site).
 *
 * @author Jan Gustafsson - Initial contribution
 * @author Pauli Anttila - Extracted installation metadata model
 */
@NonNullByDefault
public class VerisureInstallation {

    private final BigDecimal installationId;
    private @Nullable String installationName;
    private @Nullable String pinCode;
    private @Nullable String customerType;
    private @Nullable String subsidiary;
    private @Nullable String locale;
    private @Nullable Integer pinCodeLength;
    private @Nullable String address;

    public VerisureInstallation(BigDecimal installationId) {
        this.installationId = installationId;
    }

    public BigDecimal getInstallationId() {
        return installationId;
    }

    public @Nullable String getInstallationName() {
        return installationName;
    }

    public void setInstallationName(@Nullable String installationName) {
        this.installationName = installationName;
    }

    public @Nullable String getPinCode() {
        return pinCode;
    }

    public void setPinCode(@Nullable String pinCode) {
        this.pinCode = pinCode;
    }

    public @Nullable String getCustomerType() {
        return customerType;
    }

    public void setCustomerType(@Nullable String customerType) {
        this.customerType = customerType;
    }

    public @Nullable String getSubsidiary() {
        return subsidiary;
    }

    public void setSubsidiary(@Nullable String subsidiary) {
        this.subsidiary = subsidiary;
    }

    public @Nullable String getLocale() {
        return locale;
    }

    public void setLocale(@Nullable String locale) {
        this.locale = locale;
    }

    public @Nullable Integer getPinCodeLength() {
        return pinCodeLength;
    }

    public void setPinCodeLength(@Nullable Integer pinCodeLength) {
        this.pinCodeLength = pinCodeLength;
    }

    public @Nullable String getAddress() {
        return address;
    }

    public void setAddress(@Nullable String address) {
        this.address = address;
    }

    @Override
    public String toString() {
        return "VerisureInstallation [installationId=" + installationId + ", installationName=" + installationName
                + ", customerType=" + customerType + ", subsidiary=" + subsidiary + "]";
    }
}
