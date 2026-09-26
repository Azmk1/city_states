package com.citystates.simulation.settlement;

import com.citystates.simulation.SimulationTime;
import com.citystates.simulation.WorldPosition;
import com.citystates.simulation.resource.ResourceLedger;
import java.util.Objects;

/**
 * A persistent settlement identity and the state that belongs to it.
 *
 * <p>Subsistence capacity is an abstract limit on how many people the settlement's current conditions
 * can sustainably support. It is deliberately not a food inventory or an economic model. Population
 * moves one person towards it once per simulated day, which is the smallest causal relationship the
 * simulation can carry, and {@link SubsistenceDriftSubsystem} nudges it now and then as conditions
 * change. See {@code docs/adr/0009-subsistence-capacity.md} and
 * {@code docs/adr/0010-deterministic-randomness.md}.
 *
 * <p>A settlement does not tick. It is state that other systems read and update at their own coarse
 * cadence; nothing iterates settlements per Minecraft tick merely because they exist. See
 * {@code docs/adr/0004-settlements.md}, {@code docs/adr/0007-population.md} and
 * {@code docs/adr/0009-subsistence-capacity.md}.
 *
 * @param id stable identity, allocated by {@link Settlements}
 * @param name display name; stripped on construction
 * @param foundedAt the simulation time the settlement came into existence
 * @param location the settlement's anchor position in the world
 * <p>The resource ledger is the settlement's own account of what it holds. It is a different kind of
 * statement from subsistence capacity and the two are deliberately not reconciled here: capacity is
 * an abstract limit on how many people current conditions sustain, a number the drift subsystem
 * moves slowly and the population step follows, while a ledger is a count of things the settlement
 * is credited and debited, which no subsystem moves and no rule about people consults. A ledger of
 * food is not a food supply, and food is not what capacity is made of. See
 * {@code docs/adr/0009-subsistence-capacity.md} and {@code docs/adr/0022-resource-ledger.md}.
 *
 * @param population current population; always non-negative
 * @param subsistenceCapacity how many people the settlement's conditions currently sustain; never negative
 * @param resources what the settlement holds; empty for a new or legacy settlement, never null
 */
public record Settlement(
        SettlementId id, String name, SimulationTime foundedAt, WorldPosition location, long population,
        long subsistenceCapacity, ResourceLedger resources) {

    /** Longest accepted name, before stripping. */
    public static final int MAX_NAME_LENGTH = 64;

    /** Population assigned to a new settlement and to a legacy save with no population field. */
    public static final long INITIAL_POPULATION = 100L;

    /**
     * Capacity assigned to a new settlement and to a legacy save with no capacity field.
     *
     * <p>The founding default is greater than {@link #INITIAL_POPULATION} so a new settlement has
     * room for autonomous growth to be observed.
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
     * Convenience constructor for a newly founded settlement: the founding population and the
     * founding capacity. Persisted settlements are decoded with the canonical constructor so their
     * saved numbers are retained.
     */
    public Settlement(SettlementId id, String name, SimulationTime foundedAt, WorldPosition location) {
        this(id, name, foundedAt, location, INITIAL_POPULATION, INITIAL_CAPACITY, ResourceLedger.EMPTY);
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
        this(id, name, foundedAt, location, population, subsistenceCapacity, ResourceLedger.EMPTY);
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
     * The internal immutable replacement used only by the settlement population simulation. There
     * is deliberately no public setter and no general-purpose mutation API. Capacity has its own
     * package-private replacement below, so neither field is writable by a command or any caller
     * outside this package.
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
    private static String validateName(String name) {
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
