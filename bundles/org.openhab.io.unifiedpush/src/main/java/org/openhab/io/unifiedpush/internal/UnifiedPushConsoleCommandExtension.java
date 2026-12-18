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
package org.openhab.io.unifiedpush.internal;

import java.util.List;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.openhab.core.io.console.Console;
import org.openhab.core.io.console.extensions.AbstractConsoleCommandExtension;
import org.openhab.core.io.console.extensions.ConsoleCommandExtension;
import org.openhab.io.unifiedpush.internal.notification.NotificationIds;
import org.openhab.io.unifiedpush.internal.registry.Device;
import org.openhab.io.unifiedpush.internal.registry.DeviceRegistry;
import org.osgi.service.component.annotations.Activate;
import org.osgi.service.component.annotations.Component;
import org.osgi.service.component.annotations.Reference;

/**
 * Console commands to list and remove registered devices.
 *
 * @author Dominik Heidinger - Initial contribution
 */
@Component(service = ConsoleCommandExtension.class)
@NonNullByDefault
public class UnifiedPushConsoleCommandExtension extends AbstractConsoleCommandExtension {

    private static final String DEVICES = "devices";
    private static final String LIST = "list";
    private static final String REMOVE = "remove";
    private static final String REMOVE_ALL = "removeall";

    private final UnifiedPushService service;

    @Activate
    public UnifiedPushConsoleCommandExtension(final @Reference UnifiedPushService service) {
        super("unifiedpush", "Manage devices registered for UnifiedPush notifications.");
        this.service = service;
    }

    @Override
    public void execute(String[] args, Console console) {
        if (args.length < 2 || !DEVICES.equals(args[0])) {
            printUsage(console);
            return;
        }
        DeviceRegistry registry = service.getDeviceRegistry();
        switch (args[1]) {
            case LIST -> {
                if (args.length > 3) {
                    printUsage(console);
                    return;
                }
                list(console, args.length == 3 ? registry.getDevices(args[2]) : registry.getAllDevices());
            }
            case REMOVE -> {
                if (args.length != 4) {
                    printUsage(console);
                    return;
                }
                console.println(registry.remove(args[2], args[3]) ? "Device removed."
                        : "No device '" + args[3] + "' of user '" + args[2] + "'.");
            }
            case REMOVE_ALL -> {
                if (args.length != 3) {
                    printUsage(console);
                    return;
                }
                console.println(registry.removeAll(args[2]) + " device(s) removed.");
            }
            default -> printUsage(console);
        }
    }

    private static void list(Console console, List<Device> devices) {
        if (devices.isEmpty()) {
            console.println("No devices registered.");
            return;
        }
        for (Device device : devices) {
            String lastError = device.lastError();
            console.println(device.user() + " / " + device.deviceId() + ": '" + device.deviceName() + "' ("
                    + device.platform() + ") via " + device.endpointOrigin() + ", last seen "
                    + NotificationIds.formatCreated(device.lastUpdated())
                    + (lastError != null ? ", last error: " + lastError : ""));
        }
    }

    @Override
    public List<String> getUsages() {
        return List.of(buildCommandUsage(DEVICES + " " + LIST + " [<user>]", "lists the devices of all or one user"),
                buildCommandUsage(DEVICES + " " + REMOVE + " <user> <deviceId>", "removes a device of a user"),
                buildCommandUsage(DEVICES + " " + REMOVE_ALL + " <user>", "removes all devices of a user"));
    }
}
