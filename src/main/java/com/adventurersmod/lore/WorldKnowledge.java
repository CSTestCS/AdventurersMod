package com.adventurersmod.lore;

import net.minecraft.core.Holder;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.entity.*;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.animal.Animal;
import net.minecraft.world.entity.animal.equine.AbstractHorse;
import net.minecraft.world.entity.monster.Enemy;
import net.minecraft.world.level.block.*;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.structure.Structure;
import net.neoforged.neoforge.common.Tags;

/**
 * Generic classification of game content from its data, so content from any mod is handled exactly like vanilla:
 * tags, attributes, categories, interfaces and block shapes — never hard-coded lists of vanilla ids.
 * Note: this is how a thing LOOKS; adventurers still learn what it actually is through experience (see Learning).
 */
public final class WorldKnowledge {
    private WorldKnowledge() {}

    public static String key(EntityType<?> t) { return "entity:" + BuiltInRegistries.ENTITY_TYPE.getKey(t); }
    public static String key(Block b) { return "block:" + BuiltInRegistries.BLOCK.getKey(b); }
    public static String key(ServerLevel l, Structure s) {
        Identifier id = l.registryAccess().lookupOrThrow(Registries.STRUCTURE).getKey(s);
        return "structure:" + (id == null ? "unknown" : id);
    }
    public static String namespace(String key) { int a = key.indexOf(':'), b = key.indexOf(':', a + 1); return b > a ? key.substring(a + 1, b) : "minecraft"; }
    public static String path(String key) { int b = key.indexOf(':', key.indexOf(':') + 1); return b > 0 ? key.substring(b + 1) : key; }

    /** A readable lowercase noun for a structure key ("structure:minecraft:desert_pyramid" -> "desert pyramid"). */
    public static String structureNoun(String key) {
        String p = path(key);
        int slash = p.lastIndexOf('/'); if (slash >= 0) p = p.substring(slash + 1);
        return p.replace('_', ' ').replace("village ", "").trim();
    }

    public static boolean looksDangerous(LivingEntity e) {
        if (e instanceof Enemy) return true;
        if (e.getType().getCategory() == MobCategory.MONSTER) return true;
        return false;
    }
    /** Prior danger estimate from visible attributes (used with low confidence until experienced). */
    public static double inferredDanger(LivingEntity e) {
        double d = looksDangerous(e) ? 0.45 : 0.05;
        var dmg = e.getAttribute(Attributes.ATTACK_DAMAGE);
        if (dmg != null) d += Math.min(0.35, dmg.getValue() / 25.0);
        d += Math.min(0.2, e.getMaxHealth() / 250.0);
        if (e.getBbHeight() > 2.5) d += 0.1;
        return Math.min(1, d);
    }
    public static boolean isFoodAnimal(Animal a) {
        if (a instanceof AbstractHorse || a instanceof OwnableEntity) return false;
        if (a instanceof net.minecraft.world.entity.animal.wolf.Wolf) return false;
        return a.getBbWidth() >= 0.3; // cows, pigs, sheep, chickens, rabbits, and modded livestock
    }
    public static boolean isMount(Mob m) {
        if (m instanceof AbstractHorse h) return h.isTamed();
        if (!m.getItemBySlot(EquipmentSlot.SADDLE).isEmpty()) return true;
        return m instanceof PlayerRideable && !(m instanceof Enemy);
    }
    public static boolean isOre(BlockState s) { return s.is(Tags.Blocks.ORES); }

    /** Full-cube, block-entity-free, solid block: usable as a building material (vanilla or modded). */
    public static boolean isBuildingMaterial(BlockState s) {
        Block b = s.getBlock();
        if (s.hasBlockEntity() || b instanceof FallingBlock || s.isAir() || !s.getFluidState().isEmpty()) return false;
        if (s.is(BlockTags.LEAVES) || b instanceof OreBlockLike) return false;
        return s.isSolidRender() && !(b instanceof SlabBlock) && !(b instanceof StairBlock);
    }
    /** marker interface stand-in so ore detection stays tag-driven */
    private interface OreBlockLike {}
}
