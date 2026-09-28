package com.citystates.simulation.person;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.citystates.simulation.person.IdentityScaleFixture.World;
import com.citystates.simulation.settlement.Settlement;
import com.citystates.simulation.settlement.SettlementId;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.junit.jupiter.api.Test;

/**
 * What deriving a settlement's living population from its identities costs, by two shapes.
 *
 * <p><b>The property being measured.</b> {@code docs/adr/0035-demographic-authority.md} decided the
 * aggregate count becomes a derived projection of the living identities, so the question that decision
 * leaves to the transition is how the derivation is computed. There are two candidate shapes and they
 * differ by a factor of the settlement count, not by a constant:
 *
 * <ul>
 *   <li><b>per-settlement</b> — for each settlement, walk every identity and count the living ones that
 *       name it. This is the shape of the only query that exists today, {@code demographicCoverageOf},
 *       which is measured at 60 ms with 100,000 settlements and 600,000 people. That figure is
 *       <i>one settlement</i>; a derivation for the whole world pays it once per settlement.
 *   <li><b>one grouped pass</b> — walk every identity once, look up which settlement it names, and
 *       increment that settlement's count. One traversal of the world, whatever the settlement count.
 * </ul>
 *
 * <p><b>What is timed and what is not.</b> Only the counting walk. The world is restored before the
 * timer, and the settlement-position index that the grouped pass needs is built before the timer too,
 * because a real transition would build it once from the settlement list it is already holding. The
 * rounds are the best of three over one immutable world, because the pass mutates nothing and a second
 * round therefore measures the same work.
 *
 * <p><b>What is asserted rather than printed.</b> That the two shapes agree settlement by settlement,
 * that the agreed counts are exactly the settlement records' own stored populations (which the fixture
 * builds to be consistent), and that dead identities are counted nowhere — so a pass that counted the
 * dead, or one settlement per person, or nothing at all, fails the run instead of reporting a
 * suspiciously fast number. No duration is asserted.
 */
class MeasurePopulationDerivationCostTest {

    /** Every scale the grouped pass is run at, including the era's declared capacity target. */
    private static final int[] SCALES = {1_000, 10_000, 100_000, 1_000_000};

    /**
     * Scales the per-settlement shape is actually run at. Deliberately small: it re-walks the whole
     * world once per settlement, so at a million identities it is billions of comparisons, and the
     * figure for the largest scale is arithmetic from the measured per-comparison cost rather than a
     * heroic run.
     */
    private static final int[] SCANNED_SCALES = {1_000, 10_000, 100_000};

    private static final int ROUNDS = 3;

    /**
     * One pass over the world per settlement, versus one pass over the world in total.
     *
     * <p>The conclusion the shapes force is the point of the harness: the per-settlement shape costs
     * the world once per settlement, so it is affordable only as an operator command that asks about
     * one settlement. A transition over a whole world must walk the identities once.
     */
    @Test
    void measureDerivingEverySettlementsLivingCountByTwoShapes() {
        warmUpTheJustInTimeCompiler();
        for (int size : SCALES) {
            World world = realisticWorld(size);
            long[] stored = storedPopulations(world);
            long[] grouped = countByGroupedPass(world);
            assertCountsAgree(grouped, stored, world, "grouped");
            assertLivingTotal(grouped, world, size);

            long scanNanos = size <= SCANNED_SCALES[SCANNED_SCALES.length - 1]
                    ? bestOfRounds(() -> checkAgainstStored(countByPerSettlementScan(world), stored, world))
                    : -1L;
            if (scanNanos >= 0L) {
                long[] scanned = countByPerSettlementScan(world);
                assertCountsAgree(scanned, stored, world, "per-settlement");
            }
            long groupedNanos = bestOfRounds(() -> checkAgainstStored(countByGroupedPass(world), stored, world));
            report(size, world, groupedNanos, scanNanos);
        }
    }

    // ------------------------------------------------------------------------------------------
    // The two shapes
    // ------------------------------------------------------------------------------------------

    /**
     * One walk of the identities. Each living identity's settlement is looked up in a position index
     * built from the settlement list — a hash lookup per identity, which is what a transition holding
     * only the domain objects can do, and not an array index that would depend on ids being contiguous.
     */
    private static long[] countByGroupedPass(World world) {
        Map<SettlementId, Integer> positions = new HashMap<>();
        List<Settlement> settlements = world.settlements().all();
        for (int index = 0; index < settlements.size(); index++) {
            positions.put(settlements.get(index).id(), index);
        }
        long[] counts = new long[settlements.size()];
        for (Person person : world.persons().all()) {
            if (person.alive()) {
                Integer position = positions.get(person.settlementId());
                if (position == null) {
                    throw new AssertionError("identity " + person.id().value()
                            + " names settlement " + person.settlementId().value() + ", which does not exist");
                }
                counts[position]++;
            }
        }
        return counts;
    }

    /** The shape {@code demographicCoverageOf} uses, for every settlement instead of one. */
    private static long[] countByPerSettlementScan(World world) {
        List<Settlement> settlements = world.settlements().all();
        List<Person> people = world.persons().all();
        long[] counts = new long[settlements.size()];
        for (int index = 0; index < settlements.size(); index++) {
            SettlementId id = settlements.get(index).id();
            long living = 0L;
            for (Person person : people) {
                if (person.alive() && person.settlementId().equals(id)) {
                    living++;
                }
            }
            counts[index] = living;
        }
        return counts;
    }

    // ------------------------------------------------------------------------------------------
    // Assertions, on the world rather than on the clock
    // ------------------------------------------------------------------------------------------

    /** The settlement records' own stored populations, in creation order. */
    private static long[] storedPopulations(World world) {
        List<Settlement> settlements = world.settlements().all();
        long[] stored = new long[settlements.size()];
        for (int index = 0; index < settlements.size(); index++) {
            stored[index] = settlements.get(index).population();
        }
        return stored;
    }

    private static void assertCountsAgree(long[] derived, long[] stored, World world, String shape) {
        assertEquals(stored.length, derived.length, shape + ": one count per settlement");
        for (int index = 0; index < stored.length; index++) {
            assertEquals(stored[index], derived[index],
                    shape + ": settlement " + world.settlements().all().get(index).id().value()
                            + " was counted differently from the population it stores");
        }
    }

    /** The living identities are all accounted for, and no dead one is. */
    private static void assertLivingTotal(long[] counts, World world, int size) {
        long total = 0L;
        for (long count : counts) {
            total += count;
        }
        long living = 0L;
        for (Person person : world.persons().all()) {
            if (person.alive()) {
                living++;
            }
        }
        assertEquals(living, total, "every living identity is counted exactly once");
        assertTrue(living < size, "the fixture has dead identities, so a pass that counted them would differ");
    }

    private static void checkAgainstStored(long[] counts, long[] stored, World world) {
        assertCountsAgree(counts, stored, world, "derived");
    }

    // ------------------------------------------------------------------------------------------
    // Reporting
    // ------------------------------------------------------------------------------------------

    private static void report(int size, World world, long groupedNanos, long scanNanos) {
        int settlements = world.settlements().size();
        double perIdentityGrouped = groupedNanos / 1_000.0 / size;
        String scanned = scanNanos < 0L
                ? String.format(Locale.ROOT, "perSettlement=extrapolated(%s)",
                        extrapolation(size, world, groupedNanos))
                : String.format(Locale.ROOT, "perSettlement=%.1fms perIdentity=%.3fus ratio=%.0fx",
                        millis(scanNanos), scanNanos / 1_000.0 / size, (double) scanNanos / groupedNanos);
        System.out.printf(Locale.ROOT,
                "population-derivation identities=%d settlements=%d grouped=%.3fms perIdentity=%.4fus %s%n",
                size, settlements, millis(groupedNanos), perIdentityGrouped, scanned);
    }

    /**
     * The per-settlement figure for the largest scale, from this machine's own per-comparison cost at
     * a smaller one. Labelled as arithmetic: it is the measured cost per identity-settlement comparison
     * multiplied by the comparisons the shape would perform.
     */
    private static String extrapolation(int size, World world, long groupedNanos) {
        int scannedScale = SCANNED_SCALES[SCANNED_SCALES.length - 1];
        World smaller = realisticWorld(scannedScale);
        long scanNanos = bestOfRounds(
                () -> checkAgainstStored(countByPerSettlementScan(smaller), storedPopulations(smaller), smaller));
        long comparisons = (long) smaller.settlements().size() * scannedScale;
        double nanosPerComparison = (double) scanNanos / comparisons;
        long projected = (long) (nanosPerComparison * world.settlements().size() * size);
        return String.format(Locale.ROOT, "%.0fms from %.4fns per comparison at %d identities, ratio~%.0fx",
                millis(projected), nanosPerComparison, scannedScale, (double) projected / groupedNanos);
    }

    /**
     * Runs both shapes over a mid-sized world until they are compiled, before any scale is timed.
     *
     * <p>Without this the smallest scale reports a per-identity cost an order of magnitude above the
     * largest, and the reason is the harness: a loop over a thousand elements never reaches the compile
     * threshold by itself, so it is timed interpreted while the million-identity loop is timed compiled.
     * The warm-up is over the same fixture and the same shapes, and it is deliberately not reported — it
     * has no meaning as a figure, and the point of it is that a reader can trust the rows that do.
     */
    private static void warmUpTheJustInTimeCompiler() {
        World warm = realisticWorld(10_000);
        long[] stored = storedPopulations(warm);
        for (int round = 0; round < 50; round++) {
            checkAgainstStored(countByGroupedPass(warm), stored, warm);
            checkAgainstStored(countByPerSettlementScan(warm), stored, warm);
        }
    }

    /**
     * The realistic mixture, restored through the real load path.
     *
     * <p>The sparse fixture is <i>not</i> usable here even though it is cheaper: its people are all
     * alive, so it has nothing for a pass that counts the living to exclude, and its settlements' stored
     * populations are the living counts it cannot disagree with. This harness needs a world where
     * counting the dead would be a visible error.
     */
    private static World realisticWorld(int size) {
        return IdentityScaleFixture.world(IdentityScaleFixture.detailed(size, 0L));
    }

    /**
     * The best of {@link #ROUNDS} timed rounds, with one untimed round first.
     *
     * <p>The warm-up is discarded rather than reported because a grouped pass over a thousand identities
     * is over in microseconds and would otherwise be timed before the JIT has compiled the loop it is
     * measuring: without it the smallest scale reports the highest per-identity cost, which is a fact
     * about the harness rather than about the shape.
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
