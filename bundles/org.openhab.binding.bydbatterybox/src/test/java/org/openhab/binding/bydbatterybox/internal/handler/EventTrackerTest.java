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

import static org.junit.jupiter.api.Assertions.*;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.IntFunction;
import java.util.stream.IntStream;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.junit.jupiter.api.Test;
import org.openhab.binding.bydbatterybox.internal.Fixtures;
import org.openhab.binding.bydbatterybox.internal.dto.EventRecord;
import org.openhab.binding.bydbatterybox.internal.protocol.BydCommunicationException;
import org.openhab.binding.bydbatterybox.internal.protocol.BydDecoder;

/**
 * Tests {@link EventTracker}.
 *
 * @author Michael Weger - Initial contribution
 */
@NonNullByDefault
class EventTrackerTest {

    private final EventTracker tracker = new EventTracker();

    private static List<EventRecord> log() throws BydCommunicationException {
        return BydDecoder.decodeEventLog(1, Fixtures.chunkPayloads("event-bms1", 5));
    }

    @Test
    void firstReadReportsNothing() throws BydCommunicationException {
        assertTrue(tracker.update(1, reading(log()), null).fresh().isEmpty());
    }

    @Test
    void sameLogAgainReportsNothing() throws BydCommunicationException {
        tracker.update(1, reading(log()), null);
        assertTrue(tracker.update(1, reading(log()), null).fresh().isEmpty());
    }

    @Test
    void newEntriesAreReportedOldestFirst() throws BydCommunicationException {
        List<EventRecord> all = log();
        // the previous read ended three entries earlier
        tracker.update(1, reading(all.subList(3, all.size())), null);

        List<EventRecord> fresh = tracker.update(1, reading(all), null).fresh();

        assertEquals(List.of(all.get(2), all.get(1), all.get(0)), fresh);
    }

    @Test
    void allEntriesAreNewIfThePreviousOneLeftTheWindow() throws BydCommunicationException {
        List<EventRecord> all = log();
        tracker.update(1, reading(all.subList(19, 20)), null);

        assertEquals(19, tracker.update(1, reading(all.subList(0, 19)), null).fresh().size());
    }

    @Test
    void unitsAreTrackedSeparately() throws BydCommunicationException {
        List<EventRecord> all = log();
        tracker.update(1, reading(all.subList(1, all.size())), null);

        assertTrue(tracker.update(2, reading(all), null).fresh().isEmpty());
        assertEquals(1, tracker.update(1, reading(all), null).fresh().size());
    }

    @Test
    void emptyLogKeepsThePreviousState() throws BydCommunicationException {
        List<EventRecord> all = log();
        tracker.update(1, reading(all.subList(1, all.size())), null);

        assertTrue(tracker.update(1, reading(List.of()), null).fresh().isEmpty());
        assertEquals(1, tracker.update(1, reading(all), null).fresh().size());
    }

    @Test
    void restoredPositionLimitsTheReadAndReportsNothing() throws BydCommunicationException {
        List<EventRecord> all = log();
        tracker.restore(Map.of(1, all.get(3)), Map.of(1, RECOVERED));

        // the first read after the restart closes the gap to the stored position
        EventTracker.Update first = tracker.update(1, reading(all.subList(1, all.size())), null);

        assertEquals(List.of(all.get(2), all.get(1)), first.history());
        assertTrue(first.fresh().isEmpty());

        // the next read of the same unit reports normally again
        EventTracker.Update next = tracker.update(1, reading(all), null);

        assertEquals(List.of(all.getFirst()), next.history());
        assertEquals(List.of(all.getFirst()), next.fresh());
    }

    @Test
    void aStoredPositionWithoutAPublishedHistoryStillReadsIt() throws BydCommunicationException {
        tracker.restore(Map.of(EventRecord.UNIT_BMU, log().getFirst()), Map.of());

        assertEquals(EventRecord.UNIT_BMU, tracker.nextHistoryUnit(2, ANY, PAGES, null));
    }

    @Test
    void restoredUnitsReadNoHistory() throws BydCommunicationException {
        tracker.restore(Map.of(EventRecord.UNIT_BMU, log().getFirst()), Map.of(EventRecord.UNIT_BMU, RECOVERED));

        assertEquals(1, tracker.nextHistoryUnit(2, ANY, PAGES, null));
    }

    @Test
    void newestSeenIsTheNewestEntryOfEveryUnit() throws BydCommunicationException {
        List<EventRecord> all = log();
        tracker.update(1, reading(all), null);
        tracker.update(2, reading(all.subList(1, all.size())), null);

        assertEquals(Map.of(1, all.getFirst(), 2, all.get(1)), tracker.newestSeen());
    }

    /** One linked channel, enough to make a unit want its history. */
    private static final Set<String> LINKED = Set.of("events#last-event");
    /** The default of the configuration parameter, which the tests read with unless they test the parameter. */
    private static final int PAGES = 5;
    private static final EventTracker.Recovery RECOVERED = new EventTracker.Recovery(LINKED, PAGES, null);
    private static final IntFunction<Set<String>> ANY = unit -> LINKED;

    private static final LocalDateTime START = LocalDateTime.of(2026, 11, 1, 0, 0);

    private static EventRecord entry(int minute) {
        return new EventRecord(1, 4, START.plusMinutes(minute), new byte[23]);
    }

    /** @return a reading of these entries, newest first, as one that started at the newest page and no limit cut */
    private static EventTracker.Reading reading(List<EventRecord> entries) {
        return new EventTracker.Reading(entries, entries.isEmpty() ? null : entries.getFirst(), true);
    }

    /** @return a limit at the entry of that minute, for a battery whose clock agrees with openHAB */
    private static EventTracker.Limit limit(int minute) {
        return new EventTracker.Limit(START.plusMinutes(minute).toInstant(ZoneOffset.UTC), Duration.ZERO);
    }

    /** @return page {@code index} of a log whose newest entry was written at minute 999, newest first */
    private static List<EventRecord> page(int index) {
        int newest = 999 - index * EventTracker.PAGE_SIZE;
        return IntStream.range(0, EventTracker.PAGE_SIZE).mapToObj(i -> entry(newest - i)).toList();
    }

    /** Returns the given pages in order, like consecutive requests to the battery, and counts the requests. */
    private static final class Pages implements EventTracker.PageSource {
        private final Deque<List<EventRecord>> pages;
        int requests;

        @SafeVarargs
        Pages(List<EventRecord>... pages) {
            this.pages = new ArrayDeque<>(List.of(pages));
        }

        @Override
        public List<EventRecord> nextPage() {
            requests++;
            // past the given pages the source answers with an empty page, as the battery does past its log
            return pages.isEmpty() ? List.of() : pages.pop();
        }
    }

    @Test
    void firstCollectReadsOnePage() throws Exception {
        Pages pages = new Pages(page(0), page(1));

        assertEquals(page(0), tracker.collect(1, PAGES, false, null, pages).entries());
        assertEquals(1, pages.requests);
    }

    @Test
    void firstCollectReadsTheWholeLogWhenTheHistoryIsWanted() throws Exception {
        Pages pages = new Pages(page(0), page(1), page(2), page(3), page(4), page(5));

        EventTracker.Reading read = tracker.collect(1, PAGES, true, null, pages);

        assertEquals(PAGES, pages.requests);
        assertEquals(PAGES * EventTracker.PAGE_SIZE, read.entries().size());
        // still no entry is reported, so that a restart triggers nothing
        assertTrue(tracker.update(1, read, null).fresh().isEmpty());
    }

    /**
     * The log ends inside a page: the battery fills it from the written slots of its ring buffer and leaves the rest
     * unwritten, which the decoder cannot decode, so the page arrives short and ends the reading.
     */
    @Test
    void historyReadStopsAtTheEndOfTheLog() throws Exception {
        Pages pages = new Pages(page(0), page(1).subList(0, 5), page(2));

        assertEquals(EventTracker.PAGE_SIZE + 5, tracker.collect(1, PAGES, true, null, pages).entries().size());
        assertEquals(2, pages.requests);
    }

    /**
     * The log ends at a page boundary: the next page holds nothing but unwritten slots, none of which the decoder
     * can decode, so it arrives empty. A recovery that is allowed more pages must stop there and not keep asking the
     * battery for pages it cannot fill, which is what a newly installed battery answers after a few pages.
     */
    @Test
    void historyReadStopsAtAPageWithoutWrittenSlots() throws Exception {
        Pages pages = new Pages(page(0), page(1), List.of(), page(3));

        EventTracker.Reading read = tracker.collect(1, PAGES, true, null, pages);

        assertEquals(2 * EventTracker.PAGE_SIZE, read.entries().size());
        assertEquals(page(1).getLast(), read.entries().getLast());
        assertEquals(3, pages.requests);
    }

    /**
     * A battery whose ring buffer holds less than one page: its first page is already short, so the reading ends
     * with it and the unit still owes nothing afterwards.
     */
    @Test
    void historyReadOfALogShorterThanOnePageEndsWithIt() throws Exception {
        Pages pages = new Pages(page(0).subList(0, 3), page(1));

        EventTracker.Reading read = tracker.collect(EventRecord.UNIT_BMU, PAGES, true, null, pages);

        assertEquals(3, read.entries().size());
        assertEquals(1, pages.requests);

        tracker.update(EventRecord.UNIT_BMU, read, RECOVERED);

        assertEquals(1, tracker.nextHistoryUnit(2, ANY, PAGES, null));
    }

    @Test
    void historyIsReadOncePerUnitAndOneUnitPerCycle() {
        assertEquals(EventRecord.UNIT_BMU, tracker.nextHistoryUnit(2, ANY, PAGES, null));

        tracker.update(EventRecord.UNIT_BMU, reading(List.of(entry(1))), RECOVERED);
        assertEquals(1, tracker.nextHistoryUnit(2, ANY, PAGES, null));

        tracker.update(1, reading(List.of(entry(1))), RECOVERED);
        assertEquals(2, tracker.nextHistoryUnit(2, ANY, PAGES, null));

        tracker.update(2, reading(List.of(entry(1))), RECOVERED);
        assertEquals(-1, tracker.nextHistoryUnit(2, ANY, PAGES, null));
    }

    @Test
    void aHistoryIsReadToTheEndOfTheLogAlthoughThePositionIsKnown() throws Exception {
        // the unit was read once before, as every tower is while another unit recovers its history
        tracker.update(1, reading(page(0)), null);
        Pages pages = new Pages(page(0), page(1), page(2), page(3), page(4), page(5));

        EventTracker.Reading read = tracker.collect(1, PAGES, true, null, pages);
        EventTracker.Update update = tracker.update(1, read, RECOVERED);

        // the previous entry does not stop the reading, and the whole log becomes the history
        assertEquals(PAGES, pages.requests);
        assertEquals(PAGES * EventTracker.PAGE_SIZE, update.history().size());
        // nothing of it is reported again
        assertTrue(update.fresh().isEmpty());
        // the unit is done, its log is not read again
        assertEquals(-1, tracker.nextHistoryUnit(1, unit -> unit == 1 ? LINKED : Set.of(), PAGES, null));
    }

    /**
     * {@code events#last-event} carries the entries of every unit, so a history that reached it says nothing about
     * the own code channel of a unit. Linking that channel afterwards has to read the log once more, or the item
     * never sees the codes the battery logged before it existed.
     */
    @Test
    void aChannelLinkedAfterTheHistoryIsFilledToo() {
        Set<String> shared = Set.of("events#last-event");
        Set<String> both = Set.of("events#last-event", "tower-1#event");
        tracker.update(1, reading(List.of(entry(1))), new EventTracker.Recovery(shared, PAGES, null));

        // the channel the history reached is done
        assertEquals(-1, tracker.nextHistoryUnit(1, unit -> unit == 1 ? shared : Set.of(), PAGES, null));
        // the code channel of the tower was linked afterwards, so the log is read again for it
        assertEquals(1, tracker.nextHistoryUnit(1, unit -> unit == 1 ? both : Set.of(), PAGES, null));

        tracker.update(1, reading(List.of(entry(1))), new EventTracker.Recovery(both, PAGES, null));

        assertEquals(-1, tracker.nextHistoryUnit(1, unit -> unit == 1 ? both : Set.of(), PAGES, null));
    }

    /**
     * The configured number of pages limits how far back a log is read, so raising it offers entries the history
     * could not reach before. The unit is read again, and lowering the value again changes nothing.
     */
    @Test
    void morePagesRecoverTheHistoryAgain() {
        tracker.update(1, reading(List.of(entry(1))), RECOVERED);

        assertEquals(-1, tracker.nextHistoryUnit(1, unit -> unit == 1 ? LINKED : Set.of(), PAGES, null));
        assertEquals(1, tracker.nextHistoryUnit(1, unit -> unit == 1 ? LINKED : Set.of(), PAGES + 1, null));

        tracker.update(1, reading(List.of(entry(1))), new EventTracker.Recovery(LINKED, PAGES + 1, null));

        assertEquals(-1, tracker.nextHistoryUnit(1, unit -> unit == 1 ? LINKED : Set.of(), PAGES + 1, null));
        // the reading that was made reached further back than fewer pages would, so those read nothing again
        assertEquals(-1, tracker.nextHistoryUnit(1, unit -> unit == 1 ? LINKED : Set.of(), PAGES, null));
    }

    /**
     * The two limits bound one reading jointly, so what two readings reached must not be taken apart: a reading of
     * many pages that stopped at a recent start and one of few pages that was asked for an old start reach neither
     * the depth of the first nor the start of the second, and the combination of both is still owed.
     */
    @Test
    void theLimitsOfOneReadingAreNotMixedWithThoseOfAnother() {
        IntFunction<Set<String>> linked = unit -> unit == 1 ? LINKED : Set.of();
        Instant recent = Instant.parse("2026-11-01T12:00:00Z");
        Instant old = Instant.parse("2026-01-01T00:00:00Z");

        // 100 pages back to the recent start, which stops the reading long before the pages are used up
        tracker.update(1, reading(List.of(entry(1))), new EventTracker.Recovery(LINKED, 100, recent));
        // the old start reaches further back, so the unit is read again, now with the pages back at their default
        assertEquals(1, tracker.nextHistoryUnit(1, linked, PAGES, old));
        tracker.update(1, reading(List.of(entry(1))), new EventTracker.Recovery(LINKED, PAGES, old));

        // those few pages did not reach the old start, so 100 pages with it are read
        assertEquals(1, tracker.nextHistoryUnit(1, linked, 100, old));
    }

    /**
     * A channel that is linked while fewer pages are configured than an earlier reading used only sees what those
     * pages reach. Recording it as having the history of the deeper reading would never offer that one again.
     */
    @Test
    void aChannelLinkedAfterAShallowerReadingIsStillOwedTheDeeperHistory() {
        Set<String> shared = Set.of("events#last-event");
        Set<String> both = Set.of("events#last-event", "tower-1#event");
        IntFunction<Set<String>> linked = unit -> unit == 1 ? both : Set.of();

        tracker.update(1, reading(List.of(entry(1))), new EventTracker.Recovery(shared, 100, null));
        assertEquals(1, tracker.nextHistoryUnit(1, linked, PAGES, null));
        tracker.update(1, reading(List.of(entry(1))), new EventTracker.Recovery(both, PAGES, null));

        assertEquals(1, tracker.nextHistoryUnit(1, linked, 100, null));
    }

    /**
     * A channel that was not linked while the log was read deeper than before received nothing of that reading.
     * Keeping it next to the limits of that reading would claim a history it never saw, and linking it again would
     * offer nothing.
     */
    @Test
    void aChannelUnlinkedForADeeperReadingIsOwedTheHistoryAgain() {
        Set<String> shared = Set.of("events#last-event");
        Set<String> both = Set.of("events#last-event", "tower-1#event");

        // both channels received the history the default number of pages reaches
        tracker.update(1, reading(List.of(entry(1))), new EventTracker.Recovery(both, PAGES, null));
        // the code channel of the tower is unlinked, and the log is read 100 pages deep for the other one
        assertEquals(1, tracker.nextHistoryUnit(1, unit -> unit == 1 ? shared : Set.of(), 100, null));
        tracker.update(1, reading(List.of(entry(1))), new EventTracker.Recovery(shared, 100, null));

        // it is linked again, having seen only the 5 pages of the first reading
        assertEquals(1, tracker.nextHistoryUnit(1, unit -> unit == 1 ? both : Set.of(), 100, null));
    }

    @Test
    void theConfiguredNumberOfPagesLimitsAHistory() throws Exception {
        Pages pages = new Pages(page(0), page(1), page(2), page(3), page(4), page(5));

        assertEquals(2 * EventTracker.PAGE_SIZE, tracker.collect(1, 2, true, null, pages).entries().size());
        assertEquals(2, pages.requests);
    }

    /**
     * The configured start limits how far back a log is read, so that a Thing created anew does not publish the
     * entries that are already stored. It falls inside a page, so the entries past it are dropped.
     */
    @Test
    void theConfiguredStartLimitsAHistory() throws Exception {
        Pages pages = new Pages(page(0), page(1), page(2), page(3));

        List<EventRecord> entries = tracker.collect(1, PAGES, true, limit(970), pages).entries();

        // the newest entry is at minute 999, so the limit keeps 30 of the 40 entries of the two pages read
        assertEquals(30, entries.size());
        assertEquals(entry(970), entries.getLast());
        assertEquals(2, pages.requests);
    }

    /**
     * The pages cap how long the battery is busy and the start says how much history is wanted, so a recovery can
     * run out of pages before it reaches the start. It returns what it read instead of failing, and says so.
     */
    @Test
    void thePagesCapAHistoryBeforeItReachesTheStart() throws Exception {
        Pages pages = new Pages(page(0), page(1), page(2), page(3));

        // two pages reach back to minute 960, which is nowhere near the entry of minute 900 the start asks for
        List<EventRecord> entries = tracker.collect(1, 2, true, limit(900), pages).entries();

        assertEquals(2 * EventTracker.PAGE_SIZE, entries.size());
        assertEquals(entry(960), entries.getLast());
        assertEquals(2, pages.requests);
    }

    @Test
    void theStartDoesNotLimitAnOrdinaryReading() throws Exception {
        tracker.update(1, reading(List.of(entry(975))), null);
        Pages pages = new Pages(page(0), page(1), page(2));

        // an ordinary reading closes the gap to the previous entry, which the limit of a history must not shorten
        List<EventRecord> entries = tracker.collect(1, PAGES, false, limit(990), pages).entries();

        assertEquals(2 * EventTracker.PAGE_SIZE, entries.size());
    }

    /**
     * Only a start that reaches past the one a history was read with offers entries nobody published, so lowering
     * it reads the unit again while raising it changes nothing.
     */
    @Test
    void anEarlierStartRecoversTheHistoryAgain() {
        Instant read = Instant.parse("2026-11-01T12:00:00Z");
        IntFunction<Set<String>> linked = unit -> unit == 1 ? LINKED : Set.of();
        tracker.update(1, reading(List.of(entry(1))), new EventTracker.Recovery(LINKED, PAGES, read));

        assertEquals(-1, tracker.nextHistoryUnit(1, linked, PAGES, read));
        assertEquals(-1, tracker.nextHistoryUnit(1, linked, PAGES, read.plusSeconds(60)));
        assertEquals(1, tracker.nextHistoryUnit(1, linked, PAGES, read.minusSeconds(60)));
        // no limit at all reaches further back than any limit
        assertEquals(1, tracker.nextHistoryUnit(1, linked, PAGES, null));

        tracker.update(1, reading(List.of(entry(1))), new EventTracker.Recovery(LINKED, PAGES, null));

        // a reading without a limit reached the end of the log, so no start reaches past it
        assertEquals(-1, tracker.nextHistoryUnit(1, linked, PAGES, null));
        assertEquals(-1, tracker.nextHistoryUnit(1, linked, PAGES, read.minusSeconds(60)));
    }

    /**
     * The number of pages is not bounded, so a battery that stops advancing and hands out the same page again must
     * not keep a reading going. What a battery really answers past the end of its log is not documented.
     */
    @Test
    void aPageTheBatteryRepeatsEndsTheReading() throws Exception {
        Pages pages = new Pages(page(0), page(1), page(1), page(2));

        assertEquals(2 * EventTracker.PAGE_SIZE,
                tracker.collect(1, Integer.MAX_VALUE, true, null, pages).entries().size());
        assertEquals(3, pages.requests);
    }

    /**
     * A reading that did not start at the newest page says nothing about the log, so the unit keeps owing its
     * history. A reading that did start there and still holds no entry is a different matter, see
     * {@link #aHistoryWithoutEntriesIsRecoveredAllTheSame}.
     */
    @Test
    void aStaleReadingLeavesTheHistoryPending() {
        tracker.update(1, EventTracker.Reading.STALE, RECOVERED);

        assertEquals(1, tracker.nextHistoryUnit(1, unit -> unit == 1 ? LINKED : Set.of(), PAGES, null));
    }

    /**
     * A limit newer than every entry of a log leaves nothing to publish, which is what a Thing created anew with it
     * set to the newest entry that is stored reads. The unit owes nothing afterwards: treating that like a stale page
     * would select the same unit in every cycle and no other unit would ever recover its history.
     */
    @Test
    void aHistoryWithoutEntriesIsRecoveredAllTheSame() throws Exception {
        EventTracker.Limit limit = limit(1000);
        Pages pages = new Pages(page(0), page(1));

        EventTracker.Reading read = tracker.collect(EventRecord.UNIT_BMU, PAGES, true, limit, pages);

        // the newest entry is at minute 999, so the limit excludes the whole page and no older one is read
        assertTrue(read.usable());
        assertTrue(read.entries().isEmpty());
        assertEquals(1, pages.requests);

        tracker.update(EventRecord.UNIT_BMU, read, new EventTracker.Recovery(LINKED, PAGES, limit.configured()));

        assertEquals(1, tracker.nextHistoryUnit(2, ANY, PAGES, limit.configured()));
    }

    /** A log that holds no entry at all is nothing to publish and nothing to come back for either. */
    @Test
    void aUnitWithoutAnyEntryIsRecoveredToo() throws Exception {
        List<EventRecord> none = List.of();

        EventTracker.Reading read = tracker.collect(EventRecord.UNIT_BMU, PAGES, true, null, new Pages(none));

        assertTrue(read.usable());
        tracker.update(EventRecord.UNIT_BMU, read, RECOVERED);

        assertEquals(1, tracker.nextHistoryUnit(2, ANY, PAGES, null));
    }

    /**
     * The entries a limit excluded must not be published by the next reading of the unit: it remembers the newest
     * entry the battery reported although it published none of them, so that reading closes the gap to it.
     */
    @Test
    void anEntryExcludedByALimitIsNotPublishedLater() throws Exception {
        EventTracker.Limit limit = limit(1000);
        tracker.update(1, tracker.collect(1, PAGES, true, limit, new Pages(page(0), page(1))),
                new EventTracker.Recovery(LINKED, PAGES, limit.configured()));

        EventTracker.Update update = tracker.update(1, tracker.collect(1, PAGES, false, limit, new Pages(page(0))),
                null);

        assertTrue(update.history().isEmpty());
        assertTrue(update.fresh().isEmpty());
    }

    /**
     * Only one unit recovers its history per cycle; the others are read ordinarily, and their first such reading has
     * no previous entry to close the gap to, so it publishes its page as a history. The limit has to bound that too,
     * or a Thing created anew publishes a page per unit that is already stored.
     */
    @Test
    void theFirstOrdinaryReadingOfAUnitIsLimitedToo() throws Exception {
        EventTracker.Reading read = tracker.collect(2, PAGES, false, limit(990), new Pages(page(0)));

        // the newest entry is at minute 999, so the limit keeps the ten entries written after minute 990
        assertEquals(10, read.entries().size());
        assertEquals(entry(990), read.entries().getLast());
        assertEquals(10, tracker.update(2, read, null).history().size());
    }

    @Test
    void historyIsOnlyReadForAUnitThatReachesAnItem() {
        // nothing is linked yet, as while a thing is being set up
        assertEquals(-1, tracker.nextHistoryUnit(2, unit -> Set.of(), PAGES, null));

        // reading the log meanwhile does not consume the history of the unit
        tracker.update(EventRecord.UNIT_BMU, reading(List.of(entry(1))), null);
        assertEquals(-1, tracker.nextHistoryUnit(2, unit -> Set.of(), PAGES, null));

        // once an item is linked, the history is read after all
        assertEquals(EventRecord.UNIT_BMU, tracker.nextHistoryUnit(2, ANY, PAGES, null));
    }

    @Test
    void collectReadsOlderPagesUntilThePreviouslyNewestEntry() throws Exception {
        tracker.update(1, reading(page(2)), null);
        Pages pages = new Pages(page(0), page(1), page(2), page(3));

        List<EventRecord> fresh = tracker.update(1, tracker.collect(1, PAGES, false, null, pages), null).fresh();

        assertEquals(3, pages.requests);
        // the 40 entries of pages 0 and 1, oldest first
        assertEquals(2 * EventTracker.PAGE_SIZE, fresh.size());
        assertEquals(page(1).getLast(), fresh.getFirst());
        assertEquals(page(0).getFirst(), fresh.getLast());
    }

    @Test
    void collectIgnoresAPageOlderThanThePreviouslyNewestEntry() throws Exception {
        tracker.update(1, reading(page(0)), null);
        Pages pages = new Pages(page(1), page(2));

        assertFalse(tracker.collect(1, PAGES, false, null, pages).usable());
        assertEquals(1, pages.requests);
        // the tracker did not move: the newest page again reports nothing new
        assertTrue(tracker.update(1, reading(page(0)), null).fresh().isEmpty());
    }

    @Test
    void collectStopsAfterTheMaximumNumberOfPages() throws Exception {
        tracker.update(1, reading(List.of(entry(0))), null);
        Pages pages = new Pages(page(0), page(1), page(2), page(3), page(4), page(5), page(6));

        List<EventRecord> fresh = tracker.update(1, tracker.collect(1, PAGES, false, null, pages), null).fresh();

        assertEquals(PAGES, pages.requests);
        assertEquals(PAGES * EventTracker.PAGE_SIZE, fresh.size());
    }

    @Test
    void collectStopsAtTheEndOfTheLog() throws Exception {
        tracker.update(1, reading(List.of(entry(0))), null);
        Pages pages = new Pages(page(0), page(1).subList(0, 5), page(2));

        assertEquals(EventTracker.PAGE_SIZE + 5, tracker.collect(1, PAGES, false, null, pages).entries().size());
        assertEquals(2, pages.requests);
    }

    @Test
    void collectStopsWhenTheLogStartsOverWithANewerPage() throws Exception {
        tracker.update(1, reading(List.of(entry(0))), null);
        Pages pages = new Pages(page(1), page(0));

        assertEquals(page(1), tracker.collect(1, PAGES, false, null, pages).entries());
        assertEquals(2, pages.requests);
    }
}
