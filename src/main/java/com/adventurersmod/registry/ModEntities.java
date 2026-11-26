package com.adventurersmod.registry;

import com.adventurersmod.AdventurersMod;
import com.adventurersmod.entity.Adventurer;
import net.minecraft.core.registries.Registries;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.MobCategory;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.neoforged.neoforge.event.entity.EntityAttributeCreationEvent;
import net.neoforged.neoforge.registries.DeferredHolder;
import net.neoforged.neoforge.registries.DeferredRegister;

public final class ModEntities {
    public static final DeferredRegister.Entities ENTITIES = DeferredRegister.createEntities(AdventurersMod.MODID);

    public static final DeferredHolder<EntityType<?>, EntityType<Adventurer>> ADVENTURER = ENTITIES.registerEntityType("adventurer", Adventurer::new, MobCategory.MISC,
        b -> b.sized(0.6F, 1.8F).eyeHeight(1.62F).clientTrackingRange(10).updateInterval(2));

    public static void attributes(EntityAttributeCreationEvent e) {
        e.put(ADVENTURER.get(), Mob.createMobAttributes()
            .add(Attributes.MAX_HEALTH, 20.0)
            .add(Attributes.MOVEMENT_SPEED, 0.3)
            .add(Attributes.ATTACK_DAMAGE, 1.0)
            .add(Attributes.ATTACK_SPEED, 4.0)
            .add(Attributes.FOLLOW_RANGE, 48.0)
            .add(Attributes.ARMOR, 0.0)
            .add(Attributes.ARMOR_TOUGHNESS, 0.0)
            .add(Attributes.LUCK, 0.0)
            .add(Attributes.BLOCK_INTERACTION_RANGE, 4.5)
            .add(Attributes.ENTITY_INTERACTION_RANGE, 3.0)
            .add(Attributes.STEP_HEIGHT, 0.6)
            .build());
    }
    private ModEntities() {}
}
