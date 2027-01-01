/*
 * Copyright (c) 2010-2027 Contributors to the openHAB project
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
package org.openhab.binding.bydbatterybox.internal.handler;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.function.IntFunction;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.openhab.binding.bydbatterybox.internal.dto.EventRecord;
import org.openhab.binding.bydbatterybox.internal.protocol.BydCommunicationException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Determines which event log entries are new since the previous read of the same unit.
 * <p>
 * The battery returns its event log in pages of 20 entries, newest first. Each request returns the next older page;
 * only after a pause of about two minutes without requests does the battery start at the newest page again. The first
 * read of a unit only remembers the newest entry, so that a restart does not report old entries again. Not
 * thread-safe; used by the polling job only.
 * <p>
 * A unit that was not read before can be read as far back as the battery keeps its log, to recover the entries written
 * while openHAB was down. Such a read takes about three seconds per page, long enough to be hit by the outage of a
 * battery without internet access, so {@link #nextHistoryUnit} names one unit per cycle instead of all of them.
 *
 * @author Michael Weger - Initial contribution
 */
@NonNullByDefault
class EventTracker {

    static final int PAGE_SIZE = 20;

    /** Pages between two progress reports of a long reading, which is the resolution of where one failed. */
    private static final int PROGRESS_PAGES = 25;

    private final Logger logger = LoggerFactory.getLogger(EventTracker.class);

    @FunctionalInterface
    interface PageSource {
        List<EventRecord> nextPage() throws BydCommunicationException, InterruptedException;
    }

    /**
     * @param fresh the entries to report through the triggers, oldest first; empty for the first read of a unit
     * @param history the entries to publish as a time series, oldest first
     */
    record Update(List<EventRecord> fresh, List<EventRecord> history) {
        static final Update NOTHING = new Update(List.of(), List.of());
    }

    /**
     * One reading of the log of a unit. A reading without entries is not necessarily one without information: a log
     * can hold no entry, and a limit can exclude every entry that was read, both of which leave nothing to publish
     * but tell the unit everything it owes.
     *
     * @param entries the entries to publish, newest first; empty where the log holds none or a limit excluded every
     *            entry that was read
     * @param newest the newest entry the battery reported, which becomes the position of the unit even where a limit
     *            excluded it from {@code entries}; {@code null} if the battery reported none
     * @param usable whether the reading says anything about the log of the unit
     */
    record Reading(List<EventRecord> entries, @Nullable EventRecord newest, boolean usable) {
        /**
         * The battery did not start at its newest page, so the reading says nothing: what the pages in between hold
         * is unknown, and the unit keeps its position and everything it owes until it is read again.
         */
        static final Reading STALE = new Reading(List.of(), null, false);
    }

    /**
     * What a unit no longer owes: the channels the last reading of its history published to and the limits that
     * reading was made with. A unit is read again for a channel that was linked afterwards, and whenever the
     * configured limits let the log reach further back than those of that reading, because only then does a reading
     * offer entries that were not published.
     * <p>
     * All three describe that one reading. The two limits bound it jointly, which stops at whichever of them comes
     * first, so they only describe what was read as a pair: the pages of one reading say nothing about how far back
     * another one that was allowed more pages but stopped at its start really reached. The channels belong to the
     * pair as well: a channel that was not linked for that reading received at most what an earlier and possibly
     * shallower one reached, so it is read again instead of being credited with this reading.
     *
     * @param channels ids of the channels the history reached
     * @param pages the number of pages the history was read with
     * @param from the oldest entry the history was allowed to reach, {@code null} if it was read without a limit
     */
    record Recovery(Set<String> channels, int pages, @Nullable Instant from) {
        /** A unit that owes its whole history; its limits are never consulted, because no channel was reached. */
        static final Recovery NONE = new Recovery(Set.of(), 0, null);

        /** @return whether a history read back to {@code wanted} would reach past the one this records */
        boolean reachesFurtherBackThan(@Nullable Instant wanted) {
            Instant done = from();
            // a history read without a limit cannot be reached past, and one read with a limit by any earlier one
            return done != null && (wanted == null || wanted.isBefore(done));
        }
    }

    /**
     * The oldest entry a history may reach. The entries carry the time of the battery clock, the limit is configured
     * as a real time, so the two are compared in the time of the battery; the configured value is kept to name it in
     * a message the way it was configured.
     *
     * @param configured the limit as it was configured
     * @param correction the offset of the battery clock the event times are corrected by
     */
    record Limit(Instant configured, Duration correction) {
        LocalDateTime at() {
            return LocalDateTime.ofInstant(configured.plus(correction), ZoneOffset.UTC);
        }
    }

    private final Map<Integer, EventRecord> newestSeen = new HashMap<>();
    private final Set<Integer> reported = new HashSet<>();
    private final Map<Integer, Recovery> recovered = new HashMap<>();

    /**
     * Takes over the positions of a previous run, so that the logs of those units are only read back to the entry
     * that was reported last. Their entries are still published as a time series, but they trigger nothing: a
     * restart after a long downtime would otherwise report every entry of the gap.
     *
     * @param published per unit what a previous run recovered, which is not read again
     */
    void restore(Map<Integer, EventRecord> positions, Map<Integer, Recovery> published) {
        newestSeen.putAll(positions);
        // only a unit whose history reached its channels is done; a position alone says nothing about that
        recovered.putAll(published);
    }

    /** @return the newest entry of every unit that was read, to be taken over by the next run */
    Map<Integer, EventRecord> newestSeen() {
        return Map.copyOf(newestSeen);
    }

    /** @return per unit what its history was recovered with, to be taken over by the next run */
    Map<Integer, Recovery> recoveredUnits() {
        return Map.copyOf(recovered);
    }

    /**
     * @param units the highest unit number in use, i.e. the number of towers
     * @param linked the history channels of a unit that an item is linked to; a history nobody is linked to would be
     *            dropped and the unit would never offer it again
     * @param pages the configured number of pages a history is read with
     * @param from the configured oldest entry a history may reach, {@code null} for no limit
     * @return the unit whose log should be read as far back as possible in this cycle, or {@code -1} if there is none
     */
    int nextHistoryUnit(int units, IntFunction<Set<String>> linked, int pages, @Nullable Instant from) {
        for (int unit = EventRecord.UNIT_BMU; unit <= units; unit++) {
            Set<String> channels = linked.apply(unit);
            if (channels.isEmpty()) {
                continue;
            }
            Recovery done = recovered.getOrDefault(unit, Recovery.NONE);
            // a channel linked afterwards has not seen the history, and either limit can let the log reach further
            // back than it did before, which is the only case in which a reading offers entries nobody published
            if (!done.channels().containsAll(channels) || done.pages() < pages || done.reachesFurtherBackThan(from)) {
                return unit;
            }
        }
        return -1;
    }

    /**
     * Reads the pages of one unit until they reach the newest entry seen before, so that no entry is lost if more than
     * one page of entries was written since. Does not change the tracker; pass the result to {@link #update}.
     * <p>
     * A reading also stops at a page the battery could not fill with decodable entries, which is how the end of the
     * log shows itself: a ring buffer that has not wrapped yet ends as far back as it was written, and an HVS 7.7
     * leaves the slots past that point unwritten, so they decode to nothing. A recovery therefore reaches the end
     * however many pages it is allowed: on a newly installed battery after one or two of them.
     *
     * @param maxPages the number of pages to read at most; a value beyond the length of the log reads the whole log
     * @param history read up to {@code maxPages} pages although the unit was not read before, to recover its log
     * @param limit the oldest entry a reading may reach that no previous entry bounds, which is a history and the
     *            first reading of a unit, or {@code null} for no limit; a reading that closes the gap to a previous
     *            entry ignores it
     * @return what the pages read hold, or {@link Reading#STALE} if the first page is older than the newest entry
     *         seen before, i.e. the battery did not start at its newest page
     */
    Reading collect(int unit, int maxPages, boolean history, @Nullable Limit limit, PageSource source)
            throws BydCommunicationException, InterruptedException {
        long startNanos = System.nanoTime();
        EventRecord previous = newestSeen.get(unit);
        List<EventRecord> page = source.nextPage();
        if (previous != null && !page.isEmpty() && page.getFirst().getTimestamp().isBefore(previous.getTimestamp())) {
            return Reading.STALE;
        }
        EventRecord newest = page.isEmpty() ? null : page.getFirst();
        // the first reading of a unit publishes its page as a history too, so the limit has to bound it as well; a
        // reading that closes the gap to a previous entry is bounded by that entry and must not be shortened
        LocalDateTime oldest = (history || previous == null) && limit != null ? limit.at() : null;
        List<EventRecord> entries = new ArrayList<>(page);
        // a history is read to the end of the log or to its limit; an ordinary read closes the gap to the previous
        // entry
        int pages = 1;
        while (pages < maxPages && page.size() == PAGE_SIZE && !reaches(page, oldest)
                && (history || (previous != null && !reaches(page, previous)))) {
            List<EventRecord> next = source.nextPage();
            // an HVS 7.7 runs out into the slots its ring buffer never wrote, which the decoder cannot decode, so
            // the page holding the oldest entry arrives short and a page past it arrives empty. A short page is a
            // stopping rule rather than proof of the end, because any slot the decoder rejects shortens one, and
            // what a battery answers beyond the end is not documented at all, so every answer that does not
            // continue the log ends the reading; the reasons are logged apart because only an observed one tells
            // which of them a battery really uses
            if (next.isEmpty()) {
                logger.debug("Event log of unit {} ends after {} page(s): no further page", unit, pages);
                break;
            }
            if (next.getFirst().getTimestamp().isAfter(page.getLast().getTimestamp())) {
                logger.debug("Event log of unit {} ends after {} page(s): the battery returned a newer page", unit,
                        pages);
                break;
            }
            if (next.equals(page)) {
                logger.debug("Event log of unit {} ends after {} page(s): the battery repeated a page", unit, pages);
                break;
            }
            entries.addAll(next);
            page = next;
            pages++;
            if (pages % PROGRESS_PAGES == 0) {
                // a long reading that fails leaves no other trace of how far it got and how fast it was going
                logger.debug("Event log of unit {}: {} page(s) in {} ms, oldest entry {}", unit, pages,
                        TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startNanos), next.getLast().getTimestamp());
            }
        }
        // the page that ends a log is the one the battery could not fill with decodable entries, which is how an
        // HVS 7.7 ends a tower log; the loop condition already stopped on it, this only records where it ended
        if (!page.isEmpty() && page.size() < PAGE_SIZE) {
            logger.debug("Event log of unit {} ends after {} page(s): the last page held {} entry(s)", unit, pages,
                    page.size());
        }
        LocalDateTime floor = oldest;
        if (floor != null && limit != null) {
            // the pages bound how long the battery is busy, the limit how far back a history goes: a reading that
            // runs out of pages before it reaches the limit would otherwise return less than was asked for in silence
            if (history && pages == maxPages && !page.isEmpty() && !reaches(page, floor)) {
                logger.info(
                        "Event log of unit {} stopped after the configured {} page(s) without reaching {}; raise eventLogPages to read further back",
                        unit, maxPages, limit.configured());
            }
            // the limit falls inside a page, so the entries past it are dropped instead of being published again
            int read = entries.size();
            entries.removeIf(record -> record.getTimestamp().isBefore(floor));
            if (entries.size() < read) {
                logger.debug("Event log of unit {} ends after {} page(s): {} entry(s) are older than {}", unit, pages,
                        read - entries.size(), limit.configured());
            }
        }
        return new Reading(entries, newest, true);
    }

    private static boolean reaches(List<EventRecord> page, EventRecord previous) {
        return page.contains(previous) || page.getLast().getTimestamp().isBefore(previous.getTimestamp());
    }

    /** @return whether the oldest entry of the page is at or past the limit, so that no older page is needed */
    private static boolean reaches(List<EventRecord> page, @Nullable LocalDateTime limit) {
        return limit != null && !page.getLast().getTimestamp().isAfter(limit);
    }

    /**
     * Advances the position of the unit to the newest entry the battery reported. It advances even when the entries
     * did not reach the previous position, because the battery always answers with its newest page again: the entries
     * in between are out of reach and waiting for them would stall the unit forever.
     *
     * @param reading the reading of that unit as returned by {@link #collect}
     * @param history the channels the entries are published to and the limits the log was read with, so that all of
     *            its entries belong into the history and not only the ones written since the previous reading;
     *            {@code null} for an ordinary reading
     */
    Update update(int unit, Reading reading, @Nullable Recovery history) {
        if (!reading.usable()) {
            // the reading says nothing about the log, so the unit keeps its position and everything it owes
            return Update.NOTHING;
        }
        if (history != null) {
            // what one reading delivered, which replaces what an earlier one did instead of being combined with it:
            // the channels of an earlier reading next to the limits of this one would claim a depth those channels
            // never received, and the greatest number of pages next to the earliest start of two readings a depth
            // neither of them reached. A reading always walks back from the newest page, so this one covers what an
            // earlier and shallower one published; forgetting a deeper one only reads a log again.
            recovered.put(unit, history);
        }
        EventRecord newest = reading.newest();
        if (newest == null) {
            // the log of the unit holds no entry at all: it owes no history, and there is no position to remember
            return Update.NOTHING;
        }
        List<EventRecord> newestFirst = reading.entries();
        EventRecord previous = newestSeen.put(unit, newest);
        boolean first = reported.add(unit);
        List<EventRecord> entries = new ArrayList<>();
        for (EventRecord record : newestFirst) {
            if (record.equals(previous)) {
                break;
            }
            entries.add(record);
        }
        Collections.reverse(entries);
        if (history == null) {
            return new Update(first ? List.of() : entries, entries);
        }
        List<EventRecord> all = new ArrayList<>(newestFirst);
        Collections.reverse(all);
        return new Update(first ? List.of() : entries, all);
    }
}
