package com.citystates.simulation.building;

import com.citystates.simulation.WorldPosition;
import com.citystates.simulation.settlement.SettlementId;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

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
 * <p><b>One cycle, one rebuild.</b> The rule is decided per building and committed per cycle.
 * {@link #applyWorkBatch} takes every building's observations for one poll, decides each of them
 * with the rule above, and replaces both immutable snapshots <i>once</i>. That is what keeps the
 * cost of a poll proportional to the buildings that have work rather than to the buildings that
 * exist: applying them one at a time copies the whole world once per building, which is quadratic
 * and was measured to be, at ten thousand projecting buildings, fifteen seconds per poll. The two
 * entry points share one decision function, so a single building still behaves exactly as it did
 * before there was a batch.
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
     *
     * <p>This is the one-building case of {@link #applyWorkBatch} and shares its decision code, so a
     * caller with a single building to look at gets exactly the behaviour it always had. Prefer the
     * batch as soon as a cycle covers more than one building.
     */
    public ProjectionStep applyWork(BuildingId id, List<CellObservation> observations) {
        Objects.requireNonNull(observations, "observations");
        Building building = require(id);
        Decision decision = decide(building, observations);
        if (!decision.changed()) {
            return new ProjectionStep(building, List.of());
        }
        Building updated = building.withProjection(decision.projection());
        replaceAll(List.of(updated));
        return new ProjectionStep(updated, decision.toPlace());
    }

    /**
     * Applies one cycle of observations for several buildings at once, committing them together.
     *
     * <p>The rule, the gates and the per-building budget are exactly those of
     * {@link #applyWork}: every request is decided independently, against the building it names, and
     * a batch decides nothing that a sequence of single calls would not have decided. What differs
     * is the commit. Both immutable snapshots are replaced once for the whole batch rather than once
     * per building, so a cycle that touches n buildings costs O(n) instead of O(n squared) — and
     * nothing ever observes a half-applied batch, because the commit happens after every decision
     * has been taken.
     *
     * <p>A batch is a set of buildings, not a set of cells: each request pairs one building with
     * the observations taken from it, because an index only means something against the blueprint
     * it was read from. The same building twice in one batch is rejected rather than merged — the
     * second request would be decided against a state the first had already replaced, which is a
     * caller bug, not a case to guess at.
     *
     * <p>Order is explicit and does not reach the outcome. Steps come back in request order, and
     * the world's buildings after the commit are in creation order regardless, because the commit
     * walks the existing list and substitutes by id instead of rebuilding from the requests. So a
     * caller that gathers its observations in any order — a scan, a map, a set — leaves the world in
     * exactly the same state, and a batch applied twice in different orders is the same world twice.
     *
     * @param requests one entry per building to decide, each with that building's observations
     * @return one step per request, in request order
     */
    public List<ProjectionStep> applyWorkBatch(List<ProjectionRequest> requests) {
        Objects.requireNonNull(requests, "requests");
        if (requests.isEmpty()) {
            return List.of();
        }
        Set<BuildingId> seen = new HashSet<>(requests.size() * 2);
        List<ProjectionStep> steps = new ArrayList<>(requests.size());
        List<Building> replacements = new ArrayList<>();
        for (ProjectionRequest request : requests) {
            Objects.requireNonNull(request, "request");
            if (!seen.add(request.id())) {
                throw new IllegalArgumentException("building " + request.id().value()
                        + " appears twice in one batch");
            }
            Building building = require(request.id());
            Decision decision = decide(building, request.observations());
            if (!decision.changed()) {
                steps.add(new ProjectionStep(building, List.of()));
                continue;
            }
            Building updated = building.withProjection(decision.projection());
            replacements.add(updated);
            steps.add(new ProjectionStep(updated, decision.toPlace()));
        }
        // The one commit. A batch that decided nothing does not even do this, so a poll over a city
        // that is finished, paused or unloaded costs no rebuild at all.
        replaceAll(replacements);
        return List.copyOf(steps);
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

    /**
     * One building's observations for one cycle, as a caller gathered them.
     *
     * <p>An id together with the observations taken from that building, because an observation's
     * index is only meaningful against the blueprint it was read from. Pairing them here is what
     * keeps a batch a list of independent per-building decisions rather than a set of cells the
     * collection would have to untangle.
     */
    public record ProjectionRequest(BuildingId id, List<CellObservation> observations) {

        public ProjectionRequest {
            Objects.requireNonNull(id, "id");
            Objects.requireNonNull(observations, "observations");
            observations = List.copyOf(observations);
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
        replaceAll(List.of(building));
        return building;
    }

    /**
     * Commits any number of already-decided buildings, rebuilding both snapshots exactly once.
     *
     * <p>The only place a building is ever replaced, so the invariants live in one place: the lookup
     * snapshot keeps its insertion order, the creation-ordered list keeps its order and keeps the
     * same instance for every building that did not change, and an id that is not in the world is
     * rejected rather than quietly inserted. Committing per building instead of per batch is the
     * quadratic behaviour this exists to avoid; committing nothing is nothing at all.
     */
    private void replaceAll(List<Building> replacements) {
        if (replacements.isEmpty()) {
            return;
        }
        Map<BuildingId, Building> updatedById = new LinkedHashMap<>(byId);
        for (Building replacement : replacements) {
            if (!updatedById.containsKey(replacement.id())) {
                throw new IllegalArgumentException("no building with id " + replacement.id().value());
            }
            updatedById.put(replacement.id(), replacement);
        }
        List<Building> updatedInOrder = new ArrayList<>(ordered.size());
        for (Building existing : ordered) {
            // The snapshot and the list hold the same instances -- an invariant from empty()
            // through restore() and create() -- so a different instance in the map is precisely
            // "this building was decided this cycle". Untouched buildings are carried over as the
            // very same objects, and they stay in creation order.
            Building candidate = updatedById.get(existing.id());
            updatedInOrder.add(candidate == existing ? existing : candidate);
        }
        this.byId = immutableSnapshot(updatedById);
        this.ordered = List.copyOf(updatedInOrder);
    }

    /**
     * The decision for one building: its projection after one cycle, what to place, and whether
     * anything happened.
     *
     * <p>Separated from committing it so a whole cycle can be decided first and written once. The
     * decision reads only the building and its own observations, so it does not matter whether it is
     * taken alone or in a batch of thousands — which is what makes the batch's result identical to
     * applying each request on its own.
     *
     * <p>{@code changed} false means the caller is handed the same building instance back and
     * nothing is rebuilt: the common outcome for an unloaded, paused, finished or already-confirmed
     * building, and the reason those cost a decision and nothing else.
     */
    private static Decision decide(Building building, List<CellObservation> observations) {
        if (!building.projection().isProjecting() || !building.construction().isComplete()) {
            return new Decision(building.projection(), List.of(), false);
        }

        List<BlueprintCell> cells = BuildingBlueprint.cells(building.type());
        BuildingProjection projection = building.projection();
        List<BlueprintCell> toPlace = new ArrayList<>();

        for (CellObservation observation : observations) {
            int index = observation.cellIndex();
            if (index >= cells.size()) {
                throw new IllegalArgumentException("building " + building.id().value() + " has "
                        + cells.size() + " cells but was observed at index " + index);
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
            return new Decision(building.projection(), List.of(), false);
        }
        return new Decision(projection, toPlace, true);
    }

    /** One building's share of a cycle, decided but not yet committed. */
    private record Decision(BuildingProjection projection, List<BlueprintCell> toPlace, boolean changed) {
    }
}
