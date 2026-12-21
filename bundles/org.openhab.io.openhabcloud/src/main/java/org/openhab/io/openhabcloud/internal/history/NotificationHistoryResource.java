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

import java.io.IOException;
import java.nio.file.Files;
import java.util.List;
import java.util.Locale;
import java.util.function.Predicate;
import java.util.regex.Pattern;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.json.JSONArray;
import org.json.JSONObject;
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
import jakarta.ws.rs.DefaultValue;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.PathParam;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.QueryParam;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;
import jakarta.ws.rs.core.Response.Status;

/**
 * REST access to the notification history: {@code /rest/notifications}.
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

    public static final String PATH = "notifications";

    private static final Pattern ID = Pattern.compile("[0-9]{13}-[0-9]{1,6}");
    private static final int MAX_LIMIT = 10000;

    private final NotificationHistoryService history;

    // switching the history off removes the endpoint, which tells the UI to hide it
    @Activate
    public NotificationHistoryResource(final @Reference(target = "(!(" + NotificationHistoryService.CFG_ENABLED
            + "=false))") NotificationHistoryService history) {
        this.history = history;
    }

    @GET
    @Produces(MediaType.APPLICATION_JSON)
    public Response list(@QueryParam("limit") @DefaultValue("100") int limit,
            @QueryParam("offset") @DefaultValue("0") int offset, @QueryParam("since") @Nullable Long since,
            @QueryParam("until") @Nullable Long until, @QueryParam("q") @Nullable String query,
            @QueryParam("tag") @Nullable String tag, @QueryParam("media") @DefaultValue("false") boolean mediaOnly,
            @QueryParam("notSent") @DefaultValue("false") boolean notSentOnly) {
        NotificationStore store = history.getStore();
        String needle = query == null || query.isBlank() ? null : query.trim().toLowerCase(Locale.ROOT);
        Predicate<NotificationRecord> filter = r -> (since == null || r.timestamp >= since)
                && (until == null || r.timestamp < until) && (tag == null || tag.isBlank() || tag.equals(r.tag))
                && (!mediaOnly || NotificationRecord.MEDIA_STORED.equals(r.mediaStatus)) && (!notSentOnly || !r.sent)
                && (needle == null || matches(r, needle));
        List<NotificationRecord> found = store.find(filter);
        int from = Math.max(0, Math.min(offset, found.size()));
        int to = Math.min(found.size(), from + Math.max(1, Math.min(limit, MAX_LIMIT)));
        JSONArray items = new JSONArray();
        for (NotificationRecord r : found.subList(from, to)) {
            items.put(r.toPublicJson());
        }
        JSONObject body = new JSONObject();
        body.put("total", found.size());
        body.put("offset", from);
        body.put("items", items);
        body.put("tags", new JSONObject(store.tagCounts()));
        body.put("stored", store.size());
        body.put("mediaBytes", store.mediaBytes());
        body.put("days", history.getMaxAge().toDays());
        body.put("mediaDays", history.getMediaMaxAge().toDays());
        return Response.ok(body.toString(), MediaType.APPLICATION_JSON).build();
    }

    @GET
    @Path("/{id}")
    @Produces(MediaType.APPLICATION_JSON)
    public Response get(@PathParam("id") String id) {
        NotificationRecord r = ID.matcher(id).matches() ? history.getStore().get(id) : null;
        if (r == null) {
            return Response.status(Status.NOT_FOUND).build();
        }
        return Response.ok(r.toPublicJson().toString(), MediaType.APPLICATION_JSON).build();
    }

    @GET
    @Path("/{id}/media")
    @Produces({ "image/*", "video/*", MediaType.APPLICATION_OCTET_STREAM })
    public Response media(@PathParam("id") String id) {
        NotificationRecord r = ID.matcher(id).matches() ? history.getStore().get(id) : null;
        String file = r == null ? null : r.mediaFile;
        if (r == null || file == null) {
            return Response.status(Status.NOT_FOUND).build();
        }
        java.nio.file.Path path = history.getStore().getMediaDir().resolve(file);
        if (!Files.isRegularFile(path)) {
            return Response.status(Status.NOT_FOUND).build();
        }
        String type = r.mediaType;
        boolean inline = type != null && NotificationHistoryService.INLINE_TYPES.contains(type);
        Response.ResponseBuilder response = Response.ok(path.toFile(),
                inline ? type : NotificationHistoryService.DOWNLOAD_TYPE);
        if (!inline) {
            response.header("Content-Disposition", "attachment; filename=\"" + file + "\"");
        }
        // a stored picture never changes, so the browser may keep it
        return response.header("X-Content-Type-Options", "nosniff").header("Content-Security-Policy", "sandbox")
                .header("Cache-Control", "private, max-age=2592000, immutable").build();
    }

    @DELETE
    @Path("/{id}")
    public Response delete(@PathParam("id") String id) {
        try {
            boolean removed = ID.matcher(id).matches() && history.getStore().remove(id);
            return Response.status(removed ? Status.NO_CONTENT : Status.NOT_FOUND).build();
        } catch (IOException e) {
            return Response.serverError().entity(e.getMessage()).build();
        }
    }

    @DELETE
    @Produces(MediaType.APPLICATION_JSON)
    public Response clear() {
        try {
            int removed = history.getStore().clear();
            return Response.ok(new JSONObject().put("removed", removed).toString(), MediaType.APPLICATION_JSON).build();
        } catch (IOException e) {
            return Response.serverError().entity(e.getMessage()).build();
        }
    }

    private static boolean matches(NotificationRecord r, String needle) {
        return contains(r.message, needle) || contains(r.title, needle) || contains(r.tag, needle)
                || contains(r.reason, needle);
    }

    private static boolean contains(@Nullable String value, String needle) {
        return value != null && value.toLowerCase(Locale.ROOT).contains(needle);
    }
}
