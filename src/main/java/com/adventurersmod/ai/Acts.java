package com.adventurersmod.ai;

import com.adventurersmod.adapter.DialogueService;
import com.adventurersmod.entity.Adventurer;
import com.adventurersmod.entity.Body;
import com.adventurersmod.lore.*;
import com.adventurersmod.persona.*;
import java.util.*;
import java.util.function.Predicate;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.Container;
import net.minecraft.world.entity.*;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.*;
import net.minecraft.world.level.block.*;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;

/** The library of concrete activities. Each is small, interruptible, and obeys player-like physical rules via Body. */
public final class Acts {
    private Acts() {}

    // =========================================================== survival
    public static final class Flee extends Activity {
        private final LivingEntity threat; private BlockPos refuge;
        public Flee(Adventurer a, LivingEntity threat) { super("flee", a); this.threat = threat; verb = "fleeing"; timeout = 20 * 20; }
        @Override public void start(ServerLevel level) {
            a.setSprinting(true);
            Vec3 away = a.position().subtract(threat.position()).normalize().scale(16);
            BlockPos target = a.home != null && a.home.distSqr(threat.blockPosition()) > a.distanceToSqr(threat) ? a.home : BlockPos.containing(a.position().add(away));
            refuge = level.getHeightmapPos(net.minecraft.world.level.levelgen.Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, target);
            if (a.getHealth() < a.getMaxHealth() * 0.5 && a.body.hungryEnoughToEat()) a.body.eatBestFood();
        }
        @Override public Status tick(ServerLevel level) {
            if (!threat.isAlive() || a.distanceToSqr(threat) > 28 * 28) return Status.DONE;
            if (walkTo(refuge, 2, 1.35)) { Vec3 away = a.position().subtract(threat.position()).normalize().scale(12); refuge = BlockPos.containing(a.position().add(away)); }
            return stuck() ? Status.FAILED : Status.RUNNING;
        }
        @Override public double stickiness() { return 0.3; }
    }

    public static final class Fight extends Activity {
        private final LivingEntity target;
        public Fight(Adventurer a, LivingEntity target) { super("fight", a); this.target = target; verb = "fighting"; timeout = 20 * 60; }
        @Override public void start(ServerLevel level) { a.body.equipBest(); a.setTarget(target); }
        @Override public Status tick(ServerLevel level) {
            if (!target.isAlive()) { Learning.onKilled(a, target); return Status.DONE; }
            if (a.distanceToSqr(target) > 32 * 32) return Status.FAILED;
            double d2 = a.distanceToSqr(target);
            if (a.body.hasBowAndArrows() && d2 > 36 && d2 < 400) { a.getNavigation().stop(); a.body.bowAttack(level, target); }
            else {
                if (!ItemValues.isMeleeWeapon(a.getMainHandItem())) a.body.equipBest();
                if (!a.body.inMeleeRange(target)) walkTo(target, 1.2, 1.25);
                a.body.meleeAttack(level, target);
            }
            return Status.RUNNING;
        }
        @Override public void stop(ServerLevel level, String reason) { super.stop(level, reason); a.setTarget(null); if (a.isUsingItem()) a.stopUsingItem(); }
        @Override public double stickiness() { return 0.25; }
    }

    public static final class Eat extends Activity {
        public Eat(Adventurer a) { super("eat", a); verb = "eating"; timeout = 80; }
        @Override public Status tick(ServerLevel level) {
            if (ticks == 1 && !a.body.eatBestFood()) return Status.FAILED;
            return a.isUsingItem() ? Status.RUNNING : Status.DONE;
        }
    }

    public static final class Sleep extends Activity {
        private final BlockPos bed;
        public Sleep(Adventurer a, BlockPos bed) { super("sleep", a); this.bed = bed; verb = "sleeping"; timeout = 20 * 60 * 12; }
        @Override public Status tick(ServerLevel level) {
            if (!(level.getBlockState(bed).getBlock() instanceof BedBlock)) return Status.FAILED;
            if (level.isBrightOutside() && a.persona.needs.fatigue < 0.3) { if (a.isSleeping()) a.stopSleeping(); return Status.DONE; }
            if (a.isSleeping()) return Status.RUNNING;
            if (walkTo(bed, 1.8, 1.0)) {
                if (level.getBlockState(bed).getValue(BedBlock.OCCUPIED)) return Status.FAILED;
                a.startSleeping(bed);
            }
            return stuck() ? Status.FAILED : Status.RUNNING;
        }
        @Override public void stop(ServerLevel level, String reason) { super.stop(level, reason); if (a.isSleeping()) a.stopSleeping(); }
        @Override public double stickiness() { return 0.2; }
    }

    public static final class GoTo extends Activity {
        private final BlockPos target; private final double dist;
        public GoTo(Adventurer a, String id, BlockPos target, double dist, String verb) { super(id, a); this.target = target; this.dist = dist; this.verb = verb; timeout = 20 * 90; }
        @Override public Status tick(ServerLevel level) { if (walkTo(target, dist, 1.0)) return Status.DONE; return stuck() ? Status.FAILED : Status.RUNNING; }
    }

    // =========================================================== gathering / work
    /** Break blocks matching a predicate (trees, ores, stone...), then collect the drops — as a player would. */
    public static final class Gather extends Activity {
        private final Predicate<BlockState> what; private final int wanted; private int done; private BlockPos target; private final int radius;
        public Gather(Adventurer a, String id, String verb, Predicate<BlockState> what, int wanted, int radius) { super(id, a); this.what = what; this.wanted = wanted; this.verb = verb; this.radius = radius; timeout = 20 * 240; longTerm = true; }
        @Override public Status tick(ServerLevel level) {
            if (done >= wanted) return collect(level) ? Status.RUNNING : Status.DONE;
            if (a.freeSlots() == 0) return Status.DONE;
            if (target == null || !what.test(level.getBlockState(target))) {
                if (collect(level)) return Status.RUNNING;
                target = findTarget(level);
                if (target == null) return done > 0 ? Status.DONE : Status.FAILED;
            }
            if (!approachToTouch(target, 1.0)) { if (stuck()) { target = null; stuckTicks = 0; } return Status.RUNNING; }
            Body.Result r = a.body.breakBlock(level, target);
            if (r == Body.Result.DONE) { done++; target = null; }
            else if (r == Body.Result.FAILED) target = null;
            return Status.RUNNING;
        }
        private final Set<UUID> unreachable = new HashSet<>(); private UUID chasing; private int chaseTicks;
        private boolean collect(ServerLevel level) {
            List<ItemEntity> drops = new ArrayList<>(a.body.wantedDrops(8));
            drops.removeIf(d -> unreachable.contains(d.getUUID()));
            if (drops.isEmpty()) return false;
            ItemEntity d = drops.get(0);
            if (!d.getUUID().equals(chasing)) { chasing = d.getUUID(); chaseTicks = 0; }
            if (++chaseTicks > 120) { unreachable.add(d.getUUID()); return true; } // stuck in leaves, across water...
            walkTo(d, 0.8, 1.0);
            return true;
        }
        private BlockPos findTarget(ServerLevel level) {
            BlockPos c = a.blockPosition(); BlockPos best = null; double bd = Double.MAX_VALUE;
            BlockPos.MutableBlockPos m = new BlockPos.MutableBlockPos();
            for (int dx = -radius; dx <= radius; dx++) for (int dy = -4; dy <= 8; dy++) for (int dz = -radius; dz <= radius; dz++) {
                m.set(c.getX() + dx, c.getY() + dy, c.getZ() + dz);
                BlockState s = level.getBlockState(m);
                if (!what.test(s) || protectedBlock(level, m)) continue;
                double d = dx * dx + dy * dy * 2 + dz * dz;
                if (d < bd && reachableFromGround(level, m)) { bd = d; best = m.immutable(); }
            }
            return best;
        }
        private boolean reachableFromGround(ServerLevel level, BlockPos p) {
            for (var d : net.minecraft.core.Direction.values()) { BlockState n = level.getBlockState(p.relative(d)); if (n.isAir() || n.canBeReplaced()) return true; }
            return false;
        }
        @Override public double stickiness() { return 0.15 + Math.min(0.15, done * 0.03); }
    }

    /** Don't dismantle other people's homes: blocks near beds/doors that aren't natural are protected. */
    static boolean protectedBlock(ServerLevel level, BlockPos p) {
        BlockState s = level.getBlockState(p);
        if (s.is(BlockTags.LOGS)) { // only natural trees: logs with leaves nearby
            for (BlockPos q : BlockPos.betweenClosed(p.offset(-2, 0, -2), p.offset(2, 4, 2))) if (level.getBlockState(q).is(BlockTags.LEAVES)) return false;
            return true;
        }
        for (BlockPos q : BlockPos.betweenClosed(p.offset(-3, -2, -3), p.offset(3, 2, 3))) {
            Block b = level.getBlockState(q).getBlock();
            if (b instanceof BedBlock || b instanceof DoorBlock || b instanceof ChestBlock) return true;
        }
        return false;
    }

    public static final class Harvest extends Activity {
        private BlockPos target; private int done; private final Map<BlockPos, BlockState> replant = new LinkedHashMap<>();
        public Harvest(Adventurer a) { super("harvest", a); verb = "farming"; timeout = 20 * 120; }
        @Override public Status tick(ServerLevel level) {
            List<ItemEntity> drops = a.body.wantedDrops(6);
            if (!drops.isEmpty() && target == null) { walkTo(drops.get(0), 0.7, 1.0); return Status.RUNNING; }
            if (!replant.isEmpty() && target == null) {
                var e = replant.entrySet().iterator().next();
                Item seed = e.getValue().getBlock().asItem();
                if (a.count(st -> st.is(seed)) == 0 || !level.getBlockState(e.getKey()).isAir()) { replant.remove(e.getKey()); return Status.RUNNING; }
                if (!approachToTouch(e.getKey(), 1.0)) return stuck() ? Status.FAILED : Status.RUNNING;
                if (a.body.placeBlock(level, e.getKey(), e.getValue()) != Body.Result.RUNNING) replant.remove(e.getKey());
                return Status.RUNNING;
            }
            if (target == null) { target = a.mind.perception.nearestPos(a.mind.perception.matureCrops); if (target == null) return done > 0 || !replant.isEmpty() ? (replant.isEmpty() ? Status.DONE : Status.RUNNING) : Status.FAILED; }
            BlockState s = level.getBlockState(target);
            if (!(s.getBlock() instanceof CropBlock crop) || !crop.isMaxAge(s)) { a.mind.perception.matureCrops.remove(target); target = null; return Status.RUNNING; }
            if (!approachToTouch(target, 1.0)) return stuck() ? Status.FAILED : Status.RUNNING;
            if (a.body.breakBlock(level, target) == Body.Result.DONE) {
                done++; replant.put(target, crop.defaultBlockState());
                a.mind.perception.matureCrops.remove(target);
                a.persona.improveSkill("farming", 0.003);
                target = null;
            }
            return Status.RUNNING;
        }
    }

    public static final class Hunt extends Activity {
        private LivingEntity prey; private int kills; private final int wanted;
        public Hunt(Adventurer a, LivingEntity prey, int wanted) { super("hunt", a); this.prey = prey; this.wanted = wanted; verb = "hunting"; timeout = 20 * 180; longTerm = true; }
        @Override public void start(ServerLevel level) { a.body.equipBest(); }
        @Override public Status tick(ServerLevel level) {
            if (prey == null || !prey.isAlive()) {
                if (prey != null) { kills++; a.persona.improveSkill("hunting", 0.01); }
                List<ItemEntity> drops = a.body.wantedDrops(10);
                if (!drops.isEmpty()) { walkTo(drops.get(0), 0.8, 1.0); return Status.RUNNING; }
                if (kills >= wanted) return Status.DONE;
                prey = a.mind.perception.nearest(a.mind.perception.prey);
                if (prey == null) return kills > 0 ? Status.DONE : Status.FAILED;
            }
            double d2 = a.distanceToSqr(prey);
            if (a.body.hasBowAndArrows() && d2 > 25 && d2 < 300 && a.persona.skill("archery") > 0.4) { a.getNavigation().stop(); a.body.bowAttack(level, prey); }
            else { if (!a.body.inMeleeRange(prey)) walkTo(prey, 1.2, 1.2); a.body.meleeAttack(level, prey); }
            return stuck() ? Status.FAILED : Status.RUNNING;
        }
    }

    public static final class CollectDrops extends Activity {
        public CollectDrops(Adventurer a) { super("collect", a); verb = "gathering"; timeout = 20 * 20; }
        @Override public Status tick(ServerLevel level) {
            List<ItemEntity> drops = a.body.wantedDrops(10);
            if (drops.isEmpty()) return Status.DONE;
            walkTo(drops.get(0), 0.7, 1.05);
            return stuck() ? Status.FAILED : Status.RUNNING;
        }
    }

    /** Use a container (home chest): deposit surplus or withdraw what's needed. */
    public static final class UseChest extends Activity {
        private final BlockPos chest; private final Predicate<ItemStack> deposit, withdraw; private final int withdrawMax;
        public UseChest(Adventurer a, String id, BlockPos chest, Predicate<ItemStack> deposit, Predicate<ItemStack> withdraw, int withdrawMax) {
            super(id, a); this.chest = chest; this.deposit = deposit; this.withdraw = withdraw; this.withdrawMax = withdrawMax; verb = "idle"; timeout = 20 * 60;
        }
        @Override public Status tick(ServerLevel level) {
            if (!(level.getBlockEntity(chest) instanceof Container)) return Status.FAILED;
            if (!approachToTouch(chest, 1.0)) return stuck() ? Status.FAILED : Status.RUNNING;
            Container c = a.body.openContainer(level, chest);
            if (c == null) return Status.FAILED;
            if (ticks % 10 != 0) return Status.RUNNING;
            if (deposit != null) a.body.deposit(c, deposit);
            if (withdraw != null) a.body.withdraw(c, withdraw, withdrawMax);
            a.body.equipBest();
            return Status.DONE;
        }
    }

    /** Open containers found in a place and take what seems valuable (player-like looting). */
    public static final class Loot extends Activity {
        private BlockPos chest; private final Set<BlockPos> visited = new HashSet<>(); private double found;
        public Loot(Adventurer a) { super("loot", a); verb = "looting"; timeout = 20 * 90; }
        @Override public Status tick(ServerLevel level) {
            if (chest == null) {
                for (BlockPos p : a.mind.perception.containers) if (!visited.contains(p) && !isSomeonesHome(level, p)) { chest = p; break; }
                if (chest == null) { if (found > 0) Learning.onLootFound(a, found); return visited.isEmpty() ? Status.FAILED : Status.DONE; }
            }
            if (!approachToTouch(chest, 1.0)) { if (stuck()) { visited.add(chest); chest = null; stuckTicks = 0; } return Status.RUNNING; }
            if (level.getBlockEntity(chest) instanceof net.minecraft.world.level.block.entity.RandomizableContainerBlockEntity rc) rc.unpackLootTable(null);
            Container c = a.body.openContainer(level, chest);
            if (c != null && ticks % 10 == 0) {
                for (int i = 0; i < c.getContainerSize(); i++) found += ItemValues.worth(c.getItem(i));
                a.body.withdraw(c, s -> a.mind.wantsItem(s), 64 * 6);
                a.body.equipBest();
                visited.add(chest); chest = null;
            }
            return Status.RUNNING;
        }
        private boolean isSomeonesHome(ServerLevel level, BlockPos p) {
            for (Adventurer o : level.getEntitiesOfClass(Adventurer.class, new net.minecraft.world.phys.AABB(p).inflate(48), o -> o.home != null)) if (o.home.distSqr(p) < 100) return o != a || false;
            return false;
        }
    }

    public static final class Fish extends Activity {
        private final BlockPos water; private int catches;
        public Fish(Adventurer a, BlockPos water) { super("fish", a); this.water = water; verb = "fishing"; timeout = 20 * 150; }
        @Override public Status tick(ServerLevel level) {
            if (!walkTo(water, 3, 1.0)) return stuck() ? Status.FAILED : Status.RUNNING;
            a.getLookControl().setLookAt(Vec3.atCenterOf(water));
            // No rod mechanics for mobs: waiting at the water with a rod yields catches at a skill-based rate.
            if (ticks % 200 == 0 && a.getRandom().nextDouble() < 0.4 + a.persona.skill("fishing") * 0.5 && (a.count(s -> s.getItem() instanceof FishingRodItem) > 0 || a.getMainHandItem().getItem() instanceof FishingRodItem)) {
                a.addToInventory(new ItemStack(a.getRandom().nextFloat() < 0.7 ? Items.COD : Items.SALMON)); catches++; a.persona.improveSkill("fishing", 0.01); a.swingMain();
            }
            return catches >= 4 ? Status.DONE : Status.RUNNING;
        }
    }

    public static final class Patrol extends Activity {
        private final BlockPos center; private BlockPos point;
        public Patrol(Adventurer a, BlockPos center) { super("patrol", a); this.center = center; verb = "guarding"; timeout = 20 * 90; }
        @Override public Status tick(ServerLevel level) {
            if (point == null || walkTo(point, 2, 0.8)) {
                point = center.offset(a.getRandom().nextInt(24) - 12, 0, a.getRandom().nextInt(24) - 12);
                point = level.getHeightmapPos(net.minecraft.world.level.levelgen.Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, point);
            }
            return Status.RUNNING;
        }
    }

    public static final class Wander extends Activity {
        private final BlockPos anchor; private final int range; private BlockPos point; private int pause;
        public Wander(Adventurer a, BlockPos anchor, int range) { super("wander", a); this.anchor = anchor; this.range = range; verb = "wandering"; timeout = 20 * 45; }
        @Override public Status tick(ServerLevel level) {
            if (pause > 0) { pause--; return Status.RUNNING; }
            if (point == null || walkTo(point, 1.5, 0.7) || stuck()) {
                stuckTicks = 0; pause = 40 + a.getRandom().nextInt(100);
                point = level.getHeightmapPos(net.minecraft.world.level.levelgen.Heightmap.Types.MOTION_BLOCKING_NO_LEAVES,
                    anchor.offset(a.getRandom().nextInt(range * 2 + 1) - range, 0, a.getRandom().nextInt(range * 2 + 1) - range));
            }
            return Status.RUNNING;
        }
        @Override public double stickiness() { return 0.0; }
    }

    public static final class Craft extends Activity {
        private final Crafting.Plan plan; private BlockPos table;
        public Craft(Adventurer a, Crafting.Plan plan) { super("craft", a); this.plan = plan; verb = "crafting"; timeout = 20 * 40; }
        @Override public Status tick(ServerLevel level) {
            if (plan.needsTable()) {
                if (table == null) table = a.mind.perception.nearestPos(a.mind.perception.craftingTables);
                if (table == null) return Status.FAILED;
                if (!approachToTouch(table, 1.0)) return stuck() ? Status.FAILED : Status.RUNNING;
            }
            if (ticks < 20) return Status.RUNNING; // crafting takes a moment
            return Crafting.craft(a, plan) ? Status.DONE : Status.FAILED;
        }
    }

    // =========================================================== curiosity, social
    /** Approach something unfamiliar (at a distance that reflects caution), study it, and learn. */
    public static final class Investigate extends Activity {
        private final LivingEntity creature; private final BlockPos block;
        public Investigate(Adventurer a, LivingEntity creature, BlockPos block) { super("investigate", a); this.creature = creature; this.block = block; verb = "searching"; timeout = 20 * 30; }
        @Override public Status tick(ServerLevel level) {
            double keep = 3 + (1 - a.persona.trait("bravery")) * 8;
            if (creature != null) {
                if (!creature.isAlive()) return Status.DONE;
                a.getLookControl().setLookAt(creature, 30, 30);
                if (a.distanceTo(creature) > keep + 1) walkTo(creature, keep, 0.8); else a.getNavigation().stop();
                if (ticks > 100) {
                    ThingKnowledge k = Learning.observe(a, creature);
                    k.understood = true; k.confidence = Math.min(1, k.confidence + 0.15);
                    a.persona.needs.boredom = Math.max(0, a.persona.needs.boredom - 0.4);
                    a.persona.remember(new MemoryEvent(a.now(), "studied", k.key, k.name, 0.3, 0.3));
                    return Status.DONE;
                }
            } else if (block != null) {
                if (!approachToTouch(block, 0.9)) return stuck() ? Status.FAILED : Status.RUNNING;
                if (ticks > 60) { Learning.examineBlock(a, level.getBlockState(block)); return Status.DONE; }
            }
            return Status.RUNNING;
        }
    }

    /** Seek out another adventurer and have a conversation (multi-turn, with real knowledge exchange). */
    public static final class Converse extends Activity {
        private final Adventurer other; private int turns; private int nextTurn;
        public Converse(Adventurer a, Adventurer other) { super("converse", a); this.other = other; verb = "socializing"; timeout = 20 * 60; }
        @Override public Status tick(ServerLevel level) {
            if (!other.isAlive() || a.distanceToSqr(other) > 40 * 40) return Status.FAILED;
            if (!walkTo(other, 2.5, 0.9)) return stuck() ? Status.FAILED : Status.RUNNING;
            a.getLookControl().setLookAt(other, 30, 30);
            if (other.mind.currentKey != null && other.mind.currentKey.startsWith("flee")) return Status.FAILED;
            other.getLookControl().setLookAt(a, 30, 30);
            if (ticks < nextTurn) return Status.RUNNING;
            boolean more = DialogueService.npcExchange(a, other, level, turns);
            turns++; nextTurn = ticks + 70 + a.getRandom().nextInt(50);
            a.persona.needs.loneliness = Math.max(0, a.persona.needs.loneliness - 0.25);
            other.persona.needs.loneliness = Math.max(0, other.persona.needs.loneliness - 0.2);
            return more && turns < 2 + (int) (a.persona.trait("extraversion") * 3) ? Status.RUNNING : Status.DONE;
        }
    }

    public static final class ApproachPlayer extends Activity {
        private final Player player; private final String purpose; private boolean spoke;
        public ApproachPlayer(Adventurer a, Player p, String purpose) { super("approach_player", a); this.player = p; this.purpose = purpose; verb = "socializing"; timeout = 20 * 30; }
        @Override public Status tick(ServerLevel level) {
            if (!player.isAlive() || a.distanceToSqr(player) > 48 * 48) return Status.FAILED;
            if (!walkTo(player, 3.0, 0.9)) return stuck() ? Status.FAILED : Status.RUNNING;
            a.getLookControl().setLookAt(player, 30, 30);
            if (!spoke) { spoke = true; DialogueService.approachPlayer(a, level, player, purpose); }
            return ticks > 100 ? Status.DONE : Status.RUNNING;
        }
    }

    public static final class Follow extends Activity {
        private final Entity leader; private final double dist;
        public Follow(Adventurer a, Entity leader, double dist, String verb) { super("follow", a); this.leader = leader; this.dist = dist; this.verb = verb; timeout = 20 * 60; }
        @Override public Status tick(ServerLevel level) {
            if (!leader.isAlive() || leader.level() != a.level()) return Status.FAILED;
            if (a.distanceToSqr(leader) > 64 * 64) { return Status.FAILED; }
            if (a.distanceToSqr(leader) > dist * dist) walkTo(leader, dist * 0.7, a.distanceToSqr(leader) > 144 ? 1.3 : 1.0);
            else { a.getNavigation().stop(); a.getLookControl().setLookAt(leader, 10, 10); }
            return Status.RUNNING;
        }
        @Override public double stickiness() { return 0.05; }
    }

    /** Travel toward a far destination (exploring, heading out on an expedition, returning home). */
    public static class Travel extends Activity {
        private final BlockPos dest; private BlockPos waypoint;
        public Travel(Adventurer a, String id, BlockPos dest, String verb) { super(id, a); this.dest = dest; this.verb = verb; timeout = 20 * 300; longTerm = true; }
        @Override public Status tick(ServerLevel level) {
            if (a.blockPosition().distSqr(dest) < 36) return Status.DONE;
            if (waypoint == null || walkTo(waypoint, 3, 1.0) || stuck()) {
                stuckTicks = 0;
                Vec3 dir = Vec3.atCenterOf(dest).subtract(a.position());
                double len = dir.length();
                Vec3 step = len > 24 ? dir.normalize().scale(24) : dir;
                BlockPos w = BlockPos.containing(a.position().add(step).add(a.getRandom().nextInt(5) - 2, 0, a.getRandom().nextInt(5) - 2));
                waypoint = level.getHeightmapPos(net.minecraft.world.level.levelgen.Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, w);
            }
            return Status.RUNNING;
        }
        @Override public double stickiness() { return 0.15; }
    }

    static String itemId(ItemStack s) { return BuiltInRegistries.ITEM.getKey(s.getItem()).toString(); }
}
