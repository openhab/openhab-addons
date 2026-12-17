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
package org.openhab.binding.icloud.internal.auth;

import java.util.List;
import java.util.Optional;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;

/**
 * The 2-FA options Apple offers for the current sign-in.
 *
 * @param authInitialRoute route Apple offers first, {@code auth/bridge/step} for the iPhone push
 * @param proverWorkerScriptTag script tag of the bridge prover, only checked for presence
 * @param bridgeScriptTag script tag of the bridge, only checked for presence
 * @param apnsEnvironment APNs environment of the bridge
 * @param apnsTopic APNs topic of the bridge
 * @param hasTrustedDevices {@code true} if a trusted Apple device can show a code
 * @param phones trusted phone numbers, the first entry is Apple's preferred number
 * @param enableNonFTEU {@code phoneNumberVerification.enableNonFTEU}
 * @param codeLength length of the code
 * @param tooManyCodesSent lock flag of the options
 * @param tooManyCodesValidated lock flag of the options
 * @param securityCodeLocked lock flag of the options, code entry is disabled by Apple
 * @param authFactors factors Apple lists
 *
 * @author Simon Spielmann - Initial contribution
 */
@NonNullByDefault
public record MfaOptions(@Nullable String authInitialRoute, @Nullable String proverWorkerScriptTag,
        @Nullable String bridgeScriptTag, @Nullable String apnsEnvironment, @Nullable String apnsTopic,
        boolean hasTrustedDevices, List<Phone> phones, boolean enableNonFTEU, int codeLength, boolean tooManyCodesSent,
        boolean tooManyCodesValidated, boolean securityCodeLocked, List<String> authFactors) {

    /** Route value of the iPhone push. */
    static final String BRIDGE_ROUTE = "auth/bridge/step";

    /**
     * A trusted phone number.
     *
     * @param id ID Apple uses to address the number
     * @param obfuscatedNumber the masked number, never the unmasked one
     * @param pushMode {@code sms} or {@code voice}
     * @param nonFTEU value of the entry, if Apple sent one
     */
    public record Phone(int id, @Nullable String obfuscatedNumber, @Nullable String pushMode,
            @Nullable Boolean nonFTEU) {
    }

    /**
     * @return {@code true} if Apple offers the iPhone push
     */
    public boolean bridgeEligible() {
        return BRIDGE_ROUTE.equals(authInitialRoute) && present(proverWorkerScriptTag) && present(bridgeScriptTag)
                && present(apnsEnvironment) && present(apnsTopic);
    }

    /**
     * @return the first phone with push mode {@code sms}
     */
    public Optional<Phone> smsPhone() {
        return phones.stream().filter(p -> "sms".equals(p.pushMode())).findFirst();
    }

    /**
     * @return {@code true} if exactly one phone and no trusted device exist, so Apple has already sent the SMS
     */
    public boolean singlePhoneWithoutDevice() {
        return phones.size() == 1 && !hasTrustedDevices;
    }

    /**
     * @return {@code true} if Apple expects a consent before the SMS instead of sending it by itself
     */
    public boolean smsConsentCase() {
        return singlePhoneWithoutDevice() && enableNonFTEU && Boolean.FALSE.equals(phones.get(0).nonFTEU());
    }

    /**
     * @return {@code true} if Apple disabled code entry for this sign-in
     */
    public boolean lockedFlag() {
        return securityCodeLocked;
    }

    private static boolean present(@Nullable String value) {
        return value != null && !value.isBlank();
    }
}
