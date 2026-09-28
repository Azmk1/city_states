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

    /**
     * The unknown-age fallback, characterized rather than chosen.
     *
     * <p><b>This section exists because ADR-0044 §3 decided the <i>direction</i> and never wrote the
     * number.</b> It commits that a person the model cannot date faces one separate age-independent
     * hazard rather than none, and it bounds that hazard — "lower risk than a known-age infant" —
     * but three candidates all satisfy the bound, and picking between them by taste would put a
     * number into production that no measurement had ever looked at. So they are measured here on
     * the question that actually decides it.
     *
     * <p><b>The question is not "what is the right rate for an undated person".</b> The model does
     * not know how old any of them are, and no rate can be right about an unknown. The question is
     * narrower and answerable: <b>does the fallback visibly do anything?</b> ADR-0044 rejected
     * Direction A — excluding undated people — on the grounds that it would make the entire
     * operator-created world immortal, silently, forever. A fallback low enough that nobody will ever
     * observe a death has rejected Direction A in everything but its name, and would report a stable
     * population that is stable only because of a gap in the data, which is the precise failure the
     * record named. So each candidate is reported as a rate, as a lifetime, and as a death count in
     * the two populations that exist: the legacy all-undated one, and a world at the capacity target.
     *
     * <p><b>Mean age at death is deliberately not reported for these cohorts, because it does not
     * exist.</b> An undated person has no age, so an "age at death" for them would be an invented
     * number — the same error the whole record refuses elsewhere. What is reported instead is time
     * survived since the cohort entered the world, which is a real quantity about a real interval and
     * is not a claim about how old anybody was.
     *
     * <p>Every number here is a City States baseline model parameter or an output of one, and none
     * is a claim about any human population.
     */
    @Test
    void characterizeTheUnknownAgeFallbackBeforeChoosingOne() {
        System.out.printf(Locale.ROOT, "%n=== A5.3 unknown-age fallback sensitivity ===%n");
        System.out.printf(Locale.ROOT,
                "an undated cohort cannot report a mean age at death, because an undated person has"
                + " no age;%nwhat is reported is time survived, the annual rate, and the deaths each"
                + " candidate costs%n");
        System.out.printf(Locale.ROOT, "the binding constraint from ADR-0044 §3: below the"
                + " known-age infant band (%d ppm/yr).%n", EARLY_LIFE_HAZARD_PPM);
        System.out.printf(Locale.ROOT, "%n");

        System.out.printf(Locale.ROOT, "reference: the frozen known-age curve's own bands.%n");
        System.out.printf(Locale.ROOT,
                "  infant 0 = %d/1,000/yr, childhood 1-14 = %d/1,000/yr, adult 15-44 = %d/1,000/yr%n",
                EARLY_LIFE_HAZARD_PPM / 1000, CHILDHOOD_HAZARD_PPM / 1000, ADULT_HAZARD_PPM / 1000);
        System.out.printf(Locale.ROOT,
                "  the same curve's mean age at death is 58.4 years, so the world it describes loses"
                + " about 1.7%% of itself a year.%n");
        System.out.printf(Locale.ROOT,
                "  the per-window hazard is the annual figure divided by %d in whole parts, which is"
                + " the resolution the A5.1 curve was measured at,%n", WINDOWS_PER_YEAR);
        System.out.printf(Locale.ROOT,
                "  so every rate below is a little under its nominal annual figure and production"
                + " must divide the same way to reproduce it.%n%n");

        System.out.printf(Locale.ROOT, "%10s %13s %13s %11s %11s %11s %11s%n",
                "ppm/yr", "deaths/1k/yr", "median life", "alive@30y", "alive@95y",
                "1M/window", "dev-world");
        for (long candidate : UNKNOWN_AGE_CANDIDATES) {
            Undated run = simulateUndated(candidate);
            double perThousand = run.deathsPerThousandPerYear();
            System.out.printf(Locale.ROOT, "%10d %13.2f %13s %11.3f %11.3f %11d %11s%n",
                    candidate,
                    perThousand,
                    String.format(Locale.ROOT, "%.0f y", 0.693 / (perThousand / 1_000.0)),
                    run.survivingFractionAfter(30L * WINDOWS_PER_YEAR),
                    run.survivingFractionAfter(95L * WINDOWS_PER_YEAR),
                    expectedDeathsInOneWindow(1_000_000, candidate),
                    String.format(Locale.ROOT, "%.2f/yr", perThousand / 1_000.0 * DEVELOPMENT_WORLD));
        }
        System.out.printf(Locale.ROOT, "%n");
        System.out.printf(Locale.ROOT,
                "'median life' is derived from the measured rate (0.693 / p), not simulated: a"
                + " %d-year run cannot measure a%n", YEARS);
        System.out.printf(Locale.ROOT,
                "lifetime longer than the run itself, so a simulated median would be censored by the"
                + " harness rather than reported.%n");
        System.out.printf(Locale.ROOT,
                "'1M/window' is the deaths one 30-day window holds in a fully undated population of"
                + " a million.%n");
        System.out.printf(Locale.ROOT,
                "'dev-world' is the same rate applied to the %d living people in the long-lived"
                + " development world,%n", DEVELOPMENT_WORLD);
        System.out.printf(Locale.ROOT,
                "every identity in it is undated, so it is the population this number is really"
                + " about.%n%n");
        for (long candidate : UNKNOWN_AGE_CANDIDATES) {
            double perThousand = simulateUndated(candidate).deathsPerThousandPerYear();
            System.out.printf(Locale.ROOT,
                    "  at %5d ppm the development world loses %4.2f people a year, which is one"
                    + " every %5.1f years;%n",
                    candidate, perThousand / 1_000.0 * DEVELOPMENT_WORLD,
                    1.0 / (perThousand / 1_000.0 * DEVELOPMENT_WORLD));
        }
        System.out.printf(Locale.ROOT, "%n");
        System.out.printf(Locale.ROOT,
                "A candidate nobody will ever observe dying has rejected Direction A in everything"
                + " but its name. ADR-0044 refused to make%n");
        System.out.printf(Locale.ROOT,
                "the operator-created world immortal, and a fallback whose lowest candidate loses"
                + " one person every four years in the%n");
        System.out.printf(Locale.ROOT,
                "population that rule was written about, and whose measured median lifetime is five"
                + " centuries, does exactly%n");
        System.out.printf(Locale.ROOT,
                "that while appearing to decide otherwise. The selection below is a judgement about"
                + " visibility, and the constraint%n");
        System.out.printf(Locale.ROOT,
                "is the one the record states: below the %d ppm known-age infant band, which every"
                + " candidate satisfies.%n%n",
                EARLY_LIFE_HAZARD_PPM);
    }

    /**
     * The candidates, in the order the amendment considered them.
     *
     * <p>Two of the three are constants that already exist in the frozen known-age table, which is
     * the reason to prefer them if the evidence does not separate them: reusing a number the record
     * already carries keeps the table at six figures and means no new parameter was introduced. The
     * third is a new number at two thirds of the infant band, included because the evidence may
     * select it and because a candidate set that only reuses existing constants cannot answer a
     * question about how low is too low.
     */
    private static final long[] UNKNOWN_AGE_CANDIDATES = {1_500L, 4_000L, 8_000L};

    /**
     * The living population of the long-lived development world, which is the real all-undated
     * population this fallback governs.
     *
     * <p>Every identity an operator command creates has no stored birth time, so in that world the
     * unknown-age fallback is not an edge case — it is the whole population. The figure below is
     * the number that decides whether the fallback does anything a reader can observe.
     */
    private static final int DEVELOPMENT_WORLD = 184;

    /** The frozen known-age bands, named because the fallback has to be compared against them. */
    private static final long EARLY_LIFE_HAZARD_PPM = 12_000L;
    private static final long CHILDHOOD_HAZARD_PPM = 1_500L;
    private static final long ADULT_HAZARD_PPM = 4_000L;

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

    /**
     * The curve the shipped rule uses, read out of the shipped rule.
     *
     * <p><b>Read, not restated.</b> This is the difference between A5.1's research and A5.3's
     * verification: the candidates above are shapes a decision was chosen from, and they are free to
     * drift because nothing runs them. This one is {@link MortalityV1Policy}'s own table, handed
     * over as a copy it cannot edit, so a number printed below is a fact about the code the world
     * will actually run. A harness that hard-coded the same six values would look identical and prove
     * nothing — it would keep reporting a beautiful curve for a policy that had moved.
     */
    private static Curve productionCurve() {
        long[] edges = MortalityV1Policy.bandEdgesInYears();
        long[] hazards = MortalityV1Policy.annualHazardPpmByBand();
        long[] openEndedEdges = new long[edges.length + 1];
        System.arraycopy(edges, 0, openEndedEdges, 0, edges.length);
        openEndedEdges[edges.length] = Long.MAX_VALUE;
        return new Curve("PRODUCTION MortalityV1Policy", openEndedEdges, hazards);
    }

    /**
     * Production reproduces the curve ADR-0044 froze, exactly, or this slice is not finished.
     *
     * <p><b>The strict assertion is the list of deaths, not a number of survivors.</b> The production
     * policy draws with the same stream, the same denominator, the same whole-parts division and the
     * same cadence as this harness measured curve C with, so it addresses byte-identical draws and
     * any difference at all would be a difference in the policy rather than in the sampling.
     * Comparing survival to a tolerance instead would let a curve that had genuinely drifted pass
     * as a match, which is the one outcome this test exists to prevent.
     *
     * <p>The fractional figures below are pinned separately, and at the precision ADR-0044 states
     * them — three decimals — because they are the numbers a reader will quote, and a table of
     * rounded survivals is what the record froze rather than an exact count it never wrote down.
     *
     * <p>Every figure asserted here is a City States baseline model parameter measured on a
     * synthetic cohort. None is a human mortality rate and none is evidence about any real
     * population.
     */
    @Test
    void theShippedPolicyReproducesTheFrozenSurvivalCurve() {
        Curve production = productionCurve();
        List<Long> productionAges = simulate(production);

        System.out.printf(Locale.ROOT,
                "%n=== A5.3 production policy reproduces ADR-0044 curve C ===%n");
        report(production);

        org.junit.jupiter.api.Assertions.assertEquals(simulate(candidates().get(2)),
                productionAges,
                "the shipped table must select exactly the same people in exactly the same windows"
                        + " as the researched candidate the record chose — same deaths, same ages,"
                        + " same order, with no tolerance anywhere in the comparison");

        for (long[] frozen : new long[][] {{1L, 988L}, {15L, 968L}, {45L, 861L}, {60L, 633L},
                {75L, 155L}, {90L, 4L}}) {
            double actual = rate(survivingAt(productionAges, frozen[0]));
            org.junit.jupiter.api.Assertions.assertEquals(frozen[1] / 1_000.0, actual, 0.0005,
                    "survival to age " + frozen[0] + " is the frozen " + (frozen[1] / 1_000.0)
                            + ", which is what the ADR-0044 table states");
        }

        org.junit.jupiter.api.Assertions.assertEquals(58.4, production.ageAtDeath(productionAges, 0.5),
                0.05, "the mean age at death is the frozen 58.4, and it is the one number a"
                        + " reader will quote, so it is pinned to the tenth of a year");
        org.junit.jupiter.api.Assertions.assertEquals(62.0, production.ageAtDeath(productionAges, 0.5, true),
                0.5, "and the median is 62.0, reported because the mean alone would let a reader"
                        + " assume the deaths are symmetric about it when they are not");
        org.junit.jupiter.api.Assertions.assertEquals(244, inRegion(productionAges, 0L, 1L),
                "244 deaths under one is the frozen figure, and it is why band one is not zero");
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

    /**
     * The result of one undated-cohort run, in the units an undated cohort actually has.
     *
     * @param deaths how many of the cohort died inside the run
     * @param cohort the cohort size, so every rate below is a fraction of something stated
     * @param deathWindowById the window each person died in, or -1 for a survivor
     * @param medianWindow the median window survived by those who died, or -1 for an empty run
     * @param windowsPerYear the windows in one logical year, for converting windows to years
     */
    private record Undated(int deaths, int cohort, long[] deathWindowById, long medianWindow,
            int windowsPerYear) {

        /**
         * The annual death rate, per 1,000 people.
         *
         * <p>The cohort is exposed for {@link #YEARS} years, so a fraction of the cohort that died
         * is a fraction that died <i>over ninety-five years</i> and has to be divided by them. There
         * is no per-year multiplier: the exposure is already in the denominator.
         */
        double deathsPerThousandPerYear() {
            return deaths / (double) cohort * 1_000.0 / YEARS;
        }

        /** How many years the median person who died survived, rather than how old they were. */
        double medianYearsSurvived() {
            return medianWindow / (double) windowsPerYear;
        }

        /** The fraction still alive after the given number of windows. */
        double survivingFractionAfter(long windows) {
            int alive = 0;
            for (long deathWindow : deathWindowById) {
                if (deathWindow < 0L || deathWindow >= windows) {
                    alive++;
                }
            }
            return alive / (double) cohort;
        }
    }

    /**
     * Runs a cohort of people <b>the model cannot date</b> forward at one flat hazard.
     *
     * <p>The same addressed draw, the same stream, the same 30-day boundary and the same cohort
     * method as the dated simulation above, with exactly one difference: the hazard never changes,
     * because an undated person has no age for it to change with. What is recorded is the window
     * each person survived, not an age, and the two are not the same quantity — one is how long the
     * world kept somebody, the other would be a biography the model does not have.
     */
    private static Undated simulateUndated(long annualHazardPpm) {
        SimulationRandom random = new SimulationRandom(0x1D3E1717L);
        long perWindow = annualHazardPpm / WINDOWS_PER_YEAR;
        long[] deathWindowById = new long[COHORT];
        java.util.Arrays.fill(deathWindowById, -1L);
        int totalWindows = WINDOWS_PER_YEAR * YEARS;

        for (int window = 0; window < totalWindows; window++) {
            long boundaryTick = (long) window * WINDOW_TICKS;
            for (int id = 0; id < COHORT; id++) {
                if (deathWindowById[id] >= 0L) {
                    continue;
                }
                if (random.nextLong(DENOMINATOR, MORTALITY_STREAM, boundaryTick, id) < perWindow) {
                    deathWindowById[id] = window;
                }
            }
        }

        int died = 0;
        List<Long> windowsSurvived = new ArrayList<>();
        for (long deathWindow : deathWindowById) {
            if (deathWindow >= 0L) {
                died++;
                windowsSurvived.add(deathWindow);
            }
        }
        windowsSurvived.sort(Long::compareTo);
        long medianWindow = windowsSurvived.isEmpty() ? -1L
                : windowsSurvived.get(windowsSurvived.size() / 2);
        return new Undated(died, COHORT, deathWindowById, medianWindow, WINDOWS_PER_YEAR);
    }

    /** The deaths one 30-day window holds in a fully undated population of the given size. */
    private static int expectedDeathsInOneWindow(int population, long annualHazardPpm) {
        long perWindow = annualHazardPpm / WINDOWS_PER_YEAR;
        return (int) (population * perWindow / DENOMINATOR);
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
