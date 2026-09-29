package com.citystates.simulation;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.citystates.simulation.building.Building;
import com.citystates.simulation.building.Buildings;
import com.citystates.simulation.building.BuildingType;
import com.citystates.simulation.building.ConstructionSubsystem;
import com.citystates.simulation.data.SimulationData;
import com.citystates.simulation.demography.FertilitySubsystem;
import com.citystates.simulation.demography.MortalitySubsystem;
import com.citystates.simulation.history.HistoricalFact;
import com.citystates.simulation.history.WorldHistory;
import com.citystates.simulation.household.Household;
import com.citystates.simulation.household.Households;
import com.citystates.simulation.person.Occupation;
import com.citystates.simulation.person.EndedPairs;
import com.citystates.simulation.person.Person;
import com.citystates.simulation.person.PersonDraft;
import com.citystates.simulation.person.PersonId;
import com.citystates.simulation.person.PersonLocation;
import com.citystates.simulation.person.PairingSubsystem;
import com.citystates.simulation.person.Persons;
import com.citystates.simulation.person.WorkRoutineSubsystem;
import com.citystates.simulation.resource.ResourceKind;
import com.citystates.simulation.settlement.FoodProductionSubsystem;
import com.citystates.simulation.settlement.HouseholdConsumptionSubsystem;
import com.citystates.simulation.settlement.Settlement;
import com.citystates.simulation.settlement.SettlementId;
import com.citystates.simulation.settlement.Settlements;
import com.citystates.simulation.settlement.SubsistenceDriftSubsystem;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.Test;

/**
 * The foundation composed, rather than each subsystem proven on its own.
 *
 * <p>Every other test in this suite registers the subsystems one feature needs, which is what makes
 * each of them a sharp test of that feature. None of them registers the set the server actually
 * registers, in the order it registers it, over a world that has buildings, households, occupations,
 * a workforce and a store, for weeks of logical days. This file does exactly that, and asks the two
 * questions a per-feature test structurally cannot:
 *
 * <ul>
 *   <li><b>Does the whole thing stay honest while it runs?</b> Not at the end — after every day. A
 *       settlement's count is compared with its living identities on all thirty boundaries, because a
 *       drift that appears and is then repaired by the next day is exactly the failure a
 *       single-boundary assertion misses.
 *   <li><b>Is a save and a restart invisible?</b> The same world, carried through the persisted shape
 *       and back into a new {@code WorldSimulation}, must continue into the same future as the world
 *       that was never interrupted. That is the strongest composition claim available without a game:
 *       it is the foundation's whole promise — the logical world is the world — stated as one
 *       equality between two documents.
 * </ul>
 *
 * <p><b>Nothing here reads the world.</b> The fixture's {@link WorldView} throws from both methods, so
 * a subsystem that suddenly needed a chunk, an entity or the Minecraft clock would fail this file
 * rather than quietly pass it. That is the same construction the per-feature tests use, applied to
 * the whole registered set at once.
 *
 * <p>It is also the smallest honest soak the era can have: two settlements, sixteen people and thirty
 * simulated days, which is long enough for every cadence in the set to fire many times — hours for
 * construction, twice a day for the routine, ten days for drift, once a day for production and
 * consumption — and short enough to stay a correctness test rather than a balance study. Roadmap I
 * proves engine coherence, not how a population behaves.
 */
class WorldCompositionTest {

    private static final long SEED = 20_260_927L;
    private static final long DAY = SimulationTime.TICKS_PER_DAY;
    private static final SettlementId AQUILEIA = SettlementId.of(1L);
    private static final SettlementId RAVENNA = SettlementId.of(2L);

    /** The founding store, so a day's harvest and a day's meals are both visible in one number. */
    private static final long STOCK = 100L;

    /** A world whose every question about Minecraft is a bug in the caller. */
    private static final WorldView UNREADABLE_WORLD = new WorldView() {
        @Override
        public long worldGameTime() {
            throw new AssertionError("no simulation subsystem may read the Minecraft clock");
        }

        @Override
        public boolean isChunkLoaded(int chunkX, int chunkZ) {
            throw new AssertionError("no simulation subsystem may inspect or load a chunk");
        }
    };

    // ---------------------------------------------------------------------------------------------
    // Does a month of composed days stay honest?
    // ---------------------------------------------------------------------------------------------

    /**
     * Thirty days with every subsystem the server registers, checked at every boundary rather than
     * at the end, and then asked what actually happened.
     *
     * <p><b>"Invents nobody" now means something it did not mean before.</b> This world has a
     * demographic rule in it — one window falls inside the thirty days, and the rule looks at every
     * person twice — and it still creates nobody, because none of these people is a truthful
     * candidate: no founding or cohort identity has a stored birth time, and none carries a
     * canonical spouse link. A world that <i>can</i> have children choosing not to is a different
     * claim from a world with no rule in it, and this is now the first of the two.
     */
    @Test
    void aMonthOfComposedDaysAdvancesEverySubsystemAndInventsNobody() {
        WorldSimulation world = productionWorld();
        long foundingFacts = world.history().all().size();
        Set<Long> capacities = new HashSet<>();
        capacities.add(capacityOf(world, AQUILEIA));

        for (long day = 1L; day <= 30L; day++) {
            tickOneDay(world);
            assertEverySettlementIsHonest(world, "after day " + day);
            capacities.add(capacityOf(world, AQUILEIA));
        }

        // Construction ran, on its own hourly cadence, and finished: three in-game hours from
        // declaration, with no block, chunk or player anywhere near it.
        for (Building building : world.buildings().all()) {
            assertTrue(building.construction().isComplete(),
                    "building " + building.id().value() + " should be finished after a month");
        }

        // Drift ran on its ten-day cadence, so capacity is not the founding default any more.
        assertTrue(capacities.size() > 1,
                "capacity should drift over thirty days, but stayed at " + capacities);

        // Production and consumption both ran, once a day, and they are different rules: four
        // laborers harvest min(2 x 4, capacity) = 8, and eight householded living people eat 8.
        assertEquals(STOCK, foodOf(world, AQUILEIA),
                "a day's harvest and a day's meals both happened and exactly balance");
        assertEquals(STOCK, foodOf(world, RAVENNA), "and in both settlements, not just the first");

        // Consumption recorded what it did, which is the household-side evidence that the pass ran
        // rather than merely did not fail.
        for (Household household : world.households().all()) {
            assertTrue(household.foodSecurity().lastDay().isPresent(),
                    "household " + household.id().value() + " should have an observed day");
        }

        // History grew by nothing: a month of ordinary state is not a month of events.
        assertEquals(foundingFacts, world.history().all().size(),
                "ordinary simulation records no historical fact, and time is not an event");
        for (HistoricalFact fact : world.history().all()) {
            assertEquals(SimulationTime.ZERO, fact.at(),
                    "every fact here is a founding fact; nothing was appended after tick zero");
        }
    }

    /**
     * The routine is a function of the clock, and it moves the people whose own records qualify.
     *
     * <p>This is the one part of the composed day that is not a boundary-to-boundary sweep: it is two
     * phases, derived from the tick, and a person is at work for the middle third of the day only.
     */
    @Test
    void theRoutineRunsOnTheClockAndMovesRealWorkers() {
        WorldSimulation world = productionWorld();
        long living = world.livingPopulationOf(AQUILEIA);

        tickIntoDay(world, WorkRoutineSubsystem.WORK_START_TICKS_INTO_DAY);
        assertTrue(atWork(world) > 0,
                "the work phase begins on its own boundary and moves the eligible workers");

        tickIntoDay(world, WorkRoutineSubsystem.WORK_END_TICKS_INTO_DAY);
        assertEquals(0L, atWork(world), "and the second boundary brings every one of them back");

        assertEquals(living, world.livingPopulationOf(AQUILEIA),
                "a day of walking to work and back moves nobody in or out");
        assertEverySettlementIsHonest(world, "after a full routine day");
    }

    // ---------------------------------------------------------------------------------------------
    // Does a birth and a death in the middle of it stay truthful?
    // ---------------------------------------------------------------------------------------------

    /**
     * The two deliberate demographic events, threaded through the composed days rather than tested in
     * isolation, so the count is checked against the identities while everything else is also running.
     */
    @Test
    void aDeliberateBirthAndDeathStayTruthfulInsideTheComposedDays() {
        WorldSimulation world = productionWorld();
        Household household = world.households().all().get(0);
        List<PersonId> parents = household.members().subList(0, 2);
        long before = world.livingPopulationOf(household.settlementId());
        long factsBefore = world.history().all().size();

        advanceDays(world, 5L);
        Person born = world.birthPerson("BornInComposition", Optional.empty(),  parents.get(0), parents.get(1),
                household.id());

        assertEquals(before + 1L, world.livingPopulationOf(household.settlementId()),
                "a birth is one more living person and one more in the count");
        assertEquals(factsBefore + 1L, world.history().all().size(), "and exactly one fact");
        assertEverySettlementIsHonest(world, "after a birth");

        advanceDays(world, 5L);
        assertTrue(world.recordLogicalDeath(born.id()), "the newborn dies five days later");

        assertEquals(before, world.livingPopulationOf(household.settlementId()),
                "and the count returns to where it started");
        assertTrue(world.persons().find(born.id()).isPresent(),
                "the dead identity is retained rather than deleted");
        assertEquals(factsBefore + 2L, world.history().all().size(), "two events, two facts");

        advanceDays(world, 5L);
        assertEverySettlementIsHonest(world, "after the death and five more days");
    }

    // ---------------------------------------------------------------------------------------------
    // Is a save and a restart invisible?
    // ---------------------------------------------------------------------------------------------

    /**
     * The composition claim, as one equality: a world interrupted by a save and a restart reaches the
     * same future as a world that was never interrupted.
     */
    @Test
    void aSaveAndARestartInTheMiddleOfTheRunAreInvisible() {
        WorldSimulation uninterrupted = productionWorld();
        advanceDays(uninterrupted, 12L);
        SimulationData atTheSavePoint = document(uninterrupted);

        // The same twelve days, from the same fixture, produce byte-identical persisted data. Without
        // this the restart comparison below could pass by two different worlds coinciding.
        WorldSimulation twin = productionWorld();
        advanceDays(twin, 12L);
        assertEquals(atTheSavePoint, document(twin), "two identical runs persist identical data");

        WorldSimulation resumed = restore(atTheSavePoint);
        assertTrue(resumed.populationCorrections().isEmpty(),
                "an already-correct world has nothing for the load to correct");
        assertEquals(atTheSavePoint, document(resumed),
                "and the world that came back is the world that was saved");

        advanceDays(uninterrupted, 18L);
        advanceDays(resumed, 18L);

        assertEquals(document(uninterrupted), document(resumed),
                "eighteen more days from a restored world are the same eighteen days");
        assertNotEquals(atTheSavePoint, document(uninterrupted), "and time did pass");
        assertEverySettlementIsHonest(uninterrupted, "after the uninterrupted month");
        assertEverySettlementIsHonest(resumed, "after the restarted month");
    }

    // ---------------------------------------------------------------------------------------------
    // Fixture: the world the server would have, at a size a correctness test can afford
    // ---------------------------------------------------------------------------------------------

    /**
     * The eight subsystems the server registers, in the order it registers them, on a world with two
     * settlements, two buildings each, two households each, four laborers each and a founding store.
     *
     * <p>Every instance is fresh, deliberately: {@code WorkRoutineSubsystem} memoises the phase it last
     * decided, so a subsystem instance is per-world state and sharing one across two worlds would be
     * the test's bug rather than the model's.
     */
    private static WorldSimulation productionWorld() {
        WorldSimulation world = new WorldSimulation(
                new SimulationContext(SimulationTime.ZERO, UNREADABLE_WORLD, Settlements.empty(),
                        WorldHistory.empty(), new SimulationRandom(SEED), Persons.empty(),
                        Buildings.empty(), Households.empty()),
                productionSubsystems());
        world.restoreTick(0L);
        world.foundSettlement("Aquileia", WorldPosition.overworld(64, -32));
        world.foundSettlement("Ravenna", WorldPosition.overworld(-40, 200));

        for (SettlementId settlement : List.of(AQUILEIA, RAVENNA)) {
            int index = (int) settlement.value();
            Building workplace = world.createBuilding(BuildingType.HALL, settlement,
                    WorldPosition.overworld(index * 100, 0), 64);
            Building home = world.createBuilding(BuildingType.HALL, settlement,
                    WorldPosition.overworld(index * 100 + 16, 0), 64);

            // Two households of four. The first has a home, so its laborers follow the routine; the
            // second has none, so they are laborers for the harvest and never walk to work. Both are
            // food consumers, which is what makes the day's two rules different numbers.
            Household housed = world.createHousehold(settlement);
            Household unhoused = world.createHousehold(settlement);
            world.assignHouseholdHome(housed.id(), home.id());

            List<PersonDraft> drafts = new ArrayList<>();
            for (int member = 0; member < 8; member++) {
                drafts.add(new PersonDraft(Optional.of("P" + settlement.value() + "-" + member), settlement, Optional.empty()));
            }
            List<Person> people = world.createPeople(drafts);
            for (int member = 0; member < 8; member++) {
                Person person = people.get(member);
                world.addHouseholdMember(member < 4 ? housed.id() : unhoused.id(), person.id());
                if (member < 4) {
                    world.assignOccupation(person.id(), Occupation.laborer(workplace.id()));
                }
            }
            world.creditResource(settlement, ResourceKind.FOOD, STOCK);
        }
        return world;
    }

    private static List<Subsystem> productionSubsystems() {
        return List.of(new SubsistenceDriftSubsystem(), new ConstructionSubsystem(),
                new WorkRoutineSubsystem(), new FoodProductionSubsystem(),
                new HouseholdConsumptionSubsystem(), new PairingSubsystem(), new FertilitySubsystem(),
                new MortalitySubsystem());
    }

    /** What a save would capture, in the shape the codec writes. */
    private static SimulationData document(WorldSimulation world) {
        return world.captureSnapshot().document();
    }

    /** What a load does: rebuild every family from the document, and register the same subsystems. */
    private static WorldSimulation restore(SimulationData data) {
        return new WorldSimulation(
                new SimulationContext(SimulationTime.of(data.tick()), UNREADABLE_WORLD,
                        Settlements.restore(data.settlements()), WorldHistory.restore(data.history()),
                        new SimulationRandom(data.seed()), Persons.restore(data.people()),
                        Buildings.restore(data.buildings()), Households.restore(data.households()),
                        EndedPairs.restore(data.endedPairs())),
                productionSubsystems());
    }

    // ---------------------------------------------------------------------------------------------
    // The invariant, stated once and used everywhere
    // ---------------------------------------------------------------------------------------------

    private static void assertEverySettlementIsHonest(WorldSimulation world, String when) {
        for (Settlement settlement : world.settlements().all()) {
            assertEquals(world.livingPopulationOf(settlement.id()), settlement.population(),
                    "the count must be the living identities of settlement "
                            + settlement.id().value() + " " + when);
            assertEquals(0L,
                    world.demographicCoverageOf(settlement.id()).orElseThrow().representationGap(),
                    "and the coverage view must agree " + when);
        }
    }

    private static long atWork(WorldSimulation world) {
        return world.persons().all().stream()
                .filter(person -> person.alive() && person.location() instanceof PersonLocation.AtWork)
                .count();
    }

    private static long capacityOf(WorldSimulation world, SettlementId settlement) {
        return world.settlements().find(settlement).orElseThrow().subsistenceCapacity();
    }

    private static long foodOf(WorldSimulation world, SettlementId settlement) {
        return world.settlements().find(settlement).orElseThrow().resources()
                .quantity(ResourceKind.FOOD);
    }

    private static void advanceDays(WorldSimulation world, long days) {
        for (long day = 0L; day < days; day++) {
            tickOneDay(world);
        }
    }

    private static void tickOneDay(WorldSimulation world) {
        for (long tick = 0L; tick < DAY; tick++) {
            world.tick();
        }
    }

    /** Advances until the tick is the given offset into a day, without crossing a day boundary. */
    private static void tickIntoDay(WorldSimulation world, long ticksIntoDay) {
        while (world.tickCount() % DAY != ticksIntoDay) {
            world.tick();
        }
    }
}
