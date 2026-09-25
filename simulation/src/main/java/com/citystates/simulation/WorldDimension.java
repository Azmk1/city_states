package com.citystates.simulation;

import java.util.Objects;
import java.util.regex.Pattern;

/**
 * A dimension a location can be in.
 *
 * <p>The simulation is Minecraft-free in its <i>types</i>, not in its world model: the world it
 * models is Minecraft's, so a dimension is identified by the game's namespaced id form
 * ({@code namespace:path}), exactly as {@link SimulationTime#TICKS_PER_DAY} mirrors the game's day
 * length. Keeping it as a plain identifier rather than an enum means datapack and modded dimensions
 * work without the core knowing anything about them.
 *
 * @param id a lowercase namespaced identifier, e.g. {@code minecraft:overworld}
 */
public record WorldDimension(String id) {

    // Declared before OVERWORLD on purpose: static fields initialise in declaration order, and the
    // constant below is validated by the same constructor every other instance goes through.
    private static final int MAX_ID_LENGTH = 128;
    private static final Pattern VALID_ID = Pattern.compile("[a-z0-9_.-]+:[a-z0-9_./-]+");

    /**
     * The overworld, which is also what a location without a recorded dimension means. See
     * {@code docs/adr/0005-dimension-aware-locations.md} for why the core owns this constant.
     */
    public static final WorldDimension OVERWORLD = new WorldDimension("minecraft:overworld");

    public WorldDimension {
        Objects.requireNonNull(id, "id");
        if (!VALID_ID.matcher(id).matches()) {
            throw new IllegalArgumentException(
                    "dimension id must be a lowercase namespace:path identifier but was '" + id + "'");
        }
        if (id.length() > MAX_ID_LENGTH) {
            throw new IllegalArgumentException(
                    "dimension id must be at most " + MAX_ID_LENGTH + " characters but was " + id.length());
        }
    }

    public static WorldDimension of(String id) {
        return new WorldDimension(id);
    }

    @Override
    public String toString() {
        return id;
    }
}
