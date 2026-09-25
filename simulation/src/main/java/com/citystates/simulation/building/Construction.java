package com.citystates.simulation.building;

/**
 * How far one building's construction has got, in logical work.
 *
 * <p>This is the whole of a building's construction, and it is a pair of counters. That is
 * deliberate: the thing this slice has to prove is that a building can be <i>finished</i> while its
 * chunk is unloaded, and a counter needs nothing from the world to move. It does not ask what
 * chunk the building is in, whether a player is near, or whether a block is already there, so
 * there is no way for progress to stall because the world is not looking at it.
 *
 * <p><b>What the numbers are.</b> {@code work} is how much construction has been done and
 * {@code required} is how much the building needs. A building is complete exactly when they are
 * equal, which is a derived fact rather than a stored flag: two fields that could disagree are
 * worse than one field that is computed. "Not started", "in progress" and "complete" are likewise
 * derived in {@link Status}, for the same reason.
 *
 * <p><b>What this is not.</b> It is not labour, materials, cost, time or a schedule. A work unit is
 * an abstract step of an abstract process, advanced by
 * {@link ConstructionSubsystem} on a coarse cadence, and it deliberately has no cause to report:
 * a settlement's subsistence drift is explicit that it is a placeholder, and this is the same kind
 * of placeholder. There are no workers, no resources and no inventories to spend, and therefore
 * nothing here that could be read as a claim about how a building is really built. What it is good
 * for is the one property that matters here — a building reaches a terminal state with no physical
 * world involved at all, and the physical world is a strictly later, strictly separate step.
 *
 * <p>Progress is monotonic: {@link #advanced(long)} only ever adds, clamps at {@code required}, and
 * a complete building never moves again. Re-deriving a building from a save file therefore resumes
 * it exactly where it was, whether it was half built or finished.
 */
public record Construction(long work, long required) {

    /**
     * Work a V0 building needs before its projection may begin.
     *
     * <p>One number for every building, because there is exactly one blueprint and no second kind of
     * work to distinguish. It is persisted per building rather than looked up from the type, so a
     * building keeps the requirement it was declared under if that number ever changes, and so a
     * document can be decoded one field at a time. With the cadence in {@link ConstructionSubsystem}
     * this is three in-game hours from declaration to finished.
     */
    public static final long DEFAULT_REQUIRED_WORK = 3L;

    /** Where a building's construction stands, derived from its work rather than stored beside it. */
    public enum Status {

        /** Declared, and no construction pass has reached it yet. */
        NOT_STARTED("not started"),

        /** Some work done, and not all of it. */
        IN_PROGRESS("in progress"),

        /** All the required work is done. Terminal. */
        COMPLETE("complete");

        private final String label;

        Status(String label) {
            this.label = label;
        }

        /** How this status reads in a log line or a command. Never persisted: it is derived. */
        public String label() {
            return label;
        }
    }

    /** A building that has been declared and has had no work done on it yet. */
    public static Construction starting() {
        return new Construction(0L, DEFAULT_REQUIRED_WORK);
    }

    public Construction {
        if (required < 1L) {
            throw new IllegalArgumentException("a building must need some work, but needed " + required);
        }
        if (work < 0L) {
            throw new IllegalArgumentException("work must not be negative but was " + work);
        }
        if (work > required) {
            throw new IllegalArgumentException("work " + work + " exceeds the required " + required);
        }
    }

    /** Whether construction is finished, and the building may therefore be projected. */
    public boolean isComplete() {
        return work >= required;
    }

    /** Where this construction stands. Derived, so it can never contradict the counters. */
    public Status status() {
        if (isComplete()) {
            return Status.COMPLETE;
        }
        return work == 0L ? Status.NOT_STARTED : Status.IN_PROGRESS;
    }

    /**
     * The same construction with one pass of work applied.
     *
     * <p>Clamped rather than rejected at the ceiling, for the reason {@link
     * com.citystates.simulation.settlement.SubsistenceDriftSubsystem} clamps a capacity that has
     * reached its bound: a finished building must be a no-op, not an error and not a reason to keep
     * counting. A pass that adds nothing returns this same instance, so a world with nothing left to
     * build does not even look like it was modified.
     *
     * @param workThisRun how much work this pass did; must be positive
     */
    public Construction advanced(long workThisRun) {
        if (workThisRun < 1L) {
            throw new IllegalArgumentException("a construction pass must do work, but did " + workThisRun);
        }
        long moved = Math.min(required, work + workThisRun);
        return moved == work ? this : new Construction(moved, required);
    }
}
