package com.citystates.neoforge;

import com.mojang.logging.LogUtils;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.ModContainer;
import net.neoforged.fml.common.Mod;
import org.slf4j.Logger;

/**
 * Mod entry point.
 *
 * <p>This class deliberately does almost nothing. Everything that has to happen per world or per
 * tick lives in {@link ServerSimulation}, which is registered on the game event bus, so that the
 * mod's lifecycle is visible in one file instead of being spread across the entry point.
 *
 * <p>There is no client-side class in this module yet. That is intentional: the simulation is
 * server-authoritative, and until it has something to render there is nothing to sync.
 */
@Mod(CityStatesMod.MOD_ID)
public final class CityStatesMod {

    /** Must match {@code mod_id} in gradle.properties and the mods.toml it produces. */
    public static final String MOD_ID = "citystates";

    public static final Logger LOGGER = LogUtils.getLogger();

    public CityStatesMod(IEventBus modEventBus, ModContainer modContainer) {
        LOGGER.info("City States loaded. Simulation is server-authoritative; see docs/architecture notes.");
    }
}
