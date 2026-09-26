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
                () -> new FoodSecurity(Optional.empty(), 3L));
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
                Optional.of(new DailyAllocation(3L, 0L)), -1L));
    }

    @Test
    void aStreakEndingOnAFullySuppliedDayIsRefused() {
        // The contradiction that matters: a streak counts *consecutive* shortage days, so a streak
        // greater than zero and a completely fulfilled most recent day cannot both be true.
        assertThrows(IllegalArgumentException.class, () -> new FoodSecurity(
                Optional.of(new DailyAllocation(3L, 3L)), 2L));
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
                Optional.of(new DailyAllocation(4L, 0L)), Long.MAX_VALUE);
        assertThrows(ArithmeticException.class, () -> huge.afterDay(4L, 0L));
    }

    @Test
    void aFulfilledDayAfterAnEnormousStreakDoesNotOverflow() {
        FoodSecurity huge = new FoodSecurity(
                Optional.of(new DailyAllocation(4L, 0L)), Long.MAX_VALUE);
        assertEquals(0L, huge.afterDay(4L, 4L).consecutiveShortageDays());
    }

    // ----------------------------------------------------------------------------------------
    // It is a record of experience, not a health state
    // ----------------------------------------------------------------------------------------

    @Test
    void aHundredShortDaysProduceOnlyTheStreak() {
        FoodSecurity security = FoodSecurity.UNOBSERVED;
        for (int day = 0; day < 100; day++) {
            security = security.afterDay(4L, 0L);
        }
        assertEquals(100L, security.consecutiveShortageDays());
        assertEquals(FoodSecurity.Fulfillment.NONE, security.fulfillment().orElseThrow());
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
        }
    }

    @Test
    void theThreeFulfillmentsAreNamedInLowerCaseForDiagnostics() {
        assertEquals(List.of("full", "partial", "none"),
                java.util.Arrays.stream(FoodSecurity.Fulfillment.values())
                        .map(FoodSecurity.Fulfillment::description).toList());
    }
}
