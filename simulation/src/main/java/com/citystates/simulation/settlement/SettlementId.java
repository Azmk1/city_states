package com.citystates.simulation.settlement;

/**
 * The stable, permanent identity of a settlement.
 *
 * <p>Identity is a monotonically allocated number rather than a random identifier, because a
 * deterministic simulation is one we can reproduce, diff and test:
 *
 * <ul>
 *   <li>no {@code Random}, no {@code UUID.randomUUID()}, no wall clock — the same sequence of
 *       settlements in the same order always produces the same ids, in tests and in the game;
 *   <li>ids are small, readable in logs and compact on disk;
 *   <li>nothing here is a security boundary, so unpredictability buys nothing.
 * </ul>
 *
 * <p>Allocation is {@link Settlements}' job; this type only guarantees that an id is positive.
 * Ids are stable for the lifetime of the settlement and must never be reused.
 *
 * @param value the id value; always at least 1
 */
public record SettlementId(long value) {

    public SettlementId {
        if (value < 1L) {
            throw new IllegalArgumentException("settlement id must be >= 1 but was " + value);
        }
    }

    public static SettlementId of(long value) {
        return new SettlementId(value);
    }

    @Override
    public String toString() {
        return "SettlementId[" + value + "]";
    }
}
