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
package org.openhab.binding.boschshc.internal.services.camerafrontlight.dto;

import org.openhab.binding.boschshc.internal.services.dto.BoschSHCServiceState;
import org.openhab.binding.boschshc.internal.services.dto.OnOffState;

/**
 * Represents the state of the camera front light as reported by the Smart Home Controller.
 * <p>
 * Example JSON message:
 * 
 * <pre>
 * {"@type":"cameraFrontLightState","value":"ON"}
 * </pre>
 * 
 * @author David Pace - Initial contribution
 *
 */
public class CameraFrontLightServiceState extends BoschSHCServiceState {

    public CameraFrontLightServiceState() {
        super("cameraFrontLightState");
    }

    public OnOffState value;
}
