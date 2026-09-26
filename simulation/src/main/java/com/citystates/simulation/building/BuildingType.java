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
     *
     * <p>It is also, in V0, the only structure a household can be given as a home, because it is the
     * only structure that exists.
     */
    HALL("hall", true);

    private final String persistedId;
    private final boolean mayServeAsHome;

    BuildingType(String persistedId, boolean mayServeAsHome) {
        this.persistedId = persistedId;
        this.mayServeAsHome = mayServeAsHome;
    }

    /**
     * Whether a household may live in this kind of building.
     *
     * <p>This is V0's whole answer to "what is a house", and it is deliberately a property of the
     * type rather than a use taxonomy: there is one kind of structure the model can declare, and
     * whether a household can live in it is the smallest question that has to have an answer for
     * residence to mean anything at all. The yes is a placeholder for a distinction nobody has
     * earned yet — a household's home is a proof that the relationship can be modelled, not a claim
     * about what a hall is for — and it is a named property rather than an absent check so that the
     * first non-residential type has one obvious place to say so. See
     * {@code docs/adr/0014-households.md}.
     */
    public boolean mayServeAsHome() {
        return mayServeAsHome;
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
