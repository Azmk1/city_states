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

    /** Advances this subsystem by one of its own intervals. */
    void tick(SimulationContext context);
}
