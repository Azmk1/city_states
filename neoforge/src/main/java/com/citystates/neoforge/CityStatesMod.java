package com.citystates.neoforge;

import com.mojang.logging.LogUtils;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.MobCategory;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.ModContainer;
import net.neoforged.fml.common.Mod;
import net.neoforged.neoforge.registries.DeferredHolder;
import net.neoforged.neoforge.registries.DeferredRegister;
import org.slf4j.Logger;

/**
 * Mod entry point.
 *
 * <p>This class deliberately does almost nothing. Everything that has to happen per world or per
 * tick lives in {@link ServerSimulation}, which is registered on the game event bus, so that the
 * mod's lifecycle is visible in one file instead of being spread across the entry point.
 *
 * <p>The only client-side class is the renderer for the physical person projection. The simulation
 * remains server-authoritative and no logical state originates on the client.
 */
@Mod(CityStatesMod.MOD_ID)
public final class CityStatesMod {

    /** Must match {@code mod_id} in gradle.properties and the mods.toml it produces. */
    public static final String MOD_ID = "citystates";

    public static final Logger LOGGER = LogUtils.getLogger();

    private static final DeferredRegister.Entities ENTITY_TYPES = DeferredRegister.createEntities(MOD_ID);

    static final DeferredHolder<EntityType<?>, EntityType<PersonProjectionEntity>> PERSON_PROJECTION =
            ENTITY_TYPES.registerEntityType(
                    "person_projection",
                    PersonProjectionEntity::new,
                    MobCategory.MISC,
                    builder -> builder.sized(0.6F, 1.95F).eyeHeight(1.62F).clientTrackingRange(10).fireImmune());

    public CityStatesMod(IEventBus modEventBus, ModContainer modContainer) {
        ENTITY_TYPES.register(modEventBus);
        modEventBus.addListener(PersonProjectionAttributes::register);
        LOGGER.info("City States loaded. Simulation is server-authoritative; see docs/architecture notes.");
    }
}
