package com.adventurersmod.adapter;

import com.adventurersmod.AdventurersMod;
import com.adventurersmod.dialogue.content.ContentLibrary;
import java.io.Reader;
import java.util.*;
import net.minecraft.resources.Identifier;
import net.minecraft.server.packs.resources.ResourceManager;
import net.minecraft.server.packs.resources.ResourceManagerReloadListener;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.AddServerReloadListenersEvent;

/**
 * Datapacks (and other mods) can add or override dialogue content without code: any JSON under
 * data/<namespace>/adventurers_dialogue/ is merged over the bundled defaults on every /reload.
 */
@EventBusSubscriber(modid = AdventurersMod.MODID)
public final class ContentReload implements ResourceManagerReloadListener {
    @SubscribeEvent public static void add(AddServerReloadListenersEvent e) {
        e.addListener(Identifier.fromNamespaceAndPath(AdventurersMod.MODID, "dialogue"), new ContentReload());
    }
    @Override public void onResourceManagerReload(ResourceManager rm) {
        ContentLibrary lib = ContentLibrary.loadDefaults();
        int n = 0;
        for (var e : new TreeMap<>(rm.listResources("adventurers_dialogue", id -> id.getPath().endsWith(".json"))).entrySet()) {
            try (Reader r = e.getValue().openAsReader()) { lib.load(e.getKey().toString(), r); n++; }
            catch (Exception ex) { lib.loadErrors.add(e.getKey() + ": " + ex.getMessage()); }
        }
        DialogueService.setContent(lib);
        if (!lib.loadErrors.isEmpty()) lib.loadErrors.forEach(err -> AdventurersMod.LOG.warn("Dialogue content: {}", err));
        AdventurersMod.LOG.info("Loaded dialogue content: {} goals, {} strategies, {} constructions ({} datapack files)", lib.goals.size(), lib.strategies.size(), lib.constructions.size(), n);
    }
}
