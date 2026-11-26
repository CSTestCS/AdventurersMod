package com.adventurersmod.adapter;

import com.adventurersmod.dialogue.semantic.*;
import com.adventurersmod.entity.Adventurer;
import com.adventurersmod.lore.ItemValues;
import com.adventurersmod.persona.RelationshipRecord;
import java.util.*;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.*;

/** Barter based on each adventurer's own valuation of items (works for any mod's items) and their relationship. */
public final class Trading {
    public record Offer(int slot, ItemStack stack, int price) {}
    private Trading() {}

    public static List<Offer> offers(Adventurer a, Player p) {
        List<Offer> out = new ArrayList<>();
        RelationshipRecord r = a.persona.relation(p.getUUID());
        double markup = 1.1 + a.persona.trait("greed") * 0.8 - (r == null ? 0 : r.affection * 0.4) + (r == null ? 0.2 : r.hostility);
        for (int i = 0; i < a.inventory.getContainerSize(); i++) {
            ItemStack s = a.inventory.getItem(i);
            if (s.isEmpty() || s.is(Items.EMERALD)) continue;
            if (ItemValues.foodScore(s) > 0 && a.count(x -> ItemValues.foodScore(x) > 0) <= 8) continue; // keep enough to eat
            int qty = Math.min(s.getCount(), s.getMaxStackSize() == 1 ? 1 : Math.max(1, s.getCount() / 2));
            double worth = ItemValues.worth(s.copyWithCount(qty));
            if (worth < 0.4) { qty = Math.min(s.getCount(), (int) Math.ceil(qty * 0.4 / Math.max(0.01, worth / qty))); worth = ItemValues.worth(s.copyWithCount(qty)); }
            int price = Math.max(1, (int) Math.round(worth * markup));
            out.add(new Offer(i, s.copyWithCount(qty), price));
        }
        out.sort(Comparator.comparingDouble(o -> -ItemValues.worth(o.stack())));
        return out.size() > 5 ? out.subList(0, 5) : out;
    }

    public static Map<String, Object> offerBindings(Adventurer a, Player p, ServerLevel level) {
        Map<String, Object> b = new HashMap<>();
        List<Offer> offers = offers(a, p);
        if (offers.isEmpty()) return b;
        Offer o = offers.get(0);
        Referent item = Semantics.thing("offer:item", o.stack().getHoverName().getString().toLowerCase(Locale.ROOT), o.stack().getCount() > 1 ? o.stack().getCount() : null);
        Referent price = Semantics.thing("offer:price", "emerald", o.price());
        b.put("offer", Proposition.of("trade").id("offer:" + a.getUUID()).arg("agent", Semantics.self(a)).arg("recipient", Semantics.person(a, p)).arg("theme", item).arg("price", price).build());
        return b;
    }

    /** Executes a purchase: the player's emeralds for the adventurer's goods. Returns false if unaffordable. */
    public static boolean buy(Adventurer a, ServerPlayer p, Offer o) {
        int have = 0; for (ItemStack s : p.getInventory().getNonEquipmentItems()) if (s.is(Items.EMERALD)) have += s.getCount();
        if (have < o.price()) return false;
        ItemStack mine = a.inventory.getItem(o.slot());
        if (!ItemStack.isSameItemSameComponents(mine, o.stack()) || mine.getCount() < o.stack().getCount()) return false;
        int left = o.price();
        for (int i = 0; i < p.getInventory().getContainerSize() && left > 0; i++) { ItemStack s = p.getInventory().getItem(i); if (s.is(Items.EMERALD)) { int t = Math.min(left, s.getCount()); s.shrink(t); left -= t; } }
        mine.shrink(o.stack().getCount());
        a.addToInventory(new ItemStack(Items.EMERALD, o.price()));
        ItemStack bought = o.stack().copy();
        if (!p.getInventory().add(bought)) p.level().addFreshEntity(new net.minecraft.world.entity.item.ItemEntity(p.level(), p.getX(), p.getY(), p.getZ(), bought));
        RelationshipRecord r = a.persona.relationOrNew(p.getUUID(), p.getName().getString(), true, a.now());
        r.nudge("trust", 0.05); r.nudge("affection", 0.03); r.nudge("familiarity", 0.05);
        a.persona.improveSkill("trading", 0.01);
        return true;
    }
}
