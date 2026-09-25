package com.citystates.simulation.building;

import java.util.Objects;
import java.util.Optional;

/**
 * What the world was found to hold at one blueprint cell, reported back to the core.
 *
 * <p>This is the whole of the core's contact with physical blocks: an index into the building's
 * blueprint and either the kind found there or nothing at all. There is no block object, no chunk
 * and no coordinate, so nothing Minecraft-shaped crosses into the model.
 *
 * <p>The empty case is load-bearing rather than an error. It means the glue could not see the cell
 * — in practice, its chunk is not loaded — and it is the reason the projection never has to ask
 * for a chunk: an unavailable cell is skipped, is not confirmed, and is simply not this cycle's
 * work. See {@code docs/adr/0011-building-projection.md}.
 *
 * @param cellIndex the cell's position in the building's blueprint order
 * @param observedBlock the kind found there, or empty when the cell could not be observed
 */
public record CellObservation(int cellIndex, Optional<BlockKind> observedBlock) {

    public CellObservation {
        if (cellIndex < 0) {
            throw new IllegalArgumentException("cellIndex must not be negative but was " + cellIndex);
        }
        Objects.requireNonNull(observedBlock, "observedBlock");
    }

    /** The cell was visible and held this kind. */
    public static CellObservation of(int cellIndex, BlockKind block) {
        return new CellObservation(cellIndex, Optional.of(Objects.requireNonNull(block, "block")));
    }

    /**
     * The cell could not be observed, almost always because its chunk is not loaded.
     *
     * <p>Reporting this is how the glue avoids force-loading: the answer costs nothing, asks the
     * server for nothing, and leaves the cell for a later cycle.
     */
    public static CellObservation unavailable(int cellIndex) {
        return new CellObservation(cellIndex, Optional.empty());
    }

    /** Whether the cell was actually seen. */
    public boolean isAvailable() {
        return observedBlock.isPresent();
    }
}
