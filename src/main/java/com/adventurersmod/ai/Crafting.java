package com.adventurersmod.ai;

import com.adventurersmod.entity.Adventurer;
import java.util.*;
import java.util.function.Predicate;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.crafting.*;

/**
 * Recipe-driven crafting using the game's own recipe manager, so every mod's recipes are available.
 * 2x2 recipes can be crafted anywhere (like the player inventory grid); larger ones need a crafting table in reach.
 */
public final class Crafting {
    private Crafting() {}

    public record Plan(RecipeHolder<?> recipe, ItemStack result, List<Ingredient> ingredients, boolean needsTable) {}

    public static List<Plan> recipesFor(ServerLevel level, Predicate<ItemStack> wanted) {
        List<Plan> out = new ArrayList<>();
        for (RecipeHolder<?> h : level.getServer().getRecipeManager().getRecipes()) {
            Recipe<?> r = h.value();
            if (!(r instanceof CraftingRecipe cr) || cr instanceof CustomRecipe) continue;
            ItemStack res;
            try { res = cr.assemble(CraftingInput.EMPTY); } catch (RuntimeException e) { continue; }
            if (res == null || res.isEmpty() || !wanted.test(res)) continue;
            List<Ingredient> ings = cr.placementInfo().ingredients();
            if (ings.isEmpty()) continue;
            boolean table = cr instanceof ShapedRecipe sr ? (sr.getWidth() > 2 || sr.getHeight() > 2) : ings.size() > 4;
            out.add(new Plan(h, res, ings, table));
        }
        return out;
    }

    /** Whether the inventory holds every ingredient (each ingredient consumes one matching item). */
    public static boolean canCraft(Adventurer a, Plan p) { return allocate(a, p) != null; }

    private static int[] allocate(Adventurer a, Plan p) {
        int n = a.inventory.getContainerSize();
        int[] avail = new int[n];
        for (int i = 0; i < n; i++) avail[i] = a.inventory.getItem(i).getCount();
        int[] use = new int[n];
        for (Ingredient ing : p.ingredients()) {
            boolean found = false;
            for (int i = 0; i < n && !found; i++) {
                ItemStack s = a.inventory.getItem(i);
                if (avail[i] > 0 && !s.isEmpty() && ing.test(s)) { avail[i]--; use[i]++; found = true; }
            }
            if (!found) return null;
        }
        return use;
    }

    /** Performs the craft. Caller must have verified table access for 3x3 recipes. */
    public static boolean craft(Adventurer a, Plan p) {
        int[] use = allocate(a, p);
        if (use == null) return false;
        List<ItemStack> remainders = new ArrayList<>();
        for (int i = 0; i < use.length; i++) if (use[i] > 0) {
            ItemStack s = a.inventory.getItem(i);
            var remT = s.getItem().getCraftingRemainder(s);
            ItemStack rem = remT == null ? ItemStack.EMPTY : remT.create();
            if (rem != null && !rem.isEmpty()) for (int k = 0; k < use[i]; k++) remainders.add(rem.copy());
            s.shrink(use[i]); if (s.isEmpty()) a.inventory.setItem(i, ItemStack.EMPTY);
        }
        ItemStack rest = a.addToInventory(p.result().copy());
        if (!rest.isEmpty() && a.level() instanceof ServerLevel sl) a.spawnAtLocation(sl, rest);
        for (ItemStack r : remainders) { ItemStack x = a.addToInventory(r); if (!x.isEmpty() && a.level() instanceof ServerLevel sl) a.spawnAtLocation(sl, x); }
        a.persona.improveSkill("crafting", 0.004);
        a.swingMain();
        return true;
    }
}
