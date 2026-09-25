package com.citystates.simulation.data;

/**
 * The canonical names of every field in the persisted simulation data.
 *
 * <p>The on-disk vocabulary lives in the core even though the serialisation itself cannot: the glue
 * module owns the codec, but it builds it from these constants, so there is exactly one place that
 * decides what a field is called. Renaming a field is therefore a schema change that shows up in
 * review here.
 *
 * <p>These names are part of the permanent contract with every world that has ever been saved.
 * Renaming one requires a migration; see {@code docs/persistence.md}.
 */
public final class PersistedFields {

    /** Schema version of the whole document. Always the first field written. */
    public static final String DATA_VERSION = "data_version";

    /** The simulation clock. */
    public static final String TICK = "tick";

    /**
     * The world's random seed. Absent before schema 6, where it is read as
     * {@link SimulationData#DEFAULT_SEED}: see {@code docs/adr/0010-deterministic-randomness.md}.
     */
    public static final String SEED = "seed";

    /** The settlement list. */
    public static final String SETTLEMENTS = "settlements";

    /** The logical-person list. Absent before schema 7, where it meant no people existed. */
    public static final String PEOPLE = "people";

    /** Person id, nested inside each person record. */
    public static final String PERSON_ID = "id";

    /** Person display name. */
    public static final String PERSON_NAME = "name";

    /** The settlement a person belongs to. */
    public static final String PERSON_SETTLEMENT = "settlement";

    /** Logical life state, {@code alive} or {@code dead}. Absent before schema 8, meaning alive. */
    public static final String PERSON_LIFE_STATE = "life_state";

    /** Monotonic generation used to fence stale physical projections. */
    public static final String PERSON_PROJECTION_EPOCH = "projection_epoch";

    /** Whether the current projection generation is active. */
    public static final String PERSON_PROJECTION_ACTIVE = "projection_active";

    /** Settlement id. */
    public static final String SETTLEMENT_ID = "id";

    /** Settlement display name. */
    public static final String SETTLEMENT_NAME = "name";

    /** Simulation tick the settlement was founded at. */
    public static final String SETTLEMENT_FOUNDED_AT = "founded_at";

    /**
     * Dimension a settlement sits in. Absent in data written before schema 3, which is read as the
     * overworld: see {@code docs/adr/0005-dimension-aware-locations.md}.
     */
    public static final String SETTLEMENT_DIMENSION = "dimension";

    /**
     * Current population of a settlement. Absent before schema 4, where it is read as
     * {@link com.citystates.simulation.settlement.Settlement#INITIAL_POPULATION}: see
     * {@code docs/adr/0007-population.md}.
     */
    public static final String SETTLEMENT_POPULATION = "population";

    /**
     * How many people the settlement's conditions currently sustain. Absent before schema 5, where
     * it is read as the founding capacity: see {@code docs/adr/0009-subsistence-capacity.md}.
     */
    public static final String SETTLEMENT_SUBSISTENCE_CAPACITY = "subsistence_capacity";

    /** Settlement anchor X coordinate. */
    public static final String SETTLEMENT_X = "x";

    /** Settlement anchor Z coordinate. */
    public static final String SETTLEMENT_Z = "z";

    /** The ordered list of historical facts. Absent before schema 3. */
    public static final String HISTORY = "history";

    /** Discriminator for the closed set of historical fact types. */
    public static final String HISTORY_TYPE = "type";

    /** Simulation tick a historical fact became true at. */
    public static final String HISTORY_AT = "at";

    /**
     * The settlement a founding fact is about, as it was founded. A settled value rather than a
     * reference: history records what was true at the time, not what is true now.
     */
    public static final String HISTORY_SETTLEMENT = "settlement";

    /** The retained person snapshot carried by a death fact. */
    public static final String HISTORY_PERSON = "person";

    private PersistedFields() {
    }
}
