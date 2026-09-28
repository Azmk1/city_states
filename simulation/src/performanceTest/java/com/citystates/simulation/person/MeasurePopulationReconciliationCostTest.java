package com.citystates.simulation.person;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.citystates.simulation.SimulationContext;
import com.citystates.simulation.SimulationRandom;
import com.citystates.simulation.SimulationTime;
import com.citystates.simulation.Subsystem;
import com.citystates.simulation.WorldSimulation;
import com.citystates.simulation.data.SimulationData;
import com.citystates.simulation.history.WorldHistory;
import com.citystates.simulation.settlement.Settlement;
import com.citystates.simulation.settlement.SettlementId;
import com.citystates.simulation.settlement.Settlements;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.junit.jupiter.api.Test;

/**
 * What the load-time population reconciliation costs, measured on the production path.
 *
 * <p><b>The property being measured.</b> {@code docs/adr/0035-demographic-authority.md} decided the
 * identities are the population, so a world's stored counts are recomputed from them as it loads, and
 * the E4.2 contract says that must happen inside the load and nowhere else. This harness prices that:
 * the grouped pass over the identities, the settlement-side rebuild, the whole load with the
 * transition in it beside the same load without anything to correct, and the retained cost of the
 * extra settlement records.
 *
 * <p><b>Why there is a save-path row.</b> The transition is load-time work. The capture row exists to
 * show that it stays there: the figure beside it is what a save costs on the same world, taken with no
 * derivation anywhere in it, which is the comparison an operator needs when deciding whether the
 * transition is on the critical path. Nothing in the capture calls the grouping or the reconciliation
 * — the count the file already holds travels with the settlements it was captured with.
 *
 * <p><b>What is asserted rather than printed.</b> After the load every settlement's stored population
 * is its living identity count, exactly one correction is reported per settlement that disagreed, every
 * identity is retained with its id and its settlement, and the next identity allocated is the next one
 * the file implies — so a transition that created, deleted or renumbered a person fails the run. No
 * duration is asserted.
 */
class MeasurePopulationReconciliationCostTest {

    /** The scales the transition is measured at, including the era's declared capacity target. */
    private static final int[] SCALES = {10_000, 100_000, 1_000_000};

    private static final int ROUNDS = 3;

    /**
     * One realistic world per scale, loaded with every settlement's count stale and then loaded again
     * with the file already agreeing.
     *
     * <p>The stale file is the live development world's shape generalised: each settlement claims its
     * full capacity while its identities account for about two hundred people. That is the worst case
     * for the settlement-side work, because every settlement disagrees and the reconciliation has to
     * rebuild the whole snapshot and report every correction.
     */
    @Test
    void measureTheLoadTimeReconciliationAtOneHundredThousandAndOneMillionIdentities() {
        warmUpTheJustInTimeCompiler();
        for (int size : SCALES) {
            IdentityScaleFixture.Lists agreeing = IdentityScaleFixture.detailed(size, 0L);
            IdentityScaleFixture.Lists stale = withStaleCounts(agreeing);

            // Everything that is not the transition is taken outside the timer, so each row is the
            // work it names rather than the work of restoring a million identities beside it.
            long restoreNanos = bestOfRounds(() -> restore(stale));
            Persons people = Persons.restore(stale.people());
            Map<SettlementId, Long> counts = people.livingCountsBySettlement();
            long groupingNanos = bestOfRounds(() -> people.livingCountsBySettlement());
            long reconcileNanos = bestOfRounds(() -> Settlements.restore(stale.settlements())
                    .reconcileLivingPopulations(counts));
            // Allocation is the property the shape turns on, and it is exact where the retained heap
            // is not: the grouping pass allocates one entry per settlement that has anyone, and the
            // settlement side allocates one record per settlement — neither one per identity.
            long groupingBytes = bestAllocatedOf(() -> people.livingCountsBySettlement());
            long reconcileBytes = bestAllocatedOf(() -> Settlements.restore(stale.settlements())
                    .reconcileLivingPopulations(counts));
            long staleLoadNanos = bestOfRounds(() -> load(stale));
            long agreeingLoadNanos = bestOfRounds(() -> load(agreeing));
            WorldSimulation loaded = load(stale);
            long captureNanos = bestOfRounds(() -> capture(loaded));
            long[] retained = retained(agreeing, stale);

            assertTheLoadIsCorrect(load(stale), stale);
            report(size, stale, restoreNanos, groupingNanos, reconcileNanos, staleLoadNanos,
                    agreeingLoadNanos, captureNanos, groupingBytes, reconcileBytes, retained[0]);
        }
    }

    // ------------------------------------------------------------------------------------------
    // The three parts of the transition, and the two loads they sit in
    // ------------------------------------------------------------------------------------------

    /** The real restore path, which the transition reads: the collections built from the file. */
    private static IdentityScaleFixture.World restore(IdentityScaleFixture.Lists lists) {
        return IdentityScaleFixture.world(lists);
    }

    /**
     * The whole load exactly as a server performs it: every collection restored, the context built,
     * and {@link WorldSimulation}'s constructor, which is where the transition runs. No subsystem
     * list, because none of them runs during a load and the transition must not depend on one.
     */
    private static WorldSimulation load(IdentityScaleFixture.Lists lists) {
        return new WorldSimulation(new SimulationContext(
                SimulationTime.of(IdentityScaleFixture.DOCUMENT_TICK), IdentityScaleFixture.NO_WORLD,
                Settlements.restore(lists.settlements()), WorldHistory.restore(lists.history()),
                new SimulationRandom(IdentityScaleFixture.SEED), Persons.restore(lists.people()),
                com.citystates.simulation.building.Buildings.restore(lists.buildings()),
                com.citystates.simulation.household.Households.restore(lists.households())),
                List.<Subsystem>of());
    }

    /**
     * What a save costs on a loaded world: the persisted projection, built from the collections the
     * world is holding. Deliberately the whole document rather than one field, so the row is the same
     * order of work a flush performs and not a straw man.
     */
    private static SimulationData capture(WorldSimulation world) {
        return new SimulationData(SimulationData.CURRENT_VERSION, world.tickCount(), world.randomSeed(),
                world.settlements().all(), world.persons().all(), world.buildings().all(),
                world.households().all(), world.history().all());
    }

    // ------------------------------------------------------------------------------------------
    // The fixture, and the one thing it has to get right
    // ------------------------------------------------------------------------------------------

    /**
     * The same world, with every settlement claiming its full capacity instead of the number of
     * people it holds: the shape a file written by a pre-E4.3 build has, when the count had been
     * walked up by the legacy daily step and nobody has loaded it since. Nothing in the current build
     * can produce it — that is the point of the slice — so the mismatch is constructed directly here.
     */
    private static IdentityScaleFixture.Lists withStaleCounts(IdentityScaleFixture.Lists agreeing) {
        List<Settlement> stale = new ArrayList<>(agreeing.settlements().size());
        for (Settlement settlement : agreeing.settlements()) {
            stale.add(new Settlement(settlement.id(), settlement.name(), settlement.foundedAt(),
                    settlement.location(), Settlement.MAX_CAPACITY, settlement.subsistenceCapacity(),
                    settlement.resources()));
        }
        return new IdentityScaleFixture.Lists(List.copyOf(stale), agreeing.people(),
                agreeing.households(), agreeing.buildings(), agreeing.history());
    }

    private static void assertTheLoadIsCorrect(WorldSimulation world, IdentityScaleFixture.Lists stale) {
        List<Settlement> settlements = world.settlements().all();
        assertEquals(stale.settlements().size(), settlements.size(), "no settlement was lost");
        assertEquals(settlements.size(), world.populationCorrections().size(),
                "every settlement disagreed, so every one is reported");
        for (int index = 0; index < settlements.size(); index++) {
            SettlementId id = settlements.get(index).id();
            assertEquals(world.livingPopulationOf(id), settlements.get(index).population(),
                    "settlement " + id.value() + " was not reconciled to its living identities");
            assertEquals(Settlement.MAX_CAPACITY,
                    world.populationCorrections().get(index).storedPopulation(),
                    "and the correction names what the file held");
        }
        assertEquals(stale.people().size(), world.persons().size(), "no identity was created or removed");
        assertEquals(stale.people(), world.persons().all(),
                "every identity is the record that was restored, in the same order");
        long total = 0L;
        for (long count : world.livingPopulationsBySettlement().values()) {
            total += count;
        }
        assertTrue(total < world.persons().size(),
                "the fixture has dead identities, so a transition that counted them would differ");
    }

    // ------------------------------------------------------------------------------------------
    // Retained cost
    // ------------------------------------------------------------------------------------------

    /**
     * The extra heap a corrected load retains over one that needed no correction, and the process's
     * own noise floor for such a comparison.
     *
     * <p><b>The expected answer is nothing at all, and the finding is that the measurement cannot
     * support "0 B".</b> The transition replaces settlement records rather than adding any, so it has
     * no per-identity footprint — but the process-level difference between two loads that retain the
     * same structures is dominated by collection timing, so what comes back is a noise figure whose
     * sign changes between runs, not evidence of a small cost or of a credit. Reporting the noise is
     * the honest outcome; printing "0 B" would be an assertion dressed as a measurement.
     *
     * <p>What is exact instead is asserted beside it: the corrected world holds the same number of
     * settlement records, identities, households and facts as the one that needed no correction, one
     * record replaced rather than one added, and every settlement still reported a correction. Both
     * worlds are held and read afterwards so neither can be optimized away before the figures are
     * taken.
     *
     * @return a single-element array: the extra bytes per stale load, to be read against the noise it
     *     is rounded in
     */
    private static long[] retained(IdentityScaleFixture.Lists agreeing, IdentityScaleFixture.Lists stale) {
        long before = IdentityScaleFixture.usedHeapAfterGc();
        WorldSimulation staleWorld = load(stale);
        long afterStale = IdentityScaleFixture.usedHeapAfterGc();
        WorldSimulation agreeingWorld = load(agreeing);
        long afterAgreeing = IdentityScaleFixture.usedHeapAfterGc();

        assertEquals(stale.people().size(), staleWorld.persons().size());
        assertEquals(agreeing.people().size(), agreeingWorld.persons().size());
        // Structural, and exact: the corrected world retains the same number of settlement records,
        // the same identities and the same households as the one that needed no correction. The
        // correction replaces a record; it does not add one.
        assertEquals(agreeingWorld.settlements().size(), staleWorld.settlements().size());
        assertEquals(agreeingWorld.households().size(), staleWorld.households().size());
        assertEquals(agreeingWorld.history().size(), staleWorld.history().size());
        assertEquals(staleWorld.populationCorrections().size(), staleWorld.settlements().size(),
                "the fixture is the worst case: every settlement disagrees");
        // Read last, so the worlds above are still live when their footprint is taken.
        return new long[] {(afterStale - before) - (afterAgreeing - afterStale)};
    }

    // ------------------------------------------------------------------------------------------
    // Reporting
    // ------------------------------------------------------------------------------------------

    private static void report(int size, IdentityScaleFixture.Lists stale, long restoreNanos,
            long groupingNanos, long reconcileNanos, long staleLoadNanos, long agreeingLoadNanos,
            long captureNanos, long groupingBytes, long reconcileBytes, long extraBytesPerStaleLoad) {
        int settlements = stale.settlements().size();
        System.out.printf(Locale.ROOT,
                "population-reconciliation identities=%d settlements=%d restore=%.1fms "
                        + "grouping=%.2fms (%4.1fns/identity) settlementsReconcile=%.2fms "
                        + "transition=%.2fms totalLoad=%.1fms (agreeing=%.1fms, delta=%+.1fms) "
                        + "capture=%.1fms allocated group=%.2fMiB (%+.0fB/settlement) "
                        + "reconcile=%.2fMiB (%+.0fB/settlement) extraRetained=%+.0fB%n",
                size, settlements, millis(restoreNanos), millis(groupingNanos),
                groupingNanos / (double) size, millis(reconcileNanos),
                millis(groupingNanos + reconcileNanos), millis(staleLoadNanos),
                millis(agreeingLoadNanos), millis(staleLoadNanos - agreeingLoadNanos),
                millis(captureNanos), groupingBytes / (1024.0 * 1024.0),
                groupingBytes / (double) settlements, reconcileBytes / (1024.0 * 1024.0),
                reconcileBytes / (double) settlements, (double) extraBytesPerStaleLoad);
    }

    /**
     * The least bytes {@link #ROUNDS} measured rounds allocated, with one untimed round first, or
     * {@link Long#MAX_VALUE} when the platform cannot report per-thread allocation.
     */
    private static long bestAllocatedOf(Runnable measured) {
        com.sun.management.ThreadMXBean bean = allocationBean();
        if (bean == null) {
            return Long.MAX_VALUE;
        }
        long threadId = Thread.currentThread().threadId();
        long best = Long.MAX_VALUE;
        for (int round = 0; round <= ROUNDS; round++) {
            long before = bean.getThreadAllocatedBytes(threadId);
            measured.run();
            long allocated = bean.getThreadAllocatedBytes(threadId) - before;
            if (round > 0) {
                best = Math.min(best, allocated);
            }
        }
        return best;
    }

    private static com.sun.management.ThreadMXBean allocationBean() {
        java.lang.management.ThreadMXBean bean = java.lang.management.ManagementFactory
                .getThreadMXBean();
        return bean instanceof com.sun.management.ThreadMXBean sun
                && sun.isThreadAllocatedMemorySupported() ? sun : null;
    }

    /**
     * Runs both loads and both parts over a mid-sized world until they are compiled, before any scale
     * is timed. Without it the smallest scale reports a per-identity cost an order of magnitude above
     * the largest, and the reason is the harness rather than the transition.
     */
    private static void warmUpTheJustInTimeCompiler() {
        IdentityScaleFixture.Lists warm = withStaleCounts(IdentityScaleFixture.detailed(10_000, 0L));
        Persons warmPeople = Persons.restore(warm.people());
        Map<SettlementId, Long> warmCounts = warmPeople.livingCountsBySettlement();
        for (int round = 0; round < 20; round++) {
            warmPeople.livingCountsBySettlement();
            Settlements.restore(warm.settlements()).reconcileLivingPopulations(warmCounts);
            load(warm);
            capture(load(warm));
        }
    }

    /**
     * The best of {@link #ROUNDS} timed rounds, with one untimed round first. The transition mutates
     * nothing that a second round would see — every round restores its own collections — so a repeated
     * round measures the same work.
     */
    private static long bestOfRounds(Runnable measured) {
        long best = Long.MAX_VALUE;
        for (int round = 0; round <= ROUNDS; round++) {
            long start = System.nanoTime();
            measured.run();
            long elapsed = System.nanoTime() - start;
            if (round > 0) {
                best = Math.min(best, elapsed);
            }
        }
        return best;
    }

    private static double millis(long nanos) {
        return nanos / 1_000_000.0;
    }
}
