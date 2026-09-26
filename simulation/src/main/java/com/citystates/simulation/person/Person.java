package com.citystates.simulation.person;

import com.citystates.simulation.settlement.SettlementId;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * A persistent person in the abstract simulation.
 *
 * <p>A person is authoritative logical state. It exists with or without a physical entity, and no
 * entity UUID is part of this record. The projection fields are the smallest state needed to fence
 * physical projections: each materialization receives a new non-negative epoch, and only that exact
 * epoch is current while {@code projectionActive} is true.
 *
 * <p>Kinship is also logical state: a person carries up to two parent ids in assignment order, and
 * only the lower-id endpoint carries a spouse id. {@link Persons#spouseOf(PersonId)} derives the
 * same spouse from either endpoint. Neither relation depends on life state, household membership,
 * a physical entity or a location.
 *
 * <p>The only life state is whether the person is alive. A dead person remains a permanent logical
 * identity but cannot have an active projection. There is deliberately no age, family simulation,
 * job, inventory, schedule, dialogue or AI state.
 *
 * @param id stable logical identity
 * @param name display name; stripped on construction
 * @param settlementId the settlement this person belongs to
 * @param alive whether this person is alive
 * @param projectionEpoch monotonically increasing projection generation; zero before first use
 * @param projectionActive whether the current projection generation may be materialized
 * @param parents parent ids, in the order assigned; at most two
 * @param canonicalSpouse the spouse id only when this person has the lower id in the pair
 */
public record Person(
        PersonId id, String name, SettlementId settlementId, boolean alive,
        long projectionEpoch, boolean projectionActive, List<PersonId> parents,
        Optional<PersonId> canonicalSpouse) {

    /** Longest accepted name, before stripping. */
    public static final int MAX_NAME_LENGTH = 64;

    /** Maximum number of parent ids represented by this V0 slice. */
    public static final int MAX_PARENTS = 2;

    public Person {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(settlementId, "settlementId");
        name = validateName(name);
        Objects.requireNonNull(parents, "parents");
        Objects.requireNonNull(canonicalSpouse, "canonicalSpouse");
        if (projectionEpoch < 0L) {
            throw new IllegalArgumentException("projection epoch must not be negative but was " + projectionEpoch);
        }
        if (projectionActive && projectionEpoch == 0L) {
            throw new IllegalArgumentException("an active projection must have a positive epoch");
        }
        if (!alive && projectionActive) {
            throw new IllegalArgumentException("a dead person must not have an active projection");
        }
        if (parents.size() > MAX_PARENTS) {
            throw new IllegalArgumentException("person " + id.value() + " cannot have more than "
                    + MAX_PARENTS + " parents");
        }
        for (PersonId parent : parents) {
            Objects.requireNonNull(parent, "parent");
            if (id.equals(parent)) {
                throw new IllegalArgumentException("person " + id.value() + " cannot be their own parent");
            }
        }
        if (parents.size() == 2 && parents.get(0).equals(parents.get(1))) {
            throw new IllegalArgumentException("person " + id.value()
                    + " lists parent " + parents.get(0).value() + " twice");
        }
        parents = List.copyOf(parents);
        canonicalSpouse.ifPresent(spouse -> {
            if (spouse.value() <= id.value()) {
                throw new IllegalArgumentException("canonical spouse id for person " + id.value()
                        + " must be greater than the person's id but was " + spouse.value());
            }
        });
    }

    /** Compatibility constructor for living pre-life-state simulation values. */
    public Person(PersonId id, String name, SettlementId settlementId,
            long projectionEpoch, boolean projectionActive) {
        this(id, name, settlementId, true, projectionEpoch, projectionActive, List.of(), Optional.empty());
    }

    /** Compatibility constructor for person values before kinship was persisted. */
    public Person(PersonId id, String name, SettlementId settlementId, boolean alive,
            long projectionEpoch, boolean projectionActive) {
        this(id, name, settlementId, alive, projectionEpoch, projectionActive, List.of(), Optional.empty());
    }

    /** Starts a new projection generation. Package-private; only {@link Persons} exposes the operation. */
    Person beginMaterialization() {
        if (!alive) {
            throw new IllegalStateException("a dead person cannot materialize: " + id);
        }
        if (projectionEpoch == Long.MAX_VALUE) {
            throw new IllegalStateException("projection epoch exhausted for person " + id);
        }
        return new Person(id, name, settlementId, true, projectionEpoch + 1L, true, parents, canonicalSpouse);
    }

    /** Invalidates the current physical generation without changing the logical person. */
    Person endMaterialization() {
        return projectionActive
                ? new Person(id, name, settlementId, alive, projectionEpoch, false, parents, canonicalSpouse)
                : this;
    }

    /** Records death while retaining identity, projection history and all kinship facts. */
    Person die() {
        return alive
                ? new Person(id, name, settlementId, false, projectionEpoch, false, parents, canonicalSpouse)
                : this;
    }

    /** Adds one parent without changing the explicit order of earlier assignments. */
    Person withParent(PersonId parent) {
        Objects.requireNonNull(parent, "parent");
        java.util.ArrayList<PersonId> updatedParents = new java.util.ArrayList<>(parents.size() + 1);
        updatedParents.addAll(parents);
        updatedParents.add(parent);
        return new Person(id, name, settlementId, alive, projectionEpoch, projectionActive,
                updatedParents, canonicalSpouse);
    }

    /** Stores the spouse link on the lower-id endpoint only. */
    Person withCanonicalSpouse(PersonId spouse) {
        Objects.requireNonNull(spouse, "spouse");
        return new Person(id, name, settlementId, alive, projectionEpoch, projectionActive,
                parents, Optional.of(spouse));
    }

    /**
     * Whether physical metadata for {@code candidateEpoch} may represent this person's one current
     * projection. The adapter uses this only to accept or discard a projection; entity state is
     * never written back into the person.
     */
    public boolean acceptsProjection(long candidateEpoch) {
        return alive && projectionActive && projectionEpoch == candidateEpoch;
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
