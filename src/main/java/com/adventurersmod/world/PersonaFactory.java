package com.adventurersmod.world;

import com.adventurersmod.dialogue.character.*;
import com.adventurersmod.lore.*;
import com.adventurersmod.persona.*;
import java.util.*;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.*;
import net.minecraft.world.level.block.Block;

/** Creates distinct people: temperament, voice, skills, dreams, tastes, and how established they already are. */
public final class PersonaFactory {
    private PersonaFactory() {}

    static final List<String> HOUSE_TEMPLATES = List.of(
        "minecraft:village/plains/houses/plains_small_house_1", "minecraft:village/plains/houses/plains_small_house_2", "minecraft:village/plains/houses/plains_small_house_3",
        "minecraft:village/plains/houses/plains_small_house_5", "minecraft:village/plains/houses/plains_medium_house_1", "minecraft:village/plains/houses/plains_medium_house_2",
        "minecraft:village/plains/houses/plains_big_house_1", "minecraft:village/taiga/houses/taiga_small_house_1", "minecraft:village/taiga/houses/taiga_medium_house_1",
        "minecraft:village/savanna/houses/savanna_small_house_1", "minecraft:village/desert/houses/desert_small_house_1", "minecraft:village/snowy/houses/snowy_small_house_1",
        "minecraft:village/plains/houses/plains_library_1", "minecraft:village/plains/houses/plains_stable_1", "minecraft:village/plains/houses/plains_tannery_1");

    public static Persona random(ServerLevel level, BlockPos pos, Archetype forced, long seed) {
        Random r = new Random(seed);
        Persona p = new Persona();
        Personality pers = Personality.random(r);
        p.archetype = forced != null ? forced : pickArchetype(r);
        // archetype nudges temperament (people drift toward lives that suit them, but not uniformly)
        switch (p.archetype) {
            case BANDIT -> { pers.set("greed", pers.get("greed") + 0.3); pers.set("agreeableness", pers.get("agreeableness") - 0.25); pers.set("honesty", pers.get("honesty") - 0.3); }
            case GUARD -> { pers.set("bravery", pers.get("bravery") + 0.25); pers.set("conscientiousness", pers.get("conscientiousness") + 0.15); }
            case EXPLORER -> { pers.set("curiosity", pers.get("curiosity") + 0.3); pers.set("bravery", pers.get("bravery") + 0.15); }
            case MERCHANT -> { pers.set("extraversion", pers.get("extraversion") + 0.2); pers.set("greed", pers.get("greed") + 0.15); }
            case SCHOLAR -> { pers.set("openness", pers.get("openness") + 0.3); pers.set("curiosity", pers.get("curiosity") + 0.2); }
            case HUNTER -> { pers.set("patience", pers.get("patience") + 0.2); }
            default -> {}
        }
        p.traits.putAll(pers.asMap());
        p.voice = Persona.voiceFrom(VoiceProfile.derive(pers, r));
        if (p.archetype == Archetype.BANDIT) { p.voice.crudeness = Math.min(1, p.voice.crudeness + 0.2); p.voice.strangerAddress = "addr.hostile"; }
        p.name = Names.person(r);
        p.pronoun = switch (r.nextInt(10)) { case 0, 1, 2, 3 -> "he"; case 4, 5, 6, 7 -> "she"; default -> "they"; };
        p.skin = r.nextInt(18); p.slim = p.skin % 2 == 1;
        p.establishment = p.archetype == Archetype.WANDERER || p.archetype == Archetype.BANDIT ? r.nextInt(3) : 1 + r.nextInt(4);
        for (String s : Archetype.SKILLS) p.skills.put(s, clamp(0.08 + r.nextDouble() * 0.25 + p.archetype.skillBias.getOrDefault(s, 0.0) * (0.6 + p.establishment * 0.1)));
        p.born = level.getGameTime() - 24000L * (20 + r.nextInt(400));
        p.needs.food = 14 + r.nextInt(7);

        // tastes: a favourite building material (any mod's), favourite food, liked things
        List<Block> materials = buildingMaterials(level);
        if (!materials.isEmpty()) {
            Block fav = materials.get(r.nextInt(materials.size()));
            if (r.nextDouble() < 0.6) fav = r.nextBoolean() ? net.minecraft.world.level.block.Blocks.STONE_BRICKS : net.minecraft.world.level.block.Blocks.SPRUCE_PLANKS;
            p.favoriteBlock = "block:" + BuiltInRegistries.BLOCK.getKey(fav);
            p.preferences.put(p.favoriteBlock, 0.8);
            for (int i = 0; i < 2; i++) p.preferences.put("block:" + BuiltInRegistries.BLOCK.getKey(materials.get(r.nextInt(materials.size()))), r.nextDouble() * 1.2 - 0.4);
        }
        p.interests.add(List.of("treasure", "monsters", "building", "flowers", "stories", "the sea", "old ruins", "animals", "cooking", "travel").get(r.nextInt(10)));

        // dreams: what they want out of life
        int nd = 1 + r.nextInt(2);
        for (int i = 0; i < nd; i++) {
            switch (r.nextInt(5)) {
                case 0, 1 -> { String t = HOUSE_TEMPLATES.get(r.nextInt(HOUSE_TEMPLATES.size())); p.dreams.add(new Dream("build", t, t.contains("big") ? "big house" : t.contains("library") ? "library" : t.contains("stable") ? "stable" : "house", 0.4 + r.nextDouble() * 0.5)); }
                case 2 -> p.dreams.add(new Dream("explore", null, List.of("ancient ruin", "temple", "stronghold", "far land").get(r.nextInt(4)), 0.3 + r.nextDouble() * 0.6));
                case 3 -> { Item want = desirableItem(r); p.dreams.add(new Dream("acquire", BuiltInRegistries.ITEM.getKey(want).toString(), want.getName(new ItemStack(want)).getString().toLowerCase(Locale.ROOT), 0.3 + r.nextDouble() * 0.5)); }
                default -> p.dreams.add(new Dream("wealth", null, "fortune", 0.3 + r.nextDouble() * 0.5));
            }
        }
        // what everyone already knows growing up in this world (cultural knowledge)
        for (String hostile : List.of("zombie", "skeleton", "creeper", "spider")) {
            ThingKnowledge k = p.lore("entity:minecraft:" + hostile, hostile);
            k.danger = 0.5 + r.nextDouble() * 0.3; k.confidence = 0.6 + p.establishment * 0.08; k.source = "CULTURAL"; k.understood = true;
        }
        return p;
    }

    static Archetype pickArchetype(Random r) {
        Archetype[] pool = {Archetype.FARMER, Archetype.FARMER, Archetype.HUNTER, Archetype.MINER, Archetype.BUILDER, Archetype.LUMBERJACK, Archetype.MERCHANT, Archetype.GUARD,
            Archetype.EXPLORER, Archetype.SCHOLAR, Archetype.FISHER, Archetype.WANDERER, Archetype.SMITH};
        return pool[r.nextInt(pool.length)];
    }

    private static List<Block> MATERIALS;
    static List<Block> buildingMaterials(ServerLevel level) {
        if (MATERIALS != null) return MATERIALS;
        List<Block> out = new ArrayList<>();
        for (Block b : BuiltInRegistries.BLOCK) {
            var s = b.defaultBlockState();
            if (!WorldKnowledge.isBuildingMaterial(s) || b.asItem() == Items.AIR) continue;
            if (com.adventurersmod.build.Palette.variant(b, "stairs") != null && com.adventurersmod.build.Palette.variant(b, "slab") != null) out.add(b);
        }
        MATERIALS = out;
        return out;
    }
    /** Something worth dreaming about: valuable gear, possibly from another mod. */
    static Item desirableItem(Random r) {
        List<Item> good = new ArrayList<>();
        for (Item it : BuiltInRegistries.ITEM) {
            ItemStack s = new ItemStack(it);
            double w = ItemValues.worth(s);
            if (w > 6 && w < 60 && (ItemValues.isMeleeWeapon(s) || (ItemValues.armorSlot(s) != null && ItemValues.armorScore(s, ItemValues.armorSlot(s)) > 1) || ItemValues.isRanged(s))) good.add(it);
        }
        return good.isEmpty() ? Items.DIAMOND_SWORD : good.get(r.nextInt(good.size()));
    }
    static double clamp(double v) { return Math.max(0, Math.min(1, v)); }
}
