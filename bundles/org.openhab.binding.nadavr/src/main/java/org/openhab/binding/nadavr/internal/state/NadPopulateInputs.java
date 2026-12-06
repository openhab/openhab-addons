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
 * The {@link NadPopulateInputs} class starts a thread to monitor for and update input source names for related
 * channel's options. This captures user modified source names, and any changes that may be made to them
 * via the device's configuration menu outside of this binding.
 *
 * @author Dave J Schoepel - Initial contribution
 */
@NonNullByDefault
public class NadPopulateInputs {
    private final Logger logger = LoggerFactory.getLogger(NadPopulateInputs.class);
    private final ScheduledExecutorService scheduler;
    private volatile @Nullable ScheduledFuture<?> piJob;
    private volatile boolean sendSourceQuery = false;
    private volatile boolean isRunning = false;
    private volatile boolean isStopped = false;
    private int numberOfInputSources = 5;
    ThingUID thingUID;
    NadAvrConfiguration config;
    NadAvrStateDescriptionProvider stateDescriptionProvider;
    NadConnector connection;
    private final NadAvrInputSourceList sourceNames;

    /**
     * Constructor for populating the NAD Input source names for each of the Devices zones.
     *
     * @param thingUID - thing UID of the device whose source input channel options will be updated
     * @param config - thing configuration settings
     * @param connection - details for the thing used to request source names
     * @param stateDescriptionProvider - used to dynamically update the channel options with input source names
     * @param sourceNames - input names of this receiver
     * @param sendSourceQuery - flag to indicate if a source query has been sent to prevent sending too many requests
     * @param numberOfInputSources - number of input sources associated with the things model
     * @param scheduler - the thing handler's scheduler that runs the queries
     */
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

    /**
     * Method to query source input names and dynamically update them on each of the active zones channel for source
     * input options.
     *
     * @throws NadException -
     */
    private void populateInputs() throws NadException {
        isRunning = true;
        List<StateOption> options = new ArrayList<>();
        List<StateOption> optionsZ2to4 = new ArrayList<>();
        logger.debug("Number of input sources = {}", numberOfInputSources);
        // Build list of source names to be used by Input Source channel (options)
        for (int i = 1; i <= numberOfInputSources; i++) {
            String name = sourceNames.getSourceName(i - 1);
            options.add(new StateOption(String.valueOf(i), name));
            optionsZ2to4.add(new StateOption(String.valueOf(i), name));
        }
        // Zones 2-4 have one more input, Local, which plays the source of the main zone
        optionsZ2to4.add(new StateOption(String.valueOf(localInput(numberOfInputSources)), LOCAL));
        logger.debug("Got Source Name input List from NAD Device {}", options);
        logger.debug("Got Source Name input List from NAD Device {}", optionsZ2to4);
        NadCommand srcQuery = NadCommand.INPUT_SOURCE_QUERY;
        for (int i = 1; i <= config.zoneCount; i++) {
            switch (i) {
                case 1:
                    stateDescriptionProvider.setStateOptions(new ChannelUID(thingUID, CHANNEL_MAIN_SOURCE), options);
                    if (sendSourceQuery) {
                        connection.sendCommand(new NadMessage.MessageBuilder().prefix(Prefix.Main.toString())
                                .variable(srcQuery.getVariable()).operator(srcQuery.getOperator())
                                .value(srcQuery.getValue()).build());
                    }
                    break;
                case 2:
                    stateDescriptionProvider.setStateOptions(new ChannelUID(thingUID, CHANNEL_ZONE2_SOURCE),
                            optionsZ2to4);
                    if (sendSourceQuery) {
                        connection.sendCommand(new NadMessage.MessageBuilder().prefix(Prefix.Zone2.toString())
                                .variable(srcQuery.getVariable()).operator(srcQuery.getOperator())
                                .value(srcQuery.getValue()).build());
                    }
                    break;
                case 3:
                    stateDescriptionProvider.setStateOptions(new ChannelUID(thingUID, CHANNEL_ZONE3_SOURCE),
                            optionsZ2to4);
                    if (sendSourceQuery) {
                        connection.sendCommand(new NadMessage.MessageBuilder().prefix(Prefix.Zone3.toString())
                                .variable(srcQuery.getVariable()).operator(srcQuery.getOperator())
                                .value(srcQuery.getValue()).build());
                    }
                    break;
                case 4:
                    stateDescriptionProvider.setStateOptions(new ChannelUID(thingUID, CHANNEL_ZONE4_SOURCE),
                            optionsZ2to4);
                    if (sendSourceQuery) {
                        connection.sendCommand(new NadMessage.MessageBuilder().prefix(Prefix.Zone4.toString())
                                .variable(srcQuery.getVariable()).operator(srcQuery.getOperator())
                                .value(srcQuery.getValue()).build());
                    }
                    break;
                default:
                    break;
            }
        }
        logger.debug("NadAvrPopulateInputs - populateInputs() finished....");
    }

    /**
     * Scheduled thread to poll for source input names and populate channel options with source names
     */
    Runnable populateInputsTask = new Runnable() {
        @Override
        public void run() {
            try {
                populateInputs();
            } catch (NadException e) {
                logger.debug("Requesting input names from NAD device @{} failed: {}", connection.getConnectionName(),
                        e.getMessage());
            }
            if (sendSourceQuery) {
                // Run once more after the device has answered the source queries, without blocking a shared thread
                sendSourceQuery = false;
                logger.debug("populateInputs - running again in 2 seconds...");
                if (schedule(this, 2)) {
                    return;
                }
            }
            isRunning = false;
        }
    };

    /**
     * Method to start the populateInputs thread
     */
    public void startPi() {
        logger.debug("PopulateInputs started...");
        synchronized (this) {
            isStopped = false;
        }
        schedule(populateInputsTask, 3);
    }

    /**
     * Schedules a run unless the task was stopped. Synchronized with {@link #stopPi()}, so that no run is scheduled
     * after a stop.
     *
     * @return true if the run was scheduled
     */
    private synchronized boolean schedule(Runnable task, long delaySeconds) {
        if (isStopped) {
            return false;
        }
        piJob = scheduler.schedule(task, delaySeconds, TimeUnit.SECONDS);
        return true;
    }

    /**
     * Method to stop the populateInputs thread
     */
    public synchronized void stopPi() {
        logger.debug("PopulateInputs stopped...");
        isStopped = true;
        ScheduledFuture<?> job = piJob;
        if (job != null) {
            job.cancel(false);
            piJob = null;
        }
        isRunning = false;
    }

    /**
     * Returns the number of the Local input of zones 2 to 4, which plays the source of the main zone. It follows the
     * last input of the model.
     *
     * @param numberOfInputSources number of inputs of the model
     * @return the input number of Local
     */
    public static int localInput(int numberOfInputSources) {
        return numberOfInputSources + 1;
    }

    /**
     * Method to determine if the populateInputs thread is active
     *
     * @return true if this thread is running, false if not
     */
    public boolean isRunning() {
        return isRunning;
    }
}
