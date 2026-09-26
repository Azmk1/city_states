package com.citystates.simulation.person;

import static org.junit.jupiter.api.Assertions.assertEquals;

import com.citystates.simulation.SimulationContext;
import com.citystates.simulation.SimulationRandom;
import com.citystates.simulation.SimulationTime;
import com.citystates.simulation.WorldPosition;
import com.citystates.simulation.WorldSimulation;
import com.citystates.simulation.WorldView;
import com.citystates.simulation.building.Building;
import com.citystates.simulation.building.BuildingId;
import com.citystates.simulation.building.BuildingProjection;
import com.citystates.simulation.building.BuildingType;
import com.citystates.simulation.building.Buildings;
import com.citystates.simulation.building.Construction;
import com.citystates.simulation.household.Household;
import com.citystates.simulation.household.HouseholdId;
import com.citystates.simulation.household.Households;
import com.citystates.simulation.history.WorldHistory;
import com.citystates.simulation.settlement.Settlement;
import com.citystates.simulation.settlement.SettlementId;
import com.citystates.simulation.settlement.Settlements;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;

/**
 * What the daily routine costs, and what the same boundary would have cost without the batched
 * commit.
 *
 * <p>Run with {@code --info} to read the figures. The routine introduced a cost the model had not
 * previously had — a pass that moves the whole population — so the harness measures the pass that
 * moves everybody, the pass that moves nobody (with and without the phase memo), one work-anchor
 * resolution per person, and the cohort boundary done the old way, one record at a time.
 *
 * <p>The counts and identities are asserted so that a timing cannot be measuring the wrong thing; the
 * durations are printed, because a benchmark is a record, not a gate.
 */
class MeasureWorkRoutineCostTest {

    private static final SettlementId AQUILEIA = SettlementId.of(1L);
    private static final long SEED = 0x51ECA710L;
    private static final int[] SIZES = {1_000, 10_000, 100_000};
    private static final long WORK_START = WorkRoutineSubsystem.WORK_START_TICKS_INTO_DAY;
    private static final long WORK_END = WorkRoutineSubsystem.WORK_END_TICKS_INTO_DAY;

    /** The world is never consulted, so a cost that needed it would throw rather than be timed. */
    private static final WorldView NO_WORLD = new WorldView() {
        @Override
        public long worldGameTime() {
            throw new AssertionError("the work routine must not read the Minecraft clock");
        }

        @Override
        public boolean isChunkLoaded(int chunkX, int chunkZ) {
            throw new AssertionError("the work routine must not inspect or load chunks");
        }
    };

    @Test
    void measureTheRoutineAtRepresentativeWorldSizes() {
        for (int size : SIZES) {
            // Each round builds its own world: a pass mutates the population, so measuring two
            // things on one fixture would time the second against a world the first already moved.
            long transition = bestOf(5, () -> transitionPass(populatedWorld(size)));
            long scanOnly = bestOf(5, () -> noTransitionPass(populatedWorld(size)));
            long skipped = bestOf(5, () -> skippedPass(populatedWorld(size)));
            long anchors = bestOf(5, () -> resolveEveryWorkAnchor(populatedWorld(size)));
            long allocation = allocatedBy(populatedWorld(size));

            System.out.println("work n=" + size
                    + " transitionPass=" + duration(transition)
                    + " noTransitionScan=" + duration(scanOnly)
                    + " noTransitionSkipped=" + duration(skipped)
                    + " workAnchorEach=" + duration(anchors)
                    + " transitionAlloc=" + mebibytes(allocation)
                    + " perTickCost=0 (cadence " + WorkRoutineSubsystem.INTERVAL_TICKS + " ticks, "
                    + (SimulationTime.TICKS_PER_DAY / WorkRoutineSubsystem.INTERVAL_TICKS) + " passes/day)");
        }

        // The alternative the batch replaced, measured rather than asserted. At 100,000 people the
        // per-record path is tens of billions of element copies, so it is measured at 1,000 and
        // 10,000 only: that is not a slow measurement, it is a wrong one to take.
        for (int size : new int[] {1_000, 10_000}) {
            long batch = bestOf(3, () -> batchedHalfCohort(size));
            long perPerson = bestOf(3, () -> perPersonHalfCohort(size));
            System.out.println("work cohort n=" + size
                    + " batchedHalf=" + duration(batch)
                    + " perPersonHalf=" + duration(perPerson)
                    + " ratio=" + String.format("%.1fx", (double) perPerson / (double) batch));
        }
    }

    /** A pass that moves the whole home-side cohort to work: the cost a boundary actually pays. */
    private static long transitionPass(Fixture fixture) {
        WorkRoutineSubsystem routine = new WorkRoutineSubsystem();
        SimulationContext context = contextAt(fixture, WORK_START);
        long start = System.nanoTime();
        routine.tick(context);
        long elapsed = System.nanoTime() - start;
        assertEquals(fixture.size, fixture.atWork(fixture.simulation()),
                "after the work boundary the whole population is at work, so the pass moved the home half");
        return elapsed;
    }

    /** A pass whose phase has not changed: the scan that finds nobody to move. */
    private static long noTransitionPass(Fixture fixture) {
        WorkRoutineSubsystem fresh = new WorkRoutineSubsystem();
        SimulationContext context = contextAt(fixture, WORK_START);
        fresh.tick(context);
        WorkRoutineSubsystem another = new WorkRoutineSubsystem();
        long start = System.nanoTime();
        another.tick(contextAt(fixture, WORK_START + 4_000L));
        return System.nanoTime() - start;
    }

    /** The same no-op pass with the phase memo warm: what the other 23,998 ticks of the day cost. */
    private static long skippedPass(Fixture fixture) {
        WorkRoutineSubsystem routine = new WorkRoutineSubsystem();
        routine.tick(contextAt(fixture, WORK_START));
        long start = System.nanoTime();
        routine.tick(contextAt(fixture, WORK_START + 4_000L));
        return System.nanoTime() - start;
    }

    /** One work-anchor resolution per person, which is the per-person term an interest scan pays. */
    private static long resolveEveryWorkAnchor(Fixture fixture) {
        WorldSimulation simulation = fixture.simulation;
        long start = System.nanoTime();
        int resolved = 0;
        for (Person person : simulation.persons().all()) {
            if (person.location() instanceof PersonLocation.AtWork
                    && simulation.locationAnchor(person).isPresent()) {
                resolved++;
            }
        }
        long elapsed = System.nanoTime() - start;
        assertEquals(fixture.size / 2, resolved, "every worker's anchor resolves to its workplace");
        return elapsed;
    }

    /** Allocation of a full transition pass, which is where a rebuild would show up. */
    private static long allocatedBy(Fixture fixture) {
        SimulationContext context = contextAt(fixture, WORK_START);
        long before = allocatedBytes();
        new WorkRoutineSubsystem().tick(context);
        return allocatedSince(before);
    }

    /** Half the cohort moved in one batched commit. */
    private static long batchedHalfCohort(int size) {
        Fixture fixture = populatedWorld(size);
        List<Person> atHome = homeSide(fixture.simulation);
        long start = System.nanoTime();
        int moved = fixture.simulation.persons().relocateForRoutine(atHome.stream()
                .map(person -> new RoutineMove(person.id(), PersonLocation.atWork())).toList());
        long elapsed = System.nanoTime() - start;
        assertEquals(atHome.size(), moved);
        return elapsed;
    }

    /** The same half cohort, one person at a time, through the ordinary single-record path. */
    private static long perPersonHalfCohort(int size) {
        Fixture fixture = populatedWorld(size);
        List<Person> atHome = homeSide(fixture.simulation);
        long start = System.nanoTime();
        for (Person person : atHome) {
            fixture.simulation.persons().placeAtWork(person.id());
        }
        long elapsed = System.nanoTime() - start;
        assertEquals(fixture.size, fixture.atWork(fixture.simulation),
                "the home-side half was moved by the per-person path too, one rebuild each");
        return elapsed;
    }

    private static List<Person> homeSide(WorldSimulation simulation) {
        return simulation.persons().all().stream()
                .filter(person -> person.location() instanceof PersonLocation.AtHome)
                .toList();
    }

    /**
     * One eligible worker per person, half at work and half at home, in households of four.
     *
     * <p>Two properties of the fixture matter to the numbers. Records are restored rather than
     * created through the API, because every create and every membership commits a whole-collection
     * rebuild and a 100,000-person world assembled that way would spend the measurement in its own
     * fixture. And the households are small: a household is a family, so the fixture is
     * {@code size / 4} households each with a home building, which is also what makes the membership
     * lookup a lookup rather than a scan.
     */
    private static Fixture populatedWorld(int size) {
        int perHousehold = 4;
        int householdCount = Math.max(1, size / perHousehold);
        List<Person> people = new ArrayList<>(size);
        List<Household> households = new ArrayList<>(householdCount);
        List<Building> buildings = new ArrayList<>(householdCount + 1);
        for (int index = 1; index <= householdCount; index++) {
            buildings.add(hall(index));
        }
        buildings.add(hall(householdCount + 1L));
        BuildingId workplace = BuildingId.of(householdCount + 1L);
        for (int index = 0; index < size; index++) {
            PersonId id = PersonId.of(index + 1L);
            HouseholdId householdId = HouseholdId.of((index / perHousehold) + 1L);
            boolean atWork = index % 2 == 0;
            people.add(new Person(id, "Worker" + index, AQUILEIA, true, 0L, false, List.of(),
                    Optional.empty(), Optional.empty(),
                    atWork ? PersonLocation.atWork() : PersonLocation.atHome(householdId),
                    Occupation.laborer(workplace)));
        }
        for (int index = 1; index <= householdCount; index++) {
            List<PersonId> members = new ArrayList<>(perHousehold);
            for (int offset = 0; offset < perHousehold; offset++) {
                int person = (index - 1) * perHousehold + offset + 1;
                if (person <= size) {
                    members.add(PersonId.of(person));
                }
            }
            households.add(new Household(HouseholdId.of(index), AQUILEIA, members,
                    Optional.of(BuildingId.of(index))));
        }
        WorldSimulation simulation = new WorldSimulation(new SimulationContext(SimulationTime.ZERO, NO_WORLD,
                Settlements.restore(List.of(new Settlement(AQUILEIA, "Aquileia", SimulationTime.ZERO,
                        WorldPosition.overworld(0, 0)))),
                WorldHistory.empty(), new SimulationRandom(SEED), Persons.restore(List.copyOf(people)),
                Buildings.restore(buildings), Households.restore(households)),
                List.of(new WorkRoutineSubsystem()));
        assertEquals(size, simulation.persons().all().size());
        assertEquals(size / 2, homeSide(simulation).size(), "the fixture is split evenly");
        assertEquals(householdCount, simulation.households().all().size());
        return new Fixture(simulation, size);
    }

    private static Building hall(long id) {
        return new Building(BuildingId.of(id), BuildingType.HALL, AQUILEIA,
                WorldPosition.overworld((int) (id % 4_096L) * 10, (int) (id / 4_096L) * 10), 64,
                new Construction(Construction.DEFAULT_REQUIRED_WORK, Construction.DEFAULT_REQUIRED_WORK),
                BuildingProjection.notStarted());
    }

    /** The world's own collections, seen at one logical time, which is all a subsystem ever gets. */
    private static SimulationContext contextAt(Fixture fixture, long tick) {
        WorldSimulation simulation = fixture.simulation;
        return new SimulationContext(SimulationTime.of(tick), NO_WORLD, simulation.settlements(),
                simulation.history(), new SimulationRandom(SEED), simulation.persons(),
                simulation.buildings(), simulation.households());
    }

    private static long bestOf(int rounds, Timing timing) {
        long best = Long.MAX_VALUE;
        for (int round = 0; round < rounds; round++) {
            best = Math.min(best, timing.run());
        }
        return best;
    }

    private static String duration(long nanos) {
        return nanos >= 1_000_000L
                ? String.format("%.3fms", nanos / 1_000_000.0)
                : String.format("%.1fus", nanos / 1_000.0);
    }

    private static String mebibytes(long bytes) {
        return bytes < 0L ? "n/a" : String.format("%.2fMiB", bytes / (1024.0 * 1024.0));
    }

    private static long allocatedBytes() {
        return ALLOCATIONS == null ? -1L
                : ALLOCATIONS.getThreadAllocatedBytes(Thread.currentThread().threadId());
    }

    private static long allocatedSince(long before) {
        long after = allocatedBytes();
        return before < 0L || after < 0L ? -1L : after - before;
    }

    private static final com.sun.management.ThreadMXBean ALLOCATIONS = allocationBean();

    private static com.sun.management.ThreadMXBean allocationBean() {
        java.lang.management.ThreadMXBean bean = java.lang.management.ManagementFactory.getThreadMXBean();
        return bean instanceof com.sun.management.ThreadMXBean sun && sun.isThreadAllocatedMemorySupported()
                ? sun
                : null;
    }

    @FunctionalInterface
    private interface Timing {
        long run();
    }

    private record Fixture(WorldSimulation simulation, int size) {

        int atWork(WorldSimulation simulation) {
            return (int) simulation.persons().all().stream()
                    .filter(person -> person.location() instanceof PersonLocation.AtWork)
                    .count();
        }
    }
}
