package com.citystates.simulation;

import java.util.Objects;

/**
 * A logical location in the world: a dimension and block coordinates on its horizontal plane.
 *
 * <p>Deliberately not a Minecraft {@code BlockPos} or {@code GlobalPos}. The simulation needs to say
 * <i>where</i> a thing is without importing the game's coordinate types, and it needs a location that
 * survives serialisation and refactoring. Height is still not modelled: nothing the simulation does
 * yet cares about Y, and guessing at what it would mean (surface? ground level? a bounding box?) would
 * be modelling ahead of the design.
 *
 * @param dimension the dimension the coordinates are in
 * @param x block coordinate along X
 * @param z block coordinate along Z
 */
public record WorldPosition(WorldDimension dimension, int x, int z) {

    /**
     * The furthest coordinate a world can meaningfully contain, mirroring the vanilla world border
     * limit. This is a world-model bound, not a game API: it exists so that absurd or corrupt
     * coordinates are rejected at the boundary rather than propagated into the model.
     */
    public static final int MAX_HORIZONTAL_COORDINATE = 30_000_000;

    public WorldPosition {
        Objects.requireNonNull(dimension, "dimension");
        if (Math.abs(x) > MAX_HORIZONTAL_COORDINATE) {
            throw new IllegalArgumentException("x is outside the world: " + x);
        }
        if (Math.abs(z) > MAX_HORIZONTAL_COORDINATE) {
            throw new IllegalArgumentException("z is outside the world: " + z);
        }
    }

    public static WorldPosition of(WorldDimension dimension, int x, int z) {
        return new WorldPosition(dimension, x, z);
    }

    /**
     * A location in the overworld. Convenience for the overwhelmingly common case, not a default:
     * nothing reads a missing dimension as the overworld except the persistence layer, and only for
     * data written before dimensions existed.
     */
    public static WorldPosition overworld(int x, int z) {
        return new WorldPosition(WorldDimension.OVERWORLD, x, z);
    }
}
