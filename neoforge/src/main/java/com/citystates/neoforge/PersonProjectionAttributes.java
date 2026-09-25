package com.citystates.neoforge;

import net.neoforged.neoforge.event.entity.EntityAttributeCreationEvent;

/** Gives the custom villager costume the same minimal attribute set as a vanilla villager. */
final class PersonProjectionAttributes {

    private PersonProjectionAttributes() {
    }

    static void register(EntityAttributeCreationEvent event) {
        event.put(CityStatesMod.PERSON_PROJECTION.get(), PersonProjectionEntity.createAttributes().build());
    }
}
