package com.citystates.simulation.building;

/**
 * The core's own vocabulary for "what a cell holds", standing in for a Minecraft block without
 * being one.
 *
 * <p>The core has to be able to compare a cell it wants with a cell it found, and to decide whether
 * a difference is a conflict, without importing {@code net.minecraft}. So the model names a tiny
 * fixed set of outcomes rather than blocks:
 *
 * <ul>
 *   <li>{@link #AIR} — empty space, and the only thing a projection may overwrite.
 *   <li>{@link #STONE}, {@link #BRICKS} — the kinds the fixed blueprint actually places.
 *   <li>{@link #UNMANAGED} — a real block this projection does not place. The glue reports it for
 *       anything it does not recognise, which is what turns "a player built here" into a recorded
 *       conflict instead of a silent overwrite.
 * </ul>
 *
 * <p>Only {@link #isPlaceable()} kinds may appear in a blueprint, so a projection is structurally
 * incapable of being asked to remove a block or to write one it does not understand.
 */
public enum BlockKind {

    /** Empty space. Placeable by nobody: it is the baseline a fresh projection builds into. */
    AIR("air", false),

    /** The paving kind of the fixed blueprint. */
    STONE("stone", true),

    /** The corner-post kind of the fixed blueprint. */
    BRICKS("bricks", true),

    /** A block present in the world that this projection does not place; always a conflict. */
    UNMANAGED("unmanaged", false);

    private final String persistedId;
    private final boolean placeable;

    BlockKind(String persistedId, boolean placeable) {
        this.persistedId = persistedId;
        this.placeable = placeable;
    }

    /** The name written to and read from the save file. */
    public String persistedId() {
        return persistedId;
    }

    /** Whether a blueprint cell may ask for this kind. False for {@link #AIR} and {@link #UNMANAGED}. */
    public boolean isPlaceable() {
        return placeable;
    }

    /**
     * The kind with the given persisted name.
     *
     * @throws IllegalArgumentException if no such kind exists
     */
    public static BlockKind byPersistedId(String persistedId) {
        for (BlockKind kind : values()) {
            if (kind.persistedId.equals(persistedId)) {
                return kind;
            }
        }
        throw new IllegalArgumentException("unknown block kind: " + persistedId);
    }

    @Override
    public String toString() {
        return persistedId;
    }
}
