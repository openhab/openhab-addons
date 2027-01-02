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
package org.openhab.binding.boschshc.internal.services.cameraambientlight.dto;

import org.openhab.binding.boschshc.internal.services.dto.BoschSHCServiceState;
import org.openhab.binding.boschshc.internal.services.dto.OnOffState;

/**
 * Represents the state of the camera ambient light service.
 * <p>
 * Example JSON message:
 * 
 * <pre>
 * {"@type":"cameraAmbientLightState","value":"ON"}
 * </pre>
 * 
 * @author David Pace - Initial contribution
 */
public class CameraAmbientLightServiceState extends BoschSHCServiceState {

    public CameraAmbientLightServiceState() {
        super("cameraAmbientLightState");
    }

    public OnOffState value;
}
