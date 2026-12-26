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
package org.openhab.binding.amazonechocontrol.internal.dto;

import java.util.List;

import org.eclipse.jdt.annotation.NonNull;

/**
 * The {@link EnabledFeedsTO} encapsulate the data for handling enabled feeds
 *
 * @author Jan N. Klug - Initial contribution
 */
public class EnabledFeedsTO {
    public List<@NonNull EnabledFeedTO> enabledFeeds = List.of();

    @Override
    public @NonNull String toString() {
        return "EnabledFeedsTO{enabledFeeds=" + enabledFeeds + "}";
    }
}
