package com.citystates.simulation.person;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.citystates.simulation.SimulationContext;
import com.citystates.simulation.SimulationRandom;
import com.citystates.simulation.SimulationTime;
import com.citystates.simulation.WorldSimulation;
import com.citystates.simulation.WorldView;
import com.citystates.simulation.building.Buildings;
import com.citystates.simulation.data.SimulationData;
import com.citystates.simulation.history.WorldHistory;
import com.citystates.simulation.household.Households;
import com.citystates.simulation.settlement.Settlement;
import com.citystates.simulation.settlement.SettlementId;
import com.citystates.simulation.settlement.Settlements;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.Test;

/**
 * What a cohort costs, and what repeated single creation costs beside it.
 *
 * <p><b>The property being measured.</b> {@code Persons} is copy-on-write: every commit replaces the
 * lookup map and the creation-ordered list, so one commit costs the size of the collection it is
 * applied to. Creating <i>n</i> people one at a time therefore costs the sum over the growing
 * collection — quadratic — while one cohort costs the existing population plus the cohort once. This
 * harness puts a number on both, and on where the crossover lies.
 *
 * <p><b>What is timed and what is not.</b> Only the domain operation: the drafts and the world are
 * built outside the timer, because building a fixture is not a production path (a live world reaches
 * its population by restoring, which is measured in
 * {@code MeasureIdentityPersistenceCostTest}). The rounds are the best of three on a freshly built
 * world, because a second creation on the same collection would pay for the first.
 *
 * <p><b>What is derived rather than measured.</b> The number of canonical rebuilds is one for a
 * cohort and one per person for the repeated path, which is a count of commits and not an estimate.
 * The element counts those rebuilds carry are <i>derived</i> from the commit shape — the map copy
 * plus the two list copies — and are printed beside the measured wall time so the shape of the curve
 * can be read from the code as well as from the clock. Nothing here asserts a duration: the
 * assertions are on the world the cohort produced, so a harness that timed an empty list would fail.
 */
class MeasureCohortCreationCostTest {

    /**
     * Sizes the repeated single-creation baseline is actually run at. Deliberately small: the path is
     * quadratic, so 100,000 of them would be five billion reference copies, and the extrapolation for
     * the larger scales is arithmetic rather than a heroic run.
     */
    private static final int[] BASELINE_SIZES = {1_000, 10_000};

    /** Scales the baseline is extrapolated to, computed from the derived counting and labelled as such. */
    private static final int[] EXTRAPOLATED_SIZES = {100_000, 1_000_000};

    /** Sizes of a cohort created into a world that already holds the same number of people. */
    private static final int[] LARGE_WORLD_SIZES = {1_000, 10_000, 100_000};

    private static final int ROUNDS = 3;

    private static final WorldView NO_WORLD = new WorldView() {
        @Override
        public long worldGameTime() {
            throw new AssertionError("creating identities must not read game time");
        }

        @Override
        public boolean isChunkLoaded(int chunkX, int chunkZ) {
            throw new AssertionError("creating identities must not inspect or load chunks");
        }
    };

    /**
     * One cohort into an empty world at every scale, and the same number of people created one at a
     * time at the sizes where that completes.
     */
    @Test
    void measureCohortCreationAgainstRepeatedSingleCreation() {
        for (int size : BASELINE_SIZES) {
            Round singles = repeatedSingles(size);
            Round cohort = oneCohort(0, size);
            report("emptysingles", 0, size, singles, repeatedSingleCommits(size));
            report("cohort", 0, size, cohort, 1L);
        }
        for (int size : EXTRAPOLATED_SIZES) {
            long carriedRepeated = carriedBy(repeatedSingleCommits(size), size);
            long carriedCohort = carriedBy(1L, size);
            System.out.printf(Locale.ROOT,
                    "cohort-%d emptysingles=extrapolated commits=%d carried=%.3e  "
                            + "cohort=extrapolated commits=1 carried=%.3e ratio=%.0fx%n",
                    size, size, (double) carriedRepeated, (double) carriedCohort,
                    (double) carriedRepeated / carriedCohort);
        }
    }

    /**
     * A cohort of <i>n</i> into a world that already holds <i>n</i> people: the case the quadratic
     * path cannot survive, and the shape a population grown from a snapshot takes.
     */
    @Test
    void measureACohortIntoAnAlreadyLargeWorld() {
        for (int size : LARGE_WORLD_SIZES) {
            report("existing", size, size, oneCohort(size, size), 1L);
        }
    }

    /** The largest cohort measured here, from an empty world, for the per-identity figure at scale. */
    @Test
    void measureOneMillionIdentitiesInOneCommit() {
        report("million", 0, 1_000_000, oneCohort(0, 1_000_000), 1L);
    }

    // ------------------------------------------------------------------------------------------
    // The two paths
    // ------------------------------------------------------------------------------------------

    /** One round of creating {@code size} people through {@code createPerson}, one at a time. */
    private static Round repeatedSingles(int size) {
        Round best = null;
        for (int round = 0; round < ROUNDS; round++) {
            WorldSimulation simulation = worldWith(0, size);
            long allocatedBefore = allocatedBytes();
            long start = System.nanoTime();
            for (int index = 1; index <= size; index++) {
                simulation.createPerson("P" + index, settlementOf(index), Optional.empty());
            }
            long elapsed = System.nanoTime() - start;
            Round measured = new Round(elapsed, allocatedBytes() - allocatedBefore);
            assertEquals(size, simulation.persons().size());
            assertEquals(size, simulation.persons().all().size());
            best = best == null ? measured : best.min(measured);
        }
        return best;
    }

    /** One round of creating {@code size} people in a single cohort, into a world of {@code existing}. */
    private static Round oneCohort(int existing, int size) {
        Round best = null;
        for (int round = 0; round < ROUNDS; round++) {
            WorldSimulation simulation = worldWith(existing, size);
            List<PersonDraft> drafts = cohortDrafts(existing, size);
            long allocatedBefore = allocatedBytes();
            long start = System.nanoTime();
            List<Person> created = simulation.createPeople(drafts);
            long elapsed = System.nanoTime() - start;
            long allocated = allocatedBytes() - allocatedBefore;
            assertCohort(created, simulation, existing, size);
            Round measured = new Round(elapsed, allocated);
            best = best == null ? measured : best.min(measured);
        }
        return best;
    }

    /**
     * The assertions, on the world rather than on the clock: every identity exists, in request order,
     * with contiguous ids above the population that was already there and no duplicate among them.
     */
    private static void assertCohort(List<Person> created, WorldSimulation simulation, int existing,
            int size) {
        assertEquals(size, created.size(), "the whole cohort was created");
        assertEquals(existing + size, simulation.persons().size(),
                "and it was added to the population that was already there");
        Set<PersonId> ids = new HashSet<>();
        for (int index = 0; index < size; index++) {
            long expectedId = existing + index + 1L;
            assertEquals(PersonId.of(expectedId), created.get(index).id(),
                    "identity " + expectedId + " was allocated where it belongs in request order");
            assertEquals(settlementOf(expectedId), created.get(index).settlementId());
            assertTrue(ids.add(created.get(index).id()), "ids must be unique");
            assertTrue(created.get(index).birthAt().isEmpty(), "a cohort invents no birth time");
        }
        assertEquals(created, simulation.persons().all().subList(existing, existing + size),
                "creation order is request order");
    }

    // ------------------------------------------------------------------------------------------
    // Reporting
    // ------------------------------------------------------------------------------------------

    private static void report(String label, int existing, int size, Round round, long commits) {
        long carried = carriedBy(commits, existing + size);
        System.out.printf(Locale.ROOT,
                "cohort-%d %s existing=%d cohort=%d wall=%.1fms perIdentity=%.3fus "
                        + "allocated=%.1fMiB allocatedPerIdentity=%.0fB commits=%d carriedElements=%.3e "
                        + "derivedCarriedPerIdentity=%.1f%n",
                existing + size, label, existing, size, millis(round.nanos), microsPer(round.nanos, size),
                mebibytes(round.allocated), (double) round.allocated / size, commits, (double) carried,
                (double) carried / size);
    }

    /**
     * The number of canonical {@code Persons} commits a path performs. Not an estimate: the one-person
     * path commits once per person, and a cohort commits once.
     */
    private static long repeatedSingleCommits(long count) {
        return count;
    }

    /**
     * The elements a commit shape has to carry, derived from what {@code commitNew} does rather than
     * measured: one entry per existing person in the index copy, and two list slots per element —
     * the rebuild of the creation-ordered list and the immutable snapshot taken of it. A cohort pays
     * that once over the resulting population; the repeated path pays it once per person over the
     * population reached so far, which is the sum this returns.
     */
    private static long carriedBy(long commits, long resultingPopulation) {
        if (commits == 1L) {
            return 3L * resultingPopulation;
        }
        return 3L * repeatedSinglesSum(resultingPopulation);
    }

    /** {@code 1 + 2 + ... + n}, closed form, so the extrapolations cost nothing to compute. */
    private static long repeatedSinglesSum(long count) {
        return count * (count + 1L) / 2L;
    }

    // ------------------------------------------------------------------------------------------
    // Fixture
    // ------------------------------------------------------------------------------------------

    /**
     * A world with {@code existing} sparse identities already restored, and settlements for the whole
     * population the round will reach — the cohort's own settlements included, since a cohort refuses
     * a settlement that does not exist.
     *
     * <p>The identities come from the shared identity-scale fixture, so the existing population is the
     * realistic mixture rather than a special case built for this harness. The fixture is real: the
     * settlements are restored through the same constructor a load uses, so a world that did not hold
     * together would throw here instead of being measured.
     */
    private static WorldSimulation worldWith(int existing, int cohort) {
        List<Settlement> settlements = IdentityScaleFixture.sparse(existing + cohort).settlements();
        List<Person> people = existing == 0 ? List.of() : IdentityScaleFixture.sparse(existing).people();
        return new WorldSimulation(
                new SimulationContext(SimulationTime.ZERO, NO_WORLD, Settlements.restore(settlements),
                        WorldHistory.empty(), new SimulationRandom(SimulationData.DEFAULT_SEED),
                        Persons.restore(people), Buildings.empty(), Households.empty()),
                List.of());
    }

    /** One settlement per {@link IdentityScaleFixture#PEOPLE_PER_SETTLEMENT} identities, as the fixture does. */
    private static List<PersonDraft> cohortDrafts(int existing, int size) {
        List<PersonDraft> drafts = new ArrayList<>(size);
        for (int index = 1; index <= size; index++) {
            long id = existing + index;
            drafts.add(new PersonDraft(Optional.of("P" + id), settlementOf(id), Optional.empty()));
        }
        return drafts;
    }

    private static SettlementId settlementOf(long id) {
        return IdentityScaleFixture.settlementOf(id);
    }

    /** The best of the rounds: the one least disturbed by the JVM. */
    private record Round(long nanos, long allocated) {

        Round min(Round other) {
            return new Round(Math.min(nanos, other.nanos), Math.min(allocated, other.allocated));
        }
    }

    private static double millis(long nanos) {
        return nanos / 1_000_000.0;
    }

    private static double microsPer(long nanos, long count) {
        return nanos / 1_000.0 / count;
    }

    private static double mebibytes(long bytes) {
        return bytes < 0L ? -1.0 : bytes / (1024.0 * 1024.0);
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
