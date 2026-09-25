package com.citystates.simulation.building;

import com.citystates.simulation.WorldPosition;
import com.citystates.simulation.settlement.SettlementId;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/**
 * The world's buildings: deterministic creation, lookup, enumeration, and the conservative
 * reconciliation rule that decides what a projection may do to a cell.
 *
 * <p>This is one concrete collection for one domain object, not a repository, an index or a
 * framework. Buildings are state, not systems: nothing here ticks. The ordered list is carried
 * explicitly and is never rebuilt from a hash map's value order, so a world's buildings are always
 * enumerated — and therefore always written to disk, and always polled — in creation order.
 *
 * <p><b>The order of the two halves.</b> Construction is logical and comes first: it advances on
 * simulated time and finishes whether or not anybody is looking at the chunk the building is in. A
 * projection is physical and comes second, and it may do nothing at all until construction is
 * complete. That is enforced here rather than trusted — {@link #pendingWork} and
 * {@link #applyWork} both refuse a building that is still being built — so a projection cannot be
 * hurried by asking more often, and the world can never get ahead of the model.
 *
 * <p><b>The reconciliation rule, in full.</b> For one unconfirmed cell, given what the world was
 * found to hold:
 *
 * <ul>
 *   <li>it already holds the desired kind — confirm the cell, write nothing;
 *   <li>it holds empty space — return a placement instruction and confirm nothing yet, so the
 *       confirmation is a fact about the world and not a promise about a write;
 *   <li>it could not be observed (unloaded chunk) — skip it entirely, claim nothing, ask for
 *       nothing;
 *   <li>it holds anything else — preserve it, record the conflict, and pause the whole building.
 * </ul>
 *
 * <p>There is no fifth case and no three-way merge, because a building's physical shape is fully
 * determined by its blueprint and there is no second writer with its own intent to reconcile
 * against. What the rule refuses to do is overwrite something it did not put there.
 *
 * <p><b>Not thread-safe</b>, like the rest of the simulation, and only ever called from the server
 * thread.
 */
public final class Buildings {

    private Map<BuildingId, Building> byId;
    private List<Building> ordered;
    private long nextId;

    private Buildings(Map<BuildingId, Building> byId, List<Building> ordered, long nextId) {
        this.byId = byId;
        this.ordered = ordered;
        this.nextId = nextId;
    }

    /** A world with no buildings yet. */
    public static Buildings empty() {
        return new Buildings(Map.of(), List.of(), 1L);
    }

    /**
     * Rebuilds buildings from persisted data — the load path.
     *
     * <p>Enumeration order is the given, persisted creation order, and duplicate ids are rejected
     * rather than silently shadowed, exactly as for settlements and people. The payload is already
     * migrated by the time this runs, so a building restored here has already had its version
     * stamped; nothing here invents a building for a world that had none.
     */
    public static Buildings restore(List<Building> buildings) {
        Objects.requireNonNull(buildings, "buildings");
        Map<BuildingId, Building> restoredById = new LinkedHashMap<>();
        List<Building> restoredInOrder = new ArrayList<>(buildings.size());
        long highestId = 0L;
        for (Building building : buildings) {
            Objects.requireNonNull(building, "building");
            Building previous = restoredById.putIfAbsent(building.id(), building);
            if (previous != null) {
                throw new IllegalArgumentException("duplicate building id: " + building.id()
                        + " (already held by a " + previous.type() + ")");
            }
            restoredInOrder.add(building);
            highestId = Math.max(highestId, building.id().value());
        }
        return new Buildings(immutableSnapshot(restoredById), List.copyOf(restoredInOrder), highestId + 1L);
    }

    /**
     * Declares one logical building, allocating its id.
     *
     * <p>No block is placed and no projection is started: the building exists, starts constructing,
     * and that is a complete, persistable fact on its own. Its construction needs
     * {@link Construction#DEFAULT_REQUIRED_WORK} units of work and no observation of anything, and
     * its physical projection is requested separately.
     */
    public Building create(BuildingType type, SettlementId settlementId, WorldPosition anchor, int baseY) {
        Objects.requireNonNull(type, "type");
        Objects.requireNonNull(settlementId, "settlementId");
        Objects.requireNonNull(anchor, "anchor");
        Building building = new Building(BuildingId.of(nextId), type, settlementId, anchor, baseY,
                Construction.starting(), BuildingProjection.notStarted());

        Map<BuildingId, Building> updatedById = new LinkedHashMap<>(byId);
        updatedById.put(building.id(), building);
        List<Building> updatedInOrder = new ArrayList<>(ordered.size() + 1);
        updatedInOrder.addAll(ordered);
        updatedInOrder.add(building);

        this.byId = immutableSnapshot(updatedById);
        this.ordered = List.copyOf(updatedInOrder);
        this.nextId = building.id().value() + 1L;
        return building;
    }

    public Optional<Building> find(BuildingId id) {
        Objects.requireNonNull(id, "id");
        return Optional.ofNullable(byId.get(id));
    }

    /** All buildings, in creation order. Immutable and safe to hold across later creations. */
    public List<Building> all() {
        return ordered;
    }

    /** The ids of all buildings, in creation order. */
    public List<BuildingId> ids() {
        List<BuildingId> ids = new ArrayList<>(ordered.size());
        for (Building building : ordered) {
            ids.add(building.id());
        }
        return List.copyOf(ids);
    }

    public int size() {
        return ordered.size();
    }

    public boolean isEmpty() {
        return ordered.isEmpty();
    }

    /**
     * Asks for this building's physical projection, or resumes one paused on a conflict.
     *
     * <p>Asking twice changes nothing the second time, and asking again after a conflict resumes
     * from the cells already confirmed instead of starting over.
     *
     * <p>The request is a standing intent, not a start signal: asking for a building that is still
     * constructing is accepted, and the projection simply has no work to do until the construction
     * is complete. That is what lets a projection be requested from a command or a script at the
     * moment a building is declared, and still begin by itself once the building is finished.
     */
    public Building requestProjection(BuildingId id) {
        Building building = require(id);
        return replace(building.withProjection(building.projection().requested()));
    }

    /**
     * Advances every unfinished building by one pass of work.
     *
     * <p>The whole of the construction rule, and the reason it can be proven without a game: nothing
     * here reads the world, asks whether a chunk is loaded, or looks at a block. A building that
     * has finished is left alone, so a world whose city is all built costs one linear scan of
     * already-allocated objects and no allocation of its own — and the same list instance it
     * returned last time, so a snapshot handed out earlier is still exactly what was saved.
     *
     * <p>One pass over both collections rather than a per-building update, because the alternative
     * is quadratic in the number of buildings and this is the one place a world's whole building
     * list is walked.
     *
     * @param workPerPass how much work this pass did for each unfinished building; must be positive
     * @return how many buildings were advanced
     */
    public int advanceConstruction(long workPerPass) {
        if (workPerPass < 1L) {
            throw new IllegalArgumentException("a construction pass must do work, but did " + workPerPass);
        }
        List<Building> updated = new ArrayList<>(ordered.size());
        Map<BuildingId, Building> updatedById = new LinkedHashMap<>(byId);
        int advanced = 0;
        for (Building building : ordered) {
            if (building.construction().isComplete()) {
                updated.add(building);
                continue;
            }
            Construction moved = building.construction().advanced(workPerPass);
            Building next = building.withConstruction(moved);
            updated.add(next);
            updatedById.put(next.id(), next);
            advanced++;
        }
        if (advanced == 0) {
            // Nothing to do: leave both collections exactly as they were, so a pass over a finished
            // city is not merely harmless but invisible.
            return 0;
        }
        this.byId = immutableSnapshot(updatedById);
        this.ordered = List.copyOf(updated);
        return advanced;
    }

    /**
     * The next batch of unconfirmed cells for this building, at most {@code budget} of them.
     *
     * <p>This is the whole of the per-cycle cost: confirmed cells are skipped without being
     * examined, so a projection resumes where it stopped and never rescans a finished structure.
     * A building that is not currently projecting returns nothing, so a paused or completed
     * building costs a status check and nothing else — and so does a building whose construction is
     * not finished yet, which is the case that lets a city be built with nobody anywhere near it.
     *
     * @param budget the most cells this cycle may look at; must be positive
     */
    public List<PendingCell> pendingWork(BuildingId id, int budget) {
        if (budget < 1) {
            throw new IllegalArgumentException("budget must be at least 1 but was " + budget);
        }
        Building building = require(id);
        if (!building.projection().isProjecting() || !building.construction().isComplete()) {
            return List.of();
        }
        List<BlueprintCell> cells = BuildingBlueprint.cells(building.type());
        List<PendingCell> work = new ArrayList<>(Math.min(budget, cells.size()));
        for (int index = 0; index < cells.size() && work.size() < budget; index++) {
            if (!building.projection().isClaimed(index)) {
                work.add(new PendingCell(index, cells.get(index)));
            }
        }
        return List.copyOf(work);
    }

    /**
     * Applies one cycle of observations and reports what, if anything, the caller should place.
     *
     * <p>The caller observes blocks; the model decides. That split is the point: the conservative
     * rule, the budget and the conflict policy are all testable with no game, and the glue cannot
     * reach a different conclusion by accident.
     *
     * <p>Observations for cells that are already confirmed are ignored rather than reapplied, which
     * is what makes repeating a cycle free of duplicate effects. Observations for cells outside the
     * blueprint are a caller bug and are rejected. Placing the returned cells is the caller's job,
     * and confirming them is not this method's: a cell is confirmed only once a later cycle
     * observes it holding what it wanted, so an interruption between the write and the confirmation
     * resumes safely instead of leaving a building that claims a block it never placed.
     *
     * <p>A building that is still constructing is refused the same way a paused one is, and for the
     * same reason: it is a no-op that returns the building untouched. Observations reaching here for
     * such a building are a caller's mistake, but the correction is to do nothing rather than to
     * build something early.
     */
    public ProjectionStep applyWork(BuildingId id, List<CellObservation> observations) {
        Objects.requireNonNull(observations, "observations");
        Building building = require(id);
        if (!building.projection().isProjecting() || !building.construction().isComplete()) {
            return new ProjectionStep(building, List.of());
        }

        List<BlueprintCell> cells = BuildingBlueprint.cells(building.type());
        BuildingProjection projection = building.projection();
        List<BlueprintCell> toPlace = new ArrayList<>();

        for (CellObservation observation : observations) {
            int index = observation.cellIndex();
            if (index >= cells.size()) {
                throw new IllegalArgumentException("building " + id.value() + " has " + cells.size()
                        + " cells but was observed at index " + index);
            }
            if (projection.isClaimed(index)) {
                continue;
            }
            if (!observation.isAvailable()) {
                // Not visible this cycle. Skipped without a claim, and without any request that
                // would load the chunk it is in.
                continue;
            }
            BlueprintCell cell = cells.get(index);
            BlockKind found = observation.observedBlock().orElseThrow();
            if (found == cell.kind()) {
                projection = projection.claiming(index);
            } else if (found == BlockKind.AIR) {
                toPlace.add(cell);
            } else {
                projection = projection.conflicting(new BuildingProjection.Conflict(
                        cell.x(), cell.y(), cell.z(), found));
                // Pause the whole building: the cells after this one wait rather than being built
                // around an unexplained block.
                break;
            }
        }

        if (projection.confirmedCount() == cells.size()) {
            projection = projection.completed(cells.size());
        }
        if (projection == building.projection() && toPlace.isEmpty()) {
            // Nothing changed, so the building is handed back untouched. A cycle that decides
            // nothing must not even look like a mutation, which is what makes a repeated or
            // unloaded poll free rather than merely harmless.
            return new ProjectionStep(building, List.of());
        }
        Building updated = building.withProjection(projection);
        return new ProjectionStep(replace(updated), toPlace);
    }

    /** One cell of a building's blueprint, with the index that identifies it in observations. */
    public record PendingCell(int index, BlueprintCell cell) {

        public PendingCell {
            Objects.requireNonNull(cell, "cell");
            if (index < 0) {
                throw new IllegalArgumentException("index must not be negative but was " + index);
            }
        }
    }

    /**
     * The result of one projection cycle: the building as the model now sees it, and the cells the
     * caller should now place. The two are returned together so a caller cannot apply one and
     * forget the other.
     */
    public record ProjectionStep(Building building, List<BlueprintCell> blocksToPlace) {

        public ProjectionStep {
            Objects.requireNonNull(building, "building");
            blocksToPlace = List.copyOf(blocksToPlace);
        }
    }

    /** Preserve insertion order in the lookup snapshot as well as in the enumeration. */
    private static Map<BuildingId, Building> immutableSnapshot(Map<BuildingId, Building> source) {
        return Collections.unmodifiableMap(new LinkedHashMap<>(source));
    }

    private Building require(BuildingId id) {
        return find(id).orElseThrow(() -> new IllegalArgumentException("no building with id " + id.value()));
    }

    private Building replace(Building building) {
        Map<BuildingId, Building> updatedById = new LinkedHashMap<>(byId);
        updatedById.put(building.id(), building);
        List<Building> updatedInOrder = new ArrayList<>(ordered.size());
        for (Building existing : ordered) {
            updatedInOrder.add(existing.id().equals(building.id()) ? building : existing);
        }
        this.byId = immutableSnapshot(updatedById);
        this.ordered = List.copyOf(updatedInOrder);
        return building;
    }
}
