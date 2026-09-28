package com.citystates.simulation.demography;

import com.citystates.simulation.SimulationRandom;
import com.citystates.simulation.SimulationTime;
import org.junit.jupiter.api.Test;
import com.citystates.simulation.person.HumanTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * What candidate background-mortality policies do to a population, measured rather than asserted.
 *
 * <p><b>This harness contains no mortality policy and proposes no deaths.</b> It is research
 * evidence for A5.1: it simulates a synthetic cohort forward using {@link SimulationRandom}'s
 * addressed draw exactly as a future rule would address one — seed, stream, boundary tick, person id
 * — so the survival figures below are what a rule using that address would produce, and not what a
 * closed-form life table predicts. Nothing here is production behaviour, no {@code Person} is
 * created, and no world is mutated.
 *
 * <p><b>Why simulation rather than arithmetic.</b> A survival curve is the product of a per-window
 * hazard and a per-window draw, and the two interact: at a 5% per-window hazard the observed curve
 * is not the analytic one, and a rule's realised age distribution is what a reader will be shown.
 * The distinction matters most at the tails, where a handful of draws decide whether an old person
 * dies this year or next, and a table computed from a formula would be a table about the formula.
 *
 * <p><b>Every number printed is a City States baseline model parameter or an output of one.</b> None
 * is a claim about any human population, and no output of this harness may be reported as an
 * observed human mortality rate. The purpose is narrow and worth stating: to catch a policy that is
 * obviously wrong before it is written, not to reproduce a life table.
 */
class MeasureMortalitySurvivalTest {

    /** Synthetic cohort size, chosen so a tail figure is not a handful of rounding accidents. */
    private static final int COHORT = 20_000;

    /** Years simulated, old enough for a cohort to be almost entirely resolved. */
    private static final int YEARS = 95;

    /** A candidate mortality stream. Arbitrary by design, like every stream constant in this model. */
    private static final long MORTALITY_STREAM = 0x6d6f7274_616c6974L;

    /** Drawn in parts per million, so a hazard can state a small rate without floating point. */
    private static final long DENOMINATOR = 1_000_000L;

    /** The proposed cadence: a 30-day window, twelve of them to a logical year. */
    private static final long WINDOW_TICKS = 30L * SimulationTime.TICKS_PER_DAY;

    private static final int WINDOWS_PER_YEAR = 12;

    @Test
    void reportWhatEachCandidateSurvivalCurveActuallyProduces() {
        System.out.printf(Locale.ROOT, "%n=== A5.1 mortality survival characterization ===%n");
        System.out.printf(Locale.ROOT, "cohort=%d  years=%d  windows/year=%d  stream=0x%x  ppm=%d%n",
                COHORT, YEARS, WINDOWS_PER_YEAR, MORTALITY_STREAM, DENOMINATOR);
        System.out.printf(Locale.ROOT,
                "candidates are City States baseline model parameters, not historical life tables.%n%n");

        for (Curve curve : candidates()) {
            report(curve);
        }
    }

    /**
     * The same seed, stream and address produce the same deaths on every run.
     *
     * <p><b>The claim this pins is that the harness is a measurement rather than a sample.</b> Two
     * candidate curves are only comparable if the only thing that differs between them is the curve,
     * so the cohort is simulated twice with identical inputs and the results are compared exactly. It
     * also means a future reader who re-runs this can compare a number against the table in the ADR
     * without wondering whether a difference is the policy or the day.
     */
    @Test
    void theCohortIsDeterministicAndSoAreTheComparisons() {
        List<Long> first = simulate(candidates().get(2));
        List<Long> second = simulate(candidates().get(2));

        org.junit.jupiter.api.Assertions.assertEquals(first, second,
                "two runs of the same curve at the same seed must die in the same windows: a draw that"
                        + " consumed an ordinal or a traversal position would not");
        org.junit.jupiter.api.Assertions.assertFalse(first.isEmpty(),
                "and the curve must actually kill somebody, or it is measuring an empty run");
    }

    /** The candidate shapes, each a hazard in parts per million per window by completed age. */
    private static List<Curve> candidates() {
        List<Curve> curves = new ArrayList<>();
        // A: one flat hazard, the simplest shape that is obviously insufficient.
        curves.add(new Curve("A flat, 10,000 ppm/yr", new long[] {0L, Long.MAX_VALUE},
                new long[] {10_000L}));
        // B: coarse bands with no early-life region — childhood is merely safer than old age.
        curves.add(new Curve("B bands, no early-life region",
                0L, 1_500L, 4_000L, 20_000L, 90_000L, 250_000L));
        // C: bands with a distinct early-life region, at the same adult hazards as B.
        curves.add(new Curve("C bands + early-life region", 12_000L, 1_500L, 4_000L, 20_000L,
                90_000L, 250_000L));
        // D: the same bands as C with a higher childhood risk, to see how sensitive the curve is
        // to one band's value — the question is whether the bands are doing real work.
        curves.add(new Curve("D bands, higher childhood", 12_000L, 3_000L, 4_000L, 20_000L,
                90_000L, 250_000L));
        // E: an increasing curve, to compare against the bands on parameters and explainability.
        curves.add(new Curve("E rising curve, 10 bands",
                new long[] {0L, 1L, 15L, 30L, 40L, 50L, 60L, 70L, 80L, 90L, Long.MAX_VALUE},
                new long[] {12_000L, 1_000L, 2_000L, 3_000L, 6_000L, 15_000L, 40_000L, 100_000L,
                        250_000L, 500_000L}));
        return curves;
    }

    private static void report(Curve curve) {
        List<Long> agesAtDeath = simulate(curve);
        int survivorsAtOne = survivingAt(agesAtDeath, 1L);
        int survivorsAtFive = survivingAt(agesAtDeath, 5L);
        int survivorsAtFifteen = survivingAt(agesAtDeath, 15L);
        int survivorsAtFortyFive = survivingAt(agesAtDeath, 45L);
        int survivorsAtSixty = survivingAt(agesAtDeath, 60L);
        int survivorsAtSeventyFive = survivingAt(agesAtDeath, 75L);
        int survivorsAtNinety = survivingAt(agesAtDeath, 90L);

        System.out.printf(Locale.ROOT, "%s%n", curve.name());
        System.out.printf(Locale.ROOT,
                "  surviving to 1 / 5 / 15 / 45 / 60 / 75 / 90 = %.3f / %.3f / %.3f / %.3f / %.3f"
                        + " / %.3f / %.3f%n",
                rate(survivorsAtOne), rate(survivorsAtFive), rate(survivorsAtFifteen),
                rate(survivorsAtFortyFive), rate(survivorsAtSixty), rate(survivorsAtSeventyFive),
                rate(survivorsAtNinety));
        System.out.printf(Locale.ROOT, "  mean age at death = %.1f   median = %.1f%n",
                curve.ageAtDeath(agesAtDeath, 0.5), curve.ageAtDeath(agesAtDeath, 0.5, true));
        System.out.printf(Locale.ROOT,
                "  deaths by region: under 1 = %d, 1-14 = %d, 15-44 = %d, 45-59 = %d, 60-74 = %d,"
                        + " 75+ = %d%n",
                inRegion(agesAtDeath, 0L, 1L), inRegion(agesAtDeath, 1L, 15L),
                inRegion(agesAtDeath, 15L, 45L), inRegion(agesAtDeath, 45L, 60L),
                inRegion(agesAtDeath, 60L, 75L), inRegion(agesAtDeath, 75L, Long.MAX_VALUE));
        System.out.printf(Locale.ROOT, "  %n");
    }

    /**
     * Runs the cohort forward with the production addressed draw.
     *
     * <p>Ages are whole completed years at the boundary, and a person is offered one draw per window
     * with the hazard for the age they have reached. A person who draws is removed and their age at
     * that window recorded; a person who survives all {@value #YEARS} years is recorded as outliving
     * the run and is excluded from the age-at-death statistics, which is stated here rather than left
     * implicit because a mean that silently counts the living as immortal is a mean about nothing.
     */
    private static List<Long> simulate(Curve curve) {
        SimulationRandom random = new SimulationRandom(0x1D3E1717L);
        List<Long> agesAtDeath = new ArrayList<>(COHORT);
        long[] deathTickById = new long[COHORT];
        java.util.Arrays.fill(deathTickById, Long.MAX_VALUE);
        for (int id = 0; id < COHORT; id++) {
            deathTickById[id] = Long.MAX_VALUE;
        }

        for (int window = 0; window < WINDOWS_PER_YEAR * YEARS; window++) {
            long boundaryTick = (long) window * WINDOW_TICKS;
            long completedYears = boundaryTick / SimulationTime.TICKS_PER_DAY
                    / HumanTime.DAYS_PER_YEAR;
            long hazard = curve.hazardAt(completedYears);
            for (int id = 0; id < COHORT; id++) {
                if (deathTickById[id] != Long.MAX_VALUE) {
                    continue;
                }
                if (random.nextLong(DENOMINATOR, MORTALITY_STREAM, boundaryTick, id) < hazard) {
                    deathTickById[id] = boundaryTick;
                    agesAtDeath.add(completedYears);
                }
            }
        }
        return agesAtDeath;
    }

    /** How many of the cohort were still alive at the given completed age. */
    private static int survivingAt(List<Long> agesAtDeath, long age) {
        int dead = 0;
        for (long died : agesAtDeath) {
            if (died < age) {
                dead++;
            }
        }
        return COHORT - dead;
    }

    private static int inRegion(List<Long> agesAtDeath, long fromInclusive, long toExclusive) {
        int inside = 0;
        for (long died : agesAtDeath) {
            if (died >= fromInclusive && died < toExclusive) {
                inside++;
            }
        }
        return inside;
    }

    private static double rate(int survivors) {
        return survivors / (double) COHORT;
    }

    /**
     * One candidate hazard curve, stated as a per-window hazard by completed age.
     *
     * <p><b>Every constant here is a City States baseline model parameter.</b> The bands are
     * <i>not</i> LifeStage's: A2's {@code CHILD}/{@code ADULT}/{@code ELDER} are descriptive and
     * would silently import a 16 and a 60 that this model has not earned for mortality. The first
     * band's value is the early-life question A5.1 must answer, and a value of zero is included as a
     * candidate precisely so the absence can be measured instead of assumed.
     */
    private record Curve(String name, long[] bandEdgesInYears, long[] partsPerMillionPerYearByBand) {

        Curve(String name, long... hazardsOverSharedBands) {
            this(name, SHARED_BAND_EDGES, hazardsOverSharedBands);
        }

        /** Band boundaries in completed years: one more entry than the band count. */
        private static final long[] SHARED_BAND_EDGES =
                {0L, 1L, 15L, 45L, 60L, 75L, Long.MAX_VALUE};

        long hazardAt(long completedAge) {
            int band = bandOf(completedAge);
            long annual = partsPerMillionPerYearByBand[band];
            return annual / WINDOWS_PER_YEAR;
        }

        private int bandOf(long completedAge) {
            for (int band = 0; band < bandEdgesInYears.length - 1; band++) {
                if (completedAge >= bandEdgesInYears[band]
                        && completedAge < bandEdgesInYears[band + 1]) {
                    return band;
                }
            }
            return partsPerMillionPerYearByBand.length - 1;
        }

        /** Mean or median completed age at death among those who died inside the run. */
        double ageAtDeath(List<Long> agesAtDeath, double quantile) {
            return ageAtDeath(agesAtDeath, quantile, false);
        }

        double ageAtDeath(List<Long> agesAtDeath, double quantile, boolean median) {
            List<Long> sorted = new ArrayList<>(agesAtDeath);
            sorted.sort(Long::compareTo);
            if (sorted.isEmpty()) {
                return Double.NaN;
            }
            if (!median) {
                long total = 0L;
                for (long age : sorted) {
                    total += age;
                }
                return total / (double) sorted.size();
            }
            int middle = sorted.size() / 2;
            return sorted.size() % 2 == 1
                    ? sorted.get(middle)
                    : (sorted.get(middle - 1) + sorted.get(middle)) / 2.0;
        }
    }
}
