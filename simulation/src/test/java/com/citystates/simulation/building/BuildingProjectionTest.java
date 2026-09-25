package com.citystates.simulation.building;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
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
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.Test;

/**
 * The invariants of one building's physical projection, with no game involved.
 *
 * <p>A {@link FakeWorld} stands in for the loaded chunk, and {@link Driver} performs the cycles in
 * exactly the order the glue does: ask for a bounded batch, observe those cells, hand the
 * observations to the model, then place whatever the model asked for. Everything defended here is a
 * property of the model, so it is testable here; a real world is only needed to confirm that the
 * glue really does observe and place in this order.
 */
class BuildingProjectionTest {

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

    private static final int CELLS = BuildingBlueprint.cellCount(BuildingType.HALL);
    private static final BuildingId ID = BuildingId.of(1L);

    /** A building exists before any block does, and declaring it is a complete fact on its own. */
    @Test
    void aLogicalBuildingExistsWithNoBlocksAtAll() {
        WorldSimulation simulation = worldWithSettlement();
        FakeWorld blocks = new FakeWorld();

        Building building = simulation.createBuilding(BuildingType.HALL, SettlementId.of(1L),
                WorldPosition.overworld(100, 200), 64);

        assertEquals(ID, building.id());
        assertEquals(BuildingType.HALL, building.type());
        assertEquals(SettlementId.of(1L), building.settlementId());
        assertEquals(WorldPosition.overworld(100, 200), building.anchor());
        assertEquals(64, building.baseY());
        assertEquals(BuildingProjection.Status.NOT_STARTED, building.projection().status());
        assertEquals(0, building.projection().confirmedCount());
        assertEquals(CELLS, building.cellCount());
        assertTrue(blocks.isEmpty(), "declaring a building must not touch the world");
        assertEquals(0L, building.projection().claimedMask(),
                "a building that has never projected claims nothing");
        assertEquals(0L, building.construction().work(),
                "declaring a building starts it constructing, and nothing more");
    }

    /** A building may not be owned by a settlement that does not exist. */
    @Test
    void aBuildingRequiresAnExistingSettlement() {
        WorldSimulation simulation = worldWithSettlement();

        IllegalArgumentException thrown = assertThrows(IllegalArgumentException.class,
                () -> simulation.createBuilding(BuildingType.HALL, SettlementId.of(99L),
                        WorldPosition.overworld(0, 0), 64));

        assertTrue(thrown.getMessage().contains("no settlement with id 99"));
    }

    /** One cycle examines at most the budget it is given. */
    @Test
    void workIsBoundedByTheRequestedBudget() {
        WorldSimulation simulation = projectingBuilding();
        Driver driver = new Driver(simulation);

        for (int budget = 1; budget <= 5; budget++) {
            assertTrue(simulation.buildingWork(ID, budget).size() <= budget,
                    "a cycle must never hand back more than its budget");
        }
        assertEquals(1, simulation.buildingWork(ID, 1).size());

        Buildings.ProjectionStep step = driver.cycle(1);
        assertEquals(1, step.blocksToPlace().size(), "one cell placed per cycle at a budget of one");
        assertEquals(0, step.building().projection().confirmedCount(),
                "a requested write confirms nothing on its own");

        step = driver.cycle(1);
        assertEquals(0, step.blocksToPlace().size());
        assertEquals(1, step.building().projection().confirmedCount(),
                "the placed cell is confirmed when it is next seen holding what was wanted");

        assertThrows(IllegalArgumentException.class, () -> simulation.buildingWork(ID, 0));
    }

    /**
     * Total work is bounded by the blueprint, not by the number of cycles.
     *
     * <p>Each cell is observed at most twice — once to be placed, once to be confirmed — and never
     * again. This is the property that stops a projection from regenerating or rescanning the whole
     * structure every poll, and it is why a finished building costs nothing.
     */
    @Test
    void totalWorkIsProportionalToTheBlueprintAndNotToTheNumberOfCycles() {
        WorldSimulation simulation = projectingBuilding();
        Driver driver = new Driver(simulation);

        // Seventeen cells at a budget of one needs thirty-four cycles, not seventeen.
        for (int cycle = 0; cycle < CELLS * 2; cycle++) {
            driver.cycle(1);
        }

        assertEquals(BuildingProjection.Status.COMPLETE, current(simulation).projection().status());
        assertEquals(CELLS * 2, driver.observations(),
                "each cell is observed exactly twice: placed, then confirmed");
        for (int cycle = 0; cycle < 5; cycle++) {
            driver.cycle(CELLS);
        }
        assertEquals(CELLS * 2, driver.observations(), "a finished projection is never observed again");
    }

    /** A cell that already holds what the blueprint wants is confirmed and never rewritten. */
    @Test
    void aCellAlreadyHoldingItsDesiredKindIsConfirmedWithoutBeingRewritten() {
        WorldSimulation simulation = projectingBuilding();
        Driver driver = new Driver(simulation);
        BlueprintCell first = BuildingBlueprint.cells(BuildingType.HALL).get(0);
        driver.blocks().put(first, first.kind());

        Buildings.ProjectionStep step = driver.cycle(4);

        assertFalse(step.blocksToPlace().contains(first), "an already-correct cell must not be rewritten");
        assertTrue(step.building().projection().isClaimed(0));
        assertEquals(1, step.building().projection().confirmedCount());
        assertEquals(3, step.blocksToPlace().size(), "the other three cells in the batch are still empty");
    }

    /**
     * A placement is confirmed only once a later cycle sees the block there.
     *
     * <p>Confirmation is a fact about the world, not a promise about a write, so an interruption
     * between placing and confirming resumes instead of leaving a building that claims a block it
     * never put down.
     */
    @Test
    void emptySpaceIsPlacedFirstAndConfirmedOnlyOnceObserved() {
        WorldSimulation simulation = projectingBuilding();
        Driver driver = new Driver(simulation);

        Buildings.ProjectionStep step = driver.cycle(CELLS);
        assertEquals(CELLS, step.blocksToPlace().size());
        assertEquals(0, step.building().projection().confirmedCount(),
                "a requested write must not confirm anything by itself");

        Buildings.ProjectionStep second = driver.cycle(CELLS);
        assertTrue(second.blocksToPlace().isEmpty(), "nothing may be placed twice");
        assertEquals(CELLS, second.building().projection().confirmedCount());
        assertEquals(BuildingProjection.Status.COMPLETE, second.building().projection().status());
    }

    /**
     * Something the projection did not put there is preserved, recorded, and pauses the building.
     *
     * <p>The batch is deliberately larger than the point of failure, so this also pins that a
     * conflict stops the cells after it in the same cycle rather than building around the block.
     */
    @Test
    void anUnexpectedBlockIsPreservedRecordedAndPausesTheBuilding() {
        WorldSimulation simulation = projectingBuilding();
        Driver driver = new Driver(simulation);
        List<BlueprintCell> cells = BuildingBlueprint.cells(BuildingType.HALL);
        BlueprintCell blocked = cells.get(4);

        // Confirm cells 0..3, one at a time, so progress exists before the failure.
        while (current(simulation).projection().confirmedCount() < 4) {
            driver.cycle(1);
        }
        driver.blocks().put(blocked, BlockKind.UNMANAGED);

        Buildings.ProjectionStep step = driver.cycle(CELLS);

        BuildingProjection.Conflict conflict = step.building().projection().conflict().orElseThrow();
        assertEquals(BuildingProjection.Status.CONFLICTED, step.building().projection().status());
        assertEquals(blocked.x(), conflict.x());
        assertEquals(blocked.y(), conflict.y());
        assertEquals(blocked.z(), conflict.z());
        assertEquals(BlockKind.UNMANAGED, conflict.observed());
        assertEquals(4, step.building().projection().confirmedCount(),
                "cells confirmed before the conflict are kept");
        assertTrue(step.blocksToPlace().isEmpty(),
                "the cells after the conflict wait instead of being built around it");
        assertEquals(Optional.of(BlockKind.UNMANAGED), driver.blocks().at(blocked),
                "the block that was there is still there");
        assertTrue(simulation.buildingWork(ID, CELLS).isEmpty(),
                "a conflicted building must cost nothing per cycle until it is resumed");
    }

    /** A known block in the wrong cell is a conflict too: the rule is about ownership, not novelty. */
    @Test
    void aManagedBlockInTheWrongCellIsAlsoAConflict() {
        WorldSimulation simulation = projectingBuilding();
        Driver driver = new Driver(simulation);
        BlueprintCell post = BuildingBlueprint.cells(BuildingType.HALL).get(9);
        assertEquals(BlockKind.BRICKS, post.kind(), "cell 9 is a brick post");
        driver.blocks().put(post, BlockKind.STONE);

        Buildings.ProjectionStep step = driver.cycle(CELLS);

        assertEquals(BuildingProjection.Status.CONFLICTED, step.building().projection().status());
        assertEquals(BlockKind.STONE, step.building().projection().conflict().orElseThrow().observed());
        assertEquals(0, step.building().projection().confirmedCount());
    }

    /** Resuming clears the conflict and carries on from the cells already confirmed. */
    @Test
    void resumingContinuesFromConfirmedCellsWithoutRebuilding() {
        WorldSimulation simulation = projectingBuilding();
        Driver driver = new Driver(simulation);
        BlueprintCell blocked = BuildingBlueprint.cells(BuildingType.HALL).get(4);
        while (current(simulation).projection().confirmedCount() < 4) {
            driver.cycle(1);
        }
        driver.blocks().put(blocked, BlockKind.UNMANAGED);
        driver.cycle(CELLS);
        assertEquals(BuildingProjection.Status.CONFLICTED, current(simulation).projection().status());

        // The operator clears the offending block and asks again.
        driver.blocks().put(blocked, BlockKind.AIR);
        Building resumed = simulation.requestBuildingProjection(ID);

        assertEquals(BuildingProjection.Status.IN_PROGRESS, resumed.projection().status());
        assertTrue(resumed.projection().conflict().isEmpty());
        assertEquals(4, resumed.projection().confirmedCount(), "resume keeps the confirmed cells");
        assertFalse(resumed.projection().isClaimed(4), "the unconfirmed cell is still unconfirmed");
        for (int index = 0; index < 4; index++) {
            assertTrue(resumed.projection().isClaimed(index), "a confirmed cell is never revisited");
        }

        driver.runToCompletion(CELLS);
        Building finished = current(simulation);
        assertEquals(BuildingProjection.Status.COMPLETE, finished.projection().status());
        assertEquals(CELLS, finished.projection().confirmedCount());
    }

    /** An unloaded chunk is skipped: nothing is claimed, nothing is placed, nothing is asked for. */
    @Test
    void unavailableCellsAreSkippedWithoutBeingClaimed() {
        WorldSimulation simulation = projectingBuilding();
        Driver driver = new Driver(simulation);
        driver.blocks().unloadEverything();

        Buildings.ProjectionStep step = driver.cycle(CELLS);

        assertTrue(step.blocksToPlace().isEmpty());
        assertEquals(0, step.building().projection().confirmedCount());
        assertEquals(BuildingProjection.Status.IN_PROGRESS, step.building().projection().status());
        assertTrue(step.building().projection().conflict().isEmpty(),
                "an unobservable cell is not a conflict, it is just later work");
    }

    /** Repeating a cycle changes nothing and asks for nothing twice. */
    @Test
    void repeatingTheSameCycleHasNoDuplicateEffect() {
        WorldSimulation simulation = projectingBuilding();
        Driver driver = new Driver(simulation);
        driver.cycle(CELLS);
        Buildings.ProjectionStep confirmed = driver.cycle(CELLS);

        Buildings.ProjectionStep again = driver.cycle(CELLS);
        assertEquals(confirmed.building(), again.building());
        assertTrue(again.blocksToPlace().isEmpty());
        assertEquals(CELLS, again.building().projection().confirmedCount());
    }

    /** Completion is terminal: a finished building is not examined or rebuilt again. */
    @Test
    void aCompletedProjectionIsTerminal() {
        WorldSimulation simulation = projectingBuilding();
        Driver driver = new Driver(simulation);
        Buildings.ProjectionStep complete = driver.cycle(CELLS);
        driver.cycle(CELLS);
        assertTrue(complete.building().isComplete() || current(simulation).isComplete());

        // A player knocks a corner out of a finished building: it is left alone.
        BuildingProjection before = current(simulation).projection();
        BlueprintCell post = BuildingBlueprint.cells(BuildingType.HALL).get(9);
        driver.blocks().put(post, BlockKind.AIR);

        assertTrue(simulation.buildingWork(ID, CELLS).isEmpty());
        Buildings.ProjectionStep afterEdit = driver.cycle(CELLS);
        assertEquals(before, afterEdit.building().projection());
        assertTrue(afterEdit.blocksToPlace().isEmpty(), "a finished projection never rebuilds itself");
        assertEquals(Optional.of(BlockKind.AIR), driver.blocks().at(post));
    }

    /** Progress, status and a recorded conflict all survive save and reload. */
    @Test
    void projectionProgressSurvivesSaveAndReload() {
        WorldSimulation simulation = projectingBuilding();
        Driver driver = new Driver(simulation);
        while (current(simulation).projection().confirmedCount() < 4) {
            driver.cycle(1);
        }
        driver.blocks().put(BuildingBlueprint.cells(BuildingType.HALL).get(4), BlockKind.UNMANAGED);
        driver.cycle(CELLS);
        Building conflicted = current(simulation);

        WorldSimulation restarted = reload(simulation);

        Building restored = restarted.buildings().find(ID).orElseThrow();
        assertEquals(conflicted, restored, "a reload must preserve the building exactly");
        assertEquals(BuildingProjection.Status.CONFLICTED, restored.projection().status());
        assertEquals(BlockKind.UNMANAGED, restored.projection().conflict().orElseThrow().observed());
        assertEquals(ID, restored.id(), "identity does not depend on blocks or on the restart");
        assertTrue(restarted.buildingWork(ID, CELLS).isEmpty(), "a conflicted projection stays paused");
    }

    /** A half-finished projection resumes from its saved cells after a restart. */
    @Test
    void aHalfFinishedProjectionResumesFromWhereItStopped() {
        WorldSimulation simulation = projectingBuilding();
        Driver driver = new Driver(simulation);
        while (current(simulation).projection().confirmedCount() < 4) {
            driver.cycle(1);
        }
        int beforeRestart = current(simulation).projection().confirmedCount();

        WorldSimulation restarted = reload(simulation);

        assertEquals(beforeRestart, restarted.buildings().find(ID).orElseThrow().projection().confirmedCount(),
                "a restart must not restart the projection");
        Driver resumed = new Driver(restarted);
        resumed.adopt(driver.blocks());
        resumed.runToCompletion(CELLS);
        assertEquals(CELLS, current(restarted).projection().confirmedCount());
    }

    /** Projecting blocks is not simulation progress: no facts, no demographic movement. */
    @Test
    void projectionWorkLeavesSettlementsPeopleAndHistoryAlone() {
        WorldSimulation simulation = worldWithSettlement();
        Person person = simulation.createPerson("Lucia", SettlementId.of(1L));
        Settlement before = simulation.settlements().find(SettlementId.of(1L)).orElseThrow();
        int factsBefore = simulation.history().size();
        simulation.createBuilding(BuildingType.HALL, SettlementId.of(1L), WorldPosition.overworld(0, 0), 64);
        construct(simulation);
        simulation.requestBuildingProjection(ID);

        Driver driver = new Driver(simulation);
        driver.runToCompletion(CELLS);

        assertSame(before, simulation.settlements().find(SettlementId.of(1L)).orElseThrow());
        assertEquals(factsBefore, simulation.history().size(), "building a structure is not history");
        assertEquals(before.population(), simulation.settlements().find(SettlementId.of(1L))
                .orElseThrow().population());
        assertEquals(before.subsistenceCapacity(), simulation.settlements().find(SettlementId.of(1L))
                .orElseThrow().subsistenceCapacity());
        Person untouched = simulation.persons().find(person.id()).orElseThrow();
        assertTrue(untouched.alive());
        assertFalse(untouched.projectionActive());
    }

    // ------------------------------------------------------------------------------------------
    // Harness
    // ------------------------------------------------------------------------------------------

    /**
     * The stand-in for a loaded chunk and for the glue's observe-then-place order.
     *
     * <p>It counts observations, because "the projection does not rescan what it has finished" is an
     * assertion about how much work was done, not about a final state.
     */
    private static final class FakeWorld {

        private final Map<BlueprintCell, BlockKind> blocks = new HashMap<>();
        private final Set<BlueprintCell> unloaded = new HashSet<>();

        void put(BlueprintCell cell, BlockKind kind) {
            blocks.put(cell, kind);
        }

        void unloadEverything() {
            unloaded.addAll(BuildingBlueprint.cells(BuildingType.HALL));
        }

        void adopt(FakeWorld other) {
            blocks.putAll(other.blocks);
            unloaded.addAll(other.unloaded);
        }

        /** What an observer sees: air where nothing was placed, and nothing where it cannot look. */
        Optional<BlockKind> observe(BlueprintCell cell) {
            if (unloaded.contains(cell)) {
                return Optional.empty();
            }
            return Optional.of(blocks.getOrDefault(cell, BlockKind.AIR));
        }

        Optional<BlockKind> at(BlueprintCell cell) {
            return Optional.of(blocks.getOrDefault(cell, BlockKind.AIR));
        }

        boolean isEmpty() {
            return blocks.isEmpty();
        }
    }

    /** Performs projection cycles exactly as the glue does, at a chosen budget. */
    private static final class Driver {

        private final WorldSimulation simulation;
        private final FakeWorld blocks = new FakeWorld();
        private int observations;

        Driver(WorldSimulation simulation) {
            this.simulation = simulation;
        }

        FakeWorld blocks() {
            return blocks;
        }

        void adopt(FakeWorld other) {
            blocks.adopt(other);
        }

        int observations() {
            return observations;
        }

        Buildings.ProjectionStep cycle(int budget) {
            List<CellObservation> seen = new ArrayList<>();
            for (Buildings.PendingCell pending : simulation.buildingWork(ID, budget)) {
                observations++;
                seen.add(blocks.observe(pending.cell())
                        .map(kind -> CellObservation.of(pending.index(), kind))
                        .orElseGet(() -> CellObservation.unavailable(pending.index())));
            }
            Buildings.ProjectionStep step = simulation.applyBuildingWork(ID, seen);
            for (BlueprintCell cell : step.blocksToPlace()) {
                blocks.put(cell, cell.kind());
            }
            return step;
        }

        void runToCompletion(int budget) {
            int guard = 0;
            while (current(simulation).projection().status() != BuildingProjection.Status.COMPLETE) {
                cycle(budget);
                if (++guard > CELLS * 4) {
                    throw new AssertionError("the projection did not complete");
                }
            }
        }
    }

    private static WorldSimulation worldWithSettlement() {
        WorldSimulation simulation = simulation(Buildings.empty(), Persons.empty());
        simulation.foundSettlement("Aquileia", WorldPosition.overworld(0, 0));
        return simulation;
    }

    /**
     * A world with one building whose construction is already finished, because a projection may
     * not run before that. Construction is driven through the real subsystem on the real cadence
     * rather than by poking the counters, so the projection tests also prove the two halves fit
     * together in the order a real world runs them.
     */
    private static WorldSimulation projectingBuilding() {
        WorldSimulation simulation = worldWithSettlement();
        simulation.createBuilding(BuildingType.HALL, SettlementId.of(1L), WorldPosition.overworld(8, 8), 70);
        construct(simulation);
        simulation.requestBuildingProjection(ID);
        return simulation;
    }

    /**
     * Runs the single building's construction to completion on the real hourly cadence, because a
     * projection is not allowed to do anything until it has.
     */
    private static void construct(WorldSimulation simulation) {
        long guard = 0L;
        long limit = ConstructionSubsystem.INTERVAL_TICKS * (Construction.DEFAULT_REQUIRED_WORK + 1L);
        while (!current(simulation).construction().isComplete() && guard <= limit) {
            simulation.tick();
            guard++;
        }
        assertTrue(current(simulation).construction().isComplete(),
                "the building's construction did not finish within " + limit + " ticks");
    }

    private static Building current(WorldSimulation simulation) {
        return simulation.buildings().find(ID).orElseThrow();
    }

    private static WorldSimulation simulation(Buildings buildings, Persons people) {
        return new WorldSimulation(
                new SimulationContext(
                        SimulationTime.ZERO, NO_WORLD, Settlements.empty(), WorldHistory.empty(),
                        new SimulationRandom(SimulationData.DEFAULT_SEED), people, buildings),
                List.of(new PopulationSubsystem(), new ConstructionSubsystem()));
    }

    /** The save/load round trip, through the persisted shape and the real migration chain. */
    private static WorldSimulation reload(WorldSimulation simulation) {
        SimulationData saved = new SimulationData(
                SimulationData.CURRENT_VERSION, simulation.tickCount(), simulation.randomSeed(),
                simulation.settlements().all(), simulation.persons().all(), simulation.buildings().all(),
                simulation.history().all());
        SimulationData migrated = SimulationDataMigrations.migrate(saved);
        return new WorldSimulation(
                new SimulationContext(
                        SimulationTime.of(migrated.tick()), NO_WORLD,
                        Settlements.restore(migrated.settlements()),
                        WorldHistory.restore(migrated.history()),
                        new SimulationRandom(migrated.seed()),
                        Persons.restore(migrated.people()),
                        Buildings.restore(migrated.buildings())),
                List.of(new PopulationSubsystem(), new ConstructionSubsystem()));
    }
}
