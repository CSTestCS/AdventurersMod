package com.adventurersmod;

import com.adventurersmod.adapter.DialogueService;
import com.adventurersmod.registry.ModEntities;
import com.adventurersmod.task.ChunkLoading;
import com.mojang.logging.LogUtils;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.ModContainer;
import net.neoforged.fml.common.Mod;
import net.neoforged.fml.config.ModConfig;
import org.slf4j.Logger;

/**
 * Adventurers: lifelike, player-like people who already live in the world.
 * Server logic is registered through @EventBusSubscriber classes; this constructor wires mod-bus registries.
 */
@Mod(AdventurersMod.MODID)
public class AdventurersMod {
    public static final String MODID = "adventurers";
    public static final Logger LOG = LogUtils.getLogger();

    public AdventurersMod(IEventBus modBus, ModContainer container) {
        ModEntities.ENTITIES.register(modBus);
        modBus.addListener(ModEntities::attributes);
        modBus.addListener(ChunkLoading::register);
        container.registerConfig(ModConfig.Type.STARTUP, Config.SPEC);
        DialogueService.init();
    }
}
