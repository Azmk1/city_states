package com.citystates.neoforge.persistence;

import com.citystates.neoforge.CityStatesMod;
import com.citystates.simulation.data.SimulationData;
import java.util.Objects;
import net.minecraft.resources.Identifier;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraft.world.level.saveddata.SavedDataType;

/**
 * Server-wide, versioned persistence for the simulation.
 *
 * <p>Attached to the {@code MinecraftServer} rather than to a level, because the simulation is a
 * property of the world as a whole, not of a dimension. It lands in
 * {@code <world>/data/citystates/simulation.dat}.
 *
 * <p>The on-disk shape is owned by {@link SimulationData}; this class is only the Minecraft-side
 * shell that carries it (registration, dirty flag, codec), so it holds no fields of its own beyond
 * the value. That is deliberate: every field this class declared would be a second place the schema
 * could drift.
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
     * Writes new data back to the world store, marking the state dirty only if something actually
     * changed so that an idle server does not rewrite the file once a minute forever.
     */
    public void applyData(SimulationData newData) {
        Objects.requireNonNull(newData, "newData");
        if (newData.equals(data)) {
            return;
        }
        this.data = newData;
        setDirty();
    }
}
