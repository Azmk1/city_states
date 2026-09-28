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
import com.citystates.simulation.demography.DemographicSeam;
import com.citystates.simulation.demography.DemographicTransition;
import com.citystates.simulation.demography.FertilitySubsystem;
import com.citystates.simulation.demography.FertilityV1Policy;
import com.citystates.simulation.history.HistoricalFact;
import com.citystates.simulation.history.WorldHistory;
import com.citystates.simulation.household.Household;
import com.citystates.simulation.household.Households;
import com.citystates.simulation.person.BiologicalSex;
import com.citystates.simulation.person.HumanTime;
import com.citystates.simulation.person.Person;
import com.citystates.simulation.person.PersonId;
import com.citystates.simulation.person.PersonLocation;
import com.citystates.simulation.person.Occupation;
import com.citystates.simulation.person.Persons;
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
 * What one complete Fertility V1 window costs, end to end, at the capacity target.
 *
 * <p><b>Why this harness exists.</b> A4.5 measured the commit and A4.1 measured the discovery, and
 * neither measured the thing the era now has: a <b>whole</b> window, from the population walk to the
 * last committed fact, at a million identities, with the real hazard. A number assembled from two
 * earlier numbers is not a number, and the last question Campaign A has to answer for the next
 * campaign is what one fertility window actually costs on the server thread.
 *
 * <p><b>Three worlds, because one timing cannot be attributed.</b>
 *
 * <ol>
 *   <li><b>No pairs.</b> The full population with no canonical spouse links at all. This is the
 *       floor: the cost of walking every person and finding nothing to decide. It is the shape most
 *       real worlds are in today, since an identity created by an operator command has no birth time
 *       and so can never be a candidate.
 *   <li><b>Pairs that cannot be eligible.</b> The same population with every person's biology
 *       recorded as intersex, so the traversal finds every pair and every one of them is refused at
 *       the same condition. This is the cost of finding the pairs and judging them, with no commit
 *       following.
 *   <li><b>The realistic window.</b> The committed A4.1 fixture, aged and sexed the way a real
 *       population is, at the frozen hazard. This is the number the era has to design around.
 * </ol>
 *
 * <p><b>Discovery, decision and commit are timed separately</b> within the realistic window, because
 * they have completely different shapes: the first two are linear in the population and the third is
 * one immutable rebuild plus its per-child records. A single total would hide which one moved.
 *
 * <p><b>Same fixture as the era's other evidence.</b> The people, households, settlements and history
 * come from {@link IdentityScaleFixture} — the fixture every identity-scale number in this repository
 * was measured on — with the same ageing this repository's other fertility harness applied, so the
 * figures here can be read beside {@code docs/PERFORMANCE.md} rather than against a new baseline.
 * Where this harness adds what that fixture lacks, it says so: <b>biological sex</b>, which
 * {@code IdentityScaleFixture} leaves unset because no other measurement has needed it. A pair of
 * people the model cannot describe biologically is not a fertility candidate, so a fixture without
 * sex would measure a rule finding nothing.
 *
 * <p><b>Not a benchmark and no threshold.</b> The assertions are structural — the three worlds differ
 * in the way they are supposed to, the commit count equals the proposal count, the count still equals
 * the living identities afterwards — so that a run which silently measured nothing fails instead of
 * printing a fast number. The timings are observations with a date, not gates.
 */
class MeasureFertilityWindowCostTest {

    /** Sizes measured, matching the identity-scale evidence's own ladder. */
    private static final int[] SIZES = {10_000, 100_000, 1_000_000};

    /**
     * The clock a window is evaluated on.
     *
     * <p>Far enough in that every age in the fixture's spread is in the past, and an exact multiple of
     * the window length — without which the subsystem never fires and the whole harness measures a
     * rule that does nothing.
     */
    private static final long WINDOW_TICK = 5_000_400_000L;

    /** Best of this many timed rounds, after one untimed warm-up. A window mutates nothing until its
     * commit, so repeats are fair. */
    private static final int ROUNDS = 3;

    /** One world's shape of work, in the three parts a window is made of. */
    private record WindowCost(String shape, int identities, long pairs, int eligible, int proposed,
            int committed, long decideNanos, long decideAllocated, long commitNanos,
            long commitAllocated) {

        long totalNanos() {
            return decideNanos + commitNanos;
        }
    }

    @Test
    void measureEveryWindowShapeAtEveryScale() {
        System.out.printf(Locale.ROOT, "%n=== one complete Fertility V1 window (A4.6) ===%n");
        System.out.printf(Locale.ROOT,
                "hazard=%d/%d  window=%d days  age=[%d,%d)  spacing=%d days  best of %d rounds%n",
                FertilityV1Policy.BASE_HAZARD_NUMERATOR, FertilityV1Policy.BASE_HAZARD_DENOMINATOR,
                FertilityV1Policy.EVALUATION_WINDOW_DAYS, FertilityV1Policy.MINIMUM_FERTILE_AGE_YEARS,
                FertilityV1Policy.MAXIMUM_FERTILE_AGE_YEARS, FertilityV1Policy.MINIMUM_SPACING_DAYS,
                ROUNDS);
        assertEquals(0L, WINDOW_TICK % FertilityV1Policy.EVALUATION_WINDOW_TICKS,
                "the window is evaluated on its own boundary, as a rule's cadence is");

        for (int size : SIZES) {
            WindowCost noPairs = measure("noPairs", agedWorld(size, false, false));
            WindowCost ineligible = measure("pairsIneligible", agedWorld(size, true, true));
            WindowCost realistic = measure("realistic", agedWorld(size, true, false));

            report(noPairs);
            report(ineligible);
            report(realistic);

            assertEquals(0, noPairs.pairs(), "a world with no canonical links holds no pairs");
            assertEquals(0, noPairs.proposed(), "and so proposes nothing");
            assertTrue(ineligible.pairs() > 0, "the intersex world must still hold pairs, or it"
                    + " measures the no-pairs world and the eligibility condition is untested");
            assertEquals(0, ineligible.eligible(),
                    "and none of them is eligible, because the model cannot read intersex as"
                            + " sufficient for natural conception");
            assertTrue(realistic.eligible() > 0,
                    "the realistic world must hold eligible pairs, or this measures nothing");
            assertTrue(realistic.proposed() > 0,
                    "and the frozen hazard must conceive at this scale, or the commit half of the"
                            + " measurement is never taken");
            assertEquals(realistic.proposed(), realistic.committed(),
                    "every proposal this rule makes is one the canonical transaction accepts, because"
                        + " the rule proposes nothing it has not already checked for itself");
        }
    }

    @Test
    void aCommittedWindowLeavesTheCountEqualToTheLivingIdentities() {
        // The one assertion that makes the rest of the numbers mean anything: if a commit moved the
        // count by anything other than the children it created, the world would need reconciling on
        // the next load and every figure above would be measuring a world that had drifted.
        World world = agedWorld(10_000, true, false);
        SimulationContext context = world.context();
        long populationBefore = totalPopulation(context);
        int peopleBefore = context.persons().size();

        List<DemographicTransition> proposals = decideAndCollect(world);
        List<DemographicOutcome> outcomes = world.simulation()
                .commitDemographicTransitions(proposals);
        long populationAfter = totalPopulation(context);

        List<String> refusals = outcomes.stream()
                .filter(DemographicOutcome.Refused.class::isInstance)
                .map(outcome -> ((DemographicOutcome.Refused) outcome).reason())
                .toList();
        assertEquals(List.of(), refusals,
                "every proposal this rule makes is one the canonical transaction accepts, because"
                        + " the rule proposes nothing it has not already checked for itself");
        assertEquals(proposals.size(), populationAfter - populationBefore,
                "the count moves by exactly the number of committed children, with no clamp and no"
                        + " anonymous population");
        assertEquals(peopleBefore + proposals.size(), context.persons().size(),
                "and so does the population: one identity per child, never a count without one");
        assertEquals(populationAfter, living(context.persons()),
                "and the count equals the living identities, which is what makes a correct world need"
                        + " no demographic reconciliation after a restart");
    }

    private static long totalPopulation(SimulationContext context) {
        long total = 0L;
        for (Settlement settlement : context.settlements().all()) {
            total += settlement.population();
        }
        return total;
    }

    // --- measuring ------------------------------------------------------------------------------------

    private static WindowCost measure(String shape, World world) {
        long bestDecide = Long.MAX_VALUE;
        long bestDecideAllocated = -1L;
        long bestCommit = Long.MAX_VALUE;
        long bestCommitAllocated = -1L;
        int pairs = 0;
        int eligible = 0;
        int proposed = 0;
        int committed = 0;

        // One untimed round first. The three shapes are measured in a fixed order at each size, so
        // without this the first shape pays for the JIT compiling the traversal and the later ones
        // read as faster for a reason that has nothing to do with what they do. A warm-up makes the
        // three comparable, which is the only reason to report them side by side.
        evaluateAndDiscard(world);

        for (int round = 0; round < ROUNDS; round++) {
            List<DemographicTransition> sink = new ArrayList<>();
            DemographicSeam seam = new DemographicSeam(world.context(), sink::add);
            world.simulation().restoreTick(WINDOW_TICK - 1L);

            long decideAllocatedBefore = allocatedBytes();
            long decideStart = System.nanoTime();
            FertilitySubsystem.Evaluation evaluation = FertilitySubsystem.evaluate(seam);
            long decideNanos = System.nanoTime() - decideStart;
            long decideAllocated = allocatedSince(decideAllocatedBefore);

            // The commit is timed on a world restored from the same starting state, so a round's
            // commit does not inherit the children the previous round committed.
            World committing = restore(world);
            committing.simulation().restoreTick(WINDOW_TICK - 1L);
            long commitAllocatedBefore = allocatedBytes();
            long commitStart = System.nanoTime();
            List<DemographicOutcome> outcomes = committing.simulation()
                    .commitDemographicTransitions(List.copyOf(sink));
            long commitNanos = System.nanoTime() - commitStart;
            long commitAllocated = allocatedSince(commitAllocatedBefore);

            int accepted = (int) outcomes.stream()
                    .filter(DemographicOutcome.Committed.class::isInstance).count();
            if (decideNanos < bestDecide) {
                bestDecide = decideNanos;
                bestDecideAllocated = decideAllocated;
                bestCommit = commitNanos;
                bestCommitAllocated = commitAllocated;
                pairs = evaluation.pairs();
                eligible = evaluation.eligible();
                proposed = sink.size();
                committed = accepted;
            }
        }
        return new WindowCost(shape, world.identities(), pairs, eligible, proposed, committed,
                bestDecide, bestDecideAllocated, bestCommit, bestCommitAllocated);
    }

    private static List<DemographicTransition> decideAndCollect(World world) {
        List<DemographicTransition> sink = new ArrayList<>();
        world.simulation().restoreTick(WINDOW_TICK - 1L);
        FertilitySubsystem.evaluate(new DemographicSeam(world.context(), sink::add));
        return sink;
    }

    /** One untimed evaluation, so the timed rounds are not paying to compile the traversal. */
    private static void evaluateAndDiscard(World world) {
        world.simulation().restoreTick(WINDOW_TICK - 1L);
        FertilitySubsystem.evaluate(new DemographicSeam(world.context(), ignored -> { }));
    }

    /** Why the canonical transaction refused a proposal, for a failure message that has to be readable. */
    private static String refusalsOf(List<DemographicOutcome> outcomes) {
        StringBuilder reasons = new StringBuilder();
        for (DemographicOutcome outcome : outcomes) {
            if (outcome instanceof DemographicOutcome.Refused refused) {
                reasons.append(refused.reason()).append("; ");
            }
        }
        return reasons.isEmpty() ? "none" : reasons.toString();
    }

    private static void report(WindowCost cost) {
        System.out.printf(Locale.ROOT,
                "n=%-9d %-16s pairs=%-7d eligible=%-7d proposed=%-6d committed=%-6d "
                        + "decide=%8.1fms (%s)  commit=%8.1fms (%s)  total=%8.1fms%n",
                cost.identities(), cost.shape(), cost.pairs(), cost.eligible(), cost.proposed(),
                cost.committed(),
                cost.decideNanos() / 1_000_000.0, mebibytes(cost.decideAllocated()),
                cost.commitNanos() / 1_000_000.0, mebibytes(cost.commitAllocated()),
                cost.totalNanos() / 1_000_000.0);
    }

    // --- the world -----------------------------------------------------------------------------------

    /**
     * One restored world and the simulation that will tick it.
     *
     * <p>Carrying the {@link SimulationContext} rather than only the {@link WorldSimulation} is what
     * lets the harness build a seam over the same world: {@code DemographicSeam}'s constructor is
     * public by design, and a harness that needed a private accessor to ask a rule what it decided
     * would be evidence that the rule's own report surface is missing rather than that the harness
     * is convenient.
     */
    private record World(SimulationContext context, WorldSimulation simulation, int identities,
            List<Person> people) {
    }

    /**
     * The committed identity fixture, aged, and optionally paired and sexed.
     *
     * @param size identities
     * @param paired whether to give every fifth person the canonical spouse link the fixture builds
     * @param sexed whether to record a male/female biology, or to make every person intersex so that
     *     no pair can be eligible
     */
    private static World agedWorld(int size, boolean paired, boolean sexed) {
        List<Person> people = new ArrayList<>(size);
        for (Person person : IdentityScaleFixture.detailedPeople(size)) {
            people.add(aged(person, paired, sexed));
        }
        return world(people, size);
    }

    /**
     * One fixture person, aged into the fertility window and given whatever biology the shape wants.
     *
     * <p>The age is a function of the id so the fixture is deterministic and its eligible fraction is
     * stable across runs, and it is spread <i>per settlement</i> so the two members of a canonical
     * pair — always adjacent ids here — land within a year of each other the way a real pair does.
     * Spreading by an arithmetic step across the population instead would put nearly every pair
     * outside the window at once and measure a world with almost no candidates.
     */
    private static Person aged(Person person, boolean paired, boolean sexed) {
        long years = ((person.id().value() - 1L) % IdentityScaleFixture.PEOPLE_PER_SETTLEMENT) * 85L
                / IdentityScaleFixture.PEOPLE_PER_SETTLEMENT;
        long days = person.id().value() % 365L;
        Optional<BiologicalSex> sex = sexed
                ? Optional.of(BiologicalSex.INTERSEX)
                : Optional.of(person.id().value() % 2L == 0L ? BiologicalSex.FEMALE
                        : BiologicalSex.MALE);
        // A person whose birth the fixture does not record keeps it unrecorded — an unknown age is
        // exactly the case an age-windowed rule must refuse rather than guess — but the link and the
        // biology are still rewritten, because a world meant to hold no pairs has to hold none at all
        // rather than none of the pairs whose ages happen to be known.
        Optional<SimulationTime> birth = person.birthAt()
                .map(ignored -> SimulationTime.of(WINDOW_TICK - years * HumanTime.TICKS_PER_YEAR
                        - days * SimulationTime.TICKS_PER_DAY));
        return new Person(person.id(), person.name(), person.settlementId(), person.alive(),
                person.projectionEpoch(), person.projectionActive(), person.parents(),
                paired ? person.canonicalSpouse() : Optional.empty(), birth,
                person.location(), person.occupation(), sex);
    }

    private static World world(List<Person> people, int size) {
        List<Person> ordered = List.copyOf(people);
        List<Settlement> settlements = IdentityScaleFixture.settlements(size, 0L);
        List<Household> households = IdentityScaleFixture.households(ordered);
        // The households name home buildings, so the buildings are part of loading a consistent world
        // rather than an optional extra: `Households.restore` refuses a household whose home is not
        // there, and a harness that dropped them would be measuring a world the model would reject.
        List<Building> buildings = IdentityScaleFixture.buildings(settlements.size(), households);
        List<HistoricalFact> history = IdentityScaleFixture.history(settlements, ordered);
        SimulationContext context = new SimulationContext(SimulationTime.of(WINDOW_TICK),
                IdentityScaleFixture.NO_WORLD, Settlements.restore(settlements),
                WorldHistory.restore(history), new SimulationRandom(SimulationData.DEFAULT_SEED),
                Persons.restore(ordered), Buildings.restore(buildings), Households.restore(households));
        return new World(context, new WorldSimulation(context, List.of(new FertilitySubsystem())),
                size, ordered);
    }

    /** The same world again, through the real load path, so a commit starts from a clean state. */
    private static World restore(World world) {
        SimulationData document = world.simulation().captureSnapshot().document();
        SimulationContext context = new SimulationContext(SimulationTime.of(document.tick()),
                IdentityScaleFixture.NO_WORLD, Settlements.restore(document.settlements()),
                WorldHistory.restore(document.history()), new SimulationRandom(document.seed()),
                Persons.restore(document.people()), Buildings.restore(document.buildings()),
                Households.restore(document.households()));
        return new World(context, new WorldSimulation(context, List.of(new FertilitySubsystem())),
                world.identities(), document.people());
    }

    private static int living(Persons persons) {
        int living = 0;
        for (Person person : persons.all()) {
            if (person.alive()) {
                living++;
            }
        }
        return living;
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
}
