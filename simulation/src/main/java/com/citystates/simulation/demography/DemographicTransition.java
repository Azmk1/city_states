package com.citystates.simulation.demography;

import com.citystates.simulation.household.HouseholdId;
import com.citystates.simulation.person.BiologicalSex;
import com.citystates.simulation.person.PersonId;
import java.util.Objects;
import java.util.Optional;

/**
 * One demographic transition a rule has decided should happen, and that has <b>not happened yet</b>.
 *
 * <p>This is a proposal, not a fact and not a state. It exists because the model has exactly two
 * canonical ways a human appears or disappears — the birth transaction and the logical-death
 * transaction on {@code WorldSimulation} — and a demographic rule must be able to ask for one without
 * being able to perform it. A rule decides; the transaction commits. Nothing here can be persisted,
 * because a decision nobody committed is not something the world knows.
 *
 * <p><b>It carries the canonical transaction's own arguments and nothing else.</b> A {@link Birth}
 * holds the things {@code WorldSimulation.birthPerson} takes — a name, the newborn's biological
 * classification, two parent ids and a household — and a {@link Death} holds the one thing
 * {@code recordLogicalDeath} takes. That is deliberate on both sides: no settlement is carried because
 * the birth transaction derives it from the household, and no birth time is carried because the
 * transaction dates the birth at the current tick rather than at a time a caller chooses. A proposal
 * that carried more would be a second, softer definition of what a birth is.
 *
 * <p><b>Why a name is in here, and who owns choosing one.</b> The canonical birth transaction needs a
 * name, so a birth proposal carries one — this seam does not invent names, and it deliberately does not
 * generate them, because a naming policy is not a decision this era has taken. Choosing the name is the
 * business of the rule that proposes the birth, and a slice that wants a rule to be able to name
 * people has to decide what that means. The seam's job is only to make sure the name reaches the
 * canonical transaction instead of being manufactured by the mechanism — and a rule with nothing
 * truthful to say about a name may say so, which is what {@link Optional#empty()} means in
 * {@link Birth}.
 */
public sealed interface DemographicTransition
        permits DemographicTransition.Birth, DemographicTransition.Death {

    /**
     * A person should be born.
     *
     * <p>The same arguments the birth transaction takes, because it is the same transaction. Every
     * condition it checks still applies when this is committed: the household and both named parents
     * must exist, the parents must be distinct and alive, any <i>stated</i> name must be one the model
     * accepts, and history must be able to accept a fact dated now. A proposal that fails any of them
     * is refused at commit time and writes nothing — there is no partial birth and no consumed
     * identity.
     *
     * <p><b>The newborn's name is stated by the rule, and a rule may state that there is none.</b> A
     * fertility rule knows that two people had a child; it does not know, and cannot know, what
     * anybody is called, and a name manufactured to fill this field would be a cultural claim the
     * model has no basis for. So {@link Optional#empty()} here produces a person the model has no name
     * for, which is honest and is what the canonical transaction now accepts. Nothing in this seam
     * derives a name from the parents, the household, the settlement or a prospective id.
     *
     * <p><b>The newborn's biological classification is stated by the rule, not derived here.</b> It is
     * in this record for the same reason the name is: the canonical transaction cannot invent it, so
     * either the rule states it or the mechanism fabricates a fact about a person who does not exist
     * yet. {@link Optional#empty()} is a legitimate answer — a rule with nothing truthful to say says
     * so — and nothing in this seam interprets the value, judges whether the two named parents could
     * produce this child, or turns it into a capability. That predicate belongs to the fertility
     * policy that would propose such a birth, and to nothing here.
     */
    record Birth(Optional<String> name, Optional<BiologicalSex> biologicalSex, PersonId firstParentId,
            PersonId secondParentId, HouseholdId householdId) implements DemographicTransition {

        public Birth {
            Objects.requireNonNull(name, "name");
            Objects.requireNonNull(biologicalSex, "biologicalSex");
            Objects.requireNonNull(firstParentId, "firstParentId");
            Objects.requireNonNull(secondParentId, "secondParentId");
            Objects.requireNonNull(householdId, "householdId");
        }
    }

    /**
     * A person's life should end.
     *
     * <p>The logical-death transaction, addressed by id: nothing about a cause, an age, a cause-of-death
     * vocabulary or a lifespan appears here, because the transaction this becomes has none of those and
     * a mortality rule is where such a thing would have to be decided. A person who is already dead is
     * not an error the world has to repair — the transaction reports that it recorded nothing, and the
     * proposal is refused.
     */
    record Death(PersonId personId) implements DemographicTransition {

        public Death {
            Objects.requireNonNull(personId, "personId");
        }
    }
}
