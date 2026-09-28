package com.citystates.simulation.person;

/**
 * A person's coarse biological classification: the persistent fact this model records about a body's
 * development, and the whole of what it records.
 *
 * <p><b>It is not a capability, and it is not a role.</b> Nothing here says what a person may do,
 * may be paired with, may attempt, or may become. This type deliberately has <b>no</b>
 * {@code canPregnant()}, {@code canFertilize()} or {@code isFertile()}, and its absence is the
 * decision: a capability is a biological fact <i>combined with</i> an age, a health state and a
 * policy window, all of which move, so storing one here would persist a derived value free to
 * disagree with its inputs. Every rule that needs a capability derives it from this value plus
 * whatever else it is entitled to read — and the rule that decides who may conceive is
 * `Roadmap II / Campaign A`'s fertility policy, not this record
 * ({@code docs/adr/0040-reproductive-identity.md}).
 *
 * <p><b>It is not gender.</b> This is a biological classification, not a gender identity, not a social
 * gender role, not a legal sex, not a legal status and not a health state. No slice may read a
 * social, legal or occupational attribute off it, in either direction. Nothing here says what a
 * person is called, what they may wear, what they may do for work, or what any law says about them.
 *
 * <p><b>{@link #INTERSEX} is not one homogeneous role.</b> It is the model's single coarse bucket
 * for a reproductive development that is not the typical female one and not the typical male one, and
 * it stands for no particular anatomy, no particular physiology and no particular reproductive
 * outcome — those are medical questions this model does not ask and has no vocabulary for. A future
 * slice that has a caller for more resolution may narrow this value; nothing in the model may read
 * a single capability or a single outcome off it today, because the bucket does not contain one.
 *
 * <p><b>Unknown is the absence of the value, not a fourth constant.</b> A person whose biology the
 * model does not know carries {@code Optional.empty()} on their record
 * ({@link Person#biologicalSex()}), exactly as an unknown birth time is the absence of a birth tick
 * and not a tick of zero. That is why there is no {@code UNKNOWN} here: "this schema predates the
 * field" and "this person's biology is not recorded" are told apart by the schema version, not by a
 * value that pretends to be a fact.
 *
 * <p><b>Nothing may infer it.</b> Not from a name, a parent slot, a spouse position, a household
 * role, an occupation, a settlement, an age, a creation order or the clock. A value is asserted by
 * whoever creates the person, or is unknown. Unknown is strictly better than invented, and a migrated
 * world is a world of unknown people rather than a world of guessed ones.
 *
 * <p>Names are persisted, so renaming one is a schema change; the vocabulary is closed and adding a
 * value is one line here plus a schema decision, and is deliberately not extended now.
 * {@link #byPersistedId(String)} refuses a name this build does not know, so a file carrying one is
 * unreadable rather than quietly read as something else.
 *
 * @see Person#biologicalSex()
 */
public enum BiologicalSex {

    /** Typical male development. One coarse class, not an anatomy and not a capability. */
    MALE("male"),

    /** Typical female development. One coarse class, not an anatomy and not a capability. */
    FEMALE("female"),

    /**
     * A reproductive development that is neither of the two typical ones.
     *
     * <p>Present from the first schema so that a person it describes can be recorded truthfully
     * rather than filed under one of the other two or as unknown — both of which would be false. No
     * rule may produce it until a slice decides how often it occurs, and no rule may read a
     * capability off it.
     */
    INTERSEX("intersex");

    private final String persistedId;

    BiologicalSex(String persistedId) {
        this.persistedId = persistedId;
    }

    /** The name written to and read from the save file. Stable; see {@code docs/PERSISTENCE.md}. */
    public String persistedId() {
        return persistedId;
    }

    /**
     * The class with the given persisted name.
     *
     * @throws IllegalArgumentException if no such class exists, so an unknown name in a save file is
     *     rejected as unreadable rather than silently becoming a different person's biology
     */
    public static BiologicalSex byPersistedId(String persistedId) {
        for (BiologicalSex sex : values()) {
            if (sex.persistedId.equals(persistedId)) {
                return sex;
            }
        }
        throw new IllegalArgumentException("unknown biological sex: " + persistedId);
    }

    @Override
    public String toString() {
        return persistedId;
    }
}
