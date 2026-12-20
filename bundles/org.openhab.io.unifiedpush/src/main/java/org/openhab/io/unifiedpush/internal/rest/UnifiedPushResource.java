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
package org.openhab.io.unifiedpush.internal.rest;

import java.security.Principal;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.openhab.core.auth.Role;
import org.openhab.core.io.rest.JSONResponse;
import org.openhab.core.io.rest.RESTConstants;
import org.openhab.io.unifiedpush.internal.UnifiedPushService;
import org.openhab.io.unifiedpush.internal.registry.Device;
import org.openhab.io.unifiedpush.internal.registry.DeviceRegistry;
import org.openhab.io.unifiedpush.internal.registry.RegistrationException;
import org.osgi.service.component.annotations.Activate;
import org.osgi.service.component.annotations.Component;
import org.osgi.service.component.annotations.Reference;
import org.osgi.service.jakartars.whiteboard.JakartarsWhiteboardConstants;
import org.osgi.service.jakartars.whiteboard.propertytypes.JSONRequired;
import org.osgi.service.jakartars.whiteboard.propertytypes.JakartarsApplicationSelect;
import org.osgi.service.jakartars.whiteboard.propertytypes.JakartarsResource;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.ArraySchema;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.annotation.security.PermitAll;
import jakarta.annotation.security.RolesAllowed;
import jakarta.ws.rs.Consumes;
import jakarta.ws.rs.DELETE;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.POST;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.PathParam;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.QueryParam;
import jakarta.ws.rs.core.Context;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;
import jakarta.ws.rs.core.Response.Status;
import jakarta.ws.rs.core.SecurityContext;

/**
 * REST API of the UnifiedPush add-on under {@code /rest/unifiedpush}, used by clients to register their devices.
 * <p>
 * Authentication and roles are handled by openHAB core. Because core grants the user role to anonymous requests
 * when the implicit user role is enabled, every endpoint except {@code GET /vapid} additionally requires an
 * authenticated user principal: devices always belong to a real user.
 *
 * @author Dominik Heidinger - Initial contribution
 */
@Component(service = UnifiedPushResource.class)
@JakartarsResource
@JakartarsApplicationSelect("(" + JakartarsWhiteboardConstants.JAKARTA_RS_NAME + "=" + RESTConstants.JAX_RS_NAME + ")")
@Path(UnifiedPushResource.PATH)
@JSONRequired
@RolesAllowed({ Role.USER, Role.ADMIN })
@Tag(name = UnifiedPushResource.PATH)
@NonNullByDefault
public class UnifiedPushResource {

    static final String PATH = "unifiedpush";

    private final Logger logger = LoggerFactory.getLogger(UnifiedPushResource.class);

    private final UnifiedPushService service;

    @Activate
    public UnifiedPushResource(final @Reference UnifiedPushService service) {
        this.service = service;
    }

    @GET
    @Path("/vapid")
    @PermitAll
    @Produces(MediaType.APPLICATION_JSON)
    @Operation(operationId = "getUnifiedPushVapidKey", summary = "Gets the VAPID public key to subscribe with.", responses = {
            @ApiResponse(responseCode = "200", description = "OK", content = @Content(schema = @Schema(implementation = VapidKeyDTO.class))) })
    public Response getVapidKey() {
        return Response.ok(new VapidKeyDTO(service.getVapidPublicKey())).build();
    }

    @POST
    @Path("/devices")
    @Consumes(MediaType.APPLICATION_JSON)
    @Produces(MediaType.APPLICATION_JSON)
    @Operation(operationId = "registerUnifiedPushDevice", summary = "Registers a device of the current user or updates its registration.", responses = {
            @ApiResponse(responseCode = "200", description = "OK", content = @Content(schema = @Schema(implementation = DeviceDTO.class))),
            @ApiResponse(responseCode = "400", description = "Invalid registration"),
            @ApiResponse(responseCode = "401", description = "No authenticated user"),
            @ApiResponse(responseCode = "409", description = "Maximum number of devices reached") })
    public Response registerDevice(@Context SecurityContext securityContext, @Nullable RegistrationDTO registration) {
        String user = userName(securityContext);
        if (user == null) {
            return unauthorized();
        }
        if (registration == null) {
            return JSONResponse.createErrorResponse(Status.BAD_REQUEST, "registration is missing");
        }
        try {
            Device device = service.registerDevice(user, registration.toRegistration());
            return Response.ok(new DeviceDTO(device)).build();
        } catch (RegistrationException e) {
            logger.debug("Refused registration {} of user '{}': {}", registration, user, e.getMessage());
            Status status = switch (e.getReason()) {
                case INVALID -> Status.BAD_REQUEST;
                case LIMIT_EXCEEDED -> Status.CONFLICT;
            };
            return JSONResponse.createErrorResponse(status, String.valueOf(e.getMessage()));
        }
    }

    @GET
    @Path("/devices")
    @Produces(MediaType.APPLICATION_JSON)
    @Operation(operationId = "getUnifiedPushDevices", summary = "Gets the devices of the current user, or of all users for administrators.", responses = {
            @ApiResponse(responseCode = "200", description = "OK", content = @Content(array = @ArraySchema(schema = @Schema(implementation = DeviceDTO.class)))),
            @ApiResponse(responseCode = "401", description = "No authenticated user") })
    public Response getDevices(@Context SecurityContext securityContext) {
        String user = userName(securityContext);
        if (user == null) {
            return unauthorized();
        }
        DeviceRegistry registry = service.getDeviceRegistry();
        List<Device> devices = securityContext.isUserInRole(Role.ADMIN) ? registry.getAllDevices()
                : registry.getDevices(user);
        return Response.ok(devices.stream().map(DeviceDTO::new).toList()).build();
    }

    @DELETE
    @Path("/devices/{deviceId}")
    @Operation(operationId = "deleteUnifiedPushDevice", summary = "Removes a device of the current user; administrators can remove devices of other users.", responses = {
            @ApiResponse(responseCode = "204", description = "Removed"),
            @ApiResponse(responseCode = "401", description = "No authenticated user"),
            @ApiResponse(responseCode = "403", description = "Device of another user"),
            @ApiResponse(responseCode = "404", description = "Unknown device") })
    public Response deleteDevice(@Context SecurityContext securityContext, @PathParam("deviceId") String deviceId,
            @QueryParam("user") @Parameter(description = "owner of the device, administrators only") @Nullable String owner) {
        String user = userName(securityContext);
        if (user == null) {
            return unauthorized();
        }
        String target = owner == null || owner.isEmpty() ? user : owner;
        if (!target.equals(user) && !securityContext.isUserInRole(Role.ADMIN)) {
            return JSONResponse.createErrorResponse(Status.FORBIDDEN,
                    "only administrators can remove devices of other users");
        }
        if (!service.getDeviceRegistry().remove(target, deviceId)) {
            return JSONResponse.createErrorResponse(Status.NOT_FOUND, "unknown device");
        }
        return Response.noContent().build();
    }

    @POST
    @Path("/devices/{deviceId}/test")
    @Produces(MediaType.APPLICATION_JSON)
    @Operation(operationId = "testUnifiedPushDevice", summary = "Sends a test notification to a device of the current user.", responses = {
            @ApiResponse(responseCode = "200", description = "Result of the push, see outcome", content = @Content(schema = @Schema(implementation = TestResultDTO.class))),
            @ApiResponse(responseCode = "401", description = "No authenticated user"),
            @ApiResponse(responseCode = "404", description = "Unknown device") })
    public CompletionStage<Response> testDevice(@Context SecurityContext securityContext,
            @PathParam("deviceId") String deviceId) {
        String user = userName(securityContext);
        if (user == null) {
            return CompletableFuture.completedFuture(unauthorized());
        }
        Device device = service.getDeviceRegistry().getDevice(user, deviceId);
        if (device == null) {
            return CompletableFuture
                    .completedFuture(JSONResponse.createErrorResponse(Status.NOT_FOUND, "unknown device"));
        }
        return service.sendTestNotification(device).thenApply(result -> Response.ok(new TestResultDTO(result)).build());
    }

    private static @Nullable String userName(SecurityContext securityContext) {
        Principal principal = securityContext.getUserPrincipal();
        String name = principal != null ? principal.getName() : null;
        return name == null || name.isBlank() ? null : name;
    }

    private static Response unauthorized() {
        return JSONResponse.createErrorResponse(Status.UNAUTHORIZED, "an authenticated user is required");
    }
}
