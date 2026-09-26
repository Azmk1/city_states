package com.citystates.simulation.person;

/**
 * The whole occupational vocabulary of this slice: no role, and two roles.
 *
 * <p>This is a proof, not a taxonomy. What has to be demonstrated is that a person can hold one
 * persistent occupation that a settlement can count from real people, so the only question the
 * vocabulary has to answer is "which categories exist and which of them may name a workplace". Two
 * assigned kinds are enough for the by-kind query to return genuinely disjoint sets instead of the
 * same set twice, and a third would be a medieval profession list nobody has earned. Adding one is
 * one line here plus a schema decision, and it is deliberately not made now.
 *
 * <p>Names are persisted, so renaming one is a schema change. {@code UNASSIGNED} is a real state
 * and not an absence: a person with no occupation is a person the model knows about, and the
 * difference between "no occupation" and "this schema predates occupations" is recorded by the
 * schema version, not by this field.
 */
public enum OccupationKind {

    /**
     * No occupation. This is a person's starting state and the state a cleared occupation returns
     * to, and it is the honest reading for every person whose world predates occupations.
     */
    UNASSIGNED("unassigned", false),

    /**
     * Physical work. In V0 this is a label, not a behaviour: nothing produces, consumes, carries or
     * pays anything, and no rule assigns it.
     */
    LABORER("laborer", true),

    /** A second category, so "workers by kind" is a partition rather than one set twice. */
    CRAFTSMAN("craftsman", true);

    private final String persistedId;
    private final boolean allowsWorkplace;

    OccupationKind(String persistedId, boolean allowsWorkplace) {
        this.persistedId = persistedId;
        this.allowsWorkplace = allowsWorkplace;
    }

    /**
     * Whether an occupation of this kind may name a workplace building.
     *
     * <p>A named property rather than a special case in {@link Occupation}, so the rule "unassigned
     * people have no workplace" is stated once, next to the vocabulary it constrains, and cannot be
     * forgotten by a future kind.
     */
    public boolean allowsWorkplace() {
        return allowsWorkplace;
    }

    /** The name written to and read from the save file. Stable; see {@code docs/PERSISTENCE.md}. */
    public String persistedId() {
        return persistedId;
    }

    /**
     * The kind with the given persisted name.
     *
     * @throws IllegalArgumentException if no such kind exists, so an unknown name in a save file is
     *     rejected as unreadable rather than silently becoming a different occupation
     */
    public static OccupationKind byPersistedId(String persistedId) {
        for (OccupationKind kind : values()) {
            if (kind.persistedId.equals(persistedId)) {
                return kind;
            }
        }
        throw new IllegalArgumentException("unknown occupation kind: " + persistedId);
    }

    @Override
    public String toString() {
        return persistedId;
    }
}
