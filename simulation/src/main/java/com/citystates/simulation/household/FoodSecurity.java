package com.citystates.simulation.household;

import java.util.Objects;
import java.util.Optional;

/**
 * What a household's most recent daily food allocation was, how long it has now been short, and how
 * much it has gone without across the days of the shortage it is currently in.
 *
 * <p>Persistent, household-owned, canonical state — and the record is deliberately <b>not</b> a
 * health state. It is a memory of food-security <i>experience</i> and nothing more. Nothing in the
 * model reads this to change a person's life: a household here at {@code NONE} for a hundred
 * consecutive days is in no worse a position than one that was fully supplied yesterday, and the
 * model does not pretend otherwise. What follows from a shortage is a decision about people that has
 * not been made yet, and this type exists so that the decision can be made against a number instead
 * of a guess.
 *
 * <h2>What {@code consecutiveShortageDays} means</h2>
 *
 * <p>It means exactly: <b>consecutive logical days in which this household's allocated FOOD was less
 * than its modelled demand</b>. That is the whole definition, and it is deliberately narrow.
 *
 * <p>It does <b>not</b> mean days without any food, malnutrition duration, starvation duration, a
 * calorie deficit, health damage, or any accumulated nutritional debt. A {@code PARTIAL} day and a
 * {@code NONE} day both extend the streak, because both are days on which the household received less
 * than it asked for; their severity stays distinguishable through the persisted
 * {@code demand}/{@code allocated} pair, which is what the streak deliberately does not try to
 * compress. And a household that wants nothing — no living members — is <i>not</i> starving, so a
 * zero-demand day resets the streak rather than extending it.
 *
 * <h2>What the shortage episode is</h2>
 *
 * <p>The <b>currently active</b> shortage episode: the run of consecutive shortage days the streak is
 * counting, and not any episode before it. Two cumulative integers describe it.
 *
 * <ul>
 * <li>{@code ShortageEpisode.demand} — total modelled FOOD demand across the household's current
 * consecutive shortage days.
 * <li>{@code ShortageEpisode.allocated} — total FOOD allocated to that household across those same
 * days.
 * </ul>
 *
 * <p>Neither means calories, meals, weight loss, nutritional reserves, health damage, starvation, or
 * a probability of mortality. The model is recording <i>what happened</i>, not yet deciding what it
 * did to anyone.
 *
 * <p>Both totals are stored rather than their difference, and that is the point of the type. Two
 * episodes can each be ten units short — a household of two receiving one a day for ten days, and a
 * household of twenty receiving nineteen — and they are not remotely the same event: one household
 * ate half of everything, the other missed a twentieth. Keeping both sums preserves enough for a
 * later system to decide whether depth or duration matters <i>without rewriting history</i> when it
 * decides. A single accumulated shortfall could not answer that, and would have to be thrown away
 * and recomputed from data nobody kept.
 *
 * <p>A completed episode is <b>not</b> kept. There is no archive of previous episodes, and this state
 * deliberately describes the current unresolved one rather than a lifetime total, because a lifetime
 * total is a claim about the household's whole history and nothing here is entitled to make one.
 *
 * <h2>What is stored and what is derived</h2>
 *
 * <p>Stored: {@code lastDay} and {@code shortageEpisode} as <i>optional</i> pairs of whole units, and
 * the streak as a whole number of days. Derived, never stored: both shortfalls, the
 * {@link Fulfillment} label, and the fulfillment ratio. There is no percentage, no floating point and
 * no stored label anywhere in the type, because each of those can be recomputed from integers and a
 * stored copy is a second thing that can disagree.
 *
 * <h2>Why both pairs are optional, and what an empty episode means</h2>
 *
 * <p>Two different facts are both "no episode totals", and the streak is what tells them apart:
 *
 * <ul>
 * <li>streak {@code 0} and an empty episode — there is no shortage happening at all.
 * <li>streak above zero and an empty episode — a shortage <b>is</b> happening, but how severe it has
 * been cumulatively is <b>not known</b>.
 * </ul>
 *
 * <p>That second case is not a hypothetical. It is what a household loaded from a save file written
 * before this state existed actually is: the old file recorded the streak and the last day, and the
 * cumulative demand and allocation of the earlier days are not derivable from those. Multiplying the
 * last day by the streak would be the tempting repair and it is a lie — a household's demand changes
 * as people are born and die, so a file that stored {@code lastDay 4/6} with a streak of 9 would
 * claim an episode total of 36/54 that nine days of varying membership very likely never was. So the
 * totals stay absent, the known streak and known last day are kept, further shortage days extend the
 * streak without pretending the older portion is accounted for, and the totals become knowable again
 * only after a day that ends the episode.
 *
 * <p>Because the two are told apart by the streak rather than by a flag, there is no boolean to
 * disagree with the numbers, and no combination of stored fields that means two things at once.
 */
public record FoodSecurity(Optional<DailyAllocation> lastDay, long consecutiveShortageDays,
        Optional<ShortageEpisode> shortageEpisode) {

    /**
     * A household that has never completed a daily food allocation, and so has no streak and no
     * episode.
     */
    public static final FoodSecurity UNOBSERVED =
            new FoodSecurity(Optional.empty(), 0L, Optional.empty());

    public FoodSecurity {
        Objects.requireNonNull(lastDay, "lastDay");
        Objects.requireNonNull(shortageEpisode, "shortageEpisode");
        if (consecutiveShortageDays < 0L) {
            throw new IllegalArgumentException(
                    "consecutive shortage days must not be negative but was " + consecutiveShortageDays);
        }
        // The streak counts *consecutive* shortage days ending at the most recent day, so a nonzero
        // streak and a fully supplied most recent day contradict each other. Refusing here rather
        // than trusting the writer is what makes a hand-edited or corrupt save file fail loudly at
        // load instead of quietly inventing a hunger history nobody recorded.
        if (consecutiveShortageDays > 0L && lastDay.isEmpty()) {
            throw new IllegalArgumentException("a shortage streak of " + consecutiveShortageDays
                    + " day(s) cannot exist with no daily observation to end it on");
        }
        lastDay.ifPresent(day -> {
            if (day.allocated() == day.demand() && consecutiveShortageDays > 0L) {
                throw new IllegalArgumentException("a shortage streak of " + consecutiveShortageDays
                        + " day(s) cannot end on a day that was fully supplied: " + day.demand()
                        + " demanded and " + day.allocated() + " allocated");
            }
        });
        // The episode describes the run of days the streak is counting, so it exists exactly when the
        // streak does. A recorded episode beside a zero streak would be a shortage nobody is having.
        if (consecutiveShortageDays == 0L && shortageEpisode.isPresent()) {
            throw new IllegalArgumentException("a shortage episode of " + shortageEpisode.orElseThrow()
                    + " cannot exist with no shortage streak: an ended episode is not kept");
        }
    }

    /**
     * One household's <i>current</i> shortage episode, in whole logical food units.
     *
     * <p>A record rather than two fields on {@code FoodSecurity} so that "the cumulative severity is
     * known" and "the cumulative severity" are one question with one answer, and a half-recorded
     * episode cannot exist.
     *
     * @param demand total modelled FOOD demand across the current consecutive shortage days
     * @param allocated total FOOD allocated to the household across those same days
     */
    public record ShortageEpisode(long demand, long allocated) {

        public ShortageEpisode {
            if (demand < 0L) {
                throw new IllegalArgumentException(
                        "a shortage episode's demand must not be negative but was " + demand);
            }
            if (allocated < 0L) {
                throw new IllegalArgumentException(
                        "a shortage episode's allocation must not be negative but was " + allocated);
            }
            // Every day of an active episode was a shortage day, so the running total is strictly
            // short: summing strict inequalities over at least one day keeps the sum strict. An
            // episode that met its own demand describes days the streak would never have counted.
            if (allocated >= demand) {
                throw new IllegalArgumentException("a shortage episode was allocated " + allocated
                        + " against a demand of " + demand
                        + ", but every day of an active episode must itself have been short");
            }
        }

        /** What the household has gone without across the episode, derived and never stored. */
        public long shortfall() {
            return demand - allocated;
        }

        /**
         * The share of its demand the episode supplied, for diagnostic formatting only.
         *
         * <p>Deliberately a derived double and never a stored one. A ratio computed from two exact
         * integers cannot disagree with them, and nothing in the model branches on it — the only
         * caller is the command that prints it.
         */
        public double fulfillmentRatio() {
            return (double) allocated / (double) demand;
        }
    }

    /**
     * One household's most recently completed daily allocation, in whole logical food units.
     *
     * <p>A record rather than two fields on {@code FoodSecurity} so that "has an observation" and
     * "the observation" are one question with one answer, and a half-written pair cannot exist.
     *
     * @param demand what the household asked for, one unit per living member; never negative
     * @param allocated what it received, never negative and never more than it asked for
     */
    public record DailyAllocation(long demand, long allocated) {

        public DailyAllocation {
            if (demand < 0L) {
                throw new IllegalArgumentException(
                        "a day's demand must not be negative but was " + demand);
            }
            if (allocated < 0L) {
                throw new IllegalArgumentException(
                        "a day's allocation must not be negative but was " + allocated);
            }
            if (allocated > demand) {
                throw new IllegalArgumentException("a household was allocated " + allocated
                        + " against a demand of " + demand + ", which no allocation can produce");
            }
        }

        /** What the household went without that day, derived and never stored. */
        public long shortfall() {
            return demand - allocated;
        }

        /** How well the household was supplied, derived from the two integers and never stored. */
        public Fulfillment fulfillment() {
            if (allocated == demand) {
                return Fulfillment.FULL;
            }
            return allocated == 0L ? Fulfillment.NONE : Fulfillment.PARTIAL;
        }

        /** Whether this day was a shortage day: demanded something and did not get all of it. */
        public boolean shortage() {
            return allocated < demand;
        }
    }

    /**
     * How a household was supplied on a day with a demand.
     *
     * <p>Derived, never persisted, and not a judgement: {@code NONE} is not "worse" than
     * {@code PARTIAL} in any sense the model can act on, because the model cannot yet act on either.
     * It exists so that an operator and a test can say <i>which</i> of the three happened without
     * re-deriving it by hand.
     */
    public enum Fulfillment {

        /** Received everything it asked for. Also what a household with no demand records. */
        FULL("full"),

        /** Received some of what it asked for, and was short. */
        PARTIAL("partial"),

        /** Asked for something and received none of it. */
        NONE("none");

        private final String description;

        Fulfillment(String description) {
            this.description = description;
        }

        /** Lower-case form, for diagnostics. */
        public String description() {
            return description;
        }
    }

    /**
     * Whether this household has ever completed a daily food allocation.
     *
     * <p>A question rather than a null check, so that a caller cannot accidentally treat an absent
     * observation as a zero-demand one.
     */
    public boolean observed() {
        return lastDay.isPresent();
    }

    /** The most recent day's shortfall, or zero for a household with no observation. */
    public long shortfall() {
        return lastDay.map(DailyAllocation::shortfall).orElse(0L);
    }

    /**
     * How the most recent day was supplied, or empty for a household with no observation.
     *
     * <p>Empty rather than {@link Fulfillment#FULL} on purpose: "we do not know" and "we know and
     * it was complete" are different facts, and a legacy household must not read as a fed one.
     */
    public Optional<Fulfillment> fulfillment() {
        return lastDay.map(DailyAllocation::fulfillment);
    }

    /** Whether the most recent day was a shortage day, or false for a household with no observation. */
    public boolean shortYesterday() {
        return lastDay.map(DailyAllocation::shortage).orElse(false);
    }

    /**
     * Whether a shortage is happening right now, which is what the streak counts.
     *
     * <p>True for a legacy household whose cumulative severity is unknown, which is the whole reason
     * {@link #episodeSeverityKnown()} is a separate question: the shortage is real and known, and
     * only its depth is missing.
     */
    public boolean inShortageEpisode() {
        return consecutiveShortageDays > 0L;
    }

    /**
     * Whether the current episode's cumulative demand and allocation are known.
     *
     * <p>False for a household with no episode at all, and for a household in an episode carried over
     * from a save file that never recorded it. The two are told apart by
     * {@link #inShortageEpisode()}, so this is only meaningful while a shortage is running.
     */
    public boolean episodeSeverityKnown() {
        return shortageEpisode.isPresent();
    }

    /**
     * Total modelled demand across the current episode's days, or zero when the episode is unknown.
     *
     * <p>Zero for an unknown episode is a <i>placeholder</i>, not a measurement, and a caller that
     * needs to tell those apart must ask {@link #episodeSeverityKnown()} first. It is a total and
     * never a rate, so it grows with the household's size; a per-day reading is available by dividing
     * by {@link #consecutiveShortageDays()}, and that is the caller's arithmetic to make.
     */
    public long episodeDemand() {
        return shortageEpisode.map(ShortageEpisode::demand).orElse(0L);
    }

    /** Total allocated across the current episode's days, or zero when the episode is unknown. */
    public long episodeAllocated() {
        return shortageEpisode.map(ShortageEpisode::allocated).orElse(0L);
    }

    /** What the household has gone without across the episode, or zero when it is unknown. */
    public long episodeShortfall() {
        return shortageEpisode.map(ShortageEpisode::shortfall).orElse(0L);
    }

    /**
     * The share of episode demand the episode supplied, or zero when the episode is unknown.
     *
     * <p>For diagnostic formatting only; see {@link ShortageEpisode#fulfillmentRatio()}. Zero for an
     * unknown episode, for the same reason {@link #episodeDemand()} is zero.
     */
    public double episodeFulfillmentRatio() {
        return shortageEpisode.map(ShortageEpisode::fulfillmentRatio).orElse(0.0d);
    }

    /**
     * This household's food security after a completed day with the given demand and allocation.
     *
     * <p>The whole update rule, in one place so that the batch pass and any single-record caller
     * cannot disagree about it:
     *
     * <pre>
     *   demand &gt; 0 and allocated &lt; demand  -&gt;  streak + 1, episode accumulates today
     *   demand &gt; 0 and allocated == demand  -&gt;  streak = 0, episode ends
     *   demand == 0                            -&gt;  streak = 0, episode ends
     * </pre>
     *
     * <p>A household with no living members is not a household going without: it wants nothing, so
     * the day is recorded as zero demanded, zero allocated, and any streak and episode it was
     * carrying are cleared. That is why the third line ends the episode rather than extending it, and
     * it is the rule most likely to be "fixed" by accident.
     *
     * <p><b>An episode of unknown severity stays unknown.</b> A shortage day extends the streak, and
     * accumulates today's demand and allocation into the episode <i>only when the episode is
     * already known</i>. When it is not — a household carried over from a file that never recorded
     * it — the totals stay absent rather than quietly becoming a total of just the days seen since
     * the load, which would read as the whole episode. The known last day and the known streak both
     * continue, and the totals become knowable again at the next day that ends the episode.
     *
     * <p>Both accumulations are {@link Math#addExact}, so an episode that would pass what a
     * {@code long} can hold is refused rather than wrapped into a negative — and the constructor
     * would reject that result anyway, which is the second line of defence behind the arithmetic. The
     * refusal happens before any record is returned, so a caller cannot commit half an update.
     *
     * @return the new state, or {@code this} when nothing changed
     */
    public FoodSecurity afterDay(long demand, long allocated) {
        DailyAllocation day = new DailyAllocation(demand, allocated);
        if (!day.shortage()) {
            // A fully supplied or zero-demand day ends the episode. There is deliberately nothing to
            // carry forward: this type describes the current unresolved episode, not a history.
            if (consecutiveShortageDays == 0L && shortageEpisode.isEmpty()
                    && day.equals(lastDay.orElse(null))) {
                return this;
            }
            return new FoodSecurity(Optional.of(day), 0L, Optional.empty());
        }

        long streak = Math.addExact(consecutiveShortageDays, 1L);
        // A streak of zero means there was no episode to continue, so today starts one that is known
        // from its first day. A nonzero streak with no totals means a legacy episode, which stays
        // unknown; accumulating into it would assert a total for days nobody recorded.
        Optional<ShortageEpisode> episode = consecutiveShortageDays == 0L
                ? Optional.of(new ShortageEpisode(demand, allocated))
                : shortageEpisode.map(existing -> new ShortageEpisode(
                        Math.addExact(existing.demand(), demand),
                        Math.addExact(existing.allocated(), allocated)));
        return new FoodSecurity(Optional.of(day), streak, episode);
    }
}
