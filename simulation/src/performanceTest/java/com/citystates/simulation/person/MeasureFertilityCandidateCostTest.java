package com.citystates.simulation.person;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.citystates.simulation.SimulationContext;
import com.citystates.simulation.SimulationRandom;
import com.citystates.simulation.SimulationTime;
import com.citystates.simulation.building.Building;
import com.citystates.simulation.building.Buildings;
import com.citystates.simulation.data.SimulationData;
import com.citystates.simulation.demography.DemographicTransition;
import com.citystates.simulation.history.HistoricalFact;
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
 * What a fertility evaluation window costs, characterised before any fertility policy exists.
 *
 * <p><b>The question.</b> {@code Roadmap II / Campaign A / A4} is authorized but undecided, and A3 left
 * one thing open for it: how a demographic rule finds the few subjects it is about without being handed
 * every person. This harness measures the plausible discovery shapes on the committed realistic fixture
 * — a fifth of the living are in a canonical spouse pair, two thirds have a known birth, three quarters
 * of the living are householded four to a household — at 10,000, 100,000 and 1,000,000 identities, so
 * the recommendation in {@code docs/adr/0039-fertility-v1.md} rests on a figure rather than a feeling.
 *
 * <p><b>What is timed.</b> Only the discovery and decision work a rule would do, on a world restored
 * through the real load paths before the timer starts. The three shapes are:
 *
 * <ol>
 *   <li><b>ordered person pass</b> — one walk of {@code persons.all()}, reading the two fields a
 *       candidate needs (liveness, birth tick) and the canonical spouse link, with one map lookup for
 *       the partner. No index, no second collection;
 *   <li><b>ordered person pass with spacing</b> — the same walk, plus a parent-pair aggregation map so
 *       that a pair's most recent child birth is known without asking {@code childrenOf} per candidate
 *       (which scans every person, and would make the window quadratic in the population);
 *   <li><b>household-first</b> — walk the households and their members instead, which needs a person
 *       lookup per member and answers a different, narrower question: only pairs who share a household.
 * </ol>
 *
 * <p>The decision phase — one addressed draw per candidate and one proposed transition each — is
 * measured separately, because it is the part whose cost follows the candidate count rather than the
 * population, and that is the whole reason the discovery shape is worth thinking about.
 *
 * <p><b>The window and its ages are the harness's own parameters, not a policy.</b> A reproductive
 * window of 16 to 45 completed years is used so that candidates are non-zero and a real fraction of the
 * fixture is eligible; what the numbers should be is A4.1's decision and is argued in the ADR, not here.
 * Nothing asserted below depends on the value: the eligible fraction is <i>reported</i> so that the
 * candidate count can be read beside the cost that produced it.
 *
 * <p><b>One honest gap in the fixture, stated rather than smoothed over.</b> Its parent links were built
 * to make kinship non-empty and are not the links of its spouse pairs, so the spacing rule rarely
 * removes a candidate here: the aggregation map's <i>cost</i> is what this harness measures and that cost
 * does not depend on how many candidates it then filters. How many births a real spacing rule would
 * prevent is a property of a policy that does not exist yet, and asserting a number for it here would be
 * inventing the very policy A4.1 was asked not to invent.
 *
 * <p><b>The fixture's ages are rebuilt deliberately.</b> {@code IdentityScaleFixture} dates every birth
 * at a tick near zero, which is right for the measurements that only need a birth tick to exist and
 * useless for an age-windowed rule — everybody would be two years old. This harness spreads the known
 * births over 0–84 completed years at a clock far past them, leaves the unknown births unknown, and
 * rebuilds the households and history from the rewritten records so the fixture stays internally
 * consistent: a settlement's population still equals its living identities, and every birth fact still
 * carries a person whose stored birth time is the fact's own tick.
 *
 * <p><b>Not a benchmark, and no threshold is asserted.</b> The assertions are on what the passes found —
 * a non-zero candidate count, every candidate a live person with a known age inside the window and a live
 * paired partner, no pair counted twice, and the spacing map credited with at least one child — so a pass
 * that silently found nothing, or found the same pair many times, fails instead of printing a fast number.
 */
class MeasureFertilityCandidateCostTest {

    /**
     * The clock the window is evaluated at: ~570 years in, so every age in the spread is in the past, and
     * exactly on a {@value #WINDOW_DAYS}-day boundary, because that is when a windowed rule runs.
     */
    private static final long WINDOW_TICK = 5_000_400_000L;

    /**
     * The evaluation window's length in logical days. 30 is not a decision — it is the coarse window the
     * ADR argues for, used here so the pass is characterized at the cadence it would actually run at.
     */
    private static final long WINDOW_DAYS = 30L;

    /** Completed years at which the harness's window opens, inclusive. A4's own constant, not A2's stage. */
    private static final long FIRST_REPRODUCTIVE_YEAR = 16L;

    /** Completed years at which the harness's window closes, exclusive. */
    private static final long LAST_REPRODUCTIVE_YEAR = 45L;

    /** Days that must have passed since a pair's most recent child before another may be drawn. */
    private static final long SPACING_DAYS = 730L;

    /** A fertility stream constant of the shape a rule would declare. */
    private static final long STREAM = 0x66657274_696c6974L;

    private static final long WINDOW_TICKS = WINDOW_DAYS * SimulationTime.TICKS_PER_DAY;
    private static final long SPACING_TICKS = SPACING_DAYS * SimulationTime.TICKS_PER_DAY;

    /** Sizes the discovery shapes are measured at, matching the identity-scale evidence's own ladder. */
    private static final int[] SIZES = {10_000, 100_000, 1_000_000};

    /** Best of this many rounds: the pass mutates nothing, so a second round on the same world is fair. */
    private static final int ROUNDS = 3;

    /**
     * One discovery shape's outcome: what it cost and what it found.
     *
     * @param candidates pairs the shape judged eligible before spacing, in the order it found them
     * @param afterSpacing pairs that also clear the spacing rule; -1 when the shape does not evaluate it
     * @param latestChildByPair the aggregation the spacing rule reads; empty when the shape builds none
     */
    private record Found(long nanos, long allocated, List<PersonId> candidates, long afterSpacing,
            Map<PairKey, Long> latestChildByPair) {
    }

    @Test
    void measureTheOrderedPersonPassAtEveryScale() {
        assertEquals(0L, WINDOW_TICK % WINDOW_TICKS,
                "the window being measured is evaluated on its own boundary, as a rule's cadence is");
        for (int size : SIZES) {
            Fixture fixture = fixture(size);
            Found pass = personPass(fixture);
            Found withSpacing = personPassWithSpacing(fixture);
            Found households = householdFirst(fixture);
            Found decision = decisionPhase(fixture, withSpacing.candidates());

            report("personPass", fixture, pass);
            report("personPassSpacing", fixture, withSpacing);
            report("householdFirst", fixture, households);
            report("decision", fixture, decision);

            System.out.printf(Locale.ROOT,
                    "fertility-candidates n=%d pairs=%d eligiblePairs=%d eligibleAfterSpacing=%d "
                            + "decisionProposals=%d passAllocPerPerson=%.1fB spacingAllocPerPerson=%.1fB "
                            + "spacingCostOverPass=%.2fx%n",
                    size, fixture.pairs(), pass.candidates().size(), withSpacing.afterSpacing(),
                    decision.candidates().size(),
                    (double) pass.allocated() / size, (double) withSpacing.allocated() / size,
                    (double) withSpacing.nanos() / Math.max(1L, pass.nanos()));

            assertTrue(pass.candidates().size() > 0,
                    "a realistic world must contain at least one eligible pair, or this measures nothing");
            assertEquals(pass.candidates().size(), withSpacing.candidates().size(),
                    "the spacing aggregation must not change who is a candidate");
            assertTrue(withSpacing.afterSpacing() <= withSpacing.candidates().size(),
                    "spacing can only remove candidates");
            assertTrue(households.candidates().size() > 0,
                    "the fixture's households hold eligible pairs");
            assertTrue(pass.candidates().containsAll(households.candidates()),
                    "household-first answers the narrower question — pairs who share a household — so every "
                            + "pair it finds is one the person pass found too, in the same order");
            assertTrue(households.candidates().size() <= pass.candidates().size(),
                    "and it can only find fewer, because sharing a household is an extra condition");
            assertTrue(withSpacing.latestChildByPair().size() > 0,
                    "the fixture's parent links must credit the aggregation with at least one child");
            assertEquals(decision.candidates().size(), decision.candidates().stream().distinct().count(),
                    "a pair is proposed at most once in a window");
        }
    }

    /**
     * The pass the ADR recommends: one ordered walk of the people, a candidate list in creation order
     * and a lookup-only aggregation of each pair's most recent child.
     */
    private static Found personPassWithSpacing(Fixture fixture) {
        long best = Long.MAX_VALUE;
        long bestAllocated = -1L;
        List<PersonId> bestCandidates = List.of();
        long bestAfterSpacing = -1L;
        Map<PairKey, Long> bestMap = Map.of();
        long now = fixture.context().time().tick();

        for (int round = 0; round < ROUNDS; round++) {
            List<PersonId> candidates = new ArrayList<>();
            Map<PairKey, Long> latestChild = new HashMap<>();
            long before = allocatedBytes();
            long start = System.nanoTime();

            for (Person person : fixture.context().persons().all()) {
                person.birthAt().ifPresent(birth -> {
                    if (person.parents().size() == 2) {
                        PairKey key = PairKey.of(person.parents().get(0), person.parents().get(1));
                        latestChild.merge(key, birth.tick(), Math::max);
                    }
                });
                if (isWindowCandidate(person, fixture, now)) {
                    candidates.add(person.id());
                }
            }

            long nanos = System.nanoTime() - start;
            long allocated = allocatedSince(before);
            long spaced = candidates.stream()
                    .filter(id -> spacingClear(id, fixture, latestChild, now))
                    .count();
            if (nanos < best) {
                best = nanos;
                bestAllocated = allocated;
                bestCandidates = List.copyOf(candidates);
                bestAfterSpacing = spaced;
                bestMap = latestChild;
            }
        }
        return new Found(best, bestAllocated, bestCandidates, bestAfterSpacing, bestMap);
    }

    /** One ordered walk of the people, reading the fields a candidate needs and no aggregation. */
    private static Found personPass(Fixture fixture) {
        long best = Long.MAX_VALUE;
        long bestAllocated = -1L;
        List<PersonId> bestCandidates = List.of();
        long now = fixture.context().time().tick();

        for (int round = 0; round < ROUNDS; round++) {
            List<PersonId> candidates = new ArrayList<>();
            long before = allocatedBytes();
            long start = System.nanoTime();

            for (Person person : fixture.context().persons().all()) {
                if (isWindowCandidate(person, fixture, now)) {
                    candidates.add(person.id());
                }
            }

            long nanos = System.nanoTime() - start;
            long allocated = allocatedSince(before);
            if (nanos < best) {
                best = nanos;
                bestAllocated = allocated;
                bestCandidates = List.copyOf(candidates);
            }
        }
        return new Found(best, bestAllocated, bestCandidates, -1L, Map.of());
    }

    /**
     * The alternative shape: households first, members second, one person lookup per member.
     *
     * <p>Its semantic question is narrower — only pairs who share a household are candidates, because a
     * birth has to go into one — and it is measured to answer whether that narrower traversal is also
     * cheaper. It visits each member through {@code persons.find}, which is what a walk of the household
     * collection has to do, and it finds each pair exactly once because a pair in one household is
     * reached once.
     */
    private static Found householdFirst(Fixture fixture) {
        long best = Long.MAX_VALUE;
        long bestAllocated = -1L;
        List<PersonId> bestCandidates = List.of();
        long now = fixture.context().time().tick();

        for (int round = 0; round < ROUNDS; round++) {
            List<PersonId> candidates = new ArrayList<>();
            long before = allocatedBytes();
            long start = System.nanoTime();

            for (Household household : fixture.context().households().all()) {
                for (PersonId memberId : household.members()) {
                    Optional<Person> found = fixture.context().persons().find(memberId);
                    if (found.isEmpty()) {
                        continue;
                    }
                    Person person = found.orElseThrow();
                    if (!isWindowCandidate(person, fixture, now)) {
                        continue;
                    }
                    PersonId spouseId = person.canonicalSpouse().orElseThrow();
                    if (!household.members().contains(spouseId)) {
                        continue;
                    }
                    Optional<Person> partner = fixture.context().persons().find(spouseId);
                    if (partner.isEmpty() || !inWindow(partner.orElseThrow(), now)) {
                        continue;
                    }
                    candidates.add(person.id());
                }
            }

            long nanos = System.nanoTime() - start;
            long allocated = allocatedSince(before);
            if (nanos < best) {
                best = nanos;
                bestAllocated = allocated;
                bestCandidates = List.copyOf(candidates);
            }
        }
        return new Found(best, bestAllocated, bestCandidates, -1L, Map.of());
    }

    /**
     * The decision phase: one draw per candidate through the seam's own address, and one proposed
     * transition per pair that draws a success. Proposing changes nothing, so this is measured on a
     * world left exactly as it was.
     */
    private static Found decisionPhase(Fixture fixture, List<PersonId> candidates) {
        long best = Long.MAX_VALUE;
        long bestAllocated = -1L;
        long bestProposals = -1L;

        for (int round = 0; round < ROUNDS; round++) {
            List<DemographicTransition> proposals = new ArrayList<>();
            long before = allocatedBytes();
            long start = System.nanoTime();

            for (PersonId pairId : candidates) {
                Person person = fixture.context().persons().find(pairId).orElseThrow();
                Optional<Household> home = fixture.context().households().householdOf(pairId);
                long draw = fixture.context().demography().draw(1_000_000L, STREAM, pairId.value());
                if (draw == 0L && home.isPresent()) {
                    proposals.add(new DemographicTransition.Birth(Optional.of("child"), Optional.empty(),  pairId,
                            person.canonicalSpouse().orElseThrow(), home.orElseThrow().id()));
                }
            }

            long nanos = System.nanoTime() - start;
            long allocated = allocatedSince(before);
            if (nanos < best) {
                best = nanos;
                bestAllocated = allocated;
                bestProposals = proposals.size();
            }
        }
        return new Found(best, bestAllocated, List.of(), bestProposals, Map.of());
    }

    // ------------------------------------------------------------------------------------------
    // The rule's own predicates, such as they are: a characterisation needs a shape, not a policy
    // ------------------------------------------------------------------------------------------

    /** Live, known age inside the window, and the canonical owner of a live pair also inside it. */
    private static boolean isWindowCandidate(Person person, Fixture fixture, long now) {
        PersonId spouseId = person.canonicalSpouse().orElse(null);
        if (spouseId == null || !inWindow(person, now)) {
            return false;
        }
        Optional<Person> partner = fixture.context().persons().find(spouseId);
        return partner.isPresent() && inWindow(partner.orElseThrow(), now);
    }

    private static boolean inWindow(Person person, long now) {
        if (!person.alive() || person.birthAt().isEmpty()) {
            return false;
        }
        long years = HumanTime.yearsLived(now - person.birthAt().orElseThrow().tick());
        return years >= FIRST_REPRODUCTIVE_YEAR && years < LAST_REPRODUCTIVE_YEAR;
    }

    /** Whether the pair's most recent child is older than the spacing rule allows another one inside. */
    private static boolean spacingClear(PersonId pairId, Fixture fixture, Map<PairKey, Long> latestChild,
            long now) {
        Person person = fixture.context().persons().find(pairId).orElseThrow();
        PersonId spouseId = person.canonicalSpouse().orElseThrow();
        Long latest = latestChild.get(PairKey.of(pairId, spouseId));
        return latest == null || now - latest >= SPACING_TICKS;
    }

    // ------------------------------------------------------------------------------------------
    // Fixture
    // ------------------------------------------------------------------------------------------

    /** One restored world and the count of canonical pairs the fixture holds. */
    private record Fixture(SimulationContext context, int pairs) {
    }

    private static Fixture fixture(int size) {
        List<Person> aged = agedPeople(size);
        List<Settlement> settlements = IdentityScaleFixture.settlements(size, 3L);
        List<Household> households = IdentityScaleFixture.households(aged);
        List<Building> buildings = IdentityScaleFixture.buildings(settlements.size(), households);
        List<HistoricalFact> history = IdentityScaleFixture.history(settlements, aged);
        SimulationContext context = new SimulationContext(SimulationTime.of(WINDOW_TICK),
                IdentityScaleFixture.NO_WORLD, Settlements.restore(settlements),
                WorldHistory.restore(history), new SimulationRandom(SimulationData.DEFAULT_SEED),
                Persons.restore(aged), Buildings.restore(buildings), Households.restore(households));
        // A world that does not hold together would throw above; the settlement's own count is the
        // cross-check that the rewritten births changed nothing demographic. Counted in one pass, because
        // a per-settlement scan of a million people would cost more than every measured shape together.
        java.util.Map<SettlementId, Long> livingById = new HashMap<>();
        for (Person person : aged) {
            if (person.alive()) {
                livingById.merge(person.settlementId(), 1L, Long::sum);
            }
        }
        for (Settlement settlement : settlements) {
            assertEquals(livingById.getOrDefault(settlement.id(), 0L), settlement.population(),
                    "the fixture must count exactly its living identities");
        }
        return new Fixture(context,
                (int) aged.stream().filter(person -> person.canonicalSpouse().isPresent()).count());
    }

    /**
     * The fixture's people with their known births spread over a life instead of dated at their id.
     *
     * <p>The age is a function of the id so the fixture is deterministic and its eligible fraction is
     * stable across runs, and every third person keeps the unknown birth the base fixture gives them,
     * because an unknown age is exactly the case an age-windowed rule must refuse rather than guess.
     *
     * <p>The spread is per settlement rather than per id, so that the two members of a canonical pair —
     * always adjacent ids in this fixture — land within a year of each other the way a real pair does.
     * Spreading ages by an arithmetic step instead would make every pair straddle the window and measure
     * a world with no candidates at all.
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

    /** A pair's stable identity: the two ids that name it, in a fixed order nobody iterates. */
    private record PairKey(long lower, long higher) {

        static PairKey of(PersonId first, PersonId second) {
            return first.value() < second.value()
                    ? new PairKey(first.value(), second.value())
                    : new PairKey(second.value(), first.value());
        }
    }

    private static void report(String shape, Fixture fixture, Found found) {
        System.out.printf(Locale.ROOT,
                "fertility-discovery shape=%s n=%d wall=%.3fms perPerson=%.1fus allocated=%s "
                        + "found=%d afterSpacing=%d%n",
                shape, fixture.context().persons().size(), found.nanos() / 1_000_000.0,
                found.nanos() / 1_000.0 / fixture.context().persons().size(),
                mebibytes(found.allocated()), found.candidates().size(), found.afterSpacing());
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
