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
package org.openhab.binding.bigassfan.internal.v3;

import org.eclipse.jdt.annotation.NonNullByDefault;

/**
 * Configuration of a {@code fan-v3} thing.
 *
 * @author Uli Joergens - Initial contribution
 */
@NonNullByDefault
public class BigAssFanV3Config {
    public String host = "";
    public int refreshInterval = 60;
}
