package com.citystates.simulation;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.citystates.simulation.history.HistoricalFact;
import com.citystates.simulation.history.SettlementFounded;
import com.citystates.simulation.history.WorldHistory;
import com.citystates.simulation.settlement.PopulationSubsystem;
import com.citystates.simulation.settlement.Settlement;
import com.citystates.simulation.settlement.Settlements;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * These tests are the reason the core is a separate module: they run in milliseconds, with no
 * game, no world and no server.
 */
class WorldSimulationTest {

    @Test
    void advancesTheClockByExactlyOneTick() {
        WorldSimulation simulation = new WorldSimulation(context(), List.of());

        assertEquals(0L, simulation.tickCount());
        simulation.tick();
        assertEquals(1L, simulation.tickCount());
        simulation.tick();
        assertEquals(2L, simulation.tickCount());
    }

    @Test
    void dispatchesSubsystemsInDeclarationOrder() {
        List<String> calls = new ArrayList<>();
        WorldSimulation simulation = new WorldSimulation(context(), List.of(
                recording("first", calls),
                recording("second", calls),
                recording("third", calls)));

        simulation.tick();

        assertEquals(List.of("first", "second", "third"), calls);
        assertEquals(List.of("first", "second", "third"), simulation.subsystemIds());
    }

    @Test
    void onlyRunsSubsystemsWhoseCadenceIsDue() {
        List<Long> everyTick = new ArrayList<>();
        List<Long> everyFive = new ArrayList<>();
        WorldSimulation simulation = new WorldSimulation(context(), List.of(
                recordingTicks("every_tick", 1L, everyTick),
                recordingTicks("every_five", 5L, everyFive)));

        for (int i = 0; i < 12; i++) {
            simulation.tick();
        }

        assertEquals(List.of(1L, 2L, 3L, 4L, 5L, 6L, 7L, 8L, 9L, 10L, 11L, 12L), everyTick);
        assertEquals(List.of(5L, 10L), everyFive);
    }

    @Test
    void subsystemsSeeTheContextForTheTickBeingProcessed() {
        List<Long> observedSimulationTick = new ArrayList<>();
        List<Long> observedWorldGameTime = new ArrayList<>();
        WorldView world = new TestWorld(1234L, true);
        SimulationContext context = new SimulationContext(
                SimulationTime.ZERO, world, Settlements.empty(), WorldHistory.empty());
        WorldSimulation simulation = new WorldSimulation(context, List.of(new Subsystem() {
            @Override
            public String id() {
                return "observer";
            }

            @Override
            public void tick(SimulationContext ctx) {
                observedSimulationTick.add(ctx.time().tick());
                observedWorldGameTime.add(ctx.world().worldGameTime());
            }
        }));

        simulation.tick();
        simulation.tick();

        assertEquals(List.of(1L, 2L), observedSimulationTick);
        assertEquals(List.of(1234L, 1234L), observedWorldGameTime);
    }

    /**
     * The core invariant behind "state is not a system": a settlement costs nothing per tick and is
     * not touched by existing. If this test ever needs to change, it should be because a subsystem
     * was deliberately given that job, not because something started iterating settlements on a
     * timer.
     */
    @Test
    void settlementsAreReachableButNeverTicked() {
        Settlements settlements = Settlements.empty();
        Settlement founded = settlements.create("Trinacria", SimulationTime.of(1200L), WorldPosition.overworld(64, -32));
        WorldSimulation simulation = new WorldSimulation(
                contextWith(settlements, WorldHistory.empty()), List.of());

        for (int i = 0; i < 500; i++) {
            simulation.tick();
        }

        assertSame(settlements, simulation.settlements());
        assertEquals(List.of(founded), simulation.settlements().all());
        assertEquals(founded, simulation.settlements().find(founded.id()).orElseThrow());
    }

    /**
     * The other half of "state is not a system": history is not a system either. Nothing appends on a
     * timer, no tick is recorded, and a thousand ticks that record nothing leave the record byte for
     * byte as it was — which is what makes "the world has a history" mean something other than "the
     * world has a clock".
     */
    @Test
    void historyGrowsOnlyWhenSomethingIsRecorded() {
        WorldHistory history = WorldHistory.empty();
        WorldSimulation simulation = new WorldSimulation(contextWith(Settlements.empty(), history), List.of());
        simulation.restoreTick(1200L);
        simulation.foundSettlement("Aquileia", WorldPosition.overworld(64, -32));
        List<HistoricalFact> afterFounding = simulation.history().all();

        for (int i = 0; i < 1000; i++) {
            simulation.tick();
        }

        assertSame(history, simulation.history());
        assertEquals(afterFounding, simulation.history().all());
        assertEquals(1, simulation.history().size());
    }

    /**
     * Population moves because a subsystem was registered, not because settlements exist or because
     * time passes. The same world, advanced the same number of days, diverges the moment the
     * subsystem is absent — which is what makes "what is autonomous behaviour" a registration
     * decision rather than an accident of the engine.
     */
    @Test
    void populationOnlyMovesWhenASubsystemIsRegistered() {
        Settlements autonomous = Settlements.empty();
        WorldSimulation withPopulation = new WorldSimulation(
                contextWith(autonomous, WorldHistory.empty()), List.of(new PopulationSubsystem()));
        withPopulation.restoreTick(0L);
        withPopulation.foundSettlement("Aquileia", WorldPosition.overworld(64, -32));

        Settlements inert = Settlements.empty();
        WorldSimulation withoutPopulation = new WorldSimulation(
                contextWith(inert, WorldHistory.empty()), List.of());
        withoutPopulation.restoreTick(0L);
        withoutPopulation.foundSettlement("Aquileia", WorldPosition.overworld(64, -32));

        for (int day = 0; day < 100; day++) {
            advanceDays(withPopulation, 1L);
            advanceDays(withoutPopulation, 1L);
        }

        // A founded settlement holds nobody, so a hundred days of the autonomous rule takes it to a
        // hundred people, and the same world with no subsystems registered leaves it at none.
        assertEquals(100L, withPopulation.settlements().all().get(0).population());
        assertEquals(0L, withoutPopulation.settlements().all().get(0).population());
    }

    @Test
    void resumesFromAPersistedClockWithoutRepeatingOrSkippingATick() {
        WorldSimulation simulation = new WorldSimulation(context(), List.of());

        simulation.restoreTick(500L);
        assertEquals(500L, simulation.tickCount());
        simulation.tick();
        assertEquals(501L, simulation.tickCount());
    }

    // ------------------------------------------------------------------------------------------
    // Founding: the operation that keeps settlement state and history together
    // ------------------------------------------------------------------------------------------

    /**
     * The invariant the simulation owns: creating a settlement and recording that it happened are
     * one operation, dated from the simulation clock rather than from whatever a caller passes.
     */
    @Test
    void foundingASettlementRecordsStateAndHistoryTogether() {
        Settlements settlements = Settlements.empty();
        WorldHistory history = WorldHistory.empty();
        WorldSimulation simulation = new WorldSimulation(contextWith(settlements, history), List.of());
        simulation.restoreTick(1200L);

        Settlement founded = simulation.foundSettlement("Aquileia", WorldPosition.overworld(64, -32));

        assertEquals(List.of(founded), settlements.all());
        assertEquals(SimulationTime.of(1200L), founded.foundedAt());
        assertEquals(1, history.size());

        SettlementFounded fact = (SettlementFounded) history.all().get(0);
        assertEquals(SimulationTime.of(1200L), fact.at());
        assertEquals(founded, fact.settlement());
    }

    /**
     * The raw storage path is deliberately still available, and deliberately records nothing: it is
     * what tests and loaders use, and it is how the two paths stay distinguishable.
     */
    @Test
    void creatingThroughStorageDirectlyRecordsNoHistory() {
        Settlements settlements = Settlements.empty();
        WorldHistory history = WorldHistory.empty();
        new WorldSimulation(contextWith(settlements, history), List.of());

        settlements.create("Aquileia", SimulationTime.of(1200L), WorldPosition.overworld(0, 0));

        assertEquals(1, settlements.size());
        assertTrue(history.isEmpty());
    }

    /** History keeps the order things happened in, including within a single tick. */
    @Test
    void foundingHistoryIsChronologicalAndDeterministic() {
        WorldSimulation simulation = new WorldSimulation(contextWith(Settlements.empty(), WorldHistory.empty()),
                List.of());

        simulation.restoreTick(1200L);
        simulation.foundSettlement("Aquileia", WorldPosition.overworld(64, -32));
        simulation.foundSettlement("Ravenna", WorldPosition.overworld(-40, 200));
        for (int i = 0; i < 2400; i++) {
            simulation.tick();
        }
        simulation.foundSettlement("Verona", WorldPosition.overworld(0, 0));

        assertEquals(List.of(1200L, 1200L, 3600L),
                simulation.history().all().stream().map(fact -> fact.at().tick()).toList());
        assertEquals(List.of("Aquileia", "Ravenna", "Verona"),
                simulation.history().all().stream()
                        .map(fact -> ((SettlementFounded) fact).settlement().name())
                        .toList());
    }

    @Test
    void rejectsDuplicateSubsystemIds() {
        IllegalArgumentException thrown = assertThrows(IllegalArgumentException.class,
                () -> new WorldSimulation(context(), List.of(recording("dup", new ArrayList<>()),
                        recording("dup", new ArrayList<>()))));

        assertTrue(thrown.getMessage().contains("duplicate subsystem id"));
    }

    @Test
    void rejectsNonPositiveCadence() {
        Subsystem broken = new Subsystem() {
            @Override
            public String id() {
                return "broken";
            }

            @Override
            public long intervalTicks() {
                return 0L;
            }

            @Override
            public void tick(SimulationContext context) {
            }
        };

        IllegalArgumentException thrown = assertThrows(IllegalArgumentException.class,
                () -> new WorldSimulation(context(), List.of(broken)));

        assertTrue(thrown.getMessage().contains("non-positive interval"));
    }

    @Test
    void rejectsBlankSubsystemId() {
        assertThrows(IllegalArgumentException.class,
                () -> new WorldSimulation(context(), List.of(recording("  ", new ArrayList<>()))));
    }

    private static SimulationContext context() {
        return contextWith(Settlements.empty(), WorldHistory.empty());
    }

    private static void advanceDays(WorldSimulation simulation, long days) {
        long ticks = days * SimulationTime.TICKS_PER_DAY;
        for (long i = 0L; i < ticks; i++) {
            simulation.tick();
        }
    }

    private static SimulationContext contextWith(Settlements settlements, WorldHistory history) {
        return new SimulationContext(SimulationTime.ZERO, new TestWorld(0L, true), settlements, history);
    }

    private static Subsystem recording(String id, List<String> calls) {
        return new Subsystem() {
            @Override
            public String id() {
                return id;
            }

            @Override
            public void tick(SimulationContext context) {
                calls.add(id);
            }
        };
    }

    private static Subsystem recordingTicks(String id, long interval, List<Long> observed) {
        return new Subsystem() {
            @Override
            public String id() {
                return id;
            }

            @Override
            public long intervalTicks() {
                return interval;
            }

            @Override
            public void tick(SimulationContext context) {
                observed.add(context.time().tick());
            }
        };
    }

    /** A stand-in world. Nothing in the core should need more than this to be tested. */
    private record TestWorld(long gameTime, boolean loaded) implements WorldView {
        @Override
        public long worldGameTime() {
            return gameTime;
        }

        @Override
        public boolean isChunkLoaded(int chunkX, int chunkZ) {
            return loaded;
        }
    }
}
