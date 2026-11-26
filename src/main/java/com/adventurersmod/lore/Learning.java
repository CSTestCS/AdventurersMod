package com.adventurersmod.lore;

import com.adventurersmod.adapter.DialogueService;
import com.adventurersmod.entity.Adventurer;
import com.adventurersmod.persona.*;
import com.adventurersmod.world.Chronicle;
import java.util.*;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.*;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.structure.Structure;
import net.minecraft.world.level.levelgen.structure.StructureStart;

/**
 * How adventurers come to understand the world — including content from mods they've never seen.
 * Unfamiliar things provoke curiosity; one or two painful encounters teach danger; looting teaches value;
 * conversation spreads all of it (as reported, less certain knowledge), and widely shared knowledge becomes
 * common knowledge that new adventurers grow up with.
 */
public final class Learning {
    private Learning() {}

    public static ThingKnowledge observe(Adventurer a, LivingEntity e) {
        String key = WorldKnowledge.key(e.getType());
        ThingKnowledge k = a.persona.lore.get(key);
        long now = a.now();
        if (k == null) {
            k = a.persona.lore(key, e.getType().getDescription().getString().toLowerCase(Locale.ROOT));
            k.firstSeen = now; k.source = "INFERRED"; k.confidence = 0.15; k.danger = WorldKnowledge.inferredDanger(e);
            k.understood = !k.isModded();
            Chronicle.inheritCommonKnowledge(a, key);
            if (!k.understood && a.level() instanceof ServerLevel sl) {
                a.persona.remember(new MemoryEvent(now, "saw_new", key, k.name, 0.4, 0.1));
                var mood = a.persona.moodObj(); mood.add("surprise", 0.5 * a.persona.trait("curiosity") + 0.2); a.persona.storeMood(mood);
                DialogueService.wonderAt(a, sl, e);
            }
        }
        if (now - k.lastSeen > 200) k.encounters++;
        k.lastSeen = now;
        return k;
    }

    public static void onHurtBy(Adventurer a, LivingEntity attacker, float dmg) {
        if (attacker instanceof Adventurer || attacker instanceof net.minecraft.world.entity.player.Player) return;
        ThingKnowledge k = observe(a, attacker);
        k.hitsTaken++;
        k.danger = clamp(k.danger + dmg / a.getMaxHealth() * 0.9 + 0.08);
        k.confidence = clamp(k.confidence + 0.3);
        k.source = "FIRSTHAND"; k.understood = true; k.sourceName = null;
        for (String s : a.mind.perception.structuresHere) { ThingKnowledge st = a.persona.lore(s, WorldKnowledge.structureNoun(s)); st.danger = clamp(st.danger + dmg / 40.0); st.confidence = clamp(st.confidence + 0.1); }
        Chronicle.contribute(a, k);
    }

    public static void onKilled(Adventurer a, LivingEntity victim) {
        if (victim instanceof Adventurer || victim instanceof net.minecraft.world.entity.player.Player) return;
        ThingKnowledge k = observe(a, victim);
        k.kills++; k.understood = true;
        k.confidence = clamp(k.confidence + 0.1);
        // Beating something without trouble tempers fear of it, a little.
        if (a.getHealth() > a.getMaxHealth() * 0.7) k.danger = clamp(k.danger - 0.03);
        a.persona.kills++;
        a.persona.remember(new MemoryEvent(a.now(), "defeated", k.key, k.name, 0.25, 0.4));
    }

    /** Someone (adventurer) died in view: their killer is now known to be dangerous. */
    public static void onWitnessDeath(Adventurer a, Adventurer victim, Entity killer) {
        if (killer instanceof LivingEntity le && !(killer instanceof Adventurer) && !(killer instanceof net.minecraft.world.entity.player.Player)) {
            ThingKnowledge k = observe(a, le);
            k.danger = clamp(k.danger + 0.5); k.confidence = clamp(k.confidence + 0.4); k.deathsCaused++; k.understood = true; k.source = "FIRSTHAND";
            Chronicle.contribute(a, k);
        }
    }

    public static void onItemObtained(Adventurer a, ItemStack s) {
        String key = ItemValues.key(s);
        ThingKnowledge k = a.persona.lore.get(key);
        if (k == null) {
            k = a.persona.lore(key, ItemValues.displayName(s).toLowerCase(Locale.ROOT));
            k.firstSeen = a.now(); k.source = "FIRSTHAND";
            if (k.isModded()) a.persona.remember(new MemoryEvent(a.now(), "found_new_item", key, k.name, 0.3, 0.4));
        }
        double worth = ItemValues.worth(s.copyWithCount(1));
        k.value = clamp(Math.max(k.value, Math.min(1, worth / 20)));
        k.confidence = clamp(k.confidence + 0.2); k.understood = true; k.encounters++; k.lastSeen = a.now();
    }

    public static boolean isUnfamiliarBlock(Adventurer a, BlockState s) {
        String key = WorldKnowledge.key(s.getBlock());
        return !WorldKnowledge.namespace(key).equals("minecraft") && !a.persona.lore.containsKey(key);
    }
    public static void examineBlock(Adventurer a, BlockState s) {
        String key = WorldKnowledge.key(s.getBlock());
        ThingKnowledge k = a.persona.lore(key, s.getBlock().getName().getString().toLowerCase(Locale.ROOT));
        k.firstSeen = a.now(); k.encounters++; k.understood = true; k.confidence = 0.5;
        k.value = WorldKnowledge.isBuildingMaterial(s) ? 0.2 : 0.1;
    }

    /** Structures the adventurer is currently inside; first entries are remembered and become places. */
    public static Set<String> structuresAt(Adventurer a, ServerLevel level) {
        Set<String> out = new HashSet<>();
        BlockPos pos = a.blockPosition();
        var sm = level.structureManager();
        for (Structure s : sm.getAllStructuresAt(pos).keySet()) {
            StructureStart st = sm.getStructureAt(pos, s);
            if (st == null || !st.isValid()) continue;
            String key = WorldKnowledge.key(level, s);
            out.add(key);
            ThingKnowledge k = a.persona.lore.get(key);
            if (k == null) {
                k = a.persona.lore(key, WorldKnowledge.structureNoun(key)); k.firstSeen = a.now(); k.source = "FIRSTHAND"; k.confidence = 0.2;
                Chronicle.inheritCommonKnowledge(a, key);
            }
            k.encounters++; k.lastSeen = a.now();
            var bb = st.getBoundingBox();
            String placeKey = key + "@" + bb.getCenter().toShortString();
            PlaceMemory pm = a.persona.places.get(placeKey);
            if (pm == null) {
                pm = new PlaceMemory(placeKey, "structure", k.name, level.dimension().identifier().toString(), bb.getCenter().getX(), bb.minY(), bb.getCenter().getZ());
                pm.structureId = key; a.persona.places.put(placeKey, pm);
                a.persona.remember(new MemoryEvent(a.now(), "explored", key, k.name, 0.35, 0.3));
                a.persona.improveSkill("exploration", 0.01);
            }
            pm.lastVisited = a.now();
        }
        return out;
    }

    /** Looted something valuable inside a structure: structures of this kind are worth visiting. */
    public static void onLootFound(Adventurer a, double worth) {
        for (String s : a.mind.perception.structuresHere) {
            ThingKnowledge k = a.persona.lore(s, WorldKnowledge.structureNoun(s));
            k.loot = clamp(k.loot * 0.7 + Math.min(1, worth / 25) * 0.5 + 0.05);
            k.confidence = clamp(k.confidence + 0.25); k.understood = true; k.source = "FIRSTHAND";
            Chronicle.contribute(a, k);
            a.persona.remember(new MemoryEvent(a.now(), "found_loot", s, k.name, 0.4, 0.7));
        }
    }

    /**
     * Knowledge transfer during conversation: the listener adopts the teller's knowledge as reported, with
     * confidence scaled by trust in the teller, never upgrading what they already know firsthand.
     */
    public static boolean share(Adventurer teller, Adventurer listener, ThingKnowledge fact) {
        RelationshipRecord r = listener.persona.relation(teller.getUUID());
        double trust = r == null ? 0.35 : r.trust;
        ThingKnowledge mine = listener.persona.lore.get(fact.key);
        double conf = fact.confidence * (0.4 + 0.5 * trust);
        if (mine != null && "FIRSTHAND".equals(mine.source) && mine.confidence >= conf) return false;
        if (mine == null) { mine = listener.persona.lore(fact.key, fact.name); mine.firstSeen = listener.now(); }
        double w = conf / Math.max(0.05, conf + mine.confidence);
        mine.danger = mine.danger * (1 - w) + fact.danger * w;
        mine.loot = mine.loot * (1 - w) + fact.loot * w;
        mine.value = mine.value * (1 - w) + fact.value * w;
        mine.confidence = clamp(Math.max(mine.confidence, conf));
        if (!"FIRSTHAND".equals(mine.source)) { mine.source = "REPORTED"; mine.sourceName = teller.name(); }
        mine.understood = mine.understood || fact.understood;
        if (r != null) r.heardFrom.add(fact.key);
        return true;
    }

    static double clamp(double v) { return Math.max(0, Math.min(1, v)); }
}
