package com.citystates.simulation.person;

import static org.junit.jupiter.api.Assertions.assertEquals;

import com.citystates.simulation.SimulationContext;
import com.citystates.simulation.SimulationRandom;
import com.citystates.simulation.SimulationTime;
import com.citystates.simulation.WorldSimulation;
import com.citystates.simulation.building.ConstructionSubsystem;
import com.citystates.simulation.demography.FertilitySubsystem;
import com.citystates.simulation.demography.MortalitySubsystem;
import com.citystates.simulation.settlement.FoodProductionSubsystem;
import com.citystates.simulation.settlement.HouseholdConsumptionSubsystem;
import com.citystates.simulation.settlement.SubsistenceDriftSubsystem;
import java.util.List;
import java.util.Locale;
import java.util.function.Supplier;
import org.junit.jupiter.api.Test;

/**
 * What a world costs to run, per tick and per day, as its identity count grows.
 *
 * <p>This is the measurement the whole research note hangs on. If an identity implies work every
 * tick, then universal identity is unaffordable no matter how small a record is; if it does not, the
 * question becomes one about bytes. So the harness registers the <b>real</b> subsystem set — the same
 * six the server registers, asserted by id below — and measures the tick that does nothing, the day
 * boundary that does everything, the work boundary that moves the population, a complete in-game day,
 * and a save-and-load.
 *
 * <p><b>The sixth is {@code fertility}, and its absence would have made "a day" a smaller number
 * than any day the server now runs.</b> It is due every thirty <i>logical</i> days — 7,200 ticks,
 * which is 3.33 windows per in-game day — so a day that does not contain it is not a production day.
 * {@code IdentityScaleFixture} holds no canonical pair, so what it adds here is the honest floor: a
 * whole-population discovery pass that finds nothing and proposes nothing, three or four times per
 * day. The same pass with pairs and with births is
 * {@code MeasureFertilityWindowCostTest}'s job, and the two together are what say a day costs.
 *
 * <p><b>Why the three variants of the last measurement matter.</b> The same identity count is run
 * with households and occupations, with occupations but no households, and with neither. Each pass
 * reads a different collection, so the difference between the rows says what a day actually scales
 * with: an identity count, a household count, or a worker count. Nothing here optimizes anything; the
 * point is to know which of those a future demographic model would be paying for.
 *
 * <p>Timings are the best of three rounds where the measurement does not mutate the world (the quiet
 * ticks), and a single round where it does — a consumed day cannot be measured twice on the same
 * world, and rebuilding the world between rounds would time the fixture rather than the pass. The
 * counts and the subsystem ids are asserted so that no round can be measuring the wrong world.
 */
class MeasureIdentityDailyCostTest {

    private static final int[] SIZES = {10_000, 100_000, 1_000_000};

    /** The production set, in dispatch order: the same list {@code ServerSimulation} registers. */
    private static final List<String> PRODUCTION_SUBSYSTEMS = List.of(
            "subsistence-drift", "building-construction", "work-routine", "food-production",
            "household-consumption", PairingSubsystem.ID, FertilitySubsystem.ID, MortalitySubsystem.ID);

    /**
     * A quiet round must not cross a cadence boundary, or it stops being quiet: the construction
     * subsystem is due every thousand ticks, so a round of twenty thousand measures twenty of its
     * passes and reports twenty-six microseconds a tick instead of a tenth of one. A round is
     * therefore well under a thousand ticks, and the just-in-time compiler is warmed separately.
     */
    private static final int QUIET_TICKS = 200;

    /** Rounds of quiet ticks per measurement; the fastest is reported. */
    private static final int QUIET_ROUNDS = 5;

    @Test
    void measureWhatADayCostsAtScale() {
        for (int size : SIZES) {
            try {
                IdentityScaleFixture.Lists lists = IdentityScaleFixture.detailed(size, 3L);
                Report report = report(lists);
                System.out.printf(Locale.ROOT,
                        "identity-%d day quietPerTick=%.2fus dayBoundary=%.1fms workPass=%.1fms "
                                + "workPassMoved=%d fullDay=%.0fms fullDayPerTick=%.1fus saveLoad=%.1fms "
                                + "variant=%s people=%d households=%d livingLaborers=%d settlements=%d%n",
                        size, report.quietNanosPerTick() / 1_000.0, millis(report.dayBoundaryNanos()),
                        millis(report.workPassNanos()), report.workPassMoved(),
                        millis(report.fullDayNanos()),
                        report.fullDayNanos() / 1_000.0 / SimulationTime.TICKS_PER_DAY,
                        millis(report.saveLoadNanos()), report.variant(), lists.people().size(),
                        lists.households().size(), livingLaborers(lists), lists.settlements().size());
            } catch (OutOfMemoryError exhausted) {
                // Reported rather than worked around: the ceiling is evidence, and raising this
                // task's heap to hide it would be measuring a machine instead of the model.
                System.out.println("identity-" + size + " day unavailable: " + exhausted);
            }
        }
    }

    @Test
    void measureWhatADayScalesWithAtOneHundredThousandIdentities() {
        int size = 100_000;
        List<Variant> variants = List.of(
                new Variant("detailed", () -> IdentityScaleFixture.detailed(size, 3L)),
                new Variant("no-households",
                        () -> IdentityScaleFixture.detailedWithoutHouseholds(size)),
                new Variant("no-content", () -> IdentityScaleFixture.sparse(size)));
        for (Variant variant : variants) {
            IdentityScaleFixture.Lists lists = variant.build().get();
            Report report = report(lists);
            System.out.printf(Locale.ROOT,
                    "identity-%d day quietPerTick=%.2fus dayBoundary=%.1fms workPass=%.1fms "
                            + "workPassMoved=%d fullDay=%.0fms fullDayPerTick=%.1fus saveLoad=%.1fms "
                            + "variant=%s people=%d households=%d livingLaborers=%d settlements=%d%n",
                    size, report.quietNanosPerTick() / 1_000.0, millis(report.dayBoundaryNanos()),
                    millis(report.workPassNanos()), report.workPassMoved(),
                    millis(report.fullDayNanos()),
                    report.fullDayNanos() / 1_000.0 / SimulationTime.TICKS_PER_DAY,
                    millis(report.saveLoadNanos()), report.variant(), lists.people().size(),
                    lists.households().size(), livingLaborers(lists), lists.settlements().size());
        }
    }

    /**
     * The three mutating measurements are taken on their own freshly restored world, in the order
     * least likely to flatter them: one day boundary, then the routine pass, then a whole day.
     */
    private static Report report(IdentityScaleFixture.Lists lists) {
        warmUpDispatch(lists);
        // A quiet tick mutates nothing, so one world serves every round of it. The three mutating
        // measurements each get a freshly restored world per round, because a consumed day cannot be
        // measured twice and a world the routine already moved is a different fixture.
        long quiet = quietTickNanosPerTick(IdentityScaleFixture.world(lists));
        WorkPass workPass = bestWorkPass(3, lists);
        long dayBoundary = bestOf(3, () -> dayBoundaryNanos(IdentityScaleFixture.world(lists)));
        long fullDay = bestOf(2, () -> fullDayNanos(IdentityScaleFixture.world(lists)));
        long saveLoad = bestOf(3, () -> saveLoadNanos(lists));
        return new Report(quiet, dayBoundary, workPass.nanos(), workPass.moved(), fullDay, saveLoad,
                lists.households().isEmpty() ? "no-households" : "with-households");
    }

    /** The fastest work-boundary pass over fresh worlds, with the count its last round moved. */
    private static WorkPass bestWorkPass(int rounds, IdentityScaleFixture.Lists lists) {
        long best = Long.MAX_VALUE;
        long moved = -1L;
        for (int round = 0; round < rounds; round++) {
            WorkPass pass = workPass(IdentityScaleFixture.world(lists));
            best = Math.min(best, pass.nanos());
            moved = pass.moved();
        }
        return new WorkPass(best, moved);
    }

    /**
     * Compiles the dispatcher and every subsystem body on a throwaway world before anything is timed.
     *
     * <p>The first measurement in a fresh JVM otherwise measures the just-in-time compiler: the same
     * hundred quiet ticks read three microseconds a tick cold and a tenth of one warm, which in a
     * table about identity scale would look like an identity-count effect. A whole day on a throwaway
     * world is milliseconds here and touches every path the timed passes below use. It is a second
     * world, not the measured one, because a day consumes the day it measures.
     */
    private static void warmUpDispatch(IdentityScaleFixture.Lists lists) {
        WorldSimulation simulation = simulation(IdentityScaleFixture.world(lists), 0L);
        for (int tick = 0; tick < SimulationTime.TICKS_PER_DAY; tick++) {
            simulation.tick();
        }
        assertEquals(SimulationTime.TICKS_PER_DAY, simulation.tickCount());
    }

    private static long quietTickNanosPerTick(IdentityScaleFixture.World world) {
        long best = Long.MAX_VALUE;
        for (int round = 0; round < QUIET_ROUNDS; round++) {
            best = Math.min(best, quietTicks(world));
        }
        return best;
    }

    /** One round of ticks that no subsystem is due on, as nanoseconds per tick. */
    private static long quietTicks(IdentityScaleFixture.World world) {
        WorldSimulation simulation = simulation(world, 0L);
        long start = System.nanoTime();
        for (int tick = 0; tick < QUIET_TICKS; tick++) {
            simulation.tick();
        }
        long elapsed = System.nanoTime() - start;
        assertEquals(QUIET_TICKS, simulation.tickCount());
        return elapsed / QUIET_TICKS;
    }

    /** One in-game day as the server runs it: 24,000 ticks of dispatch, boundaries included. */
    private static long fullDayNanos(IdentityScaleFixture.World world) {
        WorldSimulation simulation = simulation(world, 0L);
        long start = System.nanoTime();
        for (int tick = 0; tick < SimulationTime.TICKS_PER_DAY; tick++) {
            simulation.tick();
        }
        long elapsed = System.nanoTime() - start;
        assertEquals(SimulationTime.TICKS_PER_DAY, simulation.tickCount());
        return elapsed;
    }

    /** The day boundary alone: everything due at tick 24,000, reached by stepping in from 23,999. */
    private static long dayBoundaryNanos(IdentityScaleFixture.World world) {
        WorldSimulation simulation = simulation(world, SimulationTime.TICKS_PER_DAY - 1L);
        long start = System.nanoTime();
        simulation.tick();
        long elapsed = System.nanoTime() - start;
        assertEquals(SimulationTime.TICKS_PER_DAY, simulation.tickCount());
        return elapsed;
    }

    /**
     * The phase boundary that moves the population to work: the pass the routine exists to pay for.
     *
     * <p>How many it moved is reported rather than asserted. A world whose identities have no home
     * and no workplace has nobody for the routine to move, and that is a legitimate world rather than
     * a broken fixture — it is the variant that says what the pass costs when it has nothing to do.
     */
    private static WorkPass workPass(IdentityScaleFixture.World world) {
        SimulationContext context = context(world,
                WorkRoutineSubsystem.WORK_START_TICKS_INTO_DAY);
        long start = System.nanoTime();
        new WorkRoutineSubsystem().tick(context);
        long elapsed = System.nanoTime() - start;
        long atWork = world.persons().all().stream()
                .filter(person -> person.location() instanceof PersonLocation.AtWork)
                .count();
        return new WorkPass(elapsed, atWork);
    }

    /** What the save path pays in the core: the document, then every collection restored from it. */
    private static long saveLoadNanos(IdentityScaleFixture.Lists lists) {
        long start = System.nanoTime();
        IdentityScaleFixture.data(lists);
        IdentityScaleFixture.world(lists);
        return System.nanoTime() - start;
    }

    private static WorldSimulation simulation(IdentityScaleFixture.World world, long tick) {
        WorldSimulation simulation = new WorldSimulation(context(world, tick), List.of(
                new SubsistenceDriftSubsystem(),
                new ConstructionSubsystem(), new WorkRoutineSubsystem(),
                new FoodProductionSubsystem(), new HouseholdConsumptionSubsystem(),
                new PairingSubsystem(), new FertilitySubsystem(), new MortalitySubsystem()));
        assertEquals(PRODUCTION_SUBSYSTEMS, simulation.subsystemIds(),
                "the harness measures the production subsystem set, not a subset of it");
        simulation.restoreTick(tick);
        return simulation;
    }

    private static SimulationContext context(IdentityScaleFixture.World world, long tick) {
        return new SimulationContext(SimulationTime.of(tick), IdentityScaleFixture.NO_WORLD,
                world.settlements(), world.history(), new SimulationRandom(IdentityScaleFixture.SEED),
                world.persons(), world.buildings(), world.households());
    }

    private static long livingLaborers(IdentityScaleFixture.Lists lists) {
        return lists.people().stream()
                .filter(Person::alive)
                .filter(person -> person.occupation().kind() == OccupationKind.LABORER)
                .count();
    }

    /** The fastest of several rounds of the same work, which is the one least disturbed by the JVM. */
    private static long bestOf(int rounds, Runnable work) {
        long best = Long.MAX_VALUE;
        for (int round = 0; round < rounds; round++) {
            long start = System.nanoTime();
            work.run();
            best = Math.min(best, System.nanoTime() - start);
        }
        return best;
    }

    private static double millis(long nanos) {
        return nanos / 1_000_000.0;
    }

    private record Variant(String name, Supplier<IdentityScaleFixture.Lists> build) {
    }

    private record WorkPass(long nanos, long moved) {
    }

    private record Report(long quietNanosPerTick, long dayBoundaryNanos, long workPassNanos,
            long workPassMoved, long fullDayNanos, long saveLoadNanos, String variant) {
    }
}
