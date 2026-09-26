package com.citystates.simulation.household;

/**
 * The stable, permanent logical identity of a household.
 *
 * <p>Like {@link com.citystates.simulation.settlement.SettlementId} and
 * {@link com.citystates.simulation.person.PersonId}, this is a small deterministic number allocated
 * by the model in creation order. Nothing about a household's identity comes from the people in it,
 * the building it lives in, a chunk or an entity — a household keeps its id for the life of the
 * world, and which people and which building it holds may change around it.
 *
 * @param value the id value; always at least 1
 */
public record HouseholdId(long value) {

    public HouseholdId {
        if (value < 1L) {
            throw new IllegalArgumentException("household id must be >= 1 but was " + value);
        }
    }

    public static HouseholdId of(long value) {
        return new HouseholdId(value);
    }

    @Override
    public String toString() {
        return "HouseholdId[" + value + "]";
    }
}
