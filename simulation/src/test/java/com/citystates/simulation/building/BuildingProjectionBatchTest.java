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
import com.citystates.simulation.person.Persons;
import com.citystates.simulation.settlement.PopulationSubsystem;
import com.citystates.simulation.settlement.SettlementId;
import com.citystates.simulation.settlement.Settlements;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.Test;

/**
 * The invariants of applying a whole cycle's observations at once.
 *
 * <p>{@link Buildings#applyWorkBatch} exists for one reason — the collection is rebuilt once per
 * cycle instead of once per building — and the whole risk of an optimisation like that is that it
 * quietly decides something different. So these tests do not check that the batch is pleasant: they
 * check that it is <i>the same</i>, by running a world through the batch and through the
 * building-by-building path and comparing the two, rather than by asserting a property of the batch
 * alone.
 *
 * <p>The other half of the risk is order. A batch's outcome must not depend on the order its
 * requests arrive in, because a caller gathers observations by scanning, mapping or filtering, and
 * the world has to be the same world afterwards whichever of those it was. That is asserted here by
 * running the same cycle forwards and backwards and comparing the resulting worlds.
 */
class BuildingProjectionBatchTest {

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

    private static final int BUDGET = BuildingProjection.MAX_CELLS_PER_CYCLE;
    private static final int CELLS = BuildingBlueprint.cellCount(BuildingType.HALL);

    // ------------------------------------------------------------------------------------------
    // A batch is the same decision as one call per building
    // ------------------------------------------------------------------------------------------

    /**
     * The same world, run by the batch and run a building at a time, ends up identical.
     *
     * <p>This is the acceptance test for the whole change: it drives a real world to a finished
     * projection both ways and compares the buildings, the confirmed cells, the conflicts and the
     * blocks that ended up placed. Anything the batch decided differently would show up here.
     */
    @Test
    void aWholeCityProjectsTheSameWayBatchedAsBuildingByBuilding() {
        WorldSimulation batched = threeBuildingWorld();
        WorldSimulation singly = threeBuildingWorld();
        BatchDriver one = new BatchDriver(batched);
        BatchDriver other = new BatchDriver(singly);

        for (int cycle = 0; cycle < CELLS; cycle++) {
            one.cycle(BUDGET);
            other.cycleBuildingByBuilding(BUDGET);
        }

        assertTrue(one.observations() == other.observations(),
                "a batch must read exactly the same cells as the same cycle done a building at a"
                        + " time: " + one.observations() + " against " + other.observations());
        assertEquals(singly.buildings().all(), batched.buildings().all(),
                "the two paths must leave exactly the same buildings");
        assertTrue(one.sameBlocksAs(other), "the two paths must leave exactly the same blocks");
        for (Building building : batched.buildings().all()) {
            assertTrue(building.isComplete(),
                    "building " + building.id().value() + " did not finish projecting");
        }
    }

    /** One building is the degenerate batch, and must behave exactly as a single call. */
    @Test
    void aBatchOfOneBuildingIsExactlyASingleApply() {
        WorldSimulation batched = threeBuildingWorld();
        WorldSimulation singly = threeBuildingWorld();
        Buildings.ProjectionRequest request = new BatchDriver(batched).gather(BUDGET).get(0);
        Buildings.ProjectionRequest same = new BatchDriver(singly).gather(BUDGET).get(0);

        Buildings.ProjectionStep alone = singly.applyBuildingWork(same.id(), same.observations());
        Buildings.ProjectionStep inBatch =
                batched.applyBuildingWorkBatch(List.of(request)).get(0);

        assertEquals(alone.building(), inBatch.building());
        assertEquals(alone.blocksToPlace(), inBatch.blocksToPlace());
    }

    // ------------------------------------------------------------------------------------------
    // Order
    // ------------------------------------------------------------------------------------------

    /**
     * The same cycle, its requests reversed, leaves the same world.
     *
     * <p>Steps come back in request order, which is the caller's business; the world's buildings do
     * not, which is the model's. A caller that gathers by scanning a map or a set therefore cannot
     * change the outcome, and a save written after either order is the same save.
     */
    @Test
    void theOutcomeDoesNotDependOnTheOrderOfTheRequests() {
        WorldSimulation forwards = threeBuildingWorld();
        WorldSimulation backwards = threeBuildingWorld();
        BatchDriver one = new BatchDriver(forwards);
        BatchDriver other = new BatchDriver(backwards);

        List<Buildings.ProjectionRequest> requests = one.gather(BUDGET);
        List<Buildings.ProjectionRequest> reversed = new ArrayList<>(requests);
        Collections.reverse(reversed);

        one.apply(requests);
        other.apply(reversed);

        assertEquals(forwards.buildings().all(), backwards.buildings().all(),
                "the same observations in a different order must leave the same buildings");
        assertTrue(one.sameBlocksAs(other), "the same observations must leave the same blocks");
    }

    /** Steps are reported in the order they were asked for, which is how a caller matches them up. */
    @Test
    void stepsComeBackInRequestOrderAndTheWorldStaysInCreationOrder() {
        WorldSimulation simulation = threeBuildingWorld();
        BatchDriver driver = new BatchDriver(simulation);
        List<Buildings.ProjectionRequest> requests = driver.gather(BUDGET);
        List<Buildings.ProjectionRequest> reversed = new ArrayList<>(requests);
        Collections.reverse(reversed);

        List<Buildings.ProjectionStep> steps = simulation.applyBuildingWorkBatch(reversed);

        assertEquals(reversed.size(), steps.size());
        for (int index = 0; index < steps.size(); index++) {
            assertEquals(reversed.get(index).id(), steps.get(index).building().id(),
                    "step " + index + " should describe the building that was asked for at " + index);
        }
        List<BuildingId> creationOrder = new ArrayList<>();
        for (Building building : simulation.buildings().all()) {
            creationOrder.add(building.id());
        }
        assertEquals(List.of(BuildingId.of(1L), BuildingId.of(2L), BuildingId.of(3L)), creationOrder,
                "a batch must not disturb the creation order the world enumerates in");
    }

    // ------------------------------------------------------------------------------------------
    // The commits
    // ------------------------------------------------------------------------------------------

    /**
     * A building the cycle decided nothing about is handed back as the very same object.
     *
     * <p>That is what a single rebuild per cycle means for the records in it: the batch substitutes
     * rather than reconstructs, so a paused or finished building keeps its identity and the list
     * keeps its instances. A copy of every building on every poll would pass every other test here
     * and still be the thing this exists to avoid.
     */
    @Test
    void aBuildingTheBatchDoesNotChangeKeepsItsInstance() {
        WorldSimulation simulation = threeBuildingWorld();
        BatchDriver driver = new BatchDriver(simulation);
        List<BuildingId> ids = simulation.buildings().ids();

        // The first building is finished with before the cycle, and is then left out of it: there is
        // no work for it, so the batch must not touch it at all.
        driver.runToCompletion(ids.get(0), BUDGET);
        Building finished = simulation.buildings().find(ids.get(0)).orElseThrow();

        int withWork = 0;
        for (Buildings.ProjectionRequest request : driver.gather(BUDGET)) {
            if (request.id().equals(ids.get(0))) {
                assertTrue(request.observations().isEmpty(),
                        "a finished projection must ask for no work at all");
            } else if (!request.observations().isEmpty()) {
                withWork++;
            }
        }
        assertEquals(2, withWork, "the other two buildings are still projecting and must ask for work");

        driver.cycle(BUDGET);

        assertSame(finished, simulation.buildings().find(ids.get(0)).orElseThrow(),
                "an untouched building must not be replaced");
    }

    /**
     * A batch that decides nothing is not a mutation at all.
     *
     * <p>This is the shape the poll has most of the time: a city whose chunks nobody is near, or one
     * that is entirely finished. The requests still exist — there is one per building, with the cells
     * it could not see or has no work left for — and the answers are all "unchanged", so the world's
     * buildings must come back as the same list holding the same instances. A poll that rebuilt the
     * collection anyway would be correct and would also make a large finished city cost as much as a
     * large unfinished one.
     */
    @Test
    void aBatchThatDecidesNothingDoesNotReplaceTheWorld() {
        WorldSimulation simulation = threeBuildingWorld();
        BatchDriver driver = new BatchDriver(simulation);
        for (BuildingId id : simulation.buildings().ids()) {
            driver.site(id).unloadEverything();
        }
        List<Building> before = simulation.buildings().all();

        List<Buildings.ProjectionStep> steps = driver.cycleSteps(BUDGET);

        assertEquals(simulation.buildings().size(), steps.size(),
                "a caller matches steps to requests by position, so there must be one per request");
        for (Buildings.ProjectionStep step : steps) {
            assertTrue(step.blocksToPlace().isEmpty(), "an unobserved cell asks for no block");
            assertTrue(step.building().projection().confirmedCount() == 0,
                    "an unobserved cell is not confirmed");
        }
        assertSame(before, simulation.buildings().all(),
                "a batch that decided nothing must not rebuild the world's buildings");
        for (Building building : before) {
            assertSame(building, simulation.buildings().find(building.id()).orElseThrow(),
                    "a building nobody decided about must keep its instance");
        }
    }

    /** A finished city asks for no work at all, and the batch says so without touching anything. */
    @Test
    void aFinishedCityAsksForNoWork() {
        WorldSimulation simulation = threeBuildingWorld();
        BatchDriver driver = new BatchDriver(simulation);
        driver.runAllToCompletion();
        List<Building> finished = simulation.buildings().all();

        List<Buildings.ProjectionRequest> requests = driver.gather(BUDGET);
        assertEquals(3, requests.size());
        for (Buildings.ProjectionRequest request : requests) {
            assertTrue(request.observations().isEmpty(),
                    "a completed projection has nothing left to look at");
        }
        List<Buildings.ProjectionStep> steps = simulation.applyBuildingWorkBatch(requests);
        for (Buildings.ProjectionStep step : steps) {
            assertTrue(step.blocksToPlace().isEmpty());
        }
        assertSame(finished, simulation.buildings().all(),
                "a poll over a finished city must not rebuild its buildings");
    }

    // ------------------------------------------------------------------------------------------
    // Every gate and every rule is the same one
    // ------------------------------------------------------------------------------------------

    /** A building still under construction is refused, and the buildings beside it are not. */
    @Test
    void aBatchRefusesABuildingThatIsStillConstructing() {
        WorldSimulation simulation = threeBuildingWorld();
        BatchDriver driver = new BatchDriver(simulation);
        Building created = simulation.createBuilding(BuildingType.HALL, SettlementId.of(1L),
                WorldPosition.overworld(500, 0), 70);
        simulation.requestBuildingProjection(created.id());
        // Requesting a projection replaces the building record, so the state to compare against is
        // the one the world holds now, not the one creating it returned.
        Building unfinished = simulation.buildings().find(created.id()).orElseThrow();
        assertFalse(unfinished.construction().isComplete());

        for (Buildings.ProjectionStep step : driver.cycleSteps(BUDGET)) {
            if (step.building().id().equals(unfinished.id())) {
                assertEquals(unfinished, step.building(),
                        "a building still under construction must be handed back untouched");
                assertTrue(step.blocksToPlace().isEmpty(),
                        "a projection must not place blocks for an unfinished building");
                continue;
            }
            assertTrue(step.building().projection().isProjecting(),
                    "the other buildings are finished and must still be projected");
        }
        assertTrue(simulation.buildings().find(unfinished.id()).orElseThrow()
                        .projection().confirmedCount() == 0,
                "an unfinished building must not confirm a cell");
        assertTrue(simulation.buildings().find(unfinished.id()).orElseThrow()
                        .projection().status() == BuildingProjection.Status.IN_PROGRESS,
                "an unfinished building is requested, not projected");
    }

    /** A cell nobody can see is skipped in a batch exactly as it is on its own. */
    @Test
    void aBatchSkipsAnUnobservableCellWithoutClaimingIt() {
        WorldSimulation simulation = threeBuildingWorld();
        BatchDriver driver = new BatchDriver(simulation);
        BuildingId unloaded = simulation.buildings().ids().get(0);
        driver.site(unloaded).unloadEverything();

        for (Buildings.ProjectionStep step : driver.cycleSteps(BUDGET)) {
            if (step.building().id().equals(unloaded)) {
                assertTrue(step.blocksToPlace().isEmpty(),
                        "an unobserved cell must produce no placement");
                assertTrue(step.building().projection().confirmedCount() == 0,
                        "an unobserved cell must not be confirmed");
                assertTrue(step.building().projection().status() == BuildingProjection.Status.IN_PROGRESS,
                        "an unobserved building keeps waiting");
            }
        }
        assertTrue(simulation.buildings().find(unloaded).orElseThrow()
                        .projection().confirmedCount() == 0,
                "nothing in an unloaded chunk may be claimed");

        // Once the chunk can be seen, the waiting work is done on the same batched cadence, and the
        // building ends up exactly as it would have been had the chunk been loaded all along.
        driver.site(unloaded).loadEverything();
        driver.runAllToCompletion();
        assertTrue(simulation.buildings().find(unloaded).orElseThrow().isComplete(),
                "a building that becomes visible must finish projecting");
        for (BlueprintCell cell : BuildingBlueprint.cells(BuildingType.HALL)) {
            assertEquals(cell.kind(), driver.site(unloaded).at(cell).orElseThrow(),
                    "cell " + cell + " was never built in the world");
        }
    }

    /**
     * A conflict inside a batch pauses that building only.
     *
     * <p>The conservative rule is per building, and batching must not make one building's unexpected
     * block into a reason to stop the cycle: the other buildings in the same batch are decided and
     * built as they would have been on their own.
     */
    @Test
    void anUnexpectedBlockPausesOnlyItsOwnBuilding() {
        WorldSimulation simulation = threeBuildingWorld();
        BatchDriver driver = new BatchDriver(simulation);
        List<BuildingId> ids = simulation.buildings().ids();
        BuildingId blocked = ids.get(0);
        List<BlueprintCell> cells = BuildingBlueprint.cells(BuildingType.HALL);
        // A pad cell, whose desired kind is stone, so the wrong kind really is a surprise rather
        // than a cell that already held what the projection wanted.
        BlueprintCell intruder = cells.get(4);
        assertEquals(BlockKind.STONE, intruder.kind(), "cell 4 of this blueprint is a pad cell");
        driver.site(blocked).put(intruder, BlockKind.BRICKS);

        driver.cycle(BUDGET);

        Building stopped = simulation.buildings().find(blocked).orElseThrow();
        assertTrue(stopped.projection().status() == BuildingProjection.Status.CONFLICTED,
                "an unexpected block must still pause its own building, but it is "
                        + stopped.projection().status().persistedId());
        BuildingProjection.Conflict conflict = stopped.projection().conflict().orElseThrow();
        assertEquals(intruder.x(), conflict.x());
        assertEquals(intruder.y(), conflict.y());
        assertEquals(intruder.z(), conflict.z());
        assertEquals(BlockKind.BRICKS, conflict.observed());

        // The buildings beside it were decided in the same batch and keep going on the same
        // cadence, right to a finished projection.
        for (int cycle = 0; cycle < CELLS; cycle++) {
            driver.cycle(BUDGET);
        }
        for (BuildingId id : List.of(ids.get(1), ids.get(2))) {
            assertTrue(simulation.buildings().find(id).orElseThrow().isComplete(),
                    "building " + id.value() + " was in the same batch as a conflict and must have"
                            + " finished projecting anyway");
        }

        // The paused building is still paused, still holds no confirmed cell, and the block that
        // stopped it is exactly as it was.
        Building held = simulation.buildings().find(blocked).orElseThrow();
        assertTrue(held.projection().status() == BuildingProjection.Status.CONFLICTED,
                "a paused building must stay paused");
        assertTrue(held.projection().confirmedCount() == 0,
                "a paused building must not confirm a cell");
        assertEquals(BlockKind.BRICKS, driver.site(blocked).at(intruder).orElseThrow(),
                "the block that was found must be preserved");
    }

    /** An observation outside the blueprint is a caller bug in a batch too, not a placement. */
    @Test
    void anObservationBeyondTheBlueprintIsRejectedInABatch() {
        WorldSimulation simulation = threeBuildingWorld();
        BuildingId id = simulation.buildings().ids().get(0);

        IllegalArgumentException thrown = assertThrows(IllegalArgumentException.class,
                () -> simulation.applyBuildingWorkBatch(List.of(new Buildings.ProjectionRequest(
                        id, List.of(CellObservation.of(CELLS, BlockKind.STONE))))));
        assertTrue(thrown.getMessage().contains(Integer.toString(CELLS)), thrown.getMessage());
    }

    /** A building twice in one batch is a caller bug, and is refused rather than merged. */
    @Test
    void theSameBuildingTwiceInOneBatchIsRejected() {
        WorldSimulation simulation = threeBuildingWorld();
        BatchDriver driver = new BatchDriver(simulation);
        List<Buildings.ProjectionRequest> requests = driver.gather(BUDGET);
        List<Buildings.ProjectionRequest> twice = List.of(requests.get(0), requests.get(0));

        IllegalArgumentException thrown = assertThrows(IllegalArgumentException.class,
                () -> simulation.applyBuildingWorkBatch(twice));
        assertTrue(thrown.getMessage().contains("appears twice"), thrown.getMessage());
    }

    /** An unknown building is refused, and nothing is committed for the batch that named it. */
    @Test
    void anUnknownBuildingInABatchIsRejected() {
        WorldSimulation simulation = threeBuildingWorld();
        BatchDriver driver = new BatchDriver(simulation);
        List<Building> before = simulation.buildings().all();
        List<Buildings.ProjectionRequest> requests = new ArrayList<>(driver.gather(BUDGET));
        requests.add(new Buildings.ProjectionRequest(BuildingId.of(99L), List.of()));

        assertThrows(IllegalArgumentException.class,
                () -> simulation.applyBuildingWorkBatch(requests));
        assertSame(before, simulation.buildings().all(),
                "a rejected batch must not have committed anything");
    }

    // ------------------------------------------------------------------------------------------
    // Persistence is untouched by how a cycle was applied
    // ------------------------------------------------------------------------------------------

    /** A batch's progress is exactly as persistent as a single building's. */
    @Test
    void batchProgressSurvivesSaveAndReload() {
        WorldSimulation simulation = threeBuildingWorld();
        BatchDriver driver = new BatchDriver(simulation);
        driver.cycle(BUDGET);
        driver.cycle(BUDGET);

        WorldSimulation reloaded = reload(simulation);
        assertEquals(simulation.buildings().all(), reloaded.buildings().all(),
                "a batched cycle must be saved and reloaded exactly like any other");
    }

    // ------------------------------------------------------------------------------------------
    // Harness
    // ------------------------------------------------------------------------------------------

    /** One building's cells as a world holds them: blocks that exist, and cells nobody can see. */
    private static final class FakeSite {

        private final Map<BlueprintCell, BlockKind> blocks = new HashMap<>();
        private final Set<BlueprintCell> unloaded = new HashSet<>();

        void put(BlueprintCell cell, BlockKind kind) {
            blocks.put(cell, kind);
        }

        void unloadEverything() {
            unloaded.addAll(BuildingBlueprint.cells(BuildingType.HALL));
        }

        void loadEverything() {
            unloaded.clear();
        }

        /** What an observer sees: air where nothing was placed, nothing where it cannot look. */
        Optional<BlockKind> observe(BlueprintCell cell) {
            if (unloaded.contains(cell)) {
                return Optional.empty();
            }
            return Optional.of(blocks.getOrDefault(cell, BlockKind.AIR));
        }

        Optional<BlockKind> at(BlueprintCell cell) {
            return Optional.of(blocks.getOrDefault(cell, BlockKind.AIR));
        }
    }

    /**
     * Performs projection cycles the way the adapter does, in both of its shapes.
     *
     * <p>{@link #cycle} is the batched poll: gather every building's observations, apply them in one
     * call, then place what came back. {@link #cycleBuildingByBuilding} is the same cycle with one
     * apply per building, which is what the adapter did before the batch existed and the only honest
     * baseline to compare against.
     */
    private static final class BatchDriver {

        private final WorldSimulation simulation;
        private final Map<BuildingId, FakeSite> sites = new LinkedHashMap<>();
        private int observations;

        BatchDriver(WorldSimulation simulation) {
            this.simulation = simulation;
            for (BuildingId id : simulation.buildings().ids()) {
                sites.put(id, new FakeSite());
            }
        }

        FakeSite site(BuildingId id) {
            return sites.computeIfAbsent(id, ignored -> new FakeSite());
        }

        int observations() {
            return observations;
        }

        boolean sameBlocksAs(BatchDriver other) {
            for (BuildingId id : sites.keySet()) {
                FakeSite mine = sites.get(id);
                FakeSite theirs = other.site(id);
                for (BlueprintCell cell : BuildingBlueprint.cells(BuildingType.HALL)) {
                    if (!mine.at(cell).equals(theirs.at(cell))) {
                        return false;
                    }
                }
            }
            return true;
        }

        /** What the adapter would look at this cycle: one request per building, in creation order. */
        List<Buildings.ProjectionRequest> gather(int budget) {
            List<Buildings.ProjectionRequest> requests = new ArrayList<>();
            for (Building building : simulation.buildings().all()) {
                List<CellObservation> seen = new ArrayList<>();
                for (Buildings.PendingCell pending : simulation.buildingWork(building.id(), budget)) {
                    observations++;
                    seen.add(site(building.id()).observe(pending.cell())
                            .map(kind -> CellObservation.of(pending.index(), kind))
                            .orElseGet(() -> CellObservation.unavailable(pending.index())));
                }
                requests.add(new Buildings.ProjectionRequest(building.id(), seen));
            }
            return requests;
        }

        /** Applies the given requests in one batch and places what the model approved. */
        int apply(List<Buildings.ProjectionRequest> requests) {
            return place(simulation.applyBuildingWorkBatch(requests));
        }

        int cycle(int budget) {
            return apply(gather(budget));
        }

        List<Buildings.ProjectionStep> cycleSteps(int budget) {
            return simulation.applyBuildingWorkBatch(gather(budget));
        }

        /** The same cycle, one building at a time — the shape the adapter had before batching. */
        int cycleBuildingByBuilding(int budget) {
            int placed = 0;
            for (Buildings.ProjectionRequest request : gather(budget)) {
                placed += place(List.of(
                        simulation.applyBuildingWork(request.id(), request.observations())));
            }
            return placed;
        }

        /**
         * Projects one building on its own, which is how a test isolates one building's state.
         *
         * <p>Placements are made as they are approved, because a projection confirms a cell only by
         * observing it already correct: a caller that never writes would never finish.
         */
        void runToCompletion(BuildingId id, int budget) {
            int guard = 0;
            while (!simulation.buildings().find(id).orElseThrow().isComplete()) {
                place(simulation.applyBuildingWorkBatch(enoughFor(id, budget)));
                if (++guard > CELLS * 2) {
                    throw new AssertionError("building " + id.value() + " did not complete");
                }
            }
        }

        /** Projects every building through the batched poll until the whole city is finished. */
        void runAllToCompletion() {
            for (int cycle = 0; cycle < CELLS * 2; cycle++) {
                if (simulation.buildings().all().stream().allMatch(Building::isComplete)) {
                    return;
                }
                cycle(BUDGET);
            }
            throw new AssertionError("the buildings did not all finish projecting");
        }

        /** A batch holding just this building, gathered the way the adapter would gather it. */
        private List<Buildings.ProjectionRequest> enoughFor(BuildingId id, int budget) {
            for (Buildings.ProjectionRequest request : gather(budget)) {
                if (request.id().equals(id)) {
                    return List.of(request);
                }
            }
            return List.of();
        }

        private int place(List<Buildings.ProjectionStep> steps) {
            int placed = 0;
            for (Buildings.ProjectionStep step : steps) {
                for (BlueprintCell cell : step.blocksToPlace()) {
                    site(step.building().id()).put(cell, cell.kind());
                    placed++;
                }
            }
            return placed;
        }
    }

    /**
     * Three finished, projecting buildings in one settlement, built the same way every time so two
     * calls give two identical worlds to compare.
     *
     * <p>Construction runs on the real hourly cadence rather than by poking the counters, because the
     * gate being exercised is the one construction puts in front of a projection.
     */
    private static WorldSimulation threeBuildingWorld() {
        WorldSimulation simulation = simulation(Buildings.empty());
        simulation.foundSettlement("Aquileia", WorldPosition.overworld(0, 0));
        for (int index = 0; index < 3; index++) {
            simulation.createBuilding(BuildingType.HALL, SettlementId.of(1L),
                    WorldPosition.overworld(64 * (index + 1), 0), 70);
        }
        long guard = 0L;
        long limit = ConstructionSubsystem.INTERVAL_TICKS * (Construction.DEFAULT_REQUIRED_WORK + 1L);
        while (!allFinished(simulation) && guard <= limit) {
            simulation.tick();
            guard++;
        }
        assertTrue(allFinished(simulation),
                "every building's construction should be finished within " + limit + " ticks");
        for (Building building : simulation.buildings().all()) {
            simulation.requestBuildingProjection(building.id());
        }
        return simulation;
    }

    private static boolean allFinished(WorldSimulation simulation) {
        for (Building building : simulation.buildings().all()) {
            if (!building.construction().isComplete()) {
                return false;
            }
        }
        return true;
    }

    private static WorldSimulation simulation(Buildings buildings) {
        return new WorldSimulation(
                new SimulationContext(
                        SimulationTime.ZERO, NO_WORLD, Settlements.empty(), WorldHistory.empty(),
                        new SimulationRandom(SimulationData.DEFAULT_SEED), Persons.empty(), buildings),
                List.of(new PopulationSubsystem(), new ConstructionSubsystem()));
    }

    /** The save/load round trip, through the persisted shape and the real migration chain. */
    private static WorldSimulation reload(WorldSimulation simulation) {
        SimulationData saved = new SimulationData(
                SimulationData.CURRENT_VERSION, simulation.tickCount(), simulation.randomSeed(),
                simulation.settlements().all(), simulation.persons().all(),
                simulation.buildings().all(), simulation.history().all());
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
