package com.citystates.simulation.settlement;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.citystates.simulation.SimulationContext;
import com.citystates.simulation.SimulationRandom;
import com.citystates.simulation.SimulationTime;
import com.citystates.simulation.Subsystem;
import com.citystates.simulation.WorldDimension;
import com.citystates.simulation.WorldPosition;
import com.citystates.simulation.WorldSimulation;
import com.citystates.simulation.WorldView;
import com.citystates.simulation.history.WorldHistory;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;

/**
 * The proof that the world can vary without becoming irreproducible.
 *
 * <p>Each test here corresponds to a way randomness could plausibly go wrong: not varying, varying
 * differently in two runs of the same world, varying identically no matter the seed, escaping its
 * bounds, leaking into history, or costing something on every Minecraft tick. A stateless
 * counter-based source makes most of these structurally impossible, but "structurally impossible" is
 * a claim about the design, and these are the tests that keep it true.
 */
class SubsistenceDriftSubsystemTest {

    private static final long SEED = 987654321L;
    private static final WorldView NO_WORLD = new WorldView() {
        @Override
        public long worldGameTime() {
            return 0L;
        }

        @Override
        public boolean isChunkLoaded(int chunkX, int chunkZ) {
            return false;
        }
    };

    // ------------------------------------------------------------------------------------------
    // The rule
    // ------------------------------------------------------------------------------------------

    /** A single drift run changes capacity by at most one, in either direction or not at all. */
    @Test
    void aDriftStepChangesCapacityByAtMostOne() {
        WorldSimulation simulation = worldWith(20L, SEED);
        long before = capacityOf(simulation, 1L);

        advanceToDriftBoundary(simulation, 1L);

        long after = capacityOf(simulation, 1L);
        assertTrue(Math.abs(after - before) <= 1L,
                "capacity moved from " + before + " to " + after + ", which is more than one step");
    }

    /** Capacity is not pinned: over a long run some settlements must actually move. */
    @Test
    void capacityActuallyVariesOverALongRun() {
        WorldSimulation simulation = worldWith(20L, SEED);

        Set<Long> observed = new HashSet<>();
        for (int run = 0; run < 200L; run++) {
            advanceToDriftBoundary(simulation, run + 1L);
            observed.add(capacityOf(simulation, 1L));
        }

        assertTrue(observed.size() > 1,
                "capacity never changed across 200 drift runs, so the randomness is not reaching the model");
    }

    /** Both directions occur. A drift that only ever grows would be a bug, not a model. */
    @Test
    void capacityMovesInBothDirections() {
        WorldSimulation up = worldWith(200L, SEED);
        WorldSimulation down = worldWith(200L, SEED);

        boolean rose = false;
        boolean fell = false;
        for (long run = 1L; run <= 200L && !(rose && fell); run++) {
            advanceToDriftBoundary(up, run);
            advanceToDriftBoundary(down, run);
            rose |= capacityOf(up, 1L) > 200L;
            fell |= capacityOf(down, 1L) < 200L;
        }

        assertTrue(rose, "capacity never rose above its starting value in 200 drift runs");
        assertTrue(fell, "capacity never fell below its starting value in 200 drift runs");
    }

    /** A settlement at the ceiling cannot go higher, and the draw is not retried until it fits. */
    @Test
    void capacityNeverExceedsTheUpperBound() {
        WorldSimulation simulation = worldWith((long) Settlement.MAX_CAPACITY, SEED);

        for (long run = 1L; run <= 300L; run++) {
            advanceToDriftBoundary(simulation, run);
            long capacity = capacityOf(simulation, 1L);
            assertTrue(capacity <= Settlement.MAX_CAPACITY,
                    "capacity escaped the upper bound: " + capacity);
        }
    }

    /** The same at the floor: capacity may reach zero but never go below it. */
    @Test
    void capacityNeverFallsBelowZero() {
        WorldSimulation simulation = worldWith(0L, SEED);

        for (long run = 1L; run <= 300L; run++) {
            advanceToDriftBoundary(simulation, run);
            long capacity = capacityOf(simulation, 1L);
            assertTrue(capacity >= 0L, "capacity became negative: " + capacity);
        }
    }

    /**
     * The bounds hold from either edge over a long run, not just in the first few steps. A clamp
     * that were applied only sometimes would pass the single-bound tests above.
     */
    @Test
    void boundsHoldOverALongRunFromBothEdges() {
        WorldSimulation atCeiling = worldWithMany((long) Settlement.MAX_CAPACITY, 8L, SEED);
        WorldSimulation atFloor = worldWithMany(0L, 8L, SEED);

        for (long run = 1L; run <= 200L; run++) {
            advanceToDriftBoundary(atCeiling, run);
            advanceToDriftBoundary(atFloor, run);
            for (Settlement settlement : atCeiling.settlements().all()) {
                assertTrue(settlement.subsistenceCapacity() <= Settlement.MAX_CAPACITY
                                && settlement.subsistenceCapacity() >= Settlement.MIN_CAPACITY,
                        "escaped the bounds at the ceiling: " + settlement.subsistenceCapacity());
            }
            for (Settlement settlement : atFloor.settlements().all()) {
                assertTrue(settlement.subsistenceCapacity() <= Settlement.MAX_CAPACITY
                                && settlement.subsistenceCapacity() >= Settlement.MIN_CAPACITY,
                        "escaped the bounds at the floor: " + settlement.subsistenceCapacity());
            }
        }
    }

    // ------------------------------------------------------------------------------------------
    // Determinism
    // ------------------------------------------------------------------------------------------

    /**
     * The headline property: two independently built worlds with the same seed evolve identically
     * over a long run, in both capacity and the population that reacts to it.
     */
    @Test
    void twoWorldsWithTheSameSeedEvolveIdentically() {
        WorldSimulation first = worldWithMany(Settlement.INITIAL_CAPACITY, 12L, SEED);
        WorldSimulation second = worldWithMany(Settlement.INITIAL_CAPACITY, 12L, SEED);

        for (long run = 1L; run <= 150L; run++) {
            advanceToDriftBoundary(first, run);
            advanceToDriftBoundary(second, run);
        }

        assertEquals(first.settlements().all(), second.settlements().all(),
                "two worlds with the same seed and the same founding order must evolve identically");
        assertTrue(anyCapacityChangedFromDefault(first),
                "the run must actually have changed something for this to prove anything");
    }

    /** The same seed and the same state produce the same capacities, run after run, forever. */
    @Test
    void theSameSeedRepeatsTheSameSequence() {
        List<Long> firstRun = capacitiesAfter(SubsistenceDriftSubsystem.DRIFT_INTERVAL_DAYS * 40L, SEED);
        List<Long> secondRun = capacitiesAfter(SubsistenceDriftSubsystem.DRIFT_INTERVAL_DAYS * 40L, SEED);

        assertEquals(firstRun, secondRun);
    }

    /** Different seeds must actually diverge, or the seed is a label rather than an input. */
    @Test
    void differentSeedsProduceDifferentWorlds() {
        List<Long> first = capacitiesAfter(SubsistenceDriftSubsystem.DRIFT_INTERVAL_DAYS * 60L, 1L);
        List<Long> second = capacitiesAfter(SubsistenceDriftSubsystem.DRIFT_INTERVAL_DAYS * 60L, 2L);
        List<Long> third = capacitiesAfter(SubsistenceDriftSubsystem.DRIFT_INTERVAL_DAYS * 60L, Long.MAX_VALUE);

        assertNotEquals(first, second, "seeds 1 and 2 produced identical worlds");
        assertNotEquals(first, third, "seeds 1 and Long.MAX_VALUE produced identical worlds");
    }

    /**
     * A settlement's outcome is addressed by its id, so a settlement drifts the same way whether it
     * is alone in the world or one of twenty. This is what keeps the result independent of
     * collection iteration order.
     */
    @Test
    void aSettlementsDriftDoesNotDependOnTheOtherSettlements() {
        SimulationRandom random = new SimulationRandom(SEED);
        long tick = SubsistenceDriftSubsystem.DRIFT_INTERVAL_DAYS * 7L * SimulationTime.TICKS_PER_DAY;

        // Alone, then as the first of twenty: the same id, the same tick, the same seed.
        WorldSimulation alone = worldWith(200L, SEED);
        WorldSimulation crowded = worldWithMany(200L, 20L, SEED);

        new SubsistenceDriftSubsystem().tick(new SimulationContext(SimulationTime.of(tick), NO_WORLD,
                alone.settlements(), WorldHistory.empty(), random));
        new SubsistenceDriftSubsystem().tick(new SimulationContext(SimulationTime.of(tick), NO_WORLD,
                crowded.settlements(), WorldHistory.empty(), random));

        assertEquals(capacityOf(alone, 1L), capacityOf(crowded, 1L),
                "a settlement's draw must depend on its own id, not on how many settlements exist");
    }

    // ------------------------------------------------------------------------------------------
    // Cadence: the cost is coarse, not per-tick
    // ------------------------------------------------------------------------------------------

    /**
     * The coarse-cadence guarantee, stated as object identity: a settlement is not touched at all
     * between drift boundaries. This is the property that keeps a settlement's per-tick cost at
     * zero, and a test that only checked the value would pass even if it were rewritten every tick.
     *
     * <p>Drift is the only subsystem registered here, so the identity check is about drift alone.
     * With population also registered the value would legitimately change once a day, and the
     * assertion would be measuring the wrong subsystem.
     */
    @Test
    void nothingHappensUntilTheDriftBoundary() {
        WorldSimulation simulation = new WorldSimulation(
                new SimulationContext(SimulationTime.ZERO, NO_WORLD,
                        Settlements.restore(List.of(settlementWith(1L, 200L))), WorldHistory.empty(),
                        new SimulationRandom(SEED)),
                List.of(new SubsistenceDriftSubsystem()));
        Settlement before = simulation.settlements().all().get(0);
        long interval = SubsistenceDriftSubsystem.DRIFT_INTERVAL_DAYS * SimulationTime.TICKS_PER_DAY;

        // Tick to one before the first boundary: 240,000 ticks, not a day.
        for (long tick = 0L; tick < interval - 1L; tick++) {
            simulation.tick();
        }

        assertSame(before, simulation.settlements().all().get(0),
                "a settlement must not be rewritten on a tick that is not a drift boundary");
        assertEquals(200L, capacityOf(simulation, 1L));

        simulation.tick();

        assertEquals(interval, simulation.tickCount());
    }

    /** The interval is a whole number of in-game days, so drift lands on day boundaries. */
    @Test
    void theDriftIntervalIsAWholeNumberOfDays() {
        SubsistenceDriftSubsystem drift = new SubsistenceDriftSubsystem();
        long interval = drift.intervalTicks();

        assertEquals(0L, interval % SimulationTime.TICKS_PER_DAY,
                "drift must land on a day boundary so the two subsystems agree on when a day is");
        assertTrue(drift.intervalTicks() > new PopulationSubsystem().intervalTicks(),
                "drift must be rarer than the daily population step");
    }

    /** The two subsystems run on their own cadences and do not interfere. */
    @Test
    void theDriftSubsystemHasItsOwnStableIdentity() {
        assertEquals("subsistence-drift", new SubsistenceDriftSubsystem().id());
        assertNotEquals(new PopulationSubsystem().id(), new SubsistenceDriftSubsystem().id());
    }

    // ------------------------------------------------------------------------------------------
    // What it must not do
    // ------------------------------------------------------------------------------------------

    /**
     * Drift does not move people. Population changes only through {@link PopulationSubsystem}, so a
     * world running drift alone must leave every population untouched — and since a settlement's
     * count is a projection of the living identities that belong to it
     * ({@code docs/adr/0035-demographic-authority.md}), a settlement founded with nobody in it has no
     * people to move and reads zero however long drift runs.
     */
    @Test
    void driftAloneDoesNotChangePopulation() {
        Settlements settlements = Settlements.empty();
        WorldSimulation simulation = new WorldSimulation(
                new SimulationContext(SimulationTime.ZERO, NO_WORLD, settlements, WorldHistory.empty(),
                        new SimulationRandom(SEED)),
                List.of(new SubsistenceDriftSubsystem()));
        simulation.restoreTick(0L);
        simulation.foundSettlement("Aquileia", WorldPosition.overworld(0, 0));

        for (long run = 1L; run <= 100L; run++) {
            advanceToDriftBoundary(simulation, run);
        }

        assertEquals(0L, populationOf(simulation, 1L),
                "only PopulationSubsystem may move population, and founding created none");
    }

    /** An ordinary fluctuation is not a historical fact, or history becomes a drift log. */
    @Test
    void driftRecordsNoHistoryFacts() {
        WorldSimulation simulation = worldWithMany(200L, 6L, SEED);

        for (long run = 1L; run <= 200L; run++) {
            advanceToDriftBoundary(simulation, run);
        }

        assertEquals(0, simulation.history().size(),
                "capacity drift is state, not an event worth recording; history must stay empty");
    }

    /** A world with no settlements has nothing to drift, and must not fail. */
    @Test
    void anEmptyWorldChangesNothing() {
        WorldSimulation simulation = new WorldSimulation(
                new SimulationContext(SimulationTime.ZERO, NO_WORLD, Settlements.empty(), WorldHistory.empty(),
                        new SimulationRandom(SEED)),
                List.of(new SubsistenceDriftSubsystem()));

        for (long run = 1L; run <= 20L; run++) {
            advanceToDriftBoundary(simulation, run);
        }

        assertTrue(simulation.settlements().isEmpty());
    }

    /** A settlement whose draw says "no change" is not replaced, so snapshots stay stable. */
    @Test
    void aSettlementIsLeftAloneWhenItsDrawIsNoChange() {
        long tick = SubsistenceDriftSubsystem.DRIFT_INTERVAL_DAYS * SimulationTime.TICKS_PER_DAY;

        // Find a (seed, tick) whose draw for a capacity-200 settlement is "unchanged", so the
        // no-replacement behaviour is observed rather than assumed.
        Long chosenSeed = null;
        for (long candidate = 0L; candidate < 200L && chosenSeed == null; candidate++) {
            if (SubsistenceDriftSubsystem.nextCapacity(new SimulationRandom(candidate), tick,
                    settlementWith(1L, 200L)) == 200L) {
                chosenSeed = candidate;
            }
        }
        assertTrue(chosenSeed != null, "no seed produced a no-change draw, so the case is unreachable");

        Settlements settlements = Settlements.restore(List.of(settlementWith(1L, 200L)));
        SimulationRandom random = new SimulationRandom(chosenSeed);
        Settlement before = settlements.all().get(0);

        new SubsistenceDriftSubsystem().tick(new SimulationContext(
                SimulationTime.of(tick), NO_WORLD, settlements, WorldHistory.empty(), random));

        assertSame(before, settlements.all().get(0),
                "a no-change draw must not replace the settlement value");
    }

    /** A snapshot handed out before a drift run is unaffected by it. */
    @Test
    void earlierSnapshotsAreUnaffectedByADriftRun() {
        WorldSimulation simulation = worldWith(200L, SEED);
        List<Settlement> before = simulation.settlements().all();

        for (long run = 1L; run <= 20L; run++) {
            advanceToDriftBoundary(simulation, run);
        }

        for (Settlement settlement : before) {
            assertEquals(200L, settlement.subsistenceCapacity(),
                    "an earlier snapshot must not change under its holder");
        }
    }

    /**
     * Capacity is not settable from outside the package: there is no public mutation API.
     *
     * <p>The mutation exists — {@code withSubsistenceCapacity} — but it is package-private, like
     * {@code withPopulation}, so a command or a caller in another module cannot reach it. Asserted
     * by modifier rather than by an access attempt, because this test lives in the same package and
     * could therefore call it; what matters is that nothing *outside* the package can. If this ever
     * goes public, the admin surface acquires a hole that ADR-0009 explicitly refuses to cut.
     */
    @Test
    void capacityCannotBeMutatedFromOutsideThePackage() throws NoSuchMethodException {
        int modifiers = Settlement.class
                .getDeclaredMethod("withSubsistenceCapacity", long.class)
                .getModifiers();

        assertFalse(java.lang.reflect.Modifier.isPublic(modifiers),
                "withSubsistenceCapacity must not be public, or capacity becomes a settable value");
        assertFalse(java.lang.reflect.Modifier.isProtected(modifiers),
                "withSubsistenceCapacity must not be protected either");
        assertTrue(java.lang.reflect.Modifier.isPublic(
                        Settlement.class.getDeclaredMethod("capacity").getModifiers()),
                "reading the capacity is public: it is state, and inspection is how operators see it");

        // Population is held to the same standard, for the same reason.
        assertFalse(java.lang.reflect.Modifier.isPublic(
                        Settlement.class.getDeclaredMethod("withPopulation", long.class).getModifiers()),
                "withPopulation must not be public");
    }

    // ------------------------------------------------------------------------------------------
    // Fixtures and helpers
    // ------------------------------------------------------------------------------------------

    /**
     * A settlement at a given capacity with nobody in it: these worlds carry no identities, so under
     * the identity-authoritative model their population is zero and the load-time reconciliation
     * agrees. Capacity is what drift moves, and it is what these tests assert.
     */
    private static Settlement settlementWith(long id, long capacity) {
        return new Settlement(SettlementId.of(id), "Settlement " + id, SimulationTime.ZERO,
                WorldPosition.of(WorldDimension.of("minecraft:overworld"), (int) id, 0), 0L, capacity);
    }

    /** One settlement, population and drift subsystems both registered. */
    private static WorldSimulation worldWith(long capacity, long seed) {
        return worldWithMany(capacity, 1L, seed);
    }

    /**
     * `count` settlements with the given capacity, plus both subsystems. Built by restore rather
     * than by founding, because a settlement at an unusual capacity cannot be founded into one.
     */
    private static WorldSimulation worldWithMany(long capacity, long count, long seed) {
        List<Settlement> settlements = new ArrayList<>();
        for (long id = 1L; id <= count; id++) {
            settlements.add(settlementWith(id, capacity));
        }
        return new WorldSimulation(
                new SimulationContext(SimulationTime.ZERO, NO_WORLD, Settlements.restore(settlements),
                        WorldHistory.empty(), new SimulationRandom(seed)),
                List.of(new PopulationSubsystem(), new SubsistenceDriftSubsystem()));
    }

    /**
     * Ticks up to the `run`th drift boundary. Boundaries are absolute (multiples of the interval),
     * so this lands on exactly the tick the dispatcher will fire on.
     */
    private static void advanceToDriftBoundary(WorldSimulation simulation, long run) {
        long interval = SubsistenceDriftSubsystem.DRIFT_INTERVAL_DAYS * SimulationTime.TICKS_PER_DAY;
        long target = run * interval;
        while (simulation.tickCount() < target) {
            simulation.tick();
        }
    }

    private static List<Long> capacitiesAfter(long driftRuns, long seed) {
        WorldSimulation simulation = worldWith(Settlement.INITIAL_CAPACITY, seed);
        for (long run = 1L; run <= driftRuns; run++) {
            advanceToDriftBoundary(simulation, run);
        }
        return simulation.settlements().all().stream().map(Settlement::subsistenceCapacity).toList();
    }

    private static boolean anyCapacityChangedFromDefault(WorldSimulation simulation) {
        return simulation.settlements().all().stream()
                .anyMatch(settlement -> settlement.subsistenceCapacity() != Settlement.INITIAL_CAPACITY);
    }

    private static long capacityOf(WorldSimulation simulation, long id) {
        return simulation.settlements().find(SettlementId.of(id)).orElseThrow().subsistenceCapacity();
    }

    private static long populationOf(WorldSimulation simulation, long id) {
        return simulation.settlements().find(SettlementId.of(id)).orElseThrow().population();
    }

    /** Guards the fixture: the two subsystems must not share an id, or dispatch would be ambiguous. */
    @Test
    void theFixtureSubsystemsAreDistinct() {
        Set<String> ids = new HashSet<>();
        for (Subsystem subsystem : List.of(new PopulationSubsystem(), new SubsistenceDriftSubsystem())) {
            assertTrue(ids.add(subsystem.id()), "duplicate subsystem id in the fixture");
        }
    }
}
