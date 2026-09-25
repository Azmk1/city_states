package com.citystates.simulation.building;

import java.util.Objects;
import java.util.Optional;

/**
 * How far one building's physical projection has got, and why it stopped.
 *
 * <p>This is the entire persistent record of projection progress, and it is deliberately one bit
 * per blueprint cell plus a status. It is enough to resume a half-finished projection after a
 * restart and to report a conflict to an operator, and it is not enough to rebuild the structure —
 * which is correct, because the structure is not what the building <i>is</i>.
 *
 * <p><b>What a bit means.</b> A set bit means "the model has observed this cell already holding its
 * desired kind", which is the only thing that may be recorded. An unset bit means "not yet
 * confirmed", and the only states a projection accepts there are empty space and the desired kind:
 * empty space becomes a placement instruction, the desired kind becomes a confirmed cell, and
 * anything else is a conflict. So the bit <i>is</i> the cell's previous-state expectation, encoded
 * compactly, and a confirmed cell is never examined or written again.
 *
 * <p>Progress is therefore monotonic: bits are only ever added, a conflict is cleared by an
 * explicit request, and a completed projection stays completed. Nothing here can retract a
 * confirmed cell, so repeating projection work cannot undo or duplicate anything.
 */
public record BuildingProjection(long claimedMask, Status status, Optional<Conflict> conflict) {

    /**
     * The most work one projection cycle may examine, in cells.
     *
     * <p>This is the bound that keeps a building from becoming a server tick spike. It is part of
     * the projection's contract rather than a tuning knob in the glue, so it is stated in one place
     * and the per-cycle cost of a projection is checkable without launching a game.
     */
    public static final int MAX_CELLS_PER_CYCLE = 8;

    /** Where a projection stands. */
    public enum Status {

        /** Declared but never asked to be built. No cell has been confirmed. */
        NOT_STARTED("not_started"),

        /** Requested and advancing, bounded per cycle. */
        IN_PROGRESS("in_progress"),

        /**
         * Paused on a cell whose block was not what the projection expected. The cell was preserved
         * and the rest of the building waits, so one player's block cannot be ground away and does
         * not turn into an unbounded retry.
         */
        CONFLICTED("conflicted"),

        /** Every cell has been confirmed. Terminal: a later world edit is left alone. */
        COMPLETE("complete");

        private final String persistedId;

        Status(String persistedId) {
            this.persistedId = persistedId;
        }

        /** The name written to and read from the save file. */
        public String persistedId() {
            return persistedId;
        }

        /**
         * The status with the given persisted name.
         *
         * @throws IllegalArgumentException if no such status exists, so an unknown value in a save
         *     file is rejected as unreadable rather than guessed at
         */
        public static Status byPersistedId(String persistedId) {
            for (Status status : values()) {
                if (status.persistedId.equals(persistedId)) {
                    return status;
                }
            }
            throw new IllegalArgumentException("unknown building projection status: " + persistedId);
        }
    }

    /**
     * The one cell that stopped a projection, and what was actually there.
     *
     * <p>Coordinates are the cell's blueprint offsets, not world coordinates, so the record stays
     * meaningful if the building is ever inspected from a different place, and it names the kind
     * that was found rather than a Minecraft block.
     */
    public record Conflict(int x, int y, int z, BlockKind observed) {

        public Conflict {
            Objects.requireNonNull(observed, "observed");
        }

        @Override
        public String toString() {
            return "cell (" + x + "," + y + "," + z + ") already held " + observed;
        }
    }

    /** A building that has been declared but never projected. */
    public static BuildingProjection notStarted() {
        return new BuildingProjection(0L, Status.NOT_STARTED, Optional.empty());
    }

    public BuildingProjection {
        Objects.requireNonNull(status, "status");
        Objects.requireNonNull(conflict, "conflict");
        if ((status == Status.CONFLICTED) != conflict.isPresent()) {
            throw new IllegalArgumentException("status " + status + " and conflict "
                    + (conflict.isPresent() ? "present" : "absent") + " disagree");
        }
        if (status == Status.NOT_STARTED && claimedMask != 0L) {
            throw new IllegalArgumentException("an unstarted projection cannot have confirmed cells");
        }
    }

    /** Whether the cell at this blueprint index has been confirmed and will never be touched again. */
    public boolean isClaimed(int cellIndex) {
        if (cellIndex < 0) {
            throw new IllegalArgumentException("cellIndex must not be negative but was " + cellIndex);
        }
        return (claimedMask & (1L << cellIndex)) != 0L;
    }

    /** How many cells are confirmed. */
    public int confirmedCount() {
        return Long.bitCount(claimedMask);
    }

    public boolean isComplete() {
        return status == Status.COMPLETE;
    }

    /** Whether the poll should spend work on this building right now. */
    public boolean isProjecting() {
        return status == Status.IN_PROGRESS;
    }

    /**
     * Requested, or re-requested after a conflict.
     *
     * <p>Idempotent in the direction that matters: asking again while already projecting, or after
     * completing, changes nothing and clears no progress. Asking after a conflict resumes from the
     * exact cells already confirmed, which is what makes a fixed divergence recoverable without
     * rebuilding anything.
     */
    public BuildingProjection requested() {
        return switch (status) {
            case NOT_STARTED, CONFLICTED -> new BuildingProjection(claimedMask, Status.IN_PROGRESS,
                    Optional.empty());
            case IN_PROGRESS, COMPLETE -> this;
        };
    }

    /** Confirms one cell. Package-private: only the owning collection applies observations. */
    BuildingProjection claiming(int cellIndex) {
        if (status != Status.IN_PROGRESS) {
            throw new IllegalStateException("only a projecting building can confirm cells but was " + status);
        }
        if (isClaimed(cellIndex)) {
            return this;
        }
        return new BuildingProjection(claimedMask | (1L << cellIndex), Status.IN_PROGRESS, Optional.empty());
    }

    /** Pauses on a cell that held something unexpected, keeping every cell confirmed so far. */
    BuildingProjection conflicting(Conflict found) {
        if (status != Status.IN_PROGRESS) {
            throw new IllegalStateException("only a projecting building can conflict but was " + status);
        }
        return new BuildingProjection(claimedMask, Status.CONFLICTED, Optional.of(found));
    }

    /** Terminal state, reached only once every cell of the given blueprint is confirmed. */
    BuildingProjection completed(int cellCount) {
        if (confirmedCount() != cellCount) {
            throw new IllegalStateException("a projection of " + cellCount + " cells completed with "
                    + confirmedCount());
        }
        return new BuildingProjection(claimedMask, Status.COMPLETE, Optional.empty());
    }
}
