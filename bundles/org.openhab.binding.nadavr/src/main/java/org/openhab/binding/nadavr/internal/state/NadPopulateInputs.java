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
package org.openhab.binding.nadavr.internal.state;

import static org.openhab.binding.nadavr.internal.NadAvrBindingConstants.*;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.openhab.binding.nadavr.internal.NadAvrConfiguration;
import org.openhab.binding.nadavr.internal.NadException;
import org.openhab.binding.nadavr.internal.connector.NadConnector;
import org.openhab.binding.nadavr.internal.nadcp.NadCommand;
import org.openhab.binding.nadavr.internal.nadcp.NadCommand.Prefix;
import org.openhab.binding.nadavr.internal.nadcp.NadMessage;
import org.openhab.core.thing.ChannelUID;
import org.openhab.core.thing.ThingUID;
import org.openhab.core.types.StateOption;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The {@link NadPopulateInputs} reads the input names from the receiver and sets them as the options of the source
 * channels, so that names changed on the receiver show up.
 *
 * @author Dave J Schoepel - Initial contribution
 */
@NonNullByDefault
public class NadPopulateInputs {
    private static final List<String> SOURCE_CHANNELS = List.of(CHANNEL_MAIN_SOURCE, CHANNEL_ZONE2_SOURCE,
            CHANNEL_ZONE3_SOURCE, CHANNEL_ZONE4_SOURCE);

    private final Logger logger = LoggerFactory.getLogger(NadPopulateInputs.class);
    private final ScheduledExecutorService scheduler;
    private volatile @Nullable ScheduledFuture<?> piJob;
    // The first run asks each zone for its input, and runs again once the names have arrived
    private volatile boolean sendSourceQuery;
    private volatile boolean isRunning;
    private volatile boolean isStopped;
    private final int numberOfInputSources;
    private final ThingUID thingUID;
    private final NadAvrConfiguration config;
    private final NadAvrStateDescriptionProvider stateDescriptionProvider;
    private final NadConnector connection;
    private final NadAvrInputSourceList sourceNames;

    public NadPopulateInputs(ThingUID thingUID, NadAvrConfiguration config, NadConnector connection,
            NadAvrStateDescriptionProvider stateDescriptionProvider, NadAvrInputSourceList sourceNames,
            boolean sendSourceQuery, int numberOfInputSources, ScheduledExecutorService scheduler) {
        this.sourceNames = sourceNames;
        this.scheduler = scheduler;
        this.thingUID = thingUID;
        this.config = config;
        this.connection = connection;
        this.stateDescriptionProvider = stateDescriptionProvider;
        this.sendSourceQuery = sendSourceQuery;
        this.numberOfInputSources = numberOfInputSources;
    }

    private void populateInputs() throws NadException {
        isRunning = true;
        List<StateOption> options = new ArrayList<>();
        for (int i = 1; i <= numberOfInputSources; i++) {
            options.add(new StateOption(String.valueOf(i), sourceNames.getSourceName(i - 1)));
        }
        // Zones 2-4 have one more input, Local, which plays the source of the main zone
        List<StateOption> optionsZ2to4 = new ArrayList<>(options);
        optionsZ2to4.add(new StateOption(String.valueOf(localInput(numberOfInputSources)), LOCAL));
        logger.debug("Input names of NAD device @{}: {}", connection.getConnectionName(), optionsZ2to4);
        NadCommand srcQuery = NadCommand.INPUT_SOURCE_QUERY;
        for (int zone = 1; zone <= Math.min(config.zoneCount, SOURCE_CHANNELS.size()); zone++) {
            stateDescriptionProvider.setStateOptions(new ChannelUID(thingUID, SOURCE_CHANNELS.get(zone - 1)),
                    zone == 1 ? options : optionsZ2to4);
            if (sendSourceQuery) {
                String prefix = zone == 1 ? Prefix.Main.toString() : "Zone" + zone;
                connection.sendCommand(new NadMessage.MessageBuilder().prefix(prefix).variable(srcQuery.getVariable())
                        .operator(srcQuery.getOperator()).value(srcQuery.getValue()).build());
            }
        }
    }

    private final Runnable populateInputsTask = new Runnable() {
        @Override
        public void run() {
            try {
                populateInputs();
            } catch (NadException e) {
                logger.debug("Requesting input names from NAD device @{} failed: {}", connection.getConnectionName(),
                        e.getMessage());
            }
            if (sendSourceQuery) {
                sendSourceQuery = false;
                if (schedule(this, 2)) {
                    return;
                }
            }
            isRunning = false;
        }
    };

    /**
     * Reads the input names after a short delay.
     */
    public void startPi() {
        synchronized (this) {
            isStopped = false;
        }
        schedule(populateInputsTask, 3);
    }

    // Synchronized with stopPi(), so that no run is scheduled after a stop
    private synchronized boolean schedule(Runnable task, long delaySeconds) {
        if (isStopped) {
            return false;
        }
        piJob = scheduler.schedule(task, delaySeconds, TimeUnit.SECONDS);
        return true;
    }

    /**
     * Cancels a pending read of the input names; nothing is scheduled until the next {@link #startPi()}.
     */
    public synchronized void stopPi() {
        isStopped = true;
        ScheduledFuture<?> job = piJob;
        if (job != null) {
            job.cancel(false);
            piJob = null;
        }
        isRunning = false;
    }

    /**
     * @return the number of the Local input of zones 2 to 4, which plays the source of the main zone: the input after
     *         the last one of the model
     */
    public static int localInput(int numberOfInputSources) {
        return numberOfInputSources + 1;
    }

    /**
     * @return true while the input names are being read
     */
    public boolean isRunning() {
        return isRunning;
    }
}
