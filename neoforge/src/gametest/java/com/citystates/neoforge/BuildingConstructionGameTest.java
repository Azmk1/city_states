package com.citystates.neoforge;

import com.citystates.simulation.WorldDimension;
import com.citystates.simulation.WorldPosition;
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
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.chunk.LevelChunk;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.RegisterGameTestsEvent;

/**
 * The in-game half of logical construction: a building finished by the simulation while its chunk
 * sits unloaded, and blocks that turn up only once somebody walks in.
 *
 * <p>The pure model proves that construction needs nothing from the world, and the core's
 * {@code BuildingConstructionTest} proves it with a world fixture that throws if it is consulted.
 * What that cannot establish is the seam that matters most in a real server: that a real chunk,
 * genuinely not loaded, is left alone through three hours of simulated construction and is still not
 * loaded afterwards, and that the projection's per-cell loadedness check is the only thing standing
 * between a finished building and a loaded one. So that is what is checked here, against a real
 * {@link ServerLevel}.
 *
 * <p>Like the projection tests, these drive the subsystem and the adapter synchronously inside
 * {@code run()} rather than waiting for the poll. In 26.2 a GameTest's deferred callbacks run
 * outside the one place the framework catches exceptions, so a condition that had to wait for many
 * cycles could only be expressed by polling, and a failure to poll would crash the server instead of
 * failing the test. The cadences themselves are covered by unit tests on the interval constants and,
 * end to end, on a real dedicated server.
 */
@EventBusSubscriber(modid = CityStatesMod.MOD_ID)
final class BuildingConstructionGameTest {

    private static final Identifier ENVIRONMENT = Identifier.fromNamespaceAndPath(
            CityStatesMod.MOD_ID, "building_construction_environment");
    private static final Identifier STRUCTURE =
            Identifier.fromNamespaceAndPath(CityStatesMod.MOD_ID, "building_construction");
    private static final Identifier FINISHES_UNLOADED = Identifier.fromNamespaceAndPath(
            CityStatesMod.MOD_ID, "building_construction_finishes_unloaded");
    private static final Identifier CATCHES_UP =
            Identifier.fromNamespaceAndPath(CityStatesMod.MOD_ID, "building_construction_catches_up");
    private static final Identifier PRESERVES_CONFLICT = Identifier.fromNamespaceAndPath(
            CityStatesMod.MOD_ID, "building_construction_preserves_conflict");

    /**
     * How far away the far site stands, in blocks.
     *
     * <p>Far enough that no player, ticket or spawn-chunk logic can have loaded it, and near enough
     * that the one deliberate load in the catch-up test generates a single chunk rather than
     * something expensive. A GameTest scene is one cube, so the tests' own footprint stays tiny
     * either way.
     */
    private static final int UNLOADED_OFFSET = 1_000;

    /** Generous bound on the ticks one building may take: hourly cadence, three units of work. */
    private static final long REQUIRED_TICKS = ConstructionSubsystem.INTERVAL_TICKS
            * (Construction.DEFAULT_REQUIRED_WORK + 1L);

    /** Bounds the projection loop below; seventeen cells at eight per cycle needs three. */
    private static final int MAX_CYCLES = 16;

    private static final BlockPos LOCAL_BASE = new BlockPos(0, 2, 0);

    private BuildingConstructionGameTest() {
    }

    @SubscribeEvent
    static void register(RegisterGameTestsEvent event) {
        Holder<TestEnvironmentDefinition<?>> environment = event.registerEnvironment(ENVIRONMENT);
        event.registerTest(FINISHES_UNLOADED, new FinishesWhileUnloaded(testData(environment)));
        event.registerTest(CATCHES_UP, new CatchesUpWhenLoaded(testData(environment)));
        event.registerTest(PRESERVES_CONFLICT, new PreservesConflictAfterConstruction(testData(environment)));
    }

    private static TestData<Holder<TestEnvironmentDefinition<?>>> testData(
            Holder<TestEnvironmentDefinition<?>> environment) {
        return new TestData<>(environment, STRUCTURE, 400, 0, true);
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

    /** A settlement and an unbuilt building out in a chunk that nothing has loaded. */
    private static Building declareFarSite(GameTestHelper helper, String settlementName) {
        BlockPos base = helper.absolutePos(LOCAL_BASE);
        WorldPosition far = new WorldPosition(
                WorldDimension.of(helper.getLevel().dimension().identifier().toString()),
                base.getX() + UNLOADED_OFFSET, base.getZ());
        Settlement settlement = active(helper).simulation().foundSettlement(settlementName, far);
        return active(helper).simulation()
                .createBuilding(BuildingType.HALL, settlement.id(), far, base.getY());
    }

    /**
     * A settlement and a building in this test's own loaded space, with every blueprint cell stated
     * as air so the test owns its starting world outright.
     */
    private static Building declareLocalSite(GameTestHelper helper, String settlementName) {
        ServerLevel level = helper.getLevel();
        BlockPos base = helper.absolutePos(LOCAL_BASE);
        WorldPosition anchor = new WorldPosition(
                WorldDimension.of(level.dimension().identifier().toString()), base.getX(), base.getZ());
        Settlement settlement = active(helper).simulation().foundSettlement(settlementName, anchor);
        Building building = active(helper).simulation()
                .createBuilding(BuildingType.HALL, settlement.id(), anchor, base.getY());
        for (BlueprintCell cell : BuildingBlueprint.cells(building.type())) {
            level.setBlock(positionOf(building, cell), Blocks.AIR.defaultBlockState(), 3);
        }
        return building;
    }

    /**
     * Runs the real hourly construction pass until the building is finished.
     *
     * <p>These are the server's simulation ticks, not Minecraft ticks: the loop does the work the
     * world would do over three in-game hours and takes a few milliseconds doing it. The callback
     * runs after every pass, so "it never touched the chunk" is asserted throughout rather than only
     * at the end.
     */
    private static void constructFully(GameTestHelper helper, ServerSimulation active, BuildingId id,
            Runnable afterEachPass) {
        long guard = 0L;
        while (!building(active, id).construction().isComplete()) {
            if (guard >= REQUIRED_TICKS) {
                throw new IllegalStateException("building " + id.value()
                        + " did not finish constructing within " + REQUIRED_TICKS + " ticks");
            }
            active.simulation().tick();
            guard++;
            if (active.simulation().tickCount() % ConstructionSubsystem.INTERVAL_TICKS == 0L) {
                afterEachPass.run();
            }
        }
    }

    private static void constructFully(GameTestHelper helper, ServerSimulation active, BuildingId id) {
        constructFully(helper, active, id, () -> {
        });
    }

    private static BlockPos positionOf(Building building, BlueprintCell cell) {
        return BuildingBlocks.cellPosition(building.anchor(), building.baseY(), cell);
    }

    private static void assertHolds(ServerLevel level, Building building, BlueprintCell cell) {
        BlockPos position = positionOf(building, cell);
        assertTrue(level.getBlockState(position).is(BuildingBlocks.blockFor(cell.kind())),
                "blueprint cell " + cell + " at " + position.toShortString() + " is not "
                        + cell.kind());
    }

    private static void assertTrue(boolean condition, String what) {
        if (!condition) {
            throw new IllegalStateException(what);
        }
    }

    /** The building as the simulation now holds it. */
    private static Building building(ServerSimulation active, BuildingId id) {
        return active.simulation().buildings().find(id).orElseThrow(
                () -> new IllegalStateException("building " + id.value() + " disappeared"));
    }

    // ------------------------------------------------------------------------------------------
    // Test one: the whole construction, with the chunk never loaded
    // ------------------------------------------------------------------------------------------

    /**
     * Three in-game hours of construction in a chunk that is not loaded, and the chunk is still not
     * loaded at the end of it.
     */
    private static final class FinishesWhileUnloaded extends GameTestInstance {

        private static final MapCodec<FinishesWhileUnloaded> CODEC = RecordCodecBuilder.mapCodec(instance ->
                instance.group(TestData.CODEC.forGetter(FinishesWhileUnloaded::info))
                        .apply(instance, FinishesWhileUnloaded::new));

        private FinishesWhileUnloaded(TestData<Holder<TestEnvironmentDefinition<?>>> info) {
            super(info);
        }

        @Override
        public void run(GameTestHelper helper) {
            ServerLevel level = helper.getLevel();
            ServerSimulation active = active(helper);
            Building building = declareFarSite(helper, "GameTest Remote Constructia");
            BuildingId id = building.id();
            BlockPos firstCell = positionOf(building, BuildingBlueprint.cells(building.type()).get(0));

            assertTrue(!level.isLoaded(firstCell),
                    "the test needs a building in an unloaded chunk, but its chunk is already loaded");
            assertTrue(building.construction().work() == 0L,
                    "a declared building has had no work done on it yet");

            // Every construction pass checks that the chunk is still unloaded. If one had loaded it,
            // this fails at the moment it happened rather than at the end.
            int[] passes = {0};
            constructFully(helper, active, id, () -> {
                passes[0]++;
                assertTrue(!level.isLoaded(firstCell),
                        "construction pass " + passes[0] + " force-loaded the building's chunk");
                assertTrue(building(active, id).projection().claimedMask() == 0L,
                        "construction confirmed a projection cell, which would need the world to be read");
            });

            assertTrue(passes[0] == Construction.DEFAULT_REQUIRED_WORK,
                    "expected " + Construction.DEFAULT_REQUIRED_WORK + " hourly passes but ran " + passes[0]);
            Building finished = building(active, id);
            assertTrue(finished.construction().isComplete(), "the building is not finished");
            assertTrue(finished.projection().status() == BuildingProjection.Status.NOT_STARTED,
                    "finishing a construction must not start a projection on its own");

            // And asking for the projection there, in a chunk that is still not loaded, places
            // nothing and loads nothing.
            active.simulation().requestBuildingProjection(id);
            int placed = active.buildingProjector().projectCycle(active, level.getServer(), id);
            assertTrue(placed == 0, "a projection placed " + placed + " cells into an unloaded chunk");
            assertTrue(!level.isLoaded(firstCell),
                    "projecting a finished building in an unloaded chunk loaded it, which is a force-load");
            assertTrue(building(active, id).construction().isComplete(),
                    "a skipped projection must not undo the finished construction");
            helper.succeed();
        }

        @Override
        public MapCodec<FinishesWhileUnloaded> codec() {
            return CODEC;
        }

        @Override
        protected MutableComponent typeDescription() {
            return Component.literal("building construction finishes in an unloaded chunk");
        }
    }

    // ------------------------------------------------------------------------------------------
    // Test two: the transition, once somebody walks in
    // ------------------------------------------------------------------------------------------

    /**
     * The whole transition in one test: a projection requested before the building is finished, a
     * construction that finishes anyway, and a bounded catch-up the moment the chunk is loaded.
     */
    private static final class CatchesUpWhenLoaded extends GameTestInstance {

        private static final MapCodec<CatchesUpWhenLoaded> CODEC = RecordCodecBuilder.mapCodec(instance ->
                instance.group(TestData.CODEC.forGetter(CatchesUpWhenLoaded::info))
                        .apply(instance, CatchesUpWhenLoaded::new));

        private CatchesUpWhenLoaded(TestData<Holder<TestEnvironmentDefinition<?>>> info) {
            super(info);
        }

        @Override
        public void run(GameTestHelper helper) {
            ServerLevel level = helper.getLevel();
            ServerSimulation active = active(helper);
            Building building = declareFarSite(helper, "GameTest Latera Constructia");
            BuildingId id = building.id();
            List<BlueprintCell> cells = BuildingBlueprint.cells(building.type());
            BlockPos firstCell = positionOf(building, cells.get(0));

            // The request comes first, while there is still nothing to project. This is the case an
            // operator creates by asking for a building the moment it is declared.
            active.simulation().requestBuildingProjection(id);
            int tooEarly = active.buildingProjector().projectCycle(active, level.getServer(), id);
            assertTrue(tooEarly == 0,
                    "a projection placed " + tooEarly + " cells before the construction was finished");
            assertTrue(building(active, id).projection().status() == BuildingProjection.Status.IN_PROGRESS,
                    "the request should still be standing");

            constructFully(helper, active, id);
            assertTrue(!level.isLoaded(firstCell), "the chunk was loaded while the building was built");

            // Now a player walks in. This is the only place in the mod where a chunk is asked for on
            // purpose, and it is the test standing in for one: the assertion above has just
            // established that neither the simulation nor the projector ever asks.
            LevelChunk arrived = level.getChunkSource().getChunk(firstCell.getX() >> 4, firstCell.getZ() >> 4,
                    true);
            assertTrue(arrived != null && level.isLoaded(firstCell),
                    "the test failed to load the building's chunk");

            int placed = 0;
            int cycles = 0;
            while (!building(active, id).isComplete()) {
                int thisCycle = active.buildingProjector().projectCycle(active, level.getServer(), id);
                assertTrue(thisCycle <= BuildingProjection.MAX_CELLS_PER_CYCLE,
                        "a cycle placed " + thisCycle + " cells, over the budget of "
                                + BuildingProjection.MAX_CELLS_PER_CYCLE);
                placed += thisCycle;
                assertTrue(++cycles <= MAX_CYCLES, "the projection did not finish in " + MAX_CYCLES + " cycles");
            }
            assertTrue(placed == cells.size(),
                    "expected " + cells.size() + " placements onto an empty site, but made " + placed);
            for (BlueprintCell cell : cells) {
                assertHolds(level, building, cell);
            }

            // A finished projection does no meaningful work at all, however often it is polled.
            for (int cycle = 0; cycle < 3; cycle++) {
                assertTrue(active.buildingProjector().projectCycle(active, level.getServer(), id) == 0,
                        "a completed projection placed another block");
            }
            helper.succeed();
        }

        @Override
        public MapCodec<CatchesUpWhenLoaded> codec() {
            return CODEC;
        }

        @Override
        protected MutableComponent typeDescription() {
            return Component.literal("a finished building materializes once its chunk is loaded");
        }
    }

    // ------------------------------------------------------------------------------------------
    // Test three: the conflict policy is unchanged by the construction in front of it
    // ------------------------------------------------------------------------------------------

    /** A finished building that meets a player's block still stops, preserves it and reports it. */
    private static final class PreservesConflictAfterConstruction extends GameTestInstance {

        private static final MapCodec<PreservesConflictAfterConstruction> CODEC =
                RecordCodecBuilder.mapCodec(instance ->
                        instance.group(TestData.CODEC.forGetter(PreservesConflictAfterConstruction::info))
                                .apply(instance, PreservesConflictAfterConstruction::new));

        /** The cell the player has already built on, well inside the first batch of eight. */
        private static final int BLOCKED_CELL = 4;

        /** The cell left already correct, so there is some progress before the stop. */
        private static final int ALREADY_CORRECT = 0;

        private PreservesConflictAfterConstruction(TestData<Holder<TestEnvironmentDefinition<?>>> info) {
            super(info);
        }

        @Override
        public void run(GameTestHelper helper) {
            ServerLevel level = helper.getLevel();
            ServerSimulation active = active(helper);
            Building building = declareLocalSite(helper, "GameTest Conflictia Constructa");
            List<BlueprintCell> cells = BuildingBlueprint.cells(building.type());
            BuildingId id = building.id();

            constructFully(helper, active, id);

            BlockPos blockedAt = positionOf(building, cells.get(BLOCKED_CELL));
            level.setBlock(blockedAt, Blocks.DIRT.defaultBlockState(), 3);
            level.setBlock(positionOf(building, cells.get(ALREADY_CORRECT)),
                    BuildingBlocks.blockFor(cells.get(ALREADY_CORRECT).kind()).defaultBlockState(), 3);

            active.simulation().requestBuildingProjection(id);
            active.buildingProjector().projectCycle(active, level.getServer(), id);

            Building stopped = building(active, id);
            BuildingProjection.Conflict conflict = stopped.projection().conflict().orElseThrow(
                    () -> new IllegalStateException("a stopped projection must say why it stopped"));
            assertTrue(stopped.projection().status() == BuildingProjection.Status.CONFLICTED,
                    "the projection should have stopped on the player's block but is "
                            + stopped.projection().status().persistedId());
            assertTrue(conflict.x() == cells.get(BLOCKED_CELL).x() && conflict.y() == cells.get(BLOCKED_CELL).y()
                    && conflict.z() == cells.get(BLOCKED_CELL).z(),
                    "the conflict names the wrong cell: " + conflict);
            assertTrue(level.getBlockState(blockedAt).is(Blocks.DIRT), "the player's block was overwritten");
            assertTrue(stopped.construction().isComplete(),
                    "a projection conflict must not disturb a finished construction");
            assertTrue(stopped.projection().confirmedCount() == 1,
                    "only the already-correct cell should be confirmed, but "
                            + stopped.projection().confirmedCount() + " are");

            // Nothing after the conflict was built around it.
            for (int index = BLOCKED_CELL + 1; index < cells.size(); index++) {
                assertTrue(level.getBlockState(positionOf(building, cells.get(index))).isAir(),
                        "a stopped projection still built cell " + cells.get(index));
            }

            // Further cycles and further requests do not bulldoze anything: a stopped projection
            // stays stopped, and re-requesting resumes onto the same block.
            for (int cycle = 0; cycle < 3; cycle++) {
                active.buildingProjector().projectCycle(active, level.getServer(), id);
            }
            assertTrue(building(active, id).projection().status() == BuildingProjection.Status.CONFLICTED,
                    "a conflicted projection must stay stopped");
            active.simulation().requestBuildingProjection(id);
            active.buildingProjector().projectCycle(active, level.getServer(), id);
            assertTrue(level.getBlockState(blockedAt).is(Blocks.DIRT),
                    "resuming a projection bulldozed the player's block");
            assertTrue(building(active, id).projection().status() == BuildingProjection.Status.CONFLICTED,
                    "resuming onto an unchanged block should conflict again");
            helper.succeed();
        }

        @Override
        public MapCodec<PreservesConflictAfterConstruction> codec() {
            return CODEC;
        }

        @Override
        protected MutableComponent typeDescription() {
            return Component.literal("a finished building still preserves an unexpected block");
        }
    }
}
