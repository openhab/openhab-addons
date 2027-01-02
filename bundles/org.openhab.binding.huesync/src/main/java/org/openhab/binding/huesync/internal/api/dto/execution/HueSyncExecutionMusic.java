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
package org.openhab.binding.huesync.internal.api.dto.execution;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;

/**
 * 
 * @author Patrik Gfeller - Initial Contribution
 * @author Rouven Weiler - Added music intensity and palette support
 * 
 */
@NonNullByDefault
public class HueSyncExecutionMusic {
    public static final List<String> KNOWN_INTENSITIES = Collections
            .unmodifiableList(Arrays.asList("subtle", "moderate", "high", "intense"));
    public static final List<String> KNOWN_PALETTES = Collections.unmodifiableList(
            Arrays.asList("happyEnergetic", "happyCalm", "melancholicCalm", "melancholicEnergetic", "neutral"));

    public @Nullable String intensity;
    public @Nullable String palette;
}
