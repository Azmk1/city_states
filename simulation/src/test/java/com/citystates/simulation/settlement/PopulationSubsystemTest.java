package com.citystates.simulation.settlement;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.citystates.simulation.SimulationContext;
import com.citystates.simulation.SimulationTime;
import com.citystates.simulation.Subsystem;
import com.citystates.simulation.WorldPosition;
import com.citystates.simulation.WorldSimulation;
import com.citystates.simulation.WorldView;
import com.citystates.simulation.history.WorldHistory;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * The proof that the world changes on its own: a subsystem, a coarse cadence, and a deterministic
 * rule that needs nothing from a player and nothing from a random number generator.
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
    }

    /**
     * The coarse-cadence guarantee, stated as an exact boundary: 23,999 ticks change nothing, tick
     * 24,000 adds one. This is the test that says "not every Minecraft tick".
     */
    @Test
    void nothingHappensUntilTheDayBoundary() {
        WorldSimulation simulation = simulationWithPopulation();
        simulation.restoreTick(0L);
        simulation.foundSettlement("Aquileia", WorldPosition.overworld(64, -32));

        advanceTicks(simulation, SimulationTime.TICKS_PER_DAY - 1L);

        assertEquals(SimulationTime.TICKS_PER_DAY - 1L, simulation.tickCount());
        assertEquals(Settlement.INITIAL_POPULATION, populationOf(simulation, "Aquileia"));

        simulation.tick();

        assertEquals(Settlement.INITIAL_POPULATION + 1L, populationOf(simulation, "Aquileia"));
    }

    /**
     * The determinism property: identical initial state and identical simulated time give identical
     * populations, over a simulated year rather than a simulated minute. Nothing about the rule
     * depends on wall-clock time, iteration luck or how the work was divided between the two runs.
     */
    @Test
    void identicalRunsProduceIdenticalPopulationsOverASimulatedYear() {
        WorldSimulation first = simulationWithPopulation();
        first.restoreTick(0L);
        first.foundSettlement("Aquileia", WorldPosition.overworld(64, -32));
        first.foundSettlement("Ravenna", WorldPosition.overworld(-40, 200));

        WorldSimulation second = simulationWithPopulation();
        second.restoreTick(0L);
        second.foundSettlement("Aquileia", WorldPosition.overworld(64, -32));
        second.foundSettlement("Ravenna", WorldPosition.overworld(-40, 200));

        advanceDays(first, 365L);
        advanceDays(second, 365L);

        assertEquals(first.tickCount(), second.tickCount());
        assertEquals(Settlement.INITIAL_POPULATION + 365L, populationOf(first, "Aquileia"));
        assertEquals(Settlement.INITIAL_POPULATION + 365L, populationOf(first, "Ravenna"));
        assertEquals(first.settlements().all(), second.settlements().all());
    }

    /**
     * Population follows simulation time, not the number of times something looked. A settlement
     * founded a day before the end of a run has one fewer day of growth than one founded at the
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
        assertEquals(Settlement.INITIAL_POPULATION + 30L, populationOf(simulation, "Aquileia"));
    }

    /**
     * A snapshot handed out before a day boundary must not change underneath its holder, exactly as
     * for any other replacement of the stored settlement values.
     */
    @Test
    void previouslyReturnedSnapshotsAreUnaffectedByGrowth() {
        Settlements settlements = Settlements.empty();
        WorldSimulation simulation = new WorldSimulation(
                new SimulationContext(SimulationTime.ZERO, NO_WORLD, settlements, WorldHistory.empty()),
                List.of(new PopulationSubsystem()));
        simulation.restoreTick(0L);
        simulation.foundSettlement("Aquileia", WorldPosition.overworld(64, -32));
        List<Settlement> before = settlements.all();
        Settlement beforeFirst = before.get(0);

        advanceDays(simulation, 10L);

        assertEquals(Settlement.INITIAL_POPULATION, beforeFirst.population(), "an earlier snapshot must not change");
        assertNotSame(before, settlements.all());
        assertEquals(Settlement.INITIAL_POPULATION + 10L, settlements.all().get(0).population());
        // The index and the ordered list were replaced together, so lookups see the new value too.
        assertNotSame(beforeFirst, settlements.find(beforeFirst.id()).orElseThrow());
        assertEquals(Settlement.INITIAL_POPULATION + 10L,
                settlements.find(beforeFirst.id()).orElseThrow().population());
    }

    /** A world with no settlements pays nothing and has nothing to grow. */
    @Test
    void anEmptyWorldGrowsNothing() {
        Settlements settlements = Settlements.empty();
        WorldSimulation simulation = new WorldSimulation(
                new SimulationContext(SimulationTime.ZERO, NO_WORLD, settlements, WorldHistory.empty()),
                List.of(new PopulationSubsystem()));

        advanceDays(simulation, 100L);

        assertTrue(settlements.isEmpty());
    }

    private static WorldSimulation simulationWithPopulation() {
        return new WorldSimulation(
                new SimulationContext(SimulationTime.ZERO, NO_WORLD, Settlements.empty(), WorldHistory.empty()),
                List.of(new PopulationSubsystem()));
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
        for (long i = 0L; i < ticks; i++) {
            simulation.tick();
        }
    }
}
