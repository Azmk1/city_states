package com.citystates.simulation.settlement;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.citystates.simulation.SimulationContext;
import com.citystates.simulation.SimulationRandom;
import com.citystates.simulation.SimulationTime;
import com.citystates.simulation.Subsystem;
import com.citystates.simulation.WorldPosition;
import com.citystates.simulation.WorldSimulation;
import com.citystates.simulation.WorldView;
import com.citystates.simulation.building.BuildingType;
import com.citystates.simulation.building.Buildings;
import com.citystates.simulation.household.FoodSecurity;
import com.citystates.simulation.household.FoodSecurity.DailyAllocation;
import com.citystates.simulation.household.FoodSecurity.Fulfillment;
import com.citystates.simulation.household.Household;
import com.citystates.simulation.household.HouseholdId;
import com.citystates.simulation.household.Households;
import com.citystates.simulation.history.WorldHistory;
import com.citystates.simulation.person.Occupation;
import com.citystates.simulation.person.Person;
import com.citystates.simulation.person.PersonId;
import com.citystates.simulation.person.Persons;
import com.citystates.simulation.person.WorkRoutineSubsystem;
import com.citystates.simulation.resource.ResourceKind;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;

/**
 * A household remembering what it was given, across days and across restarts.
 *
 * <p>The world here is a {@link WorldView} that throws from both of its methods, so nothing in this
 * file can be quietly reading a clock, inspecting a chunk or loading one.
 *
 * <p>The rule this file exists to protect is narrow and worth stating plainly: a shortage is
 * <i>recorded</i>, and nothing at all <i>follows</i> from it. Much of what follows is testing that
 * absence — that a household can sit at {@code NONE} for a hundred days with no change to anyone's
 * life, because a consequence of hunger is a decision about people that has not been made.
 */
class HouseholdFoodSecurityTest {

    private static final long SEED = 0xF005EC_01L;
    private static final WorldPosition ANCHOR = WorldPosition.overworld(64, -32);
    private static final long DAY = SimulationTime.TICKS_PER_DAY;

    private static final WorldView UNREADABLE_WORLD = new WorldView() {
        @Override
        public long worldGameTime() {
            throw new AssertionError("food security must not read the Minecraft clock");
        }

        @Override
        public boolean isChunkLoaded(int chunkX, int chunkZ) {
            throw new AssertionError("food security must not inspect or load chunks");
        }
    };

    // ----------------------------------------------------------------------------------------
    // A household that has not lived through a day yet
    // ----------------------------------------------------------------------------------------

    @Test
    void aFreshlyCreatedHouseholdHasNoFoodSecurityObservation() {
        WorldSimulation world = world(1);
        Household household = household(world, 1, 3);

        assertFalse(world.foodSecurityOf(household.id()).observed());
        assertEquals(Optional.empty(), world.foodSecurityOf(household.id()).fulfillment());
    }

    @Test
    void aHouseholdBecomesObservedOnlyAfterItsFirstDailyBoundary() {
        WorldSimulation world = world(1);
        Household household = household(world, 1, 3);
        stock(world, 10L);

        tickOneDay(world);

        assertRecorded(world, household, 3L, 3L, 0L);
    }

    // ----------------------------------------------------------------------------------------
    // The four ways a first day can go
    // ----------------------------------------------------------------------------------------

    @Test
    void aFirstFullySuppliedDayRecordsThePairAndStreakZero() {
        WorldSimulation world = world(1);
        Household household = household(world, 1, 4);
        stock(world, 10L);

        tickOneDay(world);

        assertRecorded(world, household, 4L, 4L, 0L);
    }

    @Test
    void aFirstPartialDayRecordsTheExactPairAndStreakOne() {
        WorldSimulation world = world(1);
        Household household = household(world, 1, 6);
        stock(world, 4L);

        tickOneDay(world);

        assertRecorded(world, household, 6L, 4L, 1L);
    }

    @Test
    void aFirstZeroAllocationIsAlsoStreakOne() {
        WorldSimulation world = world(1);
        Household household = household(world, 1, 3);

        tickOneDay(world);

        assertRecorded(world, household, 3L, 0L, 1L);
    }

    @Test
    void aHouseholdWithNoLivingMembersRecordsZeroZeroAndStreakZero() {
        // The world creates living people, so start from a household and kill its only member. A
        // household that wants nothing is not going without: this is the rule most likely to be
        // "fixed" by accident later, and it is a reset rather than an increment.
        WorldSimulation world = world(1);
        Household household = household(world, 1, 1);
        stock(world, 10L);
        killAll(world, household);

        tickOneDay(world);

        assertRecorded(world, household, 0L, 0L, 0L);
    }

    // ----------------------------------------------------------------------------------------
    // Consecutive shortage across boundaries
    // ----------------------------------------------------------------------------------------

    @Test
    void consecutiveShortageIncrementsExactlyOncePerBoundary() {
        WorldSimulation world = world(1);
        Household household = household(world, 1, 4);

        for (int day = 1; day <= 4; day++) {
            tickOneDay(world);
            assertEquals(day, world.foodSecurityOf(household.id()).consecutiveShortageDays(),
                    "after " + day + " day(s)");
        }
    }

    @Test
    void partialThenNoneContinuesTheSameStreak() {
        WorldSimulation world = world(1);
        Household household = household(world, 1, 4);
        // Two of four the first day, then nothing at all the second — the store is empty by then,
        // so no second stocking is needed. The streak says "short" and the stored pair says how
        // short; the two are not collapsed into one number.
        stock(world, 2L);
        tickOneDay(world);
        assertRecorded(world, household, 4L, 2L, 1L);

        tickOneDay(world);
        assertRecorded(world, household, 4L, 0L, 2L);
    }

    @Test
    void noneThenPartialContinuesTheSameStreak() {
        WorldSimulation world = world(1);
        Household household = household(world, 1, 4);
        tickOneDay(world);
        assertRecorded(world, household, 4L, 0L, 1L);

        stock(world, 2L);
        tickOneDay(world);
        assertRecorded(world, household, 4L, 2L, 2L);
    }

    @Test
    void aFullySuppliedDemandedDayResetsTheStreakToZero() {
        WorldSimulation world = world(1);
        Household household = household(world, 1, 4);
        tickOneDay(world);
        tickOneDay(world);
        assertEquals(2L, world.foodSecurityOf(household.id()).consecutiveShortageDays());

        stock(world, 10L);
        tickOneDay(world);

        assertRecorded(world, household, 4L, 4L, 0L);
    }

    @Test
    void aZeroDemandDayClearsAStreakTheHouseholdWasCarrying() {
        // Everyone dies after a short day. The household still exists, still holds its members as
        // permanent records, and now wants nothing — so the streak is about a demand that is gone.
        WorldSimulation world = world(1);
        Household household = household(world, 1, 4);
        tickOneDay(world);
        assertEquals(1L, world.foodSecurityOf(household.id()).consecutiveShortageDays());

        killAll(world, household);
        tickOneDay(world);

        assertRecorded(world, household, 0L, 0L, 0L);
    }

    // ----------------------------------------------------------------------------------------
    // The cumulative shortage episode, across boundaries
    // ----------------------------------------------------------------------------------------

    @Test
    void aFirstShortageDayCreatesAKnownOneDayEpisode() {
        WorldSimulation world = world(1);
        Household household = household(world, 1, 4);

        tickOneDay(world);

        FoodSecurity security = world.foodSecurityOf(household.id());
        assertTrue(security.inShortageEpisode());
        assertTrue(security.episodeSeverityKnown());
        assertEquals(4L, security.episodeDemand());
        assertEquals(0L, security.episodeAllocated());
        assertEquals(4L, security.episodeShortfall());
    }

    @Test
    void consecutiveBoundariesAccumulateTheActualDaysNotABaseline() {
        WorldSimulation world = world(1);
        Household household = household(world, 1, 4);
        stock(world, 2L);
        tickOneDay(world);
        assertEquals(2L, world.foodSecurityOf(household.id()).episodeAllocated());

        stock(world, 3L);
        tickOneDay(world);

        FoodSecurity security = world.foodSecurityOf(household.id());
        assertEquals(2L, security.consecutiveShortageDays());
        assertEquals(8L, security.episodeDemand());
        assertEquals(5L, security.episodeAllocated());
        assertEquals(3L, security.episodeShortfall());
    }

    @Test
    void aMembershipChangeKeepsEarlierTotalsAndSizesOnlyTheDaysAfterIt() {
        // A member arrives on the second day. The first day was a household of four and stays
        // exactly that in the totals; the second is a household of five and is counted as one.
        // Retroactively restating the first day as a five-member day would invent a shortage the
        // allocation system never priced.
        WorldSimulation world = world(1);
        Household household = household(world, 1, 4);
        stock(world, 2L);
        tickOneDay(world);
        assertEquals(4L, world.foodSecurityOf(household.id()).episodeDemand());

        Person person = world.createPerson("Late", household.settlementId());
        world.addHouseholdMember(household.id(), person.id());
        stock(world, 3L);
        tickOneDay(world);

        FoodSecurity security = world.foodSecurityOf(household.id());
        assertEquals(2L, security.consecutiveShortageDays());
        assertEquals(9L, security.episodeDemand(), "four demanded on day one, five on day two");
        assertEquals(5L, security.episodeAllocated());
    }

    @Test
    void aDeathKeepsEarlierTotalsAndSizesOnlyTheDaysAfterIt() {
        // The mirror of the arrival case, and the rule that matters: a death changes what the
        // household wants from tomorrow and rewrites nothing about what it wanted yesterday.
        WorldSimulation world = world(1);
        Household household = household(world, 1, 3);
        stock(world, 1L);
        tickOneDay(world);
        assertEquals(3L, world.foodSecurityOf(household.id()).episodeDemand());

        world.recordLogicalDeath(household.members().get(0));
        stock(world, 1L);
        tickOneDay(world);

        FoodSecurity security = world.foodSecurityOf(household.id());
        assertEquals(2L, security.consecutiveShortageDays());
        assertEquals(5L, security.episodeDemand(), "three demanded on day one, two on day two");
        assertEquals(2L, security.episodeAllocated());
    }

    @Test
    void aFullDayClearsTheEpisodeAndTheNextShortageStartsFromZero() {
        WorldSimulation world = world(1);
        Household household = household(world, 1, 4);
        stock(world, 2L);
        tickOneDay(world);
        stock(world, 2L);
        tickOneDay(world);
        assertEquals(8L, world.foodSecurityOf(household.id()).episodeDemand());

        // Exactly four, so the store is empty afterwards and the next day is short again.
        stock(world, 4L);
        tickOneDay(world);
        FoodSecurity afterReset = world.foodSecurityOf(household.id());
        assertEquals(0L, afterReset.consecutiveShortageDays());
        assertEquals(Optional.empty(), afterReset.shortageEpisode());
        assertEquals(0L, afterReset.episodeDemand());

        // And the next episode is known from its first day, because there is no earlier portion
        // left to be missing.
        tickOneDay(world);
        assertTrue(world.foodSecurityOf(household.id()).episodeSeverityKnown());
    }

    @Test
    void oneBoundaryAddsExactlyOneDayToTheEpisode() {
        // Two accumulation passes on one boundary would double a household's episode the way it
        // would double its streak. The episode is asserted rather than the streak because a doubled
        // episode is the larger error.
        WorldSimulation world = world(1);
        Household household = household(world, 1, 4);
        tickOneDay(world);
        assertEquals(4L, world.foodSecurityOf(household.id()).episodeDemand());

        for (int tick = 1; tick < DAY; tick++) {
            world.tick();
        }

        assertEquals(4L, world.foodSecurityOf(household.id()).episodeDemand(),
                "only the boundary adds a day, so the totals are the same after a full day");
        tickOneDay(world);
        assertEquals(8L, world.foodSecurityOf(household.id()).episodeDemand());
    }

    // ----------------------------------------------------------------------------------------
    // The record is the allocation, not a second opinion about it
    // ----------------------------------------------------------------------------------------

    @Test
    void theRecordedAllocationsSumToExactlyWhatTheLedgerPaid() {
        WorldSimulation world = world(1);
        household(world, 1, 4);
        household(world, 1, 4);
        household(world, 1, 2);
        stock(world, 7L);

        long before = world.resourceQuantity(SettlementId.of(1L), ResourceKind.FOOD);
        tickOneDay(world);
        long debited = before - world.resourceQuantity(SettlementId.of(1L), ResourceKind.FOOD);

        long recorded = 0L;
        for (Household household : world.households().all()) {
            recorded += world.foodSecurityOf(household.id()).lastDay().orElseThrow().allocated();
        }

        assertEquals(7L, debited, "the whole store was spent");
        assertEquals(debited, recorded,
                "what the households remember is what the ledger paid, unit for unit");
    }

    @Test
    void twoHouseholdsUnderOneShortageRecordTheirOwnExactShares() {
        // Five units, four and four demanded. Both floors are 2 and both remainders are 2 — a clean
        // two-way tie — so the tie-break on ascending HouseholdId is what decides, and it has to be
        // visible in what each household remembers rather than only in the total.
        WorldSimulation world = world(1);
        Household first = household(world, 1, 4);
        Household second = household(world, 1, 4);
        stock(world, 5L);

        tickOneDay(world);

        HouseholdId lower = first.id().value() < second.id().value() ? first.id() : second.id();
        HouseholdId higher = lower.equals(first.id()) ? second.id() : first.id();
        assertEquals(3L, world.foodSecurityOf(lower).lastDay().orElseThrow().allocated());
        assertEquals(2L, world.foodSecurityOf(higher).lastDay().orElseThrow().allocated());
        assertEquals(0L, world.resourceQuantity(SettlementId.of(1L), ResourceKind.FOOD));
    }

    @Test
    void oneBoundaryIncrementsEachHouseholdAtMostOnce() {
        // Two consumption passes on one boundary would advance every streak twice. Only the streak
        // would notice, which is why it is the thing asserted.
        WorldSimulation world = world(1);
        Household household = household(world, 1, 4);

        tickOneDay(world);

        assertEquals(1L, world.foodSecurityOf(household.id()).consecutiveShortageDays());
        assertEquals(1L, world.foodAllocationOf(SettlementId.of(1L)).households().stream()
                .filter(share -> share.demand() == 4L && share.allocated() == 0L).count(),
                "the next pass would allocate the same shape again, so a second pass today would"
                        + " have been visible as a second allocation of the same zero");
    }

    @Test
    void anOrdinaryTickRecordsNothing() {
        WorldSimulation world = world(1);
        Household household = household(world, 1, 4);

        for (int tick = 1; tick < DAY; tick++) {
            world.tick();
        }

        assertFalse(world.foodSecurityOf(household.id()).observed(),
                "a household must not accrue food-security experience on ordinary ticks");
    }

    @Test
    void noHistoryFactIsRecordedForOrdinaryEating() {
        WorldSimulation world = world(1);
        household(world, 1, 4);
        long before = world.history().all().size();

        for (int day = 0; day < 5; day++) {
            tickOneDay(world);
        }

        assertEquals(5L, world.foodSecurityOf(world.households().ids().get(0))
                .consecutiveShortageDays(), "five shortage days really did happen");
        assertEquals(before, world.history().all().size(),
                "and none of them is an event the world remembers");
    }

    // ----------------------------------------------------------------------------------------
    // Persistence
    // ----------------------------------------------------------------------------------------

    @Test
    void saveAndReloadPreservesThePairAndTheStreakExactly() {
        WorldSimulation world = world(1);
        Household household = household(world, 1, 6);
        stock(world, 4L);
        tickOneDay(world);
        // Restocked so the second day is partial again, which is the state worth round-tripping:
        // a nonzero streak ending on a partly supplied day is the case a save file can get wrong
        // by resetting one of the three fields.
        stock(world, 3L);
        tickOneDay(world);
        FoodSecurity before = world.foodSecurityOf(household.id());
        assertEquals(2L, before.consecutiveShortageDays());
        assertEquals(3L, before.lastDay().orElseThrow().allocated());

        FoodSecurity after = reloaded(world).foodSecurityOf(household.id());

        assertEquals(before, after);
        assertEquals(2L, after.consecutiveShortageDays());
        assertEquals(6L, after.lastDay().orElseThrow().demand());
        assertEquals(3L, after.lastDay().orElseThrow().allocated());
        assertEquals(3L, after.shortfall());
        // The episode is a fourth and fifth stored number, and a reload that reset or recomputed
        // either of them would leave a household's record disagreeing with itself.
        assertTrue(after.episodeSeverityKnown());
        assertEquals(12L, after.episodeDemand());
        assertEquals(7L, after.episodeAllocated());
        assertEquals(5L, after.episodeShortfall());
    }

    @Test
    void anUnobservedHouseholdStaysUnobservedAcrossAReload() {
        WorldSimulation world = world(1);
        Household household = household(world, 1, 3);

        assertFalse(reloaded(world).foodSecurityOf(household.id()).observed(),
                "a reload must not invent yesterday's demand or allocation from the current ledger");
    }

    @Test
    void aMidDayRestartDoesNotAdvanceTheStreak() {
        WorldSimulation world = world(1);
        Household household = household(world, 1, 4);
        tickOneDay(world);
        assertEquals(1L, world.foodSecurityOf(household.id()).consecutiveShortageDays());

        for (int tick = 0; tick < DAY / 2; tick++) {
            world.tick();
        }
        WorldSimulation restarted = reloaded(world);
        for (int tick = 0; tick < DAY; tick++) {
            restarted.tick();
        }

        assertEquals(2L, restarted.foodSecurityOf(household.id()).consecutiveShortageDays(),
                "the day before the restart was consumed once; only the day after it counts as new");
        assertEquals(8L, restarted.foodSecurityOf(household.id()).episodeDemand(),
                "and the episode gains exactly one day, not a second copy of the day it restarted in");
    }

    // ----------------------------------------------------------------------------------------
    // Membership, death and independence from everything else
    // ----------------------------------------------------------------------------------------

    @Test
    void aDeathReducesFutureDemandAndRewritesNothing() {
        WorldSimulation world = world(1);
        Household household = household(world, 1, 3);
        stock(world, 10L);
        tickOneDay(world);
        assertRecorded(world, household, 3L, 3L, 0L);

        world.recordLogicalDeath(household.members().get(0));
        tickOneDay(world);

        // Tomorrow's demand is two. Yesterday's 3/3 is still exactly what it was.
        assertRecorded(world, household, 2L, 2L, 0L);
        assertEquals(3, world.households().find(household.id()).orElseThrow().members().size(),
                "a dead member stays a member forever");
    }

    @Test
    void aNewMemberAffectsOnlyTheNextPass() {
        WorldSimulation world = world(1);
        Household household = household(world, 1, 2);
        stock(world, 10L);
        tickOneDay(world);
        assertRecorded(world, household, 2L, 2L, 0L);

        Person person = world.createPerson("Late", household.settlementId());
        world.addHouseholdMember(household.id(), person.id());
        tickOneDay(world);

        assertRecorded(world, household, 3L, 3L, 0L);
    }

    @Test
    void occupationDoesNotChangeWhatAHouseholdIsShortOf() {
        // No production pass runs, so the workers cannot harvest; the only thing that could change
        // these numbers is the demand or the recording rule.
        WorldSimulation world = world(1, List.of(
                new PopulationSubsystem(), new WorkRoutineSubsystem(),
                new HouseholdConsumptionSubsystem()));
        Household household = household(world, 1, 4);
        var building = world.createBuilding(BuildingType.HALL, SettlementId.of(1L), ANCHOR, 64);
        world.assignHouseholdHome(household.id(), building.id());
        world.assignOccupation(household.members().get(0), Occupation.laborer(building.id()));
        world.assignOccupation(household.members().get(1), Occupation.craftsman());
        world.materializePerson(household.members().get(1));
        world.placePersonAtWork(household.members().get(0));
        stock(world, 1L);

        tickOneDay(world);

        assertRecorded(world, household, 4L, 1L, 1L);
    }

    @Test
    void twoSettlementsRecordTheirOwnShortagesIndependently() {
        WorldSimulation world = world(2);
        Household poor = household(world, 1, 4);
        Household rich = household(world, 2, 4);
        stock(world, 1L, 10L);

        tickOneDay(world);

        assertRecorded(world, poor, 4L, 1L, 1L);
        assertRecorded(world, rich, 4L, 4L, 0L);
    }

    // ----------------------------------------------------------------------------------------
    // What a shortage does: nothing
    // ----------------------------------------------------------------------------------------

    @Test
    void aHundredShortDaysChangeNobody() {
        // The deliberately unrealistic test. A household at NONE for a hundred consecutive days is
        // still alive, still employed, still counted, and the world is no smaller. If this ever
        // fails, something has started deciding what a shortage means without saying so.
        //
        // A paired fed world is the comparison that makes the claim falsifiable. The population
        // subsystem moves a settlement's population on its own terms, so asserting a number here
        // would be asserting that births stopped, which is a different claim and the wrong one.
        WorldSimulation starved = world(1);
        WorldSimulation fed = world(1);
        Household household = household(starved, 1, 4);
        household(fed, 1, 4);
        stock(fed, 10_000L);
        long factsBefore = starved.history().all().size();

        for (int day = 0; day < 100; day++) {
            tickOneDay(starved);
            tickOneDay(fed);
        }

        FoodSecurity security = starved.foodSecurityOf(household.id());
        assertEquals(100L, security.consecutiveShortageDays());
        assertEquals(Fulfillment.NONE, security.fulfillment().orElseThrow());
        // The new state is the only thing the hundred days added: four hundred demanded, none
        // delivered, and no decision taken about either.
        assertEquals(400L, security.episodeDemand());
        assertEquals(0L, security.episodeAllocated());

        for (PersonId member : household.members()) {
            assertTrue(starved.persons().find(member).orElseThrow().alive(),
                    "nobody dies of a shortage yet, and that is deliberate");
        }
        assertEquals(4, starved.persons().all().size(), "nobody is born and nobody dies");
        assertEquals(starved.settlements().find(SettlementId.of(1L)).orElseThrow().population(),
                fed.settlements().find(SettlementId.of(1L)).orElseThrow().population(),
                "a settlement's population is the same whether or not it can feed itself");
        assertEquals(factsBefore, starved.history().all().size(),
                "ordinary daily eating is a state change, not an event worth remembering");
    }

    @Test
    void aFullyFedHouseholdAndAStarvingOneDifferInNothingButTheRecord() {
        // The strongest form of the same claim: two identical worlds, one of them starved, and
        // nothing outside the food-security record can tell them apart.
        WorldSimulation fed = world(1);
        WorldSimulation starved = world(1);
        household(fed, 1, 4);
        household(starved, 1, 4);
        stock(fed, 10L);

        for (int day = 0; day < 20; day++) {
            tickOneDay(fed);
            tickOneDay(starved);
        }

        assertNotEquals(foodSecuritySummary(fed), foodSecuritySummary(starved),
                "the records must differ, or the starvation was not recorded at all");
        assertEquals(fed.persons().all().stream().map(Person::alive).toList(),
                starved.persons().all().stream().map(Person::alive).toList());
        assertEquals(fed.settlements().find(SettlementId.of(1L)).orElseThrow().population(),
                starved.settlements().find(SettlementId.of(1L)).orElseThrow().population());
        assertEquals(fed.persons().all().stream().map(Person::alive).toList(),
                List.of(true, true, true, true));
    }

    @Test
    void determinismGivesTwoIdenticalWorldsTheSameExperience() {
        WorldSimulation first = world(1);
        WorldSimulation second = world(1);
        household(first, 1, 5);
        household(first, 1, 3);
        household(second, 1, 5);
        household(second, 1, 3);
        stock(first, 6L);
        stock(second, 6L);

        for (int day = 0; day < 5; day++) {
            tickOneDay(first);
            tickOneDay(second);
        }

        assertEquals(foodSecuritySummary(first), foodSecuritySummary(second));
    }

    @Test
    void householdInsertionOrderDoesNotChangeTheExperience() {
        // The same households added in the opposite order must reach the same answers. If a hash
        // table decided who ate, these two worlds would disagree somewhere in the five days.
        WorldSimulation forward = world(1);
        WorldSimulation reverse = world(1);
        household(forward, 1, 4);
        household(forward, 1, 3);
        household(reverse, 1, 3);
        household(reverse, 1, 4);
        stock(forward, 5L);
        stock(reverse, 5L);

        for (int day = 0; day < 5; day++) {
            tickOneDay(forward);
            tickOneDay(reverse);
        }

        assertEquals(sortedExperience(forward), sortedExperience(reverse),
                "which household got which share is a function of the households, not of the order"
                        + " they happened to be created in");
    }

    // ----------------------------------------------------------------------------------------
    // Batch atomicity and equivalence
    // ----------------------------------------------------------------------------------------

    @Test
    void aRefusedBatchLeavesEveryHouseholdUntouched() {
        Households households = threeHouseholds();
        List<FoodSecurity> before = securityOf(households);

        // The second result allocates above its own demand, so the first must not be applied
        // either: half a world having eaten yesterday is not a world the model can describe.
        assertThrows(IllegalArgumentException.class, () -> households.recordDailyFoodResults(List.of(
                new Households.DailyFoodResult(households.ids().get(0), 4L, 1L),
                new Households.DailyFoodResult(households.ids().get(1), 2L, 5L))));

        assertEquals(before, securityOf(households));
    }

    @Test
    void anUnknownHouseholdRefusesTheWholeBatch() {
        Households households = threeHouseholds();
        List<FoodSecurity> before = securityOf(households);

        assertThrows(IllegalArgumentException.class, () -> households.recordDailyFoodResults(List.of(
                new Households.DailyFoodResult(HouseholdId.of(999L), 4L, 1L))));

        assertEquals(before, securityOf(households));
    }

    @Test
    void theBatchEqualsTheSameResultsAppliedOneAtATime() {
        Households batched = threeHouseholds();
        Households singly = threeHouseholds();
        HouseholdId first = batched.ids().get(0);
        HouseholdId second = batched.ids().get(1);
        HouseholdId third = batched.ids().get(2);

        batched.recordDailyFoodResults(List.of(
                new Households.DailyFoodResult(first, 4L, 1L),
                new Households.DailyFoodResult(second, 2L, 0L),
                new Households.DailyFoodResult(third, 3L, 3L)));
        singly.recordDailyFoodResult(new Households.DailyFoodResult(first, 4L, 1L));
        singly.recordDailyFoodResult(new Households.DailyFoodResult(second, 2L, 0L));
        singly.recordDailyFoodResult(new Households.DailyFoodResult(third, 3L, 3L));

        assertEquals(securityOf(singly), securityOf(batched));
    }

    @Test
    void aSecondDailyPassThroughTheBatchAlsoAppliesTheStreakRuleOnce() {
        // The batch and the single record go through the same afterDay rule, so running the same
        // batch twice is two days, not four: this is the property that makes the two paths
        // interchangeable and lets a caller use either.
        Households households = threeHouseholds();
        List<Households.DailyFoodResult> results = List.of(
                new Households.DailyFoodResult(households.ids().get(0), 4L, 1L),
                new Households.DailyFoodResult(households.ids().get(1), 2L, 0L),
                new Households.DailyFoodResult(households.ids().get(2), 3L, 3L));

        households.recordDailyFoodResults(results);
        List<FoodSecurity> afterOneDay = securityOf(households);
        households.recordDailyFoodResults(results);

        assertEquals(List.of(1L, 1L, 0L), afterOneDay.stream()
                .map(FoodSecurity::consecutiveShortageDays).toList());
        assertEquals(List.of(2L, 2L, 0L), securityOf(households).stream()
                .map(FoodSecurity::consecutiveShortageDays).toList());
    }

    @Test
    void twoResultsForOneHouseholdAreRefused() {
        Households households = threeHouseholds();
        HouseholdId id = households.ids().get(0);
        List<FoodSecurity> before = securityOf(households);

        // Applying the streak rule twice in one day would invent a shortage day nobody allocated.
        assertThrows(IllegalArgumentException.class, () -> households.recordDailyFoodResults(List.of(
                new Households.DailyFoodResult(id, 4L, 1L),
                new Households.DailyFoodResult(id, 4L, 1L))));

        assertEquals(before, securityOf(households));
    }

    @Test
    void anUntouchedHouseholdKeepsItsIdentityAndTheCreationOrder() {
        Households households = threeHouseholds();
        List<Household> before = households.all();

        households.recordDailyFoodResults(List.of(
                new Households.DailyFoodResult(before.get(1).id(), 4L, 1L)));

        assertEquals(before.get(0), households.all().get(0), "untouched keeps its identity");
        assertEquals(before.get(2), households.all().get(2), "untouched keeps its identity");
        assertNotEquals(before.get(1), households.all().get(1), "the written one is a new record");
        assertEquals(before.stream().map(Household::id).toList(),
                households.all().stream().map(Household::id).toList(),
                "and the creation order is neither rebuilt from the index nor disturbed");
    }

    @Test
    void anEmptyBatchIsANoOp() {
        Households households = threeHouseholds();
        List<Household> before = households.all();

        households.recordDailyFoodResults(List.of());

        assertEquals(before, households.all());
    }

    // ----------------------------------------------------------------------------------------
    // Helpers
    // ----------------------------------------------------------------------------------------

    private static void assertRecorded(WorldSimulation world, Household household,
            long demand, long allocated, long streak) {
        FoodSecurity security = world.foodSecurityOf(household.id());
        assertTrue(security.observed(), "the household should have completed a daily allocation");
        assertEquals(demand, security.lastDay().orElseThrow().demand(), "recorded demand");
        assertEquals(allocated, security.lastDay().orElseThrow().allocated(), "recorded allocation");
        assertEquals(demand - allocated, security.shortfall(), "derived shortfall");
        assertEquals(streak, security.consecutiveShortageDays(), "shortage streak");
    }

    private static List<FoodSecurity> securityOf(WorldSimulation world) {
        return world.households().all().stream().map(Household::foodSecurity).toList();
    }

    private static List<FoodSecurity> securityOf(Households households) {
        return households.all().stream().map(Household::foodSecurity).toList();
    }

    /** The records as one comparable string, so a failure names a day rather than an object. */
    private static String foodSecuritySummary(WorldSimulation world) {
        StringBuilder summary = new StringBuilder();
        for (Household household : world.households().all()) {
            DailyAllocation day = world.foodSecurityOf(household.id()).lastDay().orElseThrow();
            summary.append(day.demand()).append('/').append(day.allocated())
                    .append('/').append(world.foodSecurityOf(household.id())
                            .consecutiveShortageDays())
                    .append('/').append(world.foodSecurityOf(household.id()).episodeDemand())
                    .append('/').append(world.foodSecurityOf(household.id()).episodeAllocated())
                    .append(' ');
        }
        return summary.toString().trim();
    }

    /** The same records without their ids, for comparing worlds whose households differ by order. */
    private static List<String> sortedExperience(WorldSimulation world) {
        return world.households().all().stream()
                .map(household -> world.foodSecurityOf(household.id()))
                .map(security -> security.lastDay().orElseThrow().demand() + ":"
                        + security.lastDay().orElseThrow().allocated() + ":"
                        + security.consecutiveShortageDays() + ":"
                        + security.episodeDemand() + ":"
                        + security.episodeAllocated())
                .sorted()
                .toList();
    }

    private static Households threeHouseholds() {
        Households households = Households.empty();
        households.create(SettlementId.of(1L));
        households.create(SettlementId.of(1L));
        households.create(SettlementId.of(1L));
        return households;
    }

    private static WorldSimulation world(int settlements) {
        return world(settlements, dailySubsystems());
    }

    private static WorldSimulation world(int settlements, List<Subsystem> subsystems) {
        WorldSimulation world = new WorldSimulation(
                new SimulationContext(SimulationTime.ZERO, UNREADABLE_WORLD, Settlements.empty(),
                        WorldHistory.empty(), new SimulationRandom(SEED), Persons.empty(),
                        Buildings.empty(), Households.empty()),
                subsystems);
        for (int index = 1; index <= settlements; index++) {
            world.foundSettlement("S" + index,
                    WorldPosition.overworld(index % 4_096, index / 4_096));
        }
        return world;
    }

    /** One household in one settlement, with {@code memberCount} living members. */
    private static Household household(WorldSimulation world, int settlement, int memberCount) {
        // Every "with" operation on a household returns a new record, so the reference has to be
        // carried forward or the helper hands back a household that has already been superseded.
        Household household = world.createHousehold(SettlementId.of(settlement));
        for (int index = 0; index < memberCount; index++) {
            Person person = world.createPerson("H" + settlement + "-" + index + "-"
                    + household.id().value(), SettlementId.of(settlement));
            household = world.addHouseholdMember(household.id(), person.id());
        }
        return household;
    }

    private static void killAll(WorldSimulation world, Household household) {
        for (PersonId member : new ArrayList<>(household.members())) {
            world.recordLogicalDeath(member);
        }
    }

    /** The same starting food in each settlement, in order. */
    private static void stock(WorldSimulation world, long... amounts) {
        for (int index = 0; index < amounts.length; index++) {
            world.creditResource(SettlementId.of(index + 1L), ResourceKind.FOOD, amounts[index]);
        }
    }

    /** A world rebuilt from persisted records, which is the whole of a load. */
    private static WorldSimulation reloaded(WorldSimulation world) {
        return new WorldSimulation(new SimulationContext(SimulationTime.of(world.tickCount()),
                UNREADABLE_WORLD, Settlements.restore(world.settlements().all()),
                WorldHistory.restore(world.history().all()), new SimulationRandom(SEED),
                Persons.restore(world.persons().all()),
                Buildings.restore(world.buildings().all()),
                Households.restore(world.households().all())), dailySubsystems());
    }

    private static List<Subsystem> dailySubsystems() {
        return List.of(
                new PopulationSubsystem(), new WorkRoutineSubsystem(),
                new FoodProductionSubsystem(), new HouseholdConsumptionSubsystem());
    }

    /** Runs the world up to a day boundary and across it. */
    private static void tickOneDay(WorldSimulation world) {
        for (int tick = 0; tick < DAY; tick++) {
            world.tick();
        }
    }
}
