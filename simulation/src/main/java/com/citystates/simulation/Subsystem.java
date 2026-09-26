package com.citystates.simulation;

/**
 * A self-contained part of the simulation (later: economy, demography, politics, warfare).
 *
 * <p>A subsystem owns its own state. It must not reach into another subsystem's state; if two
 * subsystems need to talk, that is a signal for an explicit message on the event log rather
 * than a shared field.
 *
 * <p>Implementations are registered once, at world load, and must be effectively immutable in
 * their structure while running: {@link WorldSimulation} iterates its subsystem list on the
 * server thread and never tolerates a subsystem being added or removed mid-tick.
 *
 * <p>This interface is intentionally small. Anything richer should be earned by a second
 * implementation that actually needs it.
 */
public interface Subsystem {

    /**
     * Stable identifier, used for diagnostics, ordering validation and future persistence keys.
     * Lowercase snake case, e.g. {@code "settlements"}.
     */
    String id();

    /**
     * How many ticks between runs, aligned so that the subsystem runs on ticks that are
     * multiples of this value. Defaults to 1, i.e. every tick.
     *
     * <p>Most systems should not tick every tick. A settlement growth pass that runs once per
     * in-game day returns {@code 24000}; one that runs every five seconds returns {@code 100}.
     * Declaring cadence here is how the project avoids paying for everything on every tick.
     */
    default long intervalTicks() {
        return 1L;
    }

    /**
     * Where this subsystem runs within a tick that several subsystems share.
     *
     * <p>Not a scheduler and not a dependency graph: there are no edges, no priorities and no
     * reordering. It is one coarse number, and {@link WorldSimulation} <b>refuses to start</b> if the
     * registered list is not non-decreasing in it. That turns "production happens before
     * consumption" from a comment about the order two names happen to be written in into something
     * the world checks at construction, which is the difference between a rule and an accident.
     *
     * <p>Subsystems that share a boundary and must observe each other's writes claim consecutive
     * numbers. Subsystems with no such requirement take the default and are simply never compared
     * against anything.
     *
     * <p>Why not a declaration of what each subsystem requires: a dependency graph is generalized
     * infrastructure, and the one relationship that actually exists is a pair of subsystems on a
     * shared daily boundary. Adding an edge type for a second relationship is the point at which it
     * would be worth having.
     */
    default int order() {
        return 0;
    }

    /** Advances this subsystem by one of its own intervals. */
    void tick(SimulationContext context);
}
