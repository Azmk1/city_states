package com.citystates.simulation.person;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.citystates.simulation.SimulationContext;
import com.citystates.simulation.SimulationRandom;
import com.citystates.simulation.SimulationTime;
import com.citystates.simulation.WorldSimulation;
import com.citystates.simulation.building.Building;
import com.citystates.simulation.building.Buildings;
import com.citystates.simulation.data.SimulationData;
import com.citystates.simulation.demography.DemographicOutcome;
import com.citystates.simulation.demography.DemographicTransition;
import com.citystates.simulation.history.HistoricalFact;
import com.citystates.simulation.history.PersonBorn;
import com.citystates.simulation.history.WorldHistory;
import com.citystates.simulation.household.Household;
import com.citystates.simulation.household.Households;
import com.citystates.simulation.settlement.Settlement;
import com.citystates.simulation.settlement.SettlementId;
import com.citystates.simulation.settlement.Settlements;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.Test;

/**
 * What a window of births costs when the window commits them one canonical transaction at a time.
 *
 * <p><b>The question A4.1 has to settle before any fertility policy is written.</b> A3 recorded a trigger
 * for a batched canonical transaction — a rule whose cadence needs more than a few hundred transitions in
 * one window — and left the batch unbuilt because no caller existed. A fertility rule is the first caller
 * that would produce transitions in a <i>window</i> rather than one at a time, so this harness measures
 * the real shape at the real sizes and states whether the trigger fires.
 *
 * <p><b>What is measured.</b> One window of <i>k</i> proposals committed through
 * {@code WorldSimulation.commitDemographicTransitions} — the A3 seam, unchanged — against the same number
 * of identities created in one cohort commit, which is the batch primitive that already exists. The cohort
 * is not a birth and is labelled as such: it invents no birth time, records no parents, joins no household
 * and appends no fact. It is here because the difference between the two rows is exactly what a future
 * batch <i>birth</i> would have to add on top of a batch identity commit.
 *
 * <p><b>Why one transaction at a time is linear in the population and not just in k.</b> Every canonical
 * birth rebuilds the immutable person index and the creation-ordered list, appends a household membership
 * and moves a settlement's count, so <i>k</i> births in one window cost <i>k</i> rebuilds of an
 * <i>n</i>-person structure — the product, not the sum. The per-birth column is printed beside every row
 * so the linearity in <i>k</i> is visible within one size, and across sizes so the linearity in <i>n</i>
 * is visible too.
 *
 * <p><b>A window of a thousand births at a million identities is not run here.</b> The product is
 * characterised by measuring k at 10,000 and 100,000 and k ∈ {1, 10} at a million, where the world's own
 * restoration already costs seconds; the remaining windows at a million follow from the per-birth figure
 * measured there, which is what the per-birth column of every row is for. Nothing is extrapolated that
 * was not measured at its own size first.
 */
class MeasureBirthWindowCostTest {

    /** The clock the window is evaluated at, on a 30-day boundary like the candidate harness's. */
    private static final long WINDOW_TICK = 5_000_400_000L;

    /** Window sizes: one, a handful, the scale A3's trigger names, and a decade past it. */
    private static final int[] WINDOW_SIZES = {1, 10, 100, 1_000};

    /**
     * The identity counts measured at every window size. A million identities is measured at the two
     * smallest windows only; see the class note.
     */
    private static final int[] IDENTITY_SIZES = {10_000, 100_000, 1_000_000};

    /** A window at a million identities is a seconds-long measurement, so it is taken once. */
    private static final int IDENTITIES_PER_HEAVY_RUN = 1_000_000;

    /**
     * The largest window measured at a million identities.
     *
     * <p>A hundred, not ten, because the one-at-a-time baseline at a million is 545–616 ms <i>per
     * birth</i> and A4.6 will choose a fertility rate from this number rather than from an
     * extrapolation of it. The cost is that this one cell spends over a minute on the baseline before
     * the batched figure it exists to record is taken. The override exists so a caller who only wants
     * the batched side can shorten it — {@code -Dcitystates.birthWindow.heavyMaxWindow=10} on the
     * test JVM — and the whole run takes about four minutes rather than five.
     */
    private static final int HEAVY_MAX_WINDOW =
            Integer.getInteger("citystates.birthWindow.heavyMaxWindow", 100);

    /** Rounds per measurement: a window mutates, so every round restores its own world. */
    private static final int ROUNDS = 3;

    @Test
    void measureAWindowOfBirthsCommittedOneTransactionAtATime() {
        for (int identities : IDENTITY_SIZES) {
            for (int window : WINDOW_SIZES) {
                if (identities == IDENTITIES_PER_HEAVY_RUN && window > HEAVY_MAX_WINDOW) {
                    continue;
                }
                // A big window, or a world that takes seconds to restore, is measured once: every round
                // rebuilds its own world, and the world's construction is not the thing being measured.
                int rounds = window >= 100 || identities == IDENTITIES_PER_HEAVY_RUN ? 1 : ROUNDS;
                run(identities, window, rounds);
            }
        }
    }

    private static void run(int identities, int window, int rounds) {
        Round batched = null;
        Round oneAtATime = null;
        for (int round = 0; round < rounds; round++) {
            Fixture forBatch = fixture(identities);
            List<DemographicTransition> batchProposals = proposals(forBatch, window);
            long before = allocatedBytes();
            long start = System.nanoTime();
            List<DemographicOutcome> outcomes = forBatch.simulation()
                    .commitDemographicTransitions(batchProposals);
            long nanos = System.nanoTime() - start;
            long allocated = allocatedSince(before);
            assertWindow(forBatch, window, outcomes);
            Round measured = new Round(nanos, allocated, outcomes);
            batched = batched == null ? measured : batched.min(measured);

            // The same window, one canonical birth at a time. This is the path A4.1 measured and the
            // one a caller that never batches pays, so it is the baseline the batch has to beat and
            // the row that stays on record after this slice.
            Fixture forSingles = fixture(identities);
            List<DemographicTransition> singleProposals = proposals(forSingles, window);
            long singleBefore = allocatedBytes();
            long singleStart = System.nanoTime();
            List<DemographicOutcome> singleOutcomes = commitOneAtATime(forSingles, singleProposals);
            long singleNanos = System.nanoTime() - singleStart;
            long singleAllocated = allocatedSince(singleBefore);
            assertWindow(forSingles, window, singleOutcomes);
            Round singles = new Round(singleNanos, singleAllocated, singleOutcomes);
            oneAtATime = oneAtATime == null ? singles : oneAtATime.min(singles);
        }
        assert batched != null && oneAtATime != null;
        assertEquals(window, batched.outcomes().size());
        assertEquals(window, batched.outcomes().stream()
                .filter(outcome -> outcome instanceof DemographicOutcome.Committed).count(),
                "a legitimate window commits every proposal in it");

        // The structural claim, asserted rather than asserted-about in a comment. A world-sized
        // snapshot costs world-sized bytes, so a k-birth window that rebuilt k times would allocate
        // about k times a one-birth window's, and one that rebuilds once would not. No production
        // counter is added for this: the allocation the existing harness already records is the seam,
        // and it fails the run if batching ever regresses to one rebuild per child.
        if (batched.allocated() > 0L && oneAtATime.allocated() > 0L && window > 1) {
            long batchBytes = batched.allocated();
            long singleBytes = oneAtATime.allocated();
            double ratio = (double) singleBytes / batchBytes;
            assertTrue(ratio >= window / 2.0,
                    () -> "at n=" + identities + " a window of " + window + " one-at-a-time births"
                            + " allocated " + mebibytes(singleBytes)
                            + " and the batched window " + mebibytes(batchBytes)
                            + ", a ratio of " + String.format(Locale.ROOT, "%.1f", ratio)
                            + ": below k/2 means the batch is not paying the per-child rebuild it is"
                            + " supposed to have removed, whatever the wall clock says today");
        }

        // The cohort batch that already existed, on its own world, at the sizes where a second world is
        // affordable to build. It is not a birth; it is the identity half of what a batch birth adds to.
        Cohort cohort = identities <= 100_000 ? cohort(identities, window) : null;
        System.out.printf(Locale.ROOT,
                "birth-window n=%d k=%d batchWall=%.1fms batchPerBirth=%.3fms batchAllocated=%s "
                        + "singleWall=%.1fms singlePerBirth=%.3fms singleAllocated=%s speedup=%.1fx "
                        + "allocRatio=%.1fx cohortWall=%s cohortPerIdentity=%s cohortAllocated=%s%n",
                identities, window, millis(batched.nanos()), millis(batched.nanos()) / window,
                mebibytes(batched.allocated()),
                millis(oneAtATime.nanos()), millis(oneAtATime.nanos()) / window,
                mebibytes(oneAtATime.allocated()),
                oneAtATime.nanos() == 0L ? 0.0 : (double) oneAtATime.nanos() / batched.nanos(),
                batched.allocated() == 0L ? 0.0 : (double) oneAtATime.allocated() / batched.allocated(),
                cohort == null ? "n/a" : String.format(Locale.ROOT, "%.1fms", millis(cohort.nanos())),
                cohort == null ? "n/a"
                        : String.format(Locale.ROOT, "%.1fus", cohort.nanos() / 1_000.0 / window),
                cohort == null ? "n/a" : mebibytes(cohort.allocated()));
    }

    /**
     * The same births as the batch, each through {@code birthPerson}, returning one outcome each.
     *
     * <p>This is the path A4.1 measured and the one a caller that never batches still pays, so it has
     * to be as strictly asserted as the batch's own: if the two paths disagreed about a birth, one of
     * these two runs would fail rather than the difference being reported as a performance result.
     */
    private static List<DemographicOutcome> commitOneAtATime(Fixture fixture,
            List<DemographicTransition> proposals) {
        List<DemographicOutcome> outcomes = new ArrayList<>(proposals.size());
        for (DemographicTransition proposal : proposals) {
            DemographicTransition.Birth birth = (DemographicTransition.Birth) proposal;
            outcomes.add(new DemographicOutcome.Committed(birth,
                    fixture.simulation().birthPerson(birth.name(), birth.biologicalSex(),
                            birth.firstParentId(), birth.secondParentId(), birth.householdId())));
        }
        return outcomes;
    }

    // ------------------------------------------------------------------------------------------
    // The two paths
    // ------------------------------------------------------------------------------------------

    /** One window of {@code k} births, each naming living parents of the household's own settlement. */
    private static List<DemographicTransition> proposals(Fixture fixture, int window) {
        List<Household> households = fixture.households();
        List<DemographicTransition> proposals = new ArrayList<>(window);
        for (int index = 0; index < window; index++) {
            Household household = households.get(index % households.size());
            long[] parents = parentsIn(household.settlementId().value());
            proposals.add(new DemographicTransition.Birth(Optional.of("Child " + (index + 1)), Optional.empty(), 
                    PersonId.of(parents[0]), PersonId.of(parents[1]), household.id()));
        }
        return proposals;
    }

    /** The two ids in a settlement whose people are always alive with a known birth, by placement. */
    private static long[] parentsIn(long settlement) {
        long first = (settlement - 1L) * IdentityScaleFixture.PEOPLE_PER_SETTLEMENT + 1L;
        return new long[] {first, first + 1L};
    }

    /** One cohort of {@code window} identities in a single commit: the existing batch, not a birth. */
    private static Cohort cohort(int identities, int window) {
        Fixture fixture = fixture(identities);
        List<PersonDraft> drafts = new ArrayList<>(window);
        for (int index = 1; index <= window; index++) {
            drafts.add(new PersonDraft(Optional.of("Cohort " + index), fixture.households().get(0).settlementId(), Optional.empty()));
        }
        long before = allocatedBytes();
        long start = System.nanoTime();
        List<Person> created = fixture.simulation().createPeople(drafts);
        long nanos = System.nanoTime() - start;
        long allocated = allocatedSince(before);
        assertEquals(window, created.size());
        assertTrue(created.stream().allMatch(person -> person.birthAt().isEmpty()),
                "a cohort invents no birth time, which is why it is not a birth");
        return new Cohort(nanos, allocated);
    }

    /**
     * The world after the window, asserted rather than assumed: every proposal committed, the identities
     * are exactly the canonical birth's output — newborn with the window's own birth tick, both parents in
     * order, a household membership — and each affected settlement counts its living identities again.
     */
    private static void assertWindow(Fixture fixture, int window, List<DemographicOutcome> outcomes) {
        assertEquals(window, outcomes.size());
        int born = 0;
        for (DemographicOutcome outcome : outcomes) {
            assertTrue(outcome instanceof DemographicOutcome.Committed, () -> "outcome was " + outcome);
            DemographicTransition.Birth proposal = (DemographicTransition.Birth) outcome.transition();
            Person child = ((DemographicOutcome.Committed) outcome).person();
            assertEquals(SimulationTime.of(WINDOW_TICK), child.birthAt().orElseThrow(),
                    "a birth is dated at the window it was committed in");
            assertEquals(List.of(proposal.firstParentId(), proposal.secondParentId()), child.parents(),
                    "both parents are recorded, in the order the proposal named them");
            assertEquals(Optional.of(proposal.householdId()),
                    fixture.simulation().householdOf(child.id()).map(Household::id),
                    "the newborn joins the household the proposal named");
            born++;
        }
        assertEquals(window, born);
        assertEquals(fixture.basePopulation() + window, fixture.simulation().persons().size());
        assertEquals(fixture.baseHistory() + window, fixture.simulation().history().size(),
                "one PersonBorn fact per committed birth, and none for a window that only decided");
        // One pass over the people, not one per settlement: the check must not cost more than the
        // operation it is checking, or the measurement would be the assertion's.
        Map<SettlementId, Long> livingById = new HashMap<>();
        for (Person person : fixture.simulation().persons().all()) {
            if (person.alive()) {
                livingById.merge(person.settlementId(), 1L, Long::sum);
            }
        }
        for (Settlement settlement : fixture.simulation().settlements().all()) {
            assertEquals(livingById.getOrDefault(settlement.id(), 0L), settlement.population(),
                    "settlement " + settlement.id().value() + " counts exactly its living identities");
        }
        assertTrue(fixture.simulation().history().all().stream()
                .filter(fact -> fact instanceof PersonBorn).count() >= window);
    }

    // ------------------------------------------------------------------------------------------
    // Fixture, shared with the candidate harness's shape
    // ------------------------------------------------------------------------------------------

    /** One restored world, its household list, and the counts the window started from. */
    private record Fixture(WorldSimulation simulation, List<Household> households, int basePopulation,
            int baseHistory) {
    }

    private static Fixture fixture(int size) {
        List<Person> people = agedPeople(size);
        List<Settlement> settlements = IdentityScaleFixture.settlements(size, 3L);
        List<Household> households = IdentityScaleFixture.households(people);
        List<Building> buildings = IdentityScaleFixture.buildings(settlements.size(), households);
        List<HistoricalFact> history = IdentityScaleFixture.history(settlements, people);
        WorldSimulation simulation = new WorldSimulation(
                new SimulationContext(SimulationTime.of(WINDOW_TICK), IdentityScaleFixture.NO_WORLD,
                        Settlements.restore(settlements), WorldHistory.restore(history),
                        new SimulationRandom(SimulationData.DEFAULT_SEED), Persons.restore(people),
                        Buildings.restore(buildings), Households.restore(households)),
                List.of());
        return new Fixture(simulation, households, simulation.persons().size(),
                simulation.history().size());
    }

    /**
     * The people with their known births spread over a life, exactly as the candidate harness does.
     *
     * <p>No age is used by this harness — a window's cost does not depend on who is eligible — but a
     * fixture whose people were all two years old would make the two harnesses' worlds different shapes
     * for no reason, and the birth transaction's own history check reads the clock rather than an age.
     */
    private static List<Person> agedPeople(int size) {
        List<Person> source = IdentityScaleFixture.detailedPeople(size);
        List<Person> aged = new ArrayList<>(source.size());
        for (Person person : source) {
            if (person.birthAt().isEmpty()) {
                aged.add(person);
                continue;
            }
            long years = ((person.id().value() - 1L) % IdentityScaleFixture.PEOPLE_PER_SETTLEMENT) * 85L
                    / IdentityScaleFixture.PEOPLE_PER_SETTLEMENT;
            long days = person.id().value() % 365L;
            long birth = WINDOW_TICK - years * HumanTime.TICKS_PER_YEAR - days * SimulationTime.TICKS_PER_DAY;
            aged.add(new Person(person.id(), person.name(), person.settlementId(), person.alive(),
                    person.projectionEpoch(), person.projectionActive(), person.parents(),
                    person.canonicalSpouse(), Optional.of(SimulationTime.of(birth)), person.location(),
                    person.occupation(), person.biologicalSex()));
        }
        return List.copyOf(aged);
    }

    private record Round(long nanos, long allocated, List<DemographicOutcome> outcomes) {

        Round min(Round other) {
            return nanos <= other.nanos ? this : other;
        }
    }

    private record Cohort(long nanos, long allocated) {
    }

    private static double millis(long nanos) {
        return nanos / 1_000_000.0;
    }

    private static String mebibytes(long bytes) {
        return bytes < 0L ? "n/a" : String.format(Locale.ROOT, "%.1fMiB", bytes / (1024.0 * 1024.0));
    }

    private static long allocatedBytes() {
        return ALLOCATION_BEAN == null
                ? -1L
                : ALLOCATION_BEAN.getThreadAllocatedBytes(Thread.currentThread().threadId());
    }

    private static long allocatedSince(long before) {
        long after = allocatedBytes();
        return before < 0L || after < 0L ? -1L : after - before;
    }

    private static final com.sun.management.ThreadMXBean ALLOCATION_BEAN = allocationBean();

    private static com.sun.management.ThreadMXBean allocationBean() {
        try {
            java.lang.management.ThreadMXBean bean = java.lang.management.ManagementFactory.getThreadMXBean();
            if (bean instanceof com.sun.management.ThreadMXBean allocated) {
                if (!isThreadAllocatedMemoryEnabled(allocated)) {
                    allocated.setThreadAllocatedMemoryEnabled(true);
                }
                return isThreadAllocatedMemoryEnabled(allocated) ? allocated : null;
            }
        } catch (UnsupportedOperationException | SecurityException unavailable) {
            return null;
        }
        return null;
    }

    private static boolean isThreadAllocatedMemoryEnabled(com.sun.management.ThreadMXBean bean) {
        return bean.isThreadAllocatedMemoryEnabled();
    }
}
