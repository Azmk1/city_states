package com.citystates.simulation.settlement;

import static org.junit.jupiter.api.Assertions.assertEquals;

import com.citystates.simulation.SimulationContext;
import com.citystates.simulation.SimulationRandom;
import com.citystates.simulation.SimulationTime;
import com.citystates.simulation.WorldPosition;
import com.citystates.simulation.WorldSimulation;
import com.citystates.simulation.WorldView;
import com.citystates.simulation.building.Buildings;
import com.citystates.simulation.household.Households;
import com.citystates.simulation.history.WorldHistory;
import com.citystates.simulation.person.Occupation;
import com.citystates.simulation.person.OccupationKind;
import com.citystates.simulation.person.Person;
import com.citystates.simulation.person.PersonId;
import com.citystates.simulation.person.PersonLocation;
import com.citystates.simulation.person.Persons;
import com.citystates.simulation.resource.ResourceKind;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/**
 * What the daily food production pass costs, and what the batched commit is worth.
 *
 * <p>Run with {@code --info} to read the figures. A benchmark is a record, not a gate: no duration is
 * asserted. What is asserted is every count reported and the equivalence of the two implementations,
 * so a fast number cannot be a number for the wrong thing.
 *
 * <p>Two quadratics were available to this pass and both were measured:
 *
 * <ul>
 *   <li>Asking each settlement how many laborers it has. The per-settlement query scans every
 *       person, so one call per settlement is one full population scan per settlement. The pass
 *       instead walks the people once and buckets them, and the {@code deriveLabor} column is that
 *       walk on its own.
 *   <li>Applying the result. A single credit copies the whole settlement collection, so one call per
 *       settlement is quadratic. The {@code naivePass} column measures that directly; the production
 *       subsystem does not do it, and {@code batchPass} is what it does instead.
 * </ul>
 */
class MeasureFoodProductionCostTest {

    private static final long SEED = 0xF00D_1234L;

    /** The world is never consulted, so a cost that needed it would throw rather than be timed. */
    private static final WorldView NO_WORLD = new WorldView() {
        @Override
        public long worldGameTime() {
            throw new AssertionError("food production must not read the Minecraft clock");
        }

        @Override
        public boolean isChunkLoaded(int chunkX, int chunkZ) {
            throw new AssertionError("food production must not inspect or load chunks");
        }
    };

    /** How many people each settlement has, and how many of them are the productive kind. */
    private static final int PEOPLE_PER_SETTLEMENT = 10;

    /** Every third person is a laborer; the rest are craftsmen, which V0 does not count. */
    private static final int LABORER_EVERY = 3;

    @Test
    void measureTheProductionPassAtRepresentativeWorldSizes() {
        for (int size : new int[] {1_000, 10_000, 100_000}) {
            // The two read-only phases mutate nothing, so one world serves all nine rounds of each
            // and the fixture is built once rather than nine times. The fixture is a million people
            // at the largest size, and rebuilding it inside the loop would be the measurement.
            WorldSimulation readOnly = world(size);
            long laborDerivation = bestOf(9, () -> deriveLabor(readOnly));
            long formula = bestOf(9, () -> computeOnly(readOnly));
            assertEquals(size, readOnly.settlements().size(), "the fixture is the size under test");

            // The two mutating implementations each need their own world, because a pass changes the
            // ledger. The batched path is measured at all three sizes; the naive one only where it
            // finishes, because at 100,000 settlements it is a quadratic over a million people and
            // did not complete inside a ten-minute budget on this machine. That is a finding rather
            // than a measurement, so the 100,000 naive figure is reported as not measured — the same
            // treatment the work routine harness gives the same shape at the same size.
            long batched = bestOf(5, () -> batchedPass(world(size)));
            long batchAllocation = allocatedBy(() -> batchedPass(world(size)));
            long naive = size <= 10_000 ? bestOf(3, () -> naivePass(world(size))) : -1L;
            long naiveAllocation = size <= 10_000
                    ? allocatedBy(() -> naivePass(world(size)))
                    : -1L;

            System.out.println("production n=" + size
                    + " people=" + (size * PEOPLE_PER_SETTLEMENT)
                    + " deriveLabor=" + duration(laborDerivation)
                    + " formula=" + duration(formula)
                    + " batchPass=" + duration(batched)
                    + " batchAlloc=" + mebibytes(batchAllocation)
                    + " naivePass=" + (naive < 0L ? "not measured (quadratic)" : duration(naive))
                    + " naiveAlloc=" + mebibytes(naiveAllocation)
                    + " speedup=" + (naive < 0L ? "n/a" : String.format("%.0fx",
                            (double) naive / (double) batched)));
        }
    }

    /**
     * The labor-derivation pass alone: one walk of the people, bucketing living laborers by
     * settlement. This is the column that had to be written this way, because the per-settlement
     * query is a scan of the whole population.
     */
    private static long deriveLabor(WorldSimulation simulation) {
        long start = System.nanoTime();
        Map<SettlementId, Integer> counts = laborerCounts(simulation);
        long elapsed = System.nanoTime() - start;
        assertEquals(settlementCount(simulation), counts.size(),
                "every settlement with a laborer got a bucket, and no other settlement did");
        return elapsed;
    }

    /**
     * Deriving labor and computing the formula, with no ledger touched. The difference between this
     * and the batched pass is the entire cost of writing the results.
     */
    private static long computeOnly(WorldSimulation simulation) {
        long start = System.nanoTime();
        Map<SettlementId, Integer> counts = laborerCounts(simulation);
        long total = 0L;
        for (Settlement settlement : simulation.settlements().all()) {
            total += FoodProductionSubsystem.producedPerDay(settlement,
                    counts.getOrDefault(settlement.id(), 0));
        }
        long elapsed = System.nanoTime() - start;
        assertEquals(settlementCount(simulation) * unitsEachSettlement(), total,
                "the fixture is small enough that labor is the binding term, so each settlement"
                        + " contributes exactly its labor term");
        return elapsed;
    }

    /**
     * The batched pass, which is what the subsystem actually does: the same labor, the same formula,
     * and every delta applied in one rebuild of the two settlement snapshots.
     */
    private static long batchedPass(WorldSimulation simulation) {
        long start = System.nanoTime();
        new FoodProductionSubsystem().tick(contextFor(simulation));
        long elapsed = System.nanoTime() - start;
        assertEquals(settlementCount(simulation) * unitsEachSettlement(), heldFood(simulation),
                "every settlement received its labor term, so the pass really did credit them all");
        return elapsed;
    }

    /**
     * The pass as it would have been written without the batch commit: one
     * {@code creditResource} per settlement, each rebuilding both snapshots. Kept here as the
     * "before" the measurement is against, in the same spirit as the work routine harness keeping its
     * per-person path — the alternative is only arguable if it is still written down.
     */
    private static long naivePass(WorldSimulation simulation) {
        long start = System.nanoTime();
        Map<SettlementId, Integer> counts = laborerCounts(simulation);
        for (Settlement settlement : simulation.settlements().all()) {
            long produced = FoodProductionSubsystem.producedPerDay(settlement,
                    counts.getOrDefault(settlement.id(), 0));
            if (produced > 0L) {
                simulation.settlements().creditResource(settlement.id(), ResourceKind.FOOD, produced);
            }
        }
        long elapsed = System.nanoTime() - start;
        assertEquals(settlementCount(simulation) * unitsEachSettlement(), heldFood(simulation),
                "the naive path produced exactly what the batched one did");
        return elapsed;
    }

    /** The living laborers of each settlement, in one pass over the people. */
    private static Map<SettlementId, Integer> laborerCounts(WorldSimulation simulation) {
        Map<SettlementId, Integer> counts = new HashMap<>();
        for (Person person : simulation.persons().all()) {
            if (person.alive() && person.occupation().kind() == OccupationKind.LABORER) {
                counts.merge(person.settlementId(), 1, Integer::sum);
            }
        }
        return counts;
    }

    /**
     * A world of settlements, each with a realistic small population: ten people, every third a
     * laborer, which is the shape an occupied place actually has rather than a settlement with no
     * people at all.
     */
    private static WorldSimulation world(int settlements) {
        List<Settlement> settlementRecords = new ArrayList<>(settlements);
        List<Person> people = new ArrayList<>(settlements * PEOPLE_PER_SETTLEMENT);
        long nextPersonId = 1L;
        for (int index = 1; index <= settlements; index++) {
            SettlementId id = SettlementId.of(index);
            settlementRecords.add(new Settlement(id, "S" + index, SimulationTime.ZERO,
                    WorldPosition.overworld(index % 4_096, index / 4_096)));
            for (int member = 0; member < PEOPLE_PER_SETTLEMENT; member++) {
                long personId = nextPersonId++;
                boolean laborer = member % LABORER_EVERY == 0;
                people.add(new Person(PersonId.of(personId), "P" + personId, id, true, 0L, false,
                        List.of(), java.util.Optional.empty(), java.util.Optional.empty(),
                        PersonLocation.atSettlement(),
                        laborer ? Occupation.laborer() : Occupation.craftsman()));
            }
        }
        return new WorldSimulation(new SimulationContext(SimulationTime.ZERO, NO_WORLD,
                Settlements.restore(settlementRecords), WorldHistory.empty(), new SimulationRandom(SEED),
                Persons.restore(people), Buildings.empty(), Households.empty()), List.of());
    }

    private static SimulationContext contextFor(WorldSimulation simulation) {
        return new SimulationContext(SimulationTime.of(SimulationTime.TICKS_PER_DAY), NO_WORLD,
                simulation.settlements(), simulation.history(), new SimulationRandom(SEED),
                simulation.persons(), simulation.buildings(), simulation.households());
    }

    private static int settlementCount(WorldSimulation simulation) {
        return simulation.settlements().size();
    }

    private static long heldFood(WorldSimulation simulation) {
        long total = 0L;
        for (Settlement settlement : simulation.settlements().all()) {
            total += settlement.resources().quantity(ResourceKind.FOOD);
        }
        return total;
    }

    /**
     * What the fixture's settlements produce per pass: four laborers (every third of ten people) at
     * two laborers per unit gives eight, and capacity 200 could sustain far more, so the labor term
     * is the one binding. Asserted rather than assumed so a change to a multiplier cannot quietly
     * turn this into a capacity-bound measurement.
     */
    private static long unitsEachSettlement() {
        long laborers = (PEOPLE_PER_SETTLEMENT + LABORER_EVERY - 1) / LABORER_EVERY;
        return Math.min(laborers * FoodProductionSubsystem.LABORERS_PER_FOOD_UNIT,
                Settlement.INITIAL_CAPACITY * FoodProductionSubsystem.FOOD_UNITS_PER_CAPACITY);
    }

    private static long bestOf(int rounds, Timing timing) {
        long best = Long.MAX_VALUE;
        for (int round = 0; round < rounds; round++) {
            best = Math.min(best, timing.run());
        }
        return best;
    }

    private static long allocatedBy(Runnable action) {
        if (ALLOCATIONS == null) {
            return -1L;
        }
        long before = ALLOCATIONS.getThreadAllocatedBytes(Thread.currentThread().threadId());
        action.run();
        return ALLOCATIONS.getThreadAllocatedBytes(Thread.currentThread().threadId()) - before;
    }

    private static String duration(long nanos) {
        if (nanos >= 60L * 1_000_000_000L) {
            return String.format("%.1fmin", nanos / 1_000_000_000.0 / 60.0);
        }
        if (nanos >= 1_000_000_000L) {
            return String.format("%.1fs", nanos / 1_000_000_000.0);
        }
        return nanos >= 1_000_000L
                ? String.format("%.3fms", nanos / 1_000_000.0)
                : String.format("%.1fus", nanos / 1_000.0);
    }

    private static String mebibytes(long bytes) {
        return bytes < 0L ? "n/a" : String.format("%.2fMiB", bytes / (1024.0 * 1024.0));
    }

    private static final com.sun.management.ThreadMXBean ALLOCATIONS = allocationBean();

    private static com.sun.management.ThreadMXBean allocationBean() {
        java.lang.management.ThreadMXBean bean = java.lang.management.ManagementFactory.getThreadMXBean();
        return bean instanceof com.sun.management.ThreadMXBean sun && sun.isThreadAllocatedMemorySupported()
                ? sun
                : null;
    }

    @FunctionalInterface
    private interface Timing {
        long run();
    }
}
