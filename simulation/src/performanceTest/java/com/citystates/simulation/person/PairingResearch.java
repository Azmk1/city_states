package com.citystates.simulation.person;

import com.citystates.simulation.SimulationRandom;
import com.citystates.simulation.household.Household;
import com.citystates.simulation.settlement.SettlementId;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * The candidate pair-formation rule of Roadmap II / Campaign B / B1.1, as research and nothing else.
 *
 * <p><b>No production code calls this, and no production type mentions it.</b> It lives in the
 * performance source set beside the harnesses that measure it, the same way A6.1's founding
 * characterization lived beside the measurements that decided the founding policy: a rule that has not
 * been authorized is a hypothesis, and a hypothesis that is compiled into the model is a decision
 * nobody made. B1.1's outcome is a research record ([ADR-0051](../../../../../../../../docs/adr/0051-pairing-from-a-cause-research.md));
 * what a later slice implements, it implements deliberately.
 *
 * <h2>What the rule claims, in one sentence</h2>
 *
 * <p>Two living adults who share a settlement, are not known kin, are not already paired, and whose
 * recorded biology is one {@link BiologicalSex#MALE} and one {@link BiologicalSex#FEMALE}, may form the
 * one canonical pair the model can hold — and whether they do is a draw addressed by the window, the
 * pair's own identity and a stream this rule alone uses.
 *
 * <p><b>It claims no interpersonal process.</b> There is no attraction, preference, courtship,
 * ceremony, negotiation, consent exchange, status, wealth, beauty or personality in the model, so none
 * is claimed here: the rule states that a pair *formed* under compatible conditions, which is the
 * coarsest possible statement of a social outcome and the only one the world's facts support. It is
 * neither "arranged" nor "chosen" in the model's vocabulary, because neither is represented.
 *
 * <h2>Why the settlement is the pool, and the household is not</h2>
 *
 * <p>A settlement is the whole of a person's represented social environment; a household is
 * co-residence, which the model says in as many words is neither required for nor implied by a pair
 * ([ADR-0015](../../../../../../../../docs/adr/0015-kinship.md)). Co-residence also cannot carry a
 * second generation: a newborn joins its parents' household, so a household of descendants is a
 * household of siblings, and sibling exclusion would leave a household-local rule with no candidate at
 * all. The harness measures both pools rather than asserting this, and the numbers are what settle it.
 *
 * <h2>What it deliberately does not do</h2>
 *
 * <p>No second pair for anyone: a person whose only recorded pair has ended is not a candidate, because
 * the model cannot represent "was paired, is not now" and this rule refuses to guess. No household
 * move, no household creation, no co-residence requirement. No history fact. No maximum age, because
 * pairing is not reproduction and an elder is as entitled to a pair as an adult is. No inverse
 * relationship, no divorce, no widowhood, no inheritance and no cultural rule of any kind.
 */
final class PairingResearch {

    /**
     * The stream a pairing draw is addressed by, in the shape {@link SimulationRandom} already uses.
     *
     * <p>A new stream rather than an existing one is the point: a pairing draw must not be a function of
     * the mortality or fertility streams' state or of anything they change, so the three rules cannot
     * perturb each other's outcomes by existing in the same world.
     */
    static final long PAIRING_STREAM = 0x70616972_696e67L;

    /** The denominator the candidate hazards are expressed in, as every other addressed draw is. */
    static final long PAIRING_DENOMINATOR = 1_000L;

    /**
     * The youngest a person may be to form a pair: the model's own adulthood threshold, and no more.
     *
     * <p><b>This is not Fertility V1's window.</b> That rule is about a pair conceiving, which is a
     * biological claim with a lower and an upper bound; this is about a person being an adult, which is
     * one threshold and no ceiling. An elder is eligible here and never eligible there, and the two
     * constants are equal at the lower end by the model's design rather than by reuse: the founding
     * research already recorded that adulthood and the fertility window coincide at sixteen and differ
     * everywhere else.
     */
    static final long MINIMUM_PAIRING_AGE_YEARS = LifeStage.ADULTHOOD_YEARS;

    /** Why two people may not form a pair. The first reason found is the one reported. */
    enum NotEligible {
        THE_SAME_PERSON,
        NOT_LIVING,
        AGE_UNKNOWN,
        NOT_AN_ADULT,
        ALREADY_PAIRED,
        DIFFERENT_SETTLEMENT,
        BIOLOGY_INSUFFICIENT,
        KNOWN_KIN
    }

    /** A pair the rule would consider, canonically ordered: {@code first} always has the lower id. */
    record Candidate(PersonId first, PersonId second) {

        Candidate {
            if (first.value() >= second.value()) {
                throw new IllegalArgumentException("a candidate pair is stated with the lower id first");
            }
        }

        /** The pair's own address, which the model's own storage makes one number. */
        long address() {
            return first.value();
        }
    }

    private PairingResearch() {
    }

    /**
     * Whether these two may form a pair, or the first reason they may not.
     *
     * @param boundaryTick the window boundary the ages are measured against
     */
    static Optional<NotEligible> whyNotEligible(Person first, Person second, Persons persons,
            long boundaryTick) {
        if (first.id().equals(second.id())) {
            return Optional.of(NotEligible.THE_SAME_PERSON);
        }
        if (!first.alive() || !second.alive()) {
            return Optional.of(NotEligible.NOT_LIVING);
        }
        if (!first.settlementId().equals(second.settlementId())) {
            return Optional.of(NotEligible.DIFFERENT_SETTLEMENT);
        }
        if (spouseOf(persons, first.id()).isPresent() || spouseOf(persons, second.id()).isPresent()) {
            return Optional.of(NotEligible.ALREADY_PAIRED);
        }
        Optional<Long> firstAge = completedYearsAt(first, boundaryTick);
        Optional<Long> secondAge = completedYearsAt(second, boundaryTick);
        if (firstAge.isEmpty() || secondAge.isEmpty()) {
            return Optional.of(NotEligible.AGE_UNKNOWN);
        }
        if (firstAge.get() < MINIMUM_PAIRING_AGE_YEARS || secondAge.get() < MINIMUM_PAIRING_AGE_YEARS) {
            return Optional.of(NotEligible.NOT_AN_ADULT);
        }
        if (!reproductivelyReadable(first, second)) {
            return Optional.of(NotEligible.BIOLOGY_INSUFFICIENT);
        }
        if (knownKin(first, second, persons)) {
            return Optional.of(NotEligible.KNOWN_KIN);
        }
        return Optional.empty();
        // The order matters to the answer, not only to the cost: a pair the model cannot describe
        // biologically is refused before kinship is consulted, so BIOLOGY_INSUFFICIENT can mask a
        // kinship refusal. The characterization asks the kinship predicate directly for that reason.
    }

    /**
     * Whether the model holds one male and one female between these two.
     *
     * <p>The same condition Fertility V1 applies, restated here because this rule must not acquire that
     * rule's other conditions — an age ceiling, a shared household, a spacing interval — by borrowing
     * its predicate. {@code INTERSEX} and unknown are both refusals, and the refusal is about what the
     * model can read rather than about what a person is
     * ([ADR-0043](../../../../../../../../docs/adr/0043-fertility-v1-policy.md)).
     */
    static boolean reproductivelyReadable(Person first, Person second) {
        Optional<BiologicalSex> one = first.biologicalSex();
        Optional<BiologicalSex> other = second.biologicalSex();
        return one.isPresent() && other.isPresent()
                && one.get() != other.get()
                && one.get() != BiologicalSex.INTERSEX
                && other.get() != BiologicalSex.INTERSEX;
    }

    /**
     * How many upward hops the kinship check will take before it gives up on a relationship.
     *
     * <p>A bound rather than a target: the check only ever walks a chain the model recorded, and four
     * generations of recorded parents is already more than any world has yet produced. It exists because
     * an unbounded walk over a persisted graph is an unbounded read on a simulation thread, and saying
     * the number out loud is cheaper than discovering it in a profile.
     */
    static final int KINSHIP_GENERATIONS = 4;

    /**
     * Whether the model can show a family relationship between these two.
     *
     * <p><b>Two ancestor lists and one intersection.</b> Each person contributes themselves and everyone
     * the model can walk up to within {@link #KINSHIP_GENERATIONS} hops; if the two lists share a single
     * id, the model can show a family relationship and the pair is refused. Everything it can see falls
     * out of that one test: a parent (in the child's list), a child (the reverse), a sibling or
     * half-sibling (the shared parent), a grandparent, a great-grandparent, an aunt or uncle (the shared
     * grandparent), and a first cousin (the shared grandparent one generation further out).
     *
     * <p><b>No index, no lineage cache, no graph, no child lists</b> — the model persists none of them,
     * and every step is one {@code parents()} access on a list that holds at most two ids. The lists are
     * bounded by the hop budget rather than by the population, and they are lists rather than sets for the
     * reason the whole project keeps them that way: nothing here may depend on hash order.
     *
     * <p><b>It is symmetric, and that took two attempts.</b> The first formulation walked only the second
     * person's parents, so the answer depended on which way round the rule asked; the second asked both
     * ways but still climbed only the other side's ancestry, so first cousins were still permitted one way
     * round and refused the other. The harness's cousin row caught both, and the formulation that survived
     * is symmetric by construction rather than by being called twice. A kinship rule whose answer depends
     * on argument order would make a pair's eligibility an artefact of pool order.
     *
     * <p><b>What it cannot answer, it does not pretend to.</b> A relationship that runs through somebody
     * the model never recorded is invisible: every founder has no parents at all, and any two people whose
     * shared ancestor predates the record are indistinguishable from strangers. The model does not know
     * they are related, and this rule neither invents the knowledge nor reads its absence as permission —
     * it has nothing to read, and says so. Founders therefore stay inside the founding policy's own
     * initial pairs, which nothing here revisits.
     */
    static boolean knownKin(Person first, Person second, Persons persons) {
        if (first.id().equals(second.id())) {
            return true;
        }
        List<PersonId> firstAncestry = ancestryOf(first, persons);
        List<PersonId> secondAncestry = ancestryOf(second, persons);
        for (PersonId ancestor : firstAncestry) {
            if (secondAncestry.contains(ancestor)) {
                return true;
            }
        }
        return false;
    }

    /** A person, then the parents of a person, and so on up, within the hop budget. */
    private static List<PersonId> ancestryOf(Person person, Persons persons) {
        List<PersonId> ancestry = new ArrayList<>();
        ancestry.add(person.id());
        collectAncestors(person, persons, KINSHIP_GENERATIONS, ancestry);
        return ancestry;
    }

    private static void collectAncestors(Person person, Persons persons, int remainingHops,
            List<PersonId> ancestry) {
        if (remainingHops <= 0) {
            return;
        }
        for (PersonId parentId : person.parents()) {
            if (ancestry.contains(parentId)) {
                continue;
            }
            ancestry.add(parentId);
            persons.find(parentId)
                    .ifPresent(parent -> collectAncestors(parent, persons, remainingHops - 1, ancestry));
        }
    }

    /**
     * Every living person grouped by settlement, in creation order within each settlement.
     *
     * <p>One pass over the people and one insertion-ordered map, and it is deliberately the whole of the
     * discovery mechanism: no per-settlement index, no living set, no spatial structure. Whether that is
     * enough is a measurement rather than a preference, and the harness takes it at 10,000, 100,000 and
     * 1,000,000 identities.
     */
    static Map<SettlementId, List<Person>> livingBySettlement(Persons persons) {
        Map<SettlementId, List<Person>> bySettlement = new LinkedHashMap<>();
        for (Person person : persons.all()) {
            if (person.alive()) {
                bySettlement.computeIfAbsent(person.settlementId(), id -> new ArrayList<>()).add(person);
            }
        }
        return bySettlement;
    }

    /**
     * The candidate pairs one settlement's population contains, in a canonical order.
     *
     * <p><b>One forward pass, each person considered once.</b> A person is held pending; the next
     * eligible person is either compatible with them, in which case the two form one candidate and both
     * stop being available, or not, in which case the pending candidate becomes the newer person and the
     * pass continues. That is O(pool) with constant work per step, and it is the shape that keeps a
     * whole world's discovery linear in its people: the exhaustive alternative is every pair in the
     * pool, which at a real settlement's size is the quadratic work this campaign must not build.
     *
     * <p><b>The order is machine order, not a social claim.</b> Creation order is the model's canonical
     * ordering for exactly this reason — it is stable, persisted, and cannot be rebuilt from a hash map
     * — and using it here means the rule's output is a deterministic subset of a settlement's compatible
     * strangers rather than a claim that people pair with whoever was born nearest them. The cost of
     * that choice is stated rather than hidden: a person whose immediate neighbour in creation order is
     * incompatible is passed over even when a later person would have been compatible.
     */
    static List<Candidate> candidates(List<Person> settlementPopulation, Persons persons,
            long boundaryTick) {
        List<Candidate> candidates = new ArrayList<>();
        Person pending = null;
        for (Person person : settlementPopulation) {
            if (!available(person, persons, boundaryTick)) {
                continue;
            }
            if (pending == null) {
                pending = person;
                continue;
            }
            if (whyNotEligible(pending, person, persons, boundaryTick).isEmpty()) {
                PersonId first = pending.id().value() < person.id().value() ? pending.id() : person.id();
                PersonId second = pending.id().value() < person.id().value() ? person.id() : pending.id();
                candidates.add(new Candidate(first, second));
                pending = null;
            } else {
                pending = person;
            }
        }
        return candidates;
    }

    /**
     * Whether one person could be half of a pair at all, before any partner is considered.
     *
     * <p>Living, no recorded pair, a birth time the model has, and not a child. The pairwise judgement
     * repeats the universal conditions and owns the rest; this exists so the forward pass holds only
     * people who could be pending, which is what keeps a pool with children in it from spending the
     * pass on candidates that cannot be half of anything.
     */
    static boolean available(Person person, Persons persons, long boundaryTick) {
        if (!person.alive() || spouseOf(persons, person.id()).isPresent()) {
            return false;
        }
        return completedYearsAt(person, boundaryTick)
                .filter(age -> age >= MINIMUM_PAIRING_AGE_YEARS)
                .isPresent();
    }

    /**
     * Whether one candidate pair forms in this window, addressed by the window and the pair's identity.
     *
     * <p><b>The pair's identity is one number because of how the model stores a pair.</b> A canonical
     * link lives on the lower-id endpoint, so under this rule — which never gives anybody a second pair
     * — the lower endpoint's id identifies the pair exactly. That is a consequence of the rule rather
     * than a coincidence, and it is recorded as one: a later slice that allows a second pair in a life
     * cannot address a draw this way, and will have to say what a pair is instead of borrowing it.
     *
     * <p>The window is part of the address, so the same pair is judged afresh at every boundary and the
     * same world reaches the same decision after a restart.
     */
    static boolean forms(SimulationRandom random, Candidate candidate, long boundaryTick, long hazard) {
        return random.nextLong(PAIRING_DENOMINATOR, PAIRING_STREAM, boundaryTick, candidate.address())
                < hazard;
    }

    /** Completed years at a boundary, or empty when the model has no birth time for the person. */
    static Optional<Long> completedYearsAt(Person person, long boundaryTick) {
        return person.birthAt().map(birth -> (boundaryTick - birth.tick()) / HumanTime.TICKS_PER_YEAR);
    }

    /** The spouse the model holds for a person, from the canonical link or its reverse index. */
    static Optional<PersonId> spouseOf(Persons persons, PersonId id) {
        return persons.spouseOf(id);
    }

    /** The household a person lives in, for the pools the harness compares. */
    static Optional<Household> householdOf(com.citystates.simulation.household.Households households,
            PersonId id) {
        return households.householdOf(id);
    }
}
