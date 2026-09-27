package com.citystates.simulation.settlement;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.citystates.simulation.SimulationContext;
import com.citystates.simulation.SimulationRandom;
import com.citystates.simulation.SimulationTime;
import com.citystates.simulation.Subsystem;
import com.citystates.simulation.WorldPosition;
import com.citystates.simulation.WorldSimulation;
import com.citystates.simulation.WorldView;
import com.citystates.simulation.building.Buildings;
import com.citystates.simulation.household.FoodSecurity;
import com.citystates.simulation.household.FoodSecurity.DailyAllocation;
import com.citystates.simulation.household.FoodSecurity.ShortageEpisode;
import com.citystates.simulation.household.Household;
import com.citystates.simulation.household.HouseholdId;
import com.citystates.simulation.household.Households;
import com.citystates.simulation.history.WorldHistory;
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
 * What a settlement's food-stress view counts, and what it refuses to claim.
 *
 * <p>The world here is a {@link WorldView} that throws from both of its methods, so nothing in this
 * file can be quietly reading a clock, inspecting a chunk or loading one. The view under test is a
 * pure derivation from canonical household state: most of this file is the membership rule and the
 * refusals, and the rest is the claim that deriving it changes nothing.
 */
class SettlementFoodStressTest {

    private static final long SEED = 0x57E55_01L;
    private static final WorldPosition ANCHOR = WorldPosition.overworld(64, -32);
    private static final long DAY = SimulationTime.TICKS_PER_DAY;

    private static final WorldView UNREADABLE_WORLD = new WorldView() {
        @Override
        public long worldGameTime() {
            throw new AssertionError("food stress must not read the Minecraft clock");
        }

        @Override
        public boolean isChunkLoaded(int chunkX, int chunkZ) {
            throw new AssertionError("food stress must not inspect or load chunks");
        }
    };

    // ----------------------------------------------------------------------------------------
    // The zero cases: no households, no observation, no demand, no shortage
    // ----------------------------------------------------------------------------------------

    @Test
    void aSettlementWithNoHouseholdsHasZeroStress() {
        WorldSimulation world = world(1);

        SettlementFoodStress stress = world.foodStressOf(SettlementId.of(1L));

        assertEquals(0L, stress.households());
        assertEquals(0L, stress.shortHouseholds());
        assertEquals(0L, stress.affectedPeople());
        assertFalse(stress.anyShortage());
        assertEquals(Optional.empty(), stress.knownEpisode());
        assertTrue(stress.shortHouseholdIds().isEmpty());
    }

    @Test
    void anUnknownSettlementAnswersAnEmptyViewRatherThanThrowing() {
        WorldSimulation world = world(1);

        SettlementFoodStress stress = world.foodStressOf(SettlementId.of(99L));

        assertEquals(0L, stress.households());
        assertFalse(stress.anyShortage());
    }

    @Test
    void unobservedHouseholdsAreCountedButAreNotShort() {
        WorldSimulation world = world(1);
        household(world, 1, 3);

        SettlementFoodStress stress = world.foodStressOf(SettlementId.of(1L));

        assertEquals(1L, stress.households());
        assertEquals(0L, stress.shortHouseholds());
        assertEquals(0L, stress.affectedPeople());
        assertEquals(0L, stress.currentDemand());
        assertEquals(0L, stress.currentAllocated());
    }

    @Test
    void fullySuppliedHouseholdsAreNotShort() {
        WorldSimulation world = world(1);
        household(world, 1, 3);
        stock(world, 10L);
        tickOneDay(world);

        SettlementFoodStress stress = world.foodStressOf(SettlementId.of(1L));

        assertEquals(1L, stress.households());
        assertEquals(0L, stress.shortHouseholds());
        assertEquals(3L, stress.currentDemand());
        assertEquals(3L, stress.currentAllocated());
        assertEquals(0L, stress.currentShortfall());
        assertFalse(stress.anyShortage());
    }

    @Test
    void zeroDemandHouseholdsAreNotShortAndDoNotCreateHardship() {
        WorldSimulation world = world(1);
        household(world, 1, 2);
        killAll(world, world.households().find(HouseholdId.of(1L)).orElseThrow());
        tickOneDay(world);

        SettlementFoodStress stress = world.foodStressOf(SettlementId.of(1L));

        assertEquals(1L, stress.households());
        assertEquals(0L, stress.shortHouseholds());
        assertEquals(0L, stress.affectedPeople());
        assertEquals(0L, stress.currentDemand());
    }

    // ----------------------------------------------------------------------------------------
    // The membership rule
    // ----------------------------------------------------------------------------------------

    @Test
    void oneShortHouseholdIsCountedExactlyOnce() {
        WorldSimulation world = world(1);
        household(world, 1, 4);
        stock(world, 2L);
        tickOneDay(world);

        SettlementFoodStress stress = world.foodStressOf(SettlementId.of(1L));

        assertEquals(1L, stress.households());
        assertEquals(1L, stress.shortHouseholds());
        assertTrue(stress.anyShortage());
        assertEquals(List.of(HouseholdId.of(1L)), stress.shortHouseholdIds());
    }

    @Test
    void partialAndNoneHouseholdsBothCountAsShort() {
        WorldSimulation world = world(1);
        Household none = household(world, 1, 1);
        Household partial = household(world, 1, 4);
        stock(world, 1L);
        tickOneDay(world);
        // Demand 5, one unit available: the proportional floors are 0 and 0, and the leftover unit
        // goes to the larger household's larger remainder. So household 1 received nothing at all
        // and household 2 received some of what it asked for — the two shortage kinds on one day.
        assertEquals(0L, world.foodSecurityOf(none.id()).lastDay().orElseThrow().allocated());
        assertEquals(1L, world.foodSecurityOf(partial.id()).lastDay().orElseThrow().allocated());

        SettlementFoodStress stress = world.foodStressOf(SettlementId.of(1L));

        assertEquals(2L, stress.shortHouseholds());
        assertEquals(5L, stress.affectedPeople());
        assertEquals(5L, stress.currentDemand());
        assertEquals(1L, stress.currentAllocated());
        assertEquals(4L, stress.currentShortfall());
    }

    @Test
    void aZeroDemandHouseholdBesideAShortOneDoesNotDiluteTheCount() {
        WorldSimulation world = world(1);
        household(world, 1, 2);
        household(world, 1, 2);
        stock(world, 1L);
        tickOneDay(world);
        killAll(world, world.households().find(HouseholdId.of(2L)).orElseThrow());
        tickOneDay(world);

        SettlementFoodStress stress = world.foodStressOf(SettlementId.of(1L));

        // Household 1 has been short twice and is still short; household 2 wants nothing any more,
        // which is a reset rather than a hardship, and it is counted in neither column of the
        // shortage. Its absence must not make the surviving shortage look smaller or larger.
        assertEquals(2L, stress.households());
        assertEquals(1L, stress.shortHouseholds());
        assertEquals(2L, stress.affectedPeople());
        assertEquals(2L, stress.currentDemand());
        assertEquals(0L, stress.currentAllocated());
        assertEquals(2L, stress.currentShortfall());
    }

    @Test
    void aFullDayRemovesTheHouseholdFromTheSettlementShortageOnTheNextView() {
        WorldSimulation world = world(1);
        household(world, 1, 4);
        stock(world, 2L);
        tickOneDay(world);
        assertTrue(world.foodStressOf(SettlementId.of(1L)).anyShortage());

        stock(world, 10L);
        tickOneDay(world);

        SettlementFoodStress stress = world.foodStressOf(SettlementId.of(1L));
        assertFalse(stress.anyShortage(), "fed yesterday is not short today");
        assertEquals(0L, stress.shortHouseholds());
        assertEquals(0L, stress.affectedPeople());
        assertEquals(0L, stress.longestShortageStreak());
    }

    // ----------------------------------------------------------------------------------------
    // Affected people
    // ----------------------------------------------------------------------------------------

    @Test
    void deadMembersAreNeverAffectedLivingPeople() {
        WorldSimulation world = world(1);
        Household household = household(world, 1, 4);
        stock(world, 2L);
        tickOneDay(world);
        assertTrue(world.foodStressOf(SettlementId.of(1L)).anyShortage());

        world.recordLogicalDeath(household.members().get(0));
        world.recordLogicalDeath(household.members().get(1));

        SettlementFoodStress stress = world.foodStressOf(SettlementId.of(1L));
        // Still short: the last day and the streak are history that stands. But two of the four
        // members are dead, and the dead do not eat.
        assertEquals(1L, stress.shortHouseholds());
        assertEquals(2L, stress.affectedPeople());
    }

    @Test
    void affectedPeopleMeansLivingMembersOfShortHouseholdsAndNotPeopleWhoWentWithout() {
        // Four members, two units delivered. The allocation never decided which two members ate and
        // which did not, so the view must not claim it: affectedPeople is four, the household's
        // living membership, and it is deliberately NOT the shortfall of two. This test pins the
        // distinction the record's javadoc states.
        WorldSimulation world = world(1);
        household(world, 1, 4);
        stock(world, 2L);
        tickOneDay(world);

        SettlementFoodStress stress = world.foodStressOf(SettlementId.of(1L));

        assertEquals(4L, stress.affectedPeople());
        assertEquals(2L, stress.currentShortfall(),
                "the shortfall is two units, and neither number is the other");
    }

    // ----------------------------------------------------------------------------------------
    // Aggregation
    // ----------------------------------------------------------------------------------------

    @Test
    void multipleHouseholdsAggregateCurrentDemandAndAllocationExactly() {
        WorldSimulation world = world(1);
        household(world, 1, 3);
        household(world, 1, 2);
        household(world, 1, 1);
        stock(world, 3L);
        tickOneDay(world);
        // 6 demanded, 3 delivered, split by largest remainder with id tie-breaks: 2/1/0 across
        // households 1/2/3, which the household tests already pin. What matters here is the sums.
        SettlementFoodStress stress = world.foodStressOf(SettlementId.of(1L));

        assertEquals(6L, stress.currentDemand());
        assertEquals(3L, stress.currentAllocated());
        assertEquals(3L, stress.currentShortfall());
        assertEquals(stress.currentDemand() - stress.currentAllocated(), stress.currentShortfall());
        assertEquals(3L, stress.shortHouseholds());
        assertEquals(6L, stress.affectedPeople());
    }

    @Test
    void multipleSettlementsNeverMix() {
        WorldSimulation world = world(2);
        household(world, 1, 2);
        household(world, 2, 2);
        stock(world, 4L);
        tickOneDay(world);
        // Settlement 1 is fully fed from its four units; settlement 2 has nothing and is short.

        SettlementFoodStress first = world.foodStressOf(SettlementId.of(1L));
        SettlementFoodStress second = world.foodStressOf(SettlementId.of(2L));

        assertEquals(SettlementId.of(1L), first.settlementId());
        assertEquals(1L, first.households());
        assertEquals(0L, first.shortHouseholds());
        assertEquals(2L, first.currentAllocated());
        assertEquals(1L, second.households());
        assertEquals(1L, second.shortHouseholds());
        assertEquals(0L, second.currentAllocated());
        assertEquals(2L, second.affectedPeople());
    }

    @Test
    void theLongestStreakIsTheLongestAndNotTheAverage() {
        WorldSimulation world = world(1);
        household(world, 1, 2);
        household(world, 1, 2);
        // Both short for two days: the store is empty and nothing is produced.
        tickOneDay(world);
        tickOneDay(world);
        // Household 2's members all die, so on the third day it wants nothing and records 0/0 — a
        // reset rather than a third short day. Household 1 keeps its episode and reaches three.
        killAll(world, world.households().find(HouseholdId.of(2L)).orElseThrow());
        tickOneDay(world);

        SettlementFoodStress stress = world.foodStressOf(SettlementId.of(1L));
        assertEquals(1L, stress.shortHouseholds());
        assertEquals(3L, stress.longestShortageStreak(), "the surviving episode, whole");
        assertEquals(0L, stress.unknownEpisodeHouseholds());
        assertTrue(stress.knownEpisode().isPresent());
    }

    // ----------------------------------------------------------------------------------------
    // Known and unknown episode severity
    // ----------------------------------------------------------------------------------------

    @Test
    void aKnownEpisodeContributesToTheKnownTotals() {
        WorldSimulation world = world(1);
        household(world, 1, 4);
        stock(world, 2L);
        tickOneDay(world);
        stock(world, 2L);
        tickOneDay(world);

        SettlementFoodStress stress = world.foodStressOf(SettlementId.of(1L));
        assertEquals(1L, stress.shortHouseholds());
        assertEquals(0L, stress.unknownEpisodeHouseholds());
        assertTrue(stress.knownEpisode().isPresent());
        SettlementFoodStress.EpisodeTotals totals = stress.knownEpisode().orElseThrow();
        assertEquals(1L, totals.households());
        assertEquals(8L, totals.demand());
        assertEquals(4L, totals.allocated());
        assertEquals(4L, totals.shortfall());
        assertEquals(0.5d, totals.fulfillmentRatio(), 1.0e-9d);
    }

    @Test
    void twoKnownEpisodesSumBothHouseholds() {
        WorldSimulation world = world(1);
        household(world, 1, 2);
        household(world, 1, 2);
        stock(world, 2L);
        tickOneDay(world);

        SettlementFoodStress stress = world.foodStressOf(SettlementId.of(1L));
        SettlementFoodStress.EpisodeTotals totals = stress.knownEpisode().orElseThrow();
        assertEquals(2L, totals.households());
        assertEquals(4L, totals.demand());
        assertEquals(2L, totals.allocated());
        assertEquals(0.5d, totals.fulfillmentRatio(), 1.0e-9d);
    }

    @Test
    void anUnknownLegacyEpisodeCountsAsShortAndNotAsKnownSeverity() {
        // A household restored from a pre-episode save: real streak, real last day, no totals. It
        // must be counted as short — the streak is truthful — and its depth must be reported as
        // unknown rather than read as zero.
        WorldSimulation world = world(1);
        Household household = household(world, 1, 3);
        WorldSimulation loaded = withLegacyShortage(world, household.id(), 9L);

        SettlementFoodStress stress = loaded.foodStressOf(SettlementId.of(1L));

        assertEquals(1L, stress.households());
        assertEquals(1L, stress.shortHouseholds());
        assertTrue(stress.anyShortage());
        assertEquals(1L, stress.unknownEpisodeHouseholds());
        assertEquals(Optional.empty(), stress.knownEpisode());
        assertEquals(9L, stress.longestShortageStreak());
        assertEquals(3L, stress.affectedPeople());
    }

    @Test
    void mixedKnownAndUnknownEpisodesNeverFabricateAWholeSettlementTotal() {
        WorldSimulation world = world(1);
        Household known = household(world, 1, 2);
        Household legacy = household(world, 1, 2);
        stock(world, 1L);
        tickOneDay(world);
        WorldSimulation loaded = withLegacyShortage(world, legacy.id(), 5L);

        SettlementFoodStress stress = loaded.foodStressOf(SettlementId.of(1L));

        assertEquals(2L, stress.shortHouseholds());
        assertEquals(1L, stress.unknownEpisodeHouseholds());
        assertTrue(stress.knownEpisode().isPresent());
        SettlementFoodStress.EpisodeTotals totals = stress.knownEpisode().orElseThrow();
        // The totals cover ONE household, and say so. A settlement-wide 2/4 ratio over two short
        // households — one of unknown depth — would present a partial sum as a whole.
        assertEquals(1L, totals.households());
        assertEquals(2L, totals.demand());
        assertEquals(1L, totals.allocated());
        assertEquals(4L, stress.affectedPeople(), "both households' living members");
        assertEquals(5L, stress.longestShortageStreak(),
                "the legacy streak is the longer one and is still the truth");
    }

    @Test
    void theOnlyEpisodeRatioTheTypeOffersNamesWhatItCovers() throws Exception {
        // A structural guard, not a stylistic one: the outer type must not grow a fulfillment ratio,
        // because in the presence of unknown episodes such a ratio would be a fabrication wearing a
        // method name. The nested totals may have one, because they name their own coverage.
        assertThrows(NoSuchMethodException.class,
                () -> SettlementFoodStress.class.getMethod("fulfillmentRatio"));
        assertThrows(NoSuchMethodException.class,
                () -> SettlementFoodStress.class.getMethod("stressScore"));
        assertThrows(NoSuchMethodException.class,
                () -> SettlementFoodStress.class.getMethod("severity"));
        assertEquals(double.class, SettlementFoodStress.EpisodeTotals.class
                .getMethod("fulfillmentRatio").getReturnType());
    }

    // ----------------------------------------------------------------------------------------
    // Determinism
    // ----------------------------------------------------------------------------------------

    @Test
    void shuffledRestoreOrderGivesAnIdenticalResult() {
        WorldSimulation forward = world(1);
        household(forward, 1, 2);
        household(forward, 1, 4);
        household(forward, 1, 1);
        stock(forward, 2L);
        tickOneDay(forward);

        List<Household> reversed = new ArrayList<>(forward.households().all().stream().toList());
        java.util.Collections.reverse(reversed);
        WorldSimulation backward = new WorldSimulation(new SimulationContext(
                SimulationTime.of(forward.tickCount()), UNREADABLE_WORLD,
                com.citystates.simulation.settlement.Settlements.restore(forward.settlements().all()),
                WorldHistory.restore(forward.history().all()), new SimulationRandom(SEED),
                Persons.restore(forward.persons().all()), Buildings.restore(forward.buildings().all()),
                Households.restore(reversed)), dailySubsystems());

        SettlementFoodStress a = forward.foodStressOf(SettlementId.of(1L));
        SettlementFoodStress b = backward.foodStressOf(SettlementId.of(1L));

        assertEquals(a, b, "the view is a function of the households, not of their order");
        assertEquals(List.of(HouseholdId.of(1L), HouseholdId.of(2L), HouseholdId.of(3L)),
                b.shortHouseholdIds(), "the drill-down is ascending by id from either world");
    }

    @Test
    void saveAndReloadGivesAnIdenticalDerivedResult() {
        WorldSimulation world = world(1);
        household(world, 1, 3);
        household(world, 1, 2);
        stock(world, 2L);
        tickOneDay(world);
        SettlementFoodStress before = world.foodStressOf(SettlementId.of(1L));

        SettlementFoodStress after = reloaded(world).foodStressOf(SettlementId.of(1L));

        assertEquals(before, after);
    }

    @Test
    void derivingTheViewChangesNothing() {
        WorldSimulation world = world(1);
        household(world, 1, 3);
        household(world, 1, 2);
        stock(world, 2L);
        tickOneDay(world);
        List<Household> householdsBefore = world.households().all();
        long factsBefore = world.history().all().size();
        List<Boolean> aliveBefore = world.persons().all().stream().map(Person::alive).toList();
        long populationBefore =
                world.settlements().find(SettlementId.of(1L)).orElseThrow().population();

        for (int read = 0; read < 5; read++) {
            world.foodStressOf(SettlementId.of(1L));
        }

        assertEquals(householdsBefore, world.households().all(), "no household record is rewritten");
        assertEquals(factsBefore, world.history().all().size(),
                "a derivation is not an event worth remembering");
        assertEquals(aliveBefore, world.persons().all().stream().map(Person::alive).toList());
        assertEquals(populationBefore,
                world.settlements().find(SettlementId.of(1L)).orElseThrow().population());
    }

    // ----------------------------------------------------------------------------------------
    // What the constructor refuses
    // ----------------------------------------------------------------------------------------

    @Test
    void aViewWhoseShortCountExceedsItsHouseholdsIsRefused() {
        assertThrows(IllegalArgumentException.class, () -> new SettlementFoodStress(
                SettlementId.of(1L), 2L, 3L, 0L, 0L, 0L, 0L, 0L, Optional.empty(), 0L, List.of()));
    }

    @Test
    void aViewWhoseShortfallDisagreesWithItsOwnPairIsRefused() {
        assertThrows(IllegalArgumentException.class, () -> new SettlementFoodStress(
                SettlementId.of(1L), 1L, 1L, 1L, 6L, 4L, 1L, 1L, Optional.empty(), 0L,
                List.of(HouseholdId.of(1L))));
    }

    @Test
    void aViewWhoseShortHouseholdsDoNotSplitIntoKnownAndUnknownIsRefused() {
        // One short household, one unknown, but no known totals: the household is counted twice.
        assertThrows(IllegalArgumentException.class, () -> new SettlementFoodStress(
                SettlementId.of(1L), 1L, 1L, 1L, 6L, 4L, 2L, 1L,
                Optional.of(new SettlementFoodStress.EpisodeTotals(2L, 8L, 4L)), 0L,
                List.of(HouseholdId.of(1L))));
        // And the other direction: a short household that is neither known nor unknown.
        assertThrows(IllegalArgumentException.class, () -> new SettlementFoodStress(
                SettlementId.of(1L), 1L, 1L, 1L, 6L, 4L, 2L, 1L,
                Optional.of(new SettlementFoodStress.EpisodeTotals(0L, 0L, 0L)), 0L,
                List.of(HouseholdId.of(1L))));
    }

    @Test
    void aViewWhoseIdsDisagreeWithItsCountIsRefused() {
        assertThrows(IllegalArgumentException.class, () -> new SettlementFoodStress(
                SettlementId.of(1L), 2L, 1L, 1L, 6L, 4L, 2L, 1L, Optional.empty(), 1L, List.of()));
    }

    @Test
    void anEpisodeAllocationAboveItsDemandIsRefused() {
        assertThrows(IllegalArgumentException.class,
                () -> new SettlementFoodStress.EpisodeTotals(1L, 4L, 5L));
        assertThrows(IllegalArgumentException.class,
                () -> new SettlementFoodStress.EpisodeTotals(-1L, 4L, 2L));
    }

    // ----------------------------------------------------------------------------------------
    // Helpers
    // ----------------------------------------------------------------------------------------

    private static void killAll(WorldSimulation world, Household household) {
        for (PersonId member : new ArrayList<>(household.members())) {
            world.recordLogicalDeath(member);
        }
    }

    /** The same world rebuilt from persisted records, which is the whole of a load. */
    private static WorldSimulation reloaded(WorldSimulation world) {
        return new WorldSimulation(new SimulationContext(SimulationTime.of(world.tickCount()),
                UNREADABLE_WORLD, com.citystates.simulation.settlement.Settlements.restore(
                        world.settlements().all()),
                WorldHistory.restore(world.history().all()), new SimulationRandom(SEED),
                Persons.restore(world.persons().all()), Buildings.restore(world.buildings().all()),
                Households.restore(world.households().all())), dailySubsystems());
    }

    /**
     * The same world reloaded with one household's food security replaced by a legacy shortage.
     *
     * <p>Built through {@link Households#restore} on purpose: an unknown episode is a property of a
     * loaded file and cannot be reached by running the simulation, because every episode the
     * simulation has ever watched is a known one.
     */
    private static WorldSimulation withLegacyShortage(WorldSimulation world, HouseholdId id,
            long streak) {
        Household restored = world.households().find(id).orElseThrow();
        Household legacy = new Household(restored.id(), restored.settlementId(),
                restored.members(), restored.home(),
                new FoodSecurity(Optional.of(new DailyAllocation(4L, 2L)), streak, Optional.empty()));
        List<Household> replaced = world.households().all().stream()
                .map(household -> household.id().equals(id) ? legacy : household)
                .toList();
        return new WorldSimulation(new SimulationContext(SimulationTime.of(world.tickCount()),
                UNREADABLE_WORLD,
                com.citystates.simulation.settlement.Settlements.restore(world.settlements().all()),
                WorldHistory.restore(world.history().all()), new SimulationRandom(SEED),
                Persons.restore(world.persons().all()), Buildings.restore(world.buildings().all()),
                Households.restore(replaced)), dailySubsystems());
    }

    private static WorldSimulation world(int settlements) {
        WorldSimulation world = new WorldSimulation(
                new SimulationContext(SimulationTime.ZERO, UNREADABLE_WORLD,
                        com.citystates.simulation.settlement.Settlements.empty(),
                        WorldHistory.empty(), new SimulationRandom(SEED), Persons.empty(),
                        Buildings.empty(), Households.empty()),
                dailySubsystems());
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

    /** The same starting food in each settlement, in order. */
    private static void stock(WorldSimulation world, long... amounts) {
        for (int index = 0; index < amounts.length; index++) {
            world.creditResource(SettlementId.of(index + 1L), ResourceKind.FOOD, amounts[index]);
        }
    }

    private static List<Subsystem> dailySubsystems() {
        return List.of(new PopulationSubsystem(), new WorkRoutineSubsystem(),
                new FoodProductionSubsystem(), new HouseholdConsumptionSubsystem());
    }

    /** Runs the world up to a day boundary and across it. */
    private static void tickOneDay(WorldSimulation world) {
        for (int tick = 0; tick < DAY; tick++) {
            world.tick();
        }
    }
}
