package com.citystates.simulation.settlement;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.citystates.simulation.SimulationContext;
import com.citystates.simulation.SimulationTime;
import com.citystates.simulation.Subsystem;
import com.citystates.simulation.WorldDimension;
import com.citystates.simulation.WorldPosition;
import com.citystates.simulation.WorldSimulation;
import com.citystates.simulation.WorldView;
import com.citystates.simulation.history.WorldHistory;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * The proof that the world has a causal relationship in it: population moves <i>towards</i> the
 * number of people a settlement's conditions sustain, and stops there.
 *
 * <p>These tests advance millions of simulated ticks in milliseconds, because none of them involves
 * Minecraft. That is the entire reason the core is a separate module.
 */
class PopulationSubsystemTest {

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

    @Test
    void isNamedAndRunsOncePerInGameDay() {
        Subsystem subsystem = new PopulationSubsystem();

        assertEquals("population", subsystem.id());
        assertEquals(SimulationTime.TICKS_PER_DAY, subsystem.intervalTicks());
    }

    @Test
    void aNewSettlementStartsAtTheFoundingBaseline() {
        WorldSimulation simulation = simulationWithPopulation();

        Settlement founded = simulation.foundSettlement("Aquileia", WorldPosition.overworld(64, -32));

        assertEquals(Settlement.INITIAL_POPULATION, founded.population());
        assertEquals(Settlement.INITIAL_CAPACITY, founded.subsistenceCapacity());
    }

    // ------------------------------------------------------------------------------------------
    // The rule: towards capacity, and no further
    // ------------------------------------------------------------------------------------------

    /** Below capacity, population grows towards it. */
    @Test
    void belowCapacityPopulationGrowsTowardsIt() {
        WorldSimulation simulation = worldWith(100L, 200L);

        advanceDays(simulation, 1L);

        assertEquals(101L, population(simulation));
    }

    /** At capacity, population does not move at all. */
    @Test
    void atCapacityPopulationIsStable() {
        WorldSimulation simulation = worldWith(200L, 200L);
        List<Settlement> before = simulation.settlements().all();

        advanceDays(simulation, 50L);

        assertEquals(200L, population(simulation));
        assertSame(before.get(0), simulation.settlements().all().get(0),
                "a settlement at capacity must not even be replaced by a new value");
    }

    /** Above capacity, population declines towards it. */
    @Test
    void aboveCapacityPopulationDeclinesTowardsIt() {
        WorldSimulation simulation = worldWith(250L, 200L);

        advanceDays(simulation, 1L);

        assertEquals(249L, population(simulation));
    }

    /**
     * The whole point of a unit step: a settlement reaches its capacity exactly and stays there, from
     * either side, however long the run. A rule that overshot — growing 1 per day past the target,
     * or oscillating around it — would pass the one-day tests above and fail here.
     */
    @Test
    void aLongSimulationCannotOvershootTheEquilibrium() {
        WorldSimulation growing = worldWith(100L, 200L);
        WorldSimulation shrinking = worldWith(260L, 200L);

        advanceDays(growing, 365L);
        advanceDays(shrinking, 365L);

        assertEquals(200L, population(growing), "growth must stop exactly at capacity, not pass it");
        assertEquals(200L, population(shrinking), "decline must stop exactly at capacity, not pass it");

        // ...and hold, rather than drift.
        advanceDays(growing, 365L);
        advanceDays(shrinking, 365L);
        assertEquals(200L, population(growing));
        assertEquals(200L, population(shrinking));
    }

    /** The floor is unreachable: a settlement with no capacity and people loses its last one. */
    @Test
    void populationNeverBecomesNegative() {
        WorldSimulation simulation = worldWith(2L, 0L);

        advanceDays(simulation, 10L);

        assertEquals(0L, population(simulation));
    }

    /** A settlement that starts empty and cannot support anyone does not conjure people. */
    @Test
    void anEmptySettlementWithNoCapacityStaysEmpty() {
        WorldSimulation simulation = worldWith(0L, 0L);

        advanceDays(simulation, 100L);

        assertEquals(0L, population(simulation));
    }

    // ------------------------------------------------------------------------------------------
    // Determinism and cadence
    // ------------------------------------------------------------------------------------------

    /**
     * The determinism property: identical initial state and identical simulated time give identical
     * populations, over a simulated year rather than a simulated minute. Nothing about the rule
     * depends on wall-clock time, iteration luck, or how the work was divided between the runs.
     */
    @Test
    void identicalRunsProduceIdenticalPopulationsOverASimulatedYear() {
        WorldSimulation first = simulationWithPopulation();
        first.restoreTick(0L);
        first.foundSettlement("Aquileia", WorldPosition.overworld(64, -32));
        first.foundSettlement("Ravenna", WorldPosition.of(WorldDimension.of("minecraft:the_nether"), -40, 200));

        WorldSimulation second = simulationWithPopulation();
        second.restoreTick(0L);
        second.foundSettlement("Aquileia", WorldPosition.overworld(64, -32));
        second.foundSettlement("Ravenna", WorldPosition.of(WorldDimension.of("minecraft:the_nether"), -40, 200));

        advanceDays(first, 365L);
        advanceDays(second, 365L);

        assertEquals(first.tickCount(), second.tickCount());
        assertEquals(Settlement.INITIAL_CAPACITY, populationOf(first, "Aquileia"));
        assertEquals(Settlement.INITIAL_CAPACITY, populationOf(first, "Ravenna"));
        assertEquals(first.settlements().all(), second.settlements().all());
    }

    /**
     * Population follows simulation time, not the number of times something looked. A settlement
     * founded a day before the end of a run has one fewer day of movement than one founded at the
     * start, and the difference is exactly the founding time.
     */
    @Test
    void populationReflectsHowLongASettlementHasExisted() {
        WorldSimulation simulation = simulationWithPopulation();
        simulation.restoreTick(0L);
        simulation.foundSettlement("Aquileia", WorldPosition.overworld(64, -32));

        advanceDays(simulation, 99L);
        simulation.foundSettlement("Ravenna", WorldPosition.overworld(-40, 200));
        advanceDays(simulation, 1L);

        assertEquals(Settlement.INITIAL_POPULATION + 100L, populationOf(simulation, "Aquileia"));
        assertEquals(Settlement.INITIAL_POPULATION + 1L, populationOf(simulation, "Ravenna"));
    }

    /**
     * The coarse-cadence guarantee, stated as an exact boundary and then as object identity: 23,999
     * ticks do not merely fail to change the value, they never touch a settlement at all.
     */
    @Test
    void nothingHappensUntilTheDayBoundary() {
        WorldSimulation simulation = simulationWithPopulation();
        simulation.restoreTick(0L);
        simulation.foundSettlement("Aquileia", WorldPosition.overworld(64, -32));
        List<Settlement> before = simulation.settlements().all();

        advanceTicks(simulation, SimulationTime.TICKS_PER_DAY - 1L);

        assertEquals(SimulationTime.TICKS_PER_DAY - 1L, simulation.tickCount());
        assertEquals(Settlement.INITIAL_POPULATION, population(simulation));
        assertSame(before.get(0), simulation.settlements().all().get(0),
                "a settlement must not be rewritten on a tick that is not a day boundary");

        simulation.tick();

        assertEquals(SimulationTime.TICKS_PER_DAY, simulation.tickCount());
        assertEquals(Settlement.INITIAL_POPULATION + 1L, population(simulation));
        assertNotSame(before.get(0), simulation.settlements().all().get(0));
    }

    /**
     * Population is state, not history. A world whose population moves every day must not accumulate
     * a fact per day, or the history file becomes a population log wearing a domain model's clothes.
     */
    @Test
    void populationChangesAreNotRecordedAsHistory() {
        Settlements settlements = Settlements.empty();
        WorldHistory history = WorldHistory.empty();
        WorldSimulation simulation = new WorldSimulation(
                new SimulationContext(SimulationTime.ZERO, NO_WORLD, settlements, history),
                List.of(new PopulationSubsystem()));
        simulation.restoreTick(0L);
        simulation.foundSettlement("Aquileia", WorldPosition.overworld(64, -32));

        advanceDays(simulation, 30L);

        assertEquals(1, history.size(), "only the founding is a historical fact");
        assertEquals(Settlement.INITIAL_POPULATION + 30L, population(simulation));
    }

    /** A snapshot handed out before a day boundary must not change underneath its holder. */
    @Test
    void previouslyReturnedSnapshotsAreUnaffectedByADailyStep() {
        Settlements settlements = Settlements.empty();
        WorldSimulation simulation = new WorldSimulation(
                new SimulationContext(SimulationTime.ZERO, NO_WORLD, settlements, WorldHistory.empty()),
                List.of(new PopulationSubsystem()));
        simulation.restoreTick(0L);
        simulation.foundSettlement("Aquileia", WorldPosition.overworld(64, -32));
        List<Settlement> before = settlements.all();
        Settlement beforeFirst = before.get(0);

        advanceDays(simulation, 10L);

        assertEquals(Settlement.INITIAL_POPULATION, beforeFirst.population());
        assertNotSame(before, settlements.all());
        assertEquals(Settlement.INITIAL_POPULATION + 10L, settlements.all().get(0).population());
        // The index and the ordered list were replaced together, so lookups see the new value too.
        assertNotSame(beforeFirst, settlements.find(beforeFirst.id()).orElseThrow());
        assertEquals(Settlement.INITIAL_POPULATION + 10L,
                settlements.find(beforeFirst.id()).orElseThrow().population());
    }

    /** A world with no settlements pays nothing and has nothing to move. */
    @Test
    void anEmptyWorldChangesNothing() {
        Settlements settlements = Settlements.empty();
        WorldSimulation simulation = new WorldSimulation(
                new SimulationContext(SimulationTime.ZERO, NO_WORLD, settlements, WorldHistory.empty()),
                List.of(new PopulationSubsystem()));

        advanceDays(simulation, 100L);

        assertTrue(settlements.isEmpty());
    }

    // ------------------------------------------------------------------------------------------
    // Fixtures and helpers
    // ------------------------------------------------------------------------------------------

    private static WorldSimulation simulationWithPopulation() {
        return new WorldSimulation(
                new SimulationContext(SimulationTime.ZERO, NO_WORLD, Settlements.empty(), WorldHistory.empty()),
                List.of(new PopulationSubsystem()));
    }

    /**
     * A world with one settlement at a given population and capacity, restored rather than founded —
     * the only way to build one above its capacity without waiting for a save file.
     */
    private static WorldSimulation worldWith(long population, long capacity) {
        Settlement settlement = new Settlement(SettlementId.of(1L), "Aquileia", SimulationTime.of(0L),
                WorldPosition.overworld(0, 0), population, capacity);
        return new WorldSimulation(
                new SimulationContext(SimulationTime.ZERO, NO_WORLD, Settlements.restore(List.of(settlement)),
                        WorldHistory.empty()),
                List.of(new PopulationSubsystem()));
    }

    private static long population(WorldSimulation simulation) {
        return simulation.settlements().all().get(0).population();
    }

    private static long populationOf(WorldSimulation simulation, String name) {
        return simulation.settlements().all().stream()
                .filter(settlement -> settlement.name().equals(name))
                .findFirst()
                .orElseThrow(() -> new AssertionError("no settlement named " + name))
                .population();
    }

    private static void advanceDays(WorldSimulation simulation, long days) {
        advanceTicks(simulation, days * SimulationTime.TICKS_PER_DAY);
    }

    private static void advanceTicks(WorldSimulation simulation, long ticks) {
        // Chunked so that a long run does not sit in one enormous loop; it also keeps the peak
        // allocation identical to a server's day-by-day ticking.
        long remaining = ticks;
        while (remaining > 0L) {
            long chunk = Math.min(remaining, 10_000_000L);
            for (long i = 0L; i < chunk; i++) {
                simulation.tick();
            }
            remaining -= chunk;
        }
    }
}
