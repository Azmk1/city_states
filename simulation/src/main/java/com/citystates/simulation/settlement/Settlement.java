package com.citystates.simulation.settlement;

import com.citystates.simulation.SimulationTime;
import com.citystates.simulation.WorldPosition;
import com.citystates.simulation.resource.ResourceLedger;
import java.util.Objects;
import java.util.Optional;

/**
 * A persistent settlement identity and the state that belongs to it.
 *
 * <p>Subsistence capacity is an abstract limit on how many people the settlement's current conditions
 * can sustainably support. It is deliberately not a food inventory or an economic model, and
 * {@link SubsistenceDriftSubsystem} nudges it now and then as conditions change. See
 * {@code docs/adr/0009-subsistence-capacity.md} and {@code docs/adr/0010-deterministic-randomness.md}.
 *
 * <p><b>Population is not capacity's partner.</b> It is a compatibility projection of the persistent
 * identities that belong here — see {@link #population()} — and nothing moves it without an identity
 * moving with it: the legacy daily step that used to walk the count towards capacity one person a day
 * was retired, so capacity now only describes how many people the conditions could sustain and no
 * longer decides how many there are. A settlement with nobody playing does not grow on its own; people
 * arrive only through the identity operations that create them. Nothing in the model decides an
 * outcome from the count. See {@code docs/adr/0035-demographic-authority.md}.
 *
 * <p>A settlement does not tick. It is state that other systems read and update at their own coarse
 * cadence; nothing iterates settlements per Minecraft tick merely because they exist. See
 * {@code docs/adr/0004-settlements.md}, {@code docs/adr/0007-population.md} and
 * {@code docs/adr/0009-subsistence-capacity.md}.
 *
 * @param id stable identity, allocated by {@link Settlements}
 * @param name the settlement's human-given display label, or its absence when the model has no
 *     name for it — stripped on construction, never injected, and never derived from the id; see
 *     {@code docs/adr/0048-fresh-world-bootstrap.md} and
 *     {@code docs/adr/0041-name-and-identity-label-semantics.md}
 * @param foundedAt the simulation time the settlement came into existence
 * @param location the settlement's anchor position in the world
 * <p>The resource ledger is the settlement's own account of what it holds. It is a different kind of
 * statement from subsistence capacity and the two are deliberately not reconciled here: capacity is
 * an abstract limit on how many people current conditions sustain, a number the drift subsystem
 * moves slowly and independently of who is present, while a ledger is a count of things the settlement
 * is credited and debited, which no subsystem moves and no rule about people consults. A ledger of
 * food is not a food supply, and food is not what capacity is made of. See
 * {@code docs/adr/0009-subsistence-capacity.md} and {@code docs/adr/0022-resource-ledger.md}.
 *
 * @param population how many living people belong here, as a <b>compatibility projection</b> of the
 *     persistent identities that actually do — moved only by the identity operations that create and
 *     kill people, recomputed from those identities at every load, and never a second statement about
 *     who is present; always non-negative. See {@code docs/adr/0035-demographic-authority.md}
 * @param subsistenceCapacity how many people the settlement's conditions currently sustain; never negative
 * @param resources what the settlement holds; empty for a new or legacy settlement, never null
 */
public record Settlement(
        SettlementId id, Optional<String> name, SimulationTime foundedAt, WorldPosition location,
        long population, long subsistenceCapacity, ResourceLedger resources) {

    /** Longest accepted name, before stripping. */
    public static final int MAX_NAME_LENGTH = 64;

    /**
     * The population a record with <b>no population field</b> is read as: a schema 3 file, or any
     * build that predates the field.
     *
     * <p>It is not a founding value and no settlement is founded with it. Founding used to hand a new
     * settlement a hundred people it had no records for, which is exactly the second population
     * ontology {@code docs/adr/0035-demographic-authority.md} removes: a settlement's population is a
     * projection of the identities that belong to it, and a settlement with no identities reads zero.
     * The constant survives because a legacy file still has to decode to <i>some</i> number, and 100 is
     * what that schema meant; the load-time reconciliation then replaces it with the identity count
     * like any other stored value.
     */
    public static final long INITIAL_POPULATION = 100L;

    /**
     * Capacity assigned to a new settlement and to a legacy save with no capacity field.
     *
     * <p>It carries no demographic meaning: capacity describes what the settlement's conditions could
     * sustain, while founding creates no people at all, so a new settlement reads a population of zero
     * and a capacity of {@code INITIAL_CAPACITY} that nobody has to satisfy.
     */
    public static final long INITIAL_CAPACITY = 200L;

    /**
     * Smallest capacity a settlement may have. Zero, and not below: a place can sustain nobody, but
     * a negative number of people is not a state the model can describe.
     */
    public static final long MIN_CAPACITY = 0L;

    /**
     * Largest capacity a settlement may have.
     *
     * <p>A named, obviously artificial ceiling. The drift subsystem is the only thing that changes
     * capacity, and it clamps to these bounds, so no sequence of draws can walk a settlement past
     * them however long the world runs. The number is not a claim about how many people a real
     * place feeds; it is the edge of the placeholder until farming, resources and weather exist.
     */
    public static final long MAX_CAPACITY = 500L;

    /**
     * Convenience constructor for a newly founded settlement with a stated name: no people yet, and
     * the founding capacity. Persisted settlements are decoded with the canonical constructor so
     * their saved numbers are retained.
     *
     * <p>Population starts at zero because a settlement is founded before anybody lives in it, and
     * under the identity-authoritative model the count is a projection of the identities rather than
     * an independent claim. Founding therefore creates a settlement with an empty population and
     * nothing else: no identities are manufactured for it, no birth is recorded, and a world with a
     * thousand settlements and no people has a population of zero, not a hundred thousand.
     */
    public Settlement(SettlementId id, String name, SimulationTime foundedAt, WorldPosition location) {
        this(id, name, foundedAt, location, 0L, INITIAL_CAPACITY, ResourceLedger.EMPTY);
    }

    /**
     * Convenience constructor for a settlement whose name the model does not know.
     *
     * <p>An absent name is a stated fact rather than a missing value: the model has no name for this
     * place. It is deliberately not spelled by passing {@code null} or an empty string, because
     * neither says "unknown" — a blank string is refused outright (see {@link #validateName}) and a
     * null would be a caller bug rather than a policy.
     */
    public Settlement(SettlementId id, Optional<String> name, SimulationTime foundedAt,
            WorldPosition location) {
        this(id, name, foundedAt, location, 0L, INITIAL_CAPACITY, ResourceLedger.EMPTY);
    }

    /**
     * Compatibility constructor for a settlement that predates resource accounting.
     *
     * <p>That is a real shape rather than a hypothetical one: it is exactly what a schema 17
     * settlement is, before the schema 18 migration stamps its version and leaves the ledger empty.
     * The default is the empty ledger and nothing else, because a stockpile dug out of population,
     * capacity, buildings or age would be a quantity nobody ever counted — see
     * {@code docs/adr/0022-resource-ledger.md}.
     */
    public Settlement(SettlementId id, String name, SimulationTime foundedAt, WorldPosition location,
            long population, long subsistenceCapacity) {
        this(id, named(name), foundedAt, location, population, subsistenceCapacity, ResourceLedger.EMPTY);
    }

    /**
     * A settlement that predates resource accounting and whose name may be unknown: the shape a
     * schema 22 settlement is read as before the schema 23 step stamps its version.
     */
    public Settlement(SettlementId id, Optional<String> name, SimulationTime foundedAt,
            WorldPosition location, long population, long subsistenceCapacity) {
        this(id, name, foundedAt, location, population, subsistenceCapacity, ResourceLedger.EMPTY);
    }

    /**
     * The canonical shape with a name a compatibility caller states as a plain string.
     *
     * <p>Every constructor above describes a settlement shape from a schema at or before 22, and such
     * a settlement always had a name — the field was mandatory until schema 23. So the honest
     * conversion is a wrap and not an absence, and a null is a caller bug rather than "unknown".
     * {@code Optional.ofNullable} would be the wrong tool for the reason the person record's own name
     * conversion records: it would turn a bug into a name the model silently claims not to know.
     */
    public Settlement(SettlementId id, String name, SimulationTime foundedAt, WorldPosition location,
            long population, long subsistenceCapacity, ResourceLedger resources) {
        this(id, named(name), foundedAt, location, population, subsistenceCapacity, resources);
    }

    public Settlement {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(foundedAt, "foundedAt");
        Objects.requireNonNull(location, "location");
        Objects.requireNonNull(resources, "resources");
        name = validateName(name);
        if (population < 0L) {
            throw new IllegalArgumentException("population must not be negative but was " + population);
        }
        if (subsistenceCapacity < MIN_CAPACITY) {
            throw new IllegalArgumentException(
                    "subsistence capacity must not be negative but was " + subsistenceCapacity);
        }
        if (subsistenceCapacity > MAX_CAPACITY) {
            throw new IllegalArgumentException(
                    "subsistence capacity must not exceed " + MAX_CAPACITY + " but was " + subsistenceCapacity);
        }
    }

    /**
     * The internal immutable replacement used only by the operations that own this field: the
     * load-time reconciliation to the living identities, and the identity operations that add or
     * kill a person.
     *
     * <p>There is deliberately no public setter and no general-purpose mutation API, so no command
     * and no caller outside this package can move a settlement's count without an identity moving
     * with it. That is the whole of the guarantee: the count is a projection of the people, and the
     * only way to change it is to change them. Capacity has its own package-private replacement
     * below, under the same rule.
     */
    Settlement withPopulation(long newPopulation) {
        return newPopulation == population
                ? this
                : new Settlement(id, name, foundedAt, location, newPopulation, subsistenceCapacity, resources);
    }

    /**
     * The internal immutable replacement used only by the settlement subsistence-drift simulation.
     *
     * <p>Package-private, like {@link #withPopulation}, and for the same reason: the simulation owns
     * its own state, and a public setter would be the way a command or a careless caller bypasses
     * the rule that capacity changes by small bounded steps rather than to any chosen number. No
     * public mutation API exists, and none is added for convenience.
     */
    Settlement withSubsistenceCapacity(long newCapacity) {
        return newCapacity == subsistenceCapacity
                ? this
                : new Settlement(id, name, foundedAt, location, population, newCapacity, resources);
    }

    /**
     * The internal immutable replacement used only by resource accounting.
     *
     * <p>Package-private like the two above and for the same reason: the ledger is moved only by the
     * ledger's own operations, so there is no path — not a command, not a caller, not a future
     * subsystem — by which a settlement ends up holding a ledger that nothing credited it. The
     * replacement is reached through {@link Settlements#creditResource} and
     * {@link Settlements#debitResource}, which can refuse.
     */
    Settlement withResourceLedger(ResourceLedger newResources) {
        return newResources.equals(resources) ? this : new Settlement(id, name, foundedAt, location,
                population, subsistenceCapacity, newResources);
    }

    /** What this settlement's conditions can sustain today. Never negative. */
    public long capacity() {
        return subsistenceCapacity;
    }

    /**
     * Names are normalised (stripped) rather than rejected for surrounding whitespace, so that two
     * names that a player would read as identical compare and persist identically.
     */
    private static Optional<String> named(String name) {
        return Optional.of(Objects.requireNonNull(name, "name"));
    }

    /**
     * The canonical name validation, applied to a present value and skipped entirely for an absent
     * one.
     *
     * <p><b>A present but empty name is refused; it does not become unknown.</b> That is the whole
     * reason the field is an {@code Optional} rather than a nullable string: unknown is something a
     * caller <i>states</i>, structurally, and a caller that hands in {@code Optional.of("")} or
     * {@code Optional.of("   ")} has not stated it. Quietly reading that as unknown would let a bug
     * delete a name that nothing could put back. See
     * {@code docs/adr/0041-name-and-identity-label-semantics.md}.
     */
    private static Optional<String> validateName(Optional<String> name) {
        Objects.requireNonNull(name, "name");
        return name.map(Settlement::validatePresentName);
    }

    private static String validatePresentName(String name) {
        Objects.requireNonNull(name, "name");
        String stripped = name.strip();
        if (stripped.isEmpty()) {
            throw new IllegalArgumentException("settlement name must not be blank");
        }
        if (stripped.length() > MAX_NAME_LENGTH) {
            throw new IllegalArgumentException(
                    "settlement name must be at most " + MAX_NAME_LENGTH + " characters but was " + stripped.length());
        }
        if (stripped.chars().anyMatch(Character::isISOControl)) {
            throw new IllegalArgumentException("settlement name must not contain control characters");
        }
        return stripped;
    }
}
