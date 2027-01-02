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
package org.openhab.binding.modbus.generic.internal;

import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.openhab.binding.modbus.generic.internal.BlockPlanner.Spec;

/**
 * A complete set of resolved channels and active polls. It is replaced as a whole on every re-plan and takes over
 * the polls of the blocks that did not change.
 *
 * @author Robert Danzmayr - Initial contribution
 */
@NonNullByDefault
final class Plan {
    final Map<String, ChannelInfo> channels;
    final boolean linked;
    /** The ordered specs determine the request and its consumers. Automatic block names may change on a replan. */
    final Map<List<Spec>, BlockState> blocks = new ConcurrentHashMap<>();
    final List<String> configErrors;

    /**
     * @param linked whether at least one of the channels is linked
     */
    Plan(Map<String, ChannelInfo> channels, boolean linked, List<String> configErrors) {
        this.channels = channels;
        this.linked = linked;
        this.configErrors = configErrors;
    }
}
