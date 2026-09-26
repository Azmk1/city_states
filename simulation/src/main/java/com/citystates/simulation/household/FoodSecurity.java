package com.citystates.simulation.household;

import java.util.Objects;
import java.util.Optional;

/**
 * What a household's most recent daily food allocation was, and how long it has now been short.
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
 * <h2>What is stored and what is derived</h2>
 *
 * <p>Stored: {@code lastDay} as an <i>optional</i> pair of whole units, and the streak as a whole
 * number of days. Derived, never stored: {@code shortfall}, and the {@link Fulfillment} label. There
 * is no percentage, no floating point and no stored label anywhere in the type, because each of those
 * can be recomputed from two integers and a stored copy is a second thing that can disagree.
 *
 * <h2>Why {@code lastDay} is optional</h2>
 *
 * <p>A household that has never completed a daily allocation has <b>no truthful observation</b>, and
 * the honest representation of that is absence rather than a zero. Zero is a real observation: it is
 * what a household with no living members records, and it is what a household received when a
 * settlement had no food. Those are different facts, so they are not collapsed into one. A
 * household loaded from a save file written before this state existed is unobserved until its first
 * daily pass, and never has yesterday's demand manufactured for it — the current ledger cannot reveal
 * what happened yesterday.
 */
public record FoodSecurity(Optional<DailyAllocation> lastDay, long consecutiveShortageDays) {

    /** A household that has never completed a daily food allocation, and so has no streak. */
    public static final FoodSecurity UNOBSERVED = new FoodSecurity(Optional.empty(), 0L);

    public FoodSecurity {
        Objects.requireNonNull(lastDay, "lastDay");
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
     * This household's food security after a completed day with the given demand and allocation.
     *
     * <p>The whole update rule, in one place so that the batch pass and any single-record caller
     * cannot disagree about it:
     *
     * <pre>
     *   demand &gt; 0 and allocated &lt; demand  -&gt;  streak + 1
     *   demand &gt; 0 and allocated == demand  -&gt;  streak = 0
     *   demand == 0                            -&gt;  streak = 0
     * </pre>
     *
     * <p>A household with no living members is not a household going without: it wants nothing, so
     * the day is recorded as zero demanded, zero allocated and no shortage, and any streak it was
     * carrying is cleared. That is why the third line is a reset rather than an increment, and it is
     * the rule most likely to be "fixed" by accident.
     *
     * <p>The increment is {@link Math#addExact}, so a streak that would pass what a {@code long} can
     * hold is refused rather than wrapped into a negative — and the constructor would reject that
     * anyway, which is the second line of defence behind the arithmetic.
     *
     * @return the new state, or {@code this} when nothing changed
     */
    public FoodSecurity afterDay(long demand, long allocated) {
        DailyAllocation day = new DailyAllocation(demand, allocated);
        long streak = day.shortage()
                ? Math.addExact(consecutiveShortageDays, 1L)
                : 0L;
        if (day.equals(lastDay.orElse(null)) && streak == consecutiveShortageDays) {
            return this;
        }
        return new FoodSecurity(Optional.of(day), streak);
    }
}
