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

    /** Ordered parent ids; absent before schema 12, where it means no kinship was recorded. */
    public static final String PERSON_PARENTS = "parents";

    /** Canonical spouse id stored only on the lower-id endpoint; absent when there is no pair. */
    public static final String PERSON_SPOUSE = "spouse";

    /** Person's closed semantic-location discriminator. Added in schema 15. */
    public static final String PERSON_LOCATION = "location";

    /** Household id for an at-home person location; absent for at-settlement. */
    public static final String PERSON_LOCATION_HOUSEHOLD = "location_household";

    /**
     * Person's occupation kind. Added in schema 16; absent before it, which means unassigned.
     *
     * <p>Absence is the honest reading for an older person for the same reason an absent birth tick
     * is: the file cannot say whether they worked, and a person existing in a settlement with a
     * finished building is not evidence that they did. Nobody is given a job by an upgrade.
     */
    public static final String PERSON_OCCUPATION = "occupation";

    /**
     * The building a person's occupation is held at; absent when they have no workplace.
     *
     * <p>Not written for an unassigned person even by a future build: the value type refuses that
     * combination, so the field's absence is not merely the default.
     */
    public static final String PERSON_OCCUPATION_WORKPLACE = "occupation_workplace";

    /**
     * The simulation tick a person was born at; absent when the birth time is unknown.
     *
     * <p>Absence is not a default and cannot be filled in later. Every person that predates schema
     * 13 has no historically valid birth time, and there is nothing in such a file to recover one
     * from: assuming the world's start, a settlement's founding or the person's creation tick would
     * all be inventing history. A known birth is written as an explicit tick, and an unknown one is
     * written by omitting the field — see {@code docs/adr/0016-temporal-identity.md}.
     */
    public static final String PERSON_BIRTH_TICK = "birth_tick";

    /**
     * A person's coarse biological classification, by its persisted name; absent when it is unknown.
     *
     * <p>Added in schema 21. Absence is not a default and cannot be filled in later, for the same
     * reason an absent birth tick is not: every person that predates this field has no recorded
     * biology, and nothing in such a file can recover one. A household a person belongs to, a
     * spouse they hold, the slot they occupy in a parent list, a name and an occupation are all
     * evidence of who somebody is and of nothing about their body, and a model that guessed from
     * them would be inventing the one fact this field exists to keep honest. A known value is
     * written as its persisted name and an unknown one by omitting the field.
     *
     * @see com.citystates.simulation.person.BiologicalSex
     */
    public static final String PERSON_SEX = "sex";

    /** The logical-building list. Absent before schema 9, where it meant no buildings existed. */
    public static final String BUILDINGS = "buildings";

    /** Building id, nested inside each building record. */
    public static final String BUILDING_ID = "id";

    /** Which fixed blueprint the building projects, by its persisted name. */
    public static final String BUILDING_TYPE = "type";

    /** The settlement that owns the building. */
    public static final String BUILDING_SETTLEMENT = "settlement";

    /** The dimension the building's anchor is in. */
    public static final String BUILDING_DIMENSION = "dimension";

    /** Building anchor X coordinate. */
    public static final String BUILDING_X = "x";

    /** Building anchor Z coordinate. */
    public static final String BUILDING_Z = "z";

    /** World Y that the blueprint's local {@code y = 0} sits at. */
    public static final String BUILDING_BASE_Y = "base_y";

    /**
     * How much logical construction a building has had.
     *
     * <p>Absent before schema 10, where it is read as the required work — see
     * {@code docs/adr/0012-logical-construction.md} for why "finished" is the only reading that
     * keeps a schema 9 world loadable.
     */
    public static final String BUILDING_CONSTRUCTION_WORK = "construction_work";

    /**
     * How much logical construction a building needs before it may be projected.
     *
     * <p>Absent before schema 10, where it is read as
     * {@link com.citystates.simulation.building.Construction#DEFAULT_REQUIRED_WORK}. Persisted per
     * building rather than looked up from its type, so a building keeps the requirement it was
     * declared under.
     */
    public static final String BUILDING_CONSTRUCTION_REQUIRED = "construction_required";

    /** One bit per blueprint cell, set once the model has observed that cell holding its kind. */
    public static final String BUILDING_CLAIMED_MASK = "claimed_mask";

    /** Where the projection stands: not started, projecting, conflicted or complete. */
    public static final String BUILDING_STATUS = "status";

    /**
     * The single cell that paused a conflicted projection.
     *
     * <p>Absent whenever the projection is not conflicted. This is the whole of the divergence
     * record in V0: a projection holds at most one conflict, and the cell's offsets plus what was
     * found there are enough for an operator to see what happened and decide what to do.
     */
    public static final String BUILDING_CONFLICT = "conflict";

    /** Blueprint offset X of the conflicting cell. */
    public static final String BUILDING_CONFLICT_X = "x";

    /** Blueprint offset Y of the conflicting cell. */
    public static final String BUILDING_CONFLICT_Y = "y";

    /** Blueprint offset Z of the conflicting cell. */
    public static final String BUILDING_CONFLICT_Z = "z";

    /** The kind found in the conflicting cell, in the core's own vocabulary. */
    public static final String BUILDING_CONFLICT_KIND = "observed";

    /**
     * The logical-household list. Absent before schema 11, where it meant no households existed.
     *
     * <p>Absence can only ever have meant an empty list, so no household, no membership and no
     * residence is ever manufactured for a world that predates them.
     */
    public static final String HOUSEHOLDS = "households";

    /** Household id, nested inside each household record. */
    public static final String HOUSEHOLD_ID = "id";

    /** The settlement a household belongs to. */
    public static final String HOUSEHOLD_SETTLEMENT = "settlement";

    /**
     * The people in a household, in the order they joined.
     *
     * <p>A list rather than a set, because membership order is part of the household's identity:
     * two households with the same members in a different order are different records, and the
     * order is carried explicitly so it never comes from a hash map's iteration.
     */
    public static final String HOUSEHOLD_MEMBERS = "members";

    /**
     * The building a household lives in.
     *
     * <p>Absent whenever the household has no home. This is genuinely absent-or-present data rather
     * than a defaultable value: a household with no home is a complete, normal household, and
     * saying so by omitting the field is the honest encoding. A building id, never a position —
     * where the building stands is the building's own record.
     */
    public static final String HOUSEHOLD_HOME = "home";

    /**
     * What the household asked for on its most recently completed daily food allocation.
     *
     * <p>Absent whenever the household has never completed one — a household saved before food
     * security existed has no truthful observation of any day, and the current ledger cannot reveal
     * what happened yesterday. So the absence is the encoding, and it is genuinely absent-or-present
     * data: a household owing nothing is a complete, normal household, and saying so by omitting the
     * field is honest rather than writing a zero that would claim an observation nobody made.
     *
     * <p>Always paired with {@link #HOUSEHOLD_FOOD_ALLOCATED}; a file that has one without the other
     * is refused.
     */
    public static final String HOUSEHOLD_FOOD_DEMAND = "food_demand";

    /**
     * What the household received on its most recently completed daily food allocation.
     *
     * <p>Whole logical units, never more than the demand beside it. Paired with
     * {@link #HOUSEHOLD_FOOD_DEMAND} and absent with it.
     */
    public static final String HOUSEHOLD_FOOD_ALLOCATED = "food_allocated";

    /**
     * How many consecutive logical days the household's allocation has been below its demand.
     *
     * <p>Absent means none — zero is the only meaningful streak for a household that has never been
     * short, so this one is defaultable, unlike the pair above. The counter is what a later slice
     * would read; nothing reads it today, and a nonzero value changes nothing about any person.
     */
    public static final String HOUSEHOLD_FOOD_SHORTAGE_DAYS = "food_shortage_days";

    /**
     * Total modelled demand across the household's current consecutive shortage days.
     *
     * <p>Absent means the cumulative depth of the running shortage is <b>not known</b>, which is
     * either because no shortage is happening or because the household was saved before this state
     * existed and the earlier days were never recorded. {@link #HOUSEHOLD_FOOD_SHORTAGE_DAYS} is
     * what tells those two apart, and it is why this pair is optional rather than defaulted to zero:
     * a schema 19 household with a live streak knows it is short and does not know by how much, and
     * writing {@code 0} here would claim it was being fed nothing at all.
     *
     * <p>Added in schema 20. Never derived by multiplying the last day by the streak: a household's
     * demand changes as people are born and die, so that product would be a plausible-looking
     * number that no day ever recorded.
     *
     * <p>Always paired with {@link #HOUSEHOLD_FOOD_EPISODE_ALLOCATED}; a file with one without the
     * other is refused.
     */
    public static final String HOUSEHOLD_FOOD_EPISODE_DEMAND = "food_episode_demand";

    /**
     * Total allocated across the household's current consecutive shortage days.
     *
     * <p>Stored beside the episode's demand rather than as a shortfall of it, because the two
     * separate "how much did it ask for" from "how close did it get", and ten unmet units means
     * something quite different to a household of two than to a household of twenty.
     *
     * <p>Paired with {@link #HOUSEHOLD_FOOD_EPISODE_DEMAND} and absent with it.
     */
    public static final String HOUSEHOLD_FOOD_EPISODE_ALLOCATED = "food_episode_allocated";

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

    /**
     * What a settlement holds, as a list of quantities. Absent before schema 18, where it meant the
     * settlement held nothing.
     *
     * <p>A list of entries rather than a map because the on-disk order must not be load-bearing:
     * {@link com.citystates.simulation.resource.ResourceLedger#entries()} reports quantities in the
     * vocabulary's declaration order whatever order the file lists them in, so a file written in any
     * order reads back identically. It also means the encoding <i>can</i> carry a duplicate kind,
     * which the ledger refuses rather than resolves — see
     * {@code docs/adr/0022-resource-ledger.md}.
     */
    public static final String SETTLEMENT_RESOURCES = "resources";

    /** The resource kind of one stored quantity. */
    public static final String RESOURCE_KIND = "kind";

    /** The stored quantity, in integral logical units. */
    public static final String RESOURCE_QUANTITY = "quantity";

    /**
     * The pairs that have ended, in the order the ends were committed. Added in schema 24.
     *
     * <p>Absent before it, which can only ever have meant that no pair had ended <i>as far as the file
     * could say</i> — and schema 23 could not say it at all, because a canonical spouse link then meant
     * both "current pair" and "the only pair this person will ever have". A schema 23 link with a dead
     * endpoint is a pair that is over, and the migration that introduces this field is where it becomes
     * one of these records. See {@code docs/adr/0054-relationship-lifecycle.md}.
     */
    public static final String ENDED_PAIRS = "ended_pairs";

    /** The lower id of an ended pair, nested inside each record. */
    public static final String ENDED_PAIR_FIRST = "first";

    /** The higher id of an ended pair, nested inside each record. */
    public static final String ENDED_PAIR_SECOND = "second";

    /**
     * The tick an ended pair ended at, when the model witnessed it.
     *
     * <p>Absent means the model knows the pair is over and <b>does not know when it ended</b>, which is
     * the shape every migrated record has: a person carries no death tick, and the tick the death
     * happened at lives in the {@code PersonDied} fact rather than on the person. Writing a tick here
     * that the file never recorded — the current clock, the save's own timestamp, the younger partner's
     * adulthood — would be inventing the one fact this field exists to keep honest, so absent-or-present
     * is the encoding rather than a defaultable number.
     */
    public static final String ENDED_PAIR_ENDED_AT = "ended_at";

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

    /**
     * The retained person snapshot carried by a death or birth fact. A snapshot rather than a
     * reference, for the same reason a founding fact nests its settlement: history says what was
     * true when the fact happened. Absent from schema 3 to 7 founding-only history, which has no
     * person in it.
     */
    public static final String HISTORY_PERSON = "person";

    private PersistedFields() {
    }
}
