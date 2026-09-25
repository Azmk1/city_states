package com.citystates.neoforge;

import static org.junit.jupiter.api.Assertions.assertEquals;

import com.citystates.simulation.SimulationContext;
import com.citystates.simulation.SimulationTime;
import com.citystates.simulation.WorldPosition;
import com.citystates.simulation.WorldSimulation;
import com.citystates.simulation.WorldView;
import com.citystates.simulation.building.BlockKind;
import com.citystates.simulation.building.Building;
import com.citystates.simulation.building.BuildingBlueprint;
import com.citystates.simulation.building.BuildingType;
import com.citystates.simulation.building.CellObservation;
import com.citystates.simulation.building.Construction;
import com.citystates.simulation.building.ConstructionSubsystem;
import com.citystates.simulation.history.WorldHistory;
import com.citystates.simulation.settlement.Settlements;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * The two sentences that say how a world's buildings stand: how much is built, and how much of it
 * has reached the world.
 *
 * <p>The property worth pinning down is not the wording but the arithmetic: whatever the phrase
 * says, the counts it reports have to add up to the number of buildings. A summary that quietly
 * omitted a status would make a world with a paused projection look as healthy as a finished one,
 * which is the exact failure this line exists to prevent. The two phrases are separate for the same
 * reason — a building can be finished being built and untouched in the world at the same time, and
 * that is the normal state of a city nobody is near.
 */
class BuildingSummaryTest {

    /** A world that knows nothing about any block, which none of these assertions involve. */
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
    void reportsNothingForAWorldWithNoBuildings() {
        assertEquals("none", BuildingSummary.projections(emptyWorld().buildings().all()));
        assertEquals("none", BuildingSummary.constructions(emptyWorld().buildings().all()));
    }

    @Test
    void reportsOnlyTheStatusesThatOccurInTheCoreDeclarationOrder() {
        WorldSimulation simulation = emptyWorld();
        var settlement = simulation.foundSettlement("Quintus", WorldPosition.overworld(0, 0));

        // The conflicted building is declared first, so the phrase cannot be the declaration order.
        Building blocked = simulation.createBuilding(BuildingType.HALL, settlement.id(),
                WorldPosition.overworld(0, 0), 64);
        constructFully(simulation, blocked);
        simulation.requestBuildingProjection(blocked.id());
        simulation.applyBuildingWork(blocked.id(), List.of(CellObservation.of(0, BlockKind.UNMANAGED)));

        Building first = simulation.createBuilding(BuildingType.HALL, settlement.id(),
                WorldPosition.overworld(8, 0), 64);
        Building second = simulation.createBuilding(BuildingType.HALL, settlement.id(),
                WorldPosition.overworld(16, 0), 64);
        constructFully(simulation, first);
        constructFully(simulation, second);
        simulation.requestBuildingProjection(first.id());
        simulation.requestBuildingProjection(second.id());

        assertEquals("2 in_progress, 1 conflicted",
                BuildingSummary.projections(simulation.buildings().all()));
        assertEquals(3, simulation.buildings().size(), "the counts must cover every building");
    }

    /**
     * The construction phrase, on the two states that matter: a world where nothing has been
     * started, and one where everything is finished.
     */
    @Test
    void constructionIsReportedSeparatelyFromProjection() {
        WorldSimulation simulation = emptyWorld();
        var settlement = simulation.foundSettlement("Quintus", WorldPosition.overworld(0, 0));
        Building first = simulation.createBuilding(BuildingType.HALL, settlement.id(),
                WorldPosition.overworld(0, 0), 64);

        assertEquals("1 not started", BuildingSummary.constructions(simulation.buildings().all()));
        constructFully(simulation, first);
        assertEquals("1 complete", BuildingSummary.constructions(simulation.buildings().all()));

        // A building declared after the first is finished is halfway through nothing at all, which
        // is what makes the two phrases worth reporting separately.
        Building second = simulation.createBuilding(BuildingType.HALL, settlement.id(),
                WorldPosition.overworld(8, 0), 64);
        for (long tick = 0L; tick < ConstructionSubsystem.INTERVAL_TICKS; tick++) {
            simulation.tick();
        }
        assertEquals("1 in progress, 1 complete",
                BuildingSummary.constructions(simulation.buildings().all()),
                "statuses are listed in the core's declaration order, not in the order they happen");

        constructFully(simulation, second);
        assertEquals("2 complete", BuildingSummary.constructions(simulation.buildings().all()));
        assertEquals("2 not_started", BuildingSummary.projections(simulation.buildings().all()),
                "a finished building whose projection was never asked for is still unprojected");
    }

    @Test
    void saysNothingIsUnclaimedOnceEveryBuildingHasBeenAskedFor() {
        WorldSimulation simulation = emptyWorld();
        var settlement = simulation.foundSettlement("Quintus", WorldPosition.overworld(0, 0));
        for (int index = 0; index < 5; index++) {
            Building building = simulation.createBuilding(BuildingType.HALL, settlement.id(),
                    WorldPosition.overworld(index * 8, 0), 64);
            constructFully(simulation, building);
            simulation.requestBuildingProjection(building.id());
        }

        assertEquals("5 in_progress", BuildingSummary.projections(simulation.buildings().all()));
    }

    @Test
    void aProjectionThatFinishesIsReportedAsComplete() {
        WorldSimulation simulation = emptyWorld();
        var settlement = simulation.foundSettlement("Quintus", WorldPosition.overworld(0, 0));
        Building building = simulation.createBuilding(BuildingType.HALL, settlement.id(),
                WorldPosition.overworld(0, 0), 64);
        constructFully(simulation, building);
        simulation.requestBuildingProjection(building.id());

        // One cell at a time, written and then observed, exactly as the projection has to.
        for (int index = 0; index < building.cellCount(); index++) {
            simulation.applyBuildingWork(building.id(),
                    List.of(CellObservation.unavailable(index)));
            simulation.applyBuildingWork(building.id(), List.of(CellObservation.of(index,
                    BuildingBlueprint.cells(building.type()).get(index).kind())));
        }

        assertEquals("1 complete", BuildingSummary.projections(simulation.buildings().all()));
    }

    /** A world with no people, no history and only the construction pass registered. */
    private static WorldSimulation emptyWorld() {
        return new WorldSimulation(
                new SimulationContext(SimulationTime.ZERO, NO_WORLD, Settlements.empty(),
                        WorldHistory.empty()),
                List.of(new ConstructionSubsystem()));
    }

    /** Runs the real hourly cadence until the given building is finished. */
    private static void constructFully(WorldSimulation simulation, Building building) {
        long limit = ConstructionSubsystem.INTERVAL_TICKS * (Construction.DEFAULT_REQUIRED_WORK + 1L);
        long guard = 0L;
        while (!simulation.buildings().find(building.id()).orElseThrow().construction().isComplete()
                && guard <= limit) {
            simulation.tick();
            guard++;
        }
    }
}
