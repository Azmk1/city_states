package com.citystates.simulation.building;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.citystates.simulation.SimulationContext;
import com.citystates.simulation.SimulationRandom;
import com.citystates.simulation.SimulationTime;
import com.citystates.simulation.WorldPosition;
import com.citystates.simulation.WorldSimulation;
import com.citystates.simulation.WorldView;
import com.citystates.simulation.data.SimulationData;
import com.citystates.simulation.data.SimulationDataMigrations;
import com.citystates.simulation.history.WorldHistory;
import com.citystates.simulation.person.Person;
import com.citystates.simulation.person.Persons;
import com.citystates.simulation.settlement.PopulationSubsystem;
import com.citystates.simulation.settlement.Settlement;
import com.citystates.simulation.settlement.SettlementId;
import com.citystates.simulation.settlement.Settlements;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * The claim this slice exists to prove: a building finishes being built whether or not anybody is
 * looking at the world it is in, and the blocks turn up afterwards.
 *
 * <p>Everything here runs with no game, no world and no chunks. That is not a convenience — it is
 * the argument. If a building's construction needed a loaded chunk to progress, this file could not
 * exist, and neither could the architecture it defends. The world fixture used by most of these
 * tests throws if it is asked anything, so a test that accidentally introduced a dependency would
 * fail rather than quietly pass against a permissive stub.
 */
class BuildingConstructionTest {

    /**
     * A world that may not be consulted.
     *
     * <p>Every method here fails the test on purpose. A building that is being constructed must not
     * ask whether its chunk is loaded, what time the world thinks it is, or anything else: the whole
     * property under test is that construction is a function of simulated time alone. A permissive
     * stub returning "false" would let a regression through as a slower build rather than a broken
     * one, so the failure has to be loud.
     */
    private static final WorldView UNASKABLE_WORLD = new WorldView() {
        @Override
        public long worldGameTime() {
            throw new AssertionError("construction must not read the world's clock");
        }

        @Override
        public boolean isChunkLoaded(int chunkX, int chunkZ) {
            throw new AssertionError("construction must not ask whether a chunk is loaded");
        }
    };

    private static final SettlementId SETTLEMENT = SettlementId.of(1L);
    private static final BuildingId ID = BuildingId.of(1L);
    private static final int CELLS = BuildingBlueprint.cellCount(BuildingType.HALL);

    // ------------------------------------------------------------------------------------------
    // The model: a counter, and nothing else
    // ------------------------------------------------------------------------------------------

    @Test
    void isNamedAndRunsOncePerInGameHour() {
        ConstructionSubsystem subsystem = new ConstructionSubsystem();

        assertEquals("building-construction", subsystem.id());
        assertEquals(1000L, subsystem.intervalTicks(), "one in-game hour at the default day length");
    }

    /** A building is declared, unbuilt, with no work done and nothing projected. */
    @Test
    void aDeclaredBuildingHasNoWorkDoneAndNoBlocks() {
        WorldSimulation simulation = world();

        Building building = simulation.createBuilding(BuildingType.HALL, SETTLEMENT,
                WorldPosition.overworld(100, 200), 64);

        assertEquals(0L, building.construction().work());
        assertEquals(Construction.DEFAULT_REQUIRED_WORK, building.construction().required());
        assertEquals(Construction.Status.NOT_STARTED, building.construction().status());
        assertEquals(BuildingProjection.Status.NOT_STARTED, building.projection().status(),
                "declaring a building must not start its projection either");
    }

    /** The counters are validated, so a corrupt document is refused rather than believed. */
    @Test
    void anImpossibleConstructionIsRejected() {
        assertThrows(IllegalArgumentException.class, () -> new Construction(0L, 0L));
        assertThrows(IllegalArgumentException.class, () -> new Construction(-1L, 3L));
        assertThrows(IllegalArgumentException.class, () -> new Construction(4L, 3L));
        assertThrows(IllegalArgumentException.class, () -> Construction.starting().advanced(0L));
        assertThrows(IllegalArgumentException.class,
                () -> Buildings.empty().advanceConstruction(0L));
    }

    /** Work clamps at the requirement rather than overshooting or failing. */
    @Test
    void workStopsAtTheRequirement() {
        Construction construction = Construction.starting();

        for (int pass = 0; pass < 10; pass++) {
            construction = construction.advanced(1L);
        }

        assertEquals(Construction.DEFAULT_REQUIRED_WORK, construction.work());
        assertTrue(construction.isComplete());
        assertSame(construction, construction.advanced(1L),
                "a finished building must not even look like it was modified");
    }

    // ------------------------------------------------------------------------------------------
    // Cadence, and independence from the world
    // ------------------------------------------------------------------------------------------

    /**
     * The coarse-cadence guarantee, stated as an exact boundary and then as object identity: 999
     * ticks do not merely fail to change the value, they never touch a building at all.
     */
    @Test
    void nothingHappensUntilTheHourlyBoundary() {
        WorldSimulation simulation = world();
        simulation.createBuilding(BuildingType.HALL, SETTLEMENT, WorldPosition.overworld(0, 0), 64);
        Building before = current(simulation);

        advanceTicks(simulation, ConstructionSubsystem.INTERVAL_TICKS - 1L);

        assertEquals(ConstructionSubsystem.INTERVAL_TICKS - 1L, simulation.tickCount());
        assertEquals(0L, current(simulation).construction().work());
        assertSame(before, current(simulation),
                "a building must not be rewritten on a tick that is not a construction boundary");

        simulation.tick();

        assertEquals(ConstructionSubsystem.INTERVAL_TICKS, simulation.tickCount());
        assertEquals(1L, current(simulation).construction().work());
        assertNotSame(before, current(simulation));
    }

    /**
     * The whole point, in one test: the world fixture throws if anything reads it, and a building
     * still finishes. Nothing about loadedness, proximity or blocks is available to the rule.
     */
    @Test
    void constructionCompletesWithNoWorldPresentAtAll() {
        WorldSimulation simulation = world();

        simulation.createBuilding(BuildingType.HALL, SETTLEMENT, WorldPosition.overworld(100_000, -50_000),
                64);
        advanceToCompletion(simulation);

        Building finished = current(simulation);
        assertTrue(finished.construction().isComplete());
        assertEquals(Construction.Status.COMPLETE, finished.construction().status());
        assertEquals(0L, finished.projection().claimedMask(),
                "finishing a construction confirms nothing: no block was ever looked at");
        assertEquals(BuildingProjection.Status.NOT_STARTED, finished.projection().status());
    }

    /** A finished city is not scanned, reallocated, or even re-listed on every pass. */
    @Test
    void aFinishedBuildingIsLeftCompletelyAlone() {
        WorldSimulation simulation = world();
        simulation.createBuilding(BuildingType.HALL, SETTLEMENT, WorldPosition.overworld(0, 0), 64);
        advanceToCompletion(simulation);
        List<Building> before = simulation.buildings().all();

        advanceTicks(simulation, ConstructionSubsystem.INTERVAL_TICKS * 10L);

        assertSame(before, simulation.buildings().all(),
                "a pass over a finished city must not even replace the list it hands out");
        assertEquals(0, simulation.buildings().advanceConstruction(ConstructionSubsystem.WORK_PER_PASS));
    }

    // ------------------------------------------------------------------------------------------
    // The ordering: construction completes before any projection work
    // ------------------------------------------------------------------------------------------

    /**
     * The invariant, in both directions and through the public API: a requested projection is held
     * at zero work until the construction is complete, and then released. Asking more often, or
     * asking earlier, cannot buy a block.
     */
    @Test
    void noProjectionWorkExistsBeforeTheConstructionIsComplete() {
        WorldSimulation simulation = world();
        simulation.createBuilding(BuildingType.HALL, SETTLEMENT, WorldPosition.overworld(8, 8), 64);
        simulation.requestBuildingProjection(ID);
        assertEquals(BuildingProjection.Status.IN_PROGRESS, current(simulation).projection().status(),
                "the request is a standing intent and is accepted immediately");

        // Every pass of construction, and every cycle of projection, in the real order.
        for (int pass = 0; pass < Construction.DEFAULT_REQUIRED_WORK; pass++) {
            assertTrue(simulation.buildingWork(ID, CELLS).isEmpty(),
                    "a projection cycle was given work before the building was finished");
            Buildings.ProjectionStep step = simulation.applyBuildingWork(ID,
                    allCellsHolding(BlockKind.AIR));
            assertTrue(step.blocksToPlace().isEmpty(),
                    "a projection placed " + step.blocksToPlace().size()
                            + " cells before the building was finished");
            assertEquals(0L, current(simulation).projection().claimedMask());

            advanceTicks(simulation, ConstructionSubsystem.INTERVAL_TICKS);
        }

        assertTrue(current(simulation).construction().isComplete());
        assertEquals(CELLS, simulation.buildingWork(ID, CELLS).size(),
                "finishing the construction releases the work the request was waiting for");
    }

    /**
     * The same rule stated as a fact about the record, so it cannot be satisfied by a caller being
     * careful: a complete projection on a building that is still being built is a corrupt document
     * and is refused at construction.
     */
    @Test
    void aCompleteProjectionRequiresAFinishedConstruction() {
        IllegalArgumentException thrown = assertThrows(IllegalArgumentException.class,
                () -> new Building(ID, BuildingType.HALL, SETTLEMENT, WorldPosition.overworld(0, 0), 64,
                        Construction.starting(),
                        new BuildingProjection(BuildingBlueprint.fullMask(BuildingType.HALL),
                                BuildingProjection.Status.COMPLETE, java.util.Optional.empty())));

        assertTrue(thrown.getMessage().contains("complete projection"));
    }

    // ------------------------------------------------------------------------------------------
    // Restart, and a save file from before construction existed
    // ------------------------------------------------------------------------------------------

    /** The headline persistence case: a save taken mid-construction resumes at the same work. */
    @Test
    void progressSurvivesSaveAndReloadMidConstruction() {
        WorldSimulation simulation = world();
        simulation.createBuilding(BuildingType.HALL, SETTLEMENT, WorldPosition.overworld(0, 0), 64);
        advanceTicks(simulation, ConstructionSubsystem.INTERVAL_TICKS);
        assertEquals(1L, current(simulation).construction().work());
        long savedAt = simulation.tickCount();

        WorldSimulation reloaded = reload(simulation);
        assertEquals(1L, current(reloaded).construction().work(), "the exact work is preserved");
        assertEquals(Construction.Status.IN_PROGRESS, current(reloaded).construction().status());
        assertEquals(savedAt, reloaded.tickCount());

        // And it continues from there rather than restarting: the next boundary is the next hour.
        advanceTicks(reloaded, ConstructionSubsystem.INTERVAL_TICKS);
        assertEquals(2L, current(reloaded).construction().work());
    }

    /**
     * The other half: a finished building saved before anything was projected comes back finished,
     * with its projection still unstarted. Completion is logical state, so it survives a restart
     * exactly as a half-built projection does.
     */
    @Test
    void aFinishedBuildingSurvivesSaveAndReloadBeforeAnyProjection() {
        WorldSimulation simulation = world();
        simulation.createBuilding(BuildingType.HALL, SETTLEMENT, WorldPosition.overworld(0, 0), 64);
        advanceToCompletion(simulation);
        simulation.requestBuildingProjection(ID);

        WorldSimulation reloaded = reload(simulation);

        Building building = current(reloaded);
        assertTrue(building.construction().isComplete());
        assertEquals(Construction.Status.COMPLETE, building.construction().status());
        assertEquals(BuildingProjection.Status.IN_PROGRESS, building.projection().status(),
                "the standing request is part of the building, so it survives too");
        assertEquals(CELLS, reloaded.buildingWork(ID, CELLS).size(),
                "a reloaded finished building is ready to project without waiting for another hour");
    }

    /**
     * A schema 9 world migrates to the current schema with its buildings carried across untouched.
     *
     * <p>What a v9 file actually said about a building with no construction fields is the codec's
     * business — it is the layer that can read a field as absent — and the reading it applies is
     * asserted in the codec's own tests. What belongs here is the rule that a migration only stamps
     * a version: whatever the building record says when the step runs must be exactly what it said
     * on disk, including a construction that is not finished.
     */
    @Test
    void aVersionNineWorldMigratesWithItsBuildingsUntouched() {
        Building unbuilt = new Building(ID, BuildingType.HALL, SETTLEMENT, WorldPosition.overworld(100, 200), 70,
                Construction.starting(), BuildingProjection.notStarted());
        SimulationData versionNine = new SimulationData(9, 4800L, SimulationData.DEFAULT_SEED,
                List.of(settlement()), List.of(), List.of(unbuilt), List.of());

        SimulationData migrated = SimulationDataMigrations.migrate(versionNine);

        assertEquals(SimulationData.CURRENT_VERSION, migrated.dataVersion());
        assertEquals(4800L, migrated.tick());
        assertEquals(List.of(unbuilt), migrated.buildings(),
                "a migration stamps the version and carries the payload forward unchanged");
    }

    // ------------------------------------------------------------------------------------------
    // Leaving and returning
    // ------------------------------------------------------------------------------------------

    /**
     * Walking away pauses the physical work and nothing else.
     *
     * <p>A building whose cells are all unobservable makes no progress, confirms nothing and stays
     * exactly as it was — and it stays <i>finished</i>, which is the part that matters. Coming back
     * resumes from the cells already confirmed rather than starting again, so the pause cost
     * nothing and undid nothing.
     */
    @Test
    void leavingPausesTheProjectionWithoutUndoingTheConstruction() {
        WorldSimulation simulation = world();
        simulation.createBuilding(BuildingType.HALL, SETTLEMENT, WorldPosition.overworld(0, 0), 64);
        advanceToCompletion(simulation);
        simulation.requestBuildingProjection(ID);

        // One cell placed, then confirmed: some progress to pause in the middle of.
        assertEquals(1, simulation.applyBuildingWork(ID, List.of(CellObservation.of(0, BlockKind.AIR)))
                .blocksToPlace().size(), "a cycle places only the cells it was allowed to look at");
        Buildings.ProjectionStep confirmed = simulation.applyBuildingWork(ID, holding(1));
        assertEquals(1, confirmed.building().projection().confirmedCount());
        Building beforeLeaving = current(simulation);

        // The player walks away: every cell stops being observable, which is what an unloaded chunk
        // looks like to the glue. The model is told so one cell at a time and must do nothing.
        for (int cycle = 0; cycle < 5; cycle++) {
            assertEquals(CELLS - 1, simulation.buildingWork(ID, CELLS).size(),
                    "an unobservable cell is still handed out; it is the observation that is missing,"
                            + " and the confirmed cell is not");
            Buildings.ProjectionStep step = simulation.applyBuildingWork(ID, unobservable());
            assertTrue(step.blocksToPlace().isEmpty(), "a paused projection must place nothing");
        }

        Building away = current(simulation);
        assertEquals(beforeLeaving.projection(), away.projection(),
                "an unobservable cell is skipped, not claimed and not retracted");
        assertTrue(away.construction().isComplete(), "walking away does not undo a finished building");
        assertEquals(BuildingProjection.Status.IN_PROGRESS, away.projection().status());

        // Coming back: the one confirmed cell is left alone and the rest are picked up again.
        Buildings.ProjectionStep returned = simulation.applyBuildingWork(ID, holding(1));
        assertEquals(CELLS - 1, returned.blocksToPlace().size(),
                "every cell except the confirmed one is written again, and it is the only work done");
        Buildings.ProjectionStep finished = simulation.applyBuildingWork(ID, holding(CELLS));
        assertEquals(CELLS, finished.building().projection().confirmedCount(),
                "resuming continues the same projection instead of starting over");
    }

    // ------------------------------------------------------------------------------------------
    // Determinism, history, and everything else in the world
    // ------------------------------------------------------------------------------------------

    /** Identical worlds, identical ticks, identical buildings. */
    @Test
    void identicalRunsProduceIdenticalConstruction() {
        WorldSimulation first = world();
        WorldSimulation second = world();
        for (WorldSimulation simulation : List.of(first, second)) {
            simulation.createBuilding(BuildingType.HALL, SETTLEMENT, WorldPosition.overworld(0, 0), 64);
            simulation.createBuilding(BuildingType.HALL, SETTLEMENT, WorldPosition.overworld(8, 0), 64);
            simulation.createBuilding(BuildingType.HALL, SETTLEMENT, WorldPosition.overworld(0, 8), 64);
        }

        advanceTicks(first, ConstructionSubsystem.INTERVAL_TICKS * 5L);
        advanceTicks(second, ConstructionSubsystem.INTERVAL_TICKS * 5L);

        assertEquals(first.buildings().all(), second.buildings().all());
        assertEquals(List.of(ID, BuildingId.of(2L), BuildingId.of(3L)), first.buildings().ids(),
                "a construction pass must not reorder the world's buildings");
        for (Building building : first.buildings().all()) {
            assertTrue(building.construction().isComplete());
        }
    }

    /** Construction is state, not history: a city that grows leaves no fact per building. */
    @Test
    void constructionIsNotRecordedAsHistory() {
        WorldSimulation simulation = world();
        int factsBefore = simulation.history().size();
        for (int index = 0; index < 5; index++) {
            simulation.createBuilding(BuildingType.HALL, SETTLEMENT, WorldPosition.overworld(index, 0), 64);
        }

        advanceToCompletion(simulation);

        assertEquals(factsBefore, simulation.history().size(), "only the founding is a fact");
    }

    /**
     * The other systems are untouched: the same settlement object between construction boundaries,
     * the same person, and a population that still moves on its own daily rule rather than on a
     * construction pass.
     */
    @Test
    void constructionLeavesSettlementsAndPeopleAlone() {
        WorldSimulation simulation = world();
        Person person = simulation.createPerson("Lucia", SETTLEMENT);
        Settlement before = simulation.settlements().find(SETTLEMENT).orElseThrow();
        List<Person> peopleBefore = simulation.persons().all();
        simulation.createBuilding(BuildingType.HALL, SETTLEMENT, WorldPosition.overworld(0, 0), 64);

        advanceTicks(simulation, ConstructionSubsystem.INTERVAL_TICKS - 1L);
        assertSame(before, simulation.settlements().find(SETTLEMENT).orElseThrow(),
                "a construction pass must not rewrite a settlement");

        advanceTicks(simulation, SimulationTime.TICKS_PER_DAY * 3L);

        assertSame(peopleBefore, simulation.persons().all());
        assertTrue(simulation.persons().find(person.id()).orElseThrow().alive());
        // The daily population rule ran exactly as it does in a world with no buildings at all: the
        // settlement counts the one identity that was created in it, and then the three days it has
        // been running since.
        assertEquals(1L + 3L, simulation.settlements().find(SETTLEMENT).orElseThrow().population());
        assertEquals(Settlement.INITIAL_CAPACITY,
                simulation.settlements().find(SETTLEMENT).orElseThrow().subsistenceCapacity());
        assertTrue(current(simulation).construction().isComplete());
    }

    // ------------------------------------------------------------------------------------------
    // Harness
    // ------------------------------------------------------------------------------------------

    /** A world with one settlement, no people, and both coarse-cadence systems registered. */
    private static WorldSimulation world() {
        WorldSimulation simulation = new WorldSimulation(
                new SimulationContext(SimulationTime.ZERO, UNASKABLE_WORLD, Settlements.empty(),
                        WorldHistory.empty(), new SimulationRandom(SimulationData.DEFAULT_SEED),
                        Persons.empty(), Buildings.empty()),
                List.of(new PopulationSubsystem(), new ConstructionSubsystem()));
        simulation.foundSettlement("Aquileia", WorldPosition.overworld(0, 0));
        return simulation;
    }

    private static void advanceTicks(WorldSimulation simulation, long ticks) {
        for (long tick = 0; tick < ticks; tick++) {
            simulation.tick();
        }
    }

    /** Ticks until the single building is finished, bounded so a broken rule fails the test. */
    private static void advanceToCompletion(WorldSimulation simulation) {
        long limit = ConstructionSubsystem.INTERVAL_TICKS
                * (Construction.DEFAULT_REQUIRED_WORK + 1L);
        long guard = 0L;
        while (!current(simulation).construction().isComplete() && guard <= limit) {
            simulation.tick();
            guard++;
        }
        assertTrue(current(simulation).construction().isComplete(),
                "the building did not finish within " + limit + " ticks");
    }

    /** Observations of the whole blueprint holding one kind, as a loaded chunk would report. */
    private static List<CellObservation> allCellsHolding(BlockKind kind) {
        List<CellObservation> observations = new ArrayList<>(CELLS);
        for (int index = 0; index < CELLS; index++) {
            observations.add(CellObservation.of(index, kind));
        }
        return observations;
    }

    /**
     * Observations of a loaded chunk holding the first {@code placed} blueprint cells and air
     * everywhere else — the state a projection leaves the world in after one cycle.
     */
    private static List<CellObservation> holding(int placed) {
        List<BlueprintCell> cells = BuildingBlueprint.cells(BuildingType.HALL);
        List<CellObservation> observations = new ArrayList<>(cells.size());
        for (int index = 0; index < cells.size(); index++) {
            observations.add(CellObservation.of(index,
                    index < placed ? cells.get(index).kind() : BlockKind.AIR));
        }
        return observations;
    }

    /** Observations of a chunk that is not loaded: every cell unobservable, nothing claimed. */
    private static List<CellObservation> unobservable() {
        List<CellObservation> observations = new ArrayList<>(CELLS);
        for (int index = 0; index < CELLS; index++) {
            observations.add(CellObservation.unavailable(index));
        }
        return observations;
    }

    private static Building current(WorldSimulation simulation) {
        return simulation.buildings().find(ID).orElseThrow();
    }

    private static Settlement settlement() {
        return new Settlement(SETTLEMENT, "Aquileia", SimulationTime.of(1200L),
                WorldPosition.overworld(0, 0));
    }

    /** Save, migrate and restore — the whole persistence path, with no game attached. */
    private static WorldSimulation reload(WorldSimulation simulation) {
        SimulationData saved = new SimulationData(SimulationData.CURRENT_VERSION, simulation.tickCount(),
                simulation.randomSeed(), simulation.settlements().all(), simulation.persons().all(),
                simulation.buildings().all(), simulation.history().all());
        SimulationData migrated = SimulationDataMigrations.migrate(saved);
        return new WorldSimulation(
                new SimulationContext(SimulationTime.of(migrated.tick()), UNASKABLE_WORLD,
                        Settlements.restore(migrated.settlements()),
                        WorldHistory.restore(migrated.history()),
                        new SimulationRandom(migrated.seed()),
                        Persons.restore(migrated.people()),
                        Buildings.restore(migrated.buildings())),
                List.of(new PopulationSubsystem(), new ConstructionSubsystem()));
    }
}
