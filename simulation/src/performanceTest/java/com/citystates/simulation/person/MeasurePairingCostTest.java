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
 * <p><b>This is the measurement that decides whether B1 needs a mechanism before it needs a policy.</b>
 * A pair is one canonical link on the lower-id endpoint, so a pairing window proposes up to <i>k</i>
 * links; if each of them rewrites the people collection the way a single {@code establishSpouse} does,
 * then a window's cost is <i>k</i> × the size of the world and the campaign has to batch before it can
 * pair. The harness measures the existing operation at three scales and puts one-pass alternatives
 * beside it, so the decision is taken on numbers rather than on the shape of the current API.
 *
 * <p><b>Nothing here is a policy.</b> The rule is {@link PairingResearch}'s hypothesis and this file
 * registers no subsystem, mutates no world that outlives a measurement, and writes no production
 * counter. Two of its three tests are cost measurements; the third is the kinship characterization,
 * which exists because "the rule excludes close kin" is a claim that has to be shown family by family
 * rather than asserted in prose.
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
    void onePairAtATimeCostsTheWorldOncePerPair() {
        System.out.printf(Locale.ROOT,
                "%n=== B1.1: forming k pairs one at a time, against one whole-collection rebuild ===%n"
                        + "establishSpouse writes one canonical link on the lower id and replaces the people"
                        + " collection, its lookup and its spouse index; the alternative column stages the"
                        + " same k links into one list and restores it once.%n%n");
        System.out.printf(Locale.ROOT, "%10s %6s %14s %12s %12s %12s %10s %14s %10s%n", "identities",
                "pairs", "per-pair ms", "total s", "allocated", "one-pass ms", "per pair", "speedup",
                "links ok");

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
                }

                long stagedStart = System.nanoTime();
                Persons staged = stageOneRebuild(world, chosen);
                long stagedNanos = System.nanoTime() - stagedStart;
                long stagedLinks = 0L;
                for (long[] pair : chosen) {
                    if (staged.spouseOf(PersonId.of(pair[0])).orElseThrow().value() == pair[1]) {
                        stagedLinks++;
                    }
                }

                System.out.printf(Locale.ROOT,
                        "%10d %6d %14.3f %12.2f %11sM %12.2f %10.3f %14s %10s%n", size, pairs,
                        elapsed / 1e6 / pairs, elapsed / 1e9, mebibytes(allocated),
                        stagedNanos / 1e6, stagedNanos / 1e6 / pairs,
                        String.format(Locale.ROOT, "%.0fx", (double) elapsed / stagedNanos),
                        linked + "/" + pairs + " " + stagedLinks);
                if (linked != pairs || stagedLinks != pairs) {
                    throw new AssertionError("only " + linked + " of " + pairs + " pairs answer on both"
                            + " endpoints and " + stagedLinks + " after the one-pass rebuild, so the"
                            + " columns are not comparable");
                }
            }
        }
        System.out.printf(Locale.ROOT,
                "%nThe one-pass column is a harness-local stand-in for the batch B1.2 would build: it"
                        + " stages the same canonical links into one list and takes the real restore path"
                        + " once, which is a lower bound on such a commit rather than an implementation of"
                        + " one. What the comparison is for is the shape, not the constant.%n%n");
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
            Map<SettlementId, List<Person>> bySettlement = PairingResearch.livingBySettlement(world.persons());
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
                candidates += PairingResearch.candidates(pool, world.persons(), boundary).size();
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
        boolean related = PairingResearch.knownKin(one, other, persons);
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

    /** The same k links staged into one list and taken through the real restore path once. */
    private static Persons stageOneRebuild(IdentityScaleFixture.World world, List<long[]> pairs) {
        Map<Long, Long> partner = new LinkedHashMap<>();
        for (long[] pair : pairs) {
            partner.put(pair[0], pair[1]);
        }
        List<Person> staged = new ArrayList<>(world.persons().all().size());
        for (Person person : world.persons().all()) {
            Long spouse = partner.get(person.id().value());
            staged.add(spouse == null ? person : person.withCanonicalSpouse(PersonId.of(spouse)));
        }
        return Persons.restore(List.copyOf(staged));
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
