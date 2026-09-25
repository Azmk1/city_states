package com.citystates.neoforge;

import net.minecraft.world.entity.EntityType;
import net.minecraft.world.level.Level;
import net.minecraft.world.entity.npc.villager.Villager;

/**
 * The physical costume for one logical person.
 *
 * <p>This subclass exists only so an entity tick can recognise City States projections without
 * inspecting every ordinary villager. It contains no authoritative state and no AI; the logical
 * {@link com.citystates.simulation.person.Person} remains in the pure simulation.
 */
public final class PersonProjectionEntity extends Villager {

    public PersonProjectionEntity(EntityType<? extends Villager> entityType, Level level) {
        super(entityType, level);
    }

}
