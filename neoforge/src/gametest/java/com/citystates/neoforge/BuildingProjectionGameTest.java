package com.citystates.neoforge;

import com.citystates.simulation.WorldDimension;
import com.citystates.simulation.WorldPosition;
import com.citystates.simulation.WorldSimulation;
import com.citystates.simulation.building.BlueprintCell;
import com.citystates.simulation.building.Building;
import com.citystates.simulation.building.BuildingBlueprint;
import com.citystates.simulation.building.BuildingId;
import com.citystates.simulation.building.BuildingProjection;
import com.citystates.simulation.building.BuildingType;
import com.citystates.simulation.building.Construction;
import com.citystates.simulation.building.ConstructionSubsystem;
import com.citystates.simulation.settlement.Settlement;
import com.mojang.serialization.MapCodec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.gametest.framework.GameTestInstance;
import net.minecraft.gametest.framework.TestData;
import net.minecraft.gametest.framework.TestEnvironmentDefinition;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.RegisterGameTestsEvent;

/**
 * The in-game half of the building projection: a logical building and real Minecraft blocks.
 *
 * <p>The pure model already proves the reconciliation rule, the per-cycle budget, the conflict
 * policy and resume — and it proves them exactly, because it can be driven cell by cell with no
 * game on the classpath. What it cannot establish is the seam: that a cell the model has not
 * confirmed really is a block in a real chunk, that a chunk which is not loaded really is left
 * alone, and that the cells the model approves are the cells that end up in the world. Those need
 * a real server, so they are checked here.
 *
 * <p>Each test finishes its building's construction first, because a projection is not allowed to
 * run before that; the construction side of the seam is in {@link BuildingConstructionGameTest}.
 * Each test also calls {@link BuildingProjector#projectCycle} directly rather than waiting for the
 * poll. That is a deliberate choice and not a shortcut around it. In 26.2 a GameTest's deferred
 * callbacks run outside the one place the framework catches exceptions, so a condition that has to
 * wait for many poll cycles can only be expressed by polling, and a failure to poll correctly
 * would crash the server instead of failing the test. Driving the adapter synchronously keeps every
 * assertion inside {@code run}, where a failure is reported as a failed test, and it makes the
 * per-cycle work countable — which is what the budget claim needs anyway. The poll's own cadence
 * is covered by a unit test on {@link BuildingProjector#isProjectionTick} and end to end on a real
 * dedicated server.
 */
@EventBusSubscriber(modid = CityStatesMod.MOD_ID)
final class BuildingProjectionGameTest {

    private static final Identifier ENVIRONMENT = Identifier.fromNamespaceAndPath(
            CityStatesMod.MOD_ID, "building_projection_environment");
    private static final Identifier STRUCTURE =
            Identifier.fromNamespaceAndPath(CityStatesMod.MOD_ID, "building_projection");
    private static final Identifier CONVERGES =
            Identifier.fromNamespaceAndPath(CityStatesMod.MOD_ID, "building_projection_converges");
    private static final Identifier PRESERVES =
            Identifier.fromNamespaceAndPath(CityStatesMod.MOD_ID, "building_projection_preserves");
    private static final Identifier SKIPS_UNLOADED =
            Identifier.fromNamespaceAndPath(CityStatesMod.MOD_ID, "building_projection_skips_unloaded");
    private static final Identifier BATCHED =
            Identifier.fromNamespaceAndPath(CityStatesMod.MOD_ID, "building_projection_batched");

    /** Each test's work finishes in a handful of cycles; this only bounds a runaway loop. */
    private static final int MAX_CYCLES = 16;

    /**
     * The local origin this test declares its building at. Each test is placed in its own instance
     * of the structure, so they may all use the same coordinates without ever sharing a block —
     * except the batched one, which declares two buildings and gives the second its own origin.
     *
     * <p>A GameTest position is an offset from the structure's origin rather than a box that has to
     * contain the work, so the seventeen cells of the blueprint simply extend past the scene's
     * single cube. Each test states every one of those cells itself, which keeps it independent of
     * whatever the framework left around the structure.
     */
    private static final BlockPos LOCAL_BASE = new BlockPos(0, 2, 0);

    /**
     * A second building's origin, clear of the first's cells in every axis.
     *
     * <p>A blueprint spans three blocks across and three up, so eight blocks away shares no cell and
     * both buildings still sit in the same loaded test area, which is what the batched poll needs to
     * have something to decide for each of them in one cycle.
     */
    private static final BlockPos SECOND_BASE = new BlockPos(8, 2, 0);

    /** Far enough that the chunk is certainly not loaded, and no player has ever been near. */
    private static final int UNLOADED_OFFSET = 100_000;

    private BuildingProjectionGameTest() {
    }

    @SubscribeEvent
    static void register(RegisterGameTestsEvent event) {
        Holder<TestEnvironmentDefinition<?>> environment = event.registerEnvironment(ENVIRONMENT);
        event.registerTest(CONVERGES, new ConvergingProjection(testData(environment)));
        event.registerTest(PRESERVES, new PreservingProjection(testData(environment)));
        event.registerTest(SKIPS_UNLOADED, new SkippingUnloadedProjection(testData(environment)));
        event.registerTest(BATCHED, new BatchedPoll(testData(environment)));
    }

    private static TestData<Holder<TestEnvironmentDefinition<?>>> testData(
            Holder<TestEnvironmentDefinition<?>> environment) {
        return new TestData<>(environment, STRUCTURE, 200, 0, true);
    }

    // ------------------------------------------------------------------------------------------
    // Shared setup
    // ------------------------------------------------------------------------------------------

    private static ServerSimulation active(GameTestHelper helper) {
        ServerSimulation simulation = ServerSimulation.of(helper.getLevel().getServer());
        if (simulation == null) {
            throw new IllegalStateException("City States simulation is not running");
        }
        return simulation;
    }

    /**
     * Declares a logical building in this test's own space, and states the starting world for
     * every blueprint cell.
     *
     * <p>The cells are cleared to air first so the test owns its starting conditions outright, and
     * {@code prePlace} is then set to whatever the test needs already standing. Returning the
     * building is the whole of the logical side: declaring it has placed nothing, which is the
     * property the projection exists to make possible in the first place.
     */
    private static Building declareEmptySite(GameTestHelper helper, String settlementName, int prePlace) {
        return declareEmptySiteAt(helper, settlementName, LOCAL_BASE, prePlace);
    }

    /** The same, at a site of the test's choosing, so one scene can hold two buildings. */
    private static Building declareEmptySiteAt(GameTestHelper helper, String settlementName,
            BlockPos localBase, int prePlace) {
        ServerLevel level = helper.getLevel();
        WorldSimulation simulation = active(helper).simulation();
        BlockPos base = helper.absolutePos(localBase);
        WorldPosition anchor = new WorldPosition(
                WorldDimension.of(level.dimension().identifier().toString()), base.getX(), base.getZ());
        Settlement settlement = simulation.foundSettlement(settlementName, anchor);
        Building building = simulation.createBuilding(BuildingType.HALL, settlement.id(), anchor, base.getY());

        List<BlueprintCell> cells = BuildingBlueprint.cells(building.type());
        for (BlueprintCell cell : cells) {
            level.setBlock(positionOf(building, cell), Blocks.AIR.defaultBlockState(), 3);
        }
        BlueprintCell preplaced = cells.get(prePlace);
        setBlock(level, positionOf(building, preplaced), BuildingBlocks.blockFor(preplaced.kind()));
        return building;
    }

    /**
     * Advances the simulation to the next poll tick and runs exactly one projection poll.
     *
     * <p>The poll is what a running server does, and it is the thing the batch changed, so the
     * batched test drives this rather than {@link BuildingProjector#projectCycle}. Ticking the
     * simulation is how the cadence is reached; nothing else about the tick matters here.
     */
    private static void pollOnce(ServerSimulation active, ServerLevel level) {
        while (!BuildingProjector.isProjectionTick(active.simulation().tickCount())) {
            active.simulation().tick();
        }
        active.buildingProjector().tick(active, level.getServer());
    }

    /** How many of a building's blueprint cells currently hold the kind the blueprint wants. */
    private static int desiredCells(ServerLevel level, Building building) {
        int holding = 0;
        for (BlueprintCell cell : BuildingBlueprint.cells(building.type())) {
            if (level.getBlockState(positionOf(building, cell)).is(BuildingBlocks.blockFor(cell.kind()))) {
                holding++;
            }
        }
        return holding;
    }

    /** The world position of one blueprint cell, through the same translation the adapter uses. */
    private static BlockPos positionOf(Building building, BlueprintCell cell) {
        return BuildingBlocks.cellPosition(building.anchor(), building.baseY(), cell);
    }

    /**
     * Finishes the building's construction on the real hourly cadence, because a projection has
     * nothing to do until the model says the building exists in the world.
     */
    private static void constructFully(ServerSimulation active, BuildingId id) {
        long guard = 0L;
        long limit = ConstructionSubsystem.INTERVAL_TICKS * (Construction.DEFAULT_REQUIRED_WORK + 1L);
        while (!building(active, id).construction().isComplete()) {
            if (guard >= limit) {
                throw new IllegalStateException("building " + id.value()
                        + " did not finish constructing within " + limit + " ticks");
            }
            active.simulation().tick();
            guard++;
        }
    }

    private static void setBlock(ServerLevel level, BlockPos position, Block block) {
        level.setBlock(position, block.defaultBlockState(), 3);
    }

    private static void assertHolds(ServerLevel level, BlockPos position, Block expected, String what) {
        if (!level.getBlockState(position).is(expected)) {
            throw new IllegalStateException(
                    what + " at " + position.toShortString() + " is not " + expected);
        }
    }

    private static void assertTrue(boolean condition, String what) {
        if (!condition) {
            throw new IllegalStateException(what);
        }
    }

    // ------------------------------------------------------------------------------------------
    // Test one: convergence, budget, and not rewriting what is already right
    // ------------------------------------------------------------------------------------------

    /** A clean projection ends with exactly the blueprint, having written each cell once. */
    private static final class ConvergingProjection extends GameTestInstance {

        private static final MapCodec<ConvergingProjection> CODEC = RecordCodecBuilder.mapCodec(instance ->
                instance.group(TestData.CODEC.forGetter(ConvergingProjection::info))
                        .apply(instance, ConvergingProjection::new));

        /** Cell zero is left already correct, so the "already right" branch runs for real. */
        private static final int ALREADY_CORRECT = 0;

        private ConvergingProjection(TestData<Holder<TestEnvironmentDefinition<?>>> info) {
            super(info);
        }

        @Override
        public void run(GameTestHelper helper) {
            ServerLevel level = helper.getLevel();
            ServerSimulation active = active(helper);
            Building building = declareEmptySite(helper, "GameTest Convergia", ALREADY_CORRECT);
            List<BlueprintCell> cells = BuildingBlueprint.cells(building.type());
            BuildingId id = building.id();

            // A block just clear of the blueprint, standing in for anything already built nearby.
            // The projection is additive and local, so it must never reach past the cells it wants.
            // Three up, not one: the tallest blueprint cell is two up, and a block at one up would
            // sit on a corner post and be a conflict rather than a bystander.
            BlockPos outside = positionOf(building, cells.get(ALREADY_CORRECT)).offset(0, 3, 0);
            for (BlueprintCell cell : cells) {
                assertTrue(!positionOf(building, cell).equals(outside),
                        "the bystander block must not be a blueprint cell, but it is " + cell);
            }
            setBlock(level, outside, Blocks.DIRT);

            constructFully(active, id);
            active.simulation().requestBuildingProjection(id);

            int placed = 0;
            int cycles = 0;
            while (!building(active, id).isComplete()) {
                int thisCycle = active.buildingProjector().projectCycle(active, level.getServer(), id);
                assertTrue(thisCycle <= BuildingProjection.MAX_CELLS_PER_CYCLE,
                        "a cycle placed " + thisCycle + " cells, over the budget of "
                                + BuildingProjection.MAX_CELLS_PER_CYCLE);
                placed += thisCycle;
                assertTrue(++cycles <= MAX_CYCLES,
                        "the projection did not finish in " + MAX_CYCLES + " cycles");
            }

            for (BlueprintCell cell : cells) {
                assertHolds(level, positionOf(building, cell), BuildingBlocks.blockFor(cell.kind()),
                        "blueprint cell " + cell);
            }
            assertHolds(level, outside, Blocks.DIRT, "a block outside the blueprint");

            // Seventeen cells, one of which was already correct, and the projection wrote each of
            // the other sixteen exactly once. Any cell written twice, or the already-correct cell
            // written at all, would make this total larger.
            assertTrue(placed == cells.size() - 1,
                    "expected " + (cells.size() - 1) + " placements for a blueprint with one cell"
                            + " already correct, but the projection made " + placed);
            helper.succeed();
        }

        @Override
        public MapCodec<ConvergingProjection> codec() {
            return CODEC;
        }

        @Override
        protected MutableComponent typeDescription() {
            return Component.literal("building projection converges on its blueprint");
        }
    }

    // ------------------------------------------------------------------------------------------
    // Test two: divergence
    // ------------------------------------------------------------------------------------------

    /** A block the projection did not place stops the projection, survives, and is reported. */
    private static final class PreservingProjection extends GameTestInstance {

        private static final MapCodec<PreservingProjection> CODEC = RecordCodecBuilder.mapCodec(instance ->
                instance.group(TestData.CODEC.forGetter(PreservingProjection::info))
                        .apply(instance, PreservingProjection::new));

        /**
         * The floor cell the player has already built on, and the cell left already correct so
         * some progress exists before the projection stops.
         *
         * <p>Both are inside the first batch of eight the budget allows, so one cycle reaches the
         * player's block and the test does not depend on which cells a cycle happened to cover.
         */
        private static final int BLOCKED_CELL = 4;

        private static final int ALREADY_CORRECT = 0;

        private PreservingProjection(TestData<Holder<TestEnvironmentDefinition<?>>> info) {
            super(info);
        }

        @Override
        public void run(GameTestHelper helper) {
            ServerLevel level = helper.getLevel();
            ServerSimulation active = active(helper);
            Building building = declareEmptySite(helper, "GameTest Presidia", ALREADY_CORRECT);
            List<BlueprintCell> cells = BuildingBlueprint.cells(building.type());
            BuildingId id = building.id();

            BlueprintCell blocked = cells.get(BLOCKED_CELL);
            BlockPos blockedAt = positionOf(building, blocked);
            setBlock(level, blockedAt, Blocks.DIRT);

            constructFully(active, id);
            active.simulation().requestBuildingProjection(id);
            active.buildingProjector().projectCycle(active, level.getServer(), id);

            Building stopped = building(active, id);
            assertTrue(stopped.projection().status() == BuildingProjection.Status.CONFLICTED,
                    "the projection should have stopped on the player's block but is "
                            + stopped.projection().status().persistedId());
            BuildingProjection.Conflict conflict = stopped.projection().conflict().orElseThrow(
                    () -> new IllegalStateException("a stopped projection must say why it stopped"));
            assertTrue(conflict.x() == blocked.x() && conflict.y() == blocked.y()
                            && conflict.z() == blocked.z(),
                    "the conflict names the wrong cell: " + conflict + " instead of " + blocked);

            // The player's block is exactly as it was.
            assertHolds(level, blockedAt, Blocks.DIRT, "the player's block");

            // Progress made before the stop is kept, so a resumed projection does not restart.
            assertTrue(stopped.projection().confirmedCount() == 1,
                    "only the already-correct cell should be confirmed, but "
                            + stopped.projection().confirmedCount() + " are");
            assertHolds(level, positionOf(building, cells.get(ALREADY_CORRECT)),
                    BuildingBlocks.blockFor(cells.get(ALREADY_CORRECT).kind()),
                    "the cell confirmed before the conflict");

            // Nothing after the conflict was built around it.
            for (int index = BLOCKED_CELL + 1; index < cells.size(); index++) {
                BlockPos untouched = positionOf(building, cells.get(index));
                assertTrue(level.getBlockState(untouched).isAir(),
                        "a stopped projection still built cell " + cells.get(index));
            }

            // Further cycles change nothing: a conflicted building is not projecting, so the poll
            // skips it entirely.
            for (int cycle = 0; cycle < 3; cycle++) {
                active.buildingProjector().projectCycle(active, level.getServer(), id);
            }
            assertTrue(building(active, id).projection().status() == BuildingProjection.Status.CONFLICTED,
                    "a conflicted projection must stay stopped");

            // And re-requesting resumes it from the cells already confirmed, clearing no progress
            // and bulldozing nothing -- the next cycle conflicts on exactly the same block again.
            active.simulation().requestBuildingProjection(id);
            Building resumed = building(active, id);
            assertTrue(resumed.projection().status() == BuildingProjection.Status.IN_PROGRESS,
                    "re-requesting a conflicted projection should resume it, but it is "
                            + resumed.projection().status().persistedId());
            assertTrue(resumed.projection().confirmedCount() == 1,
                    "resuming must not discard confirmed cells");
            active.buildingProjector().projectCycle(active, level.getServer(), id);
            assertHolds(level, blockedAt, Blocks.DIRT, "the player's block after resuming");
            assertTrue(building(active, id).projection().status() == BuildingProjection.Status.CONFLICTED,
                    "resuming onto an unchanged block should conflict again, not get past it");
            helper.succeed();
        }

        @Override
        public MapCodec<PreservingProjection> codec() {
            return CODEC;
        }

        @Override
        protected MutableComponent typeDescription() {
            return Component.literal("building projection preserves an unexpected block");
        }
    }

    // ------------------------------------------------------------------------------------------
    // Test three: unloaded chunks
    // ------------------------------------------------------------------------------------------

    /**
     * A finished building whose cells are in an unloaded chunk is skipped, and the chunk stays
     * unloaded — which is the whole physical half of "the model finished it hours ago".
     */
    private static final class SkippingUnloadedProjection extends GameTestInstance {

        private static final MapCodec<SkippingUnloadedProjection> CODEC =
                RecordCodecBuilder.mapCodec(instance ->
                        instance.group(TestData.CODEC.forGetter(SkippingUnloadedProjection::info))
                                .apply(instance, SkippingUnloadedProjection::new));

        private SkippingUnloadedProjection(TestData<Holder<TestEnvironmentDefinition<?>>> info) {
            super(info);
        }

        @Override
        public void run(GameTestHelper helper) {
            ServerLevel level = helper.getLevel();
            ServerSimulation active = active(helper);
            WorldSimulation simulation = active.simulation();
            String dimension = level.dimension().identifier().toString();

            BlockPos base = helper.absolutePos(LOCAL_BASE);
            WorldPosition far = new WorldPosition(WorldDimension.of(dimension),
                    base.getX() + UNLOADED_OFFSET, base.getZ());
            Settlement settlement = simulation.foundSettlement("GameTest Distantia", far);
            Building building = simulation.createBuilding(BuildingType.HALL, settlement.id(), far,
                    base.getY());
            BuildingId id = building.id();
            BlockPos firstCell = positionOf(building, BuildingBlueprint.cells(building.type()).get(0));

            assertTrue(!level.isLoaded(firstCell),
                    "the test needs a cell in an unloaded chunk, but its chunk is already loaded");

            // Constructed logically, three in-game hours later, with the chunk never loaded: the
            // construction of this building is finished before the projection is even requested.
            constructFully(active, id);
            assertTrue(!level.isLoaded(firstCell),
                    "constructing a building loaded its chunk, which is a force-load");
            simulation.requestBuildingProjection(id);
            int placed = active.buildingProjector().projectCycle(active, level.getServer(), id);

            assertTrue(placed == 0, "a projection placed " + placed + " cells into an unloaded chunk");
            assertTrue(!level.isLoaded(firstCell),
                    "projecting an unloaded building loaded its chunk, which is a force-load");

            // The building is unaffected: still there, still owned, still finished being built,
            // still waiting for the world to look at it.
            Building skipped = building(active, id);
            assertTrue(skipped.projection().status() == BuildingProjection.Status.IN_PROGRESS,
                    "a skipped building should still be waiting, but it is "
                            + skipped.projection().status().persistedId());
            assertTrue(skipped.projection().confirmedCount() == 0,
                    "a skipped building must not confirm any cell");
            assertTrue(!skipped.isComplete(), "a skipped building must not be complete");
            assertTrue(skipped.construction().isComplete(),
                    "a skipped projection must not disturb the finished construction");
            helper.succeed();
        }

        @Override
        public MapCodec<SkippingUnloadedProjection> codec() {
            return CODEC;
        }

        @Override
        protected MutableComponent typeDescription() {
            return Component.literal("building projection skips an unloaded chunk");
        }
    }

    // ------------------------------------------------------------------------------------------
    // Test four: two buildings in one poll
    // ------------------------------------------------------------------------------------------

    /**
     * One poll, two finished buildings, both built: the batched path end to end.
     *
     * <p>The core tests prove that a batch decides what a building-by-building cycle decides, and
     * they do it without a game. What they cannot show is that the adapter really does gather a whole
     * poll and commit it once — that the world's blocks are placed for both buildings from a single
     * poll, that each building is still bounded by the per-cycle budget inside it, and that both
     * reach a finished projection on the real cadence. That is what this test is for.
     */
    private static final class BatchedPoll extends GameTestInstance {

        private static final MapCodec<BatchedPoll> CODEC = RecordCodecBuilder.mapCodec(instance ->
                instance.group(TestData.CODEC.forGetter(BatchedPoll::info))
                        .apply(instance, BatchedPoll::new));

        /** Cell zero is left already correct, so one poll confirms a cell and places the rest. */
        private static final int ALREADY_CORRECT = 0;

        private BatchedPoll(TestData<Holder<TestEnvironmentDefinition<?>>> info) {
            super(info);
        }

        @Override
        public void run(GameTestHelper helper) {
            ServerLevel level = helper.getLevel();
            ServerSimulation active = active(helper);
            Building first = declareEmptySite(helper, "GameTest Bina", ALREADY_CORRECT);
            Building second = declareEmptySiteAt(helper, "GameTest Bis", SECOND_BASE, ALREADY_CORRECT);
            assertTrue(first.anchor().equals(second.anchor()) == false,
                    "the two buildings must be at different places");

            for (Building building : List.of(first, second)) {
                for (BlueprintCell cell : BuildingBlueprint.cells(building.type())) {
                    assertTrue(level.isLoaded(positionOf(building, cell)),
                            "both buildings must be in loaded chunks for the poll to see them, but "
                                    + positionOf(building, cell).toShortString() + " is not loaded");
                }
            }

            constructFully(active, first.id());
            constructFully(active, second.id());
            active.simulation().requestBuildingProjection(first.id());
            active.simulation().requestBuildingProjection(second.id());
            assertTrue(desiredCells(level, first) == 1 && desiredCells(level, second) == 1,
                    "nothing is built before the poll runs except the cell each test placed");

            // One poll. It must advance both buildings: one confirmed cell, seven placed cells each,
            // which is the budget of eight cells per building per cycle, not eight in total.
            pollOnce(active, level);
            for (Building building : List.of(first, second)) {
                int holding = desiredCells(level, building);
                assertTrue(holding == BuildingProjection.MAX_CELLS_PER_CYCLE,
                        "one poll should leave " + BuildingProjection.MAX_CELLS_PER_CYCLE
                                + " of building " + building.id().value()
                                + "'s cells correctly built, but " + holding + " are");
            }

            // And the poll keeps advancing both, on the real cadence, to two finished projections.
            int polls = 0;
            while (!(building(active, first.id()).isComplete()
                    && building(active, second.id()).isComplete())) {
                pollOnce(active, level);
                assertTrue(++polls <= MAX_CYCLES,
                        "the buildings did not finish projecting in " + MAX_CYCLES + " polls");
            }

            for (Building declared : List.of(first, second)) {
                Building finished = building(active, declared.id());
                assertTrue(finished.projection().status() == BuildingProjection.Status.COMPLETE,
                        "building " + finished.id().value() + " should have completed, but is "
                                + finished.projection().status().persistedId());
                assertTrue(finished.projection().confirmedCount() == finished.cellCount(),
                        "a completed projection must have confirmed every cell");
                for (BlueprintCell cell : BuildingBlueprint.cells(declared.type())) {
                    assertHolds(level, positionOf(declared, cell), BuildingBlocks.blockFor(cell.kind()),
                            "blueprint cell " + cell + " of building " + finished.id().value());
                }
            }
            helper.succeed();
        }

        @Override
        public MapCodec<BatchedPoll> codec() {
            return CODEC;
        }

        @Override
        protected MutableComponent typeDescription() {
            return Component.literal("one projection poll builds both buildings");
        }
    }

    // ------------------------------------------------------------------------------------------

    /** The building as the simulation now holds it. */
    private static Building building(ServerSimulation active, BuildingId id) {
        return active.simulation().buildings().find(id).orElseThrow(
                () -> new IllegalStateException("building " + id.value() + " disappeared"));
    }
}
