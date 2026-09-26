package com.citystates.simulation.settlement;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.citystates.simulation.SimulationContext;
import com.citystates.simulation.SimulationRandom;
import com.citystates.simulation.SimulationTime;
import com.citystates.simulation.WorldPosition;
import com.citystates.simulation.WorldSimulation;
import com.citystates.simulation.WorldView;
import com.citystates.simulation.building.Buildings;
import com.citystates.simulation.household.Household;
import com.citystates.simulation.household.HouseholdId;
import com.citystates.simulation.household.Households;
import com.citystates.simulation.history.WorldHistory;
import com.citystates.simulation.person.Person;
import com.citystates.simulation.person.PersonId;
import com.citystates.simulation.person.Persons;
import com.citystates.simulation.resource.ResourceKind;
import com.citystates.simulation.resource.ResourceLedger;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.Test;

/**
 * What the daily household consumption pass costs, and what the batched commit is worth.
 *
 * <p>Run with {@code --info} to read the figures. A benchmark is a record, not a gate: no duration is
 * asserted, and both implementations are asserted to produce the same ledgers.
 *
 * <p>The read side is the part that could have been a new quadratic, so it is measured on its own
 * rather than folded into the total. Deriving demand the obvious way — for each settlement, find its
 * households and count their members — has nothing on the settlement record to make it cheap, and
 * `Households` holds no settlement-to-households index. Walking the households once and bucketing by
 * settlement is linear in total membership; the {@code deriveDemand} column is that walk, and the
 * reason no new index was added.
 *
 * <p>Every fourth person is dead, because a fixture where nobody ever dies would not exercise the
 * liveness lookup this pass exists to perform.
 */
class MeasureHouseholdConsumptionCostTest {

    private static final long SEED = 0xC0FFEE01L;

    /** The world is never consulted, so a cost that needed it would throw rather than be timed. */
    private static final WorldView NO_WORLD = new WorldView() {
        @Override
        public long worldGameTime() {
            throw new AssertionError("household consumption must not read the Minecraft clock");
        }

        @Override
        public boolean isChunkLoaded(int chunkX, int chunkZ) {
            throw new AssertionError("household consumption must not inspect or load chunks");
        }
    };

    /** Two households per settlement, of four members each: a village, not a data centre. */
    private static final int HOUSEHOLDS_PER_SETTLEMENT = 2;

    private static final int MEMBERS_PER_HOUSEHOLD = 4;

    /** Every fourth person is dead, so liveness is genuinely consulted. */
    private static final int DEAD_EVERY = 4;

    /**
     * Food each settlement is stocked with: comfortably above the fixture's demand, so the pass
     * measures the normal affordable path rather than the scarcity branch. A scarcity-shaped
     * measurement would be a different workload, and its arithmetic is pinned by the tests instead.
     */
    private static final long STOCK_PER_SETTLEMENT = 1_000L;

    @Test
    void measureTheConsumptionPassAtRepresentativeWorldSizes() {
        for (int size : new int[] {1_000, 10_000, 100_000}) {
            // Read-only phases mutate nothing, so one world serves all nine rounds of each and the
            // fixture — a million people and 200,000 households at the largest size — is built once
            // rather than nine times.
            WorldSimulation readOnly = world(size);
            long demandDerivation = bestOf(9, () -> deriveDemand(readOnly));
            long aggregation = bestOf(9, () -> aggregateDemand(readOnly));
            assertEquals(size, readOnly.settlements().size(), "the fixture is the size under test");
            assertEquals((long) size, demandBySettlement(readOnly).size(),
                    "every settlement has living members, so every one got a demand bucket");

            // The two mutating implementations each need their own world, because a pass spends food.
            long batched = bestOf(5, () -> batchedPass(world(size)));
            long batchAllocation = allocatedBy(() -> batchedPass(world(size)));
            // The naive path is measured only where it finishes. A per-settlement debit is the same
            // copy-on-write quadratic the production pass measured at 6.4 s for ten thousand
            // settlements, and there is no reason to spend ten minutes confirming it twice.
            long naive = size <= 10_000 ? bestOf(3, () -> naivePass(world(size))) : -1L;
            long naiveAllocation = size <= 10_000 ? allocatedBy(() -> naivePass(world(size))) : -1L;

            System.out.println("consumption n=" + size
                    + " people=" + peopleOf(size)
                    + " households=" + size * HOUSEHOLDS_PER_SETTLEMENT
                    + " deriveDemand=" + duration(demandDerivation)
                    + " aggregateDemand=" + duration(aggregation)
                    + " batchPass=" + duration(batched)
                    + " batchAlloc=" + mebibytes(batchAllocation)
                    + " naivePass=" + (naive < 0L ? "not measured (quadratic)" : duration(naive))
                    + " naiveAlloc=" + mebibytes(naiveAllocation)
                    + " speedup=" + (naive < 0L ? "n/a" : String.format("%.0fx",
                            (double) naive / (double) batched)));
        }
    }

    /**
     * The demand walk on its own: one pass of the households, one liveness lookup per member,
     * counting into a per-settlement bucket.
     *
     * <p>This is the column that had to be linear. The alternative is one household scan per
     * settlement, which has no index to make it cheap and would be a second quadratic before a single
     * ledger is touched.
     */
    private static long deriveDemand(WorldSimulation simulation) {
        long start = System.nanoTime();
        int settlements = demandBySettlement(simulation).size();
        long elapsed = System.nanoTime() - start;
        assertTrue(settlements > 0, "the walk found somebody eating somewhere");
        return elapsed;
    }

    /**
     * The demand walk plus the affordable-debit arithmetic, with no ledger written. The difference
     * between this and the batched pass is the entire cost of applying the result.
     */
    private static long aggregateDemand(WorldSimulation simulation) {
        long start = System.nanoTime();
        Map<SettlementId, Long> demand = demandBySettlement(simulation);
        long planned = 0L;
        for (Settlement settlement : simulation.settlements().all()) {
            long wanted = demand.getOrDefault(settlement.id(), 0L);
            long available = settlement.resources().quantity(ResourceKind.FOOD);
            planned += Math.min(wanted, available);
        }
        long elapsed = System.nanoTime() - start;
        assertEquals((long) simulation.settlements().size() * demandPerSettlement(), planned,
                "the fixture is stocked generously, so every settlement affords its whole demand");
        return elapsed;
    }

    /**
     * The batched pass, which is what the subsystem does: every affordable debit computed first, then
     * one rebuild of the two settlement snapshots.
     */
    private static long batchedPass(WorldSimulation simulation) {
        long start = System.nanoTime();
        new HouseholdConsumptionSubsystem().tick(contextFor(simulation));
        long elapsed = System.nanoTime() - start;
        assertEquals(expectedRemaining(simulation.settlements().size()), heldFood(simulation),
                "every settlement spent exactly its demand, so the pass really did work");
        return elapsed;
    }

    /**
     * The pass as it would be written without the batch commit: one {@code debitResource} per
     * settlement, each rebuilding both snapshots. Kept as the "before" the measurement is against,
     * for the same reason the production harness keeps its own naive path.
     */
    private static long naivePass(WorldSimulation simulation) {
        long start = System.nanoTime();
        Map<SettlementId, Long> demand = demandBySettlement(simulation);
        for (Settlement settlement : simulation.settlements().all()) {
            long wanted = demand.getOrDefault(settlement.id(), 0L);
            long available = settlement.resources().quantity(ResourceKind.FOOD);
            long consumed = Math.min(wanted, available);
            if (consumed > 0L) {
                simulation.settlements().debitResource(settlement.id(), ResourceKind.FOOD, consumed);
            }
        }
        long elapsed = System.nanoTime() - start;
        assertEquals(expectedRemaining(simulation.settlements().size()), heldFood(simulation),
                "the naive path spent exactly what the batched one did");
        return elapsed;
    }

    /** What a settlement is left with after one pass: its stock less exactly its demand. */
    private static long expectedRemaining(int settlements) {
        return (long) settlements * STOCK_PER_SETTLEMENT - (long) settlements * demandPerSettlement();
    }

    /** The demand walk, mirroring the subsystem's own derivation. */
    private static Map<SettlementId, Long> demandBySettlement(WorldSimulation simulation) {
        Map<SettlementId, Long> demand = new java.util.HashMap<>();
        for (Household household : simulation.households().all()) {
            long living = 0L;
            for (PersonId member : household.members()) {
                Person person = simulation.persons().find(member).orElse(null);
                if (person != null && person.alive()) {
                    living++;
                }
            }
            if (living > 0L) {
                demand.merge(household.settlementId(), living, Long::sum);
            }
        }
        return demand;
    }

    /** What the fixture's settlements demand per pass: two households of four, one in four dead. */
    private static long demandPerSettlement() {
        long perHousehold = MEMBERS_PER_HOUSEHOLD - (MEMBERS_PER_HOUSEHOLD + DEAD_EVERY - 1) / DEAD_EVERY;
        return perHousehold * HOUSEHOLDS_PER_SETTLEMENT;
    }

    private static int peopleOf(int settlements) {
        return settlements * HOUSEHOLDS_PER_SETTLEMENT * MEMBERS_PER_HOUSEHOLD;
    }

    /**
     * A world of settlements, each with two four-person households and a generous food stock, so the
     * pass measures the normal path rather than the scarcity branch.
     */
    private static WorldSimulation world(int settlements) {
        List<Settlement> settlementRecords = new ArrayList<>(settlements);
        List<Person> people = new ArrayList<>(peopleOf(settlements));
        List<Household> households = new ArrayList<>(settlements * HOUSEHOLDS_PER_SETTLEMENT);
        long nextPersonId = 1L;
        long nextHouseholdId = 1L;
        for (int index = 1; index <= settlements; index++) {
            SettlementId id = SettlementId.of(index);
            settlementRecords.add(new Settlement(id, "S" + index, SimulationTime.ZERO,
                    WorldPosition.overworld(index % 4_096, index / 4_096)));
            for (int house = 0; house < HOUSEHOLDS_PER_SETTLEMENT; house++) {
                HouseholdId householdId = HouseholdId.of(nextHouseholdId++);
                List<PersonId> members = new ArrayList<>(MEMBERS_PER_HOUSEHOLD);
                for (int seat = 0; seat < MEMBERS_PER_HOUSEHOLD; seat++) {
                    long personId = nextPersonId++;
                    boolean dead = personId % DEAD_EVERY == 0L;
                    members.add(PersonId.of(personId));
                    people.add(new Person(PersonId.of(personId), "P" + personId, id, !dead, 0L,
                            false, List.of(), Optional.empty(), Optional.empty()));
                }
                households.add(new Household(householdId, id, List.copyOf(members), Optional.empty()));
            }
        }
        return new WorldSimulation(new SimulationContext(SimulationTime.ZERO, NO_WORLD,
                Settlements.restore(stock(settlementRecords)), WorldHistory.empty(),
                new SimulationRandom(SEED), Persons.restore(people), Buildings.empty(),
                Households.restore(households)), List.of());
    }

    /**
     * The settlement records with a stock comfortably above the fixture's demand, so the normal
     * affordable path is what runs rather than the scarcity branch. A scarcity-shaped measurement
     * would be a different workload and is not what this harness is for.
     */
    private static List<Settlement> stock(List<Settlement> settlements) {
        List<Settlement> stocked = new ArrayList<>(settlements.size());
        for (Settlement settlement : settlements) {
            stocked.add(new Settlement(settlement.id(), settlement.name(), settlement.foundedAt(),
                    settlement.location(), settlement.population(), settlement.subsistenceCapacity(),
                    ResourceLedger.of(ResourceKind.FOOD, STOCK_PER_SETTLEMENT)));
        }
        return stocked;
    }

    private static SimulationContext contextFor(WorldSimulation simulation) {
        return new SimulationContext(SimulationTime.of(SimulationTime.TICKS_PER_DAY), NO_WORLD,
                simulation.settlements(), simulation.history(), new SimulationRandom(SEED),
                simulation.persons(), simulation.buildings(), simulation.households());
    }

    private static long heldFood(WorldSimulation simulation) {
        long total = 0L;
        for (Settlement settlement : simulation.settlements().all()) {
            total += settlement.resources().quantity(ResourceKind.FOOD);
        }
        return total;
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
