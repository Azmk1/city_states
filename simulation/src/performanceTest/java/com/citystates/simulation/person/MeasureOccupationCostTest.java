package com.citystates.simulation.person;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.citystates.simulation.SimulationContext;
import com.citystates.simulation.SimulationRandom;
import com.citystates.simulation.SimulationTime;
import com.citystates.simulation.WorldPosition;
import com.citystates.simulation.WorldSimulation;
import com.citystates.simulation.WorldView;
import com.citystates.simulation.building.Building;
import com.citystates.simulation.building.BuildingId;
import com.citystates.simulation.building.BuildingProjection;
import com.citystates.simulation.building.BuildingType;
import com.citystates.simulation.building.Buildings;
import com.citystates.simulation.building.Construction;
import com.citystates.simulation.data.SimulationData;
import com.citystates.simulation.history.WorldHistory;
import com.citystates.simulation.household.Household;
import com.citystates.simulation.household.HouseholdId;
import com.citystates.simulation.household.Households;
import com.citystates.simulation.settlement.Settlement;
import com.citystates.simulation.settlement.SettlementId;
import com.citystates.simulation.settlement.Settlements;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;

/**
 * Prints machine observations only; no hardware-specific threshold is asserted.
 *
 * <p>The question is what occupation costs to read, what the three labor queries cost as a
 * population grows, and what a workplace reference adds to a save and a restore. Every derived query
 * is an O(people) scan today, so the useful measurement is the scan's own shape at scale and the
 * cost of the one person-level lookup that is O(1) — not a number to defend.
 */
class MeasureOccupationCostTest {

    private static final SettlementId AQUILEIA = SettlementId.of(1L);
    private static final WorldPosition SETTLEMENT_ANCHOR = WorldPosition.overworld(16, 16);
    private static final int ROUNDS = 5;
    private static final int LOOKUPS = 100_000;
    private static final long SEED = 0x51ECA710L;
    private static final com.sun.management.ThreadMXBean ALLOCATIONS = allocationBean();

    /** A fixture in which no occupation question may consult the world. */
    private static final WorldView NO_WORLD = new WorldView() {
        @Override
        public long worldGameTime() {
            throw new AssertionError("an occupation measurement must not read game time");
        }

        @Override
        public boolean isChunkLoaded(int chunkX, int chunkZ) {
            throw new AssertionError("an occupation measurement must not inspect or load chunks");
        }
    };

    @Test
    void measureOccupationAtRepresentativeWorldSizes() {
        for (int size : List.of(1_000, 10_000, 100_000)) {
            Fixture fixture = fixture(size);
            WorldSimulation simulation = fixture.simulation();
            PersonId target = PersonId.of(size);
            PersonId firstLaborer = PersonId.of(1L);
            BuildingId busiestWorkplace = BuildingId.of(1L);

            simulation.occupationOf(target).orElseThrow();
            simulation.workersIn(AQUILEIA);
            simulation.workersOfKind(AQUILEIA, OccupationKind.LABORER);
            simulation.workersAtWorkplace(busiestWorkplace);

            long lookupNanos = Long.MAX_VALUE;
            // The checksum is compared against the same expected value, multiplied the same way, so
            // the assertion wraps exactly as the accumulation does and the loop cannot be elided.
            long expectedChecksum = Occupation.craftsman(BuildingId.of((size + 1L) / 2L))
                    .hashCode() * (long) LOOKUPS;
            for (int round = 0; round < ROUNDS; round++) {
                long checksum = 0L;
                long start = System.nanoTime();
                for (int i = 0; i < LOOKUPS; i++) {
                    checksum += simulation.persons().find(target).orElseThrow().occupation().hashCode();
                }
                long elapsed = System.nanoTime() - start;
                assertEquals(expectedChecksum, checksum);
                lookupNanos = Math.min(lookupNanos, elapsed);
            }

            long workersNanos = Long.MAX_VALUE;
            long kindNanos = Long.MAX_VALUE;
            long workplaceNanos = Long.MAX_VALUE;
            for (int round = 0; round < ROUNDS; round++) {
                long start = System.nanoTime();
                assertEquals(size, simulation.workersIn(AQUILEIA).size());
                workersNanos = Math.min(workersNanos, System.nanoTime() - start);

                start = System.nanoTime();
                assertEquals(size / 2, simulation.workersOfKind(AQUILEIA, OccupationKind.LABORER).size());
                kindNanos = Math.min(kindNanos, System.nanoTime() - start);

                start = System.nanoTime();
                assertEquals(2, simulation.workersAtWorkplace(busiestWorkplace).size());
                workplaceNanos = Math.min(workplaceNanos, System.nanoTime() - start);
            }

            SimulationData data = save(simulation);
            long validateNanos = Long.MAX_VALUE;
            long validateAlloc = -1L;
            long restoreNanos = Long.MAX_VALUE;
            long restoreAlloc = -1L;
            for (int round = 0; round < ROUNDS; round++) {
                long beforeValidateAlloc = allocatedBytes();
                long validateStart = System.nanoTime();
                new SimulationData(SimulationData.CURRENT_VERSION, data.tick(), data.seed(),
                        data.settlements(), data.people(), data.buildings(), data.households(), data.history());
                long validateElapsed = System.nanoTime() - validateStart;
                long validationAllocation = allocatedSince(beforeValidateAlloc);
                if (validateElapsed < validateNanos) {
                    validateNanos = validateElapsed;
                    validateAlloc = validationAllocation;
                }

                long beforeAlloc = allocatedBytes();
                long restoreStart = System.nanoTime();
                Persons people = Persons.restore(data.people());
                Households households = Households.restore(data.households());
                Buildings buildings = Buildings.restore(data.buildings());
                Settlements settlements = Settlements.restore(data.settlements());
                WorldHistory history = WorldHistory.restore(data.history());
                long elapsed = System.nanoTime() - restoreStart;
                long allocation = allocatedSince(beforeAlloc);
                if (elapsed < restoreNanos) {
                    restoreNanos = elapsed;
                    restoreAlloc = allocation;
                }
                assertEquals(size, people.size());
                assertEquals(Occupation.laborer(busiestWorkplace),
                        people.occupationOf(firstLaborer).orElseThrow(),
                        "the occupation survives the abstract restore path");
                assertEquals(Occupation.craftsman(BuildingId.of((size + 1L) / 2L)),
                        people.occupationOf(target).orElseThrow());
                assertEquals(size / 2, buildings.size());
                assertEquals(size / 2, households.size());
                assertEquals(1, settlements.size());
                assertTrue(history.isEmpty());
            }

            // The identities the numbers are about, asserted rather than assumed.
            assertEquals(Occupation.laborer(busiestWorkplace),
                    simulation.occupationOf(firstLaborer).orElseThrow());
            assertEquals(Occupation.craftsman(BuildingId.of((size + 1L) / 2L)),
                    simulation.occupationOf(target).orElseThrow());
            assertEquals(0, simulation.workersOfKind(AQUILEIA, OccupationKind.UNASSIGNED).size());
            assertEquals(size, simulation.workersIn(AQUILEIA).size());
            assertEquals(0, simulation.workersAtWorkplace(BuildingId.of(size + 1L)).size());

            System.out.printf("occupation n=%d lookup=%.1fns workersIn=%.3fms workersByKind=%.3fms "
                            + "workersAtWorkplace=%.3fms saveValidate=%.3fms saveAlloc=%s "
                            + "restore=%.3fms restoreAlloc=%s%n",
                    size, lookupNanos / (double) LOOKUPS, workersNanos / 1_000_000.0,
                    kindNanos / 1_000_000.0, workplaceNanos / 1_000_000.0,
                    validateNanos / 1_000_000.0, mebibytes(validateAlloc),
                    restoreNanos / 1_000_000.0, mebibytes(restoreAlloc));
        }
    }

    private static SimulationData save(WorldSimulation simulation) {
        return new SimulationData(SimulationData.CURRENT_VERSION, simulation.tickCount(), simulation.randomSeed(),
                simulation.settlements().all(), simulation.persons().all(), simulation.buildings().all(),
                simulation.households().all(), simulation.history().all());
    }

    /**
     * One settlement, one workplace and one household per two people, and one role in two, so the
     * by-kind query answers half the world while the busiest workplace holds exactly two workers.
     */
    private static Fixture fixture(int size) {
        Settlement settlement = new Settlement(AQUILEIA, "A", SimulationTime.ZERO, SETTLEMENT_ANCHOR);
        List<Person> people = new ArrayList<>(size);
        List<Household> households = new ArrayList<>(size / 2);
        List<Building> buildings = new ArrayList<>(size / 2);
        for (long id = 1; id <= size; id++) {
            // The kind follows the person and the workplace is shared by each pair, so the by-kind
            // query answers half the world and the busiest workplace holds exactly two workers.
            boolean laborer = id % 2L == 1L;
            long workplace = (id + 1L) / 2L;
            BuildingId workplaceId = BuildingId.of(workplace);
            if (id % 2L == 1L) {
                buildings.add(new Building(workplaceId, BuildingType.HALL, AQUILEIA,
                        WorldPosition.overworld((int) (100 + workplace * 16L), 112), 64,
                        new Construction(Construction.DEFAULT_REQUIRED_WORK, Construction.DEFAULT_REQUIRED_WORK),
                        BuildingProjection.notStarted()));
                households.add(new Household(HouseholdId.of(workplace), AQUILEIA,
                        List.of(PersonId.of(id)), Optional.of(workplaceId)));
            }
            people.add(new Person(PersonId.of(id), "P" + id, AQUILEIA, true, 0L, false, List.of(),
                    Optional.empty(), Optional.empty(), PersonLocation.atSettlement(),
                    laborer ? Occupation.laborer(workplaceId) : Occupation.craftsman(workplaceId)));
        }
        WorldSimulation simulation = new WorldSimulation(new SimulationContext(SimulationTime.ZERO, NO_WORLD,
                Settlements.restore(List.of(settlement)), WorldHistory.empty(), new SimulationRandom(SEED),
                Persons.restore(List.copyOf(people)), Buildings.restore(List.copyOf(buildings)),
                Households.restore(List.copyOf(households))), List.of());
        return new Fixture(simulation);
    }

    private static String mebibytes(long bytes) {
        return bytes < 0 ? "n/a" : String.format("%.2fMiB", bytes / (1024.0 * 1024.0));
    }

    private static long allocatedBytes() {
        return ALLOCATIONS == null ? -1L
                : ALLOCATIONS.getThreadAllocatedBytes(Thread.currentThread().threadId());
    }

    private static long allocatedSince(long before) {
        long after = allocatedBytes();
        return before < 0 || after < 0 ? -1L : after - before;
    }

    private static com.sun.management.ThreadMXBean allocationBean() {
        try {
            java.lang.management.ThreadMXBean bean = java.lang.management.ManagementFactory.getThreadMXBean();
            if (bean instanceof com.sun.management.ThreadMXBean allocated) {
                if (!allocated.isThreadAllocatedMemoryEnabled()) {
                    allocated.setThreadAllocatedMemoryEnabled(true);
                }
                return allocated.isThreadAllocatedMemoryEnabled() ? allocated : null;
            }
        } catch (UnsupportedOperationException | SecurityException unavailable) {
            return null;
        }
        return null;
    }

    private record Fixture(WorldSimulation simulation) {
    }
}
