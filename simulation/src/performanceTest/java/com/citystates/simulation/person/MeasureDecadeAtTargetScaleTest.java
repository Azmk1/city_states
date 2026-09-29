package com.citystates.simulation.person;

import com.citystates.simulation.SimulationContext;
import com.citystates.simulation.SimulationRandom;
import com.citystates.simulation.SimulationTime;
import com.citystates.simulation.Subsystem;
import com.citystates.simulation.WorldSimulation;
import com.citystates.simulation.building.Buildings;
import com.citystates.simulation.building.ConstructionSubsystem;
import com.citystates.simulation.data.SimulationData;
import com.citystates.simulation.demography.FertilitySubsystem;
import com.citystates.simulation.demography.FertilityV1Policy;
import com.citystates.simulation.demography.MortalitySubsystem;
import com.citystates.simulation.demography.MortalityV1Policy;
import com.citystates.simulation.history.HistoricalFact;
import com.citystates.simulation.history.PersonBorn;
import com.citystates.simulation.history.PersonDied;
import com.citystates.simulation.history.WorldHistory;
import com.citystates.simulation.household.HouseholdId;
import com.citystates.simulation.household.Households;
import com.citystates.simulation.settlement.FoodProductionSubsystem;
import com.citystates.simulation.settlement.HouseholdConsumptionSubsystem;
import com.citystates.simulation.settlement.Settlement;
import com.citystates.simulation.settlement.SettlementId;
import com.citystates.simulation.settlement.Settlements;
import com.citystates.simulation.settlement.SubsistenceDriftSubsystem;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.Set;
import org.junit.jupiter.api.Test;

/**
 * A decade of unattended simulated time at the Roadmap I capacity target, measured rather than
 * extrapolated: what the demographic horizon costs, whether it stays inside the triggers the era
 * recorded for it, whether a save and a restart in the middle changes a single outcome, and what the
 * ordinary daily work costs beside it.
 *
 * <h2>What "a decade at the target scale" is, exactly</h2>
 *
 * <p>Roadmap I's [§9a](../../../../../../../../docs/ROADMAP.md#9a-the-target-scale-contract) contract is
 * {@link #TARGET_IDENTITIES} <b>persistent identities</b> — living and dead in one world — and not a
 * million living people, a million entities, or one settlement of a million. The fixture is therefore
 * the committed {@link IdentityScaleFixture} at its target size: five settlements' worth of people per
 * four hundred and eighty, a fifth of them dead records, three quarters of the living householded four
 * to a household, two thirds dated, a fifth in a canonical pair, and {@code Settlement.MAX_CAPACITY}
 * honoured by spreading them over one settlement per {@code PEOPLE_PER_SETTLEMENT}. Nothing in it is
 * Minecraft: the {@link IdentityScaleFixture#NO_WORLD} view throws if a rule reads the world, so a
 * measurement that depended on chunk loadedness could not run at all.
 *
 * <p><b>The decade is derived, not written down.</b> A logical year is
 * {@link HumanTime#DAYS_PER_YEAR} days, the demographic cadence is
 * {@link FertilityV1Policy#EVALUATION_WINDOW_DAYS} days and both policies are asserted to agree on it,
 * so a decade is {@code ceil(3650 / 30) = }{@link #WINDOWS} windows = {@link #DAYS} days =
 * {@link #DECADE_TICKS} ticks = {@link #YEARS}.03 logical years. The run covers ten years and the
 * rounding, and says so rather than rounding the horizon down to a tidy 121 windows.
 *
 * <h2>What is measured, and what is deliberately not</h2>
 *
 * <p><b>The demographic composition is the gate's workload.</b> Campaign A is the demographic turn:
 * the question its gate asks is whether the world's births and deaths keep turning over a decade at
 * the target scale without an operator, and the two rules that answer it are
 * {@link FertilitySubsystem} and {@link MortalitySubsystem} on their shared thirty-day boundary. Those
 * two, in the order the server registers them, are what the decade run holds. The daily work of
 * agriculture, production, consumption and subsistence is <b>not</b> run for three thousand six hundred
 * days here, and the reason is arithmetic rather than convenience: at the target scale a full in-game
 * day is recorded at 1,450–1,872 ms, so a decade of them is about ninety minutes of server-thread work
 * per run, and the harness has to be run several times and on a save/restart path as well. That daily
 * share is measured instead at one day and one window, in
 * {@link #aProductionDayAtTargetScaleCarriesTheSharedDemographicBoundary()}, with the exact production
 * composition — and the decade's total in {@code docs/PERFORMANCE.md} is presented as that measured
 * day beside the measured demographic horizon, never as a single number that was timed end to end.
 * <b>No figure here is an extrapolation of the demographic workspace</b>, and no row of a documentation
 * table may be read as one.
 *
 * <p><b>Costs are attributed rather than averaged.</b> Every tick in the decade is either a quiet tick
 * or one of the three thousand six hundred and sixty day boundaries, and a hundred and twenty-two of
 * those are also demographic boundaries. The harness times each kind separately, so the worst stall —
 * the number a player would feel — is never hidden inside a mean, and the amortised per-tick figure is
 * never reported as if it were the stall. Allocation and retained heap are recorded beside the times
 * because the repository's structural evidence has repeatedly outlived its wall clock.
 *
 * <p><b>The population is a fixture parameter and none of this is a demographic finding.</b> The ages
 * are a band spread chosen so every band is exercised, the pairs are wired so that a pair's biology is
 * readable, and the economy of births and deaths that follows is what the frozen V1 hazards do to this
 * synthetic population. Whether those hazards describe people is a different question that this file
 * cannot answer and does not ask.
 */
class MeasureDecadeAtTargetScaleTest {

    /** Roadmap I's capacity target: persistent identities, living and dead in one world. */
    private static final int TARGET_IDENTITIES = 1_000_000;

    /** The horizon the campaign's gate names: a decade of logical time. */
    private static final long YEARS = 10L;

    /** The demographic cadence, read from the policy rather than restated, and asserted agreed. */
    private static final long WINDOW_TICKS = windowTicks();

    private static final long WINDOW_DAYS = WINDOW_TICKS / SimulationTime.TICKS_PER_DAY;

    /** {@code ceil(10 * 365 / 30)} = 122: the decade, and the one day of rounding it carries. */
    private static final int WINDOWS =
            (int) Math.ceil(YEARS * HumanTime.DAYS_PER_YEAR / (double) WINDOW_DAYS);

    /** Every day in the decade, which is every day whose boundary the run has to pass. */
    private static final long DAYS = WINDOWS * WINDOW_DAYS;

    private static final long DECADE_TICKS = DAYS * SimulationTime.TICKS_PER_DAY;

    /**
     * A window boundary far enough out that the fixture's oldest people can really be eighty.
     *
     * <p>The same boundary the mortality window harness measures at, for the same reason: the model
     * refuses a birth dated after the clock, so a boundary that is too low does not fail — it quietly
     * produces a world with nobody elderly in it, and a decade of mortality over that world would
     * measure the young half of the rule only. It is a window multiple, so the run starts a whole
     * window before the first boundary it processes and every boundary in the run is a boundary.
     */
    private static final long START_TICK = WINDOW_TICKS * 2_000L;

    /**
     * Where the restart run splits the decade: half of {@link #WINDOWS}, rounded to the window, so the
     * two halves are a contiguous 61 + 61 and the joined run covers exactly the same boundaries.
     */
    private static final int HALF_WINDOWS = WINDOWS / 2;

    // --- the gate run ------------------------------------------------------------------------------

    /**
     * A decade of fertility and mortality at a million identities, with every cost attributed.
     *
     * <p>Reports, for the whole horizon: births and deaths committed, the living and persistent
     * population at both ends, history growth, the worst and median stall of a demographic boundary,
     * the same for an ordinary day, the amortised per-tick cost, allocation, retained heap, and the
     * population invariants at every one of the hundred and twenty-two boundaries.
     */
    @Test
    void aDecadeAtTargetScaleIsRunAndItsCostsAttributed() {
        IdentityScaleFixture.Lists lists =
                IdentityScaleFixture.demographic(TARGET_IDENTITIES, START_TICK);
        IdentityScaleFixture.World world = IdentityScaleFixture.world(lists);
        WorldSimulation simulation = new WorldSimulation(contextFor(world, START_TICK - WINDOW_TICKS),
                demographicComposition());

        long heapBefore = IdentityScaleFixture.usedHeapAfterGc();
        Census start = census(simulation);
        PairCensus pairsAtStart = pairCensus(simulation, START_TICK);
        long factsAtStart = simulation.history().size();
        long allocatedAtStart = allocatedBytes();

        reportHeader("the Campaign A demographic horizon, unattended");
        reportFixture(start, pairsAtStart, factsAtStart);

        Decade decade = runDecade(simulation, 0, WINDOWS, factsAtStart);

        Census end = census(simulation);
        PairCensus pairsAtEnd = pairCensus(simulation, simulation.tickCount());
        long heapAfter = IdentityScaleFixture.usedHeapAfterGc();
        long allocated = allocatedBytes() - allocatedAtStart;

        reportDecade(decade, start, end, pairsAtStart, pairsAtEnd, factsAtStart, heapBefore, heapAfter,
                allocated);
        assertInvariants(decade, start, end);
        assertTheHarnessMeasuredSomething(start, decade, pairsAtStart);
        assertEveryNewIdentityIsReal(simulation, TARGET_IDENTITIES);
    }

    // --- the restart run ---------------------------------------------------------------------------

    /**
     * The strongest integration proof the campaign has: a decade run straight through, and the same
     * decade interrupted halfway by a capture and a real load, ending byte-identical.
     *
     * <p>The interruption is the production path and nothing else: {@code captureSnapshot()} builds the
     * document a save would write, and the resumed world is built from that document through the real
     * restore constructors, restored to its own tick, and run for the remaining windows. Both runs end
     * at the same tick with the same history, the same identities, the same households and the same
     * settlement counts, and the comparison is the documents themselves rather than a handful of
     * totals, so a divergence anywhere in a million records fails it.
     */
    @Test
    void aSaveAndRestartHalfwayMatchesAnUninterruptedDecade() {
        IdentityScaleFixture.Lists lists =
                IdentityScaleFixture.demographic(TARGET_IDENTITIES, START_TICK);

        WorldSimulation straightThrough =
                new WorldSimulation(contextFor(IdentityScaleFixture.world(lists), START_TICK - WINDOW_TICKS),
                        demographicComposition());
        runDecade(straightThrough, 0, WINDOWS, straightThrough.history().size());
        SimulationData uninterrupted = straightThrough.captureSnapshot().document();

        WorldSimulation firstHalf =
                new WorldSimulation(contextFor(IdentityScaleFixture.world(lists), START_TICK - WINDOW_TICKS),
                        demographicComposition());
        runDecade(firstHalf, 0, HALF_WINDOWS, firstHalf.history().size());

        long captureStart = System.nanoTime();
        SimulationData halfway = firstHalf.captureSnapshot().document();
        long captureNanos = System.nanoTime() - captureStart;

        long loadStart = System.nanoTime();
        WorldSimulation secondHalf = restore(halfway, demographicComposition());
        long loadNanos = System.nanoTime() - loadStart;

        runDecade(secondHalf, HALF_WINDOWS, WINDOWS - HALF_WINDOWS, secondHalf.history().size());
        SimulationData interrupted = secondHalf.captureSnapshot().document();

        System.out.printf(Locale.ROOT,
                "%n=== a decade interrupted halfway by a save and a restart ===%n"
                        + "split at window %d of %d, tick %d; capture of a %d-identity world %.1f ms,"
                        + " the load %.1f ms%n"
                        + "uninterrupted: tick %d, identities %d, history %d, settlements %d%n"
                        + "interrupted:   tick %d, identities %d, history %d, settlements %d%n",
                HALF_WINDOWS, WINDOWS, halfway.tick(), halfway.people().size(),
                captureNanos / 1_000_000.0, loadNanos / 1_000_000.0,
                uninterrupted.tick(), uninterrupted.people().size(), uninterrupted.history().size(),
                uninterrupted.settlements().size(),
                interrupted.tick(), interrupted.people().size(), interrupted.history().size(),
                interrupted.settlements().size());

        if (!uninterrupted.equals(interrupted)) {
            throw new AssertionError("a decade interrupted by a save and a load ended different from the"
                    + " same decade run straight through, so the demographic outcome depends on whether the"
                    + " world was persisted — which is the one thing Campaign A's gate must not allow");
        }
        System.out.printf(Locale.ROOT,
                "the two documents are equal: %d identities, %d facts and %d settlements agree record"
                        + " for record, so persisting the world changed no outcome.%n%n",
                interrupted.people().size(), interrupted.history().size(),
                interrupted.settlements().size());
    }

    // --- the composition confirmation --------------------------------------------------------------

    /**
     * One thirty-day window with the <b>exact production composition</b>: all seven subsystems the
     * server registers, in the order it registers them, boundary beside boundary.
     *
     * <p>Two things are answered here that the demographic decade cannot answer for itself. First, that
     * the shared thirty-day boundary costs what the demographic run says it costs when agriculture,
     * production, consumption and subsistence are running on the same tick as well — the births and the
     * deaths at that boundary must be the same ones, which is the claim that makes the decade run a
     * demographic measurement rather than a measurement of a different world. And second, what the
     * ordinary daily work of a target-scale world costs, which is the share the decade's documentation
     * presents beside the demographic horizon instead of running for three thousand six hundred days.
     *
     * <p>The composition is read from the server's own registration by id — the list is written here
     * because the core cannot see {@code ServerSimulation}, and {@code SimulationCommandsTest} pins the
     * other half of it — and is asserted before anything is measured, because a harness that silently
     * runs a different set of subsystems than the server is the failure this repository has already
     * recorded four times.
     */
    @Test
    void aProductionDayAtTargetScaleCarriesTheSharedDemographicBoundary() {
        List<Subsystem> production = productionComposition();
        IdentityScaleFixture.Lists lists =
                IdentityScaleFixture.demographic(TARGET_IDENTITIES, START_TICK);

        WorldSimulation alone =
                new WorldSimulation(contextFor(IdentityScaleFixture.world(lists), START_TICK - WINDOW_TICKS),
                        demographicComposition());
        alone.restoreTick(START_TICK - 1L);
        int[] censusCursor = {alone.history().size()};
        long aloneStart = System.nanoTime();
        alone.tick();
        long aloneNanos = System.nanoTime() - aloneStart;
        int[] demographicOnly = tallyNewFacts(alone, censusCursor);
        long livingAtTheBoundary = aliveAtTheBoundary(alone);

        WorldSimulation all =
                new WorldSimulation(contextFor(IdentityScaleFixture.world(lists), START_TICK - WINDOW_TICKS),
                        production);
        long[] everyDay = new long[(int) WINDOW_DAYS];
        long[] dayBoundaries = new long[(int) WINDOW_DAYS - 1];
        long sharedBoundary = 0L;
        int[] productionCursor = {all.history().size()};
        long quietAtStart = System.nanoTime();
        long allocatedAtStart = allocatedBytes();
        for (int day = 0; day < WINDOW_DAYS; day++) {
            long boundary = START_TICK - WINDOW_TICKS + (day + 1L) * SimulationTime.TICKS_PER_DAY;
            while (all.tickCount() < boundary - 1L) {
                all.tick();
            }
            long start = System.nanoTime();
            all.tick();
            long cost = System.nanoTime() - start;
            everyDay[day] = cost;
            if (day == WINDOW_DAYS - 1) {
                sharedBoundary = cost;
            } else {
                dayBoundaries[day] = cost;
            }
        }
        long quietAndDaysNanos = System.nanoTime() - quietAtStart;
        long allocated = allocatedBytes() - allocatedAtStart;
        int[] withEverything = tallyNewFacts(all, productionCursor);

        Spread days = spread(dayBoundaries);
        long windowNanos = 0L;
        for (long cost : everyDay) {
            windowNanos += cost;
        }
        System.out.printf(Locale.ROOT,
                "%n=== the production day at the target scale, and the shared boundary inside it ===%n"
                        + "composition, in dispatch order: %s%n"
                        + "the %d-day window at the end of which both demographic rules are due: "
                        + "%d births and %d deaths with the demographic composition, %d and %d with the"
                        + " whole world running; living at that boundary %,d%n"
                        + "day boundaries (the %d days before the shared one): min %.1f, median %.1f,"
                        + " p95 %.1f, max %.1f ms%n"
                        + "the shared boundary itself: %.1f ms with the whole world registered against"
                        + " %.1f ms for the two demographic rules alone%n"
                        + "a whole %d-day window of the production composition: %.1f s, a mean day of"
                        + " %.1f ms against Roadmap I's recorded 1,450-1,872 ms at this scale%n"
                        + "allocated over the window: %.0f MiB, %.1f MiB per day; the window's own quiet"
                        + " ticks and boundaries took %.1f s of wall clock%n%n",
                production.stream().map(Subsystem::id).toList(), WINDOW_DAYS, demographicOnly[0],
                demographicOnly[1], withEverything[0], withEverything[1], livingAtTheBoundary,
                dayBoundaries.length, days.min() / 1_000_000.0, days.median() / 1_000_000.0,
                days.p95() / 1_000_000.0, days.max() / 1_000_000.0, sharedBoundary / 1_000_000.0,
                aloneNanos / 1_000_000.0, WINDOW_DAYS, windowNanos / 1e9,
                windowNanos / (double) WINDOW_DAYS / 1_000_000.0, allocated / (1024.0 * 1024.0),
                allocated / (double) WINDOW_DAYS / (1024.0 * 1024.0), quietAndDaysNanos / 1e9);
        System.out.printf(Locale.ROOT, "each of the %d day boundaries in the window, in ms:%n  ",
                everyDay.length);
        for (int day = 0; day < everyDay.length; day++) {
            System.out.printf(Locale.ROOT, "%.0f%s", everyDay[day] / 1_000_000.0,
                    day == everyDay.length - 1 ? "\n\n" : ", ");
        }

        if (demographicOnly[0] == 0 || demographicOnly[1] == 0) {
            throw new AssertionError("the shared boundary proposed " + demographicOnly[0] + " births and "
                    + demographicOnly[1] + " deaths, so this harness has measured a boundary with no"
                    + " demographic work in it");
        }
        if (withEverything[0] != demographicOnly[0] || withEverything[1] != demographicOnly[1]) {
            throw new AssertionError("the same boundary committed " + withEverything[0] + " births and "
                    + withEverything[1] + " deaths with the whole world registered against "
                    + demographicOnly[0] + " and " + demographicOnly[1] + " for the demographic rules"
                    + " alone, so the decade's boundary is not this world's boundary");
        }
        assertTrueOrFail(sharedBoundary > 0L, "the shared boundary tick was not timed");
        assertTrueOrFail(livingAtTheBoundary > 0L, "the boundary passed no living people");
    }

    /**
     * A decade at the target scale with the <b>pairing rule registered</b>, which is a run nothing had
     * made before B1.3.
     *
     * <p><b>Why it is separate from the gate decade above.</b> That decade is run with the two
     * demographic rules because it is Campaign A's instrument and A6.5's gate is judged on it; adding a
     * third rule to it would not be a re-measurement, it would be a different world wearing the gate's
     * name. And the production-composition test above runs <i>one thirty-day window</i>, on which
     * pairing is never due — a thirty-day boundary is not an annual one — so its "whole world" column
     * is not evidence about this rule at all. Between them, nothing had measured a decade with the rule
     * registered, and this is that measurement.
     *
     * <p><b>The assertions are what stop it from being a lie.</b> The fixture has to present the rule
     * with candidates at all — asserted by asking the production `evaluate` on a throwaway copy of the
     * same fixture, which is the same guard three earlier fixtures failed — and the decade has to
     * actually form pairs, because a decade reported as "pairing registered, no cost" would otherwise be
     * indistinguishable from a decade in which nobody was ever eligible.
     *
     * <p><b>Why the decade itself runs the rule alone.</b> The full production composition pays a target
     * scale's ordinary day — 412 ms, measured above — 3,660 times, which is twenty-five minutes of wall
     * clock for one harness, and that cost belongs to the daily rules rather than to this one. So the
     * decade is run with the pairing rule registered and nothing else: what it measures is the rule's
     * own decade (ten annual boundaries, pairs formed, cost, and the structural claim that it moved no
     * count, wrote no fact and killed nobody), and the probe above is what says the fixture was not
     * empty. The three-rule shared boundary is the cost harness's job, at one boundary rather than
     * three thousand six hundred and sixty.
     */
    @Test
    void aDecadeWithPairingRegisteredFormsPairsAndReportsWhatTheyCost() {
        IdentityScaleFixture.Lists lists =
                IdentityScaleFixture.demographic(TARGET_IDENTITIES, START_TICK);

        // The rule's own report at the first annual boundary after the run starts, on a throwaway copy
        // of the same fixture: what it was given to work with, before a decade of it is timed.
        long firstPairingBoundary = (START_TICK / PairingV1Policy.EVALUATION_WINDOW_TICKS + 1L)
                * PairingV1Policy.EVALUATION_WINDOW_TICKS;
        long probeStart = System.nanoTime();
        PairingSubsystem.Evaluation probe = PairingSubsystem.evaluate(
                IdentityScaleFixture.world(lists).persons(),
                new SimulationRandom(IdentityScaleFixture.SEED), firstPairingBoundary);
        long probeNanos = System.nanoTime() - probeStart;

        IdentityScaleFixture.World world = IdentityScaleFixture.world(lists);
        WorldSimulation simulation = new WorldSimulation(contextFor(world, START_TICK - WINDOW_TICKS),
                List.of(new PairingSubsystem()));
        long pairsAtStart = pairCensus(simulation, START_TICK).pairs();
        long livingAtStart = livingCount(simulation);
        int factsAtStart = simulation.history().size();

        long start = System.nanoTime();
        Decade decade = runDecade(simulation, 0, WINDOWS, factsAtStart);
        long runNanos = System.nanoTime() - start;
        long pairsAtEnd = pairCensus(simulation, START_TICK + DECADE_TICKS).pairs();
        Spread boundaries = spread(decade.windowBoundaryNanos());
        long formed = pairsAtEnd - pairsAtStart;

        System.out.printf(Locale.ROOT,
                "%n=== B1.3: a decade at the target scale with the pairing rule registered ===%n"
                        + "the rule's own first annual boundary on this fixture, through the whole"
                        + " production composition: %,d visited, %,d eligible, %,d candidates, %,d pairs"
                        + " committed, %.0f ms (its own fixture, so the decade below is untouched by it)%n"
                        + "the decade the rule is registered for: %,d windows, %,d ticks, %,d annual"
                        + " boundaries crossed%n"
                        + "  living %,d to %,d; identities %,d to %,d; history %,d to %,d facts%n"
                        + "  pairs %,d to %,d — %,d formed by this rule%n"
                        + "  annual boundaries (%d): min %.1f, median %.1f, p95 %.1f, max %.1f ms, mean"
                        + " %.1f%n"
                        + "  thirty-day boundaries (%d): max %.3f ms%n"
                        + "  quiet ticks: %.3f ns each, %.1f s in total%n"
                        + "  server-thread time for the whole decade: %.1f s, amortised %.3f us per tick%n%n",
                probe.visited(), probe.eligible(), probe.candidates(), probe.committed(),
                probeNanos / 1e6, decade.windows(), decade.ticks(),
                decade.windows() * WINDOW_TICKS / PairingV1Policy.EVALUATION_WINDOW_TICKS, livingAtStart,
                livingCount(simulation), TARGET_IDENTITIES, simulation.persons().size(), factsAtStart,
                simulation.history().size(), pairsAtStart, pairsAtEnd, formed,
                decade.windowBoundaryNanos().length, boundaries.min() / 1e6, boundaries.median() / 1e6,
                boundaries.p95() / 1e6, boundaries.max() / 1e6, boundaries.mean() / 1e6,
                decade.dayBoundaryNanos().length, spread(decade.dayBoundaryNanos()).max() / 1e6,
                decade.quietNanos() / (double) decade.ticks(), decade.quietNanos() / 1e9,
                runNanos / 1e9, runNanos / (double) decade.ticks() / 1e3);

        assertTrueOrFail(probe.candidates() > 0L,
                "the decade fixture presented the pairing rule with no candidate pair at all, so this"
                        + " run would report the cost of a rule that never had anybody to pair: "
                        + probe.eligible() + " eligible of " + probe.visited() + " visited");
        assertTrueOrFail(probe.committed() > 0L,
                "the rule's own first window on this fixture committed nothing");
        assertTrueOrFail(formed > 0L,
                "a decade with the pairing rule registered formed no pair, which would make every"
                        + " figure below a measurement of a world where nobody was ever eligible");
        assertTrueOrFail(boundaries.max() > 0L, "no boundary was timed");
        assertTrueOrFail(simulation.persons().size() == TARGET_IDENTITIES,
                "pairing allocated an identity: " + TARGET_IDENTITIES + " identities became "
                        + simulation.persons().size());
        assertTrueOrFail(livingCount(simulation) == livingAtStart,
                "pairing changed who is alive: " + livingAtStart + " living became "
                        + livingCount(simulation));
        assertTrueOrFail(simulation.history().size() == factsAtStart,
                "pairing wrote history: " + factsAtStart + " facts became "
                        + simulation.history().size());
    }

    // --- the run -----------------------------------------------------------------------------------

    /**
     * Runs {@code windows} whole demographic windows, timing each tick by the kind of boundary it is,
     * and checking the population invariants as it goes.
     *
     * <p>The loop is one day at a time because that is what the world's cadence is: the caller starts a
     * whole window before its first boundary, so every window ends on a boundary and the two kinds of
     * tick are separated by the boundary's own phase rather than by a guess. The quiet ticks between
     * day boundaries are timed as one block per day, which is why a hundred and twenty-two windows cost
     * a few thousand clock reads rather than eighty-eight million.
     *
     * @param from the index of the first window to close
     * @param count how many windows to close
     * @param factsAtStart the history size before the run, for the fact tally
     */
    private static Decade runDecade(WorldSimulation simulation, int from, int count, long factsAtStart) {
        long[] windowBoundary = new long[count];
        long[] dayBoundary = new long[(int) (count * WINDOW_DAYS - count)];
        int[] births = new int[count];
        int[] deaths = new int[count];
        long[] living = new long[count];
        long[] identities = new long[count];
        long[] facts = new long[count];
        long[] allocated = new long[count];
        long[] duration = new long[count];

        int[] cursor = {simulation.history().size()};
        long quietNanos = 0L;
        long bookkeepingNanos = 0L;
        int dayIndex = 0;

        for (int index = 0; index < count; index++) {
            long boundary = START_TICK + (long) (from + index) * WINDOW_TICKS;
            long windowStart = System.nanoTime();
            for (long day = 0L; day < WINDOW_DAYS; day++) {
                long dayBoundaryTick = boundary - (WINDOW_DAYS - 1L - day) * SimulationTime.TICKS_PER_DAY;
                long quietStart = System.nanoTime();
                while (simulation.tickCount() < dayBoundaryTick - 1L) {
                    simulation.tick();
                }
                quietNanos += System.nanoTime() - quietStart;

                long tickStart = System.nanoTime();
                simulation.tick();
                long cost = System.nanoTime() - tickStart;
                if (day == WINDOW_DAYS - 1L) {
                    windowBoundary[index] = cost;
                } else {
                    dayBoundary[dayIndex++] = cost;
                }
            }
            long windowNanos = System.nanoTime() - windowStart;

            long bookkeepingStart = System.nanoTime();
            int[] tally = tallyNewFacts(simulation, cursor);
            births[index] = tally[0];
            deaths[index] = tally[1];
            identities[index] = simulation.persons().size();
            facts[index] = simulation.history().size();
            living[index] = checkPopulationAuthority(simulation, births[index], deaths[index]);
            // The two facts a window may record are a birth and a death; anything else would mean a
            // demographic boundary wrote something that is not a population transition.
            long recorded = facts[index] - (index == 0 ? factsAtStart : facts[index - 1]);
            if (recorded != births[index] + deaths[index]) {
                throw new AssertionError("window " + (from + index) + " recorded " + recorded
                        + " facts but committed " + (births[index] + deaths[index])
                        + " population transitions");
            }
            allocated[index] = allocatedBytes();
            duration[index] = windowNanos;
            bookkeepingNanos += System.nanoTime() - bookkeepingStart;
        }
        return new Decade(windowBoundary, dayBoundary, births, deaths, living, identities, facts,
                allocated, duration, quietNanos, bookkeepingNanos);
    }

    /** What a decade run produced, in the order the harness reads it back. */
    private record Decade(long[] windowBoundaryNanos, long[] dayBoundaryNanos, int[] births, int[] deaths,
            long[] living, long[] identities, long[] history, long[] allocatedNanos,
            long[] windowNanos, long quietNanos, long bookkeepingNanos) {

        int windows() {
            return windowBoundaryNanos.length;
        }

        int totalBirths() {
            return Arrays.stream(births).sum();
        }

        int totalDeaths() {
            return Arrays.stream(deaths).sum();
        }

        long totalBoundaryNanos() {
            long total = 0L;
            for (long value : windowBoundaryNanos) {
                total += value;
            }
            for (long value : dayBoundaryNanos) {
                total += value;
            }
            return total;
        }

        long ticks() {
            return windows() * WINDOW_TICKS;
        }
    }

    // --- measurement plumbing ---------------------------------------------------------------------

    /** The world a run happens in, over an already-restored fixture and nothing physical. */
    private static SimulationContext contextFor(IdentityScaleFixture.World world, long tick) {
        return new SimulationContext(SimulationTime.of(tick), IdentityScaleFixture.NO_WORLD,
                world.settlements(), world.history(),
                new SimulationRandom(IdentityScaleFixture.SEED), world.persons(), world.buildings(),
                world.households());
    }

    /** The two rules Campaign A is gated on, in the order the server registers them. */
    private static List<Subsystem> demographicComposition() {
        return List.of(new FertilitySubsystem(), new MortalitySubsystem());
    }

    /**
     * The composition a server runs: all seven, in dispatch order.
     *
     * <p>Written out here because a performance harness in the core cannot call
     * {@code ServerSimulation.productionSubsystems()} — the modules do not see each other's internals —
     * and asserted by id before it is used. The other half of the pin is
     * {@code SimulationCommandsTest.theServerRegistersTheProductionSubsystemSetInOrder}, which reads
     * that registration directly, so a subsystem added to one side and not the other fails a test
     * rather than quietly changing what a recorded figure describes.
     */
    private static List<Subsystem> productionComposition() {
        List<Subsystem> composition = List.of(
                new SubsistenceDriftSubsystem(), new ConstructionSubsystem(),
                new WorkRoutineSubsystem(), new FoodProductionSubsystem(),
                new HouseholdConsumptionSubsystem(), new PairingSubsystem(), new FertilitySubsystem(),
                new MortalitySubsystem());
        List<String> ids = composition.stream().map(Subsystem::id).toList();
        List<String> expected = List.of("subsistence-drift", "building-construction", "work-routine",
                "food-production", "household-consumption", "pairing", "fertility", "mortality");
        if (!ids.equals(expected)) {
            throw new AssertionError("the production composition this harness runs is " + ids
                    + " but the server registers " + expected
                    + ", so every figure below would describe a world the server does not run");
        }
        return composition;
    }

    /** The real load path: a document restored through the constructors a server's load uses. */
    private static WorldSimulation restore(SimulationData document, List<Subsystem> composition) {
        IdentityScaleFixture.World world = new IdentityScaleFixture.World(
                Settlements.restore(document.settlements()), Persons.restore(document.people()),
                Buildings.restore(document.buildings()), Households.restore(document.households()),
                WorldHistory.restore(document.history()));
        WorldSimulation simulation =
                new WorldSimulation(contextFor(world, document.tick()), composition);
        simulation.restoreTick(document.tick());
        if (!simulation.populationCorrections().isEmpty()) {
            throw new AssertionError("a world restored from its own save needed "
                    + simulation.populationCorrections().size() + " population corrections, so the"
                    + " document and the identities disagree");
        }
        return simulation;
    }

    /** Reads the whole population once so a boundary's own commit cannot be optimized away. */
    private static long aliveAtTheBoundary(WorldSimulation simulation) {
        long living = 0L;
        for (Person person : simulation.persons().all()) {
            if (person.alive()) {
                living++;
            }
        }
        return living;
    }

    /** How many facts of each population kind the history has gained since {@code cursor}. */
    private static int[] tallyNewFacts(WorldSimulation simulation, int[] cursor) {
        List<HistoricalFact> all = simulation.history().all();
        int born = 0;
        int died = 0;
        for (int index = cursor[0]; index < all.size(); index++) {
            HistoricalFact fact = all.get(index);
            if (fact instanceof PersonBorn) {
                born++;
            } else if (fact instanceof PersonDied) {
                died++;
            } else {
                throw new AssertionError("a demographic window recorded a "
                        + fact.getClass().getSimpleName() + ", which is not a population transition");
            }
        }
        cursor[0] = all.size();
        return new int[] {born, died};
    }

    // --- the population invariants -----------------------------------------------------------------

    /** One pass over the identities: who is living, who is dead, and what the model can date. */
    private record Census(long identities, long living, long dead, long knownAge, long unknownAge,
            long settlements, long households) {
    }

    private static Census census(WorldSimulation simulation) {
        long living = 0L;
        long known = 0L;
        for (Person person : simulation.persons().all()) {
            if (person.alive()) {
                living++;
                if (person.birthAt().isPresent()) {
                    known++;
                }
            }
        }
        long identities = simulation.persons().size();
        return new Census(identities, living, identities - living, known, living - known,
                simulation.settlements().all().size(), simulation.households().all().size());
    }

    /**
     * Checks that a settlement's stored population is still the projection of the living identities
     * that belong to it, and returns the world's living count.
     *
     * <p>This is Campaign A's own invariant — the count is a compatibility projection and never a
     * second authority — and it is checked at every one of the hundred and twenty-two boundaries rather
     * than once at the end, because a reconciliation that only shows up after a decade is a decade of
     * records that disagreed.
     */
    private static long checkPopulationAuthority(WorldSimulation simulation, int births, int deaths) {
        Map<SettlementId, Long> bySettlement = simulation.livingPopulationsBySettlement();
        long living = 0L;
        for (Settlement settlement : simulation.settlements().all()) {
            long identities = bySettlement.getOrDefault(settlement.id(), 0L);
            living += identities;
            if (settlement.population() != identities) {
                throw new AssertionError("settlement " + settlement.id().value() + " stores population "
                        + settlement.population() + " while " + identities + " living identities belong"
                        + " to it, after a boundary committing " + births + " births and " + deaths
                        + " deaths");
            }
        }
        return living;
    }

    /** Pairs, and the pairs the frozen rule would actually consider, at one boundary. */
    private record PairCensus(long pairs, long eligible, long sharedHousehold) {
    }

    /** How many of the world's people are alive at this instant. */
    private static long livingCount(WorldSimulation simulation) {
        long living = 0L;
        for (Person person : simulation.persons().all()) {
            if (person.alive()) {
                living++;
            }
        }
        return living;
    }

    /**
     * Counts canonical pairs at a boundary, and how many of them a fertile window would consider.
     *
     * <p>The eligibility question is asked of {@link FertilityV1Policy#whyNotEligible} itself, with the
     * same arguments the rule passes, so this cannot drift from the rule that decides: a harness with
     * its own idea of "eligible" would keep reporting candidates for a pair the production policy has
     * already refused.
     */
    private static PairCensus pairCensus(WorldSimulation simulation, long boundary) {
        Set<PersonId> seen = new HashSet<>();
        long pairs = 0L;
        long eligible = 0L;
        long shared = 0L;
        for (Person owner : simulation.persons().all()) {
            Optional<PersonId> spouse = owner.canonicalSpouse();
            if (spouse.isEmpty() || !seen.add(owner.id())) {
                continue;
            }
            Optional<Person> partner = simulation.persons().find(spouse.orElseThrow());
            if (partner.isEmpty()) {
                continue;
            }
            seen.add(partner.orElseThrow().id());
            pairs++;
            Optional<HouseholdId> together = sharedHousehold(simulation, owner, partner.orElseThrow());
            if (together.isPresent()) {
                shared++;
            }
            if (FertilityV1Policy.whyNotEligible(boundary, owner, partner.orElseThrow(), together,
                    OptionalLong.empty()).isEmpty()) {
                eligible++;
            }
        }
        return new PairCensus(pairs, eligible, shared);
    }

    private static Optional<HouseholdId> sharedHousehold(WorldSimulation simulation, Person owner,
            Person partner) {
        return simulation.households().householdOf(owner.id()).flatMap(owners -> simulation.households()
                .householdOf(partner.id())
                .filter(partners -> partners.id().equals(owners.id()))
                .map(partners -> owners.id()));
    }

    // --- the assertions ----------------------------------------------------------------------------

    private static void assertInvariants(Decade decade, Census start, Census end) {
        long expectedLiving = start.living();
        long expectedIdentities = start.identities();
        for (int index = 0; index < decade.windows(); index++) {
            expectedLiving += decade.births()[index] - (long) decade.deaths()[index];
            expectedIdentities += decade.births()[index];
            if (decade.living()[index] != expectedLiving) {
                throw new AssertionError("after window " + (index + 1) + " the world holds "
                        + decade.living()[index] + " living identities where its own transitions say "
                        + expectedLiving);
            }
            if (decade.identities()[index] != expectedIdentities) {
                throw new AssertionError("after window " + (index + 1) + " the world holds "
                        + decade.identities()[index] + " identities where its own births say "
                        + expectedIdentities + ", so a population moved without a Person behind it");
            }
        }
        if (end.identities() != start.identities() + decade.totalBirths()) {
            throw new AssertionError("the decade created " + (end.identities() - start.identities())
                    + " identities but committed " + decade.totalBirths() + " births");
        }
        if (end.living() != start.living() + decade.totalBirths() - decade.totalDeaths()) {
            throw new AssertionError("the decade's living population moved by "
                    + (end.living() - start.living()) + " while its transitions account for "
                    + (decade.totalBirths() - decade.totalDeaths()));
        }
    }

    private static void assertTheHarnessMeasuredSomething(Census start, Decade decade,
            PairCensus pairsAtStart) {
        if (pairsAtStart.eligible() == 0L) {
            throw new AssertionError("the fixture holds no pair the fertility rule will consider, so a"
                    + " decade of it would measure a rule that finds nothing");
        }
        if (start.living() == 0L || start.knownAge() == 0L) {
            throw new AssertionError("the fixture holds no living dated person, so the mortality rule"
                    + " would fall back for everybody");
        }
        if (decade.totalBirths() == 0 || decade.totalDeaths() == 0) {
            throw new AssertionError("the decade committed " + decade.totalBirths() + " births and "
                    + decade.totalDeaths() + " deaths, so it measured no demographic turnover at all");
        }
    }

    /** Every identity a birth fact names is in the world, dated when the fact says, and unique. */
    private static void assertEveryNewIdentityIsReal(WorldSimulation simulation, int fixtureSize) {
        Set<PersonId> created = new HashSet<>();
        long births = 0L;
        for (HistoricalFact fact : simulation.history().all()) {
            if (!(fact instanceof PersonBorn born)) {
                continue;
            }
            births++;
            if (born.newborn().id().value() <= fixtureSize) {
                continue;
            }
            if (!created.add(born.newborn().id())) {
                throw new AssertionError("person " + born.newborn().id().value()
                        + " has two birth facts, so one identity was born twice");
            }
            Optional<Person> live = simulation.persons().find(born.newborn().id());
            if (live.isEmpty()) {
                throw new AssertionError("a birth fact names person " + born.newborn().id().value()
                        + ", which no longer exists");
            }
            if (!live.orElseThrow().birthAt().equals(Optional.of(born.at()))) {
                throw new AssertionError("person " + born.newborn().id().value() + " was born at "
                        + live.orElseThrow().birthAt().map(time -> "tick " + time.tick())
                        .orElse("an unknown time") + " but the birth fact says tick " + born.at().tick());
            }
        }
        if (created.size() != births - fixtureBirths(simulation, fixtureSize)) {
            throw new AssertionError("the history holds " + births + " birth facts of which "
                    + created.size() + " name people this decade created");
        }
    }

    /** The fixture's own birth facts, which are the identities that existed before the run. */
    private static long fixtureBirths(WorldSimulation simulation, int fixtureSize) {
        long fixture = 0L;
        for (HistoricalFact fact : simulation.history().all()) {
            if (fact instanceof PersonBorn born && born.newborn().id().value() <= fixtureSize) {
                fixture++;
            }
        }
        return fixture;
    }

    private static void assertTrueOrFail(boolean condition, String message) {
        if (!condition) {
            throw new AssertionError(message);
        }
    }

    // --- reporting --------------------------------------------------------------------------------

    private static void reportHeader(String subject) {
        System.out.printf(Locale.ROOT,
                "%n=== A6.5 Campaign A exit gate: %s ===%n"
                        + "target scale: %,d persistent identities (Roadmap I section 9a, capacity target)"
                        + "%n"
                        + "horizon: %d logical years = %d windows of %d days = %,d days = %,d ticks"
                        + " (%.2f years)%n"
                        + "clock: the run starts a whole window before its first boundary at tick %,d,"
                        + " so every boundary it passes is a boundary%n"
                        + "world: the committed identity fixture; no world view, no chunks, no player,"
                        + " no operator%n%n",
                subject, TARGET_IDENTITIES, YEARS, WINDOWS, WINDOW_DAYS, DAYS, DECADE_TICKS,
                DECADE_TICKS / (double) HumanTime.TICKS_PER_YEAR, START_TICK);
    }

    private static void reportFixture(Census start, PairCensus pairs, long facts) {
        System.out.printf(Locale.ROOT,
                "identities %,d: living %,d, dead %,d; dated %,d, undated %,d%n"
                        + "settlements %,d (capacity honored), households %,d%n"
                        + "canonical pairs %,d, sharing a household %,d, eligible for fertility V1"
                        + " %,d%n"
                        + "history %,d facts (the fixture's own births; founding writes no fact)%n%n",
                start.identities(), start.living(), start.dead(), start.knownAge(), start.unknownAge(),
                start.settlements(), start.households(), pairs.pairs(), pairs.sharedHousehold(),
                pairs.eligible(), facts);
    }

    private static void reportDecade(Decade decade, Census start, Census end, PairCensus pairsAtStart,
            PairCensus pairsAtEnd, long factsAtStart, long heapBefore, long heapAfter, long allocated) {
        long factsAtEnd = decade.history()[decade.windows() - 1];
        Spread windows = spread(decade.windowBoundaryNanos());
        int worst = 0;
        for (int index = 1; index < decade.windows(); index++) {
            if (decade.windowBoundaryNanos()[index] > decade.windowBoundaryNanos()[worst]) {
                worst = index;
            }
        }
        int quarter = decade.windows() / 4;
        double firstQuarter = meanOf(decade.windowBoundaryNanos(), 0, quarter);
        double lastQuarter = meanOf(decade.windowBoundaryNanos(), decade.windows() - quarter,
                decade.windows());
        Spread days = spread(decade.dayBoundaryNanos());
        long boundaries = decade.totalBoundaryNanos();
        long quietTicks = decade.ticks() - (long) decade.windows() * WINDOW_DAYS;
        long total = boundaries + decade.quietNanos();

        System.out.printf(Locale.ROOT, "%5s %7s %7s %8s %10s %10s %12s%n", "window", "births",
                "deaths", "living", "identities", "history", "boundary ms");
        for (int index = 0; index < decade.windows(); index++) {
            if (index % 10 == 0 || index == decade.windows() - 1) {
                System.out.printf(Locale.ROOT, "%5d %7d %7d %8d %10d %10d %12.1f%n", index + 1,
                        decade.births()[index], decade.deaths()[index], decade.living()[index],
                        decade.identities()[index], decade.history()[index],
                        decade.windowBoundaryNanos()[index] / 1_000_000.0);
            }
        }
        System.out.printf(Locale.ROOT,
                "%nthe decade, %d windows and %,d ticks%n"
                        + "  births %,d, deaths %,d%n"
                        + "  living %,d to %,d; identities %,d to %,d; history %,d to %,d facts%n"
                        + "  pairs %,d to %,d; eligible %,d to %,d%n"
                        +                "demographic boundaries (%d): min %.1f, median %.1f, p95 %.1f, max %.1f ms,"
                        + " mean %.1f%n"
                        + "  the worst is window %d of %d (%,d ticks into the horizon); the first"
                        + " quarter of the horizon averages %.1f ms and the last quarter %.1f ms, so the"
                        + " stall is %s with the decade%n"
                        +                "ordinary day boundaries (%,d): min %.3f, median %.3f, p95 %.3f, max %.3f us"
                        + " (no rule is due on them: they cost what a quiet tick costs)%n"
                        + "quiet ticks (%,d): %.3f ns per tick, %.1f s in total%n"
                        + "server-thread time over the decade: %.1f s (%.1f s of boundaries, %.1f s of"
                        + " quiet ticks); amortised %.1f us per tick%n"
                        + "harness bookkeeping (census, fact tally, invariant checks, timed outside the"
                        + " run): %.1f s%n"
                        + "allocated over the run: %.0f MiB; retained heap %.0f MiB to %.0f MiB%n%n",
                decade.windows(), decade.ticks(), decade.totalBirths(), decade.totalDeaths(),
                start.living(), end.living(), start.identities(), end.identities(), factsAtStart,
                factsAtEnd,
                pairsAtStart.pairs(), pairsAtEnd.pairs(), pairsAtStart.eligible(), pairsAtEnd.eligible(),
                decade.windows(), windows.min() / 1_000_000.0, windows.median() / 1_000_000.0,
                windows.p95() / 1_000_000.0, windows.max() / 1_000_000.0, windows.mean() / 1_000_000.0,
                worst + 1, decade.windows(), (long) worst * WINDOW_TICKS,
                firstQuarter / 1_000_000.0, lastQuarter / 1_000_000.0,
                lastQuarter > firstQuarter * 1.2 ? "growing" : "not growing",
                decade.dayBoundaryNanos().length, days.min() / 1_000.0, days.median() / 1_000.0,
                days.p95() / 1_000.0, days.max() / 1_000.0, quietTicks,
                (double) decade.quietNanos() / quietTicks, decade.quietNanos() / 1e9,
                total / 1e9, boundaries / 1e9, decade.quietNanos() / 1e9,
                total / (double) decade.ticks() / 1_000.0, decade.bookkeepingNanos() / 1e9,
                allocated / (1024.0 * 1024.0), heapBefore / (1024.0 * 1024.0),
                heapAfter / (1024.0 * 1024.0));
    }

    // --- small statistics -------------------------------------------------------------------------

    /** A handful of order statistics over one timing array, computed once and read many times. */
    private record Spread(long min, long median, long p95, long max, double mean) {
    }

    private static double meanOf(long[] nanos, int from, int to) {
        long total = 0L;
        for (int index = from; index < to; index++) {
            total += nanos[index];
        }
        return total / (double) (to - from);
    }

    private static Spread spread(long[] nanos) {
        long[] sorted = nanos.clone();
        Arrays.sort(sorted);
        long total = 0L;
        for (long value : sorted) {
            total += value;
        }
        return new Spread(sorted[0], sorted[sorted.length / 2], sorted[(int) (sorted.length * 0.95)],
                sorted[sorted.length - 1], total / (double) sorted.length);
    }

    private static long windowTicks() {
        long fertility = FertilityV1Policy.EVALUATION_WINDOW_TICKS;
        long mortality = MortalityV1Policy.EVALUATION_WINDOW_TICKS;
        if (fertility != mortality) {
            throw new AssertionError("fertility's window is " + fertility + " ticks and mortality's is "
                    + mortality + ", so there is no single demographic cadence to measure");
        }
        return fertility;
    }

    private static final com.sun.management.ThreadMXBean ALLOCATION_BEAN = allocationBean();

    private static com.sun.management.ThreadMXBean allocationBean() {
        try {
            java.lang.management.ThreadMXBean bean =
                    java.lang.management.ManagementFactory.getThreadMXBean();
            if (bean instanceof com.sun.management.ThreadMXBean sun
                    && sun.isThreadAllocatedMemorySupported()) {
                sun.setThreadAllocatedMemoryEnabled(true);
                return sun;
            }
        } catch (RuntimeException | LinkageError ignored) {
            // A JVM without the counter is a missing instrument, not a wrong mechanism.
        }
        return null;
    }

    private static long allocatedBytes() {
        return ALLOCATION_BEAN == null
                ? -1L
                : ALLOCATION_BEAN.getThreadAllocatedBytes(Thread.currentThread().threadId());
    }
}
