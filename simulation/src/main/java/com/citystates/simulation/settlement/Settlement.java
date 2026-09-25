package com.citystates.simulation.settlement;

import com.citystates.simulation.SimulationTime;
import com.citystates.simulation.WorldPosition;
import java.util.Objects;

/**
 * A settlement, at the smallest size that is still honest.
 *
 * <p>It has identity, a name, when it was founded, where it is, and its current population. Nothing
 * else: resources, buildings, jobs, territory, politics and history all belong to future work, and
 * inventing their shape now would mean guessing at systems that have not been thought about yet.
 * This type is immutable and self-validating; population changes replace a settlement through the
 * simulation rather than mutating this value.
 *
 * <p>A settlement does not tick. It is state that other systems read and update at their own coarse
 * cadence; nothing iterates settlements per Minecraft tick merely because they exist. See
 * {@code docs/adr/0004-settlements.md} and {@code docs/adr/0007-population.md}.
 *
 * @param id stable identity, allocated by {@link Settlements}
 * @param name display name; stripped on construction
 * @param foundedAt the simulation time the settlement came into existence
 * @param location the settlement's anchor position in the world
 * @param population current population; always non-negative
 */
public record Settlement(
        SettlementId id, String name, SimulationTime foundedAt, WorldPosition location, long population) {

    /** Longest accepted name, before stripping. */
    public static final int MAX_NAME_LENGTH = 64;

    /** Population assigned to a new settlement and to a legacy save with no population field. */
    public static final long INITIAL_POPULATION = 100L;

    /**
     * Compatibility/convenience constructor for a newly founded settlement. Persisted settlements
     * are decoded with the canonical constructor so their saved population is retained.
     */
    public Settlement(SettlementId id, String name, SimulationTime foundedAt, WorldPosition location) {
        this(id, name, foundedAt, location, INITIAL_POPULATION);
    }

    public Settlement {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(foundedAt, "foundedAt");
        Objects.requireNonNull(location, "location");
        name = validateName(name);
        if (population < 0L) {
            throw new IllegalArgumentException("population must not be negative but was " + population);
        }
    }

    /**
     * An internal immutable replacement used only by the settlement population simulation. There
     * is deliberately no public setter or general-purpose population mutation API.
     */
    Settlement withPopulation(long newPopulation) {
        return newPopulation == population
                ? this
                : new Settlement(id, name, foundedAt, location, newPopulation);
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
