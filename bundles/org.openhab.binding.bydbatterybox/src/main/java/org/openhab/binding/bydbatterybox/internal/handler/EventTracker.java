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
package org.openhab.binding.bydbatterybox.internal.handler;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.IntFunction;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.openhab.binding.bydbatterybox.internal.dto.EventRecord;
import org.openhab.binding.bydbatterybox.internal.protocol.BydCommunicationException;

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
    static final int MAX_PAGES = 5;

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

    private final Map<Integer, EventRecord> newestSeen = new HashMap<>();
    private final Set<Integer> reported = new HashSet<>();
    /** Per unit the history channels its log was published to, so that a channel linked later is filled too. */
    private final Map<Integer, Set<String>> recovered = new HashMap<>();

    /**
     * Takes over the positions of a previous run, so that the logs of those units are only read back to the entry
     * that was reported last. Their entries are still published as a time series, but they trigger nothing: a
     * restart after a long downtime would otherwise report every entry of the gap.
     *
     * @param published per unit the channels a previous run published its history to, which are not read again
     */
    void restore(Map<Integer, EventRecord> positions, Map<Integer, Set<String>> published) {
        newestSeen.putAll(positions);
        // only a unit whose history reached its channels is done; a position alone says nothing about that
        published.forEach((unit, channels) -> recovered.put(unit, new HashSet<>(channels)));
    }

    /** @return the newest entry of every unit that was read, to be taken over by the next run */
    Map<Integer, EventRecord> newestSeen() {
        return Map.copyOf(newestSeen);
    }

    /** @return per unit the channels its history was published to, to be taken over by the next run */
    Map<Integer, Set<String>> recoveredChannels() {
        Map<Integer, Set<String>> copy = new HashMap<>();
        recovered.forEach((unit, channels) -> copy.put(unit, Set.copyOf(channels)));
        return Map.copyOf(copy);
    }

    /**
     * @param units the highest unit number in use, i.e. the number of towers
     * @param linked the history channels of a unit that an item is linked to; a history nobody is linked to would be
     *            dropped and the unit would never offer it again
     * @return the unit whose log should be read as far back as possible in this cycle, or {@code -1} if there is none
     */
    int nextHistoryUnit(int units, IntFunction<Set<String>> linked) {
        for (int unit = EventRecord.UNIT_BMU; unit <= units; unit++) {
            Set<String> channels = linked.apply(unit);
            // a channel linked after the history was published has not seen it, so the unit is read again for it
            if (!channels.isEmpty() && !recovered.getOrDefault(unit, Set.of()).containsAll(channels)) {
                return unit;
            }
        }
        return -1;
    }

    /**
     * Reads the pages of one unit until they reach the newest entry seen before, so that no entry is lost if more than
     * one page of entries was written since. Does not change the tracker; pass the result to {@link #update}.
     *
     * @param history read up to {@link #MAX_PAGES} pages although the unit was not read before, to recover its log
     * @return the entries of the pages read, newest first; empty if the first page is older than the newest entry seen
     *         before, i.e. the battery did not start at its newest page
     */
    List<EventRecord> collect(int unit, boolean history, PageSource source)
            throws BydCommunicationException, InterruptedException {
        EventRecord previous = newestSeen.get(unit);
        List<EventRecord> page = source.nextPage();
        if (previous != null && !page.isEmpty() && page.getFirst().getTimestamp().isBefore(previous.getTimestamp())) {
            return List.of();
        }
        List<EventRecord> entries = new ArrayList<>(page);
        // a history is read to the end of the log; an ordinary read only closes the gap to the previous entry
        for (int pages = 1; pages < MAX_PAGES && page.size() == PAGE_SIZE
                && (history || (previous != null && !reaches(page, previous))); pages++) {
            List<EventRecord> next = source.nextPage();
            // an empty or newer page means the end of the log was passed
            if (next.isEmpty() || next.getFirst().getTimestamp().isAfter(page.getLast().getTimestamp())) {
                break;
            }
            entries.addAll(next);
            page = next;
        }
        return entries;
    }

    private static boolean reaches(List<EventRecord> page, EventRecord previous) {
        return page.contains(previous) || page.getLast().getTimestamp().isBefore(previous.getTimestamp());
    }

    /**
     * Advances the position of the unit to the newest entry read. It advances even when the entries did not reach
     * the previous position, because the battery always answers with its newest page again: the entries in between
     * are out of reach and waiting for them would stall the unit forever.
     *
     * @param newestFirst entries as returned by {@link #collect}
     * @param historyChannels the channels the log was read for, so that all of its entries belong into the history
     *            and not only the ones written since the previous reading; {@code null} for an ordinary reading
     */
    Update update(int unit, List<EventRecord> newestFirst, @Nullable Set<String> historyChannels) {
        if (newestFirst.isEmpty()) {
            return Update.NOTHING;
        }
        EventRecord previous = newestSeen.put(unit, newestFirst.getFirst());
        // a reading that returned nothing returned above, so the history of this unit is really the one it has
        if (historyChannels != null) {
            recovered.merge(unit, new HashSet<>(historyChannels), (seen, added) -> {
                seen.addAll(added);
                return seen;
            });
        }
        boolean first = reported.add(unit);
        List<EventRecord> entries = new ArrayList<>();
        for (EventRecord record : newestFirst) {
            if (record.equals(previous)) {
                break;
            }
            entries.add(record);
        }
        Collections.reverse(entries);
        if (historyChannels == null) {
            return new Update(first ? List.of() : entries, entries);
        }
        List<EventRecord> all = new ArrayList<>(newestFirst);
        Collections.reverse(all);
        return new Update(first ? List.of() : entries, all);
    }
}
