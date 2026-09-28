package com.citystates.simulation.demography;

import com.citystates.simulation.SimulationContext;
import com.citystates.simulation.SimulationTime;
import com.citystates.simulation.household.Household;
import com.citystates.simulation.household.HouseholdId;
import com.citystates.simulation.person.Person;
import com.citystates.simulation.person.PersonId;
import com.citystates.simulation.settlement.Settlement;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Consumer;

/**
 * Everything a demographic rule is allowed to see, and the one thing it is allowed to do.
 *
 * <p>This is the seam between policy and canonical truth. A rule needs to be able to <i>look</i> at
 * the world — who is here, how old they are, who lives with whom — and to <i>decide</i> that somebody
 * should be born or should die. It does not need, and must not have, the ability to make either
 * happen. So this type offers reads and a proposal sink, and it deliberately offers nothing else.
 *
 * <p><b>Why it has no mutable handle on the world.</b> A subsystem's ordinary view,
 * {@link SimulationContext}, exposes {@code persons()}, {@code settlements()}, {@code households()} and
 * {@code history()} — the mutable collections themselves, which the five production subsystems are
 * entitled to write through. That is the right surface for a routine that moves people between two
 * locations. It is the wrong surface for demography, because the law of this slice is that a rule may
 * decide and only canonical domain transactions may mutate identity truth: an aggregate that a rule
 * could adjust directly is exactly the second ontology
 * {@code docs/adr/0035-demographic-authority.md} removed from the foundation. Here the same
 * information is exposed as <b>immutable records</b> — {@link Person}, {@link Household} and
 * {@link Settlement} are records, so a rule holding one cannot change it and has no collection to
 * write into — and the only mutation-shaped method is {@link #propose}, which changes nothing by
 * itself. A rule written against this type cannot edit the people, the count, a household or the
 * history, because it is not given the means to.
 *
 * <p><b>What it deliberately does not offer.</b> No {@code Persons}, no {@code Settlements}, no
 * {@code Households}, no {@code WorldHistory}, no {@code Buildings}, no {@code WorldView} and no
 * {@code WorldSimulation}. It offers no way to allocate an identity, no way to move a population
 * count, and no way to record a historical fact. Reaching any of those from a demographic rule means
 * not using this type, which is a defect a reviewer can see in one line rather than a rule nobody can
 * check.
 *
 * <p><b>Randomness is addressed, never drawn from a sequence.</b> {@link #draw} fills in the current
 * tick, so a rule cannot accidentally draw against a stale coordinate, and every value is a pure
 * function of the world's persisted seed, the rule's stream, the tick and a subject's id — the
 * convention {@code SimulationRandom} already enforces. The consequence a rule has to know is stated
 * rather than implied: two questions asked about the same subject in the same window must use two
 * <b>different streams</b>, because the value is a function of the stream and asking the same
 * coordinates twice is defined to return the same number forever.
 *
 * <p><b>It asks nothing of the physical world.</b> Nothing here can reach a chunk, an entity or a
 * player: this type holds no {@code WorldView} and no {@code Buildings}, so a demographic decision
 * cannot depend on what is loaded or who is watching, which is
 * {@code docs/adr/0037-life-stages.md}'s sibling rule for state and Roadmap II's law 7 for behaviour.
 */
public final class DemographicSeam {

    private final SimulationContext context;
    private final Consumer<DemographicTransition> sink;

    /**
     * Built by {@link SimulationContext} and by nothing else: a seam is the view of one context, and
     * the sink is that context's pending-proposal list.
     *
     * <p>Public only because the two types live in different packages. It is not a constructor a caller
     * should use, and there is no reason to build a second seam over one world.
     *
     * @param context the world the rule may look at
     * @param sink where a proposal goes; the context's own buffer, which only a
     *     {@code WorldSimulation} tick drains and commits
     */
    public DemographicSeam(SimulationContext context, Consumer<DemographicTransition> sink) {
        this.context = Objects.requireNonNull(context, "context");
        this.sink = Objects.requireNonNull(sink, "sink");
    }

    /** The current logical time, which is the tick a proposed transition would be dated at. */
    public SimulationTime time() {
        return context.time();
    }

    /**
     * A deterministic non-negative value in {@code [0, bound)} addressed by this rule's stream and a
     * subject's id, at the current tick.
     *
     * <p>The seam's only randomness, and it is the world's own: the persisted seed, the rule's stream,
     * the current tick and the subject. No cursor is involved, so nothing here can desynchronise across
     * a restart and nothing depends on the order a rule happens to visit people in — the two properties
     * that make a demographic rule replayable. Two questions for one subject in one window need two
     * streams; see the class note.
     *
     * @param bound exclusive upper bound, which must be positive
     * @param stream which question is being asked, constant per rule; two different questions must use
     *     two different values
     * @param subjectId the person, household or settlement the draw is about
     */
    public long draw(long bound, long stream, long subjectId) {
        return context.random().nextLong(bound, stream, context.time().tick(), subjectId);
    }

    /** The living and dead identities the world holds, in creation order. */
    public List<Person> people() {
        return context.persons().all();
    }

    /** One identity, if the world holds it. */
    public Optional<Person> person(PersonId id) {
        return context.persons().find(Objects.requireNonNull(id, "id"));
    }

    /** The world's households, in creation order. */
    public List<Household> households() {
        return context.households().all();
    }

    /** The household a person belongs to, which the model keeps to at most one. */
    public Optional<Household> householdOf(PersonId member) {
        return context.households().householdOf(Objects.requireNonNull(member, "member"));
    }

    /** The world's settlements, in id order. */
    public List<Settlement> settlements() {
        return context.settlements().all();
    }

    /** The household with this id, if the world holds it. */
    public Optional<Household> household(HouseholdId id) {
        return context.households().find(Objects.requireNonNull(id, "id"));
    }

    /**
     * Decides that a transition should happen.
     *
     * <p>This records a decision and changes nothing: no person is created, no life ends, no count
     * moves and no historical fact is appended. The transition is committed only when a
     * {@code WorldSimulation} tick drains the proposals and runs each one through its canonical
     * transaction, and it may then be refused. Proposing is therefore safe to do while reading a
     * consistent view of the world, which is the whole reason the two phases are separate.
     */
    public void propose(DemographicTransition transition) {
        sink.accept(Objects.requireNonNull(transition, "transition"));
    }
}
