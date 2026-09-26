package com.citystates.simulation;

import com.citystates.simulation.building.Buildings;
import com.citystates.simulation.history.WorldHistory;
import com.citystates.simulation.household.Households;
import com.citystates.simulation.person.Persons;
import com.citystates.simulation.settlement.Settlements;
import java.util.Objects;

/**
 * Everything a subsystem is allowed to see while ticking: the current simulation time, the
 * read-only view of the world, the world's settlements, its history, and its random source.
 *
 * <p>Subsystems receive the context rather than reaching for singletons, which keeps the core
 * testable and keeps "who can touch the world" answerable by reading one type.
 *
 * <p>The random source is here because it is part of the world's state, not a service: it is
 * rebuilt from the persisted seed on every load, and handing it out through the context is what
 * stops a subsystem from reaching for a global generator that two worlds would share.
 *
 * <p>Future shared services (id allocator, persistence handles) belong here too, so that they gain a
 * single documented home instead of being passed around ad hoc.
 */
public final class SimulationContext {

    private final WorldView world;
    private final Settlements settlements;
    private final Persons persons;
    private final Buildings buildings;
    private final Households households;
    private final WorldHistory history;
    private final SimulationRandom random;
    private SimulationTime time;

    public SimulationContext(SimulationTime time, WorldView world, Settlements settlements, WorldHistory history,
            SimulationRandom random, Persons persons, Buildings buildings, Households households) {
        this.time = Objects.requireNonNull(time, "time");
        this.world = Objects.requireNonNull(world, "world");
        this.settlements = Objects.requireNonNull(settlements, "settlements");
        this.persons = Objects.requireNonNull(persons, "persons");
        this.buildings = Objects.requireNonNull(buildings, "buildings");
        this.households = Objects.requireNonNull(households, "households");
        this.history = Objects.requireNonNull(history, "history");
        this.random = Objects.requireNonNull(random, "random");
    }

    /** Compatibility constructor for simulations that do not own households. */
    public SimulationContext(SimulationTime time, WorldView world, Settlements settlements, WorldHistory history,
            SimulationRandom random, Persons persons, Buildings buildings) {
        this(time, world, settlements, history, random, persons, buildings, Households.empty());
    }

    /** Compatibility constructor for simulations that do not own buildings. */
    public SimulationContext(SimulationTime time, WorldView world, Settlements settlements, WorldHistory history,
            SimulationRandom random, Persons persons) {
        this(time, world, settlements, history, random, persons, Buildings.empty(), Households.empty());
    }

    /** Compatibility constructor for simulations that do not own people. */
    public SimulationContext(SimulationTime time, WorldView world, Settlements settlements, WorldHistory history,
            SimulationRandom random) {
        this(time, world, settlements, history, random, Persons.empty(), Buildings.empty(),
                Households.empty());
    }

    /** A context whose randomness comes from the documented default seed. */
    public SimulationContext(SimulationTime time, WorldView world, Settlements settlements, WorldHistory history) {
        this(time, world, settlements, history,
                new SimulationRandom(com.citystates.simulation.data.SimulationData.DEFAULT_SEED),
                Persons.empty(), Buildings.empty(), Households.empty());
    }

    /**
     * The world's deterministic random source, rebuilt from the persisted seed.
     *
     * <p>Stateless and immutable, so handing the same one to every subsystem on every tick costs
     * nothing and shares no mutable state between them.
     */
    public SimulationRandom random() {
        return random;
    }

    /** The current simulation time, as of the tick being processed. */
    public SimulationTime time() {
        return time;
    }

    /** The read-only view of the game world. */
    public WorldView world() {
        return world;
    }

    /**
     * The world's settlements.
     *
     * <p>Reachable while ticking, but not ticked: a settlement is state that future subsystems will
     * read and change, not a system with a cadence of its own. Reading settlements is cheap;
     * iterating all of them on every tick is not, and is the thing to keep out of this design. See
     * {@code docs/adr/0004-settlements.md}.
     */
    public Settlements settlements() {
        return settlements;
    }

    /** The world's people. People are state and are never advanced merely because they exist. */
    public Persons persons() {
        return persons;
    }

    /**
     * The world's buildings. Like people, they are state and are never advanced merely by existing:
     * a building's projection advances only when the glue asks for work and reports what it found.
     */
    public Buildings buildings() {
        return buildings;
    }

    /**
     * The world's households. State like the rest: nothing here ticks, and a household exists with
     * no materialized person, no projected home and no loaded chunk anywhere near it.
     */
    public Households households() {
        return households;
    }

    /**
     * The world's history.
     *
     * <p>Appendable from anywhere in the simulation, because recording that something happened is
     * what a subsystem does. Reading it costs a copy, so read it when there is a reason to, not
     * every tick.
     */
    public WorldHistory history() {
        return history;
    }

    /**
     * Moves the clock. Called only by {@link WorldSimulation} so that time advances in exactly
     * one place, including when a persisted clock is restored.
     */
    void setTime(SimulationTime newTime) {
        this.time = Objects.requireNonNull(newTime, "newTime");
    }
}
