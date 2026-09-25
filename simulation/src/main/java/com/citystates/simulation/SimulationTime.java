package com.citystates.simulation;

/**
 * An immutable point on the simulation clock, measured in game ticks.
 *
 * <p>The tick is the only unit of time the simulation core understands. It is deliberately
 * not a {@code long} everywhere: handing a raw number around makes it easy to add a wall
 * clock, a real-world duration or a different world's tick count by accident.
 *
 * <p>{@link #TICKS_PER_DAY} mirrors the Minecraft day length. That is a world-model constant
 * (how long a day lasts), not a Minecraft API, so it belongs here rather than in the glue.
 */
public record SimulationTime(long tick) {

    /** Ticks in one in-game day at the default day length. */
    public static final long TICKS_PER_DAY = 24_000L;

    /** The start of a brand new world. */
    public static final SimulationTime ZERO = new SimulationTime(0L);

    public SimulationTime {
        if (tick < 0L) {
            throw new IllegalArgumentException("tick must not be negative but was " + tick);
        }
    }

    public static SimulationTime of(long tick) {
        return new SimulationTime(tick);
    }

    /** The next tick. */
    public SimulationTime advance() {
        return new SimulationTime(tick + 1L);
    }

    /** Whole days elapsed since the start of the world, day 0 being the first day. */
    public long day() {
        return tick / TICKS_PER_DAY;
    }

    /** Position within the current day, in {@code [0, TICKS_PER_DAY)}. */
    public long ticksIntoDay() {
        return tick % TICKS_PER_DAY;
    }
}
