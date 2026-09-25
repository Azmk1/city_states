package com.citystates.neoforge;

import com.citystates.simulation.WorldView;
import java.util.Objects;
import net.minecraft.server.level.ServerLevel;

/**
 * The only implementation of {@link WorldView}: a thin adapter over the overworld.
 *
 * <p>Every method here must stay read-only and cheap. If a method would need to search, load or
 * iterate something, it does not belong on this class: the simulation's answer to "I need to know
 * about many positions" is an index it maintains itself, not a query that walks the world.
 */
final class MinecraftWorldView implements WorldView {

    private final ServerLevel overworld;

    MinecraftWorldView(ServerLevel overworld) {
        this.overworld = Objects.requireNonNull(overworld, "overworld");
    }

    @Override
    public long worldGameTime() {
        return overworld.getGameTime();
    }

    @Override
    public boolean isChunkLoaded(int chunkX, int chunkZ) {
        // hasChunk reports what is already loaded; it never forces a load, which is the whole
        // point of this call being allowed at all.
        return overworld.getChunkSource().hasChunk(chunkX, chunkZ);
    }
}
