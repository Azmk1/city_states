package com.citystates.simulation.household;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.citystates.simulation.household.FoodSecurity.DailyAllocation;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;

/**
 * What a household's food-security record is allowed to contain, stated as refusals.
 *
 * <p>Every rule here is arithmetic, and arithmetic rules earn their keep by being tested against the
 * value that breaks them rather than against the value that works. The refusals are half this file;
 * the arithmetic is the other.
 */
class FoodSecurityTest {

    // ----------------------------------------------------------------------------------------
    // A household that has never had a daily allocation
    // ----------------------------------------------------------------------------------------

    @Test
    void aNewHouseholdHasNeverBeenObserved() {
        assertFalse(FoodSecurity.UNOBSERVED.observed());
        assertEquals(Optional.empty(), FoodSecurity.UNOBSERVED.fulfillment());
    }

    @Test
    void anUnobservedHouseholdHasNoShortfallAndNoStreak() {
        assertEquals(0L, FoodSecurity.UNOBSERVED.shortfall());
        assertEquals(0L, FoodSecurity.UNOBSERVED.consecutiveShortageDays());
    }

    @Test
    void anUnobservedHouseholdIsNotShortYesterday() {
        // The distinction that matters: "we do not know" must not read as "we know and it was fine".
        assertFalse(FoodSecurity.UNOBSERVED.shortYesterday());
    }

    @Test
    void aStreakCannotExistWithoutADayToEndItOn() {
        // A streak with no most recent day describes a run of shortage days that never happened.
        assertThrows(IllegalArgumentException.class,
                () -> new FoodSecurity(Optional.empty(), 3L, Optional.empty()));
    }

    // ----------------------------------------------------------------------------------------
    // The three fulfillments, and what counts as a shortage
    // ----------------------------------------------------------------------------------------

    @Test
    void fullMeansExactlyWhatWasDemanded() {
        DailyAllocation day = new DailyAllocation(4L, 4L);
        assertEquals(FoodSecurity.Fulfillment.FULL, day.fulfillment());
        assertEquals(0L, day.shortfall());
        assertFalse(day.shortage());
    }

    @Test
    void partialMeansSomeButNotAll() {
        DailyAllocation day = new DailyAllocation(6L, 4L);
        assertEquals(FoodSecurity.Fulfillment.PARTIAL, day.fulfillment());
        assertEquals(2L, day.shortfall());
        assertTrue(day.shortage());
    }

    @Test
    void noneMeansNothingAtAll() {
        DailyAllocation day = new DailyAllocation(6L, 0L);
        assertEquals(FoodSecurity.Fulfillment.NONE, day.fulfillment());
        assertEquals(6L, day.shortfall());
        assertTrue(day.shortage());
    }

    @Test
    void aZeroDemandDayIsFullRatherThanNone() {
        // The rule that is most likely to be "fixed" by accident. A household that wants nothing
        // received everything it asked for, and NONE means "asked and got nothing", not "has none".
        DailyAllocation day = new DailyAllocation(0L, 0L);
        assertEquals(FoodSecurity.Fulfillment.FULL, day.fulfillment());
        assertFalse(day.shortage());
    }

    // ----------------------------------------------------------------------------------------
    // Impossible persisted states
    // ----------------------------------------------------------------------------------------

    @Test
    void anAllocationAboveTheDemandIsRefused() {
        assertThrows(IllegalArgumentException.class, () -> new DailyAllocation(3L, 4L));
    }

    @Test
    void aNegativeDemandIsRefused() {
        assertThrows(IllegalArgumentException.class, () -> new DailyAllocation(-1L, 0L));
    }

    @Test
    void aNegativeAllocationIsRefused() {
        assertThrows(IllegalArgumentException.class, () -> new DailyAllocation(3L, -1L));
    }

    @Test
    void aNegativeStreakIsRefused() {
        assertThrows(IllegalArgumentException.class, () -> new FoodSecurity(
                Optional.of(new DailyAllocation(3L, 0L)), -1L, Optional.empty()));
    }

    @Test
    void aStreakEndingOnAFullySuppliedDayIsRefused() {
        // The contradiction that matters: a streak counts *consecutive* shortage days, so a streak
        // greater than zero and a completely fulfilled most recent day cannot both be true.
        assertThrows(IllegalArgumentException.class, () -> new FoodSecurity(
                Optional.of(new DailyAllocation(3L, 3L)), 2L, Optional.empty()));
    }

    // ----------------------------------------------------------------------------------------
    // The update rule
    // ----------------------------------------------------------------------------------------

    @Test
    void aFirstFullySuppliedDayRecordsThePairAndNoStreak() {
        FoodSecurity security = FoodSecurity.UNOBSERVED.afterDay(4L, 4L);
        assertTrue(security.observed());
        assertEquals(4L, security.lastDay().orElseThrow().demand());
        assertEquals(4L, security.lastDay().orElseThrow().allocated());
        assertEquals(0L, security.consecutiveShortageDays());
    }

    @Test
    void aFirstPartialDayRecordsTheExactPairAndAStreakOfOne() {
        FoodSecurity security = FoodSecurity.UNOBSERVED.afterDay(6L, 4L);
        assertEquals(6L, security.lastDay().orElseThrow().demand());
        assertEquals(4L, security.lastDay().orElseThrow().allocated());
        assertEquals(2L, security.shortfall());
        assertEquals(1L, security.consecutiveShortageDays());
    }

    @Test
    void aFirstZeroAllocationIsAlsoAStreakOfOne() {
        FoodSecurity security = FoodSecurity.UNOBSERVED.afterDay(3L, 0L);
        assertEquals(FoodSecurity.Fulfillment.NONE,
                security.fulfillment().orElseThrow());
        assertEquals(1L, security.consecutiveShortageDays());
    }

    @Test
    void consecutiveShortageIncrementsOncePerDay() {
        FoodSecurity security = FoodSecurity.UNOBSERVED;
        for (int day = 1; day <= 5; day++) {
            security = security.afterDay(4L, 2L);
            assertEquals(day, security.consecutiveShortageDays());
        }
    }

    @Test
    void partialThenNoneContinuesTheSameStreak() {
        // Severity is not compressed into the streak: the streak says "short", and the stored pair
        // says how short. A household going from half-fed to nothing is not "more" short, it is the
        // same kind of short with a different number attached.
        FoodSecurity security = FoodSecurity.UNOBSERVED.afterDay(6L, 4L).afterDay(6L, 0L);
        assertEquals(2L, security.consecutiveShortageDays());
        assertEquals(FoodSecurity.Fulfillment.NONE, security.fulfillment().orElseThrow());
    }

    @Test
    void noneThenPartialContinuesTheSameStreak() {
        FoodSecurity security = FoodSecurity.UNOBSERVED.afterDay(6L, 0L).afterDay(6L, 4L);
        assertEquals(2L, security.consecutiveShortageDays());
        assertEquals(FoodSecurity.Fulfillment.PARTIAL, security.fulfillment().orElseThrow());
        assertEquals(2L, security.shortfall());
    }

    @Test
    void aFullySuppliedDemandedDayResetsTheStreak() {
        FoodSecurity security = FoodSecurity.UNOBSERVED
                .afterDay(4L, 1L).afterDay(4L, 2L).afterDay(4L, 4L);
        assertEquals(0L, security.consecutiveShortageDays());
        assertTrue(security.observed());
    }

    @Test
    void aZeroDemandDayRecordsZeroZeroAndClearsTheStreak() {
        // Every member has died. The household wants nothing, so it is not going without, and the
        // streak it was carrying is about a demand that no longer exists.
        FoodSecurity security = FoodSecurity.UNOBSERVED.afterDay(4L, 1L).afterDay(0L, 0L);
        assertEquals(0L, security.lastDay().orElseThrow().demand());
        assertEquals(0L, security.lastDay().orElseThrow().allocated());
        assertEquals(0L, security.consecutiveShortageDays());
        assertEquals(FoodSecurity.Fulfillment.FULL, security.fulfillment().orElseThrow());
    }

    @Test
    void anUnchangedDayReturnsTheSameInstance() {
        // Two consecutive fully supplied days of the same size carry the same information, so the
        // record is not rebuilt and the world is not dirtied for nothing.
        FoodSecurity first = FoodSecurity.UNOBSERVED.afterDay(4L, 4L);
        assertSame(first, first.afterDay(4L, 4L));
    }

    @Test
    void aStreakOverflowIsRefusedRatherThanWrapped() {
        // A streak at the top of the range would wrap to a negative number that the constructor
        // would reject anyway; refusing at the arithmetic is the first line and this is the second.
        FoodSecurity huge = new FoodSecurity(
                Optional.of(new DailyAllocation(4L, 0L)), Long.MAX_VALUE, Optional.empty());
        assertThrows(ArithmeticException.class, () -> huge.afterDay(4L, 0L));
    }

    @Test
    void aFulfilledDayAfterAnEnormousStreakDoesNotOverflow() {
        FoodSecurity huge = new FoodSecurity(
                Optional.of(new DailyAllocation(4L, 0L)), Long.MAX_VALUE, Optional.empty());
        assertEquals(0L, huge.afterDay(4L, 4L).consecutiveShortageDays());
    }

    // ----------------------------------------------------------------------------------------
    // The current shortage episode: cumulative demand and cumulative allocation
    // ----------------------------------------------------------------------------------------

    @Test
    void aFirstShortageDayCreatesAOneDayEpisodeWithTheExactValues() {
        FoodSecurity security = FoodSecurity.UNOBSERVED.afterDay(6L, 4L);
        assertTrue(security.inShortageEpisode());
        assertTrue(security.episodeSeverityKnown());
        assertEquals(6L, security.episodeDemand());
        assertEquals(4L, security.episodeAllocated());
        assertEquals(2L, security.episodeShortfall());
    }

    @Test
    void consecutivePartialDaysAccumulateBothTotals() {
        FoodSecurity security = FoodSecurity.UNOBSERVED;
        for (int day = 0; day < 5; day++) {
            security = security.afterDay(6L, 4L);
        }
        assertEquals(5L, security.consecutiveShortageDays());
        assertEquals(30L, security.episodeDemand());
        assertEquals(20L, security.episodeAllocated());
        assertEquals(10L, security.episodeShortfall());
    }

    @Test
    void partialThenNoneAccumulatesBothDays() {
        FoodSecurity security = FoodSecurity.UNOBSERVED.afterDay(6L, 4L).afterDay(6L, 0L);
        assertEquals(2L, security.consecutiveShortageDays());
        assertEquals(12L, security.episodeDemand());
        assertEquals(4L, security.episodeAllocated());
    }

    @Test
    void noneThenPartialAccumulatesBothDays() {
        FoodSecurity security = FoodSecurity.UNOBSERVED.afterDay(6L, 0L).afterDay(6L, 4L);
        assertEquals(2L, security.consecutiveShortageDays());
        assertEquals(12L, security.episodeDemand());
        assertEquals(4L, security.episodeAllocated());
    }

    @Test
    void anEpisodeAccumulatesTheDaysActualValuesAndNotABaseline() {
        // The point of storing the two totals rather than a shortfall: demand changes when people
        // are born and die, and a household that was fed differently on different days must not be
        // described as though every day of the episode had been like any other.
        FoodSecurity security = FoodSecurity.UNOBSERVED
                .afterDay(2L, 1L)   // two members, half fed
                .afterDay(4L, 0L)   // four members, nothing at all
                .afterDay(6L, 5L);  // six members, most of it
        assertEquals(3L, security.consecutiveShortageDays());
        assertEquals(12L, security.episodeDemand());
        assertEquals(6L, security.episodeAllocated());
        assertEquals(6L, security.episodeShortfall());
    }

    @Test
    void aFullySuppliedDayResetsTheStreakAndTheEpisode() {
        FoodSecurity security = FoodSecurity.UNOBSERVED
                .afterDay(4L, 1L).afterDay(4L, 2L).afterDay(4L, 4L);
        assertEquals(0L, security.consecutiveShortageDays());
        assertFalse(security.inShortageEpisode());
        assertEquals(Optional.empty(), security.shortageEpisode());
        assertEquals(0L, security.episodeDemand());
        assertEquals(0L, security.episodeAllocated());
        assertEquals(0L, security.episodeShortfall());
    }

    @Test
    void aZeroDemandDayResetsTheStreakAndTheEpisode() {
        FoodSecurity security = FoodSecurity.UNOBSERVED.afterDay(4L, 1L).afterDay(0L, 0L);
        assertEquals(0L, security.consecutiveShortageDays());
        assertEquals(Optional.empty(), security.shortageEpisode());
        assertEquals(0L, security.episodeDemand());
    }

    @Test
    void anEndedEpisodeIsNotKeptAsHistory() {
        // A household that is short, then fed, then short again has two episodes and the record
        // describes the second one only. The first is not a lifetime total and not an archive.
        FoodSecurity security = FoodSecurity.UNOBSERVED
                .afterDay(4L, 0L).afterDay(4L, 4L).afterDay(4L, 2L);
        assertEquals(1L, security.consecutiveShortageDays());
        assertEquals(4L, security.episodeDemand());
        assertEquals(2L, security.episodeAllocated());
    }

    @Test
    void theShortfallAndTheRatioAreDerivedFromTheStoredIntegers() {
        // Two episodes that are each ten units short, and are not the same event.
        FoodSecurity severe = FoodSecurity.UNOBSERVED.afterDay(2L, 1L).afterDay(2L, 1L);
        FoodSecurity mild = FoodSecurity.UNOBSERVED.afterDay(20L, 19L).afterDay(20L, 19L);
        assertEquals(severe.episodeShortfall(), mild.episodeShortfall());
        assertEquals(2L, severe.episodeShortfall());
        assertEquals(0.5d, severe.episodeFulfillmentRatio(), 1.0e-9d);
        assertEquals(0.95d, mild.episodeFulfillmentRatio(), 1.0e-9d);
    }

    @Test
    void anEpisodeDemandOverflowIsRefusedBeforeAnythingChanges() {
        // Overflow has to be refused by the arithmetic rather than wrapped into a negative that the
        // constructor would then reject with a misleading complaint, and the refusal has to happen
        // before a record is handed back so a caller cannot commit half an update.
        FoodSecurity nearTheTop = new FoodSecurity(
                Optional.of(new DailyAllocation(4L, 0L)), 2L,
                Optional.of(new FoodSecurity.ShortageEpisode(Long.MAX_VALUE - 1L, 0L)));
        assertThrows(ArithmeticException.class, () -> nearTheTop.afterDay(4L, 0L));
        // The refused record is untouched, so the refusal cost the household nothing.
        assertEquals(Long.MAX_VALUE - 1L, nearTheTop.episodeDemand());
    }

    @Test
    void anEpisodeAllocationOverflowIsRefusedToo() {
        FoodSecurity nearTheTop = new FoodSecurity(
                Optional.of(new DailyAllocation(4L, 2L)), 2L,
                Optional.of(new FoodSecurity.ShortageEpisode(Long.MAX_VALUE, Long.MAX_VALUE - 1L)));
        assertThrows(ArithmeticException.class, () -> nearTheTop.afterDay(4L, 2L));
        assertEquals(Long.MAX_VALUE - 1L, nearTheTop.episodeAllocated());
    }

    @Test
    void anEpisodeRecordedBesideNoStreakIsRefused() {
        // The contradiction the schema can now express: totals for an episode nobody is having.
        assertThrows(IllegalArgumentException.class, () -> new FoodSecurity(
                Optional.of(new DailyAllocation(4L, 4L)), 0L,
                Optional.of(new FoodSecurity.ShortageEpisode(8L, 4L))));
    }

    @Test
    void aFullySuppliedEpisodeIsRefused() {
        assertThrows(IllegalArgumentException.class, () -> new FoodSecurity.ShortageEpisode(8L, 8L));
        assertThrows(IllegalArgumentException.class, () -> new FoodSecurity.ShortageEpisode(8L, 9L));
    }

    @Test
    void aNegativeEpisodeTotalIsRefused() {
        assertThrows(IllegalArgumentException.class, () -> new FoodSecurity.ShortageEpisode(-1L, 0L));
        assertThrows(IllegalArgumentException.class, () -> new FoodSecurity.ShortageEpisode(8L, -1L));
    }

    // ----------------------------------------------------------------------------------------
    // A shortage carried over from a file that never recorded how deep it was
    // ----------------------------------------------------------------------------------------

    @Test
    void aLegacyStreakKeepsItsKnownDaysAndAdmitsItDoesNotKnowTheEpisode() {
        // Exactly what a schema 19 household looks like once loaded: the last day and the streak are
        // real and kept, and the cumulative totals are absent because they were never written.
        FoodSecurity legacy = new FoodSecurity(Optional.of(new DailyAllocation(4L, 2L)), 5L,
                Optional.empty());
        assertTrue(legacy.inShortageEpisode());
        assertFalse(legacy.episodeSeverityKnown());
        assertEquals(5L, legacy.consecutiveShortageDays());
        assertEquals(4L, legacy.lastDay().orElseThrow().demand());
    }

    @Test
    void anUnknownEpisodeStaysUnknownWhileTheStreakContinues() {
        // Accumulating today's day into an episode whose earlier days were never recorded would
        // produce a total that reads as the whole episode and is a total of only what was seen
        // since the load. So the totals stay absent and the streak keeps its honest count.
        FoodSecurity legacy = new FoodSecurity(Optional.of(new DailyAllocation(4L, 2L)), 5L,
                Optional.empty());
        FoodSecurity next = legacy.afterDay(6L, 3L);
        assertEquals(6L, next.consecutiveShortageDays());
        assertTrue(next.inShortageEpisode());
        assertFalse(next.episodeSeverityKnown());
        assertEquals(Optional.empty(), next.shortageEpisode());
        assertEquals(6L, next.lastDay().orElseThrow().demand());
    }

    @Test
    void anEndedUnknownEpisodeIsFollowedByAFullyKnownOne() {
        // The honest representation has a cost — a migrated household's episode is not reconstructable
        // — and this is where the cost ends. Once a day ends the episode, the next one is known from
        // its first day, because there is no earlier portion left to be missing.
        FoodSecurity legacy = new FoodSecurity(Optional.of(new DailyAllocation(4L, 2L)), 5L,
                Optional.empty());
        FoodSecurity afterReset = legacy.afterDay(4L, 4L).afterDay(4L, 2L);
        assertEquals(1L, afterReset.consecutiveShortageDays());
        assertTrue(afterReset.episodeSeverityKnown());
        assertEquals(4L, afterReset.episodeDemand());
        assertEquals(2L, afterReset.episodeAllocated());
    }

    @Test
    void anUnobservedHouseholdHasNoEpisodeToReport() {
        assertFalse(FoodSecurity.UNOBSERVED.inShortageEpisode());
        assertFalse(FoodSecurity.UNOBSERVED.episodeSeverityKnown());
        assertEquals(0.0d, FoodSecurity.UNOBSERVED.episodeFulfillmentRatio(), 1.0e-9d);
    }

    // ----------------------------------------------------------------------------------------
    // It is a record of experience, not a health state
    // ----------------------------------------------------------------------------------------

    @Test
    void aHundredShortDaysProduceOnlyTheStreakAndTheTwoTotals() {
        FoodSecurity security = FoodSecurity.UNOBSERVED;
        for (int day = 0; day < 100; day++) {
            security = security.afterDay(4L, 0L);
        }
        assertEquals(100L, security.consecutiveShortageDays());
        assertEquals(400L, security.episodeDemand());
        assertEquals(0L, security.episodeAllocated());
        assertEquals(FoodSecurity.Fulfillment.NONE, security.fulfillment().orElseThrow());
    }

    @Test
    void anEpisodeOfAHundredDaysWithNothingDeliveredHasNoConsequenceOfItsOwn() {
        // The deliberately unrealistic case, stated as a test: a household fed nothing for a hundred
        // days reaches exactly one new piece of state, and asking about it in every way available
        // changes none of it. What such an episode should mean is a decision no code has made.
        FoodSecurity security = FoodSecurity.UNOBSERVED;
        for (int day = 0; day < 100; day++) {
            security = security.afterDay(6L, 0L);
        }
        FoodSecurity before = security;
        assertTrue(security.inShortageEpisode());
        assertTrue(security.episodeSeverityKnown());
        assertEquals(600L, security.episodeDemand());
        assertEquals(0L, security.episodeAllocated());
        for (int read = 0; read < 3; read++) {
            assertEquals(100L, security.consecutiveShortageDays());
            assertEquals(600L, security.episodeShortfall());
            assertEquals(0.0d, security.episodeFulfillmentRatio(), 1.0e-9d);
        }
        assertSame(before, security);
    }

    @Test
    void aStreakSurvivesBeingReadRepeatedlyWithoutChanging() {
        // Reading the record is not a way to advance it. A diagnostic asking the same question twice
        // must not extend a household's shortage by a day, so nothing here mutates.
        FoodSecurity security = FoodSecurity.UNOBSERVED.afterDay(4L, 0L);
        for (int read = 0; read < 5; read++) {
            assertEquals(1L, security.consecutiveShortageDays());
            assertEquals(4L, security.shortfall());
            assertTrue(security.shortYesterday());
            assertEquals(4L, security.episodeDemand());
            assertEquals(0L, security.episodeAllocated());
        }
    }

    @Test
    void theThreeFulfillmentsAreNamedInLowerCaseForDiagnostics() {
        assertEquals(List.of("full", "partial", "none"),
                java.util.Arrays.stream(FoodSecurity.Fulfillment.values())
                        .map(FoodSecurity.Fulfillment::description).toList());
    }
}
