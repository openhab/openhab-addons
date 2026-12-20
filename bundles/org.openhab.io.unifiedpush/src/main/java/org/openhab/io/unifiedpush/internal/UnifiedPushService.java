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

import java.util.Map;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.openhab.core.config.core.ConfigParser;
import org.openhab.core.config.core.ConfigurableService;
import org.osgi.framework.Constants;
import org.osgi.service.component.annotations.Activate;
import org.osgi.service.component.annotations.Component;
import org.osgi.service.component.annotations.Deactivate;
import org.osgi.service.component.annotations.Modified;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The {@link UnifiedPushService} is the central component of the UnifiedPush add-on. It holds the add-on
 * configuration and will send notifications to devices registered via UnifiedPush / WebPush.
 *
 * @author Dominik Heidinger - Initial contribution
 */
@Component(service = UnifiedPushService.class, immediate = true, configurationPid = UnifiedPushService.CONFIG_PID, //
        property = Constants.SERVICE_PID + "=" + UnifiedPushService.CONFIG_PID)
@ConfigurableService(category = "io", label = "UnifiedPush Notifications", description_uri = UnifiedPushService.CONFIG_URI)
@NonNullByDefault
public class UnifiedPushService {

    static final String CONFIG_PID = "org.openhab.unifiedpush";
    static final String CONFIG_URI = "io:unifiedpush";

    private final Logger logger = LoggerFactory.getLogger(UnifiedPushService.class);

    private volatile UnifiedPushConfiguration config = new UnifiedPushConfiguration();

    @Activate
    protected void activate(Map<String, @Nullable Object> configuration) {
        modified(configuration);
        logger.debug("UnifiedPush service activated");
    }

    @Modified
    protected void modified(Map<String, @Nullable Object> configuration) {
        UnifiedPushConfiguration newConfig = ConfigParser.configurationAs(configuration,
                UnifiedPushConfiguration.class);
        config = newConfig != null ? newConfig : new UnifiedPushConfiguration();
        logger.debug("Configuration: {}", config);
    }

    @Deactivate
    protected void deactivate() {
        logger.debug("UnifiedPush service deactivated");
    }
}
