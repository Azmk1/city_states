package com.citystates.simulation.data;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.citystates.simulation.SimulationContext;
import com.citystates.simulation.SimulationTime;
import com.citystates.simulation.WorldDimension;
import com.citystates.simulation.WorldPosition;
import com.citystates.simulation.WorldSimulation;
import com.citystates.simulation.WorldView;
import com.citystates.simulation.history.SettlementFounded;
import com.citystates.simulation.history.WorldHistory;
import com.citystates.simulation.settlement.PopulationSubsystem;
import com.citystates.simulation.settlement.Settlement;
import com.citystates.simulation.settlement.SettlementId;
import com.citystates.simulation.settlement.Settlements;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * The round trip that matters: the live model is projected into the persisted shape, the persisted
 * shape is migrated and read back, and the world that comes back is the world that was saved.
 *
 * <p>The glue module owns the bytes; this proves the projection and the model agree, which is where
 * a simulation actually loses data when it loses data.
 */
class SimulationDataRoundTripTest {

    /** The core needs almost nothing from the world to run, which is the point of the port. */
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
    void settlementsSurviveSavingAndReloadingUnchanged() {
        Settlements live = Settlements.empty();
        live.create("Aquileia", SimulationTime.of(1200L), WorldPosition.overworld(64, -32));
        live.create("Ravenna", SimulationTime.of(3600L), WorldPosition.overworld(-40, 200));

        SimulationData saved = new SimulationData(SimulationData.CURRENT_VERSION, 4800L, live.all(), List.of());

        SimulationData loaded = SimulationDataMigrations.migrate(saved);
        Settlements reloaded = Settlements.restore(loaded.settlements());

        assertEquals(live.all(), reloaded.all());
        assertEquals(4800L, loaded.tick());
        assertTrue(loaded.isCurrent());
    }

    /**
     * The whole history path, from the operation that creates history to the reloaded value: found
     * settlements through the simulation, project, migrate, restore, and compare the facts.
     */
    @Test
    void foundingHistorySurvivesSavingAndReloadingUnchanged() {
        Settlements settlements = Settlements.empty();
        WorldHistory history = WorldHistory.empty();
        WorldSimulation simulation = new WorldSimulation(
                new SimulationContext(SimulationTime.ZERO, NO_WORLD, settlements, history), List.of());

        simulation.restoreTick(1200L);
        Settlement aquileia = simulation.foundSettlement("Aquileia", WorldPosition.overworld(64, -32));
        for (int i = 0; i < 2400; i++) {
            simulation.tick();
        }
        Settlement ravenna = simulation.foundSettlement("Ravenna",
                WorldPosition.of(WorldDimension.of("minecraft:the_nether"), -40, 200));

        SimulationData saved = new SimulationData(
                SimulationData.CURRENT_VERSION, simulation.tickCount(), settlements.all(), history.all());

        SimulationData loaded = SimulationDataMigrations.migrate(saved);
        Settlements reloadedSettlements = Settlements.restore(loaded.settlements());
        WorldHistory reloadedHistory = WorldHistory.restore(loaded.history());

        assertEquals(settlements.all(), reloadedSettlements.all());
        assertEquals(history.all(), reloadedHistory.all());
        assertEquals(2, reloadedHistory.size());

        List<SettlementFounded> facts = reloadedHistory.all().stream()
                .map(SettlementFounded.class::cast)
                .toList();
        assertEquals(aquileia, facts.get(0).settlement());
        assertEquals(1200L, facts.get(0).at().tick());
        assertEquals(ravenna, facts.get(1).settlement());
        assertEquals(3600L, facts.get(1).at().tick());
        assertEquals("minecraft:the_nether", facts.get(1).settlement().location().dimension().id());
    }

    /** Reloading must not restart the world's identity sequence. */
    @Test
    void aReloadedWorldContinuesAllocatingIds() {
        Settlements live = Settlements.empty();
        live.create("Aquileia", SimulationTime.of(1200L), WorldPosition.overworld(64, -32));
        live.create("Ravenna", SimulationTime.of(3600L), WorldPosition.overworld(-40, 200));

        Settlements reloaded = Settlements.restore(SimulationDataMigrations.migrate(
                        new SimulationData(SimulationData.CURRENT_VERSION, 4800L, live.all(), List.of()))
                .settlements());

        Settlement next = reloaded.create("Verona", SimulationTime.of(7200L), WorldPosition.overworld(0, 0));

        assertEquals(3L, next.id().value());
    }

    /**
     * Population and capacity are accumulated state, so the projection has to carry both: save,
     * reload, and the settlement is the settlement that was saved, mid-growth, several simulated
     * days on. The days chosen here stay below the capacity, so a regression that drops capacity
     * from the projection shows up as a different population, not just a different value.
     */
    @Test
    void populationAndCapacitySurviveSavingAndReloadingUnchanged() {
        Settlements settlements = Settlements.empty();
        WorldHistory history = WorldHistory.empty();
        WorldSimulation simulation = new WorldSimulation(
                new SimulationContext(SimulationTime.ZERO, NO_WORLD, settlements, history),
                List.of(new PopulationSubsystem()));
        simulation.restoreTick(0L);
        simulation.foundSettlement("Aquileia", WorldPosition.overworld(64, -32));
        advanceDays(simulation, 37L);

        SimulationData saved = new SimulationData(
                SimulationData.CURRENT_VERSION, simulation.tickCount(), settlements.all(), history.all());

        SimulationData loaded = SimulationDataMigrations.migrate(saved);
        Settlements reloaded = Settlements.restore(loaded.settlements());

        assertEquals(settlements.all(), reloaded.all());
        assertEquals(137L, reloaded.all().get(0).population());
        assertEquals(Settlement.INITIAL_CAPACITY, reloaded.all().get(0).subsistenceCapacity());
        // The founding fact still holds the population and capacity the settlement was founded with:
        // a growing settlement must not rewrite its own history.
        SettlementFounded foundingFact = (SettlementFounded) history.all().get(0);
        assertEquals(Settlement.INITIAL_POPULATION, foundingFact.settlement().population());
        assertEquals(Settlement.INITIAL_CAPACITY, foundingFact.settlement().subsistenceCapacity());
    }

    /**
     * A world that reached equilibrium and saved there reloads at equilibrium, and a resumed world
     * stays there instead of resuming its old growth: the daily step is a function of the saved
     * population and capacity, not of a counter the projection forgot.
     */
    @Test
    void anEquilibriumWorldReloadsAndStaysAtItsCapacity() {
        Settlements settlements = Settlements.empty();
        WorldHistory history = WorldHistory.empty();
        WorldSimulation simulation = new WorldSimulation(
                new SimulationContext(SimulationTime.ZERO, NO_WORLD, settlements, history),
                List.of(new PopulationSubsystem()));
        simulation.restoreTick(0L);
        simulation.foundSettlement("Aquileia", WorldPosition.overworld(64, -32));
        advanceDays(simulation, 365L);
        assertEquals(Settlement.INITIAL_CAPACITY, settlements.all().get(0).population());

        SimulationData loaded = SimulationDataMigrations.migrate(new SimulationData(
                SimulationData.CURRENT_VERSION, simulation.tickCount(), settlements.all(), history.all()));
        WorldSimulation resumed = new WorldSimulation(
                new SimulationContext(SimulationTime.of(loaded.tick()), NO_WORLD,
                        Settlements.restore(loaded.settlements()), WorldHistory.restore(loaded.history())),
                List.of(new PopulationSubsystem()));
        advanceDays(resumed, 30L);

        assertEquals(Settlement.INITIAL_CAPACITY, resumed.settlements().all().get(0).population());
    }

    /**
     * The reproducibility property at the level that matters: two independent runs of the same
     * actions produce the same persisted data, population included, a simulated year apart from
     * nothing.
     */
    @Test
    void twoIdenticalSimulationRunsProduceIdenticalSaveData() {
        SimulationData first = runAndProject();
        SimulationData second = runAndProject();

        assertEquals(first, second);
    }

    private static SimulationData runAndProject() {
        Settlements settlements = Settlements.empty();
        WorldHistory history = WorldHistory.empty();
        WorldSimulation simulation = new WorldSimulation(
                new SimulationContext(SimulationTime.ZERO, NO_WORLD, settlements, history),
                List.of(new PopulationSubsystem()));
        simulation.restoreTick(1200L);
        simulation.foundSettlement("Aquileia", WorldPosition.overworld(64, -32));
        advanceDays(simulation, 40L);
        simulation.foundSettlement("Ravenna", WorldPosition.overworld(-40, 200));
        advanceDays(simulation, 10L);
        return new SimulationData(
                SimulationData.CURRENT_VERSION, simulation.tickCount(), settlements.all(), history.all());
    }

    private static void advanceDays(WorldSimulation simulation, long days) {
        long ticks = days * SimulationTime.TICKS_PER_DAY;
        for (long i = 0L; i < ticks; i++) {
            simulation.tick();
        }
    }

    @Test
    void aVersionOneWorldReloadsAsAWorldWithoutSettlementsOrHistory() {
        SimulationData fromOlderBuild = new SimulationData(1, 12_000L, List.of(), List.of());

        SimulationData migrated = SimulationDataMigrations.migrate(fromOlderBuild);

        assertTrue(migrated.isCurrent());
        assertEquals(12_000L, migrated.tick());
        assertTrue(Settlements.restore(migrated.settlements()).isEmpty());
        assertTrue(WorldHistory.restore(migrated.history()).isEmpty());
    }

    /**
     * The compatibility guarantee for players upgrading from the build that shipped settlements:
     * their settlements come back, and history stays empty rather than being back-filled from the
     * founding times we happen to know.
     */
    @Test
    void aVersionTwoWorldKeepsItsSettlementsAndGainsNoHistory() {
        Settlements fromOlderBuild = Settlements.empty();
        fromOlderBuild.create("Aquileia", SimulationTime.of(1200L), WorldPosition.overworld(64, -32));
        fromOlderBuild.create("Ravenna", SimulationTime.of(3600L), WorldPosition.overworld(-40, 200));
        SimulationData versionTwo = new SimulationData(2, 4800L, fromOlderBuild.all(), List.of());

        SimulationData migrated = SimulationDataMigrations.migrate(versionTwo);

        assertEquals(2, migrated.settlements().size());
        assertEquals(fromOlderBuild.all(), Settlements.restore(migrated.settlements()).all());
        assertTrue(migrated.history().isEmpty(), "migration must not invent historical facts");
    }

    /**
     * The compatibility guarantee for the build that shipped history: a v3 world keeps its
     * settlements, keeps its history, and takes the founding population and capacity baselines,
     * which are the only readings a document with no population and no capacity field can have. No
     * fact is invented and no time is credited: the settlement is a day old, not a day old and
     * counting.
     */
    @Test
    void aVersionThreeWorldKeepsItsSettlementsAndTakesTheFoundingBaselines() {
        Settlements fromOlderBuild = Settlements.empty();
        fromOlderBuild.create("Aquileia", SimulationTime.of(1200L), WorldPosition.overworld(64, -32));
        SettlementFounded fact = new SettlementFounded(SimulationTime.of(1200L), fromOlderBuild.all().get(0));
        SimulationData versionThree = new SimulationData(3, 4800L, fromOlderBuild.all(), List.of(fact));

        SimulationData migrated = SimulationDataMigrations.migrate(versionThree);

        assertEquals(SimulationData.CURRENT_VERSION, migrated.dataVersion());
        assertEquals(4800L, migrated.tick());
        assertEquals(1, migrated.settlements().size());
        assertEquals(Settlement.INITIAL_POPULATION, migrated.settlements().get(0).population());
        assertEquals(Settlement.INITIAL_CAPACITY, migrated.settlements().get(0).subsistenceCapacity());
        assertEquals(1, migrated.history().size());
        assertEquals(Settlement.INITIAL_POPULATION,
                ((SettlementFounded) migrated.history().get(0)).settlement().population());
    }

    /**
     * The compatibility guarantee for the build that shipped population but not subsistence
     * capacity: a v4 world keeps its population exactly, takes the founding capacity baseline, and
     * is still able to move the next day rather than being frozen at a value it never modelled.
     */
    @Test
    void aVersionFourWorldKeepsItsPopulationAndTakesTheFoundingCapacity() {
        Settlement fromOlderBuild = new Settlement(SettlementId.of(1L), "Aquileia", SimulationTime.of(1200L),
                WorldPosition.overworld(64, -32), 137L, Settlement.INITIAL_CAPACITY);
        SimulationData versionFour = new SimulationData(4, 4800L, List.of(fromOlderBuild), List.of());

        SimulationData migrated = SimulationDataMigrations.migrate(versionFour);

        assertEquals(SimulationData.CURRENT_VERSION, migrated.dataVersion());
        assertEquals(1, migrated.settlements().size());
        assertEquals(137L, migrated.settlements().get(0).population());
        assertEquals(Settlement.INITIAL_CAPACITY, migrated.settlements().get(0).subsistenceCapacity());
        assertTrue(migrated.history().isEmpty(), "migration must not invent historical facts");
    }

    @Test
    void projectionsDoNotAliasCallerState() {
        Settlements live = Settlements.empty();
        live.create("Aquileia", SimulationTime.of(1200L), WorldPosition.overworld(64, -32));
        WorldHistory history = WorldHistory.empty();
        history.record(new SettlementFounded(
                SimulationTime.of(1200L), live.all().get(0)));

        SimulationData data = new SimulationData(
                SimulationData.CURRENT_VERSION, 4800L, live.all(), history.all());

        live.create("Ravenna", SimulationTime.of(3600L), WorldPosition.overworld(-40, 200));
        history.record(new SettlementFounded(
                SimulationTime.of(3600L), live.all().get(1)));

        assertEquals(1, data.settlements().size());
        assertEquals(2, live.size());
        assertEquals(1, data.history().size());
        assertEquals(2, history.size());
        assertNotSame(live.all(), data.settlements());
    }

    @Test
    void reTickKeepsTheSchemaVersionAndEverythingElse() {
        Settlements live = Settlements.empty();
        live.create("Aquileia", SimulationTime.of(1200L), WorldPosition.overworld(64, -32));
        SimulationData data = new SimulationData(SimulationData.CURRENT_VERSION, 100L, live.all(), List.of());

        SimulationData later = data.withTick(200L);

        assertEquals(200L, later.tick());
        assertEquals(data.dataVersion(), later.dataVersion());
        assertEquals(data.settlements(), later.settlements());
        assertEquals(data.history(), later.history());
    }
}
