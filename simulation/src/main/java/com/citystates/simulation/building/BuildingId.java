package com.citystates.simulation.building;

/**
 * The stable, permanent logical identity of a building.
 *
 * <p>Like {@link com.citystates.simulation.person.PersonId} and
 * {@link com.citystates.simulation.settlement.SettlementId}, this is a small deterministic number
 * allocated by the model in creation order. A chunk coordinate or a block state may be attached to
 * a projection, but neither is this identity and neither determines it: a building whose blocks
 * were never placed, or whose blocks were destroyed, keeps the same id.
 *
 * @param value the id value; always at least 1
 */
public record BuildingId(long value) {

    public BuildingId {
        if (value < 1L) {
            throw new IllegalArgumentException("building id must be >= 1 but was " + value);
        }
    }

    public static BuildingId of(long value) {
        return new BuildingId(value);
    }

    @Override
    public String toString() {
        return "BuildingId[" + value + "]";
    }
}
