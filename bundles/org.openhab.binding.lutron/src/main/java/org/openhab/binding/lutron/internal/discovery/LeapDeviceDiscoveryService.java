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
package org.openhab.binding.lutron.internal.discovery;

import static org.openhab.binding.lutron.internal.LutronBindingConstants.*;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeSet;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.openhab.binding.lutron.internal.LutronHandlerFactory;
import org.openhab.binding.lutron.internal.handler.LeapBridgeHandler;
import org.openhab.binding.lutron.internal.protocol.leap.dto.Area;
import org.openhab.binding.lutron.internal.protocol.leap.dto.Device;
import org.openhab.binding.lutron.internal.protocol.leap.dto.OccupancyGroup;
import org.openhab.binding.lutron.internal.protocol.leap.dto.Zone;
import org.openhab.core.config.discovery.AbstractThingHandlerDiscoveryService;
import org.openhab.core.config.discovery.DiscoveryResult;
import org.openhab.core.config.discovery.DiscoveryResultBuilder;
import org.openhab.core.thing.ThingTypeUID;
import org.openhab.core.thing.ThingUID;
import org.osgi.service.component.annotations.Component;
import org.osgi.service.component.annotations.ServiceScope;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The {@link LeapDeviceDiscoveryService} discovers devices paired with Lutron bridges using the LEAP protocol.
 *
 * @author Bob Adair - Initial contribution
 */
@Component(scope = ServiceScope.PROTOTYPE, service = LeapDeviceDiscoveryService.class)
@NonNullByDefault
public class LeapDeviceDiscoveryService extends AbstractThingHandlerDiscoveryService<LeapBridgeHandler> {

    private static final int DISCOVERY_SERVICE_TIMEOUT = 0; // seconds

    private static final Set<String> OCCUPANCY_SENSOR_TYPES = Set.of("RPSOccupancySensor",
            "RPSCeilingMountedOccupancySensor", "RPSWallMountedOccupancySensor");

    /**
     * Device types that are discovered as a Thing controlling the device's zone. On processors, only devices of these
     * types claim their zone. The zones of other devices, such as Ketra lamps that share one zone, are discovered by
     * their zone instead.
     */
    public static final Set<String> LOAD_DEVICE_TYPES = Set.of("MaestroDimmer", "SunnataDimmer", "WallDimmer",
            "WallDimmerWithPreset", "PlugInDimmer", "InLineDimmer", "TempInWallPaddleDimmer", "DivaSmartDimmer",
            "PowPak0-10V", "WallSwitch", "PlugInSwitch", "OutdoorPlugInSwitch", "InLineSwitch", "PowPakSwitch",
            "SunnataSwitch", "TempInWallPaddleSwitch", "DivaSmartSwitch", "CasetaFanSpeedController",
            "MaestroFanSpeedController", "SerenaRollerShade", "SerenaEssentialsRollerShade", "SerenaHoneycombShade",
            "TriathlonRollerShade", "TriathlonEssentialsRollerShade", "TriathlonHoneycombShade", "QsWirelessShade",
            "PalladiomWireFreeShade", "RightDrawDrape", "QsWirelessHorizontalSheerBlind", "QsWirelessWoodBlind",
            "SerenaTiltOnlyWoodBlind", "TriathlonTiltOnlyWoodBlind");

    private final Logger logger = LoggerFactory.getLogger(LeapDeviceDiscoveryService.class);

    /** Area number to name map **/
    private @Nullable Map<Integer, String> areaMap;
    private @Nullable List<OccupancyGroup> oGroupList;

    public LeapDeviceDiscoveryService() {
        super(LeapBridgeHandler.class, LutronHandlerFactory.DISCOVERABLE_DEVICE_TYPES_UIDS, DISCOVERY_SERVICE_TIMEOUT);
    }

    @Override
    public void initialize() {
        thingHandler.setDiscoveryService(this);
        super.initialize();
    }

    @Override
    protected void startScan() {
        logger.debug("Active discovery scan started");
        thingHandler.queryDiscoveryData();
    }

    public void processDeviceDefinitions(List<Device> deviceList, Map<Integer, String> zoneIdToName,
            Map<Integer, String> areaIdToName) {
        for (Device device : deviceList) {
            Integer zoneId = device.getZone();
            Integer deviceId = device.getDevice();
            Integer areaId = device.getArea();

            String label = device.getFullyQualifiedName();
            // RA3 doesn't provide a name for the above instead you
            // need to get the Area and Zone name to have it make sense
            if (label.isEmpty()) {
                String areaName = areaIdToName.getOrDefault(areaId, "");
                if (areaName.isEmpty()) {
                    label = zoneIdToName.getOrDefault(zoneId, "");
                } else {
                    label = String.format("%s - %s", areaName, zoneIdToName.getOrDefault(zoneId, ""));
                }
            }
            if (deviceId > 0) {
                logger.debug("Discovered device: {} type: {} id: {}", label, device.deviceType, deviceId);
                if (device.deviceType != null && LeapBridgeHandler.KEYPAD_DEVICE_TYPES.contains(device.deviceType)) {
                    notifyDiscovery(THING_TYPE_LEAPKEYPAD, deviceId, label);
                } else if (device.deviceType != null) {
                    switch (device.deviceType) {
                        case "SmartBridge":
                        case "RA2SelectMainRepeater":
                            notifyDiscovery(THING_TYPE_VIRTUALKEYPAD, deviceId, label, "model", "Caseta");
                            break;
                        case "RadioRa3Processor":
                            notifyDiscovery(THING_TYPE_VIRTUALKEYPAD, deviceId, label, "model", "RadioRA 3");
                            break;
                        case "HWQSProcessor":
                            notifyDiscovery(THING_TYPE_VIRTUALKEYPAD, deviceId, label, "model", "Other");
                            break;
                        case "AthenaProcessor":
                            notifyDiscovery(THING_TYPE_VIRTUALKEYPAD, deviceId, label, "model", "Other");
                            break;
                        case "MaestroDimmer":
                        case "SunnataDimmer":
                        case "WallDimmer":
                        case "WallDimmerWithPreset":
                        case "PlugInDimmer":
                        case "InLineDimmer":
                        case "TempInWallPaddleDimmer":
                        case "DivaSmartDimmer":
                        case "PowPak0-10V":
                            notifyDiscovery(THING_TYPE_DIMMER, deviceId, label);
                            break;
                        case "WallSwitch":
                        case "PlugInSwitch":
                        case "OutdoorPlugInSwitch":
                        case "InLineSwitch":
                        case "PowPakSwitch":
                        case "SunnataSwitch":
                        case "TempInWallPaddleSwitch":
                        case "DivaSmartSwitch":
                            notifyDiscovery(THING_TYPE_SWITCH, deviceId, label);
                            break;
                        case "CasetaFanSpeedController":
                        case "MaestroFanSpeedController":
                            notifyDiscovery(THING_TYPE_FAN, deviceId, label);
                            break;
                        case "Pico2Button":
                        case "PaddleSwitchPico":
                            notifyDiscovery(THING_TYPE_PICO, deviceId, label, "model", "2B");
                            break;
                        case "Pico2ButtonRaiseLower":
                            notifyDiscovery(THING_TYPE_PICO, deviceId, label, "model", "2BRL");
                            break;
                        case "Pico3Button":
                            notifyDiscovery(THING_TYPE_PICO, deviceId, label, "model", "3B");
                            break;
                        case "Pico3ButtonRaiseLower":
                            notifyDiscovery(THING_TYPE_PICO, deviceId, label, "model", "3BRL");
                            break;
                        case "Pico4Button":
                        case "Pico4ButtonScene":
                        case "Pico4ButtonZone":
                            notifyDiscovery(THING_TYPE_PICO, deviceId, label, "model", "4B");
                            break;
                        case "SerenaRollerShade":
                        case "SerenaEssentialsRollerShade":
                        case "SerenaHoneycombShade":
                        case "TriathlonRollerShade":
                        case "TriathlonEssentialsRollerShade":
                        case "TriathlonHoneycombShade":
                        case "QsWirelessShade":
                        case "PalladiomWireFreeShade":
                        case "RightDrawDrape":
                            notifyDiscovery(THING_TYPE_SHADE, deviceId, label);
                            break;
                        case "QsWirelessHorizontalSheerBlind":
                            notifyDiscovery(THING_TYPE_BLIND, deviceId, label, BLIND_TYPE_PARAMETER, BLIND_TYPE_SHEER);
                            break;
                        case "QsWirelessWoodBlind":
                        case "SerenaTiltOnlyWoodBlind":
                        case "TriathlonTiltOnlyWoodBlind":
                            notifyDiscovery(THING_TYPE_BLIND, deviceId, label, BLIND_TYPE_PARAMETER,
                                    BLIND_TYPE_VENETIAN);
                            break;
                        case "KetraD3":
                        case "KetraA20":
                        case "Lumaris":
                        case "AthenaWirelessNode":
                            // Discovered by their zone, which several of these devices may share
                            break;
                        case "RPSWallMountedOccupancySensor":
                        case "RPSCeilingMountedOccupancySensor":
                        case "RPSOccupancySensor":
                            // Don't discover sensors. Using occupancy groups, or areas on processors, instead.
                            break;
                        default:
                            logger.info("Unrecognized device type: {} id: {}", device.deviceType, deviceId);
                            break;
                    }
                }
            }
        }
    }

    /**
     * Proposes processor zones that no device claims, by their control type. The integration ID is the zone ID.
     */
    public void processZoneDefinitions(List<Zone> zones, Map<Integer, String> areaIdToName) {
        for (Zone zone : zones) {
            int zoneId = zone.getZone();
            if (zoneId <= 0) {
                continue;
            }
            String zoneName = Objects.requireNonNullElse(zone.name, "");
            String controlType = Objects.requireNonNullElse(zone.controlType, "");
            String areaName = areaIdToName.getOrDefault(zone.getArea(), "");
            String label = areaName.isEmpty() ? zoneName : String.format("%s - %s", areaName, zoneName);
            logger.debug("Discovered zone: {} control type: {} id: {}", label, controlType, zoneId);
            switch (controlType) {
                case "Dimmed":
                    notifyDiscovery(THING_TYPE_DIMMER, zoneId, label);
                    break;
                case "Switched":
                    notifyDiscovery(THING_TYPE_SWITCH, zoneId, label);
                    break;
                case "FanSpeed":
                    notifyDiscovery(THING_TYPE_FAN, zoneId, label);
                    break;
                case "Shade":
                case "OpenCloseStop":
                    notifyDiscovery(THING_TYPE_SHADE, zoneId, label);
                    break;
                case "SpectrumTune":
                case "ColorTune":
                case "WhiteTune":
                    notifyDiscovery(THING_TYPE_TUNABLELIGHT, zoneId, label, TUNABLELIGHT_CONTROL_TYPE, controlType);
                    break;
                case "Tilt":
                    notifyDiscovery(THING_TYPE_BLIND, zoneId, label, BLIND_TYPE_PARAMETER, BLIND_TYPE_VENETIAN);
                    break;
                case "CCO":
                    // LEAP reports the state of a CCO zone, so it is discovered as a maintained output
                    notifyDiscovery(THING_TYPE_CCO, zoneId, label, CCO_TYPE, CCO_TYPE_MAINTAINED);
                    break;
                default:
                    logger.info("Unrecognized zone control type: {} id: {}", controlType, zoneId);
                    break;
            }
        }
    }

    /**
     * Proposes an occupancy group for each area of a processor that contains an occupancy sensor. On processors, the
     * area ID is the group's integration ID, as in pylutron-caseta.
     */
    public void processOccupancySensorAreas(List<Device> deviceList, Map<Integer, String> areaIdToName) {
        Set<Integer> areas = new TreeSet<>();
        for (Device device : deviceList) {
            String deviceType = device.deviceType;
            if (deviceType != null && OCCUPANCY_SENSOR_TYPES.contains(deviceType) && device.getArea() > 0) {
                areas.add(device.getArea());
            }
        }
        for (int area : areas) {
            String areaName = areaIdToName.getOrDefault(area, "Area " + area);
            notifyDiscovery(THING_TYPE_OGROUP, area, areaName + " Occupancy");
        }
    }

    private void processOccupancyGroups() {
        Map<Integer, String> areaMap = this.areaMap;
        List<OccupancyGroup> oGroupList = this.oGroupList;

        if (areaMap != null && oGroupList != null) {
            logger.trace("Processing occupancy groups");
            for (OccupancyGroup oGroup : oGroupList) {
                logger.trace("Processing OccupancyGroup: {}", oGroup.href);
                int groupNum = oGroup.getOccupancyGroup();
                // Only process occupancy groups with associated occupancy sensors
                if (groupNum > 0 && oGroup.associatedSensors != null) {
                    String areaName;
                    if (oGroup.associatedAreas.length > 0) {
                        // If multiple associated areas are listed, use only the first
                        areaName = areaMap.get(oGroup.associatedAreas[0].getAreaNumber());
                    } else {
                        areaName = "Occupancy Group";
                    }
                    if (areaName != null) {
                        logger.debug("Discovered occupancy group: {} areas: {} area name: {}", groupNum,
                                oGroup.associatedAreas.length, areaName);
                        notifyDiscovery(THING_TYPE_OGROUP, groupNum, areaName);
                    }
                }
            }
            this.areaMap = null;
            this.oGroupList = null;
        }
    }

    public void setOccupancyGroups(List<OccupancyGroup> oGroupList) {
        logger.trace("Setting occupancy groups list");
        this.oGroupList = oGroupList;

        if (areaMap != null) {
            processOccupancyGroups();
        }
    }

    public void setAreas(List<Area> areaList) {
        Map<Integer, String> areaMap = new HashMap<>();

        logger.trace("Setting areas map");
        for (Area area : areaList) {
            int areaNum = area.getArea();
            logger.trace("Inserting area into map - num: {} name: {}", areaNum, area.name);
            if (areaNum > 0) {
                areaMap.put(areaNum, area.name);
            } else {
                logger.debug("Ignoring area with unparsable href {}", area.href);
            }
        }
        this.areaMap = areaMap;

        if (oGroupList != null) {
            processOccupancyGroups();
        }
    }

    private void notifyDiscovery(ThingTypeUID thingTypeUID, @Nullable Integer integrationId, String label,
            @Nullable String propName, @Nullable Object propValue) {
        if (integrationId == null) {
            logger.debug("Discovered {} with no integration ID or thinghandler", label);
            return;
        }
        ThingUID bridgeUID = thingHandler.getThing().getUID();
        ThingUID uid = new ThingUID(thingTypeUID, bridgeUID, integrationId.toString());

        Map<String, Object> properties = new HashMap<>();

        properties.put(INTEGRATION_ID, integrationId);
        if (propName != null && propValue != null) {
            properties.put(propName, propValue);
        }

        DiscoveryResult result = DiscoveryResultBuilder.create(uid).withBridge(bridgeUID).withLabel(label)
                .withProperties(properties).withRepresentationProperty(INTEGRATION_ID).build();
        thingDiscovered(result);
        logger.trace("Discovered {}", uid);
    }

    private void notifyDiscovery(ThingTypeUID thingTypeUID, Integer integrationId, String label) {
        notifyDiscovery(thingTypeUID, integrationId, label, null, null);
    }
}
