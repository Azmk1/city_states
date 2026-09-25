package com.citystates.simulation.settlement;

import com.citystates.simulation.SimulationTime;
import com.citystates.simulation.WorldPosition;
import java.util.Objects;

/**
 * A persistent settlement identity and the state that belongs to it.
 *
 * <p>Subsistence capacity is an abstract limit on how many people the settlement's current conditions
 * can sustainably support. It is deliberately not a food inventory or an economic model. Population
 * moves one person towards it once per simulated day, which is the smallest causal relationship the
 * simulation can carry. See {@code docs/adr/0009-subsistence-capacity.md}.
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
 * @param population current population; always non-negative
 * @param subsistenceCapacity how many people the settlement's conditions currently sustain; never negative
 */
public record Settlement(
        SettlementId id, String name, SimulationTime foundedAt, WorldPosition location, long population,
        long subsistenceCapacity) {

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
     * Convenience constructor for a newly founded settlement: the founding population and the
     * founding capacity. Persisted settlements are decoded with the canonical constructor so their
     * saved numbers are retained.
     */
    public Settlement(SettlementId id, String name, SimulationTime foundedAt, WorldPosition location) {
        this(id, name, foundedAt, location, INITIAL_POPULATION, INITIAL_CAPACITY);
    }

    public Settlement {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(foundedAt, "foundedAt");
        Objects.requireNonNull(location, "location");
        name = validateName(name);
        if (population < 0L) {
            throw new IllegalArgumentException("population must not be negative but was " + population);
        }
        if (subsistenceCapacity < 0L) {
            throw new IllegalArgumentException(
                    "subsistence capacity must not be negative but was " + subsistenceCapacity);
        }
    }

    /**
     * The internal immutable replacement used only by the settlement population simulation. There
     * is deliberately no public setter and no general-purpose mutation API, and in particular no
     * way to change subsistence capacity: nothing in the simulation can change it yet, and an
     * operation that could would be one nobody had earned.
     */
    Settlement withPopulation(long newPopulation) {
        return newPopulation == population
                ? this
                : new Settlement(id, name, foundedAt, location, newPopulation, subsistenceCapacity);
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
