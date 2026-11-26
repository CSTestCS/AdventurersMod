package com.adventurersmod.ai;

import com.adventurersmod.build.BuildActivity;
import com.adventurersmod.entity.Adventurer;
import com.adventurersmod.lore.*;
import com.adventurersmod.persona.*;
import java.util.*;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.BlockTags;
import net.minecraft.tags.ItemTags;
import net.minecraft.world.Container;
import net.minecraft.world.entity.*;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.*;

/**
 * Utility estimation. Each candidate's score blends need, personality, mood, knowledge and context; the
 * mind picks among them with hysteresis. Survival generally dominates, commitments (player tasks, groups) come
 * next, then livelihood, dreams, curiosity and social life — but personality can reorder these (a reckless
 * adventurer may keep looting while hurt; a lonely extrovert may drop chores for company).
 */
public final class ActivityPlanner {
    private ActivityPlanner() {}

    public static void propose(Adventurer a, ServerLevel level, List<Mind.Candidate> out) {
        Persona p = a.persona; Needs n = p.needs; Perception per = a.mind.perception; Mind mind = a.mind;
        double bravery = p.trait("bravery"), health = a.getHealth() / a.getMaxHealth();
        long now = a.now();
        boolean night = level.isDarkOutside();

        // ---------------------------------------------------------------- survival
        LivingEntity threat = per.nearestThreat();
        if (mind.defendTarget != null) {
            var e = level.getEntity(mind.defendTarget);
            if (e instanceof LivingEntity le && le.isAlive() && a.distanceToSqr(le) < 24 * 24) threat = le; else mind.defendTarget = null;
        }
        if (threat != null) {
            double danger = per.dangerLevel + (threat instanceof Mob m && m.getTarget() == a ? 0.3 : 0);
            double myStrength = GroupActs.strengthOf(a), theirs = GroupActs.strengthOf(threat) * (0.5 + dangerOf(a, threat));
            double allies = per.people.size() * 0.3;
            double fear = a.persona.moodObj().get("fear");
            double fleeU = danger * (1.25 - bravery) + (1 - health) * (1.1 - bravery * 0.5) + fear * 0.4 + (theirs > myStrength + allies ? 0.3 : 0) - (p.recklessStreak ? 0.4 : 0);
            double fightU = 0.55 + bravery * 0.35 + (myStrength + allies > theirs ? 0.2 : -0.1) - (1 - health) * 0.5 + (threat.getUUID().equals(mind.defendTarget) ? 0.2 : 0);
            LivingEntity t = threat;
            if (fleeU > fightU) out.add(new Mind.Candidate("flee", 0.95 + Math.min(0.4, fleeU * 0.3), () -> new Acts.Flee(a, t)));
            else out.add(new Mind.Candidate("fight", 0.9 + Math.min(0.3, fightU * 0.2), () -> new Acts.Fight(a, t)));
        }
        if (a.body.hungryEnoughToEat() && a.count(s -> ItemValues.foodScore(s) > 0) > 0)
            out.add(new Mind.Candidate("eat", 0.45 + n.hunger() * 0.5 + (1 - health) * 0.2, () -> new Acts.Eat(a)));

        // ---------------------------------------------------------------- commitments
        if (a.task != null) out.add(new Mind.Candidate("task:" + a.task.type, a.task.utility(a), () -> a.task.activity(a, level)));
        Group g = mind.group;
        if (g != null && g.leader != null) {
            if (g.isLeader(a.getUUID())) {
                if ("crew".equals(g.kind) && g.target != null && !"idle".equals(g.phase) || "crew".equals(g.kind) && g.target != null && g.phase.equals("idle"))
                    out.add(new Mind.Candidate("expedition", 0.55 + p.trait("curiosity") * 0.2, () -> new GroupActs.Expedition(a, g)));
            } else {
                var leaderE = level.getEntity(g.leader);
                if (leaderE instanceof Adventurer leader && leader.isAlive()) {
                    double loyalty = 0.45 + Optional.ofNullable(p.relation(g.leader)).map(r -> r.respect * 0.3 + r.affection * 0.2).orElse(0.1);
                    if (("travel".equals(g.phase) || "return".equals(g.phase) || "debate".equals(g.phase) || "gang".equals(g.kind) && mind.extortState == null) && a.distanceToSqr(leader) > 16)
                        out.add(new Mind.Candidate("follow_leader", loyalty, () -> new Acts.Follow(a, leader, 5, "wandering")));
                    if ("explore".equals(g.phase) && !per.containers.isEmpty())
                        out.add(new Mind.Candidate("loot", loyalty + 0.05 + p.trait("greed") * 0.1, () -> new Acts.Loot(a)));
                    else if ("explore".equals(g.phase))
                        out.add(new Mind.Candidate("follow_leader", loyalty, () -> new Acts.Follow(a, leader, 4, "exploring")));
                    if (mind.extortState != null && mind.extortTarget != null && level.getEntity(mind.extortTarget) instanceof Player pl)
                        out.add(new Mind.Candidate("flank", 0.7, () -> new GroupActs.Flank(a, pl)));
                }
            }
        }
        // Bandit leader sizing up a passer-by.
        if (p.archetype == Archetype.BANDIT && g != null && g.isLeader(a.getUUID()) && p.trait("greed") > 0.45) {
            for (Player pl : per.players) {
                if (pl.isCreative() || pl.isSpectator() || mind.cooldowns.getOrDefault("extort:" + pl.getUUID(), 0L) > now) continue;
                RelationshipRecord r = p.relation(pl.getUUID());
                if (r != null && r.affection > 0.6) continue;
                double gang = GroupActs.strengthOf(a) + GroupActs.members(level, a, g).stream().mapToDouble(GroupActs::strengthOf).sum();
                if (gang > GroupActs.strengthOf(pl) * (1.6 - p.trait("bravery") * 0.6)) {
                    out.add(new Mind.Candidate("extort", 0.6 + p.trait("greed") * 0.2, () -> new GroupActs.Extort(a, pl)));
                    break;
                }
            }
        }

        // ---------------------------------------------------------------- rest & shelter
        BlockPos bed = homeBed(a, level);
        if (night && n.fatigue > 0.35 && bed != null && threat == null)
            out.add(new Mind.Candidate("sleep", 0.35 + n.fatigue * 0.5, () -> new Acts.Sleep(a, bed)));
        if (night && a.home != null && a.blockPosition().distSqr(a.home) > 30 * 30 && (g == null || !"crew".equals(g.kind) || "idle".equals(g.phase)))
            out.add(new Mind.Candidate("go_home", 0.3 + (1 - bravery) * 0.35, () -> new Acts.Travel(a, "go_home", a.home, "wandering")));

        // ---------------------------------------------------------------- food security
        boolean hasFood = a.count(s -> ItemValues.foodScore(s) > 0) > 0;
        if (!hasFood && n.food < 14) {
            double u = 0.3 + n.hunger() * 0.6;
            BlockPos chest = homeChest(a, level);
            if (chest != null && chestHas(level, chest, s -> ItemValues.foodScore(s) > 0))
                out.add(new Mind.Candidate("fetch_food", u + 0.1, () -> new Acts.UseChest(a, "fetch_food", chest, null, s -> ItemValues.foodScore(s) > 0, 16)));
            LivingEntity prey = per.nearest(per.prey);
            if (prey != null) out.add(new Mind.Candidate("hunt", u + p.skill("hunting") * 0.15, () -> new Acts.Hunt(a, prey, 2)));
            if (!per.matureCrops.isEmpty()) out.add(new Mind.Candidate("harvest", u, () -> new Acts.Harvest(a)));
        }

        // ---------------------------------------------------------------- livelihood (archetype routines)
        double diligence = 0.2 + p.trait("conscientiousness") * 0.25 - n.boredom * 0.1;
        if (!night || p.archetype == Archetype.GUARD) {
            switch (p.archetype) {
                case FARMER -> { if (!per.matureCrops.isEmpty()) out.add(new Mind.Candidate("harvest", diligence + 0.15, () -> new Acts.Harvest(a))); }
                case LUMBERJACK, BUILDER -> { if (!per.logs.isEmpty() && a.count(s -> s.is(ItemTags.LOGS)) < 48) out.add(new Mind.Candidate("chop", diligence + 0.1,
                        () -> new Acts.Gather(a, "chop", "gathering", s -> s.is(BlockTags.LOGS), 6 + a.getRandom().nextInt(10), 12))); }
                case MINER, SMITH -> { if (!per.ores.isEmpty()) out.add(new Mind.Candidate("mine", diligence + 0.15, () -> new Acts.Gather(a, "mine", "mining", WorldKnowledge::isOre, 4, 10))); }
                case HUNTER -> { LivingEntity prey = per.nearest(per.prey); if (prey != null && a.count(s -> ItemValues.foodScore(s) > 0) < 24) out.add(new Mind.Candidate("hunt", diligence + 0.15, () -> new Acts.Hunt(a, prey, 2 + a.getRandom().nextInt(2)))); }
                case FISHER -> { BlockPos w = per.nearestPos(per.water); if (w != null) out.add(new Mind.Candidate("fish", diligence + 0.15, () -> new Acts.Fish(a, w))); }
                case GUARD -> { BlockPos c = a.home != null ? a.home : a.blockPosition(); out.add(new Mind.Candidate("patrol", diligence + (night ? 0.2 : 0.05), () -> new Acts.Patrol(a, c))); }
                case MERCHANT -> {
                    Player pl = per.nearest(per.players);
                    if (pl != null && mind.cooldowns.getOrDefault("pitch:" + pl.getUUID(), 0L) < now) {
                        mind.cooldowns.put("pitch_probe", now);
                        out.add(new Mind.Candidate("pitch", diligence + 0.15, () -> { mind.cooldowns.put("pitch:" + pl.getUUID(), now + 12000); return new Acts.ApproachPlayer(a, pl, "trade"); }));
                    }
                }
                default -> {}
            }
        }

        // ---------------------------------------------------------------- upkeep: store surplus, collect drops, gear, crafting
        if (!a.body.wantedDrops(8).isEmpty() && threat == null) out.add(new Mind.Candidate("collect", 0.42, () -> new Acts.CollectDrops(a)));
        BlockPos chest = homeChest(a, level);
        if (chest != null && a.freeSlots() < 6 && a.blockPosition().distSqr(chest) < 64 * 64)
            out.add(new Mind.Candidate("store", 0.5 - a.freeSlots() * 0.03, () -> new Acts.UseChest(a, "store", chest, ActivityPlanner::isSurplus, null, 0)));
        proposeToolCrafting(a, level, out, diligence);

        // ---------------------------------------------------------------- dreams and long-term desires
        for (Dream d : p.dreams) {
            if (!d.active(now)) continue;
            double ambition = 0.18 + d.importance * 0.3 + (1 - p.trait("patience")) * 0.05 - d.failures * 0.06;
            if (night && !"explore".equals(d.type)) ambition -= 0.15;
            if (ambition <= 0.05) continue;
            switch (d.type) {
                case "build" -> out.add(new Mind.Candidate("dream:build", ambition + (mind.deferred.contains("dream:build") ? 0.05 : 0), () -> BuildActivity.forDream(a, level, d)));
                case "explore" -> {
                    PlaceMemory target = bestUnexplored(a);
                    if (target != null && (g == null || !"crew".equals(g.kind))) out.add(new Mind.Candidate("dream:explore", ambition * (0.5 + p.trait("bravery")),
                        () -> new Acts.Travel(a, "dream:explore", new BlockPos(target.x, target.y, target.z), "exploring")));
                }
                case "acquire" -> {
                    Item want = BuiltInItems.byId(d.target);
                    if (want != null && a.count(s -> s.is(want)) > 0) { d.fulfilled = true; d.progress = 1; break; }
                    if (want != null) {
                        var plans = Crafting.recipesFor(level, s -> s.is(want));
                        for (var pl : plans) if (Crafting.canCraft(a, pl) && (!pl.needsTable() || !per.craftingTables.isEmpty())) {
                            out.add(new Mind.Candidate("dream:acquire", ambition + 0.1, () -> new Acts.Craft(a, pl))); break;
                        }
                    }
                }
                default -> {}
            }
        }

        // ---------------------------------------------------------------- curiosity
        double curiosity = p.trait("curiosity") * 0.4 + p.trait("openness") * 0.15 + n.boredom * 0.2;
        if (per.unknownCreature != null && threat != per.unknownCreature) {
            LivingEntity u = per.unknownCreature;
            out.add(new Mind.Candidate("investigate", curiosity + 0.1 - Learning.observe(a, u).danger * (1 - bravery) * 0.5, () -> new Acts.Investigate(a, u, null)));
        } else if (!per.unknownBlocks.isEmpty()) {
            BlockPos b = per.unknownBlocks.get(0);
            out.add(new Mind.Candidate("investigate", curiosity, () -> new Acts.Investigate(a, null, b)));
        }
        if (!per.containers.isEmpty() && !per.structuresHere.isEmpty() && (g == null || !"crew".equals(g.kind)))
            out.add(new Mind.Candidate("loot", 0.25 + p.trait("greed") * 0.3 - (1 - p.trait("honesty")) * -0.05, () -> new Acts.Loot(a)));

        // ---------------------------------------------------------------- social life
        double sociability = n.loneliness * (0.3 + p.trait("extraversion") * 0.5);
        Adventurer partner = null; double bestScore = -1;
        for (Adventurer o : per.people) {
            if (o.mind.currentKey != null && (o.mind.currentKey.startsWith("flee") || o.mind.currentKey.startsWith("fight") || o.mind.currentKey.equals("sleep"))) continue;
            if (mind.cooldowns.getOrDefault("talk:" + o.getUUID(), 0L) > now) continue;
            RelationshipRecord r = p.relation(o.getUUID());
            double sc = 0.3 + (r == null ? p.trait("extraversion") * 0.3 : r.affection * 0.5 + r.familiarity * 0.2 - r.hostility * 0.6);
            if (sc > bestScore) { bestScore = sc; partner = o; }
        }
        if (partner != null && sociability + bestScore * 0.2 > 0.15) {
            Adventurer o = partner;
            out.add(new Mind.Candidate("converse", sociability + bestScore * 0.2 + (night ? 0.05 : 0),
                () -> { mind.cooldowns.put("talk:" + o.getUUID(), now + 2400 + a.getRandom().nextInt(2400)); return new Acts.Converse(a, o); }));
        }
        Player player = per.nearest(per.players);
        if (player != null && threat == null && mind.cooldowns.getOrDefault("greet:" + player.getUUID(), 0L) < now && p.archetype != Archetype.BANDIT) {
            RelationshipRecord r = p.relation(player.getUUID());
            double interest = p.trait("extraversion") * 0.3 + p.trait("curiosity") * 0.15 + (r == null ? 0.1 : r.affection * 0.2 - r.hostility * 0.5) + n.loneliness * 0.2;
            if (interest > 0.2) {
                Player pl = player;
                out.add(new Mind.Candidate("greet_player", interest, () -> { mind.cooldowns.put("greet:" + pl.getUUID(), now + 6000 + a.getRandom().nextInt(6000)); return new Acts.ApproachPlayer(a, pl, "greet"); }));
            }
        }

        // ---------------------------------------------------------------- idle
        BlockPos anchor = a.home != null ? a.home : (g != null && g.camp != null ? g.camp : a.blockPosition());
        out.add(new Mind.Candidate("wander", 0.08 + n.boredom * 0.05, () -> new Acts.Wander(a, anchor, a.home != null ? 12 : 20)));
    }

    static double dangerOf(Adventurer a, LivingEntity t) {
        ThingKnowledge k = a.persona.lore.get(WorldKnowledge.key(t.getType()));
        return k == null ? 0.4 : k.danger;
    }

    static boolean isSurplus(ItemStack s) {
        if (ItemValues.isMeleeWeapon(s) || ItemValues.armorSlot(s) != null || ItemValues.isRanged(s) || ItemValues.isArrow(s)) return false;
        if (ItemValues.foodScore(s) > 0 && s.getCount() <= 16) return false;
        return !s.has(net.minecraft.core.component.DataComponents.TOOL) && !(s.getItem() instanceof ShieldItem) && !(s.getItem() instanceof FishingRodItem);
    }

    static BlockPos homeBed(Adventurer a, ServerLevel level) {
        if (a.home != null && level.getBlockState(a.home).getBlock() instanceof net.minecraft.world.level.block.BedBlock) return a.home;
        if (a.home == null) for (BlockPos b : a.mind.perception.beds) if (!level.getBlockState(b).getValue(net.minecraft.world.level.block.BedBlock.OCCUPIED) && !claimed(level, b, a)) { a.home = b; return b; }
        return null;
    }
    static boolean claimed(ServerLevel level, BlockPos bed, Adventurer me) {
        return !level.getEntitiesOfClass(Adventurer.class, new net.minecraft.world.phys.AABB(bed).inflate(64), o -> o != me && bed.equals(o.home)).isEmpty();
    }
    public static BlockPos homeChest(Adventurer a, ServerLevel level) {
        if (a.home == null) return null;
        String key = "home_chest";
        PlaceMemory pm = a.persona.places.get(key);
        if (pm != null) { BlockPos p = new BlockPos(pm.x, pm.y, pm.z); if (level.isLoaded(p) && level.getBlockEntity(p) instanceof Container) return p; }
        for (BlockPos c : a.mind.perception.containers) if (c.distSqr(a.home) < 64) { a.persona.places.put(key, new PlaceMemory(key, "chest", "chest", level.dimension().identifier().toString(), c.getX(), c.getY(), c.getZ())); return c; }
        return null;
    }
    static boolean chestHas(ServerLevel level, BlockPos p, java.util.function.Predicate<ItemStack> f) {
        if (!(level.getBlockEntity(p) instanceof Container c)) return false;
        for (int i = 0; i < c.getContainerSize(); i++) if (f.test(c.getItem(i))) return true;
        return false;
    }
    static PlaceMemory bestUnexplored(Adventurer a) {
        PlaceMemory best = null; double bs = 0;
        for (PlaceMemory pm : a.persona.places.values()) {
            if (!"structure".equals(pm.type) || pm.explored) continue;
            ThingKnowledge k = a.persona.lore.get(pm.structureId);
            double s = (k == null ? 0.3 : k.loot + 0.2) - (k == null ? 0.2 : k.danger * (1 - a.persona.trait("bravery")));
            double d = Math.sqrt(pm.distSq(a.getX(), a.getY(), a.getZ()));
            s -= d / 2000;
            if (s > bs && d < 600) { bs = s; best = pm; }
        }
        return best;
    }

    /** Make missing basic tools the archetype relies on, using whatever recipes exist (vanilla or modded). */
    static void proposeToolCrafting(Adventurer a, ServerLevel level, List<Mind.Candidate> out, double diligence) {
        if (a.tickCount % 60 != 0) return;
        boolean needsAxe = a.persona.archetype == Archetype.LUMBERJACK || a.persona.archetype == Archetype.BUILDER;
        boolean needsPick = a.persona.archetype == Archetype.MINER || a.persona.archetype == Archetype.SMITH || a.persona.archetype == Archetype.BUILDER;
        java.util.function.Predicate<ItemStack> isAxe = s -> s.is(ItemTags.AXES), isPick = s -> s.is(ItemTags.PICKAXES);
        boolean hasAxe = a.count(isAxe) > 0 || isAxe.test(a.getMainHandItem()), hasPick = a.count(isPick) > 0 || isPick.test(a.getMainHandItem());
        java.util.function.Predicate<ItemStack> want = needsAxe && !hasAxe ? isAxe : needsPick && !hasPick ? isPick : null;
        if (want == null) {
            if (a.count(s -> s.is(ItemTags.PLANKS)) < 4 && a.count(s -> s.is(ItemTags.LOGS)) > 0) want = s -> s.is(ItemTags.PLANKS);
            else if (a.count(s -> s.is(Items.STICK)) < 2 && a.count(s -> s.is(ItemTags.PLANKS)) >= 2 && (needsAxe || needsPick)) want = s -> s.is(Items.STICK);
            else return;
        }
        for (var plan : Crafting.recipesFor(level, want)) {
            if (!Crafting.canCraft(a, plan)) continue;
            if (plan.needsTable() && a.mind.perception.craftingTables.isEmpty()) continue;
            out.add(new Mind.Candidate("craft", diligence + 0.2, () -> new Acts.Craft(a, plan)));
            return;
        }
    }

    /** Item lookup by id string. */
    static final class BuiltInItems {
        static Item byId(String id) {
            if (id == null) return null;
            var rid = net.minecraft.resources.Identifier.tryParse(id);
            return rid == null ? null : net.minecraft.core.registries.BuiltInRegistries.ITEM.getOptional(rid).orElse(null);
        }
    }
}
