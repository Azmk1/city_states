package com.citystates.simulation.person;

/**
 * The stable, permanent logical identity of a person.
 *
 * <p>Like {@link com.citystates.simulation.settlement.SettlementId}, this is a small deterministic
 * number allocated by the model in creation order. A Minecraft entity UUID may be attached to a
 * projection, but it is never this identity and never determines it.
 *
 * @param value the id value; always at least 1
 */
public record PersonId(long value) {

    public PersonId {
        if (value < 1L) {
            throw new IllegalArgumentException("person id must be >= 1 but was " + value);
        }
    }

    public static PersonId of(long value) {
        return new PersonId(value);
    }

    @Override
    public String toString() {
        return "PersonId[" + value + "]";
    }
}
