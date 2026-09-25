package com.citystates.simulation.person;

import com.citystates.simulation.settlement.SettlementId;
import java.util.Objects;

/**
 * A persistent person in the abstract simulation.
 *
 * <p>A person is authoritative logical state. It exists with or without a physical entity, and no
 * entity UUID is part of this record. The projection fields are the smallest state needed to fence
 * physical projections: each materialization receives a new non-negative epoch, and only that exact
 * epoch is current while {@code projectionActive} is true.
 *
 * <p>There is deliberately no age, family, job, inventory, schedule, dialogue, AI or death state
 * in V0. None is needed to prove that one logical person can leave and re-enter the physical world.
 *
 * @param id stable logical identity
 * @param name display name; stripped on construction
 * @param settlementId the settlement this person belongs to
 * @param projectionEpoch monotonically increasing projection generation; zero before first use
 * @param projectionActive whether the current projection generation may be materialized
 */
public record Person(
        PersonId id, String name, SettlementId settlementId, long projectionEpoch, boolean projectionActive) {

    /** Longest accepted name, before stripping. */
    public static final int MAX_NAME_LENGTH = 64;

    public Person {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(settlementId, "settlementId");
        name = validateName(name);
        if (projectionEpoch < 0L) {
            throw new IllegalArgumentException("projection epoch must not be negative but was " + projectionEpoch);
        }
        if (projectionActive && projectionEpoch == 0L) {
            throw new IllegalArgumentException("an active projection must have a positive epoch");
        }
    }

    /** Starts a new projection generation. Package-private; only {@link Persons} exposes the operation. */
    Person beginMaterialization() {
        if (projectionEpoch == Long.MAX_VALUE) {
            throw new IllegalStateException("projection epoch exhausted for person " + id);
        }
        return new Person(id, name, settlementId, projectionEpoch + 1L, true);
    }

    /** Invalidates the current physical generation without changing the logical person. */
    Person endMaterialization() {
        return projectionActive ? new Person(id, name, settlementId, projectionEpoch, false) : this;
    }

    /**
     * Whether physical metadata for {@code candidateEpoch} may represent this person's one current
     * projection. The adapter uses this only to accept or discard a projection; entity state is
     * never written back into the person.
     */
    public boolean acceptsProjection(long candidateEpoch) {
        return projectionActive && projectionEpoch == candidateEpoch;
    }

    private static String validateName(String name) {
        Objects.requireNonNull(name, "name");
        String stripped = name.strip();
        if (stripped.isEmpty()) {
            throw new IllegalArgumentException("person name must not be blank");
        }
        if (stripped.length() > MAX_NAME_LENGTH) {
            throw new IllegalArgumentException(
                    "person name must be at most " + MAX_NAME_LENGTH + " characters but was " + stripped.length());
        }
        if (stripped.chars().anyMatch(Character::isISOControl)) {
            throw new IllegalArgumentException("person name must not contain control characters");
        }
        return stripped;
    }
}
