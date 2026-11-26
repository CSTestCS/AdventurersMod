package com.adventurersmod.lore;

import java.util.*;
import net.minecraft.core.Holder;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.ai.attributes.*;
import net.minecraft.world.food.FoodProperties;
import net.minecraft.world.item.*;
import net.minecraft.world.item.component.ItemAttributeModifiers;
import net.minecraft.world.item.equipment.Equippable;
import net.minecraft.world.level.block.state.BlockState;

/**
 * Data-driven item understanding that works for any mod's items: read attribute modifiers, equippable slots,
 * food, tool rules, rarity, durability and enchantments instead of hard-coding vanilla item lists.
 */
public final class ItemValues {
    private ItemValues() {}

    public static double attributeOn(ItemStack s, Holder<Attribute> attr, EquipmentSlot slot) {
        ItemAttributeModifiers mods = s.getAttributeModifiers();
        double[] sum = {0}, mult = {0};
        mods.forEach(slot, (a, m) -> {
            if (!a.equals(attr)) return;
            if (m.operation() == AttributeModifier.Operation.ADD_VALUE) sum[0] += m.amount(); else mult[0] += m.amount();
        });
        return sum[0] + mult[0] * 2;
    }

    /** Melee weapon quality: damage per hit blended with attack speed (DPS-ish). */
    public static double weaponScore(ItemStack s) {
        if (s.isEmpty()) return 1;
        double dmg = 1 + attributeOn(s, Attributes.ATTACK_DAMAGE, EquipmentSlot.MAINHAND);
        double spd = 4 + attributeOn(s, Attributes.ATTACK_SPEED, EquipmentSlot.MAINHAND);
        if (spd <= 0.1) spd = 0.1;
        return dmg * Math.min(1.6, 0.55 + spd * 0.25);
    }
    public static boolean isMeleeWeapon(ItemStack s) { return !s.isEmpty() && attributeOn(s, Attributes.ATTACK_DAMAGE, EquipmentSlot.MAINHAND) > 1.5; }
    public static boolean isRanged(ItemStack s) { return s.getItem() instanceof BowItem || s.getItem() instanceof CrossbowItem; }
    public static boolean isArrow(ItemStack s) { return s.getItem() instanceof ArrowItem; }

    public static EquipmentSlot armorSlot(ItemStack s) {
        Equippable eq = s.get(DataComponents.EQUIPPABLE);
        if (eq == null) return null;
        EquipmentSlot slot = eq.slot();
        return slot.getType() == EquipmentSlot.Type.HUMANOID_ARMOR ? slot : null;
    }
    public static double armorScore(ItemStack s, EquipmentSlot slot) {
        if (s.isEmpty()) return 0;
        double a = attributeOn(s, Attributes.ARMOR, slot), t = attributeOn(s, Attributes.ARMOR_TOUGHNESS, slot), k = attributeOn(s, Attributes.KNOCKBACK_RESISTANCE, slot);
        double score = a + t * 0.6 + k * 4;
        if (s.isDamageableItem()) score *= 0.6 + 0.4 * (1 - (double) s.getDamageValue() / Math.max(1, s.getMaxDamage()));
        return score + enchantBonus(s) * 0.5;
    }
    public static boolean isShield(ItemStack s) { return s.getItem() instanceof ShieldItem; }

    public static double toolSpeed(ItemStack s, BlockState state) { return s.isEmpty() ? 1 : s.getDestroySpeed(state); }

    public static FoodProperties food(ItemStack s) { return s.get(DataComponents.FOOD); }
    public static double foodScore(ItemStack s) {
        FoodProperties f = food(s); if (f == null) return 0;
        double v = f.nutrition() + f.saturation();
        String id = BuiltInRegistries.ITEM.getKey(s.getItem()).getPath();
        if (id.contains("rotten") || id.contains("spider_eye") || id.contains("poisonous") || id.contains("pufferfish")) v -= 8; // known bad foods
        return v;
    }

    public static double enchantBonus(ItemStack s) {
        var ench = s.get(DataComponents.ENCHANTMENTS);
        if (ench == null) return 0;
        double[] total = {0};
        ench.entrySet().forEach(e -> total[0] += e.getIntValue());
        return total[0];
    }

    /** Rough worth in emerald-equivalents, usable for any item. */
    public static double worth(ItemStack s) {
        if (s.isEmpty()) return 0;
        double v = 0.05;
        Rarity r = s.getRarity();
        v += switch (r) { case UNCOMMON -> 2; case RARE -> 6; case EPIC -> 16; default -> 0; };
        v += Math.max(0, weaponScore(s) - 1) * 0.8;
        EquipmentSlot as = armorSlot(s); if (as != null) v += armorScore(s, as) * 0.9;
        v += Math.max(0, foodScore(s)) * 0.08;
        v += enchantBonus(s) * 1.5;
        if (s.isDamageableItem()) v += s.getMaxDamage() / 400.0;
        String id = BuiltInRegistries.ITEM.getKey(s.getItem()).getPath();
        if (id.equals("emerald")) v = 1; else if (id.equals("emerald_block")) v = 9;
        else if (id.contains("diamond")) v += 5; else if (id.contains("netherite")) v += 12; else if (id.contains("gold")) v += 0.6; else if (id.contains("iron")) v += 0.3;
        if (s.getMaxStackSize() == 1) v += 0.5;
        return v * s.getCount();
    }

    public static String displayName(ItemStack s) { return s.getHoverName().getString(); }
    public static String key(ItemStack s) { return "item:" + BuiltInRegistries.ITEM.getKey(s.getItem()); }
}
