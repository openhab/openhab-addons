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
package org.openhab.binding.homeassistant.internal.component;

import org.eclipse.jdt.annotation.NonNullByDefault;

/**
 * An MQTT date/time entity.
 *
 * @author Cody Cutrer - Initial contribution
 */
@NonNullByDefault
final class DateTimeComponent extends TemporalComponent {
    DateTimeComponent(ComponentFactory.ComponentContext componentContext) {
        super(componentContext, Kind.DATETIME);
    }
}
