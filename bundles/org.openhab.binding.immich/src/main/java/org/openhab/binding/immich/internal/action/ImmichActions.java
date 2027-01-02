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
package org.openhab.binding.immich.internal.action;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.openhab.binding.immich.internal.api.ImmichApiClient;
import org.openhab.binding.immich.internal.api.ImmichApiException;
import org.openhab.binding.immich.internal.api.ImmichUploadFile;
import org.openhab.binding.immich.internal.handler.ImmichServerHandler;
import org.openhab.core.automation.annotation.ActionInput;
import org.openhab.core.automation.annotation.RuleAction;
import org.openhab.core.thing.ThingStatus;
import org.openhab.core.thing.binding.ThingActions;
import org.openhab.core.thing.binding.ThingActionsScope;
import org.openhab.core.thing.binding.ThingHandler;
import org.osgi.service.component.annotations.Component;
import org.osgi.service.component.annotations.ServiceScope;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Thing actions for an Immich server.
 *
 * @author Zachary Christiansen - Initial contribution
 */
@Component(scope = ServiceScope.PROTOTYPE, service = ImmichActions.class)
@ThingActionsScope(name = "immich")
@NonNullByDefault
public class ImmichActions implements ThingActions {
    private final Logger logger = LoggerFactory.getLogger(ImmichActions.class);

    private @Nullable ImmichServerHandler handler;

    @Override
    public @Nullable ThingHandler getThingHandler() {
        return handler;
    }

    @Override
    public void setThingHandler(@Nullable ThingHandler handler) {
        if (handler instanceof ImmichServerHandler serverHandler) {
            this.handler = serverHandler;
        }
    }

    @RuleAction(label = "upload a file", description = "Upload a local file to Immich. Optionally add it to an album.")
    public String uploadFile(
            @ActionInput(name = "path", required = true, description = "Absolute path on the openHAB host") String path,
            @ActionInput(name = "albumId", description = "Optional Immich album UUID") @Nullable String albumId) {
        logger.debug("ImmichActions: Action 'uploadFile' called");
        ImmichServerHandler localHandler = handler;
        if (localHandler == null) {
            throw new IllegalStateException("Immich server handler is not available");
        }
        if (localHandler.getThing().getStatus() != ThingStatus.ONLINE) {
            throw new IllegalStateException("Immich server is not ONLINE");
        }
        ImmichApiClient client = localHandler.getApiClient();
        if (client == null) {
            throw new IllegalStateException("Immich API client is not available");
        }

        ImmichUploadFile file = ImmichUploadFile.from(path);
        try {
            String assetId = client.uploadAsset(file);
            if (albumId != null && !albumId.isBlank()) {
                client.addAssetToAlbum(albumId.trim(), assetId);
            }
            return assetId;
        } catch (ImmichApiException e) {
            String message = e.getMessage();
            throw new IllegalStateException(message != null ? message : "Immich upload failed", e);
        }
    }

    public String uploadFile(String path) {
        return uploadFile(path, null);
    }

    public static String uploadFile(ThingActions actions, String path, @Nullable String albumId) {
        return ((ImmichActions) actions).uploadFile(path, albumId);
    }

    public static String uploadFile(ThingActions actions, String path) {
        return ((ImmichActions) actions).uploadFile(path);
    }
}
