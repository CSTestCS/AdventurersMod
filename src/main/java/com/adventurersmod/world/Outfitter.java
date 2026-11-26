package com.adventurersmod.world;

import com.adventurersmod.entity.Adventurer;
import com.adventurersmod.lore.ItemValues;
import com.adventurersmod.persona.*;
import java.util.*;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.Container;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.*;
import net.minecraft.world.level.block.*;

/** Gives people the belongings their life would have produced: tools of their trade, gear, food, savings, a home chest. */
public final class Outfitter {
    private Outfitter() {}

    public static void outfit(Adventurer a, RandomSourceAdapter r) {
        Persona p = a.persona;
        int tier = Math.min(4, p.establishment + (r.nextDouble() < 0.2 ? 1 : 0));
        Item[] swords = {Items.WOODEN_SWORD, Items.STONE_SWORD, Items.IRON_SWORD, Items.IRON_SWORD, Items.DIAMOND_SWORD};
        Item[] axes = {Items.WOODEN_AXE, Items.STONE_AXE, Items.STONE_AXE, Items.IRON_AXE, Items.DIAMOND_AXE};
        Item[] picks = {Items.WOODEN_PICKAXE, Items.STONE_PICKAXE, Items.IRON_PICKAXE, Items.IRON_PICKAXE, Items.DIAMOND_PICKAXE};
        Item[][] armor = {{Items.LEATHER_HELMET, Items.LEATHER_CHESTPLATE, Items.LEATHER_LEGGINGS, Items.LEATHER_BOOTS},
            {Items.LEATHER_HELMET, Items.CHAINMAIL_CHESTPLATE, Items.LEATHER_LEGGINGS, Items.LEATHER_BOOTS},
            {Items.CHAINMAIL_HELMET, Items.IRON_CHESTPLATE, Items.CHAINMAIL_LEGGINGS, Items.IRON_BOOTS},
            {Items.IRON_HELMET, Items.IRON_CHESTPLATE, Items.IRON_LEGGINGS, Items.IRON_BOOTS},
            {Items.DIAMOND_HELMET, Items.IRON_CHESTPLATE, Items.DIAMOND_LEGGINGS, Items.IRON_BOOTS}};
        boolean fighter = p.archetype == Archetype.GUARD || p.archetype == Archetype.BANDIT || p.archetype == Archetype.EXPLORER || p.archetype == Archetype.HUNTER;
        give(a, new ItemStack(swords[tier]));
        if (r.nextDouble() < 0.12) { Item modWeapon = moddedGear(r, tier); if (modWeapon != null) give(a, new ItemStack(modWeapon)); }
        switch (p.archetype) {
            case LUMBERJACK, BUILDER -> { give(a, new ItemStack(axes[tier])); give(a, new ItemStack(Items.OAK_LOG, 8 + r.nextInt(24))); }
            case MINER, SMITH -> { give(a, new ItemStack(picks[tier])); give(a, new ItemStack(Items.TORCH, 16)); give(a, new ItemStack(Items.COAL, r.nextInt(12))); }
            case HUNTER -> { give(a, new ItemStack(Items.BOW)); give(a, new ItemStack(Items.ARROW, 16 + r.nextInt(32))); }
            case FARMER -> { give(a, new ItemStack(Items.IRON_HOE)); give(a, new ItemStack(Items.WHEAT_SEEDS, 8 + r.nextInt(16))); give(a, new ItemStack(Items.BREAD, 4 + r.nextInt(8))); }
            case FISHER -> { give(a, new ItemStack(Items.FISHING_ROD)); give(a, new ItemStack(Items.COOKED_COD, 4 + r.nextInt(6))); }
            case MERCHANT -> { give(a, new ItemStack(Items.EMERALD, 8 + r.nextInt(16) * tier)); tradeGoods(a, r, tier); }
            case EXPLORER -> { give(a, new ItemStack(Items.BOW)); give(a, new ItemStack(Items.ARROW, 12 + r.nextInt(20))); give(a, new ItemStack(Items.TORCH, 16)); give(a, new ItemStack(picks[Math.max(0, tier - 1)])); }
            case GUARD -> { give(a, new ItemStack(Items.SHIELD)); }
            case BANDIT -> { if (r.nextBoolean()) { give(a, new ItemStack(Items.BOW)); give(a, new ItemStack(Items.ARROW, 10 + r.nextInt(20))); } }
            default -> {}
        }
        int armorPieces = fighter ? 2 + tier : tier;
        for (int i = 0; i < Math.min(4, armorPieces); i++) if (r.nextDouble() < 0.75) give(a, new ItemStack(armor[tier][(i + 1) % 4]));
        give(a, new ItemStack(r.nextBoolean() ? Items.BREAD : Items.COOKED_BEEF, 3 + r.nextInt(6)));
        if (r.nextDouble() < 0.6) give(a, new ItemStack(Items.APPLE, 1 + r.nextInt(4)));
        give(a, new ItemStack(Items.EMERALD, r.nextInt(3 + tier * 6)));
        a.body.equipBest();
    }

    static void tradeGoods(Adventurer a, RandomSourceAdapter r, int tier) {
        Item[] goods = {Items.BREAD, Items.IRON_INGOT, Items.LEATHER, Items.BOOK, Items.TORCH, Items.ARROW, Items.COOKED_PORKCHOP, Items.STRING, Items.LANTERN, Items.GOLD_INGOT, Items.SADDLE};
        for (int i = 0; i < 3 + tier; i++) { Item g = goods[r.nextInt(goods.length)]; give(a, new ItemStack(g, Math.min(new ItemStack(g).getMaxStackSize(), 2 + r.nextInt(12)))); }
    }

    /** A random weapon from any mod in the right quality band. */
    static Item moddedGear(RandomSourceAdapter r, int tier) {
        List<Item> c = new ArrayList<>();
        for (Item it : BuiltInRegistries.ITEM) {
            Identifier id = BuiltInRegistries.ITEM.getKey(it);
            if (id.getNamespace().equals("minecraft")) continue;
            ItemStack s = new ItemStack(it);
            double w = ItemValues.weaponScore(s);
            if (ItemValues.isMeleeWeapon(s) && w < 4 + tier * 2.5) c.add(it);
        }
        return c.isEmpty() ? null : c.get(r.nextInt(c.size()));
    }

    static void give(Adventurer a, ItemStack s) { if (!s.isEmpty()) a.addToInventory(s); }

    /** Put a stocked chest beside the adventurer's bed: savings, spare food, and building stock of their favourite material. */
    public static void stockHome(ServerLevel level, Adventurer a, RandomSourceAdapter r) {
        if (a.home == null) return;
        BlockPos chestPos = null;
        for (BlockPos q : BlockPos.betweenClosed(a.home.offset(-4, -1, -4), a.home.offset(4, 2, 4))) if (level.getBlockEntity(q) instanceof Container) { chestPos = q.immutable(); break; }
        if (chestPos == null) {
            for (Direction d : Direction.Plane.HORIZONTAL) {
                BlockPos c = a.home.relative(d);
                if (level.getBlockState(c).isAir() && level.getBlockState(c.below()).isSolidRender() && level.getBlockState(c.above()).isAir()) {
                    level.setBlock(c, Blocks.CHEST.defaultBlockState().setValue(ChestBlock.FACING, d), Block.UPDATE_ALL); chestPos = c; break;
                }
                BlockPos c2 = a.home.relative(d).relative(d.getClockWise());
                if (level.getBlockState(c2).isAir() && level.getBlockState(c2.below()).isSolidRender()) { level.setBlock(c2, Blocks.CHEST.defaultBlockState().setValue(ChestBlock.FACING, d), Block.UPDATE_ALL); chestPos = c2; break; }
            }
        }
        if (chestPos == null || !(level.getBlockEntity(chestPos) instanceof Container c)) return;
        a.persona.places.put("home_chest", new PlaceMemory("home_chest", "chest", "chest", level.dimension().identifier().toString(), chestPos.getX(), chestPos.getY(), chestPos.getZ()));
        int slot = 0;
        List<ItemStack> stock = new ArrayList<>();
        int tier = a.persona.establishment;
        stock.add(new ItemStack(Items.EMERALD, Math.min(64, 2 + r.nextInt(6 + tier * 10))));
        stock.add(new ItemStack(Items.BREAD, 4 + r.nextInt(8)));
        if (a.persona.favoriteBlock != null) {
            Identifier id = Identifier.tryParse(a.persona.favoriteBlock.replace("block:", ""));
            Block fav = id == null ? null : BuiltInRegistries.BLOCK.getOptional(id).orElse(null);
            if (fav != null && fav.asItem() != Items.AIR) for (int i = 0; i < 1 + tier; i++) stock.add(new ItemStack(fav.asItem(), 64));
        }
        stock.add(new ItemStack(Items.OAK_LOG, 16 + r.nextInt(32)));
        stock.add(new ItemStack(Items.COBBLESTONE, 32 + r.nextInt(32)));
        if (tier >= 2) stock.add(new ItemStack(Items.IRON_INGOT, 2 + r.nextInt(8)));
        if (tier >= 3) stock.add(new ItemStack(Items.GOLD_INGOT, 1 + r.nextInt(5)));
        if (tier >= 4) stock.add(new ItemStack(Items.DIAMOND, 1 + r.nextInt(3)));
        stock.add(new ItemStack(Items.TORCH, 8 + r.nextInt(24)));
        for (ItemStack s : stock) { if (slot >= c.getContainerSize()) break; c.setItem(slot++, s); }
        c.setChanged();
    }

    /** java.util.Random view of the entity random, for convenience. */
    public static final class RandomSourceAdapter {
        private final net.minecraft.util.RandomSource r;
        public RandomSourceAdapter(net.minecraft.util.RandomSource r) { this.r = r; }
        public int nextInt(int n) { return r.nextInt(Math.max(1, n)); }
        public double nextDouble() { return r.nextDouble(); }
        public boolean nextBoolean() { return r.nextBoolean(); }
    }
}
