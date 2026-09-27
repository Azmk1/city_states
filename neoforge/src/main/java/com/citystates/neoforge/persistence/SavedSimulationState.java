package com.citystates.neoforge.persistence;

import com.citystates.neoforge.CityStatesMod;
import com.citystates.simulation.data.SimulationData;
import java.util.Objects;
import net.minecraft.resources.Identifier;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraft.world.level.saveddata.SavedDataType;

/**
 * Server-wide, versioned persistence for the simulation — <b>the read path</b>.
 *
 * <p>Attached to the {@code MinecraftServer} rather than to a level, because the simulation is a
 * property of the world as a whole, not of a dimension. It lands in
 * {@code <world>/data/citystates/simulation.dat}.
 *
 * <p>The on-disk shape is owned by {@link SimulationData}; this class is only the Minecraft-side
 * shell that carries it (registration and codec), so it holds no fields of its own beyond the value.
 * That is deliberate: every field this class declared would be a second place the schema could drift.
 *
 * <p><b>This class does not write the file any more.</b> The game's saved-data machinery encodes a
 * document in full, on the server thread, before anything reaches the disk, which at a million
 * identities is seconds of stall; the write path is
 * {@link SimulationPersistenceService} instead, which prepares the next file in the background and
 * commits it with one atomic rename. See {@code docs/adr/0033-prepared-monolithic-persistence.md}.
 *
 * <p>What remains here is the <i>load</i> half, which the game's own storage is genuinely good at:
 * resolving the path from the registered type, reading the tag, and handing the payload to the codec.
 * Because the write path is elsewhere, this record must stay <b>clean</b> — an undirtied record is a
 * record the game's flush skips — and {@link #keepClean} is how the server guarantees that. The one
 * way it becomes dirty without anybody asking is the storage creating a record for a file that is
 * missing or unreadable, which is exactly why the guarantee is made explicitly rather than assumed.
 */
public final class SavedSimulationState extends SavedData {

    public static final SavedDataType<SavedSimulationState> TYPE = new SavedDataType<>(
            Identifier.fromNamespaceAndPath(CityStatesMod.MOD_ID, "simulation"),
            SavedSimulationState::new,
            SimulationDataCodec.CODEC.xmap(SavedSimulationState::new, SavedSimulationState::data));

    private SimulationData data;

    /** A brand new, empty state. Used when a world has never been simulated. */
    public SavedSimulationState() {
        this(SimulationData.fresh());
    }

    private SavedSimulationState(SimulationData data) {
        this.data = Objects.requireNonNull(data, "data");
    }

    /** Exactly what is (or will be) on disk. */
    public SimulationData data() {
        return data;
    }

    /**
     * Clears the dirty flag, so the game's flush does not encode and write this file.
     *
     * <p>There is exactly one reason it is ever needed, and it is not an accident: the storage marks a
     * record dirty when it has to <i>create</i> one, which it does for a file that is missing or
     * unreadable. The first case is harmless — a fresh document written by the game would contain an
     * empty world, which is what the missing file meant anyway — but the second is not: an unreadable
     * file whose record is left dirty gets overwritten by an empty document at the next flush, which is
     * the opposite of the documented policy that an unreadable save is preserved for inspection. So the
     * server clears the flag both when it starts and inside every flush, before the game's storage looks
     * at it.
     */
    public void keepClean() {
        setDirty(false);
    }
}
