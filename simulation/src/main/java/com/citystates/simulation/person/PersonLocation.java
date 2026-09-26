package com.citystates.simulation.person;

import com.citystates.simulation.household.HouseholdId;
import java.util.Objects;
import java.util.Optional;

/**
 * One logical answer to where a person is, expressed only in identities the model already owns.
 *
 * <p>A location is not a Minecraft position. It has no dimension, coordinate, chunk, block,
 * entity, loaded-state bit or physical height. Resolution to a world position belongs to the
 * adapter that projects the person, and an unavailable projection never changes this value.
 *
 * <p>The V0 states are deliberately just the two the model can justify now: a person may be at
 * their associated settlement, or at the home of the household they belong to. Settlement
 * affiliation is already the canonical field on {@link Person}, so {@link AtSettlement} carries no
 * duplicate id. A home stores only the household id; that existing record owns the optional building
 * id, and the building owns its logical anchor. Duplicating any of those references here would make
 * multiple values compete to say the same thing.
 */
public sealed interface PersonLocation permits PersonLocation.AtSettlement, PersonLocation.AtHome {

    String AT_SETTLEMENT = "at_settlement";
    String AT_HOME = "at_home";
    PersonLocation AT_SETTLEMENT_LOCATION = new AtSettlement();

    /** The persisted variant name. */
    default String persistedId() {
        return switch (this) {
            case AtSettlement ignored -> AT_SETTLEMENT;
            case AtHome ignored -> AT_HOME;
        };
    }

    /** The household reference only for {@link AtHome}; no household id is stored for settlement. */
    default Optional<HouseholdId> householdReference() {
        return this instanceof AtHome atHome
                ? Optional.of(atHome.householdId())
                : Optional.empty();
    }

    /** Decodes the closed persisted state; variant/reference disagreement is corruption. */
    static PersonLocation fromPersisted(String persistedId, Optional<HouseholdId> householdId) {
        Objects.requireNonNull(persistedId, "persistedId");
        Objects.requireNonNull(householdId, "householdId");
        if (AT_SETTLEMENT.equals(persistedId)) {
            if (householdId.isPresent()) {
                throw new IllegalArgumentException("at_settlement location must not reference a household");
            }
            return atSettlement();
        }
        if (AT_HOME.equals(persistedId)) {
            return householdId.map(PersonLocation::atHome).orElseThrow(
                    () -> new IllegalArgumentException("at_home location must reference a household"));
        }
        throw new IllegalArgumentException("unknown person location: " + persistedId);
    }

    /** The person is at the settlement named by {@link Person#settlementId()}. */
    record AtSettlement() implements PersonLocation {
    }

    /** The person is at their household's home; the household alone owns its home building link. */
    record AtHome(HouseholdId householdId) implements PersonLocation {
        public AtHome {
            Objects.requireNonNull(householdId, "householdId");
        }
    }

    static PersonLocation atSettlement() {
        return AT_SETTLEMENT_LOCATION;
    }

    static PersonLocation atHome(HouseholdId householdId) {
        return new AtHome(householdId);
    }
}
