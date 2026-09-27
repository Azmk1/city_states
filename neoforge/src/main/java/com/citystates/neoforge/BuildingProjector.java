package com.citystates.neoforge;

import com.citystates.simulation.WorldDimension;
import com.citystates.simulation.WorldSimulation;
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
 *
 * <p>And there is a sixth rule, about shape rather than about limits: <b>one poll is one commit.</b>
 * A cycle over many buildings looks at the world for all of them first and hands the model every
 * building's observations in a single call ({@link Buildings#applyWorkBatch}), so the model rebuilds
 * its collections once per cycle instead of once per building. That is what makes a poll whose
 * buildings all have work cost what the work costs, rather than what the world costs.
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

    /**
     * One poll for every building that is currently projecting.
     *
     * <p>A gather and then one commit: every building with work left is collected first, and the
     * whole cycle is then decided in a single call into the model ({@link #projectBuildings}). That
     * is why this is not a loop over {@link #projectCycle}, and why the cost of a poll follows the
     * buildings that have work rather than the buildings in the world.
     */
    void tick(ServerSimulation active, MinecraftServer server) {
        Objects.requireNonNull(active, "active");
        Objects.requireNonNull(server, "server");
        if (!isProjectionTick(active.simulation().tickCount())) {
            return;
        }
        List<BuildingId> due = new ArrayList<>();
        for (Building building : active.simulation().buildings().all()) {
            if (building.projection().isProjecting() && building.construction().isComplete()) {
                due.add(building.id());
            }
        }
        projectBuildings(active, server, due);
    }

    /** Whether this tick is a projection tick. Visible for tests and diagnostics. */
    static boolean isProjectionTick(long tick) {
        return tick % INTERVAL_TICKS == 0L;
    }

    /**
     * Runs exactly one projection cycle for one building.
     *
     * <p>Separate from the poll so a command, a test or a diagnostic can advance a single building
     * without waiting for the cadence. It is the one-building case of the poll and shares its code
     * path, so it cannot drift from what the poll does.
     *
     * @return how many cells this cycle placed
     */
    int projectCycle(ServerSimulation active, MinecraftServer server, BuildingId id) {
        return projectBuildings(active, server, List.of(id));
    }

    /**
     * One cycle for each of the given buildings, observed together and committed together.
     *
     * <p>Two phases, and the split is the whole point. Phase one looks at the world: for each
     * building it asks the model for at most {@link BuildingProjection#MAX_CELLS_PER_CYCLE}
     * unconfirmed cells and reads them, reporting a cell in an unloaded chunk as unobservable rather
     * than loading it. Phase two hands every building's observations to the model in one call and
     * then writes the cells the model approved.
     *
     * <p>Nothing is written until every decision has been taken, so a cycle's placements happen
     * after most of its reads. No decision can depend on that: the model is given the only facts it
     * reads, and two buildings sharing a cell still converge, because a cell one of them fills is one
     * the other confirms on a later cycle. Writing as we read instead would be exactly the quadratic
     * shape this method exists to avoid.
     *
     * @return how many cells this cycle placed, in total
     */
    private int projectBuildings(ServerSimulation active, MinecraftServer server, List<BuildingId> ids) {
        Objects.requireNonNull(active, "active");
        Objects.requireNonNull(server, "server");
        if (ids.isEmpty()) {
            return 0;
        }
        WorldSimulation simulation = active.simulation();
        Buildings buildings = simulation.buildings();
        List<Gathered> gathered = new ArrayList<>(ids.size());
        for (BuildingId id : ids) {
            Building building = buildings.find(id).orElseThrow(
                    () -> new IllegalArgumentException("no building with id " + id.value()));
            if (!building.projection().isProjecting() || !building.construction().isComplete()) {
                // Either not asked for, or still being built. Both are answered here rather than by
                // touching a chunk, which is what keeps a requested-but-unfinished building free.
                continue;
            }
            ServerLevel level = levelFor(server, building.anchor().dimension());
            if (level == null) {
                // The dimension this building belongs to is not part of this server. Nothing to
                // project into, and nothing to force into existence.
                continue;
            }
            gathered.add(new Gathered(id, level, building.projection(), observe(simulation, level, building)));
        }
        if (gathered.isEmpty()) {
            return 0;
        }

        List<Buildings.ProjectionRequest> requests = new ArrayList<>(gathered.size());
        for (Gathered work : gathered) {
            requests.add(new Buildings.ProjectionRequest(work.id(), work.observations()));
        }
        List<Buildings.ProjectionStep> steps = simulation.applyBuildingWorkBatch(requests);

        int placed = 0;
        boolean changed = false;
        for (int index = 0; index < steps.size(); index++) {
            // Steps come back one per request, in request order, which is creation order here.
            Gathered work = gathered.get(index);
            Buildings.ProjectionStep step = steps.get(index);
            for (BlueprintCell cell : step.blocksToPlace()) {
                BlockPos position = BuildingBlocks.cellPosition(step.building().anchor(),
                        step.building().baseY(), cell);
                Block block = BuildingBlocks.blockFor(cell.kind());
                work.level().setBlock(position, block.defaultBlockState(), SET_BLOCK_FLAGS);
                placed++;
            }
            // Placements count even though they are confirmed later: the blocks exist. A step that
            // changed only the hidden state leaves the world alone, and it did change something.
            if (!step.blocksToPlace().isEmpty()
                    || !step.building().projection().equals(work.before())) {
                changed = true;
            }
        }

        // One write for the whole cycle, and none at all when nothing changed anywhere. A poll that
        // only re-reads a finished or unreachable city costs no save.
        if (changed) {
            active.requestSave();
        }
        return placed;
    }

    /**
     * What the world holds at each cell this cycle is allowed to look at.
     *
     * <p>{@link ServerLevel#isLoaded} is the whole of the chunk policy: it answers whether a chunk
     * is loaded and never loads one, and a cell it says no to is reported as unobserved so the model
     * skips it without claiming anything.
     */
    private static List<CellObservation> observe(WorldSimulation simulation, ServerLevel level,
            Building building) {
        List<CellObservation> observations = new ArrayList<>();
        for (Buildings.PendingCell pending : simulation.buildingWork(
                building.id(), BuildingProjection.MAX_CELLS_PER_CYCLE)) {
            BlockPos position = BuildingBlocks.cellPosition(building.anchor(), building.baseY(),
                    pending.cell());
            observations.add(level.isLoaded(position)
                    ? CellObservation.of(pending.index(),
                            BuildingBlocks.kindOf(level.getBlockState(position)))
                    : CellObservation.unavailable(pending.index()));
        }
        return observations;
    }

    /**
     * One building's gathered work for a cycle: what to decide about, where to write, and the
     * projection it had before any of it, so the cycle can tell whether it changed anything.
     */
    private record Gathered(BuildingId id, ServerLevel level, BuildingProjection before,
            List<CellObservation> observations) {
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
