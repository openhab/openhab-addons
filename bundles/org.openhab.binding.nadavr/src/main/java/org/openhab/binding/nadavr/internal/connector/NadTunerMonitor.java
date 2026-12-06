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
package org.openhab.binding.nadavr.internal.connector;

import static org.openhab.binding.nadavr.internal.NadAvrBindingConstants.*;

import java.util.List;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.openhab.binding.nadavr.internal.NadAvrConfiguration;
import org.openhab.binding.nadavr.internal.NadException;
import org.openhab.binding.nadavr.internal.nadcp.NadCommand;
import org.openhab.binding.nadavr.internal.nadcp.NadCommand.Prefix;
import org.openhab.binding.nadavr.internal.nadcp.NadMessage;
import org.openhab.binding.nadavr.internal.state.NadAvrState;
import org.openhab.core.library.types.OnOffType;
import org.openhab.core.types.State;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The {@link NadTunerMonitor} polls the tuner with one scheduled job. It asks for the band every few seconds and,
 * while a zone is on, for the text that goes with the band: RDS text and station name on FM, channel, artist and song
 * on XM, and DLS text on DAB. Nothing is sent until the receiver is connected and verified.
 * <p>
 * The text is asked for whichever input a zone plays: the protocol cannot tell which input is the tuner, and the input
 * names can be changed on the receiver.
 *
 * @author Dave J Schoepel - Initial contribution
 */
@NonNullByDefault
public class NadTunerMonitor {

    private static final int TICK_SECONDS = 1;
    private static final int FIRST_TICK_DELAY_SECONDS = 5;
    private static final int BAND_QUERY_TICKS = 5;
    private static final int RDS_QUERY_TICKS = 3;
    // The station name and blend only change with the station or preset
    private static final int RDS_NAME_QUERY_TICKS = 10;
    private static final int XM_QUERY_TICKS = 10;
    private static final int DLS_QUERY_TICKS = 10;

    private static final List<NadCommand> XM_QUERIES = List.of(NadCommand.TUNER_XM_CHANNEL_NAME_QUERY,
            NadCommand.TUNER_XM_SONG_TITLE_QUERY, NadCommand.TUNER_XM_NAME_QUERY);

    private final Logger logger = LoggerFactory.getLogger(NadTunerMonitor.class);

    private final NadConnector connector;
    private final NadAvrConfiguration config;
    private final NadAvrState nadavrState;
    private final ScheduledExecutorService scheduler;

    private @Nullable ScheduledFuture<?> job;
    private boolean stopped;
    private long tick;

    /**
     * @param connector connection to the receiver
     * @param config configuration of the receiver thing
     * @param nadavrState channel states of the receiver thing, used to find the band and the zones on the tuner
     * @param scheduler the thing handler's scheduler
     */
    public NadTunerMonitor(NadConnector connector, NadAvrConfiguration config, NadAvrState nadavrState,
            ScheduledExecutorService scheduler) {
        this.connector = connector;
        this.config = config;
        this.nadavrState = nadavrState;
        this.scheduler = scheduler;
    }

    /**
     * Starts polling. Does nothing once {@link #stop()} has been called.
     */
    public synchronized void start() {
        if (stopped || job != null) {
            return;
        }
        job = scheduler.scheduleWithFixedDelay(this::poll, FIRST_TICK_DELAY_SECONDS, TICK_SECONDS, TimeUnit.SECONDS);
    }

    /**
     * Stops polling for good.
     */
    public synchronized void stop() {
        stopped = true;
        ScheduledFuture<?> job = this.job;
        if (job != null) {
            job.cancel(true);
            this.job = null;
        }
    }

    /**
     * Asks for the text of the current band right away, e.g. after a zone was switched on, instead of waiting for the
     * next poll.
     */
    public synchronized void setTunerStatus() {
        if (stopped || !connector.isVerified()) {
            return;
        }
        try {
            queryText(activeBand(), true);
        } catch (NadException e) {
            // A lost connection is reported by the reader thread
            logger.debug("Tuner query failed: {}", e.getMessage());
        }
    }

    private synchronized void poll() {
        if (stopped || !connector.isVerified()) {
            return;
        }
        tick++;
        try {
            if (tick % BAND_QUERY_TICKS == 0) {
                send(NadCommand.TUNER_BAND_QUERY);
            }
            queryText(activeBand(), false);
        } catch (NadException e) {
            // A lost connection is reported by the reader thread
            logger.debug("Tuner query failed: {}", e.getMessage());
        }
    }

    private void queryText(@Nullable State band, boolean now) throws NadException {
        if (band == null) {
            return;
        }
        if (FM.equals(band)) {
            if (now || tick % RDS_QUERY_TICKS == 0) {
                send(NadCommand.TUNER_FM_RDS_TEXT_QUERY);
            }
            if (now || tick % RDS_NAME_QUERY_TICKS == 0) {
                send(NadCommand.TUNER_FM_RDS_NAME_QUERY);
                send(NadCommand.TUNER_FM_BLEND_QUERY);
            }
        } else if (XM.equals(band) && (now || tick % XM_QUERY_TICKS == 0)) {
            for (NadCommand query : XM_QUERIES) {
                send(query);
            }
        } else if (DAB.equals(band) && (now || tick % DLS_QUERY_TICKS == 0)) {
            send(NadCommand.TUNER_DAB_DLS_TEXT_QUERY);
        }
    }

    /**
     * @return the tuner band if a zone is on, otherwise null
     */
    private @Nullable State activeBand() {
        return isAnyZoneOn() ? nadavrState.getStateForChannelID(CHANNEL_TUNER_BAND) : null;
    }

    private boolean isAnyZoneOn() {
        int zoneCount = config.zoneCount;
        return isOn(CHANNEL_MAIN_POWER) || (zoneCount >= 2 && isOn(CHANNEL_ZONE2_POWER))
                || (zoneCount >= 3 && isOn(CHANNEL_ZONE3_POWER)) || (zoneCount >= 4 && isOn(CHANNEL_ZONE4_POWER));
    }

    private boolean isOn(String powerChannel) {
        return OnOffType.ON.equals(nadavrState.getStateForChannelID(powerChannel));
    }

    private void send(NadCommand query) throws NadException {
        connector.sendCommand(new NadMessage.MessageBuilder().prefix(Prefix.Tuner.toString())
                .variable(query.getVariable()).operator(query.getOperator()).value(query.getValue()).build());
    }
}
