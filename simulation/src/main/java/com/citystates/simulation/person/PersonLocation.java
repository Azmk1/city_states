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
 *
 * <p>{@link AtWork} follows the same rule to its conclusion and stores <b>nothing at all</b>: the
 * building a person works at is already the workplace on their {@link Occupation}, so the location
 * is the claim "at the workplace my occupation names" and the reference to resolve it is one field
 * away on the same record. A workplace stored here as well would be a second value free to disagree
 * with the first, and the disagreement would be invisible: both would look valid on their own.
 *
 * <p>That makes {@code AT_WORK} the one location that is only valid alongside another field, so the
 * invariant {@code AT_WORK} implies "holds an occupation with a workplace" is enforced wherever a
 * person can be written: the saved document rejects a person who is at work without one, and the
 * occupation operation refuses to take a workplace away from a person who is at it.
 */
public sealed interface PersonLocation permits PersonLocation.AtSettlement, PersonLocation.AtHome,
        PersonLocation.AtWork {

    String AT_SETTLEMENT = "at_settlement";
    String AT_HOME = "at_home";
    String AT_WORK = "at_work";
    PersonLocation AT_SETTLEMENT_LOCATION = new AtSettlement();
    PersonLocation AT_WORK_LOCATION = new AtWork();

    /** The persisted variant name. */
    default String persistedId() {
        return switch (this) {
            case AtSettlement ignored -> AT_SETTLEMENT;
            case AtHome ignored -> AT_HOME;
            case AtWork ignored -> AT_WORK;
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
        if (AT_WORK.equals(persistedId)) {
            if (householdId.isPresent()) {
                throw new IllegalArgumentException("at_work location must not reference a household");
            }
            return atWork();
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

    /**
     * The person is at the workplace their occupation names.
     *
     * <p>Carries no reference by design: {@link Person#occupation()} owns the workplace
     * {@link BuildingId}, and resolution follows that single owner. A variant with no fields is also
     * why the persisted form is one discriminator word with no companion id, and why {@link
     * #householdReference()} is empty for it.
     */
    record AtWork() implements PersonLocation {
    }

    static PersonLocation atSettlement() {
        return AT_SETTLEMENT_LOCATION;
    }

    static PersonLocation atHome(HouseholdId householdId) {
        return new AtHome(householdId);
    }

    static PersonLocation atWork() {
        return AT_WORK_LOCATION;
    }
}
