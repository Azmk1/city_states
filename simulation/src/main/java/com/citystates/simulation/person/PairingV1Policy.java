package com.citystates.simulation.person;

import com.citystates.simulation.SimulationTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalLong;

/**
 * Every number Pairing V1 is allowed to decide by, in one place, and the one predicate it decides
 * with.
 *
 * <p>This class is the <b>policy surface</b>, and it is deliberately the only one: a cadence, one age
 * threshold, one kinship depth, one hazard and one random stream — all named, all in one file, with a
 * comment on each saying what it is a model parameter <i>of</i> rather than a fact about the world.
 * A rule written against a bare {@code 16} or a bare {@code 4} in a loop would be unreadable, and a
 * later slice that has to re-measure one of these would have to find it first. Nothing here is
 * persisted, and nothing here is derived: every one of these numbers is a decision, and changing one
 * changes every world's future from the day it changed, which is why they are constants and not
 * configuration.
 *
 * <p><b>What the numbers are not.</b> The hazard is not a marriage rate, a social statistic or a
 * claim about any human population. It is a <b>City States baseline model parameter</b>: what a real
 * population's rate would depend on is exactly the list this rule deliberately does not read —
 * attraction, preference, courtship, consent, status, wealth, beauty, personality, religion, custom,
 * and the food, crowding, occupation and health a later campaign will add as modifiers. No output of
 * this rule may be reported as a demographic finding.
 *
 * <p><b>What this rule claims about the process: nothing.</b> City States models no interpersonal
 * process, so this rule states a <i>formed social pair</i> as the coarse outcome of compatible
 * conditions. It is not an arranged marriage, a chosen marriage or a courtship success in the model's
 * vocabulary, because none of those distinctions is represented. The pool is the settlement rather
 * than the household because a settlement is the whole of a person's represented social environment
 * while a household is co-residence — which the model says in as many words is neither required for
 * nor implied by a pair — and because a household of descendants is a household of siblings.
 *
 * <p><b>It is a strict subset of "a pair may exist".</b> The canonical transaction
 * ({@link Persons#establishSpousesBatch}) stores any stated pair and enforces only existence and
 * exclusivity; this class is the rule that decides which pairs a world will propose on its own. The
 * two are deliberately separate: an import, an operator or a later culture must be able to state a
 * relationship this rule would never choose
 * ([ADR-0052](../../../../../../../docs/adr/0052-batched-canonical-pair-commit.md)).
 *
 * <p><b>Why eligibility is a pure function and not a rule with a loop.</b> The subsystem's traversal
 * is a performance shape; this predicate is the policy. Keeping them apart means the reasons a pair
 * was skipped can be asked directly, by a test or a diagnostic, without running a world-wide pass —
 * and means a future pass shape cannot quietly change what counts as eligible.
 *
 * @see PairingSubsystem
 * @see Persons#establishSpousesBatch
 */
public final class PairingV1Policy {

    // --- cadence --------------------------------------------------------------------------------

    /**
     * How many demographic windows pass between two pairing evaluations: <b>twelve, one logical
     * year</b>.
     *
     * <p><b>Twelve windows and not 365 days, and the reason is the boundary grid rather than the
     * calendar.</b> The demographic rules run on a 30-day grid, and the pairing boundary has to land
     * on that grid or this rule would evaluate on a tick of its own and would never share a boundary
     * with fertility and mortality. 365 days does not divide the grid — it leaves five days belonging
     * to no window, and every yearly boundary would drift five days further from the demographic
     * clock — so the count is stated as windows and is the same twelve opportunities a year the
     * mortality policy already divides an annual hazard into. The consequence is stated rather than
     * hidden: pairing's year is 360 model days, not the 365 {@link HumanTime#DAYS_PER_YEAR} defines,
     * and the two must not be confused. What the rule means by "a year" is <i>the window the other
     * rules share</i>.
     */
    public static final long WINDOWS_PER_YEAR = 12L;

    /** One demographic window, in ticks, which is the grid every demographic rule runs on. */
    public static final long WINDOW_TICKS = 30L * SimulationTime.TICKS_PER_DAY;

    /** The cadence in ticks, which is what a {@code Subsystem} declares. */
    public static final long EVALUATION_WINDOW_TICKS = WINDOWS_PER_YEAR * WINDOW_TICKS;

    // --- age ------------------------------------------------------------------------------------

    /**
     * The youngest a person may be to form a pair: the model's own adulthood threshold, <b>and there
     * is no ceiling</b>.
     *
     * <p><b>This is not Fertility V1's window.</b> That rule is about a pair conceiving, which is a
     * biological claim with a lower and an upper bound; this is about a person being an adult, which
     * is one threshold. An elder of seventy-five is eligible here and can never be eligible there, and
     * the two constants are equal at the lower end by the model's design rather than by reuse: it
     * reads {@link LifeStage#ADULTHOOD_YEARS} and never {@code FertilityV1Policy}'s copy of it, so
     * changing one policy cannot silently move the other.
     *
     * <p><b>What adulthood means here and what it does not.</b> It means eligible for Pairing V1
     * formation. It does <b>not</b> mean fertile, married, independent, healthy, culturally
     * marriageable, or any other permission. Those are separate policies, and
     * {@link LifeStage} refuses to be one.
     */
    public static final long MINIMUM_PAIRING_AGE_YEARS = LifeStage.ADULTHOOD_YEARS;

    // --- kinship ---------------------------------------------------------------------------------

    /**
     * How many upward hops the kinship check will take before it gives up on a relationship.
     *
     * <p>A bound rather than a target: the check only ever walks a chain the model recorded, and four
     * generations of recorded parents is already more than any world has yet produced. It exists
     * because an unbounded walk over a persisted graph is an unbounded read on a simulation thread,
     * and saying the number out loud is cheaper than discovering it in a profile. It is also why this
     * rule needs no descendant index, no lineage cache and no genealogy graph
     * ([ADR-0015](../../../../../../../docs/adr/0015-kinship.md) refused to build one).
     */
    public static final int KNOWN_KIN_GENERATIONS = 4;

    // --- the hazard -----------------------------------------------------------------------------

    /**
     * The denominator of the hazard: the chance is {@code PAIRING_HAZARD_NUMERATOR} in this many,
     * <b>for one candidate pair at one annual boundary</b>.
     *
     * <p>Fixed at a thousand because a draw that names a rate in parts per thousand is a rate a reader
     * can hold in their head, because the R&amp;D characterized its candidates in the same unit, and
     * because it leaves room for a later modifier to be expressed without renaming the parameter.
     */
    public static final long PAIRING_DENOMINATOR = 1_000L;

    /**
     * The hazard's numerator: how many draws in {@value #PAIRING_DENOMINATOR} form a pair.
     *
     * <p><b>Fifty — five per cent a year — and it was chosen by a measured sweep of the production
     * rule, not by taste.</b> {@code MeasurePairingRateTest} ran this exact rule, through the real
     * matcher and the real canonical commit, over a century of a founded world at each candidate and
     * recorded what each produced ([ADR-0053](../../../../../../../docs/adr/0053-pairing-v1-policy.md)):
     *
     * <pre>
     *   rate    living at   live pairs at   pairs formed   births in
     *   a year  year 100    year 100        in a century   a century
     *    0.02        12         0                24            95
     *    0.05        12         2                53           101
     *    0.10        44        12                76           147
     * </pre>
     *
     * <p><b>Why this one.</b> The acceptance criterion is that descendants pair and that some pair is
     * still intact late in a century, not that the population is largest. At two per cent the last
     * live pair is gone by year 75 and the century ends with none, so that candidate does not meet the
     * criterion. At five per cent it does, and that is the <b>lowest measured rate that does</b>, which
     * matters because every social modifier a later campaign adds — scarcity consequences in Campaign
     * C, crowding, culture, health — can only reduce a formation rate, so a baseline chosen near its
     * ceiling has nothing left to give. Ten per cent produces a visibly larger century, and it is not
     * selected <b>because it is selected for a number the criterion does not ask about</b>; a later
     * slice that wants a denser civilisation re-measures this constant rather than assuming it.
     *
     * <p><b>What the sweep also settled, and what it did not.</b> The rate is not the binding
     * constraint: the candidates are spread far less than the cliff all of them move. Eligibility is,
     * because in every run most living adults have already had their one pair and this rule gives
     * nobody a second one ([ADR-0051](../../../../../../../docs/adr/0051-pairing-from-a-cause.md) §3).
     * No figure here is tuned, none is an observed social statistic, and this is a baseline to move
     * from rather than a well-calibrated parameter — the harness that measured it is the instrument a
     * later slice re-runs.
     */
    public static final long PAIRING_HAZARD_NUMERATOR = 50L;

    // --- randomness -----------------------------------------------------------------------------

    /**
     * The stream a pairing draw is addressed by.
     *
     * <p><b>Dedicated, fixed forever, and the same value the B1 R&amp;D used.</b> That second property
     * is the reason the number is this one rather than a fresh choice: a pairing draw must not be a
     * function of the mortality or fertility streams' state, so the three rules cannot perturb each
     * other's outcomes by existing in the same world, and the research and the rule address the same
     * question with the same constant rather than with two that happen to agree.
     */
    public static final long PAIRING_STREAM = 0x70616972_696e67L;

    private PairingV1Policy() {
        throw new AssertionError("PairingV1Policy is a constant surface, not a thing to construct");
    }

    // --- the eligibility predicate --------------------------------------------------------------

    /**
     * Why two people may not form a pair, or empty when they may.
     *
     * <p><b>Every condition this rule reads, in the order it reads them.</b> Living, the same
     * settlement, neither already paired, a birth time the model has, adulthood with no ceiling, one
     * recorded {@link BiologicalSex#MALE} and one {@link BiologicalSex#FEMALE}, and no recorded
     * kinship. Not read: name, occupation, household, location, food, resources, buildings, capacity,
     * projection state, chunk loadedness, player proximity, or anything about anybody else's opinion.
     *
     * <p><b>"Already paired" means a pair that is current.</b> Since B1.4.2 a canonical link means a
     * pair whose two members are <i>both alive</i>: the death that ends such a pair archives it as one
     * {@code EndedPair} and clears the link in the death's own commit, so a widow or widower arrives
     * at this predicate with no current pair and is a candidate like anybody else. That is the whole
     * point of the lifecycle slice — the population this rule reads got larger and the rule did not
     * change ([ADR-0054](../../../../../../../docs/adr/0054-relationship-lifecycle.md)).
     *
     * <p><b>There is still no {@code if the partner is dead, treat them as free} branch here, and
     * there must never be one.</b> It is refused for a sharper reason than it was refused under the old
     * limitation: a liveness test on the partner would make this predicate a second, competing owner of
     * "is this pair over", would resurrect a link the model deliberately cleared, and would make the
     * answer depend on whether the person's record or their partner's record was read first. The
     * ontology answers it once, and this rule reads the answer.
     *
     * <p><b>An unknown age is ineligible, and no fallback hazard is invented for it.</b> Pairing is
     * not inevitable in the way death is, so a person the model cannot date is not given a rate;
     * mortality's own unknown-age fallback is deliberately <i>not</i> borrowed. Every founder and every
     * descendant carries a birth time, so no normal world is affected.
     *
     * <p><b>The biology refusal is about what the model can read.</b> One male and one female, in
     * either order, is the condition; {@link BiologicalSex#INTERSEX} and unknown are both refusals.
     * That is <b>not</b> a claim that either person cannot form a partnership — it is the statement
     * that V1 has one pair concept, the one a reproductive rule reads, and no second purely social one
     * to be broader in. {@link BiologicalSex} says the same thing from its own side.
     *
     * <p><b>Unknown genealogy is not called "unrelated".</b> The answer is <i>no prohibited recorded
     * kinship found</i>: what the model cannot see, it does not exclude, and it does not read the
     * absence as permission either. Founders are the standing example — they have no recorded parents
     * at all, so two founders are indistinguishable from strangers, and the founding policy's own
     * initial pairs are never revisited.
     *
     * <p><b>The order matters to the answer and not only to the cost.</b> A pair the model cannot
     * describe biologically is refused before kinship is consulted, so {@link NotEligible#BIOLOGY_INSUFFICIENT}
     * can mask a kinship refusal; a test that means to exercise the kinship predicate asks
     * {@link #knownKin} directly for exactly that reason.
     *
     * @param boundaryTick the window boundary ages are measured against
     * @param first one endpoint
     * @param second the other endpoint
     * @param persons the world, for spouse links and parent links
     * @return the first reason this pair may not form, or empty when it may
     */
    public static Optional<NotEligible> whyNotEligible(Person first, Person second, Persons persons,
            long boundaryTick) {
        Objects.requireNonNull(first, "first");
        Objects.requireNonNull(second, "second");
        Objects.requireNonNull(persons, "persons");
        if (first.id().equals(second.id())) {
            return Optional.of(NotEligible.THE_SAME_PERSON);
        }
        if (!first.alive() || !second.alive()) {
            return Optional.of(NotEligible.NOT_LIVING);
        }
        if (!first.settlementId().equals(second.settlementId())) {
            return Optional.of(NotEligible.DIFFERENT_SETTLEMENT);
        }
        if (persons.spouseOf(first.id()).isPresent() || persons.spouseOf(second.id()).isPresent()) {
            return Optional.of(NotEligible.ALREADY_PAIRED);
        }
        OptionalLong firstAge = completedYearsAt(first, boundaryTick);
        OptionalLong secondAge = completedYearsAt(second, boundaryTick);
        if (firstAge.isEmpty() || secondAge.isEmpty()) {
            return Optional.of(NotEligible.AGE_UNKNOWN);
        }
        if (firstAge.getAsLong() < MINIMUM_PAIRING_AGE_YEARS
                || secondAge.getAsLong() < MINIMUM_PAIRING_AGE_YEARS) {
            return Optional.of(NotEligible.NOT_AN_ADULT);
        }
        if (!pairableBiology(first, second)) {
            return Optional.of(NotEligible.BIOLOGY_INSUFFICIENT);
        }
        if (knownKin(first, second, persons)) {
            return Optional.of(NotEligible.KNOWN_KIN);
        }
        return Optional.empty();
    }

    /**
     * Whether the model holds one male and one female between these two, in either order.
     *
     * <p>Restated here rather than borrowed from {@code FertilityV1Policy}: this rule must not acquire
     * that rule's other conditions — an age ceiling, a shared household, a spacing interval — by
     * sharing its predicate, and the two can diverge without either becoming a bug in the other.
     */
    static boolean pairableBiology(Person first, Person second) {
        Optional<BiologicalSex> one = first.biologicalSex();
        Optional<BiologicalSex> other = second.biologicalSex();
        return one.isPresent() && other.isPresent()
                && one.orElseThrow() != other.orElseThrow()
                && one.orElseThrow() != BiologicalSex.INTERSEX
                && other.orElseThrow() != BiologicalSex.INTERSEX;
    }

    /**
     * Whether the model can show a family relationship between these two.
     *
     * <p><b>Two ancestor lists and one intersection.</b> Each person contributes themselves and
     * everyone the model can walk up to within {@link #KNOWN_KIN_GENERATIONS} hops; if the two lists
     * share a single id, the model can show a family relationship and the pair is refused. Everything
     * it can see falls out of that one test:
     *
     * <table>
     *   <caption>What the intersection excludes</caption>
     *   <tr><td>self</td><td>the same id</td></tr>
     *   <tr><td>parent and child</td><td>the parent is in the child's list</td></tr>
     *   <tr><td>siblings and half-siblings</td><td>a shared parent id</td></tr>
     *   <tr><td>grandparent and grandchild</td><td>one hop through the middle generation</td></tr>
     *   <tr><td>great-grandparent and great-grandchild</td><td>two hops</td></tr>
     *   <tr><td>aunt or uncle and niece or nephew</td><td>the shared grandparent</td></tr>
     *   <tr><td><b>first cousins</b></td><td>the shared grandparent, one generation out from each</td></tr>
     *   <tr><td>strangers with no recorded parents</td><td>nothing to intersect</td></tr>
     * </table>
     *
     * <p><b>Symmetric by construction, and that took two attempts.</b> The first formulation walked
     * only the second person's parents, so the answer depended on which way round the rule asked; the
     * second asked both ways but still climbed only one side's ancestry, so first cousins were
     * permitted one way round and refused the other. The R&amp;D harness's cousin row caught both, and
     * the formulation that survived is an intersection rather than a walk from one side to the other.
     * A kinship rule whose answer depends on argument order would make a pair's eligibility an
     * artefact of pool order, which is the class of defect this repository keeps paying for.
     *
     * <p><b>Cost is bounded by the hop budget, not by the population</b>: two small lists of ids and a
     * containment test, with no index, no lineage cache, no graph and no child lists — the model
     * persists none of them. The lists are lists rather than sets for the reason the whole project
     * keeps them that way: nothing here may depend on hash order.
     */
    public static boolean knownKin(Person first, Person second, Persons persons) {
        Objects.requireNonNull(first, "first");
        Objects.requireNonNull(second, "second");
        Objects.requireNonNull(persons, "persons");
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
        collectAncestors(person, persons, KNOWN_KIN_GENERATIONS, ancestry);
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
     * Whether this person could be half of a pair at all, before any partner is considered.
     *
     * <p>Living, no <b>current</b> pair — a pair ended by a partner's death no longer counts, because
     * the death cleared it — a birth time the model has, and an age at or above
     * {@link #MINIMUM_PAIRING_AGE_YEARS}. The pairwise judgement
     * repeats the universal conditions and owns the rest; this exists so the forward pass holds only
     * people who could be pending, which is what keeps a pool of children and widows from spending
     * the pass on people who cannot be half of anything.
     */
    public static boolean available(Person person, Persons persons, long boundaryTick) {
        Objects.requireNonNull(person, "person");
        if (!person.alive() || persons.spouseOf(person.id()).isPresent()) {
            return false;
        }
        // An OptionalLong has no filter, and OptionalLong.stream() would build a stream pipeline for
        // one comparison once per living person per window. The oracle is read and compared directly.
        OptionalLong age = completedYearsAt(person, boundaryTick);
        return age.isPresent() && age.getAsLong() >= MINIMUM_PAIRING_AGE_YEARS;
    }

    /**
     * A person's completed years at a boundary, or empty when the model has no birth time for them.
     *
     * <p>Empty is a real answer rather than a missing one: it is the whole of
     * {@link NotEligible#AGE_UNKNOWN}, and an identity with no stored birth can never be paired by
     * this rule. Nothing is inferred from a household, an occupation, a child, a spouse, a creation
     * order, a settlement, a name or the clock.
     */
    public static OptionalLong completedYearsAt(Person person, long boundaryTick) {
        Objects.requireNonNull(person, "person");
        return person.birthAt()
                .map(birth -> OptionalLong.of(HumanTime.yearsLived(boundaryTick - birth.tick())))
                .orElseGet(OptionalLong::empty);
    }

    /**
     * Whether one candidate pair forms at one boundary, addressed by the boundary and the pair's
     * identity.
     *
     * <p><b>The pair's identity is one number because of how the model stores a pair.</b> A canonical
     * link lives on the lower-id endpoint, so under this rule — which never gives anybody a second
     * pair — the lower endpoint's id identifies the pair exactly. That is a consequence of V1's
     * one-pair-a-life semantics rather than a coincidence, and it is recorded as one: the slice that
     * allows a second pair in a life cannot address a draw this way and will have to say what a pair
     * is instead of borrowing it.
     *
     * <p>The boundary is part of the address, so the same pair is judged afresh at every boundary and
     * the same world reaches the same decision after a restart. Nothing here reads a traversal
     * position, a pool index, a hash iteration order or a mutable cursor.
     */
    public static boolean forms(com.citystates.simulation.SimulationRandom random,
            PairingV1Policy.Candidate candidate, long boundaryTick, long hazard) {
        Objects.requireNonNull(random, "random");
        Objects.requireNonNull(candidate, "candidate");
        return random.nextLong(PAIRING_DENOMINATOR, PAIRING_STREAM, boundaryTick, candidate.address())
                < hazard;
    }

    /**
     * A pair this rule would consider, <b>canonically ordered in its own constructor</b>.
     *
     * <p>The lower id goes first, exactly as {@link Persons.PairFormation} does, so {@code (10,20)} and
     * {@code (20,10)} are one value rather than two that have to be compared carefully and a caller
     * cannot express a preference about orientation. That matters because the pair's address — the one
     * number the draw is addressed by — is its lower id, so canonicalising here is what makes
     * orientation unable to reach a decision rather than merely unlikely to.
     */
    public record Candidate(PersonId first, PersonId second) {

        public Candidate {
            Objects.requireNonNull(first, "first");
            Objects.requireNonNull(second, "second");
            if (second.value() < first.value()) {
                PersonId lower = second;
                second = first;
                first = lower;
            }
            if (first.equals(second)) {
                throw new IllegalArgumentException("a candidate pair cannot name one person twice: "
                        + first.value());
            }
        }

        /** The pair's own address, which the model's own storage makes one number. */
        public long address() {
            return first.value();
        }

        /** The two endpoints in canonical order, as ids. */
        public List<PersonId> endpoints() {
            return List.of(first, second);
        }
    }

    /**
     * Why a pair was not a candidate in this window.
     *
     * <p>Ordered as the predicate checks them, so a diagnostic and a test read in the same sequence
     * the rule applies. Computed on demand, counted per window and thrown away: an ordinary window
     * forms nothing, and a reason per pair written into the world would be the noise this repository
     * refuses to generate. It is <b>not persisted, not logged per pair and not operator output</b>.
     */
    public enum NotEligible {

        /** Both ids name the same person. */
        THE_SAME_PERSON,

        /** At least one endpoint has already died. */
        NOT_LIVING,

        /**
         * The two people do not share a settlement.
         *
         * <p>The settlement is the causal boundary because it is the whole of a person's represented
         * social environment. Physical proximity, chunks and entities are not read, and no
         * cross-settlement pair is ever formed by this rule.
         */
        DIFFERENT_SETTLEMENT,

        /**
         * At least one endpoint holds a <b>current</b> canonical spouse — before this call, or already
         * accepted earlier in this window. A pair that ended, which under this version means a partner
         * died, is not current: it was archived and its link cleared by the death that ended it, so it
         * is not this refusal ({@code docs/adr/0054-relationship-lifecycle.md}).
         */
        ALREADY_PAIRED,

        /** At least one endpoint's birth time is not recorded, so the model cannot read their age. */
        AGE_UNKNOWN,

        /** At least one endpoint is below {@link #MINIMUM_PAIRING_AGE_YEARS}. There is no ceiling. */
        NOT_AN_ADULT,

        /**
         * The model does not hold one male and one female between the two — a classification is
         * unknown, or is outside the two typical ones.
         *
         * <p>This is a statement about <b>the model's knowledge</b>, not about either person.
         */
        BIOLOGY_INSUFFICIENT,

        /**
         * The model can show a recorded family relationship within
         * {@link #KNOWN_KIN_GENERATIONS} generations.
         *
         * <p>"No recorded kinship" — the absence of this refusal — means <b>no prohibited recorded
         * kinship was found</b>. It does not mean the two are unrelated.
         */
        KNOWN_KIN
    }
}
