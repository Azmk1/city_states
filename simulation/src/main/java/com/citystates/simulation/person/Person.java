package com.citystates.simulation.person;

import com.citystates.simulation.SimulationTime;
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
 * same spouse from either endpoint. The two relations age differently, and that is deliberate: a
 * parent id is a fact about the past and is never cleared, while the spouse id means a <b>current
 * pair</b> — a pair whose two members are both alive — so a partner's death ends it and clears it,
 * and the relationship that ended is kept as one {@link EndedPair} beside the people. Neither
 * relation depends on household membership, a physical entity or a location.
 *
 * <p>Temporal identity is derived: a person may have a known {@code birthAt}, a point on the
 * simulation clock. Nothing stores an age and nothing ages a person —
 * {@link Persons#lifetimeAt(PersonId, SimulationTime)} subtracts the birth from the clock on demand
 * — so a person with a known birth becomes older exactly because time moved. An unknown birth is a
 * permanent, structural state, not a missing value to be filled in later.
 *
 * <p>Semantic location is also logical state, but it is expressed only by references the model
 * already owns: at the settlement this person already belongs to, or at a {@code HouseholdId} whose
 * own home-building link resolves to the building's semantic anchor. No settlement id is stored for
 * the first and no building id or coordinate for the second, because the model already owns both.
 * If a projection cannot happen now, the location does not move; the adapter may retry when the
 * relevant chunk is already ready.
 *
 * <p>Occupation is the last piece of logical state: a person holds at most one role, and may hold
 * it at a workplace that is a logical building rather than a place in the world. It is independent
 * of the semantic location — a laborer may be at their settlement or at home — and of the physical
 * projection, which cannot change, clear or observe it.
 *
 * <p>The only life state is whether the person is alive. A dead person remains a permanent logical
 * identity but cannot have an active projection, and their last occupation becomes history with it:
 * death changes nothing but liveness, and afterwards the occupation can be neither replaced nor
 * cleared. There is deliberately no stored age — an age is derived from {@code birthAt} and the
 * clock — no wage, inventory, schedule, dialogue or AI state, and no lifecycle stage: kinship is
 * the only family fact there is.
 *
 * <p><b>Biological sex is recorded, and it is the last thing a person has that is not a
 * relationship or a place.</b> It is a coarse, persistent, biological classification whose
 * <i>absence is unknown</i> and is never a value: a person the model cannot describe biologically
 * says so, and no operation invents the answer from a name, a parent slot, a spouse position, a
 * household role, an occupation, a settlement, an age, a creation order or the clock. It is
 * <b>immutable</b> here — no operation revises it, exactly as none revises a birth tick or a name —
 * and it is emphatically not a capability, a gender, a social role or a legal status. See
 * {@link BiologicalSex} for the vocabulary and for everything that value deliberately does not mean.
 *
 * <p><b>A name is a label about a person, and it may be unknown.</b> {@code PersonId} is the whole of
 * machine identity: every collection holding people is keyed by it, and nothing in the model looks
 * anybody up by a name, by a hash of one or by anything else. A name is therefore
 * <i>human-readable metadata about a person, not an identifier</i> — it is not unique, two people may
 * carry the same one, and no operation derives an identity or a capability from it. Its
 * <b>absence means the model does not know what this person is called</b>, which is a real and
 * permanent state rather than a gap to be filled in later: a person the world has no name for is a
 * person the world has no name for. The absence is <b>never</b> a placeholder string, and the model
 * never fabricates one from the id, from the settlement, from the household, from the parents or
 * from the clock — a surface that needs a label for such a person derives one from
 * {@link #id()} <i>at display time</i> and writes it nowhere. See
 * {@code docs/adr/0041-name-and-identity-label-semantics.md}.
 *
 * @param id stable logical identity
 * @param name this person's human name, or the absence of one; a present value is stripped on
 *     construction, and an empty present value is refused rather than read as unknown
 * @param settlementId the settlement this person belongs to
 * @param alive whether this person is alive
 * @param projectionEpoch monotonically increasing projection generation; zero before first use
 * @param projectionActive whether the current projection generation may be materialized
 * @param parents parent ids, in the order assigned; at most two
 * @param canonicalSpouse the spouse id only when this person has the lower id in the pair, and only
 *     while that pair is current — a pair whose members are both alive
 * @param birthAt the logical time this person was born, when it is known; never an age
 * @param location the logical settlement or household-home reference; never a position
 * @param occupation the role this person holds, and the building they hold it at when they have one
 * @param biologicalSex this person's coarse biological classification, when it is known; never a
 *     capability, never a gender, a social role or a legal status
 */
public record Person(
        PersonId id, Optional<String> name, SettlementId settlementId, boolean alive,
        long projectionEpoch, boolean projectionActive, List<PersonId> parents,
        Optional<PersonId> canonicalSpouse, Optional<SimulationTime> birthAt,
        PersonLocation location, Occupation occupation, Optional<BiologicalSex> biologicalSex) {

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
        Objects.requireNonNull(birthAt, "birthAt");
        Objects.requireNonNull(location, "location");
        Objects.requireNonNull(occupation, "occupation");
        Objects.requireNonNull(biologicalSex, "biologicalSex");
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
        this(id, named(name), settlementId, true, projectionEpoch, projectionActive, List.of(), Optional.empty(),
                Optional.empty(), PersonLocation.atSettlement(), Occupation.UNASSIGNED, Optional.empty());
    }

    /** Compatibility constructor for person values before kinship was persisted. */
    public Person(PersonId id, String name, SettlementId settlementId, boolean alive,
            long projectionEpoch, boolean projectionActive) {
        this(id, named(name), settlementId, alive, projectionEpoch, projectionActive, List.of(), Optional.empty(),
                Optional.empty(), PersonLocation.atSettlement(), Occupation.UNASSIGNED, Optional.empty());
    }

    /** Compatibility constructor for person values before a birth time could be recorded. */
    public Person(PersonId id, String name, SettlementId settlementId, boolean alive,
            long projectionEpoch, boolean projectionActive, List<PersonId> parents,
            Optional<PersonId> canonicalSpouse) {
        this(id, named(name), settlementId, alive, projectionEpoch, projectionActive, parents, canonicalSpouse,
                Optional.empty(), PersonLocation.atSettlement(), Occupation.UNASSIGNED, Optional.empty());
    }

    /** Compatibility constructor for person values with a birth time but no semantic location. */
    public Person(PersonId id, String name, SettlementId settlementId, boolean alive,
            long projectionEpoch, boolean projectionActive, List<PersonId> parents,
            Optional<PersonId> canonicalSpouse, Optional<SimulationTime> birthAt) {
        this(id, named(name), settlementId, alive, projectionEpoch, projectionActive, parents, canonicalSpouse,
                birthAt, PersonLocation.atSettlement(), Occupation.UNASSIGNED, Optional.empty());
    }

    /**
     * Compatibility constructor for person values with a semantic location but no occupation.
     *
     * <p>That is a real shape rather than a hypothetical one: it is exactly what a schema 15 person
     * is, before the schema 16 migration stamps its version and leaves the occupation unassigned.
     */
    public Person(PersonId id, String name, SettlementId settlementId, boolean alive,
            long projectionEpoch, boolean projectionActive, List<PersonId> parents,
            Optional<PersonId> canonicalSpouse, Optional<SimulationTime> birthAt,
            PersonLocation location) {
        this(id, named(name), settlementId, alive, projectionEpoch, projectionActive, parents, canonicalSpouse,
                birthAt, location, Occupation.UNASSIGNED, Optional.empty());
    }

    /**
     * Compatibility constructor for person values with an occupation but no recorded biology.
     *
     * <p>That is a real shape too: it is exactly a schema 20 person, which is what every person in
     * every world written before schema 21 is. Its biological sex is <b>unknown</b> and stays
     * unknown, because nothing in such a file can recover it — the same reading an absent birth tick
     * gets, and for the same reason. See {@code docs/adr/0040-reproductive-identity.md}.
     */
    public Person(PersonId id, String name, SettlementId settlementId, boolean alive,
            long projectionEpoch, boolean projectionActive, List<PersonId> parents,
            Optional<PersonId> canonicalSpouse, Optional<SimulationTime> birthAt,
            PersonLocation location, Occupation occupation) {
        this(id, named(name), settlementId, alive, projectionEpoch, projectionActive, parents, canonicalSpouse,
                birthAt, location, occupation, Optional.empty());
    }

    /** Starts a new projection generation. Package-private; only {@link Persons} exposes the operation. */
    Person beginMaterialization() {
        if (!alive) {
            throw new IllegalStateException("a dead person cannot materialize: " + id);
        }
        if (projectionEpoch == Long.MAX_VALUE) {
            throw new IllegalStateException("projection epoch exhausted for person " + id);
        }
        return new Person(id, name, settlementId, true, projectionEpoch + 1L, true, parents, canonicalSpouse,
                birthAt, location, occupation, biologicalSex);
    }

    /** Invalidates the current physical generation without changing the logical person. */
    Person endMaterialization() {
        return projectionActive
                ? new Person(id, name, settlementId, alive, projectionEpoch, false, parents, canonicalSpouse,
                        birthAt, location, occupation, biologicalSex)
                : this;
    }

    /**
     * Records death while retaining identity, projection history, all kinship facts and the known
     * birth time: a dead person still has an answer for how old they were at any past tick.
     */
    Person die() {
        return alive
                ? new Person(id, name, settlementId, false, projectionEpoch, false, parents, canonicalSpouse,
                        birthAt, location, occupation, biologicalSex)
                : this;
    }

    /** Adds one parent without changing the explicit order of earlier assignments. */
    Person withParent(PersonId parent) {
        Objects.requireNonNull(parent, "parent");
        java.util.ArrayList<PersonId> updatedParents = new java.util.ArrayList<>(parents.size() + 1);
        updatedParents.addAll(parents);
        updatedParents.add(parent);
        return new Person(id, name, settlementId, alive, projectionEpoch, projectionActive,
                updatedParents, canonicalSpouse, birthAt, location, occupation, biologicalSex);
    }

    /** Stores the spouse link on the lower-id endpoint only. */
    Person withCanonicalSpouse(PersonId spouse) {
        Objects.requireNonNull(spouse, "spouse");
        return new Person(id, name, settlementId, alive, projectionEpoch, projectionActive,
                parents, Optional.of(spouse), birthAt, location, occupation, biologicalSex);
    }

    /**
     * Returns this same identity with <b>no current pair</b> — the record an ended pair leaves.
     *
     * <p><b>This is a lifecycle transition, not a way to unpair somebody.</b> There is no operation
     * that ends a pair by hand: under this version the only cause is a partner's death, and the two
     * callers are the canonical death transition (which stages it inside the death batch's one
     * publication, whether the endpoint that carries the link is the person dying or the survivor)
     * and the schema 23 → 24 migration (which archives every link a dead endpoint has already ended).
     * It is public because those two live in different packages and the alternative — every caller
     * rebuilding a twelve-component record by hand — is a field list that drifts the next time this
     * record gains a component. It changes nothing else: same id, same name, same settlement, same
     * liveness, same projection history, same parents, same birth time, same location, same
     * occupation, same recorded biology.
     *
     * <p>Idempotent, and empty when there was nothing to remove, so a caller cannot tell a person who
     * was never paired from one whose link this already cleared by looking at the result.
     */
    public Person withoutCurrentPair() {
        return canonicalSpouse.isEmpty() ? this
                : new Person(id, name, settlementId, alive, projectionEpoch, projectionActive,
                        parents, Optional.empty(), birthAt, location, occupation, biologicalSex);
    }

    /** Returns this same identity at a validated semantic location. */
    Person atLocation(PersonLocation newLocation) {
        Objects.requireNonNull(newLocation, "newLocation");
        return location.equals(newLocation) ? this
                : new Person(id, name, settlementId, alive, projectionEpoch, projectionActive,
                        parents, canonicalSpouse, birthAt, newLocation, occupation, biologicalSex);
    }

    /**
     * Returns this same identity holding a validated occupation.
     *
     * <p>No other field is touched, which is the point: assigning a role is not a move, a
     * relationship change, a household change or a projection change, and a person who takes a job
     * is the same person in the same place with the same family afterwards.
     */
    Person withOccupation(Occupation newOccupation) {
        Objects.requireNonNull(newOccupation, "newOccupation");
        return occupation.equals(newOccupation) ? this
                : new Person(id, name, settlementId, alive, projectionEpoch, projectionActive,
                        parents, canonicalSpouse, birthAt, location, newOccupation, biologicalSex);
    }

    /**
     * Whether physical metadata for {@code candidateEpoch} may represent this person's one current
     * projection. The adapter uses this only to accept or discard a projection; entity state is
     * never written back into the person.
     */
    public boolean acceptsProjection(long candidateEpoch) {
        return alive && projectionActive && projectionEpoch == candidateEpoch;
    }

    /**
     * Wraps a name a compatibility constructor was handed, failing loudly on null.
     *
     * <p>Every one of those constructors describes a person shape from a schema at or before 20, and
     * such a person always had a name — the field was mandatory until schema 22. So the honest
     * conversion is a wrap, not an absence. {@code Optional.ofNullable} would be the wrong tool here
     * for a reason worth stating: it would turn a caller's null into "this person's name is unknown",
     * which is exactly the quiet fabrication this field must never perform. A null here is a bug, and
     * it is named as one.
     */
    private static Optional<String> named(String name) {
        return Optional.of(Objects.requireNonNull(name, "name"));
    }

    /**
     * Refuses a name the record constructor would refuse, without building a record.
     *
     * <p>Exists for the batched birth commit, which must decide whether one proposal is acceptable
     * <i>before</i> any identity is allocated, so that a refused proposal is a refusal rather than a
     * thrown exception that would take its whole window down with it. It calls the same
     * {@link #validateName} the constructor calls, so the two can never disagree: there is one set of
     * name rules, reached two ways.
     *
     * @throws IllegalArgumentException if a present name is blank, over-long or control-bearing
     */
    public static void validateProposedName(Optional<String> name) {
        validateName(name);
    }

    /**
     * The canonical name validation, applied to a present value and skipped entirely for an absent
     * one.
     *
     * <p><b>A present but empty name is refused; it does not become unknown.</b> That is the whole
     * reason the field is an {@code Optional} rather than a nullable string: unknown is something a
     * caller <i>states</i>, structurally, and a caller that hands in {@code Optional.of("")} or
     * {@code Optional.of("   ")} has not stated it. Quietly reading that as unknown would let a bug
     * delete a person's name, and — because a name is immutable here — nothing could put it back.
     */
    private static Optional<String> validateName(Optional<String> name) {
        Objects.requireNonNull(name, "name");
        return name.map(Person::validatePresentName);
    }

    private static String validatePresentName(String name) {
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
