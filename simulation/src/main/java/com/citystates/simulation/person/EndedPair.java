package com.citystates.simulation.person;

import com.citystates.simulation.SimulationTime;
import java.util.Objects;
import java.util.Optional;

/**
 * One canonical pair that has ended, in canonical order, with the end time only when the model
 * witnessed it.
 *
 * <p><b>A current pair and an ended pair are two states of one concept, and this is the second
 * one.</b> A pair whose two members are both alive is the one canonical spouse link on the lower-id
 * endpoint ({@link Person#canonicalSpouse()}), exactly as it always was, and it is read by Fertility
 * V1 and Pairing V1 unchanged. A pair that is over is one record here, in a {@link EndedPairs} store
 * beside the people. Two states in two places rather than one boolean beside a link, because a
 * boolean would be a second copy of the same fact.
 *
 * <p><b>Why this exists at all.</b> The link alone could not distinguish a current pair from a
 * historical one, so a survivor whose partner died kept a link to a dead person and was permanently
 * unavailable to
 * {@code docs/adr/0053-pairing-v1-policy.md}'s rule — not because anybody decided that, but because
 * a field that meant "current pair" also became, in effect, a field that meant "the only pair this
 * person will ever have". See {@code docs/adr/0054-relationship-lifecycle.md}.
 *
 * <p><b>Canonical orientation, and no symmetric copy.</b> The lower id is first, chosen in this
 * constructor, so the two ways round of the same pair are one record rather than two that have to be
 * compared carefully — the same shape {@link Persons.PairFormation} and the founding plan use. A
 * record stored at both endpoints would be two copies of one fact, free to disagree after a partial
 * write, which is the failure {@code docs/adr/0015-kinship.md} exists to prevent.
 *
 * <p><b>The end tick is optional because its absence is a real answer.</b> An end the simulation
 * commits is dated: the death commit is holding the tick it happened at. An end a migration finds
 * already over is <b>not</b> dated, because {@link Person} carries no death tick — the tick lives in
 * the {@code PersonDied} fact, which belongs to the history owner and is not replayed to reconstruct
 * canonical relationship state. So a migrated record says <i>the model knows this pair is over and
 * does not know when it ended</i>, and every end committed from here on is dated.
 *
 * <p><b>What this record deliberately does not have.</b> No beginning time: nothing reads one, a
 * founder's pair began before the record existed, and a field written for a reader that does not
 * exist is the decision {@link Persons.PairFormation} already refuses to smuggle. No end reason:
 * V1's only end cause is a partner's death, and the model can read that from the endpoint's
 * liveness, so an enum with one used constant and four unauthorized ones would be a field nothing
 * reads. No {@code RelationshipId}: a relationship allocates no identity, exactly as a pair commit
 * allocates none — the endpoint pair identifies the record, and under V1 that is unique because the
 * same two people cannot pair again, one of them being dead. That is the decision to revisit the day
 * a pair may end for another reason, and {@link EndedPairs#restore} is where it would fail first.
 *
 * @param first the lower id of the pair
 * @param second the higher id of the pair
 * @param endedAt when the model witnessed the end, or empty when it only knows the pair is over
 */
public record EndedPair(PersonId first, PersonId second, Optional<SimulationTime> endedAt) {

    public EndedPair {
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
    public boolean involves(PersonId personId) {
        Objects.requireNonNull(personId, "personId");
        return first.equals(personId) || second.equals(personId);
    }

    /** The other endpoint, or empty when this person is not one of the two. */
    public Optional<PersonId> otherThan(PersonId personId) {
        Objects.requireNonNull(personId, "personId");
        if (first.equals(personId)) {
            return Optional.of(second);
        }
        return second.equals(personId) ? Optional.of(first) : Optional.empty();
    }
}
