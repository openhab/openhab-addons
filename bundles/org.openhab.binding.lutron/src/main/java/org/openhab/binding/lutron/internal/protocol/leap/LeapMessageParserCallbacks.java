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
package org.openhab.binding.lutron.internal.protocol.leap;

import java.util.List;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.openhab.binding.lutron.internal.protocol.leap.dto.Area;
import org.openhab.binding.lutron.internal.protocol.leap.dto.AwayStatus;
import org.openhab.binding.lutron.internal.protocol.leap.dto.ButtonGroup;
import org.openhab.binding.lutron.internal.protocol.leap.dto.ButtonStatus;
import org.openhab.binding.lutron.internal.protocol.leap.dto.Device;
import org.openhab.binding.lutron.internal.protocol.leap.dto.DeviceStatus;
import org.openhab.binding.lutron.internal.protocol.leap.dto.OccupancyGroup;
import org.openhab.binding.lutron.internal.protocol.leap.dto.Project;
import org.openhab.binding.lutron.internal.protocol.leap.dto.ZoneExpanded;
import org.openhab.binding.lutron.internal.protocol.leap.dto.ZoneStatus;

/**
 * Interface defining callback routines used by LeapMessageParser
 *
 * @author Bob Adair - Initial contribution
 */
@NonNullByDefault
public interface LeapMessageParserCallbacks {

    void handleProjectDefinition(Project project);

    /**
     * Called when a project definition response arrives but the project cannot be read.
     */
    void handleUnreadableProjectDefinition();

    void handleDeviceDefinition(Device device);

    void validMessageReceived(String communiqueType);

    /**
     * Sends a request on behalf of the parser, for example to read the next page of a paged response.
     */
    void sendRequest(String request);

    void handleEmptyButtonGroupDefinition();

    void handleZoneUpdate(ZoneStatus zoneStatus);

    void handleMultipleZoneExpandedUpdate(List<ZoneExpanded> expandedZones);

    void handleGroupUpdate(int groupNumber, String occupancyStatus);

    void handleMultipleButtonGroupDefinition(List<ButtonGroup> buttonGroupList);

    /**
     * Called when a button group list response arrives but its list cannot be read.
     */
    void handleUnreadableButtonGroupDefinition();

    void handleMultipleDeviceDefinition(List<Device> deviceList);

    /**
     * Receives the answer to the read of the bridge's own device. Unlike the list given to
     * {@link #handleMultipleDeviceDefinition(List)}, it is not the full device list.
     */
    void handleThisDeviceDefinition(List<Device> deviceList);

    /**
     * Called when a device list response arrives but its list cannot be read.
     */
    void handleUnreadableDeviceDefinition();

    void handleMultipleAreaDefinition(List<Area> areaList);

    /**
     * Called when an area list response arrives but its list cannot be read.
     */
    void handleUnreadableAreaDefinition();

    void handleMultipleOccupancyGroupDefinition(List<OccupancyGroup> oGroupList);

    void handleButtonStatus(ButtonStatus buttonStatus);

    void handleAwayStatus(AwayStatus awayStatus);

    void handleDeviceStatus(DeviceStatus deviceStatus);

    /**
     * Handles the complete status list of every device, as the bridge answers a tagged read of /device/status. A push
     * for the subscription lists only the devices that changed, and goes to {@link #handleDeviceStatus} instead.
     */
    void handleDeviceStatuses(List<DeviceStatus> deviceStatuses);
}
