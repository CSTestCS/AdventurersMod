package com.adventurersmod.ai;

import com.adventurersmod.adapter.DialogueService;
import com.adventurersmod.entity.Adventurer;
import com.adventurersmod.lore.ItemValues;
import com.adventurersmod.persona.*;
import java.util.*;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.Vec3;

/** Shared undertakings. Decisions are reached by members voicing their own judgement, not by a script. */
public final class GroupActs {
    private GroupActs() {}

    /** A member's personal view of a risky place, from their own knowledge, gear, health and temperament. */
    public record RiskView(double danger, double reward, double vote, String dangerKey, String dangerName, boolean sawThreat) {}

    public static RiskView assess(Adventurer a, Group g) {
        Persona p = a.persona;
        ThingKnowledge sk = g.targetKey == null ? null : p.lore.get(g.targetKey);
        double danger = sk == null ? 0.3 : sk.danger * Math.max(0.4, sk.confidence) + (sk.confidence < 0.3 ? 0.15 : 0);
        double reward = sk == null ? 0.35 : sk.loot * Math.max(0.4, sk.confidence) + (sk.confidence < 0.3 ? 0.25 * p.trait("curiosity") : 0);
        String dk = null, dn = null; boolean saw = false;
        for (LivingEntity t : a.mind.perception.threats) {
            ThingKnowledge tk = p.lore.get(com.adventurersmod.lore.WorldKnowledge.key(t.getType()));
            if (tk != null && t.blockPosition().distSqr(g.target) < 40 * 40) { danger += tk.danger * 0.25; if (dk == null) { dk = tk.key; dn = tk.name; saw = true; } }
        }
        double gear = 0; for (EquipmentSlot s : new EquipmentSlot[]{EquipmentSlot.HEAD, EquipmentSlot.CHEST, EquipmentSlot.LEGS, EquipmentSlot.FEET}) gear += ItemValues.armorScore(a.getItemBySlot(s), s);
        danger -= Math.min(0.25, gear / 60 + (ItemValues.weaponScore(a.getMainHandItem()) - 1) / 30);
        danger += (1 - a.getHealth() / a.getMaxHealth()) * 0.4 + p.timesInjuredBadly * 0.03;
        double vote = reward * (0.6 + p.trait("greed") * 0.5 + p.trait("curiosity") * 0.3) - danger * (1.35 - p.trait("bravery")) + (p.recklessStreak ? 0.2 : 0);
        return new RiskView(Math.max(0, danger), reward, vote, dk, dn, saw);
    }

    /** Leader-driven expedition: travel, debate at the threshold, then explore and loot, or turn back. */
    public static final class Expedition extends Activity {
        private final Group g; private int turnIdx; private int nextTurn; private List<Adventurer> crew = List.of();
        public Expedition(Adventurer a, Group g) { super("expedition", a); this.g = g; verb = "exploring"; timeout = 20 * 600; longTerm = true; }
        @Override public void start(ServerLevel level) { if (g.phase.equals("idle")) setPhase("travel"); }
        private void setPhase(String ph) { g.phase = ph; g.phaseSince = a.now(); for (Adventurer m : crew) if (m.mind.group != null) m.mind.group.phase = ph; }
        @Override public Status tick(ServerLevel level) {
            if (g.target == null) return Status.FAILED;
            if (ticks % 40 == 1) crew = members(level, a, g);
            switch (g.phase) {
                case "travel" -> {
                    if (a.blockPosition().distSqr(g.target) < 22 * 22) { setPhase("debate"); turnIdx = 0; nextTurn = ticks + 20; g.votes.clear(); return Status.RUNNING; }
                    travel(level);
                }
                case "debate" -> {
                    a.getNavigation().stop();
                    List<Adventurer> speakers = new ArrayList<>(crew); speakers.add(a);
                    if (ticks < nextTurn) return Status.RUNNING;
                    if (turnIdx < speakers.size()) {
                        Adventurer s = speakers.get(turnIdx++);
                        RiskView v = assess(s, g);
                        g.votes.put(s.getUUID(), v.vote() * (s == a ? 1.5 : 1.0));
                        DialogueService.debate(s, level, g, v, speakers);
                        nextTurn = ticks + 70;
                        return Status.RUNNING;
                    }
                    double total = 0; for (double v : g.votes.values()) total += v;
                    boolean enter = total > 0;
                    DialogueService.announceDecision(a, level, g, enter);
                    setPhase(enter ? "explore" : "return");
                    if (!enter) { ThingKnowledge k = a.persona.lore.get(g.targetKey); if (k != null) k.danger = Math.min(1, k.danger + 0.05); }
                }
                case "explore" -> {
                    if (a.now() - g.phaseSince > 20 * 240) { setPhase("return"); return Status.RUNNING; }
                    if (a.mind.perception.containers.isEmpty() || a.blockPosition().distSqr(g.target) > 9) { if (walkTo(g.target, 2.5, 1.0)) { /* inside */ } }
                    if (!a.mind.perception.containers.isEmpty()) {
                        Acts.Loot loot = new Acts.Loot(a); loot.start(level);
                        a.mind.current = loot; a.mind.currentKey = "loot"; // hand off to looting, expedition resumes after
                        if (!a.mind.deferred.contains("expedition")) a.mind.deferred.addFirst("expedition");
                        PlaceMemory pm = place(); if (pm != null) pm.explored = true;
                        return Status.RUNNING;
                    }
                }
                case "return" -> {
                    BlockPos back = g.camp != null ? g.camp : a.home;
                    PlaceMemory pm = place(); if (pm != null) pm.explored = true;
                    if (back == null || a.blockPosition().distSqr(back) < 64) { setPhase("idle"); g.target = null; return Status.DONE; }
                    if (walkTo(back, 6, 1.0) && false) return Status.DONE;
                }
                default -> { return Status.DONE; }
            }
            return Status.RUNNING;
        }
        private BlockPos wp;
        private void travel(ServerLevel level) {
            if (wp == null || walkTo(wp, 3, 0.95) || stuck()) {
                stuckTicks = 0;
                Vec3 dir = Vec3.atCenterOf(g.target).subtract(a.position());
                Vec3 step = dir.length() > 20 ? dir.normalize().scale(20) : dir;
                wp = level.getHeightmapPos(net.minecraft.world.level.levelgen.Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, BlockPos.containing(a.position().add(step)));
            }
        }
        private PlaceMemory place() { for (PlaceMemory p : a.persona.places.values()) if (g.targetKey != null && g.targetKey.equals(p.structureId) && p.distSq(g.target.getX(), p.y, g.target.getZ()) < 64 * 64) return p; return null; }
        @Override public double stickiness() { return 0.2; }
    }

    public static List<Adventurer> members(ServerLevel level, Adventurer leader, Group g) {
        return level.getEntitiesOfClass(Adventurer.class, leader.getBoundingBox().inflate(48), o -> o != leader && o.mind.group != null && g.id.equals(o.mind.group.id));
    }

    // =========================================================== bandits
    public static double strengthOf(LivingEntity e) {
        double armor = e.getArmorValue(), hp = e.getHealth();
        double weapon = e instanceof Player p ? ItemValues.weaponScore(p.getMainHandItem()) : e instanceof Adventurer a ? ItemValues.weaponScore(a.getMainHandItem()) : 2;
        return hp / 20 + armor / 10 + weapon / 6;
    }

    /** Gang leader approaches a traveller, the gang closes in, and the leader demands payment. */
    public static final class Extort extends Activity {
        private final Player target; private boolean demanded; private int waitTicks;
        public Extort(Adventurer a, Player target) { super("extort", a); this.target = target; verb = "wandering"; timeout = 20 * 90; }
        @Override public void start(ServerLevel level) { a.mind.extortTarget = target.getUUID(); a.mind.extortState = "approach"; for (Adventurer m : gang(level)) { m.mind.extortTarget = target.getUUID(); m.mind.extortState = "approach"; } }
        private List<Adventurer> gang(ServerLevel level) { return a.mind.group == null ? List.of() : members(level, a, a.mind.group); }
        @Override public Status tick(ServerLevel level) {
            if (!target.isAlive() || a.distanceToSqr(target) > 40 * 40) return Status.FAILED;
            String st = a.mind.extortState;
            if ("paid".equals(st) || "backed_off".equals(st)) { a.mind.cooldowns.put("extort:" + target.getUUID(), a.now() + 24000); return Status.DONE; }
            if ("fight".equals(st)) {
                for (Adventurer m : gang(level)) m.mind.extortState = "fight";
                if (!a.body.inMeleeRange(target)) walkTo(target, 1.2, 1.2);
                a.body.meleeAttack(level, target);
                return Status.RUNNING;
            }
            if (!demanded) {
                if (walkTo(target, 3.2, 1.0)) {
                    a.getLookControl().setLookAt(target, 30, 30);
                    int price = Extortion.price(a, target);
                    a.mind.extortState = "demanded";
                    for (Adventurer m : gang(level)) m.mind.extortState = "demanded";
                    if (target instanceof ServerPlayer sp) DialogueService.demandPayment(a, level, sp, price);
                    demanded = true;
                }
                return Status.RUNNING;
            }
            a.getLookControl().setLookAt(target, 30, 30);
            if (a.distanceToSqr(target) > 36) walkTo(target, 3, 1.1);
            if (++waitTicks > 20 * 30) { Extortion.resolve(a, level, (ServerPlayer) target, "ignore"); }
            return Status.RUNNING;
        }
        @Override public void stop(ServerLevel level, String reason) {
            super.stop(level, reason);
            if (!"fight".equals(a.mind.extortState)) { a.mind.extortState = null; for (Adventurer m : gang(level)) m.mind.extortState = null; }
        }
        @Override public double stickiness() { return 0.3; }
    }

    /** Gang members flank the target while the leader talks. */
    public static final class Flank extends Activity {
        private final Player target; private final double angle;
        public Flank(Adventurer a, Player target) { super("flank", a); this.target = target; this.angle = a.getRandom().nextDouble() * Math.PI * 2; verb = "wandering"; timeout = 20 * 60; }
        @Override public Status tick(ServerLevel level) {
            if (!target.isAlive() || a.mind.extortState == null) return Status.DONE;
            if ("fight".equals(a.mind.extortState)) {
                if (!a.body.inMeleeRange(target)) walkTo(target, 1.2, 1.2);
                a.body.meleeAttack(level, target); return Status.RUNNING;
            }
            BlockPos spot = BlockPos.containing(target.getX() + Math.cos(angle + ticks * 0.002) * 4, target.getY(), target.getZ() + Math.sin(angle) * 4);
            walkTo(spot, 1.2, 1.0);
            a.getLookControl().setLookAt(target, 30, 30);
            return Status.RUNNING;
        }
    }

    /** Outcomes of a shakedown, decided by the gang's temperament and the relative strength they perceive. */
    public static final class Extortion {
        public static int price(Adventurer leader, Player p) {
            int carried = 0; for (ItemStack s : p.getInventory().getNonEquipmentItems()) carried += (int) ItemValues.worth(s);
            return Math.max(3, Math.min(32, (int) (carried * (0.15 + leader.persona.trait("greed") * 0.2)) + 3));
        }
        public static void resolve(Adventurer leader, ServerLevel level, ServerPlayer p, String choice) {
            List<Adventurer> gang = leader.mind.group == null ? List.of() : members(level, leader, leader.mind.group);
            double gangStr = strengthOf(leader); for (Adventurer m : gang) gangStr += strengthOf(m);
            double playerStr = strengthOf(p);
            RelationshipRecord r = leader.persona.relationOrNew(p.getUUID(), p.getName().getString(), true, leader.now());
            String outcome;
            switch (choice) {
                case "pay" -> {
                    int price = price(leader, p);
                    int paid = removeEmeralds(p, price);
                    if (paid >= price) { leader.addToInventory(new ItemStack(net.minecraft.world.item.Items.EMERALD, paid)); outcome = "paid"; r.nudge("respect", -0.1); r.nudge("hostility", -0.2); }
                    else { if (paid > 0) leader.addToInventory(new ItemStack(net.minecraft.world.item.Items.EMERALD, paid)); outcome = decideFight(leader, gangStr, playerStr * 0.8) ? "fight" : "backed_off"; }
                }
                case "persuade" -> {
                    double chance = 0.25 + leader.persona.trait("agreeableness") * 0.3 + (playerStr - gangStr / Math.max(1, gang.size() + 1)) * 0.1 + r.affection * 0.3;
                    outcome = level.getRandom().nextDouble() < chance ? "backed_off" : decideFight(leader, gangStr, playerStr) ? "fight" : "backed_off";
                }
                case "fight" -> { outcome = "fight"; r.nudge("hostility", 0.5); r.nudge("respect", 0.2); }
                default -> outcome = decideFight(leader, gangStr, playerStr) ? "fight" : "backed_off";
            }
            leader.mind.extortState = outcome;
            for (Adventurer m : gang) m.mind.extortState = outcome;
            if (outcome.equals("fight")) { r.nudge("hostility", 0.4); for (Adventurer m : gang) m.persona.relationOrNew(p.getUUID(), p.getName().getString(), true, m.now()).nudge("hostility", 0.5); }
            DialogueService.extortionOutcome(leader, level, p, outcome, choice);
        }
        private static boolean decideFight(Adventurer leader, double gangStr, double playerStr) {
            double nerve = leader.persona.trait("bravery") * 0.6 + leader.persona.trait("pride") * 0.3 + (1 - leader.persona.trait("agreeableness")) * 0.3;
            return gangStr * (0.6 + nerve) > playerStr * 1.4;
        }
        private static int removeEmeralds(ServerPlayer p, int n) {
            int left = n; var inv = p.getInventory();
            for (int i = 0; i < inv.getContainerSize() && left > 0; i++) {
                ItemStack s = inv.getItem(i);
                if (s.is(net.minecraft.world.item.Items.EMERALD)) { int t = Math.min(left, s.getCount()); s.shrink(t); left -= t; }
            }
            return n - left;
        }
    }
}
