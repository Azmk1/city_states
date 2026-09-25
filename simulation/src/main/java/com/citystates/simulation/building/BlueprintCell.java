package com.citystates.simulation.building;

import java.util.Objects;

/**
 * One cell of a building's fixed blueprint: an offset from the building's anchor and the kind that
 * cell should eventually hold.
 *
 * <p>Offsets are local and non-negative, because the blueprint is a shape and the anchor is where
 * the shape sits. Nothing here is a world coordinate, so a cell is not a location and cannot be
 * mistaken for persisted state: the blueprint is code, not data, and no cell is ever written to a
 * save file.
 *
 * <p>A cell may only name a {@linkplain BlockKind#isPlaceable() placeable} kind. That is what makes
 * the projection additive by construction — there is no way to express "this cell must be empty"
 * or "this cell must be something else", so a projection can never be asked to remove a block.
 *
 * @param x offset along X from the anchor
 * @param y offset along Y from the building's base
 * @param z offset along Z from the anchor
 * @param kind the kind this cell should hold once the projection is complete
 */
public record BlueprintCell(int x, int y, int z, BlockKind kind) {

    public BlueprintCell {
        Objects.requireNonNull(kind, "kind");
        if (!kind.isPlaceable()) {
            throw new IllegalArgumentException("a blueprint cell must name a placeable kind but was " + kind);
        }
    }

    @Override
    public String toString() {
        return "(" + x + "," + y + "," + z + ") " + kind;
    }
}
