package com.citystates.simulation.building;

/**
 * The kinds of building the model knows how to declare.
 *
 * <p>There is exactly one, and that is a deliberate scope decision rather than a placeholder. The
 * slice this belongs to proves that a logical building can exist with no physical blocks at all and
 * can be projected into them in bounded, resumable, conservative work. Procedural architecture,
 * variants, upgrades and city generation are all absent, and a second constant here would be a
 * second shape whose rules nobody has earned yet. The name is persisted, so renaming one is a
 * schema change.
 */
public enum BuildingType {

    /**
     * A three-by-three stone pad with four brick corner posts standing two blocks high — the one
     * fixed blueprint this slice projects. It is small on purpose: the thing being proven is the
     * projection lifecycle, not architecture, and a structure small enough to read in full is one
     * whose reconciliation can be checked by hand.
     */
    HALL("hall");

    private final String persistedId;

    BuildingType(String persistedId) {
        this.persistedId = persistedId;
    }

    /** The name written to and read from the save file. Stable; see {@code docs/PERSISTENCE.md}. */
    public String persistedId() {
        return persistedId;
    }

    /**
     * The type with the given persisted name.
     *
     * @throws IllegalArgumentException if no such type exists, so an unknown name in a save file is
     *     rejected as unreadable rather than silently becoming a different building
     */
    public static BuildingType byPersistedId(String persistedId) {
        for (BuildingType type : values()) {
            if (type.persistedId.equals(persistedId)) {
                return type;
            }
        }
        throw new IllegalArgumentException("unknown building type: " + persistedId);
    }

    @Override
    public String toString() {
        return persistedId;
    }
}
