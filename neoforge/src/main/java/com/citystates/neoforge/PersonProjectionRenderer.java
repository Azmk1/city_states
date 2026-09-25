package com.citystates.neoforge;

import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.EntityRenderersEvent;

/** Uses the vanilla villager renderer for the feature-specific person projection entity. */
@EventBusSubscriber(modid = CityStatesMod.MOD_ID, value = Dist.CLIENT)
public final class PersonProjectionRenderer {

    private PersonProjectionRenderer() {
    }

    @SubscribeEvent
    public static void registerRenderers(EntityRenderersEvent.RegisterRenderers event) {
        event.registerEntityRenderer(
                CityStatesMod.PERSON_PROJECTION.get(),
                net.minecraft.client.renderer.entity.VillagerRenderer::new);
    }
}
