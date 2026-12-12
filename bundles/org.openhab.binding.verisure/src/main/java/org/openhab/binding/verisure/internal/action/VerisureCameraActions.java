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
package org.openhab.binding.verisure.internal.action;

import java.util.Map;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.openhab.binding.verisure.internal.handler.VerisureCameraThingHandler;
import org.openhab.binding.verisure.internal.session.VerisureSession.MutationResult;
import org.openhab.core.automation.annotation.ActionOutput;
import org.openhab.core.automation.annotation.ActionOutputs;
import org.openhab.core.automation.annotation.RuleAction;
import org.openhab.core.thing.binding.ThingActions;
import org.openhab.core.thing.binding.ThingActionsScope;
import org.openhab.core.thing.binding.ThingHandler;
import org.osgi.service.component.annotations.Component;
import org.osgi.service.component.annotations.ServiceScope;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Thing Actions for {@link VerisureCameraThingHandler} allowing rules and Main UI to request a new camera snapshot.
 *
 * @author Pauli Anttila - Initial contribution
 */
@Component(scope = ServiceScope.PROTOTYPE, service = VerisureCameraActions.class)
@ThingActionsScope(name = "verisure")
@NonNullByDefault
public class VerisureCameraActions implements ThingActions {

    private final Logger logger = LoggerFactory.getLogger(VerisureCameraActions.class);
    private @Nullable VerisureCameraThingHandler handler;

    @Override
    public void setThingHandler(@Nullable ThingHandler handler) {
        this.handler = handler instanceof VerisureCameraThingHandler cameraHandler ? cameraHandler : null;
    }

    @Override
    public @Nullable ThingHandler getThingHandler() {
        return handler;
    }

    @RuleAction(label = "Capture Image", description = "Request a new snapshot image from this Verisure camera.")
    public @ActionOutputs({ @ActionOutput(name = "success", label = "Success", type = "java.lang.Boolean"),
            @ActionOutput(name = "message", label = "Message", type = "java.lang.String") }) Map<String, Object> captureImage() {
        VerisureCameraThingHandler camera = handler;
        if (camera == null) {
            logger.warn("VerisureCameraThingHandler is not set; cannot capture image");
            return new MutationResult(false, "Camera handler is not available").toActionOutputMap();
        }
        logger.debug("Action 'captureImage' invoked on {}", camera.getThing().getUID());
        return camera.captureImage().toActionOutputMap();
    }

    public static Map<String, Object> captureImage(ThingActions actions) {
        return ((VerisureCameraActions) actions).captureImage();
    }
}
