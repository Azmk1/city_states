package com.citystates.simulation.person;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.citystates.simulation.settlement.SettlementId;
import java.util.Locale;
import java.util.Optional;
import java.util.function.Supplier;
import org.junit.jupiter.api.Test;

/**
 * What an identity costs to keep, at the scales a demographic model has to answer for.
 *
 * <p>Three measurements, each answering a question the architecture asks:
 *
 * <ul>
 *   <li><b>Retained footprint</b> of a realistic world at 10,000, 100,000 and 1,000,000 identities,
 *       split into the persisted records and the indexes built over them, because the two have very
 *       different answers to "can we have more identities".
 *   <li><b>What the content costs</b>: the same identity count with nothing in the records but an id
 *       and a name, against the realistic mixture, and the realistic mixture with its history and
 *       its households removed. This is the difference between "an identity is expensive" and "the
 *       state hanging off an identity is expensive", which is the distinction a demographic model's
 *       future turns on.
 *   <li><b>The commit shape</b>: how the cost of creating identities one at a time grows, because
 *       that — not the size of a record — is what decides whether a million identities can be
 *       created by anything that creates them one call at a time.
 * </ul>
 *
 * <p><b>Methodology and its limits.</b> Footprint is the process's used heap after settling it,
 * measured immediately before and after one fixture and nothing else, with the fixture held alive
 * across the second reading. It is the only retained-size measurement a test process can take
 * without a size-instrumentation library, and it carries the usual caveats: it includes whatever the
 * allocator and the collector retained, it is specific to this JVM and heap, and it cannot separate
 * two structures built in the same step — which is why the steps are separated instead. The object
 * census beside each figure counts what is held, not how much it weighs, and
 * {@link ReachableCensus} states what it cannot reach.
 *
 * <p>Run with {@code --info} to read the figures. Nothing here is a gate: the counts are asserted so
 * that a timing cannot be measuring the wrong world, and the durations and sizes are printed.
 */
class MeasureIdentityFootprintCostTest {

    /** Where the realistic mixture is measured in full, including the decompressed 1,000,000. */
    private static final int[] EVERY_SCALE = {10_000, 100_000, 1_000_000};

    /** The comparison measurements: several fixture builds per scale, so fewer scales. */
    private static final int[] COMPARED_SCALES = {10_000, 100_000};

    private static final int CENSUS_LIMIT = 12;

    @Test
    void measureRetainedFootprintAtScale() {
        for (int size : EVERY_SCALE) {
            Chart chart = chart(size);
            System.out.printf(Locale.ROOT,
                    "identity-%d footprint records=%.1fMiB indexes=%.1fMiB total=%.1fMiB "
                            + "perIdentity=%.0fB indexShare=%.0f%% people=%d households=%d "
                            + "buildings=%d facts=%d%n",
                    size, mebibytes(chart.recordsBytes()), mebibytes(chart.indexBytes()),
                    mebibytes(chart.recordsBytes() + chart.indexBytes()),
                    perIdentity(chart.recordsBytes() + chart.indexBytes(), size),
                    percent(chart.indexBytes(), chart.recordsBytes() + chart.indexBytes()),
                    chart.people(), chart.households(), chart.buildings(), chart.facts());
        }
    }

    /**
     * The census is taken up to 100,000: the walk itself holds a visited set proportional to the
     * object count, and at a million identities that bookkeeping would compete with the fixture for
     * the heap the measurement is supposed to describe.
     */
    @Test
    void measureWhatIsHeldAtScale() {
        for (int size : COMPARED_SCALES) {
            IdentityScaleFixture.Lists lists = IdentityScaleFixture.detailed(size, 0L);
            IdentityScaleFixture.World world = IdentityScaleFixture.world(lists);
            System.out.printf(Locale.ROOT, "identity-%d census persons: %s%n", size,
                    ReachableCensus.of(world.persons()).describe(CENSUS_LIMIT));
            System.out.printf(Locale.ROOT, "identity-%d census households: %s%n", size,
                    ReachableCensus.of(world.households()).describe(CENSUS_LIMIT));
            System.out.printf(Locale.ROOT, "identity-%d census history: %s%n", size,
                    ReachableCensus.of(world.history()).describe(CENSUS_LIMIT));
            System.out.printf(Locale.ROOT, "identity-%d census settlements: %s%n", size,
                    ReachableCensus.of(world.settlements()).describe(CENSUS_LIMIT));
            assertEquals(size, world.people());
            assertTrue(ReachableCensus.of(world.persons()).total() > size,
                    "a restored world holds more objects than it holds identities");
        }
    }

    @Test
    void measureWhatTheContentOfAnIdentityCosts() {
        for (int size : COMPARED_SCALES) {
            long sparse = footprint(() -> IdentityScaleFixture
                    .world(IdentityScaleFixture.sparse(size)));
            long withoutHistory = footprint(() -> IdentityScaleFixture
                    .world(IdentityScaleFixture.detailedWithoutHistory(size)));
            long withoutHouseholds = footprint(() -> IdentityScaleFixture
                    .world(IdentityScaleFixture.detailedWithoutHouseholds(size)));
            long detailed = footprint(() -> IdentityScaleFixture
                    .world(IdentityScaleFixture.detailed(size, 0L)));
            System.out.printf(Locale.ROOT,
                    "identity-%d content sparse=%.1fMiB withoutHistory=%.1fMiB "
                            + "withoutHouseholds=%.1fMiB detailed=%.1fMiB contentOverhead=%.0fB "
                            + "historyShare=%.0f%% householdShare=%.0f%%%n",
                    size, mebibytes(sparse), mebibytes(withoutHistory), mebibytes(withoutHouseholds),
                    mebibytes(detailed), perIdentity(detailed - sparse, size),
                    percent(detailed - withoutHistory, detailed),
                    percent(detailed - withoutHouseholds, detailed));
        }
    }

    /**
     * Identities created one at a time, which is the only shape the model offers a caller that
     * creates as it goes. A doubling of the count with a roughly fourfold cost per identity is the
     * quadratic the collection's copy-on-write commit describes; it is measured rather than asserted,
     * and 8,000 is as far as this shape is worth measuring.
     */
    @Test
    void measureTheCommitShapeOfCreatingIdentities() {
        // A thousand discarded creates first. Without them the smallest measured size reports the
        // cold-loop cost and the growth ratios come out meaningless — the first row read 100us per
        // identity cold against 64us warm, which is a JIT artefact and not a growth shape.
        timeCreating(1_000);
        long previousNanos = -1L;
        for (int size : new int[] {1_000, 2_000, 4_000, 8_000}) {
            long nanos = timeCreating(size);
            System.out.printf(Locale.ROOT,
                    "identity-%d commit perIdentity=%.2fus total=%.1fms growth=%s%n", size,
                    nanos / 1_000.0 / size, nanos / 1_000_000.0,
                    previousNanos < 0L ? "n/a" : String.format(Locale.ROOT, "%.2fx",
                            (double) (nanos / size) / ((double) previousNanos / (size / 2L))));
            previousNanos = nanos;
        }
    }

    private static long timeCreating(int size) {
        SettlementId settlement = SettlementId.of(1L);
        Persons persons = Persons.empty();
        long start = System.nanoTime();
        for (int index = 1; index <= size; index++) {
            persons.create("Aulus Verus", settlement, Optional.empty());
        }
        long elapsed = System.nanoTime() - start;
        assertEquals(size, persons.size());
        assertEquals(size, persons.all().size());
        return elapsed;
    }

    private static Chart chart(int size) {
        long before = IdentityScaleFixture.usedHeapAfterGc();
        IdentityScaleFixture.Lists lists = IdentityScaleFixture.detailed(size, 0L);
        long afterRecords = IdentityScaleFixture.usedHeapAfterGc();
        IdentityScaleFixture.World world = IdentityScaleFixture.world(lists);
        long afterIndexes = IdentityScaleFixture.usedHeapAfterGc();
        assertEquals(size, world.people());
        assertEquals(size, lists.people().size());
        return new Chart(afterRecords - before, afterIndexes - afterRecords, world.people(),
                lists.households().size(), lists.buildings().size(), lists.history().size());
    }

    /**
     * The footprint of exactly the fixture the supplier builds, with no other large object alive in
     * this frame when the second reading is taken. The value is held until this method returns, which
     * is what keeps it out of the collector's reach while it is measured.
     */
    private static long footprint(Supplier<IdentityScaleFixture.World> builder) {
        long before = IdentityScaleFixture.usedHeapAfterGc();
        IdentityScaleFixture.World world = builder.get();
        long after = IdentityScaleFixture.usedHeapAfterGc();
        assertTrue(world.people() > 0);
        return after - before;
    }

    private static double mebibytes(long bytes) {
        return bytes / (1024.0 * 1024.0);
    }

    private static double perIdentity(long bytes, int size) {
        return (double) bytes / size;
    }

    private static double percent(long part, long whole) {
        return whole == 0L ? 0.0 : 100.0 * part / whole;
    }

    private record Chart(long recordsBytes, long indexBytes, int people, int households,
            int buildings, int facts) {
    }
}
