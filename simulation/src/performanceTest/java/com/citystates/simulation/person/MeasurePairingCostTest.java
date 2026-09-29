package com.citystates.simulation.person;

import com.citystates.simulation.SimulationContext;
import com.citystates.simulation.SimulationRandom;
import com.citystates.simulation.SimulationTime;
import com.citystates.simulation.WorldSimulation;
import com.citystates.simulation.demography.MortalityV1Policy;
import com.citystates.simulation.settlement.SettlementId;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.Test;

/**
 * What Campaign B's two candidate mechanisms would cost: forming pairs one at a time through the
 * canonical spouse operation, and finding the pairs a settlement-local rule would consider.
 *
 * <p><b>This is the measurement that decided B1 needed a mechanism before it needed a policy, and it is
 * now the regression guard on that mechanism.</b> A pair is one canonical link on the lower-id
 * endpoint, so a pairing window proposes up to <i>k</i> links; if each of them rewrites the people
 * collection the way a single {@code establishSpouse} does, then a window's cost is <i>k</i> × the size
 * of the world. B1.1 measured exactly that against a staged stand-in; B1.2 built the real commit
 * ({@code Persons.establishSpousesBatch}) and this harness now measures the production path against the
 * loop it replaced, at three scales, and **fails if the batch ever allocates as much as the loop does**
 * — because the structural claim is the one that has to stay true, and wall clock is not.
 *
 * <p><b>This file measures a shape, not a policy.</b> It registers no subsystem, mutates no world that
 * outlives a measurement, and writes no production counter — and since B1.3 shipped the rule, every
 * predicate it uses is <b>the production one</b> ({@link PairingV1Policy} and {@link PairingSubsystem}),
 * rather than a second copy of the relationship rules living beside the harness the way B1.1's
 * research hypothesis did. Two of its three tests are cost measurements; the third is the kinship
 * characterization, which exists because "the rule excludes close kin" is a claim that has to be shown
 * family by family rather than asserted in prose.
 */
class MeasurePairingCostTest {

    /** The scales every campaign in this era measures at. */
    private static final int[] SIZES = {10_000, 100_000, 1_000_000};

    /**
     * The demographic cadence, from the policy, and a boundary far enough in to age a fixture in.
     *
     * <p>The fixture's oldest bucket is eighty years old, so an anchor at the document tick would ask
     * for a birth time before zero — which is what the first run of this harness did, and what
     * {@code SimulationTime} rightly refused rather than storing.
     */
    private static final long BOUNDARY_TICK = MortalityV1Policy.EVALUATION_WINDOW_TICKS * 2_000L;

    /** How many pairs a window might form, at each scale. */
    private static final int[] PAIRS_AT_10K = {1, 10, 100, 1_000};

    private static final int[] PAIRS_AT_100K = {1, 10, 100, 1_000};

    /** Fewer pairs at the target scale: one pass of the existing operation there is seconds, not milliseconds. */
    private static final int[] PAIRS_AT_1M = {1, 10, 100};

    @Test
    void onePairAtATimeCostsTheWorldOncePerPairAndTheBatchCostsItOnce() {
        System.out.printf(Locale.ROOT,
                "%n=== B1.2: forming k pairs one at a time, against the batched canonical commit ===%n"
                        + "establishSpouse writes one canonical link on the lower id and replaces the people"
                        + " collection, its lookup and its spouse index; establishSpousesBatch stages the"
                        + " same k links and publishes them in ONE rebuild. Both columns are production"
                        + " code paths now: the staged-restore stand-in B1.1 measured has been replaced by"
                        + " the real domain operation it stood in for.%n%n");
        System.out.printf(Locale.ROOT, "%10s %6s %14s %12s %12s %12s %10s %10s %14s %10s%n", "identities",
                "pairs", "per-pair ms", "total s", "allocated", "batch ms", "per pair", "speedup",
                "batch alloc", "links ok");

        for (int size : SIZES) {
            for (int pairs : pairCounts(size)) {
                IdentityScaleFixture.Lists lists = IdentityScaleFixture.detailed(size, 0L);
                IdentityScaleFixture.World world = IdentityScaleFixture.world(lists);
                List<long[]> chosen = unpairedPairs(world, pairs);

                WorldSimulation simulation = new WorldSimulation(contextFor(world), List.of());
                long beforeAllocation = allocatedBytes();
                long start = System.nanoTime();
                for (long[] pair : chosen) {
                    simulation.establishSpouse(PersonId.of(pair[0]), PersonId.of(pair[1]));
                }
                long elapsed = System.nanoTime() - start;
                long allocated = allocatedBytes() - beforeAllocation;
                long linked = 0L;
                for (long[] pair : chosen) {
                    if (simulation.spouseOf(PersonId.of(pair[0])).orElseThrow().value() == pair[1]
                            && simulation.spouseOf(PersonId.of(pair[1])).orElseThrow().value() == pair[0]) {
                        linked++;
                    }
                }                // The real batched commit, on an identical fixture: the same k links, staged inside
                // the domain operation rather than by the harness.
                IdentityScaleFixture.Lists batchedLists = IdentityScaleFixture.detailed(size, 0L);
                IdentityScaleFixture.World batchedWorld = IdentityScaleFixture.world(batchedLists);
                List<long[]> batchedChosen = unpairedPairs(batchedWorld, pairs);
                WorldSimulation batchedSimulation =
                        new WorldSimulation(contextFor(batchedWorld), List.of());
                List<Persons.PairFormation> requests = new ArrayList<>(pairs);
                for (long[] pair : batchedChosen) {
                    requests.add(new Persons.PairFormation(PersonId.of(pair[0]), PersonId.of(pair[1])));
                }

                long batchAllocationBefore = allocatedBytes();
                long batchStart = System.nanoTime();
                List<Persons.PairOutcome> batchOutcomes =
                        batchedSimulation.establishSpousesBatch(requests);
                long batchNanos = System.nanoTime() - batchStart;
                long batchAllocated = allocatedBytes() - batchAllocationBefore;
                long batchLinks = 0L;
                for (Persons.PairOutcome outcome : batchOutcomes) {
                    if (outcome.committed()) {
                        batchLinks++;
                    }
                }

                System.out.printf(Locale.ROOT,
                        "%10d %6d %14.3f %12.2f %11sM %12.2f %10.3f %10s %11sM %10s%n", size, pairs,
                        elapsed / 1e6 / pairs, elapsed / 1e9, mebibytes(allocated), batchNanos / 1e6,
                        batchNanos / 1e6 / pairs,
                        String.format(Locale.ROOT, "%.0fx", (double) elapsed / batchNanos),
                        mebibytes(batchAllocated), linked + "/" + pairs + " " + batchLinks);
                if (linked != pairs || batchLinks != pairs) {
                    throw new AssertionError("only " + linked + " of " + pairs + " pairs answer on both"
                            + " endpoints and " + batchLinks + " committed in the batch, so the two"
                            + " columns are not comparable");
                }
                if (pairs >= 10 && batchAllocated >= allocated) {
                    throw new AssertionError("the batched commit allocated " + mebibytes(batchAllocated)
                            + " MiB against " + mebibytes(allocated) + " MiB for the same " + pairs
                            + " pairs one at a time, which is the structural claim this harness exists"
                            + " to keep true: k pairs must not cost k whole-world rebuilds");
                }
            }
        }
        System.out.printf(Locale.ROOT,
                "%nThe batch column is the production commit, and the assertion behind it is allocation"
                        + " rather than time: for ten pairs or more it must allocate strictly less than the"
                        + " one-at-a-time column for the same window, which is the clock-independent form of"
                        + " \"k pairs cost one rebuild, not k\". At k = 1 the two are the same code and the"
                        + " difference is noise, which is recorded rather than optimised away: one canonical"
                        + " implementation is worth more than a fast path that could disagree with it.%n%n");
    }

    /**
     * What one annual pairing window would cost at the target scale, before any policy exists.
     *
     * <p><b>Hypothetical, and labelled as such.</b> B1.3 has not chosen a rate or a cadence, so no
     * real window size is known; what this measures is the commit's own envelope — how the cost of one
     * window grows with the number of pairs in it, so that the rule's author knows what a rate costs
     * rather than discovering it. The one-at-a-time column is deliberately not run here: a thousand
     * pairs that way is minutes, which is the whole reason the batch exists.
     */
    @Test
    void theAnnualPairingWindowEnvelopeAtTargetScale() {
        System.out.printf(Locale.ROOT,
                "%n=== B1.2: one window's batch commit at 800,000 living people, by window size ===%n"
                        + "one fixture per row, built outside the timed region and given a fresh set of"
                        + " unpaired people, so every row is a real commit on a real world. The marginal"
                        + " column is this row's cost minus the one-pair row's, divided by the extra pairs,"
                        + " which is what a larger window actually adds.%n%n");
        System.out.printf(Locale.ROOT, "%10s %10s %12s %14s %16s %12s%n", "identities", "pairs",
                "batch ms", "allocated", "marginal ms/pair", "committed");

        int size = 1_000_000;
        double onePair = 0.0;
        for (int pairs : new int[] {1, 10, 100, 1_000, 10_000}) {
            IdentityScaleFixture.Lists lists = IdentityScaleFixture.detailed(size, 0L);
            IdentityScaleFixture.World world = IdentityScaleFixture.world(lists);
            List<long[]> chosen = unpairedPairs(world, pairs);
            WorldSimulation simulation = new WorldSimulation(contextFor(world), List.of());
            List<Persons.PairFormation> requests = new ArrayList<>(pairs);
            for (long[] pair : chosen) {
                requests.add(new Persons.PairFormation(PersonId.of(pair[0]), PersonId.of(pair[1])));
            }

            long before = allocatedBytes();
            long start = System.nanoTime();
            List<Persons.PairOutcome> outcomes = simulation.establishSpousesBatch(requests);
            long nanos = System.nanoTime() - start;
            long allocated = allocatedBytes() - before;
            long committed = outcomes.stream().filter(Persons.PairOutcome::committed).count();
            if (committed != pairs) {
                throw new AssertionError("only " + committed + " of " + pairs + " committed at the"
                        + " target scale, so the envelope is not a clean series");
            }
            if (pairs == 1) {
                onePair = nanos / 1e6;
            }
            System.out.printf(Locale.ROOT, "%10d %10d %12.2f %13sM %16s %12d%n", size, pairs,
                    nanos / 1e6, mebibytes(allocated),
                    pairs == 1 ? "the baseline"
                            : String.format(Locale.ROOT, "%.4f", (nanos / 1e6 - onePair) / (pairs - 1.0)),
                    committed);
        }
        System.out.printf(Locale.ROOT,
                "%nThe rebuild is the whole world and it is paid once per window whatever the window"
                        + " holds, so ten thousand pairs add a few tens of milliseconds and about five"
                        + " mebibytes to it: the marginal cost of another pair is a staged list entry,"
                        + " not another world. That is the envelope B1.3 may plan a rate inside. Two"
                        + " things about the columns are stated rather than smoothed: the marginal is"
                        + " negative at the small end because the rebuild's own run-to-run variance is"
                        + " larger than the staging it is measuring, and the allocation column is the"
                        + " structural evidence while the timings are not.%n%n");
    }

    @Test
    void candidateDiscoveryIsOnePassOverTheLiving() {
        System.out.printf(Locale.ROOT,
                "%n=== B1.1: the pairing candidate pass at three scales ===%n"
                        + "one scan of every identity, grouped by settlement in creation order, then one"
                        + " forward pass per settlement holding each person once. The naive column is the"
                        + " number of pairs an exhaustive world-wide rule would have to consider, which"
                        + " this harness computes and does not enumerate.%n%n");
        System.out.printf(Locale.ROOT, "%10s %12s %10s %10s %12s %12s %12s %12s %14s%n", "identities",
                "living", "pools", "max pool", "mean pool", "candidates", "scan ms", "pass ms",
                "naive pairs");

        for (int size : SIZES) {
            // The demographic mixture, not the plain one: the plain fixture records no biological
            // classification at all, so a rule that reads biology finds nothing in it. That is the
            // harness bug this repository has now hit three times, and the assertion below is what
            // catches it rather than a prose note.
            IdentityScaleFixture.Lists lists = IdentityScaleFixture.demographic(size, BOUNDARY_TICK);
            IdentityScaleFixture.World world = IdentityScaleFixture.world(lists);
            long boundary = BOUNDARY_TICK;

            long allocatedBefore = allocatedBytes();
            long scanStart = System.nanoTime();
            Map<SettlementId, List<Person>> bySettlement = PairingSubsystem.livingBySettlement(world.persons());
            long scanNanos = System.nanoTime() - scanStart;
            long allocatedByScan = allocatedBytes() - allocatedBefore;

            long living = 0L;
            long largestPool = 0L;
            for (List<Person> pool : bySettlement.values()) {
                living += pool.size();
                largestPool = Math.max(largestPool, pool.size());
            }

            long passStart = System.nanoTime();
            long candidates = 0L;
            for (List<Person> pool : bySettlement.values()) {
                candidates += candidatesIn(pool, world.persons(), boundary);
            }
            long passNanos = System.nanoTime() - passStart;
            long allocatedByPass = allocatedBytes() - allocatedBefore - allocatedByScan;

            System.out.printf(Locale.ROOT,
                    "%10d %12d %10d %10d %12.1f %12d %12.2f %12.2f %14d%n", size, living,
                    bySettlement.size(), largestPool, (double) living / bySettlement.size(), candidates,
                    scanNanos / 1e6, passNanos / 1e6, living * (living - 1L) / 2L);

            if (candidates == 0L) {
                throw new AssertionError("the pass found no candidate pair at " + size + " identities,"
                        + " so this harness has measured a world with nobody the rule could pair");
            }
            if (allocatedByPass < 0L) {
                throw new AssertionError("the allocation counters disagree, so the two columns are not"
                        + " measuring what they claim");
            }
        }
        System.out.printf(Locale.ROOT,
                "%nThe pool is the settlement, and the two columns that matter are the last two: the"
                        + " candidates a rule would actually consider, and the pairs a world-wide"
                        + " exhaustive rule would have to walk. They are separated by five orders of"
                        + " magnitude at the target scale.%n%n");
    }

    /**
     * The kinship characterization: what the exclusion rule can see, and what it plainly cannot.
     *
     * <p>Built by hand, one family at a time, because "close kin are excluded" is a claim about
     * relationships and the only honest way to check it is to construct each one. Two rows were wrong
     * when this test was first written and the re-run corrected the prose rather than the expectation:
     * <b>first cousins are excluded</b>, reached as a relative of the shared grandparent's children, and
     * <b>a person and themselves are excluded</b> before anything else is asked. The row that is a real
     * limitation is the founder one — people with no recorded parents are indistinguishable from
     * strangers, because there is no ancestry to read. That is asserted too, so a later slice that gives
     * the model the means to know more has to change an assertion rather than a comment.
     *
     * <p>The predicate it asks is {@link PairingV1Policy#knownKin}, which is the same one the shipped
     * rule uses: there is one answer to "can the model show a family relationship between these two",
     * and a harness may not keep a second.
     */
    @Test
    void knownKinExcludesWhatItCanSeeAndNoMore() {
        SettlementId settlement = SettlementId.of(1L);
        long boundary = 700_000_000L;
        long forty = boundary - 40L * HumanTime.TICKS_PER_YEAR;

        // ids are assigned by hand so the family shape is readable in the assertions below.
        List<Person> people = new ArrayList<>();
        people.add(person(1L, settlement, Optional.empty(), forty));                 // grandparent
        people.add(person(2L, settlement, Optional.of(List.of(PersonId.of(1L))), forty)); // their child
        people.add(person(3L, settlement, Optional.of(List.of(PersonId.of(1L))), forty)); // their other child
        people.add(person(4L, settlement, Optional.of(List.of(PersonId.of(2L))), forty)); // grandchild
        people.add(person(5L, settlement, Optional.of(List.of(PersonId.of(2L))), forty)); // sibling of 4
        people.add(person(6L, settlement, Optional.of(List.of(PersonId.of(2L))), forty)); // sibling by one parent
        people.add(person(7L, settlement, Optional.empty(), forty));                 // a stranger
        people.add(person(8L, settlement, Optional.empty(), forty));                 // another stranger

        // a first-cousin pair: 9 and 10 are the children of 3 and of 2, whose shared parent is 1.
        people.add(person(9L, settlement, Optional.of(List.of(PersonId.of(3L))), forty));
        people.add(person(10L, settlement, Optional.of(List.of(PersonId.of(2L))), forty));

        Persons persons = Persons.restore(List.copyOf(people));

        System.out.printf(Locale.ROOT,
                "%n=== B1.1: what the kinship predicate excludes, relationship by relationship ===%n"
                        + "Asked of the kinship predicate itself, so that a biology or age refusal cannot"
                        + " hide the answer: the composite rule applies both, and a pair of people the model"
                        + " cannot describe biologically is refused before kinship is consulted.%n%n");
        System.out.printf(Locale.ROOT, "%-36s %-10s %s%n", "relationship", "known kin", "answer");

        assertKin("parent and child", persons, 2L, 4L, true);
        assertKin("grandparent and grandchild", persons, 1L, 4L, true);
        assertKin("siblings sharing a parent", persons, 4L, 5L, true);
        assertKin("siblings sharing one recorded parent", persons, 4L, 6L, true);
        assertKin("aunt or uncle and niece or nephew", persons, 3L, 4L, true);
        assertKin("first cousins, children of two siblings", persons, 9L, 10L, true);
        assertKin("strangers with no recorded parents", persons, 7L, 8L, false);
        assertKin("a person and themselves", persons, 7L, 7L, true);

        System.out.printf(Locale.ROOT,
                "%nWhat it can show, it excludes: a direct line, any shared parent, an aunt or uncle, and"
                        + " -- through the grandparent relation -- first cousins. What it cannot show it does"
                        + " not exclude, and the honest examples are people whose relationship runs through"
                        + " somebody the model never recorded: every founder, who has no parents at all, and"
                        + " any two people whose shared ancestor predates the record. The model does not know"
                        + " they are related; this rule does not invent the knowledge, and it does not read"
                        + " unknown ancestry as unrelated either -- it has nothing to read.%n%n");
    }

    // --- fixtures ------------------------------------------------------------------------------------

    /**
     * The candidates one settlement's pool contains, by the production rule's own two predicates.
     *
     * <p>A traversal shape rather than a rule: this is the forward pass of
     * {@link PairingSubsystem} written out here so the harness can price the <i>shape</i> without
     * committing a window, and it asks {@link PairingV1Policy#available} and
     * {@link PairingV1Policy#whyNotEligible} for every judgement it makes. The two cannot disagree with
     * the shipped rule, because there is only one of each.
     */
    private static long candidatesIn(List<Person> pool, Persons persons, long boundary) {
        long candidates = 0L;
        Person pending = null;
        for (Person person : pool) {
            if (!PairingV1Policy.available(person, persons, boundary)) {
                continue;
            }
            if (pending == null) {
                pending = person;
                continue;
            }
            if (PairingV1Policy.whyNotEligible(pending, person, persons, boundary).isEmpty()) {
                candidates++;
                pending = null;
            } else {
                pending = person;
            }
        }
        return candidates;
    }

    /** One person record, with parents when the family shape needs them and a recorded biology. */
    private static Person person(long id, SettlementId settlement, Optional<List<PersonId>> parents,
            long birthTick) {
        return new Person(PersonId.of(id), Optional.empty(), settlement, true, 0L, false,
                parents.orElse(List.of()), Optional.empty(), Optional.of(SimulationTime.of(birthTick)),
                PersonLocation.atSettlement(), Occupation.UNASSIGNED,
                Optional.of(id % 2L == 0L ? BiologicalSex.FEMALE : BiologicalSex.MALE));
    }

    private static void assertKin(String relationship, Persons persons, long first, long second,
            boolean expected) {
        Person one = persons.find(PersonId.of(first)).orElseThrow();
        Person other = persons.find(PersonId.of(second)).orElseThrow();
        boolean related = PairingV1Policy.knownKin(one, other, persons);
        System.out.printf(Locale.ROOT, "%-36s %-10s %s%n", relationship, related ? "yes" : "no",
                related ? "refused as KNOWN_KIN" : "permitted as far as kinship can tell");
        if (related != expected) {
            throw new AssertionError(relationship + ": expected knownKin=" + expected + " but the"
                    + " predicate answered " + related);
        }
    }

    /** The first {@code pairs} disjoint pairs of living people with no recorded pair. */
    private static List<long[]> unpairedPairs(IdentityScaleFixture.World world, int pairs) {
        List<long[]> chosen = new ArrayList<>(pairs);
        List<Long> free = new ArrayList<>(pairs * 2);
        for (Person person : world.persons().all()) {
            if (person.alive() && world.persons().spouseOf(person.id()).isEmpty()) {
                free.add(person.id().value());
                if (free.size() == pairs * 2L) {
                    break;
                }
            }
        }
        if (free.size() < pairs * 2) {
            throw new AssertionError("the fixture holds fewer than " + pairs * 2 + " unpaired living people");
        }
        for (int index = 0; index < pairs; index++) {
            long first = free.get(index * 2);
            long second = free.get(index * 2 + 1);
            chosen.add(first < second ? new long[] {first, second} : new long[] {second, first});
        }
        return chosen;
    }

    private static SimulationContext contextFor(IdentityScaleFixture.World world) {
        return new SimulationContext(SimulationTime.of(IdentityScaleFixture.DOCUMENT_TICK),
                IdentityScaleFixture.NO_WORLD, world.settlements(), world.history(),
                new SimulationRandom(IdentityScaleFixture.SEED), world.persons(), world.buildings(),
                world.households());
    }

    private static int[] pairCounts(int size) {
        if (size == 1_000_000) {
            return PAIRS_AT_1M;
        }
        return size == 100_000 ? PAIRS_AT_100K : PAIRS_AT_10K;
    }

    private static String mebibytes(long bytes) {
        return String.format(Locale.ROOT, "%.1f", bytes / (1024.0 * 1024.0));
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

    private static long allocatedBytes() {
        return ALLOCATION_BEAN == null
                ? -1L
                : ALLOCATION_BEAN.getThreadAllocatedBytes(Thread.currentThread().threadId());
    }
}
