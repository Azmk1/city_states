package com.citystates.neoforge;

import com.citystates.simulation.WorldDimension;
import com.citystates.simulation.building.BlueprintCell;
import com.citystates.simulation.building.Building;
import com.citystates.simulation.building.BuildingId;
import com.citystates.simulation.building.BuildingProjection;
import com.citystates.simulation.building.Buildings;
import com.citystates.simulation.building.CellObservation;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Block;

/**
 * The adapter that projects one logical building into Minecraft blocks.
 *
 * <p>This class is deliberately dumb. It reads blocks, hands the model a bounded batch of
 * observations, and writes the cells the model approved. It never decides what a cell should be,
 * never chooses to overwrite anything, and never advances the building's own state: every decision
 * belongs to {@link Buildings}, where it is testable without a game.
 *
 * <p>Five rules keep the physical work honest, and each is a reason this cannot become a tick
 * spike or a source of silent destruction:
 *
 * <ol>
 *   <li><b>Never before the building is finished.</b> A building whose logical construction is
 *       incomplete is skipped, here and again inside the model. The world can lag the model by as
 *       long as it likes, but it can never get ahead of it.
 *   <li><b>Bounded.</b> One cycle asks the model for at most
 *       {@link BuildingProjection#MAX_CELLS_PER_CYCLE} cells, and runs on a
 *       {@link #INTERVAL_TICKS}-tick cadence. A building is never more expensive than that budget,
 *       however large the world or however many buildings exist.
 *   <li><b>No force-loading.</b> A cell is observed only if {@link ServerLevel#isLoaded} says its
 *       chunk already is. An unobservable cell is reported as such and skipped, so an unbuilt
 *       building in a far chunk costs one status check and never pulls the chunk in. This is also
 *       the whole of the relevance poll: no index of players, tickets or spawn chunks is consulted,
 *       because "is this chunk loaded right now" already answers the only question that matters.
 *   <li><b>Additive.</b> Only cells the model returned are written, and the model returns a cell
 *       only when the world was empty where it wanted something. Nothing here can remove a block.
 *   <li><b>Bounded by the model, resumable by construction.</b> Confirmed cells are never
 *       re-observed, so an interrupted projection continues where it stopped rather than starting
 *       again, and a finished one costs nothing.
 * </ol>
 *
 * <p>Buildings are visited in creation order, which is the order the simulation enumerates them, so
 * the order physical work happens in is deterministic and does not depend on any map iteration.
 */
final class BuildingProjector {

    /**
     * One projection cycle every second, matching the player-interest poll.
     *
     * <p>A building is a fixed, tiny structure, so there is nothing to gain from projecting it
     * faster and a whole second of latency on a debug projection is not worth a per-tick scan.
     */
    static final int INTERVAL_TICKS = 20;

    /**
     * Flag passed to {@link ServerLevel#setBlock} so the change reaches clients.
     *
     * <p>{@code 2} is "send to clients" without the neighbour-update flag, which is the right choice
     * for a projection the server owns outright and does not need lighting or shape updates from.
     */
    private static final int SET_BLOCK_FLAGS = 2;

    /** One poll for every building that is currently projecting. */
    void tick(ServerSimulation active, MinecraftServer server) {
        Objects.requireNonNull(active, "active");
        Objects.requireNonNull(server, "server");
        if (!isProjectionTick(active.simulation().tickCount())) {
            return;
        }
        for (Building building : active.simulation().buildings().all()) {
            if (building.projection().isProjecting() && building.construction().isComplete()) {
                projectCycle(active, server, building.id());
            }
        }
    }

    /** Whether this tick is a projection tick. Visible for tests and diagnostics. */
    static boolean isProjectionTick(long tick) {
        return tick % INTERVAL_TICKS == 0L;
    }

    /**
     * Runs exactly one projection cycle for one building.
     *
     * <p>Separate from the poll so a command, a test or a diagnostic can advance a single building
     * without waiting for the cadence.
     *
     * @return how many cells this cycle placed
     */
    int projectCycle(ServerSimulation active, MinecraftServer server, BuildingId id) {
        Building building = active.simulation().buildings().find(id).orElseThrow(
                () -> new IllegalArgumentException("no building with id " + id.value()));
        if (!building.projection().isProjecting() || !building.construction().isComplete()) {
            // Either not asked for, or still being built. Both are answered here rather than by
            // touching a chunk, which is what keeps a requested-but-unfinished building free.
            return 0;
        }
        ServerLevel level = levelFor(server, building.anchor().dimension());
        if (level == null) {
            // The dimension this building belongs to is not part of this server. Nothing to
            // project into, and nothing to force into existence.
            return 0;
        }

        List<CellObservation> observations = new ArrayList<>();
        for (Buildings.PendingCell pending : active.simulation().buildingWork(
                id, BuildingProjection.MAX_CELLS_PER_CYCLE)) {
            BlockPos position = BuildingBlocks.cellPosition(building.anchor(), building.baseY(),
                    pending.cell());
            observations.add(level.isLoaded(position)
                    ? CellObservation.of(pending.index(),
                            BuildingBlocks.kindOf(level.getBlockState(position)))
                    : CellObservation.unavailable(pending.index()));
        }

        Buildings.ProjectionStep step = active.simulation().applyBuildingWork(id, observations);
        for (BlueprintCell cell : step.blocksToPlace()) {
            BlockPos position = BuildingBlocks.cellPosition(building.anchor(), building.baseY(), cell);
            Block block = BuildingBlocks.blockFor(cell.kind());
            level.setBlock(position, block.defaultBlockState(), SET_BLOCK_FLAGS);
        }

        // Save only when the world of the simulation actually changed, so an idle poll costs no
        // write at all. Placements count even though they are confirmed later: the blocks exist.
        if (!step.blocksToPlace().isEmpty()
                || !step.building().projection().equals(building.projection())) {
            active.save();
        }
        return step.blocksToPlace().size();
    }

    /**
     * The level a dimension id names on this server, or {@code null} if it has none.
     *
     * <p>A three-entry linear scan rather than a registry lookup: there are three levels, and this
     * keeps the adapter free of the resource-key plumbing that a lookup would need.
     */
    private static ServerLevel levelFor(MinecraftServer server, WorldDimension dimension) {
        for (ServerLevel level : server.getAllLevels()) {
            if (level.dimension().identifier().toString().equals(dimension.id())) {
                return level;
            }
        }
        return null;
    }
}
