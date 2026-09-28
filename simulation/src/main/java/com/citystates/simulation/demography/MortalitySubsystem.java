package com.citystates.simulation.demography;

import com.citystates.simulation.SimulationContext;
import com.citystates.simulation.SimulationTime;
import com.citystates.simulation.Subsystem;
import com.citystates.simulation.demography.MortalityV1Policy.Band;
import com.citystates.simulation.demography.MortalityV1Policy.NotSelected;
import com.citystates.simulation.person.HumanTime;
import com.citystates.simulation.person.Person;
import com.citystates.simulation.person.PersonId;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/**
 * The first rule in this world that can end a person without being told to.
 *
 * <p>Fertility was the first rule that could decide a person <b>exists</b>. This is the first that can
 * decide a person <b>stops</b>, and that is a different kind of power: a mistake in a rule that adds
 * people leaves a child nobody claimed, while a mistake in a rule that removes them destroys a record
 * the model exists to keep. So the shape here is the same law fertility follows, applied to a removal
 * and stated rather than assumed.
 *
 * <p><b>It proposes; it never kills.</b> Every death leaves here as a
 * {@link DemographicTransition.Death} handed to {@link DemographicSeam#propose}, which records a
 * decision and changes nothing. The A3 seam commits it at the end of the tick through the batched
 * window A5.2 built, so an autonomous death is the same canonical terminal transition an
 * operator-typed one produces — one dead record, one settlement decrement, one cause-less
 * {@code PersonDied} fact, and no household, spouse or parent link touched. This class holds no
 * {@code Persons}, no {@code Settlements}, no {@code Households} and no {@code WorldHistory}, and
 * could not write to any of them if it wanted to.
 *
 * <p><b>It runs after fertility, and that order is a decision rather than an accident.</b> Both rules
 * are due on the same thirty-day boundary, both evaluate against the same pre-commit state, and the
 * seam drains proposals only after every subsystem has run. The order therefore decides exactly one
 * thing, and it decides it <b>by refusal</b>: {@code birthPerson} refuses a dead parent. Mortality
 * first would mean a birth in the same window is refused because a parent died, silently losing a
 * child to a tie-break. Mortality second means the birth commits while the parent is alive and the
 * death follows — "a child was born and a parent died in these thirty days", which is a true statement
 * about a coarse interval rather than a lost birth nobody can diagnose. The limitation is stated
 * rather than solved: a person can become a parent and die in the same window, which V1 accepts
 * because it has no pregnancy or event-time model.
 *
 * <p><b>One pass, in creation order, over the people.</b> There is no age index, no mortality bucket,
 * no living-person index, no cohort and no persistent candidate list. A5.1 measured a full read pass
 * at 23–50 ms for a million identities, which once per thirty days is not a hot path, and a persistent
 * index would be a second structure maintained on every birth and every death forever. Existence is
 * cheap; attention is expensive.
 *
 * <p><b>It reads age and liveness, and nothing else about a person.</b> Not their name, not their
 * biological classification, not their household, spouse, children or occupation, not their
 * settlement's food, resources or capacity. A background hazard abstracts over illness, infection,
 * accident, frailty and exposure — none of which this model simulates — and every one of those is a
 * system that will eventually produce canonical deaths itself. Background mortality is the residual,
 * not the explanation, and a rule that reached for a modifier it cannot model would be fake precision
 * imported through the back door.
 *
 * <p><b>It stores nothing.</b> Not a cooldown, not a last-attempt, not a candidate list, not a
 * counter, not a refusal reason, not a band. Every piece of state this rule appears to have is derived
 * from the world: whether somebody is alive is on their record, and the window is the clock's
 * arithmetic. A restart is therefore harmless, and re-running a window that already ran cannot kill
 * anybody twice, because the dead person is the evidence that blocks the next draw.
 *
 * <p><b>It asks for nothing about the physical world.</b> No chunk, no entity, no player, no
 * distance. The seam it is handed has no way to express any of those, and a world produces the same
 * deaths whether or not anybody is watching.
 *
 * @see MortalityV1Policy for every number, and why each is a model parameter rather than a fact
 * @see DemographicSeam for what a rule may read and the one thing it may do
 * @code docs/adr/0044-mortality-v1-research.md
 */
public final class MortalitySubsystem implements Subsystem {

    public static final String ID = "mortality";

    /**
     * Registered after fertility, which is the whole reason this number exists.
     *
     * <p>See the class note: the tie-break is a refusal, and a birth silently refused by a sibling
     * subsystem's ordering is a worse failure than a parent and child sharing a coarse thirty-day
     * window. This is a <b>V1 deterministic tie-break, not a claim about exact chronology</b> — the
     * window is a bucket, and the honest reading of it is "this happened sometime in these thirty
     * days", not "these two things happened in this order". A pregnancy model or an event-time
     * scheduler would have to revisit it with evidence; ADR-0044 §9 authorises neither.
     */
    public static final int ORDER = FertilitySubsystem.ORDER + 1;

    @Override
    public String id() {
        return ID;
    }

    @Override
    public long intervalTicks() {
        return MortalityV1Policy.EVALUATION_WINDOW_TICKS;
    }

    @Override
    public int order() {
        return ORDER;
    }

    @Override
    public void tick(SimulationContext context) {
        Objects.requireNonNull(context, "context");
        // The report is dropped, for the same reason fertility drops its own: a window is not an
        // event, an ordinary window kills nobody, and a rule whose normal operation wrote a line per
        // person would be the loudest thing in the world for no reader.
        evaluate(context.demography());
    }

    /**
     * Runs one window and reports what it did, changing nothing but the seam's proposal buffer.
     *
     * <p>Public because the report is the honest way to ask the question a caller actually has — how
     * many people, how many were living, how many dated, which bands, how many draws failed, how many
     * deaths were proposed — and because a rule that cannot be asked anything is a rule that can only
     * be checked by watching a population shrink. It is a pure read plus a proposal: the same call on
     * the same world proposes the same deaths in the same order, and the seam is the only thing it
     * can have touched.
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
        Map<NotSelected, Integer> byReason = new EnumMap<>(NotSelected.class);
        Map<Band, Integer> byBand = new EnumMap<>(Band.class);
        List<PersonId> proposedIds = new ArrayList<>();

        int people = 0;
        int living = 0;
        int dated = 0;
        int drawFailures = 0;

        for (Person person : seam.people()) {
            people++;
            if (!person.alive()) {
                // A dead person is not offered a draw at all. This is not an optimisation: the seam's
                // draw is a pure function of coordinates, so a dead person would answer the same way
                // forever and the canonical transaction would refuse it as a repeat. Skipping is what
                // makes "at most one opportunity per person per window" true by construction rather
                // than by a guard.
                count(byReason, NotSelected.ALREADY_DEAD);
                continue;
            }
            living++;

            // The age is read through HumanTime, in whole completed years, and an unknown birth stays
            // unknown. It is never rounded, estimated or inferred from a spouse link, a parenthood, an
            // occupation, a household, a name or a biological classification — `bandFor` returns the
            // fallback band for an empty age and nothing else looks at the person.
            Optional<Long> completedYears = completedYearsOf(person, windowTick);
            if (completedYears.isPresent()) {
                dated++;
            }
            Band band = MortalityV1Policy.bandFor(completedYears);
            byBand.merge(band, 1, Integer::sum);

            // One draw per person per window, addressed by the person alone plus the boundary the
            // seam supplies. Nothing about the traversal reached the address: no ordinal, no position,
            // no cursor, and no counter of anybody who has already drawn. Walking the population
            // forwards, backwards or in a different order produces the same decision for the same
            // person, which is the property a restart and a replay both depend on.
            long drawn = seam.draw(MortalityV1Policy.HAZARD_DENOMINATOR,
                    MortalityV1Policy.MORTALITY_STREAM, person.id().value());
            count(byReason, NotSelected.DRAW_OFFERED);
            if (drawn >= MortalityV1Policy.perWindowHazardPpm(person, completedYears)) {
                drawFailures++;
                count(byReason, NotSelected.DRAW_FAILED);
                continue;
            }

            seam.propose(new DemographicTransition.Death(person.id()));
            proposedIds.add(person.id());
        }
        return new Evaluation(windowTick, people, living, dated, drawFailures, proposedIds.size(),
                Map.copyOf(byReason), Map.copyOf(byBand), List.copyOf(proposedIds));
    }

    /**
     * A person's whole completed years at this boundary, or empty when the model cannot date them.
     *
     * <p>Read from the same arithmetic {@code WorldSimulation.ageAt} and {@code LifeStage} use, so
     * there is one definition of a year and one definition of an age in the model and a mortality
     * band boundary cannot disagree with a life stage because they were computed differently.
     */
    private static Optional<Long> completedYearsOf(Person person, long windowTick) {
        return person.birthAt().map(birth -> {
            long ticks = windowTick - birth.tick();
            if (ticks < 0L) {
                throw new IllegalStateException("person " + person.id().value()
                        + " was born at tick " + birth.tick() + ", after the boundary " + windowTick
                        + " at which mortality is being evaluated; the model refuses that record on"
                        + " construction, so reaching this is a broken world rather than a policy"
                        + " decision");
            }
            return ticks / SimulationTime.TICKS_PER_DAY / HumanTime.DAYS_PER_YEAR;
        });
    }

    private static void count(Map<NotSelected, Integer> byReason, NotSelected reason) {
        byReason.merge(reason, 1, Integer::sum);
    }

    /**
     * What one window found and decided.
     *
     * <p><b>Not persisted, and not operator output.</b> It is the answer to "why did this person not
     * die" and "how much of this population did the rule actually see", computed on demand and
     * dropped. An ordinary window proposes nothing and would say so every thirty days, which is not a
     * fact about the world and does not belong in its history. The band distribution is a debugging
     * aid, not a measurement: it counts who was <i>offered</i> a draw at which hazard, which is not
     * the same question as how many died at each age.
     *
     * @param windowTick the boundary this window ran on, and the tick every proposed death would be
     *     dated at
     * @param people every identity the world holds, living and dead
     * @param living the ones offered an opportunity, which is the only subset a hazard applies to
     * @param dated how many of the living the model can date, and therefore how many it evaluated
     *     against the age curve rather than the fallback
     * @param drawFailures living people whose draw did not select them — the ordinary outcome
     * @param proposed deaths proposed to the seam, which is a decision and not yet a death
     * @param notSelectedByReason how many people were passed over, keyed by the policy's own reasons
     * @param livingByBand how many living people each band covers, which is the shape of the
     *     population's risk rather than its mortality
     * @param proposedIds who was selected, in creation order — the same order the proposals were
     *     handed to the seam, and therefore the same order the seam will commit them in
     */
    public record Evaluation(long windowTick, int people, int living, int dated, int drawFailures,
            int proposed, Map<NotSelected, Integer> notSelectedByReason,
            Map<Band, Integer> livingByBand, List<PersonId> proposedIds) {

        /** People the model could not date, and so faced the fallback hazard rather than the curve. */
        public int undated() {
            return living - dated;
        }

        /** Whether the window proposed anything at all. */
        public boolean proposedAnyDeath() {
            return proposed > 0;
        }

        /**
         * The number of people passed over for one reason.
         *
         * @param reason why a person was passed over
         * @return the count, or zero when nobody was passed over for that reason
         */
        public int passedOverFor(NotSelected reason) {
            return notSelectedByReason.getOrDefault(Objects.requireNonNull(reason, "reason"), 0);
        }

        /**
         * How many living people a band covers.
         *
         * @param band the band
         * @return the count, or zero when nobody in the world is in that band
         */
        public int livingIn(Band band) {
            return livingByBand.getOrDefault(Objects.requireNonNull(band, "band"), 0);
        }

        /**
         * Every band the world contains somebody in, in declaration order.
         *
         * <p>Iteration over the enum rather than over a map, so a caller that reports them cannot
         * inherit a hash order and present it as a population.
         */
        public List<Band> bandsPresent() {
            return Arrays.stream(Band.values())
                    .filter(band -> livingByBand.getOrDefault(band, 0) > 0)
                    .toList();
        }
    }
}
