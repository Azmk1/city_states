package com.citystates.simulation;

/**
 * Read-only view of the game world, implemented by the glue module.
 *
 * <p>This is a port, not a world wrapper. It exists so the core can ask narrow questions about
 * the world without knowing what a Minecraft level is.
 *
 * <p><b>Keep this interface narrow.</b> In particular, do not add methods that return
 * collections, streams or iterators over "all chunks", "all entities" or "all of anything".
 * Those signatures invite per-tick global scans and always-on chunk loading, which is exactly
 * what this project cannot afford at scale. If a subsystem needs to know about many positions,
 * it should own an incrementally maintained index and query that instead.
 *
 * <p>Every method must be safe to call from the server thread only.
 */
public interface WorldView {

    /**
     * The number of game ticks elapsed in the world, as counted by the game itself.
     *
     * <p>This is the game's own clock. It can jump (sleeping, {@code /time set}), so it is used
     * for reading world facts, never for driving simulation cadence; that is
     * {@link SimulationTime}'s job.
     */
    long worldGameTime();

    /**
     * Whether the chunk at the given chunk coordinates is currently loaded.
     *
     * <p>Answering this must never load the chunk. A simulation that force-loads chunks to
     * look at them is a simulation that will be asked to be turned off.
     */
    boolean isChunkLoaded(int chunkX, int chunkZ);
}
