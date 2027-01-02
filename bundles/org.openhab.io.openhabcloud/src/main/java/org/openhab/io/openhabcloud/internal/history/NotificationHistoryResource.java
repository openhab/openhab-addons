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
package org.openhab.io.openhabcloud.internal.history;

import java.nio.file.Files;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.openhab.core.auth.Role;
import org.openhab.core.io.rest.RESTConstants;
import org.openhab.core.io.rest.RESTResource;
import org.osgi.service.component.annotations.Activate;
import org.osgi.service.component.annotations.Component;
import org.osgi.service.component.annotations.Reference;
import org.osgi.service.jakartars.whiteboard.JakartarsWhiteboardConstants;
import org.osgi.service.jakartars.whiteboard.propertytypes.JSONRequired;
import org.osgi.service.jakartars.whiteboard.propertytypes.JakartarsApplicationSelect;
import org.osgi.service.jakartars.whiteboard.propertytypes.JakartarsName;
import org.osgi.service.jakartars.whiteboard.propertytypes.JakartarsResource;

import jakarta.annotation.security.RolesAllowed;
import jakarta.ws.rs.DELETE;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.PathParam;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;
import jakarta.ws.rs.core.Response.Status;

/**
 * REST access to the notification history: {@code /rest/openhabcloud/notifications}.
 *
 * @author Stamate Viorel - Initial contribution
 */
@Component
@JakartarsResource
@JakartarsName(NotificationHistoryResource.PATH)
@JakartarsApplicationSelect("(" + JakartarsWhiteboardConstants.JAKARTA_RS_NAME + "=" + RESTConstants.JAX_RS_NAME + ")")
@JSONRequired
@Path(NotificationHistoryResource.PATH)
// messages to single users and camera pictures: administrators only
@RolesAllowed({ Role.ADMIN })
@NonNullByDefault
public class NotificationHistoryResource implements RESTResource {

    public static final String PATH = "openhabcloud";

    private final NotificationHistoryService history;

    // switching the history off removes the endpoint, which tells the UI to hide it
    @Activate
    public NotificationHistoryResource(final @Reference(target = "(!(" + NotificationHistoryService.CFG_ENABLED
            + "=false))") NotificationHistoryService history) {
        this.history = history;
    }

    @GET
    @Path("/notifications")
    @Produces(MediaType.APPLICATION_JSON)
    public Response getAll() {
        return Response.ok(history.getAll()).build();
    }

    @GET
    @Path("/notifications/{id}/media")
    @Produces({ "image/*", MediaType.APPLICATION_OCTET_STREAM })
    public Response getMedia(@PathParam("id") String id) {
        NotificationRecord r = history.get(id);
        java.nio.file.Path file = r == null ? null : history.getMedia(r);
        if (r == null || file == null || !Files.isRegularFile(file)) {
            return Response.status(Status.NOT_FOUND).build();
        }
        Response.ResponseBuilder response = Response.ok(file.toFile(), r.mediaType);
        if (NotificationHistoryService.DOWNLOAD_TYPE.equals(r.mediaType)) {
            response.header("Content-Disposition", "attachment; filename=\"" + file.getFileName() + "\"");
        }
        // a deleted or expired picture must not stay in a browser cache
        return response.header("X-Content-Type-Options", "nosniff").header("Content-Security-Policy", "sandbox")
                .header("Cache-Control", "no-store").build();
    }

    @DELETE
    @Path("/notifications/{id}")
    public Response delete(@PathParam("id") String id) {
        return Response.status(history.remove(id) ? Status.NO_CONTENT : Status.NOT_FOUND).build();
    }
}
