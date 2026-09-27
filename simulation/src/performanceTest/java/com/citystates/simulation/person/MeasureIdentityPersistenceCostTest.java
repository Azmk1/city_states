package com.citystates.simulation.person;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.citystates.simulation.building.Buildings;
import com.citystates.simulation.data.SimulationData;
import com.citystates.simulation.history.WorldHistory;
import com.citystates.simulation.household.Households;
import com.citystates.simulation.settlement.Settlements;
import java.util.Locale;
import org.junit.jupiter.api.Test;

/**
 * What an identity costs to persist: building and validating the document, restoring each family of
 * records from it, and what a save retains.
 *
 * <p><b>Why the core can measure most of this and not all of it.</b> {@link SimulationData} is the
 * persisted shape and it is core state, so building it and restoring from it are measurable here
 * exactly as the server does them. The encoding itself is not: the codec is the NeoForge adapter's,
 * because a {@code Codec} cannot live in the core, and it is measured beside the real on-disk file in
 * {@code docs/PERFORMANCE.md}. What that leaves for this harness is the part that scales with
 * identities regardless of how they are encoded — construction, cross-validation and restore.
 *
 * <p>Every figure is the best of three rounds on one already-built fixture, and the fixture is built
 * once because building it is not a production path: a live world reaches this state by restoring,
 * which is the thing being measured. The count assertions exist so a round cannot silently be
 * timing an empty list.
 */
class MeasureIdentityPersistenceCostTest {

    private static final int[] SIZES = {10_000, 100_000, 1_000_000};

    private static final int ROUNDS = 3;

    @Test
    void measureDocumentAndRestoreAtScale() {
        for (int size : SIZES) {
            IdentityScaleFixture.Lists lists = IdentityScaleFixture.detailed(size, 0L);
            long document = bestOf(ROUNDS, () -> IdentityScaleFixture.data(lists));
            long persons = bestOf(ROUNDS, () -> Persons.restore(lists.people()));
            long households = bestOf(ROUNDS, () -> Households.restore(lists.households()));
            long buildings = bestOf(ROUNDS, () -> Buildings.restore(lists.buildings()));
            long settlements = bestOf(ROUNDS, () -> Settlements.restore(lists.settlements()));
            long history = bestOf(ROUNDS, () -> WorldHistory.restore(lists.history()));
            long whole = bestOf(ROUNDS, () -> IdentityScaleFixture.world(lists));

            System.out.printf(Locale.ROOT,
                    "identity-%d persist document=%.1fms persons=%.1fms households=%.1fms "
                            + "buildings=%.1fms settlements=%.1fms history=%.1fms whole=%.1fms "
                            + "restoreOrDocument=%.2f people=%d households=%d facts=%d%n",
                    size, millis(document), millis(persons), millis(households), millis(buildings),
                    millis(settlements), millis(history), millis(whole),
                    (double) whole / Math.max(1L, document), lists.people().size(),
                    lists.households().size(), lists.history().size());
        }
    }

    /**
     * What a save retains and what it throws away.
     *
     * <p>Two different numbers on purpose. The <i>retained</i> delta is what {@link SimulationData}
     * adds to a live world: the document hands the already-immutable lists it is given to
     * {@code List.copyOf}, which returns the same instance, so a save adds reference holders and no
     * second copy of anybody — that is a property worth measuring rather than assuming, because a
     * copy of a million identities per save would be a real cost. The <i>allocated</i> figure is the
     * transient garbage one validation pass creates, which the collector takes back immediately and
     * which nothing retains.
     */
    @Test
    void measureWhatASaveRetainsAndWhatItThrowsAway() {
        for (int size : new int[] {10_000, 100_000}) {
            IdentityScaleFixture.Lists lists = IdentityScaleFixture.detailed(size, 0L);
            long before = IdentityScaleFixture.usedHeapAfterGc();
            SimulationData data = IdentityScaleFixture.data(lists);
            long after = IdentityScaleFixture.usedHeapAfterGc();
            long allocated = allocatedBy(() -> IdentityScaleFixture.data(lists));

            assertEquals(size, data.people().size());
            assertTrue(data.people() == lists.people(),
                    "the document shares the immutable list rather than copying an identity");
            System.out.printf(Locale.ROOT,
                    "identity-%d save retainedDelta=%dB retainedPerIdentity=%.2fB "
                            + "validationAllocation=%.1fMiB allocationPerIdentity=%.0fB%n",
                    size, after - before, (double) (after - before) / size,
                    mebibytes(allocated), (double) allocated / size);
        }
    }

    /** The fastest of several rounds of the same work, which is the one least disturbed by the JVM. */
    private static long bestOf(int rounds, Runnable work) {
        long best = Long.MAX_VALUE;
        for (int round = 0; round < rounds; round++) {
            long start = System.nanoTime();
            work.run();
            best = Math.min(best, System.nanoTime() - start);
        }
        return best;
    }

    private static double millis(long nanos) {
        return nanos / 1_000_000.0;
    }

    private static double mebibytes(long bytes) {
        return bytes < 0L ? -1.0 : bytes / (1024.0 * 1024.0);
    }

    private static long allocatedBy(Runnable work) {
        long before = allocatedBytes();
        work.run();
        long after = allocatedBytes();
        return before < 0L || after < 0L ? -1L : after - before;
    }

    private static long allocatedBytes() {
        return ALLOCATIONS == null ? -1L
                : ALLOCATIONS.getThreadAllocatedBytes(Thread.currentThread().threadId());
    }

    private static final com.sun.management.ThreadMXBean ALLOCATIONS = allocationBean();

    private static com.sun.management.ThreadMXBean allocationBean() {
        java.lang.management.ThreadMXBean bean = java.lang.management.ManagementFactory.getThreadMXBean();
        return bean instanceof com.sun.management.ThreadMXBean sun
                && sun.isThreadAllocatedMemorySupported() ? sun : null;
    }
}
