package com.citystates.simulation.resource;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import com.citystates.simulation.SimulationContext;
import com.citystates.simulation.SimulationRandom;
import com.citystates.simulation.SimulationTime;
import com.citystates.simulation.WorldPosition;
import com.citystates.simulation.WorldSimulation;
import com.citystates.simulation.WorldView;
import com.citystates.simulation.data.SimulationData;
import com.citystates.simulation.history.WorldHistory;
import com.citystates.simulation.person.Persons;
import com.citystates.simulation.building.Buildings;
import com.citystates.simulation.household.Households;
import com.citystates.simulation.settlement.Settlement;
import com.citystates.simulation.settlement.SettlementId;
import com.citystates.simulation.settlement.Settlements;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * What the resource ledger costs, at the settlement counts a world can plausibly reach.
 *
 * <p>Run with {@code --info} to read the figures. A benchmark is a record, not a gate: nothing here
 * asserts a duration. What it does assert is every count it reports, so that a fast number cannot
 * be a number for the wrong thing.
 *
 * <p>The question this harness exists to answer is narrow. A ledger is a few longs on a record that
 * already exists, so the only cost it could add is the one every other settlement field already
 * pays: replacing one record in an immutable collection copies the collection. That is the shape
 * reported below, at 1,000, 10,000 and 100,000 settlements, together with what it implies for a
 * whole-world accounting pass.
 *
 * <p><b>What the figures show, and what was done about it.</b> One credit is linear in the number
 * of settlements and allocates roughly the size of the whole collection, which is the
 * copy-on-write commit every single-record change in this codebase makes and the same shape
 * {@code Persons} single-record operations pay. A whole-world accounting pass through that path is
 * quadratic: 31 seconds for 10,000 settlements, and tens of minutes extrapolated for 100,000. That
 * is a real cost, and it is deliberately not fixed here. Nothing in this slice sweeps settlements —
 * a credit or a debit is one operator request against one settlement — so the quadratic pass is a
 * cost no current caller pays. The moment a production or consumption system needs a sweep, the fix
 * already exists in this class and has been measured: {@code applySubsistenceDrift} rebuilds the two
 * snapshots once for the whole world, exactly as the retired daily population step did. See
 * {@code docs/PERFORMANCE.md}.
 */
class MeasureResourceLedgerCostTest {

    private static final long SEED = 0x5EEDBEEFL;
    private static final int[] SIZES = {1_000, 10_000, 100_000};

    /** The world is never consulted, so a cost that needed it would throw rather than be timed. */
    private static final WorldView NO_WORLD = new WorldView() {
        @Override
        public long worldGameTime() {
            throw new AssertionError("resource accounting must not read the Minecraft clock");
        }

        @Override
        public boolean isChunkLoaded(int chunkX, int chunkZ) {
            throw new AssertionError("resource accounting must not inspect or load chunks");
        }
    };

    @Test
    void measureTheLedgerAtRepresentativeWorldSizes() {
        for (int size : SIZES) {
            WorldSimulation empty = world(settlements(size, false));
            WorldSimulation loaded = world(settlements(size, true));

            // A lookup is a read: it must not be paying the write path's price.
            long lookup = bestOf(9, () -> readEveryQuantity(empty));
            long oneCredit = bestOfOnFreshWorld(size, MeasureResourceLedgerCostTest::creditOnce);
            long oneDebit = bestOfOnFreshWorld(size, MeasureResourceLedgerCostTest::debitOnce);
            long oneCreditAllocation = allocatedBy(
                    () -> creditOnce(world(settlements(size, true))));

            System.out.println("resource n=" + size
                    + " lookupEach=" + duration(lookup)
                    + " perLookup=" + String.format("%.0fns", (double) lookup / size)
                    + " oneCredit=" + duration(oneCredit)
                    + " oneDebit=" + duration(oneDebit)
                    + " oneCreditAlloc=" + mebibytes(oneCreditAllocation));
        }

        // Restore is the load path, and it is the one place the ledger's size is paid in full. The
        // two figures are the same work with and without a populated ledger, so their difference is
        // the ledger's cost — and a negative one is not a saving, it is the difference sitting below
        // this measurement's own noise.
        for (int size : SIZES) {
            List<Settlement> emptyLedgers = settlements(size, false);
            List<Settlement> fullLedgers = settlements(size, true);
            long restoreEmpty = bestOf(5, () -> restore(emptyLedgers));
            long restoreFull = bestOf(5, () -> restore(fullLedgers));
            System.out.println("resource restore n=" + size
                    + " emptyLedger=" + duration(restoreEmpty)
                    + " twoKindLedger=" + duration(restoreFull)
                    + " ledgerDeltaPerSettlement="
                    + String.format("%.0fB", (double) (restoreFull - restoreEmpty) / size)
                    + " (below the noise floor is a negative figure)");
        }

        // The many-settlement accounting pass, done the only way the model currently offers: one
        // operation per settlement. A credit and a debit per settlement, at sizes where the answer
        // is still a measurement rather than a coffee break; the 100,000 figure is extrapolated from
        // the measured per-operation cost and labelled as such.
        for (int size : new int[] {1_000, 10_000}) {
            long pass = bestOf(3, () -> accountingPass(size));
            System.out.println("resource accountingPass n=" + size
                    + " creditThenDebitEach=" + duration(pass)
                    + " perSettlement=" + String.format("%.1fus", (double) pass / size / 1000.0));
        }
        WorldSimulation big = world(settlements(100_000, true));
        long oneOp = bestOfOnFreshWorld(100_000, MeasureResourceLedgerCostTest::creditOnce);
        System.out.println("resource accountingPass n=100000"
                + " perSettlement=" + String.format("%.1fus", (double) oneOp / 1000.0)
                + " wholePassExtrapolated=" + elapsed(oneOp * 100_000L)
                + " (extrapolated from the measured single credit, not measured end to end)");
    }

    /**
     * One quantity per settlement: the read path an accounting report and a later production pass
     * both sit on.
     */
    private static long readEveryQuantity(WorldSimulation simulation) {
        List<SettlementId> ids = simulation.settlements().ids();
        long start = System.nanoTime();
        long total = 0L;
        for (SettlementId id : ids) {
            total += simulation.resourceQuantity(id, ResourceKind.FOOD);
        }
        long elapsed = System.nanoTime() - start;
        assertEquals(0L, total, "the fixture starts with no resources, so every lookup is zero");
        return elapsed;
    }

    /**
     * A single credit. This is the measurement the whole design question rests on: it is one
     * {@code Math.addExact} and one new map, plus whatever replacing a record in an immutable
     * collection costs.
     */
    private static long creditOnce(WorldSimulation simulation) {
        SettlementId first = simulation.settlements().ids().get(0);
        long start = System.nanoTime();
        simulation.creditResource(first, ResourceKind.FOOD, 1L);
        long elapsed = System.nanoTime() - start;
        assertEquals(1L, simulation.resourceQuantity(first, ResourceKind.FOOD),
                "the credit was applied exactly once to the settlement it named");
        return elapsed;
    }

    /** A single debit, on a world that was credited first so the debit is never a refusal. */
    private static long debitOnce(WorldSimulation simulation) {
        SettlementId first = simulation.settlements().ids().get(0);
        simulation.creditResource(first, ResourceKind.FOOD, 2L);
        long start = System.nanoTime();
        simulation.debitResource(first, ResourceKind.FOOD, 1L);
        long elapsed = System.nanoTime() - start;
        assertEquals(1L, simulation.resourceQuantity(first, ResourceKind.FOOD),
                "the debit removed exactly the amount asked for");
        return elapsed;
    }

    /**
     * A whole-world accounting pass, expressed without inventing any production: every settlement
     * is credited one unit and debited the same one, which is the shape a later reporting or
     * sweeping system would have and the cost of nothing happening.
     */
    private static long accountingPass(int size) {
        WorldSimulation simulation = world(settlements(size, true));
        List<SettlementId> ids = simulation.settlements().ids();
        long before = totalFood(simulation, ids);
        long start = System.nanoTime();
        for (SettlementId id : ids) {
            simulation.creditResource(id, ResourceKind.FOOD, 1L);
            simulation.debitResource(id, ResourceKind.FOOD, 1L);
        }
        long elapsed = System.nanoTime() - start;
        assertEquals(before, totalFood(simulation, ids),
                "a credit and a matching debit left every settlement holding what it held");
        return elapsed;
    }

    private static long totalFood(WorldSimulation simulation, List<SettlementId> ids) {
        long held = 0L;
        for (SettlementId id : ids) {
            held += simulation.resourceQuantity(id, ResourceKind.FOOD);
        }
        return held;
    }

    /**
     * Settlement records, restored rather than created through the API.
     *
     * <p>Creation rebuilds both snapshots per call, so a 100,000-settlement fixture built that way
     * would spend its whole time in its own construction. Half the settlements carry a two-kind
     * ledger, which is what makes the restore comparison above a comparison of the ledger's cost
     * rather than of the fixture's.
     */
    private static List<Settlement> settlements(int size, boolean withLedger) {
        List<Settlement> settlements = new ArrayList<>(size);
        for (int index = 1; index <= size; index++) {
            ResourceLedger ledger = withLedger && index % 2 == 0
                    ? ResourceLedger.of(ResourceKind.FOOD, index).credited(ResourceKind.TIMBER, index)
                    : ResourceLedger.EMPTY;
            settlements.add(new Settlement(SettlementId.of(index), "S" + index, SimulationTime.ZERO,
                    WorldPosition.overworld(index % 4_096, index / 4_096), 100L, 200L, ledger));
        }
        return settlements;
    }

    private static WorldSimulation world(List<Settlement> settlements) {
        return new WorldSimulation(new SimulationContext(SimulationTime.ZERO, NO_WORLD,
                Settlements.restore(settlements), WorldHistory.empty(), new SimulationRandom(SEED),
                Persons.empty(), Buildings.empty(), Households.empty()), List.of());
    }

    /**
     * The load path for one save: a document, then the collection. Measured together because that
     * is what a load does, and the document's own validation is part of it.
     */
    private static long restore(List<Settlement> settlements) {
        long start = System.nanoTime();
        SimulationData data = new SimulationData(SimulationData.CURRENT_VERSION, 0L, SEED, settlements,
                List.of(), List.of(), List.of(), List.of());
        Settlements restored = Settlements.restore(data.settlements());
        long elapsed = System.nanoTime() - start;
        assertEquals(settlements.size(), restored.size(), "every settlement came back");
        return elapsed;
    }

    /** A refused credit must leave the ledger exactly as it was; the harness checks it once. */
    @Test
    void aRefusedCreditChangesNothing() {
        WorldSimulation simulation = world(settlements(4, false));
        SettlementId id = simulation.settlements().ids().get(0);
        simulation.creditResource(id, ResourceKind.FOOD, 10L);
        Settlement before = simulation.settlements().find(id).orElseThrow();
        assertThrows(IllegalArgumentException.class,
                () -> simulation.debitResource(id, ResourceKind.FOOD, 11L));
        assertEquals(before, simulation.settlements().find(id).orElseThrow(),
                "an overdraft left the settlement record byte for byte as it was");
    }

    /**
     * Best of nine, each round on a freshly built world.
     *
     * <p>A credit is a mutation, so timing nine of them on one fixture would measure the second
     * round's copy of a collection the first had already rebuilt, and the assertion would be wrong
     * as well. The fixture is built before the clock starts, as everywhere else in this repository's
     * harnesses.
     */
    private static long bestOfOnFreshWorld(int size, Action action) {
        long best = Long.MAX_VALUE;
        for (int round = 0; round < 9; round++) {
            WorldSimulation simulation = world(settlements(size, true));
            best = Math.min(best, action.run(simulation));
        }
        return best;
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
        return nanos >= 1_000_000L
                ? String.format("%.3fms", nanos / 1_000_000.0)
                : String.format("%.1fus", nanos / 1_000.0);
    }

    /** The same, for a figure large enough that milliseconds stop being readable. */
    private static String elapsed(long nanos) {
        if (nanos >= 60L * 1_000_000_000L) {
            return String.format("%.1fmin", nanos / 1_000_000_000.0 / 60.0);
        }
        if (nanos >= 1_000_000_000L) {
            return String.format("%.1fs", nanos / 1_000_000_000.0);
        }
        return duration(nanos);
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

    @FunctionalInterface
    private interface Action {
        long run(WorldSimulation simulation);
    }
}
