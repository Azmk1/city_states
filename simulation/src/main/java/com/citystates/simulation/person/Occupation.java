package com.citystates.simulation.person;

import com.citystates.simulation.building.BuildingId;
import java.util.Objects;
import java.util.Optional;

/**
 * One person's occupational identity: what role they hold, and optionally which building they hold
 * it at.
 *
 * <p>This is a fact about a person, not about a place they can be seen. It has no coordinate, no
 * dimension, no height, no chunk, no entity, no UUID, no animation and no path, and nothing in the
 * world can change it: a villager nobody is looking at is as much a laborer as one standing in a
 * field, and a demolished workplace leaves the occupation exactly as it was. Resolution to anything
 * physical belongs to the adapter that would eventually draw it, and no such adapter exists yet.
 *
 * <p>The workplace is a {@link BuildingId} — the same logical identity a building has whether or
 * not any block has ever been placed — and the settlement is not stored here because the person
 * already owns theirs and the building owns its own. Duplicating either would be a second value
 * competing to say the same thing, and a disagreement between them would be a new class of bug.
 *
 * <p>Being occupied is not a location. A person may hold an occupation while
 * {@code AT_SETTLEMENT} or {@code AT_HOME}; this value says what they are, not where they are, and
 * nothing in the model moves anybody because of it.
 *
 * @param kind the closed role vocabulary, never null
 * @param workplace the building they hold the role at, absent for a role that has no workplace
 */
public record Occupation(OccupationKind kind, Optional<BuildingId> workplace) {

    /** The state every person starts in, and the only one shared rather than built. */
    public static final Occupation UNASSIGNED = new Occupation(OccupationKind.UNASSIGNED, Optional.empty());

    public Occupation {
        Objects.requireNonNull(kind, "kind");
        Objects.requireNonNull(workplace, "workplace");
        if (!kind.allowsWorkplace() && workplace.isPresent()) {
            throw new IllegalArgumentException("occupation kind " + kind.persistedId()
                    + " cannot name a workplace");
        }
    }

    /** The laborer role with no workplace. */
    public static Occupation laborer() {
        return new Occupation(OccupationKind.LABORER, Optional.empty());
    }

    /** The laborer role at one logical building. */
    public static Occupation laborer(BuildingId workplace) {
        return new Occupation(OccupationKind.LABORER,
                Optional.of(Objects.requireNonNull(workplace, "workplace")));
    }

    /** The craftsman role with no workplace. */
    public static Occupation craftsman() {
        return new Occupation(OccupationKind.CRAFTSMAN, Optional.empty());
    }

    /** The craftsman role at one logical building. */
    public static Occupation craftsman(BuildingId workplace) {
        return new Occupation(OccupationKind.CRAFTSMAN,
                Optional.of(Objects.requireNonNull(workplace, "workplace")));
    }

    /** The no-occupation state, and the only way to clear one. */
    public static Occupation unassigned() {
        return UNASSIGNED;
    }

    /** Whether this person holds a role, as opposed to having none. */
    public boolean assigned() {
        return kind != OccupationKind.UNASSIGNED;
    }

    /**
     * Decodes the closed persisted state.
     *
     * <p>An older file has neither field, and its honest reading is a person with no occupation: a
     * pre-schema-16 person is not given a role, and a building in the world is not evidence that
     * anybody worked in it. A workplace on a kind that cannot have one is corruption rather than a
     * tolerated shape, because the value type refuses to hold it.
     */
    public static Occupation fromPersisted(String kindId, Optional<BuildingId> workplace) {
        Objects.requireNonNull(kindId, "kindId");
        Objects.requireNonNull(workplace, "workplace");
        return new Occupation(OccupationKind.byPersistedId(kindId), workplace);
    }
}
