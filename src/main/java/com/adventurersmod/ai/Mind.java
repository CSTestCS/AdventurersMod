package com.adventurersmod.ai;

import com.adventurersmod.adapter.DialogueService;
import com.adventurersmod.entity.Adventurer;
import com.adventurersmod.lore.*;
import com.adventurersmod.persona.*;
import com.adventurersmod.world.Chronicle;
import com.google.gson.*;
import java.util.*;
import java.util.function.Supplier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.*;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;

/**
 * Decision making. Every second the mind gathers candidate activities with utilities computed from needs,
 * personality, mood, knowledge, relationships, commitments and dreams, then keeps or switches activity with
 * hysteresis. Long-term pursuits that get interrupted are deferred, and ones that keep failing are given up.
 * Nothing here is a scripted event: encounters (bandit shakedowns, expedition debates, hunts) emerge from goals.
 */
public final class Mind {
    public record Candidate(String key, double utility, Supplier<Activity> make) {}

    private final Adventurer a;
    public final Perception perception;
    public Activity current;
    public String currentKey;
    private double currentUtility;
    private int thinkTimer;
    public final Map<String, Long> cooldowns = new HashMap<>();
    public final Map<String, Integer> failures = new HashMap<>();
    public final Deque<String> deferred = new ArrayDeque<>();
    public UUID lastAttacker; public long lastHurtTime; public UUID defendTarget;
    public UUID extortTarget; public String extortState;
    public Group group;
    public String lastThought = "";

    public Mind(Adventurer a) { this.a = a; this.perception = new Perception(a); }

    public void tick(ServerLevel level) {
        perception.tick(level);
        if (a.tickCount % 200 == 3) { Chronicle.get(level).deliverNews(a); Chronicle.get(level).register(a); }
        if (current != null) {
            Activity.Status st;
            try { st = current.step(level); } catch (RuntimeException ex) { com.adventurersmod.AdventurersMod.LOG.debug("activity {} crashed", current.id, ex); st = Activity.Status.FAILED; }
            if (st != Activity.Status.RUNNING) finish(level, st);
        }
        if (--thinkTimer <= 0 || current == null) { think(level); thinkTimer = 20; }
    }

    private void finish(ServerLevel level, Activity.Status st) {
        current.stop(level, st.name());
        if (st == Activity.Status.FAILED) {
            int f = failures.merge(currentKey, 1, Integer::sum);
            cooldowns.put(currentKey, a.now() + 200L * f);
        } else failures.remove(currentKey);
        current = null; currentKey = null; currentUtility = 0;
    }

    public void think(ServerLevel level) {
        List<Candidate> cands = new ArrayList<>();
        ActivityPlanner.propose(a, level, cands);
        Candidate best = null;
        long now = a.now();
        for (Candidate c : cands) {
            if (cooldowns.getOrDefault(c.key(), 0L) > now) continue;
            if (best == null || c.utility() > best.utility()) best = c;
        }
        if (best == null) return;
        if (current != null) {
            double keep = currentUtilityRefresh(cands) + current.stickiness();
            if (best.key().equals(currentKey) || best.utility() <= keep) return;
            if (current.longTerm && !deferred.contains(currentKey)) deferred.addFirst(currentKey);
            lastThought = "switched from " + currentKey + " to " + best.key() + String.format(" (%.2f > %.2f)", best.utility(), keep);
            current.stop(level, "interrupted");
        } else lastThought = "chose " + best.key() + String.format(" (%.2f)", best.utility());
        current = best.make().get();
        if (current == null) { cooldowns.put(best.key(), now + 100); return; }
        currentKey = best.key(); currentUtility = best.utility();
        deferred.remove(currentKey);
        current.start(level);
    }
    private double currentUtilityRefresh(List<Candidate> cands) {
        for (Candidate c : cands) if (c.key().equals(currentKey)) { currentUtility = c.utility(); return currentUtility; }
        return currentUtility * 0.9; // no longer proposed: decays, so something else takes over
    }
    public void interrupt(ServerLevel level) { if (current != null) { current.stop(level, "interrupted"); current = null; currentKey = null; } thinkTimer = 0; }

    // ------------------------------------------------------------------ reactions
    public void onHurt(ServerLevel level, DamageSource src, float amount) {
        Entity e = src.getEntity();
        lastHurtTime = a.now();
        var mood = a.persona.moodObj();
        double bravery = a.persona.trait("bravery");
        mood.add("fear", amount / a.getMaxHealth() * (1.4 - bravery));
        mood.add("anger", amount / a.getMaxHealth() * (0.4 + (1 - a.persona.trait("agreeableness")) * 0.8));
        a.persona.storeMood(mood);
        if (a.getHealth() < a.getMaxHealth() * 0.35) a.persona.timesInjuredBadly++;
        if (e instanceof LivingEntity le) {
            lastAttacker = le.getUUID();
            if (le instanceof Player || le instanceof Adventurer) {
                RelationshipRecord r = a.persona.relationOrNew(le.getUUID(), le.getName().getString(), le instanceof Player, a.now());
                r.nudge("hostility", 0.25 + amount / 20); r.nudge("trust", -0.3); r.nudge("affection", -0.2); r.nudge("fear", amount / 30);
                a.persona.remember(new MemoryEvent(a.now(), "attacked_by", le.getUUID().toString(), le.getName().getString(), 0.6, -0.8));
                if (le instanceof Player p && a.tickCount - lastComplaint > 60) { lastComplaint = a.tickCount; DialogueService.reactToAttack(a, level, p); }
            } else Learning.onHurtBy(a, le, amount);
            // Friends nearby come to help (if they are brave enough), others become wary.
            for (Adventurer o : level.getEntitiesOfClass(Adventurer.class, a.getBoundingBox().inflate(16), o -> o != a)) {
                RelationshipRecord rr = o.persona.relation(a.getUUID());
                if (rr != null && rr.affection > 0.5 && o.persona.trait("bravery") > 0.35) o.mind.defendTarget = le.getUUID();
            }
        }
        thinkTimer = 0;
    }
    private int lastComplaint = -1000;

    public boolean isHostileTo(Player p) {
        RelationshipRecord r = a.persona.relation(p.getUUID());
        if (r != null && r.hostility > 0.65) return true;
        return p.getUUID().equals(extortTarget) && "fight".equals(extortState);
    }

    public boolean wantsItem(ItemStack s) {
        if (s.isEmpty()) return false;
        if (a.freeSlots() == 0) return false;
        double w = ItemValues.worth(s.copyWithCount(1));
        if (ItemValues.food(s) != null) return ItemValues.foodScore(s) > 0 || a.persona.needs.food < 6;
        if (ItemValues.isArrow(s)) return true;
        if (w >= 0.1) return true;
        if (WorldKnowledge.isBuildingMaterial(net.minecraft.world.level.block.Block.byItem(s.getItem()).defaultBlockState())) return a.freeSlots() > 6;
        String p = net.minecraft.core.registries.BuiltInRegistries.ITEM.getKey(s.getItem()).getPath();
        return p.contains("log") || p.contains("planks") || p.contains("stick") || p.contains("seed") || p.contains("ingot") || p.contains("coal") || p.contains("cobblestone")
            || p.contains("wheat") || p.contains("string") || p.contains("leather") || p.contains("torch") || p.contains("raw_");
    }

    public void noticeUpgrade(ItemStack now, String oldName) {
        if (a.level() instanceof ServerLevel sl && oldName != null && a.tickCount > 100) DialogueService.commentGear(a, sl, now, oldName);
    }

    // ------------------------------------------------------------------ persistence (lightweight: activities are re-derived)
    public String save() {
        JsonObject o = new JsonObject();
        JsonArray d = new JsonArray(); deferred.forEach(d::add); o.add("deferred", d);
        if (group != null) o.add("group", group.toJson());
        if (extortTarget != null) o.addProperty("extort", extortTarget.toString());
        return o.toString();
    }
    public void load(String s) {
        try {
            JsonObject o = JsonParser.parseString(s).getAsJsonObject();
            deferred.clear(); if (o.has("deferred")) o.getAsJsonArray("deferred").forEach(x -> deferred.add(x.getAsString()));
            if (o.has("group")) group = Group.fromJson(o.getAsJsonObject("group"));
            if (o.has("extort")) extortTarget = UUID.fromString(o.get("extort").getAsString());
        } catch (Exception ignored) {}
    }
}
