package com.citystates.neoforge.persistence;

import com.citystates.simulation.data.SimulationSnapshot;
import java.io.IOException;
import java.nio.file.Path;

/**
 * The expensive half of persistence: turn a frozen generation into a durable candidate file.
 *
 * <p>One method, and deliberately the only seam in the design. It exists so that
 * {@link SimulationPersistenceService} can own the generation model, the queue discipline, the
 * promotion and the fallback — the parts that are about durability semantics — while this interface
 * owns the parts that are about NBT, gzip and fsync. The production implementation is
 * {@link CodecSavePreparer}; tests substitute their own to make a preparation slow, or to make it fail
 * at a chosen point, which is how the failure paths are tested without racing a real encoder.
 *
 * <p><b>What an implementation must promise.</b> A preparation writes a complete candidate file or
 * leaves the target as it was; it never leaves a partially written candidate behind, and it never
 * touches the authoritative file. Both are properties of {@code IOUtilities.writeNbtCompressed}, which
 * writes a temporary file beside the target, forces it, and moves it into place.
 *
 * <p>Nothing here reads or writes simulation state. A snapshot is immutable, and the only thing a
 * preparer may do with it is read it.
 */
@FunctionalInterface
public interface SavePreparer {

    /**
     * Writes a complete, durable candidate file for this generation.
     *
     * @param snapshot the frozen generation to prepare; never the live model
     * @param candidate the path to write, which is never the authoritative file
     * @throws IOException if the candidate could not be written or forced to disk
     */
    void prepare(SimulationSnapshot snapshot, Path candidate) throws IOException;
}
