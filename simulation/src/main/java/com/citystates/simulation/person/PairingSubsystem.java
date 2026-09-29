package com.citystates.simulation.person;

import com.citystates.simulation.SimulationContext;
import com.citystates.simulation.SimulationRandom;
import com.citystates.simulation.Subsystem;
import com.citystates.simulation.person.PairingV1Policy.Candidate;
import com.citystates.simulation.person.PairingV1Policy.NotEligible;
import com.citystates.simulation.settlement.HouseholdConsumptionSubsystem;
import com.citystates.simulation.settlement.SettlementId;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/**
 * The first rule in this world that can form a relationship without being told to.
 *
 * <p>Fertility V1 was the first rule that could decide a person <b>exists</b> and Mortality V1 the
 * first that could decide one <b>stops</b>. This is the first that can decide two living people are
 * <b>paired</b>, and its shape follows from one fact the R&amp;D measured before anyone wrote it: a
 * founded world's pairs are initial state, no rule forms any, and the population therefore goes
 * reproductively inert when the founding cohort leaves the fertility window. The last pair in a
 * founded world is gone by year 50 without this rule
 * ([ADR-0051](../../../../../../../docs/adr/0051-pairing-from-a-cause.md) §1).
 *
 * <p><b>It decides, and the canonical transaction mutates.</b> Every pair this rule chooses leaves
 * here as a {@link Persons.PairFormation} handed to {@link Persons#establishSpousesBatch}, which is
 * the one operation in the model that writes a canonical spouse link
 * ([ADR-0052](../../../../../../../docs/adr/0052-batched-canonical-pair-commit.md)). This class never
 * touches a person, a household, a settlement, a count or the history: it holds a {@link Persons} and
 * reads it, and the only method it calls that can change anything is the canonical relationship
 * transaction. So a pair this rule forms is indistinguishable in the world from an operator-typed
 * one, which is the only way "autonomous" can mean anything other than a second kind of pair.
 *
 * <p><b>Why it does not go through the demographic seam.</b> {@code DemographicSeam} exists for
 * <i>demographic identity transitions</i> — a birth, a death — and it carries exactly those two
 * proposals ([ADR-0038](../../../../../../../docs/adr/0038-demographic-seam.md)). A pairing is neither:
 * it allocates no identity, changes no population, and is deliberately a relationship-shaped outcome
 * rather than a {@code DemographicOutcome}
 * ([ADR-0052](../../../../../../../docs/adr/0052-batched-canonical-pair-commit.md) §5). A second seam
 * for relationships would be the generalized infrastructure this era forbids, so this rule commits
 * through the relationship transaction directly — which is what that transaction was built for.
 *
 * <p><b>One pass, in creation order, and one forward match per settlement.</b> There is no
 * settlement-to-people index, no age bucket, no living set, no spouse scan per person and no
 * persistent candidate list. A person is held pending; the next eligible person either completes a
 * candidate with them or replaces them. That is O(pool) with constant work per step, and the
 * exhaustive alternative — every pair in the pool, or every pair in the world — is orders of
 * magnitude more work at a real settlement's size. The costs of the choice are stated rather than
 * hidden: <b>the order is creation order, not a social claim</b>, so a person whose immediate
 * neighbour in creation order is incompatible is passed over even when a later person would have
 * suited; and a candidate whose draw fails is not re-matched inside the same window, so nobody gets a
 * second stochastic opportunity in one year.
 *
 * <p><b>It reads settlement, liveness, age, recorded biology, the recorded pair and the recorded
 * parents, and nothing else.</b> No chunk, no entity, no player, no distance, no loadedness, no food,
 * no occupation, no household — the pool is the settlement and a shared household is
 * <b>neither required nor created</b>. A pair this rule forms may live in two households, which is
 * exactly why it may not be able to conceive: Fertility V1 needs a shared household, nothing here is
 * authorized to create or move one, and co-residence is Campaign B's B2.
 *
 * <p><b>It stores nothing and writes no history.</b> Not a cooldown, not a last-attempt, not a
 * candidate list, not a counter, not a refusal reason. Every piece of state this rule appears to have
 * is derived from the world: a pair exists because a canonical link says so, and the window is the
 * clock's arithmetic. That is what makes a restart harmless — there is no half-written pairing state
 * for a crash to leave behind — and it is why no {@code PairedFormed}-shaped fact appears: whether a
 * pair formation is ever a fact belongs beside the relationship-lifecycle question in B1.4.
 *
 * @see PairingV1Policy for every number, and why each is a model parameter rather than a fact
 * @see Persons#establishSpousesBatch for the one operation that mutates relationship truth
 */
public final class PairingSubsystem implements Subsystem {

    public static final String ID = "pairing";

    /**
     * Registered <b>before fertility</b>, and after household consumption.
     *
     * <p><b>The order decides one thing, and by looking rather than by refusal.</b> This rule commits
     * its own batch inside its own tick rather than through the demographic seam's end-of-tick drain,
     * so where it sits in the list decides whether a pair formed at a shared boundary is visible to
     * fertility at that same boundary. Pairing first means a pair formed during the annual interval is
     * a pair fertility can conceive for thirty days earlier than it otherwise would — and that is the
     * whole difference, because both rules evaluate against the same pre-commit state and the birth
     * still commits at the end of the tick. Mortality stays last exactly as Campaign A froze it: its
     * tie-break is a refusal (a birth is refused by a dead parent), so it must not run before the
     * births it could refuse.
     *
     * <p><b>This shifted the numbers after it by one and nothing else.</b> The demographic chain is
     * now household-consumption → pairing → fertility → mortality; only the relative order is
     * meaningful, it is validated at construction, nothing persisted or measured depends on an
     * absolute value, and the ordering is asserted in {@code PairingV1CompositionTest}.
     */
    public static final int ORDER = HouseholdConsumptionSubsystem.ORDER + 1;

    @Override
    public String id() {
        return ID;
    }

    @Override
    public long intervalTicks() {
        return PairingV1Policy.EVALUATION_WINDOW_TICKS;
    }

    @Override
    public int order() {
        return ORDER;
    }

    @Override
    public void tick(SimulationContext context) {
        Objects.requireNonNull(context, "context");
        // The report is deliberately dropped, for the same reason fertility and mortality drop
        // theirs: an ordinary window forms nothing, and a rule whose normal operation wrote a line
        // per candidate would be the loudest thing in the world for no reader. Tests and
        // diagnostics call `evaluate` and keep it.
        evaluate(context.persons(), context.random(), context.time().tick());
    }

    /**
     * Runs one annual window and reports what it did, committing the pairs it chose.
     *
     * <p>Public because the report is the honest way to ask the question a caller actually has — how
     * many settlements, how many eligible people, how many candidates, how many draws formed, how
     * many pairs the canonical commit took — and because a rule that cannot be asked anything can
     * only be checked by watching a population. It is <b>not</b> a pure read: the pairs it chose are
     * committed through {@link Persons#establishSpousesBatch} before it returns, which is the whole
     * point of the rule. The same call on the same world with the same boundary proposes and commits
     * the same pairs.
     *
     * <p><b>The system's randomness is addressed, never drawn from a sequence.</b> Each candidate's
     * decision is a pure function of the world's persisted seed, the pairing stream, the boundary tick
     * and the pair's own address, so the answer does not depend on the order the pools were visited,
     * on a hash map's iteration order, or on how many candidates came before it — and it is the same
     * answer after a restart.
     *
     * @param persons the world's people, which the canonical commit will change
     * @param random the world's deterministic random source
     * @param boundaryTick the annual boundary this window runs on
     * @return what this window found and chose
     */
    public static Evaluation evaluate(Persons persons, SimulationRandom random, long boundaryTick) {
        return evaluate(persons, random, boundaryTick, PairingV1Policy.PAIRING_HAZARD_NUMERATOR);
    }

    /**
     * The same window with the hazard stated, which is the only thing a caller may vary.
     *
     * <p><b>Package-private, and it has exactly one caller: the rate calibration harness.</b> The
     * frozen hazard had to be selected by running this rule at candidate rates and comparing what
     * each produced, and a harness that copied the policy's constant could only ever confirm the
     * constant it copied — the A4.6 composition-drift defect wearing a different hat, where a
     * measurement keeps reporting a beautiful result for a policy the world no longer has.
     * {@code MeasurePairingRateTest} therefore states the rate it is measuring, and
     * {@code PAIRING_HAZARD_NUMERATOR} names the one it selected; nothing in production passes a
     * second value, and no configuration, no field and no constructor exists to vary it at runtime.
     *
     * @param hazard the rate numerator, in {@link PairingV1Policy#PAIRING_DENOMINATOR}ths per year
     */
    static Evaluation evaluate(Persons persons, SimulationRandom random, long boundaryTick,
            long hazard) {
        Objects.requireNonNull(persons, "persons");
        Objects.requireNonNull(random, "random");

        int visited = 0;
        int eligible = 0;
        int candidates = 0;
        int draws = 0;
        Map<NotEligible, Integer> passedOverByReason = new EnumMap<>(NotEligible.class);
        List<Persons.PairFormation> proposals = new ArrayList<>();

        for (List<Person> pool : livingBySettlement(persons).values()) {
            Person pending = null;
            for (Person person : pool) {
                visited++;
                if (!PairingV1Policy.available(person, persons, boundaryTick)) {
                    continue;
                }
                eligible++;
                if (pending == null) {
                    pending = person;
                    continue;
                }
                Optional<NotEligible> why = PairingV1Policy.whyNotEligible(pending, person, persons,
                        boundaryTick);
                if (why.isPresent()) {
                    passedOverByReason.merge(why.orElseThrow(), 1, Integer::sum);
                    pending = person;
                    continue;
                }
                Candidate candidate = new Candidate(
                        pending.id().value() < person.id().value() ? pending.id() : person.id(),
                        pending.id().value() < person.id().value() ? person.id() : pending.id());
                candidates++;
                // A failed draw consumes both endpoints for this window: the candidate is not
                // re-matched, which is the bounded-cost design and the reason nobody receives more
                // than one stochastic opportunity a year.
                if (PairingV1Policy.forms(random, candidate, boundaryTick, hazard)) {
                    draws++;
                    proposals.add(new Persons.PairFormation(candidate.first(), candidate.second()));
                }
                pending = null;
            }
        }

        // One call, one publication: the canonical transaction judges the whole window in input order
        // and rebuilds the people, their lookup and the derived spouse index once
        // (ADR-0052 §7). Nothing here tries the pairs one at a time.
        List<Persons.PairOutcome> outcomes = persons.establishSpousesBatch(proposals);
        int committed = 0;
        int refused = 0;
        for (Persons.PairOutcome outcome : outcomes) {
            if (outcome.committed()) {
                committed++;
            } else {
                refused++;
            }
        }
        return new Evaluation(boundaryTick, visited, eligible, candidates, draws, committed, refused,
                Map.copyOf(passedOverByReason));
    }

    /**
     * Every living person grouped by settlement, in creation order within each settlement.
     *
     * <p>One pass over the people and one insertion-ordered map, and it is deliberately the whole of
     * the discovery mechanism: no per-settlement index, no living set, no spatial structure. The
     * map's iteration order is the order settlements are first seen in the creation-ordered people,
     * so the pools — and therefore the candidates and the committed pairs — come out in the same order
     * on every JVM, in this process and any other, before or after a restart. Nothing here is iterated
     * from a hash map.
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
     * What one annual window found and chose.
     *
     * <p><b>Not persisted, and not operator output.</b> It is the answer to "why did nobody pair this
     * year", which is the first question anyone asks of a rule that forms relationships, and it is
     * computed on demand and dropped: an ordinary year forms nothing and would say so every twelve
     * windows, which is not a fact about the world and does not belong in its history.
     * {@code passedOverByReason} counts the moment a candidate was declined, so a person declined and
     * then re-pending is counted once — a distribution here is a debugging aid and not a measurement
     * of anything.
     *
     * @param boundaryTick the annual boundary this window ran on
     * @param visited every living person the pass looked at, across every settlement
     * @param eligible people who could be half of a pair at all — living, unpaired, dated, adult
     * @param candidates compatible adjacencies the forward pass found in creation order
     * @param draws candidates whose addressed draw formed a pair
     * @param committed pairs the canonical transaction accepted
     * @param refused pairs the canonical transaction refused — a conflict with state, not a defect
     * @param passedOverByReason why a pending person and their neighbour did not become a candidate
     */
    public record Evaluation(long boundaryTick, int visited, int eligible, int candidates, int draws,
            int committed, int refused, Map<NotEligible, Integer> passedOverByReason) {

        public Evaluation {
            Objects.requireNonNull(passedOverByReason, "passedOverByReason");
        }

        /** Whether the window committed anything at all, which the common case is not. */
        public boolean formedAnyPair() {
            return committed > 0;
        }

        /** How many adjacencies were declined for one reason. */
        public int passedOverFor(NotEligible reason) {
            return passedOverByReason.getOrDefault(Objects.requireNonNull(reason, "reason"), 0);
        }
    }
}
