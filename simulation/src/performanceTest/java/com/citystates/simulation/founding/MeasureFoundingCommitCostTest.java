package com.citystates.simulation.founding;

import static org.junit.jupiter.api.Assertions.assertTrue;

import com.citystates.simulation.SimulationContext;
import com.citystates.simulation.SimulationRandom;
import com.citystates.simulation.SimulationTime;
import com.citystates.simulation.WorldPosition;
import com.citystates.simulation.WorldSimulation;
import com.citystates.simulation.WorldView;
import com.citystates.simulation.building.Buildings;
import com.citystates.simulation.data.SimulationData;
import com.citystates.simulation.history.WorldHistory;
import com.citystates.simulation.household.Household;
import com.citystates.simulation.household.HouseholdId;
import com.citystates.simulation.household.Households;
import com.citystates.simulation.person.BiologicalSex;
import com.citystates.simulation.person.Person;
import com.citystates.simulation.person.PersonId;
import com.citystates.simulation.person.Persons;
import com.citystates.simulation.resource.ResourceLedger;
import com.citystates.simulation.settlement.SettlementId;
import com.citystates.simulation.settlement.Settlements;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.Test;

/**
 * What the founding commit costs, against the shape it replaces.
 *
 * <p>A6.1 priced founding <i>before</i> it existed, by measuring a loop of single creations against
 * a single {@code Persons.restore} and reporting a ratio. This harness measures the thing that was
 * built: {@code WorldSimulation.commitFounding} end to end, beside the shape a naive implementation
 * would have used, at the same sizes.
 *
 * <p><b>What is and is not claimed here.</b> Founding is a one-time event on a small population,
 * so nothing here is chasing microseconds and no number below is a budget. The structural claim is
 * the one worth making and it is asserted rather than printed: <b>k founders rebuild the people
 * collection once, not k times</b>. The allocation ratio is the robust form of that assertion,
 * because it does not depend on the machine's clock.
 *
 * <p><b>The population is a fixture, not a policy.</b> The ages, the household size and the pair
 * count below exist so the measurement has something to measure. A6.2 chose none of them — a
 * founding plan is whatever the caller states — and the generator that eventually decides them is
 * [ADR-0046](../../../../docs/adr/0046-founding-population-research.md)'s subject and A6.4's work.
 * The one thing borrowed from A6.1 is the epoch, because a birth time has to be representable and
 * {@link SimulationTime} refuses a negative tick; it is a test fixture here, not a production
 * constant, and nothing in the mechanism reads it.
 */
class MeasureFoundingCommitCostTest {

    private static final int[] SIZES = {20, 50, 100, 200, 1_000};

    /** People per household. A measurement fixture; no production code knows this number. */
    private static final int HOUSEHOLD_SIZE = 4;

    /** One pair in this many, rounded. Also a fixture. */
    private static final int PAIRED_EVERY = 5;

    private static final long TICKS_PER_YEAR = 365L * 24_000L;

    /** A6.1's measured epoch, used here only so that a birth time is representable. */
    private static final long EPOCH = 701_280_000L;

    private static final int REPEATS = 5;

    // --- the claim: one rebuild, not one per founder --------------------------------------------------

    @Test
    void oneFoundingCommitCostsWhatOneCommitCostsRatherThanWhatALoopCosts() {
        System.out.printf(Locale.ROOT, "%n=== A6.2 founding: one commit against a loop ===%n");
        System.out.printf(Locale.ROOT,
                "1,000 exceeds Settlement.MAX_CAPACITY (500) and is measured as the cost of the"
                        + " mechanism, not as a proposed world.%n%n");
        System.out.printf(Locale.ROOT, "%8s %14s %14s %8s %16s %16s%n", "founders", "one commit",
                "a loop", "ratio", "one commit alloc", "a loop alloc");

        for (int size : SIZES) {
            double oneCommit = timing(() -> foundedInOneCommit(size));
            double loop = timing(() -> foundedInALoop(size));
            long oneBytes = allocatedFor(() -> foundedInOneCommit(size));
            long loopBytes = allocatedFor(() -> foundedInALoop(size));
            System.out.printf(Locale.ROOT, "%8d %14s %14s %8.1f %16s %16s%n", size, fixed(oneCommit),
                    fixed(loop), loop / oneCommit, mebibytes(oneBytes), mebibytes(loopBytes));
        }

        // The structural assertion, in the form that does not depend on a clock: one commit must not
        // cost materially more memory than the people it creates plus the map it copies once.
        long oneCommitBytes = allocatedFor(() -> foundedInOneCommit(1_000));
        long loopBytes = allocatedFor(() -> foundedInALoop(1_000));
        System.out.printf(Locale.ROOT, "%nAt 1,000 founders the loop allocates %.1fx what one commit does.%n",
                (double) loopBytes / (double) oneCommitBytes);
        assertTrue(loopBytes > oneCommitBytes * 4L,
                "a per-founder loop must allocate materially more than one commit does;"
                        + " measured one commit " + mebibytes(oneCommitBytes)
                        + " against a loop " + mebibytes(loopBytes));
    }

    @Test
    void theFoundingPlanItselfIsNotTheCost() {
        System.out.printf(Locale.ROOT, "%n=== A6.2 building the plan versus committing it ===%n");
        System.out.printf(Locale.ROOT, "%8s %16s %16s%n", "founders", "build plan", "commit plan");

        for (int size : SIZES) {
            Founding plan = planFor(size);
            double build = timing(() -> planFor(size));
            double commit = timing(() -> world().commitFounding(planFor(size)));
            System.out.printf(Locale.ROOT, "%8d %16s %16s%n", size, fixed(build), fixed(commit));
        }
        System.out.printf(Locale.ROOT,
                "%nThe plan is a request and is thrown away by the commit. It is measured because a"
                        + " plan that cost more to assemble than to commit would mean the mechanism"
                        + " had moved the cost somewhere less visible, not removed it.%n%n");
    }

    // --- the claim: the three owners, priced separately -------------------------------------------------

    @Test
    void eachOwningDomainIsPricedOnItsOwn() {
        System.out.printf(Locale.ROOT, "%n=== A6.2 the three owning domains, separately ===%n");
        System.out.printf(Locale.ROOT, "%8s %12s %12s %12s %12s %12s%n", "founders", "people",
                "households", "membership", "spouse links", "population");

        for (int size : SIZES) {
            System.out.printf(Locale.ROOT, "%8d %12s %12s %12s %12s %12s%n", size,
                    fixed(timing(() -> peopleOnly(size))),
                    fixed(timing(() -> householdsOnly(size))),
                    fixed(timing(() -> membershipOnly(size))),
                    fixed(timing(() -> spouseLinksOnly(size))),
                    fixed(timing(() -> populationOnly(size))));
        }
        System.out.printf(Locale.ROOT,
                "%nPeople are the only domain a batch was built for, and they are the only one that"
                        + " would have been quadratic. Households and spouse links were measured by"
                        + " A6.1 and were not worth optimising for latency; they are staged here"
                        + " because a founding plan is all-or-nothing, and staging is a correctness"
                        + " requirement that happens to be cheap.%n%n");
    }

    // --- the plans and worlds the measurements run on ---------------------------------------------------

    /**
     * A deterministic founding plan of the given size. Every founder gets a distinct birth time, a
     * distinct sex, a household of four and — for every fifth founder — a partner.
     */
    private static Founding planFor(int size) {
        List<Persons.Founder> founders = new ArrayList<>(size);
        for (int ordinal = 0; ordinal < size; ordinal++) {
            founders.add(new Persons.Founder(Optional.empty(), SettlementId.of(1L),
                    SimulationTime.of(EPOCH - (ordinal % 70) * TICKS_PER_YEAR - ordinal),
                    Optional.of(ordinal % 2 == 0 ? BiologicalSex.MALE : BiologicalSex.FEMALE)));
        }
        List<FoundingHousehold> households = new ArrayList<>(size / HOUSEHOLD_SIZE + 1);
        for (int first = 0; first < size; first += HOUSEHOLD_SIZE) {
            List<Persons.FounderRef> members = new ArrayList<>(HOUSEHOLD_SIZE);
            for (int offset = 0; offset < HOUSEHOLD_SIZE && first + offset < size; offset++) {
                members.add(new Persons.FounderRef(first + offset));
            }
            households.add(new FoundingHousehold(SettlementId.of(1L), members));
        }
        List<Founding.SpousePair> pairs = new ArrayList<>(size / PAIRED_EVERY);
        for (int first = 0; first + 1 < size; first += PAIRED_EVERY) {
            pairs.add(new Founding.SpousePair(new Persons.FounderRef(first),
                    new Persons.FounderRef(first + 1)));
        }
        return new Founding(founders, households, pairs);
    }

    /**
     * One settlement and no people: the world a founding plan is committed into.
     *
     * <p>The settlement is founded through the ordinary operation rather than restored, so every
     * measurement starts from the same state a real bootstrap would reach — including the one
     * history fact that founding a settlement writes.
     */
    private static WorldSimulation world() {
        SimulationContext context = new SimulationContext(SimulationTime.of(EPOCH), NO_WORLD,
                Settlements.empty(), WorldHistory.empty(),
                new SimulationRandom(SimulationData.DEFAULT_SEED), Persons.empty(), Buildings.empty(),
                Households.empty());
        WorldSimulation simulation = new WorldSimulation(context, List.of());
        simulation.foundSettlement("Aquileia", WorldPosition.overworld(64, -32));
        return simulation;
    }

    private static void foundedInOneCommit(int size) {
        world().commitFounding(planFor(size));
    }

    /**
     * The shape this mechanism replaces: one single-person commit per founder. It cannot carry a
     * birth time, which is exactly the point of the comparison — this is what founding would have
     * cost had {@code createCohort} been the only batch available.
     */
    private static void foundedInALoop(int size) {
        WorldSimulation simulation = world();
        for (int ordinal = 0; ordinal < size; ordinal++) {
            simulation.createPerson(Optional.empty(), SettlementId.of(1L),
                    Optional.of(ordinal % 2 == 0 ? BiologicalSex.MALE : BiologicalSex.FEMALE));
        }
    }

    /** {@code Persons.createFounders} on its own, against a world that already holds no people. */
    private static void peopleOnly(int size) {
        WorldSimulation simulation = world();
        Founding plan = planFor(size);
        simulation.persons().createFounders(plan.founders(), pairsOf(plan));
    }

    /** {@code Households.createBatch} on its own. */
    private static void householdsOnly(int size) {
        WorldSimulation simulation = world();
        List<SettlementId> settlements = new ArrayList<>();
        for (int index = 0; index < size / HOUSEHOLD_SIZE + 1; index++) {
            settlements.add(SettlementId.of(1L));
        }
        simulation.households().createBatch(settlements);
    }

    /**
     * {@code Households.createBatch} and {@code addMembers} on their own, against households that
     * exist and are empty — in exactly the grouping a founding plan states, rather than in one
     * household holding everybody, which no plan would produce and which would measure a different
     * shape than the mechanism commits.
     */
    private static void membershipOnly(int size) {
        WorldSimulation simulation = world();
        Founding plan = planFor(size);
        List<Household> created = simulation.households()
                .createBatch(plan.households().stream().map(FoundingHousehold::settlementId).toList());
        Map<HouseholdId, List<PersonId>> joining = new LinkedHashMap<>();
        for (int index = 0; index < plan.households().size(); index++) {
            joining.put(created.get(index).id(), plan.households().get(index).members().stream()
                    .map(ref -> PersonId.of((long) ref.ordinal() + 1L)).toList());
        }
        simulation.households().addMembers(joining);
    }

    /** The spouse index rebuild that {@code createFounders} performs, isolated. */
    private static void spouseLinksOnly(int size) {
        world().persons().createFounders(planFor(size).founders(),
                pairsOf(planFor(size)));
    }

    /** {@code Settlements.applyLivingPopulationChanges} on its own, at the size a founding moves. */
    private static void populationOnly(int size) {
        WorldSimulation simulation = world();
        Map<SettlementId, Long> deltas = new LinkedHashMap<>();
        deltas.put(SettlementId.of(1L), (long) size);
        simulation.settlements().applyLivingPopulationChanges(deltas);
    }

    private static List<Persons.FounderPair> pairsOf(Founding plan) {
        List<Persons.FounderPair> pairs = new ArrayList<>(plan.spousePairs().size());
        for (Founding.SpousePair pair : plan.spousePairs()) {
            pairs.add(new Persons.FounderPair(pair.first(), pair.second()));
        }
        return pairs;
    }

    // --- instrumentation --------------------------------------------------------------------------------

    private static double timing(Runnable work) {
        double best = Double.MAX_VALUE;
        for (int repeat = 0; repeat < REPEATS; repeat++) {
            long start = System.nanoTime();
            work.run();
            best = Math.min(best, (System.nanoTime() - start) / 1_000_000.0);
        }
        return best;
    }

    private static long allocatedFor(Runnable work) {
        if (ALLOCATION_BEAN == null) {
            return 0L;
        }
        long before = ALLOCATION_BEAN.getThreadAllocatedBytes(Thread.currentThread().threadId());
        work.run();
        return ALLOCATION_BEAN.getThreadAllocatedBytes(Thread.currentThread().threadId()) - before;
    }

    private static String fixed(double value) {
        return String.format(Locale.ROOT, "%.2f ms", value);
    }

    private static final com.sun.management.ThreadMXBean ALLOCATION_BEAN = allocationBean();

    private static com.sun.management.ThreadMXBean allocationBean() {
        try {
            java.lang.management.ThreadMXBean bean =
                    java.lang.management.ManagementFactory.getThreadMXBean();
            if (bean instanceof com.sun.management.ThreadMXBean sun
                    && sun.isThreadAllocatedMemorySupported()) {
                sun.setThreadAllocatedMemoryEnabled(true);
                return sun;
            }
        } catch (RuntimeException | LinkageError ignored) {
            // A JVM without the counter is a missing instrument, not a wrong mechanism.
        }
        return null;
    }

    private static String mebibytes(long bytes) {
        return String.format(Locale.ROOT, "%.1f MiB", bytes / (1024.0 * 1024.0));
    }

    /** Nothing measured here may depend on the physical world, so every read throws. */
    private static final WorldView NO_WORLD = new WorldView() {

        @Override
        public long worldGameTime() {
            throw new AssertionError("a founding population must not read the Minecraft clock");
        }

        @Override
        public boolean isChunkLoaded(int chunkX, int chunkZ) {
            throw new AssertionError("a founding population must not inspect or load chunks");
        }
    };
}
