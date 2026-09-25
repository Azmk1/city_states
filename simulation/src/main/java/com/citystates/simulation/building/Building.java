package com.citystates.simulation.building;

import com.citystates.simulation.WorldPosition;
import com.citystates.simulation.settlement.SettlementId;
import java.util.Objects;

/**
 * A persistent logical building.
 *
 * <p>A building is a fact about the world: this thing stands here, belongs to that settlement, and
 * is of that type. It exists from the moment the simulation declares it, whether or not any block
 * has ever been placed, and it keeps the same {@link BuildingId} for as long as the world does.
 * Nothing about it is derived from blocks or chunks — not its identity, not its existence, not its
 * ownership — so a building whose projection was never requested, was paused, or was destroyed by a
 * player is unchanged by any of that.
 *
 * <p>How far the building has got is two independent records, and keeping them apart is the point.
 * {@link Construction} is logical progress: it advances on simulated time alone and reaches
 * {@code complete} whether or not any chunk is loaded. {@link BuildingProjection} is physical
 * progress: it records which blueprint cells have been confirmed so a projection can be resumed and
 * finished, and it is the sole reason this record knows a blueprint exists at all. A building whose
 * construction is finished and whose projection has never been requested is a normal, persistable
 * state — the model's idea of a finished building with no blocks anywhere near it.
 *
 * <p>The order is enforced, not assumed. Construction completes first, and only then may a
 * projection confirm cells, so a building cannot be half built in the world and finished in the
 * model. Nothing in the world can get ahead of the model, because the model is the thing that says
 * what the world should be.
 *
 * <p>The anchor is a horizontal {@link WorldPosition} because that is what the model already means
 * by "where", and the building's base height is a separate explicit field rather than a third
 * coordinate on a type that deliberately has none. The blueprint's own offsets are added to these
 * two to reach a cell, and that addition happens in the glue, not here.
 *
 * @param id the stable logical identity
 * @param type which fixed blueprint this building projects
 * @param settlementId the settlement that owns it
 * @param anchor the horizontal anchor, in the dimension named by {@code anchor}
 * @param baseY the world Y that the blueprint's local {@code y = 0} sits at
 * @param construction how far the logical construction has got
 * @param projection how much of the physical projection has been confirmed
 */
public record Building(BuildingId id, BuildingType type, SettlementId settlementId, WorldPosition anchor,
        int baseY, Construction construction, BuildingProjection projection) {

    /**
     * Lowest buildable height, mirroring the vanilla build limit. A world-model bound rather than a
     * game API, in the same spirit as {@link WorldPosition#MAX_HORIZONTAL_COORDINATE}: it rejects a
     * nonsensical anchor at the boundary instead of letting it reach the world.
     */
    public static final int MIN_BASE_Y = -64;

    /** Highest buildable height, mirroring the vanilla build limit. */
    public static final int MAX_BASE_Y = 320;

    public Building {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(type, "type");
        Objects.requireNonNull(settlementId, "settlementId");
        Objects.requireNonNull(anchor, "anchor");
        Objects.requireNonNull(construction, "construction");
        Objects.requireNonNull(projection, "projection");

        int cellCount = BuildingBlueprint.cellCount(type);
        long full = BuildingBlueprint.fullMask(type);
        if ((projection.claimedMask() & ~full) != 0L) {
            throw new IllegalArgumentException("building " + id.value() + " of type " + type
                    + " confirms cells outside a " + cellCount + "-cell blueprint");
        }
        // Complete and "every cell confirmed" are the same statement, so a half-built projection
        // cannot be filed as done and a finished one cannot keep claiming to be in progress.
        if ((projection.claimedMask() == full) != projection.isComplete()) {
            throw new IllegalArgumentException("building " + id.value() + " reports "
                    + projection.status() + " with " + projection.confirmedCount() + " of "
                    + cellCount + " cells confirmed");
        }
        // The one ordering the two halves share. A projection may only confirm cells once
        // construction is finished, so a world claiming a fully projected building whose
        // construction is still running is a corrupt document rather than an odd one, and it is
        // refused here instead of being trusted on load.
        if (projection.isComplete() && !construction.isComplete()) {
            throw new IllegalArgumentException("building " + id.value() + " has a complete projection"
                    + " with " + construction.work() + " of " + construction.required()
                    + " units of construction done");
        }

        int lowest = baseY + BuildingBlueprint.minLocalY(type);
        int highest = baseY + BuildingBlueprint.maxLocalY(type);
        if (lowest < MIN_BASE_Y || highest > MAX_BASE_Y) {
            throw new IllegalArgumentException("building " + id.value() + " spans y " + lowest + ".."
                    + highest + ", outside the buildable range " + MIN_BASE_Y + ".." + MAX_BASE_Y);
        }
    }

    /** How many cells this building's blueprint has. */
    public int cellCount() {
        return BuildingBlueprint.cellCount(type);
    }

    /** Whether the physical projection has confirmed every cell. */
    public boolean isComplete() {
        return projection.isComplete();
    }

    /**
     * The same building with new construction progress.
     *
     * <p>Identity, ownership, type, anchor and projection are carried across untouched: construction
     * is logical work and has no business touching the physical side, and in particular cannot
     * confirm a cell or retract one.
     */
    public Building withConstruction(Construction newConstruction) {
        return new Building(id, type, settlementId, anchor, baseY,
                Objects.requireNonNull(newConstruction, "newConstruction"), projection);
    }

    /**
     * The same building with new projection progress.
     *
     * <p>Identity, ownership, type, anchor and construction are carried across untouched: progress
     * is the only thing a projection is allowed to change about a building, and a projection can
     * never move a building's construction.
     */
    public Building withProjection(BuildingProjection newProjection) {
        return new Building(id, type, settlementId, anchor, baseY, construction,
                Objects.requireNonNull(newProjection, "newProjection"));
    }
}
