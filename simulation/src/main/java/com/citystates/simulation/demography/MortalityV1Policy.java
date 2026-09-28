package com.citystates.simulation.demography;

import com.citystates.simulation.SimulationTime;
import com.citystates.simulation.person.Person;
import java.util.Objects;
import java.util.Optional;

/**
 * Every number Mortality V1 is allowed to decide by, in one place, and the one lookup it decides with.
 *
 * <p>This class is the <b>policy surface</b>, and it is deliberately the only one: a cadence, six age
 * bands, their hazards, one fallback hazard for a person the model cannot date, and one random
 * stream — all named, all in one file, with a comment on each saying what it is a model parameter
 * <i>of</i> rather than a fact about the world. Nothing here is persisted, and nothing here is
 * derived: every one of these numbers is a decision, and changing one changes every world's future
 * from the day it changed, which is why they are constants and not configuration.
 *
 * <p><b>What the numbers are not.</b> No band boundary is a retirement age, a school-leaving age, a
 * pension age or a life expectancy. No hazard is drawn from demographic literature, and no output of
 * this rule may be reported as a demographic finding about any human population. Every figure here is
 * a <b>City States baseline model parameter</b>. What a real population's rate would depend on is
 * exactly the list this rule deliberately does not read: food, crowding, occupation, health, disease,
 * wealth. A slice that adds one of those adds a modifier to a hazard rather than changing what the
 * hazard means, and Campaign C owns the first of them.
 *
 * <p><b>Age is an input to risk and never a cause.</b> The bands exist so risk can rise with age; the
 * rise is this rule's own arithmetic, and a person selected by the 75+ band has <b>not</b> been
 * established to have died of old age, of frailty or of anything else. {@code PersonDied} carries no
 * cause and this class offers nothing that could become one. The names {@code OLD_AGE},
 * {@code DISEASE}, {@code NATURAL_CAUSES} and {@code STARVATION} are forbidden for exactly the reason
 * a future disease or scarcity system will need each of them for itself.
 *
 * <p><b>Why {@link MortalityBand} is an enum and not an integer.</b> "Which band was this person in?"
 * is the first question anyone will ask of a rule that ends people, and a {@code long} cannot answer
 * it. The classification is computed on demand and is <b>not persisted, not logged per person and not
 * exposed as operator output</b>: an ordinary window kills almost nobody, and a reason per person
 * would make the quietest rule in the world the loudest thing in it.
 *
 * <p><b>Why {@link LifeStage} is not read here.</b> A2's {@code CHILD}/{@code ADULT}/{@code ELDER} are
 * descriptive readings of an age with boundaries at 16 and 60, and {@code ELDER} is <b>not</b> a
 * mortality authority: reading it as one would make "old" a rule rather than a description, and would
 * import a boundary this model has not earned for deaths. This class reads an age and owns its own
 * edges, exactly as {@link FertilityV1Policy} does.
 *
 * @see MortalitySubsystem
 * @see DemographicSeam
 * @code docs/adr/0044-mortality-v1-research.md
 */
public final class MortalityV1Policy {

    private MortalityV1Policy() {
        throw new AssertionError("MortalityV1Policy is a constant surface, not a thing to construct");
    }

    // --- cadence --------------------------------------------------------------------------------

    /**
     * Logical days between mortality evaluations.
     *
     * <p><b>30, and it is arithmetic rather than a date.</b> The model has no calendar, no month and
     * no season, so this is not a month and nothing downstream may read it as one. It matches
     * {@link FertilityV1Policy}'s window deliberately, and ADR-0044 §6 gives the reason, which is not
     * symmetry: a window of <i>W</i> days can only express an annual hazard of at least {@code 1/W},
     * because a probability is drawn once per window and anything smaller rounds to zero. Yearly can
     * express nothing below certain death; 90 days cannot express childhood or adult risk at all; 30
     * days is the coarsest cadence that reaches down to 8.3% a year, which is what makes the whole
     * curve expressible. Age risk changes over years rather than days, so a coarse window is right on
     * the phenomenon's own terms.
     */
    public static final long EVALUATION_WINDOW_DAYS = 30L;

    /** The cadence in ticks, which is what a {@code Subsystem} declares. */
    public static final long EVALUATION_WINDOW_TICKS =
            EVALUATION_WINDOW_DAYS * SimulationTime.TICKS_PER_DAY;

    /**
     * How many windows a person is offered in one logical year, and the divisor that turns an annual
     * hazard into a per-window one.
     *
     * <p><b>Twelve, stated flat rather than derived, and the reason is worth reading.</b> A logical
     * year is 365 days and a window is 30, so 365 / 30 is not an integer; dividing the year into
     * windows would give twelve whole windows and five days that belong to no window, and the twelfth
     * window would drift five days further from the year every time. Instead the count is a parameter
     * — <b>twelve opportunities a year</b> — and a window is a boundary every 720,000 ticks, which
     * keeps every person's twelve opportunities evenly spaced and every draw address reproducible.
     * This is also the divisor for the hazard, so it is the number that decides an annual rate, and
     * it is why the two have to agree.
     *
     * <p><b>The per-window hazard is {@code annual / 12} in whole parts</b>, which is the resolution
     * ADR-0044's survival curve was measured at, so production divides exactly the way the
     * measurement did and reproduces it. Every effective annual rate is therefore a little under its
     * nominal figure, and changing this to a rounding division would silently change every world.
     */
    public static final long WINDOWS_PER_YEAR = 12L;

    // --- randomness -----------------------------------------------------------------------------

    /**
     * The denominator of every hazard: the per-window chance is the band's per-window hazard in this
     * many.
     *
     * <p>Fixed at a million because ADR-0044 §7 froze the draw in parts per million, so a small rate
     * needs no floating point anywhere in this path. A 30-day window that can express 8.3% a year
     * cannot express a tenth of a percent of a percent without it.
     */
    public static final long HAZARD_DENOMINATOR = 1_000_000L;

    /**
     * The stream for "does this person die in this window".
     *
     * <p><b>Dedicated, fixed forever, and the same value ADR-0044's survival harness used.</b> That
     * second property is the reason the number is this one rather than a fresh choice: the frozen
     * curve in the record was produced with this exact stream, so a production policy addressing
     * draws with it reproduces the researched survival figures by construction rather than by
     * coincidence. A dedicated stream also means a second question about the same person in the same
     * window is a different question, which is why this rule needs only one.
     */
    public static final long MORTALITY_STREAM = 0x6d6f7274_616c6974L;

    // --- the bands ------------------------------------------------------------------------------

    /**
     * The age bands, in completed years, lower bound inclusive.
     *
     * <p><b>Mortality's own edges, and not {@code LifeStage}'s.</b> One more entry than there are
     * bands, and the last is open-ended. These are the bands ADR-0044 §4 froze and measured over five
     * candidate curves; they are not a life table and do not claim to be one.
     */
    private static final long[] BAND_EDGES_IN_YEARS = {0L, 1L, 15L, 45L, 60L, 75L};

    /**
     * The annual hazard of each band, in parts per million, indexed to match
     * {@link #BAND_EDGES_IN_YEARS}.
     *
     * <p><b>Every one of these is a City States baseline model parameter.</b> None is drawn from
     * demographic literature and none may be reported as an observed human mortality rate. The whole
     * table is a starting point a later slice may re-measure.
     *
     * <p>The first band exists because the measurement demanded it rather than because anyone imported
     * a historical infant mortality rate: the sweep found that bands with no early-life region produce
     * <b>literally zero deaths under one</b> — not few, none — which would make childhood a deathless
     * zone in a grounded human-life simulator. That is a structural wrongness rather than a rate
     * question, and it is the reason band one is not zero.
     */
    private static final long[] ANNUAL_HAZARD_PPM_BY_BAND =
            {12_000L, 1_500L, 4_000L, 20_000L, 90_000L, 250_000L};

    /**
     * The hazard for a person the model cannot date, in parts per million per year.
     *
     * <p><b>Chosen by a measured sensitivity characterization, and the number is the point of
     * ADR-0044 §11.</b> ADR-0044 §3 decided that a person whose birth the model does not know faces
     * one separate age-independent hazard rather than none, and bounded it by the known-age infant
     * band without writing it. Three candidates satisfied that bound and were measured: at 1,500 ppm
     * an undated person has a derived median life of 503 years against the frozen known-age mean age
     * at death of 58.4, and the long-lived development world — in which <i>every</i> identity is
     * undated — loses one person every 3.9 years, which is a rate no reader will ever observe. That is
     * the failure §3 rejected as Direction A, arriving through a different door.
     *
     * <p>So the constant is **8,000 ppm, the highest value §3's own constraint permits**, and
     * "highest permitted" is a selection rule that makes no claim about the person at all. It is
     * <b>not</b> justified by treating an undated person as an average adult: <b>the model does not
     * know how old they are, and nothing here infers it.</b> The reasoning is entirely about how the
     * rule behaves on a population whose ages it lacks.
     *
     * <p><b>The compromise is visible rather than smoothed.</b> 8,000 ppm is 5.55 per thousand a year
     * — below the infant band's 12,000 as §3 requires, and well above the frozen curve's mean rate.
     * An undated person is therefore not immortal, which is what §3 refused, and is not accurately
     * modelled, which is a property of the missing data rather than of the rule. It disappears on its
     * own: every person born through the canonical birth transaction carries a birth time, so an
     * unknown age is a fact about <i>how a person came to exist</i>, not about the person, and A6
     * retires it for worlds that are founded rather than typed.
     */
    public static final long UNKNOWN_AGE_HAZARD_PPM = 8_000L;

    // --- the decision ----------------------------------------------------------------------------

    /**
     * The band a person's completed age falls in, or the unknown-age band when the model cannot date
     * them.
     *
     * <p><b>The whole policy, as one pure function.</b> A completed age of 0 is the first band, 1 and
     * 14 the second, 15 and 44 the third, 45 and 59 the fourth, 60 and 74 the fifth, and 75 or more the
     * sixth. An unknown age is <b>not</b> treated as 0, is not rounded to a band, and is not
     * estimated from a spouse link, a parenthood, an occupation, a household, a name or a biological
     * classification — it is its own answer, and the answer carries its own rate.
     *
     * <p>Negative ages cannot occur: a {@code birthAt} after the current time is refused by the
     * model's own invariant rather than clamped here.
     *
     * @param completedYears the person's whole completed years, or empty when the model cannot date
     *     them
     * @return the band whose hazard applies, and never {@code null}
     */
    public static Band bandFor(Optional<Long> completedYears) {
        Objects.requireNonNull(completedYears, "completedYears");
        if (completedYears.isEmpty()) {
            return Band.UNKNOWN_AGE;
        }
        long age = completedYears.orElseThrow();
        // Downward from the highest edge, so the open-ended last band is reached before the one below
        // it claims the age. Walking upward instead would hand every old person to the band under the
        // last edge and make 75+ unreachable — which is exactly the off-by-one this ordering exists to
        // prevent, and which the band-edge test caught when the slice was written.
        for (int band = BAND_EDGES_IN_YEARS.length - 1; band >= 0; band--) {
            if (age >= BAND_EDGES_IN_YEARS[band]) {
                return Band.values()[band];
            }
        }
        throw new IllegalStateException("a completed age of " + age
                + " belongs to no band, which the band edges are supposed to make impossible");
    }

    /**
     * The per-window hazard for a person, in parts per million of
     * {@link #HAZARD_DENOMINATOR}.
     *
     * <p><b>The annual hazard divided into whole per-window parts</b>, which is the exact resolution
     * ADR-0044's survival curve was measured at. A window of thirty days that divides an annual
     * hazard by twelve in whole parts understates it slightly and does so consistently, which is the
     * only reason the researched figures are reproduced rather than merely approximated.
     *
     * @param person the person the hazard is for
     * @param completedYears their whole completed years at the boundary, or empty when unknown
     * @return the hazard in parts per million for this one window
     */
    public static long perWindowHazardPpm(Person person, Optional<Long> completedYears) {
        Objects.requireNonNull(person, "person");
        return annualHazardPpm(bandFor(completedYears)) / WINDOWS_PER_YEAR;
    }

    /** The annual hazard of a band, in parts per million. */
    public static long annualHazardPpm(Band band) {
        Objects.requireNonNull(band, "band");
        return band == Band.UNKNOWN_AGE
                ? UNKNOWN_AGE_HAZARD_PPM
                : ANNUAL_HAZARD_PPM_BY_BAND[band.bandIndex()];
    }

    // --- the table, for the one caller that must measure it rather than copy it ------------------

    /**
     * The band edges, copied on the way out, for ADR-0044's survival harness.
     *
     * <p><b>Package-private, and a copy on purpose.</b> The one thing a calibration harness must not
     * do is transcribe the table it is calibrating: a second copy of six numbers in a benchmark is
     * the A4.6 composition-drift bug wearing a different hat, and it fails silently — the benchmark
     * keeps reporting a beautiful curve for a policy the world no longer has. So the harness reads
     * these and nothing else may, and it cannot edit the policy through the array it is handed.
     *
     * @return the inclusive lower bound in completed years of each band, in declaration order
     */
    static long[] bandEdgesInYears() {
        return BAND_EDGES_IN_YEARS.clone();
    }

    /**
     * The annual hazards, copied on the way out, indexed to match {@link #bandEdgesInYears()}.
     *
     * @return the parts-per-million annual hazard of each known-age band
     */
    static long[] annualHazardPpmByBand() {
        return ANNUAL_HAZARD_PPM_BY_BAND.clone();
    }

    // --- classification --------------------------------------------------------------------------

    /**
     * Which hazard applied to a person, and why they were not selected.
     *
     * <p><b>Observability, not a framework.</b> It answers the first question anyone asks of a rule
     * that ends people — "why did this person not die?" — with the three answers that are true: they
     * are already dead, their age put them in this band, or their draw failed. It is computed on
     * demand from a world and a tick, is <b>never persisted, never written to history and never
     * exposed as operator output per person</b>, and adds no field to any record.
     */
    public enum Band {

        /** Completed age 0. The early-life region the measurement forced into existence. */
        EARLY_LIFE(0),

        /** Completed ages 1 through 14. */
        CHILDHOOD(1),

        /** Completed ages 15 through 44 — the reproductive and working ages A4 needs alive. */
        ADULTHOOD(2),

        /** Completed ages 45 through 59. */
        LATER_ADULTHOOD(3),

        /** Completed ages 60 through 74. */
        OLD_AGE(4),

        /** Completed age 75 and above, and rising steeply. */
        ADVANCED_AGE(5),

        /**
         * A person the model cannot date.
         *
         * <p><b>Not a seventh age.</b> It is the absence of an age, carrying its own explicit
         * background hazard because an age-independent rule applied to nobody would be the immunity
         * ADR-0044 §3 rejected. The name says what the model knows, which is nothing.
         */
        UNKNOWN_AGE(-1);

        private final int bandIndex;

        Band(int bandIndex) {
            this.bandIndex = bandIndex;
        }

        /** The band's position in the frozen hazard table, or -1 for the unknown-age case. */
        int bandIndex() {
            return bandIndex;
        }

        /** Whether this is the fallback for a person the model cannot date. */
        public boolean isUnknownAge() {
            return this == UNKNOWN_AGE;
        }
    }

    /**
     * Why a person was or was not selected this window.
     *
     * <p>Computed on demand, counted per window, and thrown away. It is the honest way for a test or
     * a diagnostic to ask how a rule behaved, and it is deliberately not a persisted explanation
     * framework: a window in which almost nobody dies is not a stream of refusals, and a per-person
     * reason written into the world would be exactly the noise this repository refuses to generate.
     */
    public enum NotSelected {

        /** The person is already dead, so no draw was offered. */
        ALREADY_DEAD,

        /** The person's age fell in a band whose hazard the draw did not reach. */
        DRAW_FAILED,

        /** The person is living and was offered a draw; the counter for them is zero. */
        DRAW_OFFERED
    }
}
