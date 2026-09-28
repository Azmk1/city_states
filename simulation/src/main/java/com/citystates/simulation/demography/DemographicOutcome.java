package com.citystates.simulation.demography;

import com.citystates.simulation.person.Person;
import java.util.Objects;

/**
 * What happened to one proposed {@link DemographicTransition}: it was committed, or it was refused.
 *
 * <p>A refusal in a demographic window is an ordinary outcome rather than a failure, which is why this
 * is a value and not an exception. Two rules with a plausible disagreement — a mortality rule that
 * kills somebody in the same window a pairing rule tries to marry them — must not turn a policy
 * disagreement into a crashed tick, and an all-or-none window would let one impossible proposal cancel
 * a dozen legitimate ones besides. So each transition is committed through the canonical transaction
 * on its own, and what became of it is reported.
 *
 * <p>This is reported rather than swallowed for the same reason the load-time population
 * reconciliation is: a transition the model refused is a fact about the run, and the alternative is a
 * policy that quietly does nothing and is discovered centuries later. A running world's tick boundary
 * does not yet route these anywhere — there is no demographic rule in production to report on — and
 * that is deliberately the state this slice leaves; a rule that needs to see its own refusals commits
 * through {@code WorldSimulation.commitDemographicTransitions} directly.
 */
public sealed interface DemographicOutcome
        permits DemographicOutcome.Committed, DemographicOutcome.Refused {

    /** The proposed transition, as it was proposed. */
    DemographicTransition transition();

    /**
     * The canonical transaction accepted the proposal and the world changed.
     *
     * @param person the person the transition produced, as the model now holds them: the newborn for a
     *     {@link DemographicTransition.Birth}, and the retained dead record for a
     *     {@link DemographicTransition.Death}
     */
    record Committed(DemographicTransition transition, Person person) implements DemographicOutcome {

        public Committed {
            Objects.requireNonNull(transition, "transition");
            Objects.requireNonNull(person, "person");
        }
    }

    /**
     * The canonical transaction refused the proposal and the world did not change.
     *
     * <p>The reason is the transaction's own message, which is the point: a refusal names what was
     * wrong — an unknown household, a dead parent, a name the model will not accept, a person who is
     * already dead — instead of a generic failure. Nothing was written: no identity was allocated, no
     * membership moved, no count changed and no historical fact was appended, which is what the
     * canonical transactions already guarantee for a refusal.
     */
    record Refused(DemographicTransition transition, String reason) implements DemographicOutcome {

        public Refused {
            Objects.requireNonNull(transition, "transition");
            Objects.requireNonNull(reason, "reason");
        }
    }
}
