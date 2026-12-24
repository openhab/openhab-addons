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
package org.openhab.binding.mercedesme.internal.actions;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.json.JSONArray;
import org.json.JSONObject;
import org.openhab.binding.mercedesme.internal.handler.VehicleHandler;
import org.openhab.core.automation.annotation.ActionInput;
import org.openhab.core.automation.annotation.ActionOutput;
import org.openhab.core.automation.annotation.RuleAction;
import org.openhab.core.thing.binding.ThingActions;
import org.openhab.core.thing.binding.ThingActionsScope;
import org.openhab.core.thing.binding.ThingHandler;

/**
 * {@link VehicleActions} which can be sent to a vehicle
 *
 * @author Bernd Weymann - Initial contribution
 * @author Bernd Weymann - Added forceUpdate action
 * @author Simon Spielmann - Added setSeats action
 * @author Simon Spielmann - Added setTemperatures action
 */
@ThingActionsScope(name = "mercedesme")
@NonNullByDefault
public class VehicleActions implements ThingActions {
    private @Nullable VehicleHandler thingHandler;
    private String[] argumentKey = new String[] { "city", "street", "postcode" };

    @RuleAction(label = "@text/actionPoiLabel", description = "@text/actionPoiDescription")
    /**
     * Send Point of Interest (POI) to your vehicle.
     * This POI is shown in your vehicle messages and can be instantly used to start a navigation route to this point.
     * A "catchy" title plus latitude / longitude are mandatory.
     * Parameters args is optional. If you use it respect the following order
     * 1) City
     * 2) Street
     * 3) Postal Code
     * If you miss any of them provide an empty String
     *
     * @param title - the title will be shown in your vehicle message inbox
     * @param latitude - latitude of POI location
     * @param longitude - longitude of POI location
     * @param args - optional but respect order city, street, postal code
     */
    public void sendPoi(
            @ActionInput(name = "title", label = "@text/poiTitle", description = "@text/poiTitleDescription") String title,
            @ActionInput(name = "latitude", label = "@text/latitudeLabel", description = "@text/latitudeDescription") double latitude,
            @ActionInput(name = "longitude", label = "@text/longitudeLabel", description = "@text/longitudeDescription") double longitude,
            String... args) {
        VehicleHandler localVehicleHandler = thingHandler;
        if (localVehicleHandler == null) {
            return;
        }
        JSONObject poi = new JSONObject();
        poi.put("routeTitle", title);
        poi.put("routeType", "singlePOI");
        JSONArray waypoints = new JSONArray();
        JSONObject waypoint = new JSONObject();
        waypoint.put("title", title);
        waypoint.put("latitude", latitude);
        waypoint.put("longitude", longitude);
        for (int i = 0; i < args.length; i++) {
            waypoint.put(argumentKey[i], args[i]);
        }
        waypoints.put(waypoint);
        poi.put("waypoints", waypoints);
        localVehicleHandler.sendPoi(poi);
    }

    public static void sendPoi(ThingActions actions, String title, double lat, double lon, String... args) {
        ((VehicleActions) actions).sendPoi(title, lat, lon, args);
    }

    /**
     * Requests vehicle data immediately, outside the configured refresh interval.
     * The refresh interval restarts afterwards, so the next regular update happens again after the configured
     * interval.
     */
    @RuleAction(label = "@text/actionForceUpdateLabel", description = "@text/actionForceUpdateDescription")
    public void forceUpdate() {
        VehicleHandler localVehicleHandler = thingHandler;
        if (localVehicleHandler == null) {
            return;
        }
        localVehicleHandler.forceUpdate();
    }

    public static void forceUpdate(ThingActions actions) {
        ((VehicleActions) actions).forceUpdate();
    }

    /**
     * Sets the seats that take part in preconditioning. A seat given as null is left out of the request; what the
     * vehicle does with it is up to the vehicle.
     *
     * @return true if the binding accepted the request for sending, {@code cmd-result} reports the outcome
     */
    @RuleAction(label = "@text/actionSetSeatsLabel", description = "@text/actionSetSeatsDescription")
    @ActionOutput(type = "boolean")
    public boolean setSeats(
            @ActionInput(name = "frontLeft", label = "@text/seatFrontLeftLabel", description = "@text/seatFrontLeftDescription") @Nullable Boolean frontLeft,
            @ActionInput(name = "frontRight", label = "@text/seatFrontRightLabel", description = "@text/seatFrontRightDescription") @Nullable Boolean frontRight,
            @ActionInput(name = "rearLeft", label = "@text/seatRearLeftLabel", description = "@text/seatRearLeftDescription") @Nullable Boolean rearLeft,
            @ActionInput(name = "rearRight", label = "@text/seatRearRightLabel", description = "@text/seatRearRightDescription") @Nullable Boolean rearRight) {
        VehicleHandler localVehicleHandler = thingHandler;
        if (localVehicleHandler == null) {
            return false;
        }
        return localVehicleHandler.setSeats(frontLeft, frontRight, rearLeft, rearRight);
    }

    public static boolean setSeats(ThingActions actions, @Nullable Boolean frontLeft, @Nullable Boolean frontRight,
            @Nullable Boolean rearLeft, @Nullable Boolean rearRight) {
        return ((VehicleActions) actions).setSeats(frontLeft, frontRight, rearLeft, rearRight);
    }

    /**
     * Sets the temperature of the given zones in one request. A number without unit is read as degrees Celsius. A zone
     * given as null or not reported by the vehicle stays unchanged.
     *
     * @return true if the binding accepted the request for sending, {@code cmd-result} reports the outcome
     */
    @RuleAction(label = "@text/actionSetTemperaturesLabel", description = "@text/actionSetTemperaturesDescription")
    @ActionOutput(type = "boolean")
    public boolean setTemperatures(
            @ActionInput(name = "frontLeft", label = "@text/zoneFrontLeftLabel", description = "@text/zoneFrontLeftDescription") @Nullable Number frontLeft,
            @ActionInput(name = "frontRight", label = "@text/zoneFrontRightLabel", description = "@text/zoneFrontRightDescription") @Nullable Number frontRight,
            @ActionInput(name = "rearLeft", label = "@text/zoneRearLeftLabel", description = "@text/zoneRearLeftDescription") @Nullable Number rearLeft,
            @ActionInput(name = "rearRight", label = "@text/zoneRearRightLabel", description = "@text/zoneRearRightDescription") @Nullable Number rearRight) {
        VehicleHandler localVehicleHandler = thingHandler;
        if (localVehicleHandler == null) {
            return false;
        }
        return localVehicleHandler.setTemperatures(frontLeft, frontRight, rearLeft, rearRight);
    }

    public static boolean setTemperatures(ThingActions actions, @Nullable Number frontLeft, @Nullable Number frontRight,
            @Nullable Number rearLeft, @Nullable Number rearRight) {
        return ((VehicleActions) actions).setTemperatures(frontLeft, frontRight, rearLeft, rearRight);
    }

    @Override
    public void setThingHandler(ThingHandler handler) {
        if (handler instanceof VehicleHandler vehicleHandler) {
            thingHandler = vehicleHandler;
        }
    }

    @Override
    public @Nullable ThingHandler getThingHandler() {
        return thingHandler;
    }
}
