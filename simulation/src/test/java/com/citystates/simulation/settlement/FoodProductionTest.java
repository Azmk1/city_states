package com.citystates.simulation.settlement;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.citystates.simulation.SimulationContext;
import com.citystates.simulation.SimulationRandom;
import com.citystates.simulation.SimulationTime;
import com.citystates.simulation.WorldPosition;
import com.citystates.simulation.WorldSimulation;
import com.citystates.simulation.WorldView;
import com.citystates.simulation.building.BuildingType;
import com.citystates.simulation.building.Buildings;
import com.citystates.simulation.household.Household;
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
import org.junit.jupiter.api.Test;

/**
 * Food production, stated as the rules it is and the rules it is not.
 *
 * <p>The world here is a {@link WorldView} that throws from both of its methods, so nothing in this
 * file can be quietly reading a clock, inspecting a chunk or loading one. A harvest that consulted
 * the world would fail the test rather than pass it on a machine that happens to have one.
 */
class FoodProductionTest {

    private static final long SEED = 0xF00D_0001L;
    private static final WorldPosition ANCHOR = WorldPosition.overworld(64, -32);
    private static final long DAY = SimulationTime.TICKS_PER_DAY;

    private static final WorldView UNREADABLE_WORLD = new WorldView() {
        @Override
        public long worldGameTime() {
            throw new AssertionError("food production must not read the Minecraft clock");
        }

        @Override
        public boolean isChunkLoaded(int chunkX, int chunkZ) {
            throw new AssertionError("food production must not inspect or load chunks");
        }
    };

    // ----------------------------------------------------------------------------------------
    // The formula
    // ----------------------------------------------------------------------------------------

    @Test
    void theFormulaIsTheMinimumOfALaborTermAndACapacityTerm() {
        // The two bounds, each isolated. LABORERS_PER_FOOD_UNIT is 2, so four laborers and a
        // capacity of 200 give min(8, 200) = 8: labor is binding.
        Settlement generous = settlement(SettlementId.of(1L), 200L);
        assertEquals(8L, FoodProductionSubsystem.producedPerDay(generous, 4L));
        assertEquals(0L, FoodProductionSubsystem.producedPerDay(generous, 0L));

        // Capacity is binding when labor is abundant: 400 laborers still yield only 200.
        assertEquals(200L, FoodProductionSubsystem.producedPerDay(generous, 400L));
        assertEquals(200L, FoodProductionSubsystem.producedPerDay(generous, 10_000L),
                "and no number of workers lifts the environmental ceiling");
    }

    @Test
    void aSettlementWithNoCapacityProducesNothingHoweverManyWorkersItHas() {
        Settlement barren = settlement(SettlementId.of(1L), 0L);

        assertEquals(0L, FoodProductionSubsystem.producedPerDay(barren, 0L));
        assertEquals(0L, FoodProductionSubsystem.producedPerDay(barren, 500L),
                "a place whose conditions sustain nobody grows nothing, idle workers or not");
    }

    @Test
    void theFormulaIsIntegralAndRefusesRatherThanSaturating() {
        Settlement settlement = settlement(SettlementId.of(1L), Settlement.MAX_CAPACITY);

        // The return type is the proof there is no fractional path, but the value is pinned anyway:
        // for every labor count the result is one of the two whole terms, never between them and
        // never negative.
        for (long laborers : new long[] {0L, 1L, 2L, 3L, 101L}) {
            long produced = FoodProductionSubsystem.producedPerDay(settlement, laborers);
            long laborTerm = laborers * FoodProductionSubsystem.LABORERS_PER_FOOD_UNIT;
            long capacityTerm = Settlement.MAX_CAPACITY * FoodProductionSubsystem.FOOD_UNITS_PER_CAPACITY;
            assertTrue(produced == laborTerm || produced == capacityTerm,
                    "the result is one whole term or the other, not a blend: " + produced);
            assertTrue(produced >= 0L, "production is never negative, and never wraps to a negative");
        }

        // A labor count that would overflow the term is refused, not clamped to the capacity or to
        // Long.MAX_VALUE. The settlement's capacity is reachable only through arithmetic that fits.
        assertThrows(ArithmeticException.class,
                () -> FoodProductionSubsystem.producedPerDay(settlement, Long.MAX_VALUE));
        assertThrows(IllegalArgumentException.class,
                () -> FoodProductionSubsystem.producedPerDay(settlement, -1L),
                "a negative labor count is not a state the model can describe");
    }

    // ----------------------------------------------------------------------------------------
    // Productive labor
    // ----------------------------------------------------------------------------------------

    @Test
    void livingLaborersProduceAndNothingElseDoes() {
        WorldSimulation world = world(true);
        SettlementId id = SettlementId.of(1L);

        assertEquals(0L, world.resourceQuantity(id, ResourceKind.FOOD),
                "nobody has harvested anything yet");

        // Four laborers, credited by the daily pass.
        for (int index = 0; index < 4; index++) {
            world.assignOccupation(personId(index), Occupation.laborer());
        }
        tickOneDay(world);

        assertEquals(8L, world.resourceQuantity(id, ResourceKind.FOOD),
                "four laborers at two per unit, under a capacity of 200, yields eight units");
    }

    @Test
    void zeroProductiveLaborProducesNothing() {
        WorldSimulation world = world(true);

        tickOneDay(world);
        assertEquals(0L, world.resourceQuantity(SettlementId.of(1L), ResourceKind.FOOD),
                "a settlement of people with no occupation harvests nothing");
    }

    @Test
    void aDeadLaborerContributesNothing() {
        WorldSimulation world = world(true);
        SettlementId id = SettlementId.of(1L);
        for (int index = 0; index < 4; index++) {
            world.assignOccupation(personId(index), Occupation.laborer());
        }
        world.recordLogicalDeath(personId(0));

        tickOneDay(world);

        // The dead laborer keeps their occupation on the record and is absent from the count, which
        // is the same rule workersIn already follows.
        assertEquals(3L * FoodProductionSubsystem.LABORERS_PER_FOOD_UNIT,
                world.resourceQuantity(id, ResourceKind.FOOD),
                "three living laborers produce, and the fourth's retained occupation does not");
    }

    @Test
    void aCraftsmanIsNotAProducerUnderTheV1Policy() {
        // Named explicitly because it is the rule most likely to be "fixed" by accident later: the
        // model has one productive role and no rule yet for what a craft contributes, so a
        // craftsman-only settlement harvests nothing at all.
        WorldSimulation world = world(true);
        SettlementId id = SettlementId.of(1L);
        for (int index = 0; index < 8; index++) {
            world.assignOccupation(personId(index), Occupation.craftsman());
        }

        tickOneDay(world);

        assertEquals(0L, world.resourceQuantity(id, ResourceKind.FOOD),
                "being an assigned worker is not the same as holding the productive occupation");
    }

    @Test
    void aLaborerNeedsNeitherMaterializationNorAWorkLocationNorALoadedChunk() {
        // The three things a worker is not required to have, each named because each is a plausible
        // future "optimization" that would silently change what production means.
        WorldSimulation world = world(true);
        SettlementId id = SettlementId.of(1L);
        for (int index = 0; index < 4; index++) {
            world.assignOccupation(personId(index), Occupation.laborer());
        }
        // Nobody is materialized, nobody is AT_WORK, and the world throws from both of its methods.
        assertEquals(0, world.persons().all().stream()
                .filter(person -> person.projectionActive()).count());

        tickOneDay(world);

        assertEquals(8L, world.resourceQuantity(id, ResourceKind.FOOD),
                "productive membership is what counts, not where the worker is or whether an entity"
                        + " exists for them");
    }

    @Test
    void materializationDoesNotChangeProduction() {
        WorldSimulation plain = world(true);
        WorldSimulation materialized = world(true);
        for (int index = 0; index < 4; index++) {
            plain.assignOccupation(personId(index), Occupation.laborer());
            materialized.assignOccupation(personId(index), Occupation.laborer());
        }
        materialized.materializePerson(personId(0));
        materialized.materializePerson(personId(1));

        tickOneDay(plain);
        tickOneDay(materialized);

        assertEquals(plain.resourceQuantity(SettlementId.of(1L), ResourceKind.FOOD),
                materialized.resourceQuantity(SettlementId.of(1L), ResourceKind.FOOD),
                "an entity existing or not is invisible to the harvest");
    }

    // ----------------------------------------------------------------------------------------
    // Cadence and determinism
    // ----------------------------------------------------------------------------------------

    @Test
    void productionHappensOnlyOnItsDayBoundaryAndAccumulatesExactly() {
        WorldSimulation world = world(true);
        for (int index = 0; index < 4; index++) {
            world.assignOccupation(personId(index), Occupation.laborer());
        }
        SettlementId id = SettlementId.of(1L);
        long perDay = 8L;

        // Start one tick before the first boundary, so the boundary is the very next tick.
        for (int tick = 0; tick < DAY - 1; tick++) {
            world.tick();
        }
        assertEquals(0L, world.resourceQuantity(id, ResourceKind.FOOD),
                "23,999 ticks of a day harvest nothing at all");

        world.tick();
        assertEquals(perDay, world.resourceQuantity(id, ResourceKind.FOOD), "the boundary harvested");

        // A whole day minus one tick adds nothing: the next boundary is a day away and not yet.
        for (int tick = 0; tick < DAY - 1; tick++) {
            world.tick();
        }
        assertEquals(perDay, world.resourceQuantity(id, ResourceKind.FOOD),
                "the ticks after a boundary do not harvest again");
        world.tick();
        assertEquals(2L * perDay, world.resourceQuantity(id, ResourceKind.FOOD),
                "and the next boundary adds exactly one day's worth");
    }

    @Test
    void twoIdenticalWorldsProduceIdenticalFood() {
        WorldSimulation first = world(true);
        WorldSimulation second = world(true);
        for (int index = 0; index < 4; index++) {
            first.assignOccupation(personId(index), Occupation.laborer());
            second.assignOccupation(personId(index), Occupation.laborer());
        }

        for (int tick = 0; tick < DAY * 3; tick++) {
            first.tick();
            second.tick();
        }

        assertEquals(first.resourceQuantity(SettlementId.of(1L), ResourceKind.FOOD),
                second.resourceQuantity(SettlementId.of(1L), ResourceKind.FOOD),
                "the pass is a function of records and the clock, so equal worlds stay equal");
        assertEquals(3L * 8L, first.resourceQuantity(SettlementId.of(1L), ResourceKind.FOOD));
    }

    @Test
    void productionDoesNotSpendFoodAndLeavesTimberAlone() {
        WorldSimulation world = world(true);
        SettlementId id = SettlementId.of(1L);
        for (int index = 0; index < 4; index++) {
            world.assignOccupation(personId(index), Occupation.laborer());
        }
        world.creditResource(id, ResourceKind.TIMBER, 42L);
        world.creditResource(id, ResourceKind.FOOD, 100L);

        for (int tick = 0; tick < DAY * 2; tick++) {
            world.tick();
        }

        assertEquals(116L, world.resourceQuantity(id, ResourceKind.FOOD),
                "two days of eight units added to the hundred that were already there, and nothing"
                        + " was spent: nobody consumes food yet");
        assertEquals(42L, world.resourceQuantity(id, ResourceKind.TIMBER),
                "a settlement that does not produce timber has none, and the harvest does not make it");
    }

    @Test
    void theHarvestRecordsNoHistoryFact() {
        WorldSimulation world = world(true);
        for (int index = 0; index < 4; index++) {
            world.assignOccupation(personId(index), Occupation.laborer());
        }
        int factsBefore = world.history().size();

        for (int tick = 0; tick < DAY * 3; tick++) {
            world.tick();
        }

        assertEquals(factsBefore, world.history().size(),
                "a harvest is an ordinary state change, not a fact worth remembering");
    }

    // ----------------------------------------------------------------------------------------
    // What production must not disturb
    // ----------------------------------------------------------------------------------------

    @Test
    void populationIsStillGovernedByThePopulationSubsystemAlone() {
        // The temporary state, named: food accumulates and nothing spends it, so a settlement with
        // stores full of food and one with none still grow at the same rate, and a harvest never
        // moves a person. Consumption and subsistence reconciliation are the next slice's problem.
        WorldSimulation stocked = world(true);
        WorldSimulation empty = world(true);
        for (int index = 0; index < 4; index++) {
            stocked.assignOccupation(personId(index), Occupation.laborer());
            empty.assignOccupation(personId(index), Occupation.laborer());
        }
        stocked.creditResource(SettlementId.of(1L), ResourceKind.FOOD, 1_000_000L);

        for (int tick = 0; tick < DAY * 5; tick++) {
            stocked.tick();
            empty.tick();
        }

        SettlementId id = SettlementId.of(1L);
        long stockedPopulation = stocked.settlements().find(id).orElseThrow().population();
        long emptyPopulation = empty.settlements().find(id).orElseThrow().population();
        assertEquals(stockedPopulation, emptyPopulation,
                "a million stored food does not yet feed anybody, so both settlements grow alike");
        // Ten identities, and five days of the legacy step with nobody behind the movement.
        assertEquals(10L + 5L, stockedPopulation,
                "and the only thing moving population is still the daily population step");
        assertTrue(stocked.resourceQuantity(id, ResourceKind.FOOD) > 1_000_000L,
                "while the stocked settlement quietly filled its store");
    }

    @Test
    void theDailyRoutineNeitherProducesNorConsumesFood() {
        // The routine runs on its own boundaries and is not the production system. A settlement
        // whose workers satisfy the routine's eligibility must still get exactly one harvest a day,
        // and the routine's transitions must not move a quantity.
        WorldSimulation world = world(true);
        SettlementId id = SettlementId.of(1L);
        Household household = world.createHousehold(id);
        var hall = world.createBuilding(BuildingType.HALL, id, ANCHOR, 64);
        Person worker = world.createPerson("Aulus", id);
        world.addHouseholdMember(household.id(), worker.id());
        world.assignHouseholdHome(household.id(), hall.id());
        world.assignOccupation(worker.id(), Occupation.laborer(hall.id()));
        assertTrue(world.followsWorkRoutine(worker.id()),
                "the worker is eligible, so the routine really is moving them between home and work");

        long beforeFirstBoundary = world.resourceQuantity(id, ResourceKind.FOOD);
        for (int tick = 0; tick < DAY * 2; tick++) {
            world.tick();
        }

        // One laborer is one unit (two per unit, so 0.5 of a unit each... rounded by the rule: one
        // laborer yields floor-free min(1*2, 200) = 2 units).
        assertEquals(2L * 2L, world.resourceQuantity(id, ResourceKind.FOOD) - beforeFirstBoundary,
                "two days produced exactly two days' worth, one per boundary, and the routine's own"
                        + " home/work transitions moved nothing");
    }

    // ----------------------------------------------------------------------------------------
    // The batched commit
    // ----------------------------------------------------------------------------------------

    @Test
    void aBatchEqualsTheSameCreditsAppliedOneAtATime() {
        WorldSimulation batched = world(6, true);
        WorldSimulation sequential = world(6, true);
        List<Settlements.ResourceChange> credits = new ArrayList<>();
        for (int index = 1; index <= 6; index++) {
            SettlementId id = SettlementId.of(index);
            credits.add(Settlements.ResourceChange.credit(id, ResourceKind.FOOD, index * 3L));
        }
        // Two credits to one settlement, so accumulation within a batch is exercised too.
        credits.add(Settlements.ResourceChange.credit(SettlementId.of(1L), ResourceKind.FOOD, 7L));

        batched.settlements().applyResourceChanges(credits);
        for (Settlements.ResourceChange credit : credits) {
            sequential.creditResource(credit.settlementId(), credit.kind(), credit.amount());
        }

        for (SettlementId id : batched.settlements().ids()) {
            assertEquals(sequential.resourcesOf(id).orElseThrow(), batched.resourcesOf(id).orElseThrow(),
                    "the batched ledgers are the ledgers the sequential path produces");
        }
    }

    @Test
    void aBatchLeavesTheCreationOrderAndUntouchedIdentityAlone() {
        WorldSimulation world = world(6, true);
        List<SettlementId> orderBefore = world.settlements().ids();
        Settlement untouchedBefore = world.settlements()
                .find(SettlementId.of(5L)).orElseThrow();

        world.settlements().applyResourceChanges(List.of(
                Settlements.ResourceChange.credit(SettlementId.of(3L), ResourceKind.FOOD, 5L),
                Settlements.ResourceChange.credit(SettlementId.of(1L), ResourceKind.FOOD, 2L)));

        assertEquals(orderBefore, world.settlements().ids(),
                "a batch rebuilds records, never the order settlements are written to disk in");
        assertSame(untouchedBefore, world.settlements().find(SettlementId.of(5L)).orElseThrow(),
                "a settlement the batch did not touch keeps its record, by identity");
    }

    @Test
    void aRejectedCreditInABatchMutatesNothingAtAll() {
        // Whole-batch atomicity, stated as a decision and tested as one: a daily pass is a single
        // deterministic event, so a settlement that cannot be credited must not leave the others
        // credited. Per-settlement atomicity would make the world's result depend on which settlement
        // failed first, and therefore on the order settlements happen to sit in.
        WorldSimulation world = world(6, true);
        world.creditResource(SettlementId.of(1L), ResourceKind.FOOD, 10L);
        Settlement oneBefore = world.settlements().find(SettlementId.of(1L)).orElseThrow();
        Settlement twoBefore = world.settlements().find(SettlementId.of(2L)).orElseThrow();

        assertThrows(IllegalArgumentException.class, () -> world.settlements().applyResourceChanges(List.of(
                Settlements.ResourceChange.credit(SettlementId.of(1L), ResourceKind.FOOD, 5L),
                Settlements.ResourceChange.credit(SettlementId.of(2L), ResourceKind.FOOD, 5L),
                Settlements.ResourceChange.credit(SettlementId.of(404L), ResourceKind.FOOD, 5L))),
                "an unknown settlement refuses the batch");

        assertEquals(oneBefore, world.settlements().find(SettlementId.of(1L)).orElseThrow(),
                "the settlement credited before the bad one is exactly as it was");
        assertEquals(twoBefore, world.settlements().find(SettlementId.of(2L)).orElseThrow());
        assertEquals(10L, world.resourceQuantity(SettlementId.of(1L), ResourceKind.FOOD));
    }

    @Test
    void anOverflowInOneCreditRefusesTheWholeBatch() {
        WorldSimulation world = world(6, true);
        world.creditResource(SettlementId.of(2L), ResourceKind.FOOD, Long.MAX_VALUE);
        Settlement oneBefore = world.settlements().find(SettlementId.of(1L)).orElseThrow();

        assertThrows(ArithmeticException.class, () -> world.settlements().applyResourceChanges(List.of(
                Settlements.ResourceChange.credit(SettlementId.of(1L), ResourceKind.FOOD, 5L),
                Settlements.ResourceChange.credit(SettlementId.of(2L), ResourceKind.FOOD, 1L))),
                "a credit past Long.MAX_VALUE is refused rather than wrapped or saturated");

        assertEquals(oneBefore, world.settlements().find(SettlementId.of(1L)).orElseThrow());
        assertEquals(Long.MAX_VALUE, world.resourceQuantity(SettlementId.of(2L), ResourceKind.FOOD),
                "and the settlement at the ceiling is still exactly at the ceiling, not wrapped to"
                        + " a negative quantity");
    }

    @Test
    void anEmptyBatchDoesNothing() {
        WorldSimulation world = world(true);
        List<Settlement> before = world.settlements().all();

        world.settlements().applyResourceChanges(List.of());

        assertSame(before, world.settlements().all(),
                "a world that produced nothing today is not rebuilt for it");
    }

    // ----------------------------------------------------------------------------------------
    // Persistence
    // ----------------------------------------------------------------------------------------

    @Test
    void saveReloadPreservesFoodAndTheNextHarvest() {
        // The whole point of a deterministic pass: a restart neither replays nor skips a harvest, and
        // the world that comes back produces exactly what it would have without one.
        WorldSimulation before = world(true);
        for (int index = 0; index < 4; index++) {
            before.assignOccupation(personId(index), Occupation.laborer());
        }
        tickOneDay(before);
        long foodAfterOneDay = before.resourceQuantity(SettlementId.of(1L), ResourceKind.FOOD);
        assertEquals(8L, foodAfterOneDay);

        WorldSimulation reloaded = reloaded(before);
        assertEquals(foodAfterOneDay, reloaded.resourceQuantity(SettlementId.of(1L), ResourceKind.FOOD),
                "the stored quantity came back exactly");

        tickOneDay(reloaded);
        assertEquals(16L, reloaded.resourceQuantity(SettlementId.of(1L), ResourceKind.FOOD),
                "and the next harvest after the reload is the same one, not a replay of the first");

        // A world that was never reloaded agrees, so the reload introduced no difference at all.
        tickOneDay(before);
        assertEquals(before.resourceQuantity(SettlementId.of(1L), ResourceKind.FOOD),
                reloaded.resourceQuantity(SettlementId.of(1L), ResourceKind.FOOD));
    }

    @Test
    void thePassNeedsNoPersistedTimerOrPhaseOfItsOwn() {
        // A reload mid-day must not repair anything and must not change the next harvest's size: the
        // pass is triggered by the tick and decided by the records, so there is no state to restore.
        WorldSimulation world = world(true);
        for (int index = 0; index < 4; index++) {
            world.assignOccupation(personId(index), Occupation.laborer());
        }
        for (int tick = 0; tick < DAY / 2; tick++) {
            world.tick();
        }
        assertEquals(DAY / 2, world.tickCount(), "the restart happens halfway through a day");

        WorldSimulation reloaded = reloaded(world);
        long before = reloaded.resourceQuantity(SettlementId.of(1L), ResourceKind.FOOD);
        assertEquals(0L, before, "half a day in, the restart lands before the first boundary");

        // Up to one tick short of the boundary: still nothing.
        for (int tick = 0; tick < DAY / 2 - 1; tick++) {
            reloaded.tick();
        }
        assertEquals(before, reloaded.resourceQuantity(SettlementId.of(1L), ResourceKind.FOOD),
                "a restart halfway through a day neither harvests nor is charged for");
        reloaded.tick();
        assertEquals(8L, reloaded.resourceQuantity(SettlementId.of(1L), ResourceKind.FOOD),
                "and the boundary the original world would have reached harvests exactly once");
    }

    @Test
    void theSubsystemDeclaresItsIdentityAndCadence() {
        FoodProductionSubsystem subsystem = new FoodProductionSubsystem();
        assertEquals("food-production", subsystem.id());
        assertEquals(DAY, subsystem.intervalTicks(),
                "one pass per logical day, the same cadence as the population step");
    }

    // ----------------------------------------------------------------------------------------
    // Fixtures
    // ----------------------------------------------------------------------------------------

    /** A world of {@code settlements} places, each with ten people, run with the real subsystems. */
    private static WorldSimulation world(int settlements, boolean withProduction) {
        List<Settlement> records = new ArrayList<>();
        List<Person> people = new ArrayList<>();
        long nextPersonId = 1L;
        for (int index = 1; index <= settlements; index++) {
            SettlementId id = SettlementId.of(index);
            records.add(new Settlement(id, "S" + index, SimulationTime.ZERO,
                    WorldPosition.overworld(index % 4_096, index / 4_096)));
            for (int member = 0; member < 10; member++) {
                people.add(new Person(PersonId.of(nextPersonId++), "P" + nextPersonId, id, true, 0L,
                        false, List.of(), java.util.Optional.empty(), java.util.Optional.empty()));
            }
        }
        List<com.citystates.simulation.Subsystem> subsystems = new ArrayList<>();
        subsystems.add(new PopulationSubsystem());
        subsystems.add(new SubsistenceDriftSubsystem());
        subsystems.add(new WorkRoutineSubsystem());
        if (withProduction) {
            subsystems.add(new FoodProductionSubsystem());
        }
        return new WorldSimulation(new SimulationContext(SimulationTime.ZERO, UNREADABLE_WORLD,
                Settlements.restore(records), WorldHistory.empty(), new SimulationRandom(SEED),
                Persons.restore(people), Buildings.empty(), Households.empty()), subsystems);
    }

    /** The single-settlement world the labor tests use. */
    private static WorldSimulation world(boolean withProduction) {
        return world(1, withProduction);
    }

    /** A world rebuilt from persisted records, which is the whole of a load. */
    private static WorldSimulation reloaded(WorldSimulation simulation) {
        return new WorldSimulation(new SimulationContext(SimulationTime.of(simulation.tickCount()),
                UNREADABLE_WORLD, Settlements.restore(simulation.settlements().all()),
                WorldHistory.restore(simulation.history().all()), new SimulationRandom(SEED),
                Persons.restore(simulation.persons().all()),
                Buildings.restore(simulation.buildings().all()),
                Households.restore(simulation.households().all())), List.of(
                new PopulationSubsystem(), new SubsistenceDriftSubsystem(),
                new WorkRoutineSubsystem(), new FoodProductionSubsystem()));
    }

    /** Runs the world up to the first day boundary and across it. */
    private static void tickOneDay(WorldSimulation simulation) {
        for (int tick = 0; tick < DAY; tick++) {
            simulation.tick();
        }
    }

    private static Settlement settlement(SettlementId id, long capacity) {
        return new Settlement(id, "S", SimulationTime.ZERO, ANCHOR, 100L, capacity,
                com.citystates.simulation.resource.ResourceLedger.EMPTY);
    }

    private static PersonId personId(int index) {
        return PersonId.of(index + 1L);
    }
}
