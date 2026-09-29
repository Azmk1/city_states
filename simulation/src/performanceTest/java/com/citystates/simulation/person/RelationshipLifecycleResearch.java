package com.citystates.simulation.person;

import com.citystates.simulation.SimulationRandom;
import com.citystates.simulation.SimulationTime;
import com.citystates.simulation.household.Household;
import com.citystates.simulation.household.Households;
import com.citystates.simulation.person.PairingV1Policy.Candidate;
import com.citystates.simulation.person.PairingV1Policy.NotEligible;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.Set;

/**
 * Research: what a relationship lifecycle would be, and whether the smallest shape that represents
 * one is cheap enough to be worth having.
 *
 * <p><b>This file is a model, not a rule, and it changes nothing about a running world.</b> Nothing in
 * {@code src/main} mentions it, no subsystem is registered for it, no schema step is written for it,
 * and no canonical spouse link is mutated by it. It exists because
 * [ADR-0053](../../../../../../../docs/adr/0053-pairing-v1-policy.md) left a survivor of a pair
 * <b>permanently unavailable</b> — a canonical link survives its partner's death, so the widowed can
 * never be half of another pair — and B1.4 has to decide what "this pair has ended" is before anybody
 * writes the operation that says it
 * ([ADR-0051](../../../../../../../docs/adr/0051-pairing-from-a-cause.md) §4 named the gap, and B1.3's
 * century curve shows the stranded population growing rather than shrinking).
 *
 * <p><b>The problem, stated exactly.</b> Today {@code Person.canonicalSpouse} is overloaded. It is
 * read as <i>the current pair</i> by the two rules that need one — Fertility V1 discovers its
 * candidates by walking the links, and Pairing V1 refuses a person who holds one — and because
 * nothing in the model removes a link, it is also, in effect, <i>the only pair this person will ever
 * have</i>. So the same field answers two different questions, and the model cannot answer a third at
 * all: which pairs existed and are over.
 *
 * <p><b>The shape this prototype tests.</b> One pair concept, two states.
 *
 * <ul>
 *   <li><b>Current</b>: {@code Person.canonicalSpouse}, unchanged, meaning a pair whose two members
 *       are both alive. No reader changes, because both existing readers want exactly that.
 *   <li><b>Ended</b>: one {@link EndedPair} record in an append-only, creation-ordered list
 *       ({@link EndedPairs}) — the relationship the model witnessed ending, kept because the world
 *       is not allowed to pretend the pair never existed. The record carries the endpoint ids and
 *       <b>the tick the end was witnessed at, when it was witnessed at all</b>: an end the simulation
 *       commits is dated, and a pair the migration finds already over is not, because this model
 *       never invents a time it did not observe.
 * </ul>
 *
 * <p><b>Why a list and not an index.</b> No reader asks for one person's past partners yet, so the
 * store earns no per-person index. That is deliberate rather than unfinished: {@code Persons}' own
 * derived spouse index exists because a measurement demanded it (1.88 ms at 100,000 people for a
 * lookup the domain needed on both endpoints, {@code docs/adr/0015-kinship.md} §3), and the same
 * standard applies here. A commit that ended <i>k</i> pairs appends <i>k</i> records and copies
 * nothing; the alternative shape — a participant-to-episodes map maintained on every commit — is
 * measured beside it in {@code MeasureRelationshipLifecycleTest} and is the reason it is not here.
 *
 * <p><b>How the lifecycle becomes available without touching the pairing rule.</b> Pairing V1's
 * availability test is "alive, no canonical spouse, a known age of at least sixteen". A survivor whose
 * partner has died has no canonical link once the end is committed, so the <i>existing</i> rule
 * becomes available to them with no policy change at all: the representation decides, and the rule
 * keeps deciding what it always decided. {@link #project} measures what that would produce.
 *
 * @see MeasureRelationshipLifecycleTest for the measurements this design is judged on
 * @see com.citystates.simulation.person.PairingV1Policy for the rule whose availability is unchanged
 */
final class RelationshipLifecycleResearch {

    private RelationshipLifecycleResearch() {
    }

    /**
     * One pair the model has seen end, in canonical order, with the end time only when it was
     * witnessed.
     *
     * <p><b>The same canonical-orientation rule as every other pair in this project.</b> The lower id
     * is first, chosen in the constructor, so one ended pair is one record rather than two that have
     * to be compared carefully — the same shape {@code Persons.PairFormation}, {@code PairingV1Policy
     * .Candidate} and the founding plan all use. There is <b>no symmetric copy</b>: a record stored at
     * both endpoints would be two copies of one fact, free to disagree after a partial write, which is
     * the failure {@code docs/adr/0015-kinship.md} exists to prevent.
     *
     * <p><b>Why the end tick is optional and the begin tick is absent.</b> The end is an occurrence the
     * simulation commits — a partner died at a tick it is holding — so a newly ended pair is dated.
     * A pair the migration finds already over is not: {@code Person} carries no death tick, so the
     * only record of <i>when</i> that death happened is the {@code PersonDied} fact, which belongs to
     * the history owner and is not replayed to reconstruct relationship state. The beginning is not
     * stored at all. Nothing reads it, a founder's pair began before the record existed, and a field
     * written for a reader that does not exist is a decision smuggled past the code that owns it —
     * which is the argument {@code Persons.PairFormation} makes about its own shape.
     *
     * @param first the lower id of the pair
     * @param second the higher id of the pair
     * @param endedAt when the model witnessed the end, or empty when it only knows the pair is over
     */
    record EndedPair(PersonId first, PersonId second, Optional<SimulationTime> endedAt) {

        EndedPair {
            Objects.requireNonNull(first, "first");
            Objects.requireNonNull(second, "second");
            Objects.requireNonNull(endedAt, "endedAt");
            if (second.value() < first.value()) {
                PersonId lower = second;
                second = first;
                first = lower;
            }
            if (first.equals(second)) {
                throw new IllegalArgumentException("an ended pair cannot name one person twice: "
                        + first.value());
            }
        }

        /** Whether this record is about the given person, either way round. */
        boolean involves(PersonId personId) {
            return first.equals(personId) || second.equals(personId);
        }

        /** The other endpoint, or empty when this person is not one. */
        Optional<PersonId> otherThan(PersonId personId) {
            if (first.equals(personId)) {
                return Optional.of(second);
            }
            return second.equals(personId) ? Optional.of(first) : Optional.empty();
        }
    }

    /**
     * The proposed canonical store: an append-only, creation-ordered list of ended pairs.
     *
     * <p>Its whole discipline is that a record is written once and never changed — an ended pair cannot
     * become current again under B1.4 V1, because the only end cause is a partner's death and a dead
     * person does not pair again. That is what makes a flat list sufficient here while the current pair
     * needs a map: the current relation is mutated and looked up, this one is appended and read.
     *
     * <p><b>Identity, and what it costs to leave undecided.</b> A record is identified by its endpoint
     * pair, so no {@code RelationshipId} is allocated and no id counter moves — a relationship creates
     * no identity, exactly as a pair commit allocates none
     * ({@code docs/adr/0052-batched-canonical-pair-commit.md}). Under V1 that pair can never reform, so
     * the endpoints are unique; the day a pair may end for a reason other than death and two people may
     * pair twice, this is the decision that has to be revisited, and {@link #validate} is where an
     * implementation of it would fail first.
     *
     * <p><b>Appending is O(1), and uniqueness is not checked by a scan.</b> That is a measured decision
     * rather than a stylistic one: a guard that scanned the list for a duplicate before every append made
     * the append path <i>quadratic</i> — 5.6 µs per end at a hundred ends and 26.9 µs per end at a
     * thousand, because each record paid for every record before it, which is precisely the shape this
     * project has now refused three times. Uniqueness is a <b>store invariant</b>, checked by
     * {@link #validate} where the repository checks its other whole-document invariants (on restore and
     * before a projection is written), and never on the write path.
     */
    static final class EndedPairs {

        private final List<EndedPair> records = new ArrayList<>();

        /**
         * Appends one ended pair, in one step, whatever the store already holds.
         *
         * <p>No scan and no guard: a caller that records the same pair twice produces a store
         * {@link #validate} refuses, rather than paying for every earlier record on every append. A
         * committing transaction is where the guarantee belongs — the same place
         * {@code establishSpousesBatch} judges a whole window before writing any of it.
         */
        void record(PersonId first, PersonId second, Optional<SimulationTime> endedAt) {
            records.add(new EndedPair(first, second, endedAt));
        }

        /**
         * Asserts the store's own invariants: one record per pair, canonically oriented, endpoints
         * distinct. The whole-document check this collection owes a restore and a save, in the same
         * spirit as {@code Persons.validateKinship} and the ancestry walk beside it.
         *
         * @throws IllegalArgumentException if one pair is recorded twice
         */
        void validate() {
            Set<String> seen = new HashSet<>();
            for (EndedPair record : records) {
                String key = record.first().value() + ":" + record.second().value();
                if (!seen.add(key)) {
                    throw new IllegalArgumentException("pair " + key
                            + " is recorded as ended more than once");
                }
            }
        }

        /** Whether this pair is already recorded as ended. A scan: nothing looks this up on a hot path. */
        boolean holds(PersonId first, PersonId second) {
            EndedPair probe = new EndedPair(first, second, Optional.empty());
            for (EndedPair record : records) {
                if (record.first().equals(probe.first()) && record.second().equals(probe.second())) {
                    return true;
                }
            }
            return false;
        }

        /** The records about one person, in the order they ended. A scan, and the designed query shape. */
        List<EndedPair> involving(PersonId personId) {
            List<EndedPair> found = new ArrayList<>();
            for (EndedPair record : records) {
                if (record.involves(personId)) {
                    found.add(record);
                }
            }
            return List.copyOf(found);
        }

        /** Every record, in the order the ends were committed. */
        List<EndedPair> all() {
            return List.copyOf(records);
        }

        /** How many ends have no witnessed tick, which after a migration is how many there are. */
        long undated() {
            return records.stream().filter(record -> record.endedAt().isEmpty()).count();
        }

        int size() {
            return records.size();
        }
    }

    /**
     * Whether this person's canonical link, if they hold one, names somebody who is no longer alive.
     *
     * <p>This is the whole of "this pair has ended" as the model can currently see it: the link is
     * there and the partner is not. It is a <i>derived</i> answer, which is why it is a research
     * predicate rather than a stored flag — a stored "ended" bit beside a link would be a second copy
     * of a fact the liveness of the endpoint already carries.
     */
    static boolean pairHasEnded(Person person, Persons persons) {
        Objects.requireNonNull(person, "person");
        Optional<PersonId> partner = persons.spouseOf(person.id());
        if (partner.isEmpty() || !person.alive()) {
            return false;
        }
        return persons.find(partner.orElseThrow()).map(stored -> !stored.alive()).orElse(true);
    }

    /**
     * Pairing V1's availability test with the link no longer present — i.e. the person a committed end
     * would leave behind.
     *
     * <p><b>Production's own test, with the pair clause and nothing else re-asked.</b> A person with no
     * link at all is available exactly when {@link PairingV1Policy#available} says so. A person whose
     * link names a dead partner is the one case that differs, and the only clause the rule would then
     * still test is the age: liveness is already implied by there being a survivor at all, and
     * {@link #pairHasEnded} has read it. So the age is asked of the rule's own constant and its own
     * oracle rather than restated here, and no third condition is invented.
     *
     * <p><b>Why the collection cannot be reused for the ended case.</b>
     * {@code PairingV1Policy.available} answers the pair clause out of the live {@code Persons}, which by
     * definition still holds the link this projection is imagining away — asking it about a person value
     * with the link cleared would still be asking a world that has not cleared it. That is the whole
     * reason this predicate exists as its own shape.
     */
    static boolean availableUnderLifecycle(Person person, Persons persons, long boundaryTick) {
        Objects.requireNonNull(person, "person");
        if (PairingV1Policy.available(person, persons, boundaryTick)) {
            return true;
        }
        if (!pairHasEnded(person, persons)) {
            return false;
        }
        OptionalLong age = PairingV1Policy.completedYearsAt(person, boundaryTick);
        return age.isPresent() && age.getAsLong() >= PairingV1Policy.MINIMUM_PAIRING_AGE_YEARS;
    }

    /**
     * Whether a pair would be a candidate if every ended link were already cleared.
     *
     * <p><b>Production's predicate, with one clause reinterpreted.</b>
     * {@link PairingV1Policy#whyNotEligible} is called first and its answer is taken as final for
     * everything except {@link NotEligible#ALREADY_PAIRED}: the same person, a dead endpoint, a
     * different settlement, an unknown or too-young age, a biology the rule does not model and a
     * prohibited recorded kinship all come from the rule itself and cannot drift here. Only the pair
     * clause is re-asked, and only for an endpoint whose recorded link names a dead partner — which is
     * what a committed end would have cleared.
     */
    static boolean eligibleUnderLifecycle(Person first, Person second, Persons persons,
            long boundaryTick) {
        Optional<NotEligible> why = PairingV1Policy.whyNotEligible(first, second, persons, boundaryTick);
        if (why.isEmpty()) {
            return true;
        }
        if (why.orElseThrow() != NotEligible.ALREADY_PAIRED) {
            return false;
        }
        return availableUnderLifecycle(first, persons, boundaryTick)
                && availableUnderLifecycle(second, persons, boundaryTick);
    }

    /** The same person value with the current link removed, which is what an ended pair leaves. */
    static Person withoutCurrentPair(Person person) {
        Objects.requireNonNull(person, "person");
        return new Person(person.id(), person.name(), person.settlementId(), person.alive(),
                person.projectionEpoch(), person.projectionActive(), person.parents(),
                Optional.empty(), person.birthAt(), person.location(), person.occupation(),
                person.biologicalSex());
    }

    /**
     * What one pairing window would form if the ends already recorded were committed.
     *
     * <p><b>The same pass as the registered rule, with the availability predicate enlarged and nothing
     * else changed.</b> Settlement-local pools in creation order, one pending person per settlement,
     * the same {@link Candidate} and the same addressed draw
     * ({@code docs/adr/0053-pairing-v1-policy.md}) — so the difference between this and what the world
     * actually does is one predicate and not a second matcher.
     *
     * <p><b>It commits nothing, and it is a projection rather than a simulation.</b> A pair this pass
     * would form does not exist afterwards, so the next boundary is projected against the world as it
     * is rather than against the world plus this pass's pairs. That makes the result an
     * <i>availability</i> measurement — how many second pairs the stranded population offers — and not
     * a century a lifecycle-aware rule would actually produce, which is B1.4's own evidence to
     * generate once the commit exists. The distinction is stated here because the number looks like a
     * simulation and is not one.
     *
     * @param persons the world's people, read and never written
     * @param households the world's households, read only to say whether a proposed pair would share one
     * @param random the world's deterministic random source
     * @param boundaryTick the annual boundary being projected
     * @param hazard the rate numerator, in {@link PairingV1Policy#PAIRING_DENOMINATOR}ths per year
     */
    static Projection project(Persons persons, Households households, SimulationRandom random,
            long boundaryTick, long hazard) {
        Objects.requireNonNull(persons, "persons");
        Objects.requireNonNull(households, "households");
        Objects.requireNonNull(random, "random");

        int visited = 0;
        int available = 0;
        int candidates = 0;
        int draws = 0;
        int coResident = 0;
        // Every endpoint a draw consumed, so a caller can check the rule's bounded-cost promise: one
        // opportunity per person per window, which is also what keeps the pair address unique.
        Set<Long> drawnEndpoints = new HashSet<>();
        for (List<Person> pool : PairingSubsystem.livingBySettlement(persons).values()) {
            Person pending = null;
            for (Person person : pool) {
                visited++;
                if (!availableUnderLifecycle(person, persons, boundaryTick)) {
                    continue;
                }
                available++;
                if (pending == null) {
                    pending = person;
                    continue;
                }
                if (!eligibleUnderLifecycle(pending, person, persons, boundaryTick)) {
                    pending = person;
                    continue;
                }
                Candidate candidate = new Candidate(
                        pending.id().value() < person.id().value() ? pending.id() : person.id(),
                        pending.id().value() < person.id().value() ? person.id() : pending.id());
                candidates++;
                if (PairingV1Policy.forms(random, candidate, boundaryTick, hazard)) {
                    draws++;
                    drawnEndpoints.add(candidate.first().value());
                    drawnEndpoints.add(candidate.second().value());
                    if (sharesHousehold(households, pending, person)) {
                        coResident++;
                    }
                }
                pending = null;
            }
        }
        return new Projection(visited, available, candidates, draws, coResident, drawnEndpoints.size());
    }

    /** Whether two people are in one household, which is what Fertility V1 separately requires. */
    static boolean sharesHousehold(Households households, Person first, Person second) {
        Optional<Household> mine = households.householdOf(first.id());
        if (mine.isEmpty()) {
            return false;
        }
        Optional<Household> theirs = households.householdOf(second.id());
        return theirs.isPresent() && theirs.orElseThrow().id().equals(mine.orElseThrow().id());
    }

    /**
     * What one projected window would have found, had every ended link been cleared already.
     *
     * @param visited every living person the pass looked at
     * @param available people the enlarged pool admitted — the never-paired and the ended-link
     * @param candidates compatible adjacencies the forward pass found
     * @param draws candidates whose addressed draw would form a pair
     * @param coResident draws whose two people share a household, which only Fertility V1's separate
     *     condition makes matter
     * @param drawnEndpoints distinct people named by a draw, which is <b>twice</b> {@code draws} when
     *     nobody was drawn twice — the bounded-cost promise, checked rather than assumed
     */
    record Projection(int visited, int available, int candidates, int draws, int coResident,
            int drawnEndpoints) {
    }

    /**
     * What a migration of the current schema would find, and what it would write.
     *
     * <p><b>The rule is the whole point of this probe.</b> A link whose endpoints are both alive is a
     * current pair and <b>is left exactly as it is</b>: the migration writes nothing for it, because
     * nothing about it has changed. A link with a dead endpoint is a pair that is over, so it is
     * archived — one {@link EndedPair} with <b>no end tick</b>, because a migrated save holds no
     * relationship time to carry forward, and the model does not invent one from the younger partner's
     * adulthood, the first child's birth, the save's creation or the current tick.
     *
     * <p><b>It also has to clear the link, and that is the part with a second effect.</b> An ended link
     * left in place would be a current pair with a dead member — the exact overload this slice exists
     * to remove — and clearing it is what makes the survivor available to the untouched pairing rule.
     * The migration therefore changes behaviour the moment it ships, which is not a side effect to be
     * hidden: it <i>is</i> the change of state B1.4 is about, and it belongs in the tests that read as
     * acceptance rather than in a footnote.
     *
     * @param people a whole people snapshot, in creation order
     * @return the counts, and the records a store would have to hold
     */
    static Migration migrate(List<Person> people) {
        Objects.requireNonNull(people, "people");
        Map<PersonId, Person> byId = new LinkedHashMap<>();
        for (Person person : people) {
            byId.put(person.id(), person);
        }
        int current = 0;
        int cleared = 0;
        List<EndedPair> archived = new ArrayList<>();
        for (Person owner : people) {
            Optional<PersonId> partnerId = owner.canonicalSpouse();
            if (partnerId.isEmpty()) {
                continue;
            }
            Person partner = byId.get(partnerId.orElseThrow());
            if (partner == null) {
                throw new IllegalArgumentException("person " + owner.id().value()
                        + " names a spouse who is not in the people list");
            }
            if (owner.alive() && partner.alive()) {
                current++;
                continue;
            }
            cleared++;
            archived.add(new EndedPair(owner.id(), partner.id(), Optional.empty()));
        }
        return new Migration(current, cleared, archived);
    }

    /**
     * What one migration of one people snapshot would do, in numbers.
     *
     * @param current links left alone because both endpoints are alive
     * @param cleared links archived because an endpoint is dead, which is the same as the record count
     * @param records the ended pairs a store would hold afterwards
     */
    record Migration(int current, int cleared, List<EndedPair> records) {

        Migration {
            Objects.requireNonNull(records, "records");
        }

        /** Ends the migration did not witness, and so did not date. It is every one of them. */
        long undated() {
            return records.stream().filter(record -> record.endedAt().isEmpty()).count();
        }
    }
}
