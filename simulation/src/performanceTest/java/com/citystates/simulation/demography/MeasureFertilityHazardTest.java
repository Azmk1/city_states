package com.citystates.simulation.demography;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;
import com.citystates.simulation.SimulationContext;
import com.citystates.simulation.SimulationRandom;
import com.citystates.simulation.SimulationTime;
import com.citystates.simulation.WorldPosition;
import com.citystates.simulation.WorldSimulation;
import com.citystates.simulation.WorldView;
import com.citystates.simulation.building.Buildings;
import com.citystates.simulation.data.SimulationData;
import com.citystates.simulation.history.HistoricalFact;
import com.citystates.simulation.history.PersonBorn;
import com.citystates.simulation.history.WorldHistory;
import com.citystates.simulation.household.Household;
import com.citystates.simulation.household.HouseholdId;
import com.citystates.simulation.household.Households;
import com.citystates.simulation.person.BiologicalSex;
import com.citystates.simulation.person.HumanTime;
import com.citystates.simulation.person.Occupation;
import com.citystates.simulation.person.Person;
import com.citystates.simulation.person.PersonId;
import com.citystates.simulation.person.PersonLocation;
import com.citystates.simulation.person.Persons;
import com.citystates.simulation.resource.ResourceLedger;
import com.citystates.simulation.settlement.Settlement;
import com.citystates.simulation.settlement.SettlementId;
import com.citystates.simulation.settlement.Settlements;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;

/**
 * What the base hazard actually produces, measured before it is frozen.
 *
 * <p><b>The question.</b> A4.6 needs one number — the per-window chance that an eligible pair
 * conceives — and a number chosen by taste is a number nobody can argue with, which is exactly why
 * it is the wrong way to choose one. This harness runs the <b>production rule</b> over a long
 * deterministic world at four candidate hazards and reports what each produces: completed children
 * per pair over a continuously in-window span, births per thousand living people per logical year,
 * and when the world's births stop. It exists so the frozen constant has a figure behind it instead
 * of an intuition.
 *
 * <p><b>Nothing here is a stand-in for the rule.</b> A4.1 was explicit that a characterisation needs a
 * shape rather than a policy — and the shape is production code now, so the sweep runs
 * {@link FertilitySubsystem} itself. Only the hazard's numerator varies, and it varies because a
 * constant is what the sweep is choosing; every other decision is the production one, reached through
 * {@link FertilityV1Policy}. A mirrored traversal here would be a second implementation of the rule
 * and a second thing to keep true.
 *
 * <p><b>Windows are stepped, not ticked.</b> The harness advances the clock with
 * {@link WorldSimulation#restoreTick} and processes one boundary at a time rather than calling
 * {@code tick()} hundreds of millions of times. That is exact rather than an approximation: between
 * boundaries the fertility subsystem performs no work at all, a property
 * {@code FertilitySubsystemTest} pins independently, and this harness registers no other subsystem,
 * so there is nothing for the skipped ticks to have done. It is the same code path a restarted server
 * takes, which is why it is also the honest way to run a calibration.
 *
 * <p><b>Two worlds, because one number cannot answer both questions.</b>
 *
 * <ol>
 *   <li><b>The held span.</b> Adults opened at 20 completed years and run for 24 years, so every adult
 *       is inside the fertility window at every single boundary and the only thing limiting the rate
 *       is the spacing rule. That makes "children per pair" a direct reading of the hazard with the
 *       age window removed as a confound. No real cohort is like this and none is claimed to be.
 *   <li><b>The ageing cohort.</b> Adults spread across a whole lifetime, so pairs enter and leave the
 *       window as time passes. This is what a Campaign A world is, and its most important output is
 *       not a rate: it is that the births <b>stop</b>. A4 forms no pairs and nothing gives a newborn a
 *       spouse, so once the founding cohort has passed through the window the world produces nobody.
 *       The harness asserts that age-out rather than printing a flat rate nobody could act on.
 * </ol>
 *
 * <p><b>Not a benchmark, and no demographic claim.</b> These are City States model parameters, not
 * statistics about any population. Nothing here comes from demographic literature, and a number in
 * this output may not be reported as an observed human fertility rate. What the sweep can honestly
 * establish is the narrow thing it exists for: that the chosen constant does not make a nonsense
 * world, and that the alternatives differ in the direction and rough size the ADR argues about.
 */
class MeasureFertilityHazardTest {

    /**
     * The hazard this run measures, in parts per {@link FertilityV1Policy#BASE_HAZARD_DENOMINATOR}.
     *
     * <p>Read from the policy rather than supplied, and that is deliberate. A sweep of a <b>frozen
     * constant</b> is only honest if each figure comes from a build that has that constant compiled
     * in, so this harness reports exactly one hazard and the sweep is run four times — once per
     * candidate value, editing {@code FertilityV1Policy.BASE_HAZARD_NUMERATOR} and re-running. A
     * parameter passed into a mirrored traversal would report the mirror's arithmetic, and the whole
     * point of measuring before freezing is to measure the thing that will actually run.
     */
    private static final long HAZARD = FertilityV1Policy.BASE_HAZARD_NUMERATOR;

    private static final long WINDOW_TICKS = FertilityV1Policy.EVALUATION_WINDOW_TICKS;

    private static final int WINDOWS_PER_YEAR =
            (int) (HumanTime.DAYS_PER_YEAR / FertilityV1Policy.EVALUATION_WINDOW_DAYS);

    /**
     * Years a held adult spends continuously inside the fertility window.
     *
     * <p>An adult opened at 20 leaves the window at 45, so 24 years is the longest run over which
     * every adult is eligible at every single boundary. Anything longer would let the age window,
     * rather than the hazard, start limiting the output, and removing that confound is the entire
     * reason this world exists.
     */
    private static final int HELD_SPAN_YEARS = 24;

    /** The completed age every held adult is opened at, comfortably inside the window. */
    private static final long HELD_OPENING_AGE_YEARS = 20L;

    /** The age range the ageing cohort's initial ages are spread across. */
    private static final int COHORT_AGE_SPAN_YEARS = 80;

    /** How long the ageing world is run, long enough for every founding pair to leave the window. */
    private static final int COHORT_RUN_YEARS = 60;

    /**
     * Pairs in the calibration worlds.
     *
     * <p>Large enough that a window's births are not handfuls of rounding accidents, small enough
     * that four hazards over thousands of windows finish in seconds. Every figure printed is
     * per-pair or per-thousand, so the absolute size moves the variance and not the shape.
     */
    private static final int PAIRS = 400;

    /**
     * The tick the calibration worlds open at.
     *
     * <p>Far enough in that the oldest adult in the ageing cohort still has a positive birth tick —
     * {@code SimulationTime} refuses a negative one — and, crucially, an exact multiple of the window
     * length. The second half is not tidiness: the subsystem fires on {@code tick % interval == 0}, so
     * a world opened off-boundary would never evaluate at all and the whole sweep would silently
     * measure an empty rule.
     */
    private static final long WORLD_OPENING_TICK =
            (COHORT_AGE_SPAN_YEARS * HumanTime.TICKS_PER_YEAR / WINDOW_TICKS + 1L) * WINDOW_TICKS;

    @Test
    void reportTheOutputThisHazardProduces() {
        Held held = heldSpan();
        Cohort cohort = ageingCohort();

        System.out.printf(Locale.ROOT, "%n=== fertility hazard measurement (A4.6) ===%n");
        System.out.printf(Locale.ROOT,
                "window=%d days  age=[%d,%d)  spacing=%d days  denominator=%d  pairs=%d%n",
                FertilityV1Policy.EVALUATION_WINDOW_DAYS, FertilityV1Policy.MINIMUM_FERTILE_AGE_YEARS,
                FertilityV1Policy.MAXIMUM_FERTILE_AGE_YEARS, FertilityV1Policy.MINIMUM_SPACING_DAYS,
                FertilityV1Policy.BASE_HAZARD_DENOMINATOR, PAIRS);
        System.out.printf(Locale.ROOT, "%nhazard=%d%n", HAZARD);
        System.out.printf(Locale.ROOT, "  held    kids/pair over %d in-window years = %.2f%n",
                HELD_SPAN_YEARS, held.births() / (double) PAIRS);
        System.out.printf(Locale.ROOT, "  held    kids/pair per year            = %.3f%n",
                held.births() / (double) PAIRS / HELD_SPAN_YEARS);
        System.out.printf(Locale.ROOT,
                "  held    eligible opportunities/pair/year = %d (365 days / %d-day window)%n",
                WINDOWS_PER_YEAR, FertilityV1Policy.EVALUATION_WINDOW_DAYS);
        System.out.printf(Locale.ROOT,
                "  held    mean gap between two children  = %.0f days  (%.2f years)%n",
                held.meanIntervalDays(), held.meanIntervalDays() / HumanTime.DAYS_PER_YEAR);
        System.out.printf(Locale.ROOT,
                "  held    median gap between two children = %.0f days  (%.2f years)%n",
                held.medianIntervalDays(), held.medianIntervalDays() / HumanTime.DAYS_PER_YEAR);
        System.out.printf(Locale.ROOT,
                "  held    shortest gap observed          = %d days%n", held.shortestIntervalDays());
        System.out.printf(Locale.ROOT,
                "  held    of that gap, spacing floor     = %d days (%.0f%%)%n",
                FertilityV1Policy.MINIMUM_SPACING_DAYS,
                FertilityV1Policy.MINIMUM_SPACING_DAYS / held.meanIntervalDays() * 100.0);
        System.out.printf(Locale.ROOT,
                "  held    and stochastic excess         = %.0f days (%.0f%%)%n",
                held.meanIntervalDays() - FertilityV1Policy.MINIMUM_SPACING_DAYS,
                (held.meanIntervalDays() - FertilityV1Policy.MINIMUM_SPACING_DAYS)
                        / held.meanIntervalDays() * 100.0);
        System.out.printf(Locale.ROOT, "  cohort  births per 1000 living per year = %.2f%n",
                cohort.birthsPerThousandLivingPerYear());
        System.out.printf(Locale.ROOT, "  cohort  total births over %d years      = %d%n",
                COHORT_RUN_YEARS, cohort.births());
        System.out.printf(Locale.ROOT, "  cohort  last birth in                   = year %s%n",
                cohort.lastBirthYear() < 0 ? "none" : String.valueOf(cohort.lastBirthYear()));
        System.out.printf(Locale.ROOT,
                "%nheld: %d pairs opened at %d completed years and run for %d years, so every adult is"
                        + " eligible at every boundary and the only limit on the rate is the %d-day"
                        + " spacing rule.%n",
                PAIRS, HELD_OPENING_AGE_YEARS, HELD_SPAN_YEARS, FertilityV1Policy.MINIMUM_SPACING_DAYS);
        System.out.printf(Locale.ROOT,
                "cohort: %d pairs whose ages are spread across a lifetime, so births rise and then stop."
                        + " A4 forms no pairs and nothing gives a newborn a spouse, so the world's"
                        + " births end when its founding cohort leaves the window; that is Campaign A"
                        + " behaving as specified, not a defect.%n", PAIRS);

        assertTrue(held.births() > 0,
                "a hazard of " + HAZARD + " must produce children over a 24-year span: a rule that never"
                        + " fires is not a conservative baseline, it is a dead one");
    }

    /**
     * The two limits on the rate are separable, and this measures both.
     *
     * <p><b>Spacing is a floor; the hazard is the wait after it.</b> A pair cannot draw again until
     * 730 days have passed, and then faces one draw per window until it conceives. Those are different
     * mechanisms and they have been conflated in the prose this harness supports, so the decomposition
     * is asserted here rather than argued: the shortest gap any pair in 400 ever showed is the floor
     * itself, and the mean gap is the floor plus a real wait — which is the evidence that a hazard
     * choice is still a choice, and by how much.
     */
    @Test
    void theGapBetweenTwoChildrenIsTheSpacingFloorPlusARealStochasticWait() {
        Held held = heldSpan();

        assertEquals(firstWindowAtOrPastSpacing(), held.shortestIntervalDays(),
                "the shortest gap 400 pairs produced over 24 years is the first whole 30-day window at"
                        + " or past the 730-day floor — " + firstWindowAtOrPastSpacing() + " days, not"
                        + " 730. A pair is only ever offered a draw on a window boundary, so the floor"
                        + " is quantised upward and the real minimum is a little longer than the"
                        + " policy states. This is the model being coarse on purpose, and the number a"
                        + " reader should plan against is the one measured here");
        assertTrue(held.meanIntervalDays() > FertilityV1Policy.MINIMUM_SPACING_DAYS,
                "and the mean gap exceeds the floor by a real margin ("
                        + String.format(Locale.ROOT, "%.0f", held.meanIntervalDays())
                        + " days against a floor of " + FertilityV1Policy.MINIMUM_SPACING_DAYS
                        + "), because after spacing expires the pair still has to win a draw: if this"
                        + " were not true the hazard would not be a parameter at all");
        assertTrue(held.medianIntervalDays() <= held.meanIntervalDays() + 1.0,
                "and the distribution is right-skewed rather than uniform, because the wait after"
                        + " spacing is geometric: a few pairs wait many windows and pull the mean up");
    }

    /**
     * The ageing cohort runs out of pairs and stops producing, well before the run ends.
     *
     * <p>This is the finding Campaign A owes the next slice, so it is asserted rather than printed: a
     * fertility rule that produced forever would mean something the model does not have was
     * replacing the aged-out pairs.
     */
    @Test
    void theAgeingCohortRunsOutOfPairsAndStopsProducing() {
        Cohort cohort = ageingCohort();

        assertTrue(cohort.births() > 0, "a lifetime-spanning cohort must produce births");
        assertTrue(cohort.lastBirthYear() >= 0 && cohort.lastBirthYear() < COHORT_RUN_YEARS - 10,
                "the cohort should finish producing long before a " + COHORT_RUN_YEARS + "-year run"
                        + " ends (last birth in year " + cohort.lastBirthYear() + "): A4 forms no"
                        + " pairs, so nothing replaces the pairs that age out");
        assertEquals(0, cohort.birthsInLastTenYears(),
                "a world whose pairs have all left the window produces nobody at all, and that end"
                        + " state is exactly what Campaign B's pairing and A6's founding population"
                        + " exist to remove");
    }

    /**
     * Every birth in the sweep went through the canonical transaction.
     *
     * <p>The measurement counts {@code PersonBorn} facts, which only the canonical birth transaction
     * appends, so a rule that bypassed the seam and wrote an identity directly would show up as a
     * count of children and no count of facts. This pins that the sweep runs on the real path rather
     * than on a shortcut that happens to produce a similar number.
     */
    @Test
    void everyBirthInTheSweepWentThroughTheCanonicalTransaction() {
        World world = heldWorld(PAIRS);
        int factsBefore = births(world.simulation());
        for (int window = 0; window < WINDOWS_PER_YEAR * 6; window++) {
            stepOneWindow(world);
        }
        int children = 0;
        for (Person person : world.simulation().persons().all()) {
            if (person.parents().size() == 2) {
                children++;
            }
        }
        int facts = births(world.simulation()) - factsBefore;

        assertTrue(children > 0, "six years of eligible pairs must produce children at this hazard");
        assertEquals(children, facts,
                "a committed child earns exactly one PersonBorn fact, so the number of children and the"
                        + " number of facts are the same number");
        assertEquals(children, world.simulation().persons().size() - PAIRS * 2,
                "and every child is an identity, which is what 'no anonymous humans' has to mean");
    }

    // --- the two worlds -----------------------------------------------------------------------------

    /**
     * Advances the clock exactly one fertility boundary and lets the world do what it does there.
     *
     * <p>{@code restoreTick(t)} leaves {@code t + 1} as the next processed tick, so restoring to one
     * before the boundary and ticking processes the boundary itself. The fertility subsystem proposes,
     * the tick drains, and the canonical batched birth transaction commits — the production path, with
     * the harness taking no part in the decision or the commit.
     */
    private static void stepOneWindow(World world) {
        long boundary = world.tick() + WINDOW_TICKS;
        world.simulation().restoreTick(boundary - 1L);
        world.simulation().tick();
        world.tick = boundary;
    }

    /** Total births committed, measured as canonical {@code PersonBorn} facts. */
    private static int births(WorldSimulation simulation) {
        int born = 0;
        for (HistoricalFact fact : simulation.history().all()) {
            if (fact instanceof PersonBorn) {
                born++;
            }
        }
        return born;
    }

    /**
     * The held world: every adult opened at 20 completed years, run for the whole in-window span.
     *
     * <p>No re-dating is needed and none happens. A newborn cannot be made eligible by anything this
     * era owns, so the children born here accumulate, and the adults they were born beside age at
     * exactly the rate the clock sets. Twenty-four years of that is twenty-four years of windows in
     * which every founding pair is eligible.
     */
    private static Held heldSpan() {
        World world = heldWorld(PAIRS);
        int committed = world.runFor(WINDOWS_PER_YEAR * HELD_SPAN_YEARS);
        return new Held(committed, gapsInDays(world.simulation()));
    }

    /**
     * Every gap between two consecutive children of the same pair, in whole days.
     *
     * <p>Read from the committed children rather than from the rule, so these are the intervals the
     * world actually contains: a pair is identified by its two parent ids in either order, because a
     * birth records them in the order the proposal named them and the two orders need not agree.
     */
    private static List<Long> gapsInDays(WorldSimulation simulation) {
        Map<Long, List<Long>> birthTicksByPair = new HashMap<>();
        for (Person person : simulation.persons().all()) {
            if (person.parents().size() == 2 && person.birthAt().isPresent()) {
                long first = Math.min(person.parents().get(0).value(), person.parents().get(1).value());
                long second = Math.max(person.parents().get(0).value(), person.parents().get(1).value());
                birthTicksByPair.computeIfAbsent(first * 1_000_003L + second,
                        ignored -> new ArrayList<>()).add(person.birthAt().orElseThrow().tick());
            }
        }
        List<Long> gaps = new ArrayList<>();
        for (List<Long> ticks : birthTicksByPair.values()) {
            Collections.sort(ticks);
            for (int i = 1; i < ticks.size(); i++) {
                gaps.add((ticks.get(i) - ticks.get(i - 1)) / SimulationTime.TICKS_PER_DAY);
            }
        }
        return gaps;
    }

    /**
     * The ageing world: initial ages spread across a lifetime, so pairs enter and leave the window.
     *
     * <p>This is the shape the era's real world has, and it is why the harness reports both a rate and
     * a <i>stopping year</i>: in a world with no mortality and no pairing, a flat rate is not a thing
     * that exists.
     */
    private static Cohort ageingCohort() {
        World world = cohortWorld(PAIRS, true);
        int livingAtStart = living(world.simulation());
        int birthsAtStart = births(world.simulation());
        int total = 0;
        int lastBirthYear = -1;
        int birthsInLastTenYears = 0;

        for (int year = 0; year < COHORT_RUN_YEARS; year++) {
            world.runFor(WINDOWS_PER_YEAR);
            int thisYear = births(world.simulation()) - birthsAtStart - total;
            total += thisYear;
            if (thisYear > 0) {
                lastBirthYear = year;
            }
            if (year >= COHORT_RUN_YEARS - 10) {
                birthsInLastTenYears += thisYear;
            }
        }
        return new Cohort(total, lastBirthYear, birthsInLastTenYears,
                total / (double) livingAtStart / COHORT_RUN_YEARS * 1_000.0);
    }

    /**
     * The shortest gap the cadence can actually express, in days.
     *
     * <p>Eligibility is decided on a 30-day boundary and a birth is dated at a boundary, so the
     * spacing floor of 730 days is only reachable in multiples of 30: the first window at or past it
     * is 25 windows, or 750 days. Every gap this harness measures is a multiple of 30 for the same
     * reason, and the policy's constant is a lower bound on the real interval rather than the value
     * a reader should expect to observe.
     */
    private static long firstWindowAtOrPastSpacing() {
        return (long) Math.ceil(FertilityV1Policy.MINIMUM_SPACING_DAYS
                / (double) FertilityV1Policy.EVALUATION_WINDOW_DAYS)
                * FertilityV1Policy.EVALUATION_WINDOW_DAYS;
    }

    private static int living(WorldSimulation simulation) {
        int living = 0;
        for (Person person : simulation.persons().all()) {
            if (person.alive()) {
                living++;
            }
        }
        return living;
    }

    // --- worlds -------------------------------------------------------------------------------------

    /**
     * The held world's output, and the shape of the gaps between one child and the next.
     *
     * <p>The gap statistics are what separate the two limits on the rate. {@code meanIntervalDays}
     * above {@code MINIMUM_SPACING_DAYS} means the hazard is doing real work; equal to it would mean
     * every pair conceived the instant its spacing expired and the constant was decorative.
     */
    private record Held(int births, List<Long> gaps) {

        double meanIntervalDays() {
            if (gaps.isEmpty()) {
                return Double.NaN;
            }
            long total = 0L;
            for (long gap : gaps) {
                total += gap;
            }
            return total / (double) gaps.size();
        }

        double medianIntervalDays() {
            if (gaps.isEmpty()) {
                return Double.NaN;
            }
            List<Long> sorted = new ArrayList<>(gaps);
            Collections.sort(sorted);
            int middle = sorted.size() / 2;
            return sorted.size() % 2 == 1
                    ? sorted.get(middle)
                    : (sorted.get(middle - 1) + sorted.get(middle)) / 2.0;
        }

        long shortestIntervalDays() {
            long shortest = Long.MAX_VALUE;
            for (long gap : gaps) {
                shortest = Math.min(shortest, gap);
            }
            return shortest;
        }
    }

    private record Cohort(int births, int lastBirthYear, int birthsInLastTenYears,
            double birthsPerThousandLivingPerYear) {
    }

    /**
     * One calibration world and the clock position the harness has stepped it to.
     *
     * <p>The clock is tracked here rather than read back from the simulation because
     * {@code SimulationContext} moves time through a package-private setter only
     * {@code WorldSimulation} may call, and the harness reaches the same state through the public
     * {@code restoreTick} a restart uses. Nothing else needs the position.
     */
    private static final class World {

        private final WorldSimulation simulation;
        private long tick;

        private World(WorldSimulation simulation, long openingTick) {
            this.simulation = simulation;
            this.tick = openingTick;
            simulation.restoreTick(openingTick);
        }

        private WorldSimulation simulation() {
            return simulation;
        }

        private long tick() {
            return tick;
        }

        /** Processes that many fertility boundaries, one clock step at a time. */
        private int runFor(int windows) {
            int before = births(simulation);
            for (int window = 0; window < windows; window++) {
                long boundary = tick + WINDOW_TICKS;
                simulation.restoreTick(boundary - 1L);
                simulation.tick();
                tick = boundary;
            }
            return births(simulation) - before;
        }
    }

    /** The held world: every adult opened at 20 completed years before the first window. */
    private static World heldWorld(int pairs) {
        return cohortWorld(pairs, false);
    }

    /**
     * A world of {@code pairs} two-person households, one male and one female each, in one settlement.
     *
     * <p>Every pair is clean on purpose. This harness measures the hazard, and mixing in unknown
     * biology, split households or unknown ages would scale the output by a fraction whose only effect
     * is to make the figure harder to read. The reasons a pair is skipped are tested where they
     * belong, against the production predicate, in {@code FertilitySubsystemTest}.
     *
     * @param spread whether initial ages are spread across a lifetime, or every adult is opened at
     *     the same age
     */
    private static World cohortWorld(int pairs, boolean spread) {
        List<Person> people = new ArrayList<>(pairs * 2);
        List<Household> households = new ArrayList<>(pairs);
        for (int pair = 0; pair < pairs; pair++) {
            PersonId first = PersonId.of(pair * 2L + 1L);
            PersonId second = PersonId.of(pair * 2L + 2L);
            long firstAge = spread ? pair % COHORT_AGE_SPAN_YEARS : HELD_OPENING_AGE_YEARS;
            long firstBirth = WORLD_OPENING_TICK - firstAge * HumanTime.TICKS_PER_YEAR;
            people.add(adult(first, firstBirth, BiologicalSex.MALE, second, true));
            people.add(adult(second, firstBirth - HumanTime.TICKS_PER_YEAR, BiologicalSex.FEMALE,
                    first, false));
            households.add(new Household(HouseholdId.of(pair + 1L), SettlementId.of(1L),
                    List.of(first, second), Optional.empty()));
        }
        return world(people, households);
    }

    private static Person adult(PersonId id, long birthTick, BiologicalSex sex, PersonId spouse,
            boolean ownsLink) {
        return new Person(id, Optional.of("Adult " + id.value()), SettlementId.of(1L), true, 0L, false,
                List.of(), ownsLink ? Optional.of(spouse) : Optional.empty(),
                Optional.of(SimulationTime.of(birthTick)), PersonLocation.atSettlement(),
                Occupation.UNASSIGNED, Optional.of(sex));
    }

    private static World world(List<Person> people, List<Household> households) {
        List<Person> ordered = List.copyOf(people);
        // The settlement's count is a projection of the living identities, so the fixture states the
        // real one rather than letting the load path correct it: a calibration world that had to be
        // repaired on construction would be partly measuring the repair.
        Settlement settlement = new Settlement(SettlementId.of(1L), "Cohortia", SimulationTime.of(100L),
                WorldPosition.overworld(0, 0), ordered.size(), Settlement.MAX_CAPACITY,
                ResourceLedger.EMPTY);
        SimulationContext context = new SimulationContext(SimulationTime.of(WORLD_OPENING_TICK), NO_WORLD,
                Settlements.restore(List.of(settlement)), WorldHistory.restore(List.of()),
                new SimulationRandom(SimulationData.DEFAULT_SEED), Persons.restore(ordered),
                Buildings.empty(), Households.restore(households));
        return new World(new WorldSimulation(context, List.of(new FertilitySubsystem())),
                WORLD_OPENING_TICK);
    }

    /**
     * The world is never consulted by anything measured here, so any read of it throws rather than
     * quietly costing time. A demographic outcome that could be satisfied by the Minecraft world would
     * be a rule that could be, and that is a law rather than an optimisation.
     */
    private static final WorldView NO_WORLD = new WorldView() {

        @Override
        public long worldGameTime() {
            throw new AssertionError("the simulation must not read the Minecraft clock");
        }

        @Override
        public boolean isChunkLoaded(int chunkX, int chunkZ) {
            throw new AssertionError("the simulation must not inspect or load chunks");
        }
    };
}
