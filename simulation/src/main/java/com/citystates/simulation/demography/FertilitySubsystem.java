package com.citystates.simulation.demography;

import com.citystates.simulation.SimulationContext;
import com.citystates.simulation.Subsystem;
import com.citystates.simulation.demography.FertilityV1Policy.NotEligible;
import com.citystates.simulation.household.Household;
import com.citystates.simulation.household.HouseholdId;
import com.citystates.simulation.person.BiologicalSex;
import com.citystates.simulation.person.PairingSubsystem;
import com.citystates.simulation.person.Person;
import com.citystates.simulation.person.PersonId;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalLong;

/**
 * The first rule in this world that creates people without being told to.
 *
 * <p>Everything else that ticks here moves state that already exists. This one can decide that a
 * child exists, which makes it the first place the simulation's own behaviour has an effect on who
 * the world contains — and therefore the first place the world's determinism, its cadence contract
 * and its "no physical-world input" law are load-bearing for a demographic outcome rather than for a
 * cosmetic one.
 *
 * <p><b>It proposes; it never creates.</b> Every birth leaves here as a
 * {@link DemographicTransition.Birth} handed to {@link DemographicSeam#propose}, which records a
 * decision and changes nothing. The canonical birth transaction commits it at the end of the tick,
 * through the batched window A4.5 built, so an autonomous child is a real {@code Person} with a real
 * id, real parents, a real household membership, a real settlement count and one real
 * {@code PersonBorn} fact — indistinguishable in the world from an operator-typed birth, which is
 * the only way "autonomous" can mean anything other than a second kind of person. This class holds no
 * {@code Persons}, no {@code Settlements}, no {@code Households} and no {@code WorldHistory}, and
 * could not write to any of them if it wanted to.
 *
 * <p><b>One pass, in creation order, over the people.</b> There is no fertility index, no
 * settlement-to-people map, no age bucket, no cohort and no persistent candidate list. A4.1 measured
 * that shape against two alternatives at the target scale and it was never slower than either, so the
 * rule pays for the population rather than for the few subjects it is about — and pays it once per
 * thirty days rather than once per day. The map the pass builds is <b>lookup-only</b>: it is read by
 * key and never iterated, so a hash map's per-JVM ordering cannot reach an outcome.
 *
 * <p><b>It asks the policy, it does not contain the policy.</b> Every decision is
 * {@link FertilityV1Policy}'s, and every number is that class's. The traversal here is a performance
 * shape; the predicate there is the rule, and a future pass that visits the population differently
 * cannot quietly change what counts as eligible.
 *
 * <p><b>It stores nothing.</b> Not a cooldown, not a last-attempt, not a candidate list, not a
 * counter, not a refusal reason. Every piece of state this rule appears to have is derived from the
 * world: the most recent child comes from the parent links the birth transaction wrote, and the
 * window itself is the clock's arithmetic. That is what makes a restart harmless — there is no
 * half-written fertility state for a crash to leave behind, and re-running a window that already ran
 * cannot double-birth a pair, because the child it produced is the evidence that blocks the next
 * draw.
 *
 * <p><b>It asks for nothing about the physical world.</b> No chunk, no entity, no player, no distance.
 * The seam it is handed has no way to express any of those, and a world produces the same children
 * whether or not anybody is watching.
 *
 * @see FertilityV1Policy for every number, and why each is a model parameter rather than a fact
 * @see DemographicSeam for what a rule may read and the one thing it may do
 * @code docs/adr/0043-fertility-v1-policy.md
 */
public final class FertilitySubsystem implements Subsystem {

    public static final String ID = "fertility";

    /**
     * Registered after every other subsystem.
     *
     * <p><b>Stated plainly: fertility requires no ordering relative to anything.</b> It reads people
     * and households, and the only subsystems that write either are food production and household
     * consumption, which fertility must not read anyway — Campaign C owns scarcity consequences and
     * Campaign D owns labour, and coupling to either here would be a different campaign arriving
     * early. Its proposals are not committed until after every subsystem has run, so no sibling can
     * ever observe a half-applied window.
     *
     * <p>The number exists for one reason, and the reason is the world's check rather than this
     * rule: {@code WorldSimulation} refuses to construct a world whose registered subsystems are not
     * in non-decreasing order, so a rule with no ordering requirement still has to be given a number
     * that lets it sit in the list it is registered in. It is the same arithmetic
     * {@code HouseholdConsumptionSubsystem} does, one step further along.
     *
     * <p><b>Pairing V1 was inserted immediately before this rule, and that moved this number by one
     * without changing any relationship it had.</b> The reason is stated there and not here: pairing
     * commits inside its own tick, so its position decides whether a pair formed at a shared boundary
     * is visible to this rule at that same boundary, and the chain is now household-consumption →
     * pairing → fertility → mortality. Only the relative order is meaningful and it is checked at
     * construction; nothing persisted and nothing measured depends on the absolute value. See
     * {@code docs/adr/0053-pairing-v1-policy.md}.
     */
    public static final int ORDER = PairingSubsystem.ORDER + 1;

    @Override
    public String id() {
        return ID;
    }

    @Override
    public long intervalTicks() {
        return FertilityV1Policy.EVALUATION_WINDOW_TICKS;
    }

    @Override
    public int order() {
        return ORDER;
    }

    @Override
    public void tick(SimulationContext context) {
        Objects.requireNonNull(context, "context");
        // The report is deliberately dropped. A window is not an event, an ordinary window produces
        // nothing, and a rule whose normal operation wrote a line per pair would be the loudest
        // thing in the world for no reader. Tests and diagnostics call `evaluate` and keep it.
        evaluate(context.demography());
    }

    /**
     * Runs one window and reports what it did, changing nothing but the seam's proposal buffer.
     *
     * <p>Public because the report is the honest way to ask the question a caller actually has — how
     * many pairs, how many eligible, why the rest were not, how many draws conceived — and because a
     * rule that cannot be asked anything is a rule that can only be checked by watching a population
     * grow. It is a pure read plus a proposal: the same call on the same world proposes the same
     * children in the same order, and the seam is the only thing it can have touched.
     *
     * @param seam the seam to observe and propose through
     * @return what this window found and decided
     */
    public static Evaluation evaluate(DemographicSeam seam) {
        Objects.requireNonNull(seam, "seam");
        // The seam's draw is addressed by the context's current tick, which is the boundary this
        // window runs on. Reading it from the seam rather than taking it as an argument is what keeps
        // those two from ever disagreeing.
        long windowTick = seam.time().tick();
        Map<NotEligible, Integer> byReason = new EnumMap<>(NotEligible.class);

        int pairs = 0;
        int eligible = 0;
        int drawFailures = 0;
        int proposed = 0;

        for (Pair pair : findPairs(seam)) {
            pairs++;
            Optional<Person> partner = seam.person(pair.partner());
            if (partner.isEmpty()) {
                // Unreachable in a world the model accepted: `Persons.validateKinship` refuses a
                // spouse link naming nobody, on construction and on load alike. Counted rather than
                // thrown so that one bad record cannot take every other pair's window down with it.
                count(byReason, NotEligible.AGE_UNKNOWN);
                continue;
            }
            Optional<HouseholdId> shared = sharedHousehold(seam, pair);
            OptionalLong latestChild = latestChildTick(pair, seam, windowTick);
            Optional<FertilityV1Policy.NotEligible> why = FertilityV1Policy.whyNotEligible(windowTick,
                    pair.owner(), partner.orElseThrow(), shared, latestChild);
            if (why.isPresent()) {
                count(byReason, why.orElseThrow());
                continue;
            }
            eligible++;

            // One draw per pair per window, addressed by the pair alone. The pair is visited once
            // because only the canonical owner carries the link, so a pair cannot be asked twice in
            // one window by construction rather than by a guard.
            long conceived = seam.draw(FertilityV1Policy.BASE_HAZARD_DENOMINATOR,
                    FertilityV1Policy.FERTILITY_STREAM, pair.owner().id().value());
            if (conceived >= FertilityV1Policy.BASE_HAZARD_NUMERATOR) {
                drawFailures++;
                count(byReason, NotEligible.DRAW_FAILED);
                continue;
            }

            // A second draw on a second stream, because a draw is a pure function of its coordinates
            // and one stream asked two questions returns one answer. It is addressed by the pair and
            // the window like the first, never by the newborn — whose id does not exist yet, and
            // which a caller therefore cannot address and a rule must not pretend to.
            long sexDraw = seam.draw(FertilityV1Policy.SEX_OUTCOMES,
                    FertilityV1Policy.NEWBORN_SEX_STREAM, pair.owner().id().value());
            BiologicalSex newbornBiology = FertilityV1Policy.newbornBiologyFor(sexDraw);

            // No name. A fertility rule knows that two people had a child; it does not know what
            // anybody is called, and a manufactured name would be a cultural claim the model has no
            // basis for. The child is born with an unknown human name, which the model can state
            // truthfully and which ADR-0041 made representable.
            seam.propose(new DemographicTransition.Birth(Optional.empty(), Optional.of(newbornBiology),
                    pair.owner().id(), pair.partner(), shared.orElseThrow()));
            proposed++;
        }
        if (pairs == 0) {
            byReason.putIfAbsent(NotEligible.NO_OPPORTUNITY, 1);
        }
        return new Evaluation(windowTick, pairs, eligible, drawFailures, proposed, Map.copyOf(byReason));
    }

    /**
     * One ordered walk of the people, producing the window's pairs and its spacing evidence together.
     *
     * <p>Both come from the same traversal because they are the same population: a pair's most recent
     * child is a person in the middle of this list, and asking for it afterwards with
     * {@code childrenOf} would scan the whole world once per pair and make the window quadratic in
     * the population. Aggregating here costs one lookup and one merge per two-parented person.
     *
     * <p><b>A pair is represented exactly once, by the endpoint that carries the link.</b> The spouse
     * relation is stored on one endpoint and the model refuses to build a person whose canonical
     * spouse is not a <i>higher</i> id, so the link is on the lower endpoint by construction and not
     * by convention — on the load path as much as on the establishment path. Carrying the link is
     * therefore already the definition of being the pair's owner, and comparing ids to find the lower
     * endpoint would be redundant arithmetic re-deriving something the record has already decided.
     *
     * <p><b>The order is creation order, and it is the only order.</b> The list is the world's own
     * ordered identity list, so the candidates come out in the same order on every JVM, in this
     * process and any other, before or after a restart. Nothing here is iterated from a hash map.
     */
    private static List<Pair> findPairs(DemographicSeam seam) {
        List<Person> people = seam.people();
        Map<PairKey, Long> latestChildByPair = new HashMap<>();
        List<Pair> pairs = new ArrayList<>();
        for (Person person : people) {
            List<PersonId> parents = person.parents();
            if (parents.size() == 2 && person.birthAt().isPresent()) {
                PairKey key = PairKey.of(parents.get(0), parents.get(1));
                // Lookup-only from here on. Nothing iterates this map, so its ordering is irrelevant
                // by construction rather than by convention.
                latestChildByPair.merge(key, person.birthAt().orElseThrow().tick(), Math::max);
            }
            person.canonicalSpouse().ifPresent(partnerId ->
                    pairs.add(new Pair(person, latestChildByPair, partnerId)));
        }
        return pairs;
    }

    /**
     * The household both endpoints belong to, or empty when they share none or either is in none.
     *
     * <p>Two member-index lookups, not a household walk. Sharing a household is a <i>hard</i>
     * condition rather than a preference because it is what makes the birth's household a fact of
     * the rule instead of a coin flip between two homes — and a pair living apart is a household
     * question, which belongs to the campaign that owns household formation and splitting.
     */
    private static Optional<HouseholdId> sharedHousehold(DemographicSeam seam, Pair pair) {
        Optional<Household> ownerHome = seam.householdOf(pair.owner().id());
        if (ownerHome.isEmpty()) {
            return Optional.empty();
        }
        Optional<Household> partnerHome = seam.householdOf(pair.partner());
        if (partnerHome.isEmpty() || !partnerHome.orElseThrow().id().equals(ownerHome.orElseThrow().id())) {
            return Optional.empty();
        }
        return Optional.of(ownerHome.orElseThrow().id());
    }

    /**
     * When the pair's most recently born child was born, or empty when it has no child.
     *
     * <p>Aggregated during the pass over every two-parented person rather than asked of any one
     * pair, and keyed on the pair's two ids in a fixed order, so the answer does not depend on which
     * parent a birth proposal happened to list first.
     */
    private static OptionalLong latestChildTick(Pair pair, DemographicSeam seam, long windowTick) {
        Long latest = pair.latestChildByPair().get(PairKey.of(pair.owner().id(), pair.partner()));
        if (latest == null) {
            return OptionalLong.empty();
        }
        return OptionalLong.of(latest);
    }

    private static void count(Map<NotEligible, Integer> byReason, NotEligible reason) {
        byReason.merge(reason, 1, Integer::sum);
    }

    /**
     * One canonical pair, as the pass found it: the owner, the endpoint the owner's link names, and
     * the spacing evidence for the two of them.
     *
     * <p>Carrying the map rather than the resolved tick is a deliberate shape: the aggregation is not
     * complete until the walk has finished, so a pair found early cannot be judged early, and
     * deferring the lookup is what lets one pass produce both.
     */
    private record Pair(Person owner, Map<PairKey, Long> latestChildByPair, PersonId partner) {
    }

    /**
     * A pair's stable identity, independent of the order its two ids are written down in.
     *
     * <p>A birth transaction records parents in the order the proposal named them, and the rule
     * proposes them in owner-then-partner order, so the two orders do not have to agree. Sorting the
     * two values makes one key per pair either way round.
     */
    private record PairKey(long lower, long higher) {

        static PairKey of(PersonId first, PersonId second) {
            return first.value() < second.value()
                    ? new PairKey(first.value(), second.value())
                    : new PairKey(second.value(), first.value());
        }
    }

    /**
     * What one window found and decided.
     *
     * <p><b>Not persisted, and not operator output.</b> It is the answer to "why did this pair not have
     * a child", which is the first question anyone asks of a rule that invents people, and it is
     * computed on demand and dropped: an ordinary window produces no births and would say so every
     * thirty days, which is not a fact about the world and does not belong in its history. Counts are
     * why the rule was not eligible, and a pair that is not eligible for four reasons is counted
     * under the first, in the order the policy checks them — so a distribution here is a debugging
     * aid and not a measurement of anything.
     *
     * @param windowTick the boundary this window ran on, and the tick every proposed child would be
     *     born at
     * @param pairs canonical pairs found, each exactly once
     * @param eligible pairs that cleared every hard condition
     * @param drawFailures eligible pairs whose draw did not conceive — the ordinary outcome
     * @param proposed births proposed to the seam, which is a decision and not yet a child
     * @param ineligibleByReason why each pair was skipped, keyed by the policy's own reasons
     */
    public record Evaluation(long windowTick, int pairs, int eligible, int drawFailures, int proposed,
            Map<NotEligible, Integer> ineligibleByReason) {

        /** A pair that was skipped, in total, whatever the reason. */
        public int ineligible() {
            return pairs - eligible;
        }

        /** Whether the window proposed anything at all, which is the common case being false. */
        public boolean proposedAnyBirth() {
            return proposed > 0;
        }

        /**
         * The number of pairs skipped for one reason.
         *
         * @param reason why a pair was skipped
         * @return the count, or zero when no pair was skipped for that reason
         */
        public int skippedFor(NotEligible reason) {
            return ineligibleByReason.getOrDefault(Objects.requireNonNull(reason, "reason"), 0);
        }
    }
}
