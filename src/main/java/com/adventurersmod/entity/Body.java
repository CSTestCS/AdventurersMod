package com.adventurersmod.entity;

import com.adventurersmod.Config;
import com.adventurersmod.lore.ItemValues;
import java.util.*;
import java.util.function.Predicate;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.Container;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.*;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.projectile.ProjectileUtil;
import net.minecraft.world.entity.projectile.arrow.AbstractArrow;
import net.minecraft.world.entity.projectile.Projectile;
import net.minecraft.world.item.*;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.gameevent.GameEvent;
import net.minecraft.world.phys.*;

/**
 * Player-equivalent physical capabilities. Every world interaction goes through the same constraints a player has:
 * block reach (BLOCK_INTERACTION_RANGE, 4.5), line of sight to the targeted face, real mining time from tool and
 * hardness, materials consumed from the inventory, attack cooldowns, and container access within reach.
 */
public final class Body {
    public enum Result { RUNNING, DONE, FAILED }
    private final Adventurer a;
    private BlockPos breaking; private float breakProgress; private int lastStage = -1;
    private int attackCooldown, placeCooldown, bowCharge;
    private int containerTicks; private BlockPos containerPos;
    public int eatCooldown;

    Body(Adventurer a) { this.a = a; }

    void tick(ServerLevel level) {
        if (attackCooldown > 0) attackCooldown--;
        if (placeCooldown > 0) placeCooldown--;
        if (eatCooldown > 0) eatCooldown--;
        if (containerPos != null && --containerTicks <= 0) closeContainer(level);
        if (breaking != null && a.distanceToSqr(Vec3.atCenterOf(breaking)) > 64) cancelBreak(level);
    }

    public double reach() { return a.getAttributeValue(Attributes.BLOCK_INTERACTION_RANGE); }
    public double entityReach() { return a.getAttributeValue(Attributes.ENTITY_INTERACTION_RANGE); }

    // ------------------------------------------------------------------ perception helpers
    /** True if the block at pos is within reach and its surface can be seen (the same check a player's crosshair implies). */
    public boolean canTouch(BlockPos pos) {
        Vec3 eye = a.getEyePosition();
        AABB box = new AABB(pos);
        Vec3 closest = new Vec3(Mth(eye.x, box.minX, box.maxX), Mth(eye.y, box.minY, box.maxY), Mth(eye.z, box.minZ, box.maxZ));
        if (eye.distanceTo(closest) > reach()) return false;
        Vec3 center = Vec3.atCenterOf(pos);
        BlockHitResult hit = a.level().clip(new ClipContext(eye, center, ClipContext.Block.OUTLINE, ClipContext.Fluid.NONE, a));
        return hit.getType() == HitResult.Type.MISS || hit.getBlockPos().equals(pos);
    }
    private static double Mth(double v, double lo, double hi) { return Math.max(lo, Math.min(hi, v)); }

    /** A face of an existing neighbour that can be clicked to place into pos, or null. */
    public Direction placementFace(BlockPos pos) {
        Vec3 eye = a.getEyePosition();
        for (Direction d : Direction.values()) {
            BlockPos support = pos.relative(d);
            BlockState st = a.level().getBlockState(support);
            if (st.isAir() || st.canBeReplaced()) continue;
            Vec3 facePoint = Vec3.atCenterOf(pos).add(d.getStepX() * 0.5, d.getStepY() * 0.5, d.getStepZ() * 0.5);
            if (eye.distanceTo(facePoint) > reach()) continue;
            BlockHitResult hit = a.level().clip(new ClipContext(eye, facePoint.add(Vec3.atLowerCornerOf(d.getUnitVec3i()).scale(0.01)), ClipContext.Block.OUTLINE, ClipContext.Fluid.NONE, a));
            if (hit.getType() == HitResult.Type.MISS || hit.getBlockPos().equals(support)) return d;
        }
        return null;
    }

    // ------------------------------------------------------------------ block breaking
    public Result breakBlock(ServerLevel level, BlockPos pos) {
        if (!Config.GRIEFING.get()) return Result.FAILED;
        BlockState state = level.getBlockState(pos);
        if (state.isAir()) { cancelBreak(level); return Result.DONE; }
        float hardness = state.getDestroySpeed(level, pos);
        if (hardness < 0) return Result.FAILED;
        if (!canTouch(pos)) return Result.FAILED;
        if (!pos.equals(breaking)) { cancelBreak(level); breaking = pos.immutable(); breakProgress = 0; selectTool(state); }
        a.getLookControl().setLookAt(Vec3.atCenterOf(pos));
        ItemStack tool = a.getMainHandItem();
        boolean correct = !state.requiresCorrectToolForDrops() || tool.isCorrectToolForDrops(state);
        float speed = (float) ItemValues.toolSpeed(tool, state);
        float delta = hardness == 0 ? 1 : speed / hardness / (correct ? 30f : 100f);
        if (!a.onGround()) delta /= 5f;
        if (a.isInWater()) delta /= 5f;
        breakProgress += delta;
        if (a.tickCount % 5 == 0) { a.swingMain(); level.playSound(null, pos, state.getSoundType().getHitSound(), SoundSource.BLOCKS, 0.25f, 0.5f); }
        int stage = (int) (breakProgress * 10);
        if (stage != lastStage) { level.destroyBlockProgress(a.getId(), pos, stage); lastStage = stage; }
        if (breakProgress < 1) return Result.RUNNING;
        BlockEntity be = level.getBlockEntity(pos);
        if (correct) Block.dropResources(state, level, pos, be, a, tool);
        level.destroyBlock(pos, false, a);
        if (!tool.isEmpty() && tool.isDamageableItem()) tool.hurtAndBreak(1, a, EquipmentSlot.MAINHAND);
        cancelBreak(level);
        String skill = state.is(net.minecraft.tags.BlockTags.LOGS) ? "woodcutting" : "mining";
        a.persona.improveSkill(skill, 0.002);
        return Result.DONE;
    }
    public void cancelBreak(ServerLevel level) {
        if (breaking != null) level.destroyBlockProgress(a.getId(), breaking, -1);
        breaking = null; breakProgress = 0; lastStage = -1;
    }
    private void selectTool(BlockState state) {
        double best = ItemValues.toolSpeed(a.getMainHandItem(), state); int bestSlot = -1;
        for (int i = 0; i < a.inventory.getContainerSize(); i++) {
            ItemStack s = a.inventory.getItem(i);
            if (s.isEmpty()) continue;
            double sp = ItemValues.toolSpeed(s, state) + (s.isCorrectToolForDrops(state) ? 0.5 : 0);
            if (sp > best + 0.01) { best = sp; bestSlot = i; }
        }
        if (bestSlot >= 0) swapIntoHand(bestSlot);
    }
    private void swapIntoHand(int slot) {
        ItemStack inHand = a.getMainHandItem().copy();
        a.setItemSlot(EquipmentSlot.MAINHAND, a.inventory.getItem(slot).copy());
        a.inventory.setItem(slot, inHand);
    }

    // ------------------------------------------------------------------ block placing
    /** Place one block item into pos, consuming it from the inventory. */
    public Result placeBlock(ServerLevel level, BlockPos pos, BlockState target) {
        if (!Config.GRIEFING.get()) return Result.FAILED;
        if (placeCooldown > 0) return Result.RUNNING;
        BlockState current = level.getBlockState(pos);
        if (current.equals(target)) return Result.DONE;
        if (!current.canBeReplaced()) return Result.FAILED;
        Item item = target.getBlock().asItem();
        if (item == Items.AIR) return Result.FAILED;
        if (a.count(s -> s.is(item)) <= 0) return Result.FAILED;
        if (placementFace(pos) == null) return Result.FAILED;
        if (!level.getEntities((Entity) null, new AABB(pos), e -> e instanceof LivingEntity && !e.isSpectator()).isEmpty() && target.isSolid()) return Result.FAILED;
        if (!target.canSurvive(level, pos)) return Result.FAILED;
        a.getLookControl().setLookAt(Vec3.atCenterOf(pos));
        a.take(s -> s.is(item), 1);
        level.setBlock(pos, target, Block.UPDATE_ALL);
        level.playSound(null, pos, target.getSoundType().getPlaceSound(), SoundSource.BLOCKS, 1f, 0.8f);
        level.gameEvent(a, GameEvent.BLOCK_PLACE, pos);
        a.swingMain();
        placeCooldown = 4; // like a player's right-click delay
        a.persona.improveSkill("building", 0.001);
        return Result.DONE;
    }

    // ------------------------------------------------------------------ combat
    public boolean inMeleeRange(Entity t) {
        double r = entityReach() + t.getBbWidth() * 0.5 + 0.3;
        return a.distanceToSqr(t) <= r * r && a.hasLineOfSight(t);
    }
    public boolean meleeAttack(ServerLevel level, LivingEntity t) {
        a.getLookControl().setLookAt(t, 30, 30);
        if (attackCooldown > 0 || !inMeleeRange(t)) return false;
        double speed = a.getAttributeValue(Attributes.ATTACK_SPEED);
        attackCooldown = (int) Math.max(4, Math.ceil(20 / Math.max(0.5, speed)));
        a.swingMain();
        boolean hit = a.doHurtTarget(level, t);
        if (hit) a.persona.improveSkill("combat", 0.004);
        return hit;
    }
    public boolean hasBowAndArrows() { return a.count(ItemValues::isArrow) > 0 && (ItemValues.isRanged(a.getMainHandItem()) || !a.find(ItemValues::isRanged).isEmpty()); }
    /** Charges and releases a bow at a target with player-like timing. Returns true when an arrow was shot. */
    public boolean bowAttack(ServerLevel level, LivingEntity t) {
        if (!ItemValues.isRanged(a.getMainHandItem())) {
            for (int i = 0; i < a.inventory.getContainerSize(); i++) if (ItemValues.isRanged(a.inventory.getItem(i))) { swapIntoHand(i); break; }
        }
        ItemStack bow = a.getMainHandItem();
        if (!(bow.getItem() instanceof BowItem) || !a.hasLineOfSight(t)) { bowCharge = 0; if (a.isUsingItem()) a.stopUsingItem(); return false; }
        a.getLookControl().setLookAt(t, 30, 30);
        if (!a.isUsingItem()) { a.startUsingItem(InteractionHand.MAIN_HAND); bowCharge = 0; }
        if (++bowCharge < 20) return false;
        a.stopUsingItem(); bowCharge = 0;
        ItemStack arrowStack = a.find(ItemValues::isArrow);
        if (arrowStack.isEmpty()) return false;
        ItemStack one = arrowStack.copyWithCount(1);
        AbstractArrow arrow = ProjectileUtil.getMobArrow(a, one, 1f, bow);
        if (bow.getItem() instanceof ProjectileWeaponItem w) arrow = w.customArrow(arrow, one, bow);
        double dx = t.getX() - a.getX(), dy = t.getY(0.3333) - arrow.getY(), dz = t.getZ() - a.getZ();
        double d = Math.sqrt(dx * dx + dz * dz);
        float inaccuracy = (float) (14 - 12 * a.persona.skill("archery"));
        Projectile.spawnProjectileUsingShoot(arrow, level, one, dx, dy + d * 0.2, dz, 1.6f, inaccuracy);
        level.playSound(null, a.getX(), a.getY(), a.getZ(), net.minecraft.sounds.SoundEvents.SKELETON_SHOOT, SoundSource.NEUTRAL, 1f, 1f);
        a.take(ItemValues::isArrow, 1);
        bow.hurtAndBreak(1, a, EquipmentSlot.MAINHAND);
        a.persona.improveSkill("archery", 0.006);
        return true;
    }

    // ------------------------------------------------------------------ eating
    public boolean hungryEnoughToEat() { return a.persona.needs.food < 16 || (a.getHealth() < a.getMaxHealth() * 0.6 && a.persona.needs.food < 19); }
    public boolean eatBestFood() {
        if (a.isUsingItem() || eatCooldown > 0) return false;
        int best = -1; double score = 0.5;
        for (int i = 0; i < a.inventory.getContainerSize(); i++) {
            ItemStack s = a.inventory.getItem(i); double sc = ItemValues.foodScore(s);
            if (sc > score) { score = sc; best = i; }
        }
        if (best < 0) return false;
        ItemStack food = a.inventory.getItem(best);
        ItemStack off = a.getOffhandItem().copy();
        a.setItemSlot(EquipmentSlot.OFFHAND, food.copyWithCount(1));
        food.shrink(1); if (food.isEmpty()) a.inventory.setItem(best, ItemStack.EMPTY);
        if (!off.isEmpty()) { ItemStack rest = a.addToInventory(off); if (!rest.isEmpty()) a.spawnAtLocation((ServerLevel) a.level(), rest); }
        a.startUsingItem(InteractionHand.OFF_HAND);
        eatCooldown = 40;
        return true;
    }
    /** Called by the entity when an item use completes; applies nutrition for food. */
    void onConsumed(ItemStack used) {
        var f = ItemValues.food(used);
        if (f == null) return;
        var n = a.persona.needs;
        n.food = Math.min(20, n.food + f.nutrition());
        n.saturation = Math.min(n.food, n.saturation + f.saturation());
        a.persona.improveSkill("cooking", 0.0005);
    }

    // ------------------------------------------------------------------ containers
    public Container openContainer(ServerLevel level, BlockPos pos) {
        if (!canTouch(pos)) return null;
        BlockEntity be = level.getBlockEntity(pos);
        if (!(be instanceof Container c)) return null;
        if (containerPos != null && !containerPos.equals(pos)) closeContainer(level);
        if (containerPos == null) { c.startOpen(a); containerPos = pos.immutable(); a.openContainer = containerPos; }
        containerTicks = 30;
        a.getLookControl().setLookAt(Vec3.atCenterOf(pos));
        return c;
    }
    public void closeContainer(ServerLevel level) {
        if (containerPos == null) return;
        if (level.getBlockEntity(containerPos) instanceof Container c) c.stopOpen(a);
        containerPos = null; a.openContainer = null;
    }
    /** Move matching stacks from our inventory into the container. Returns items moved. */
    public int deposit(Container c, Predicate<ItemStack> what) {
        int moved = 0;
        for (int i = 0; i < a.inventory.getContainerSize(); i++) {
            ItemStack s = a.inventory.getItem(i);
            if (s.isEmpty() || !what.test(s)) continue;
            int before = s.getCount();
            ItemStack rest = insert(c, s.copy());
            moved += before - rest.getCount();
            a.inventory.setItem(i, rest);
        }
        c.setChanged();
        return moved;
    }
    public int withdraw(Container c, Predicate<ItemStack> what, int max) {
        int moved = 0;
        for (int i = 0; i < c.getContainerSize() && moved < max; i++) {
            ItemStack s = c.getItem(i);
            if (s.isEmpty() || !what.test(s)) continue;
            int want = Math.min(max - moved, s.getCount());
            ItemStack part = s.copyWithCount(want);
            ItemStack rest = a.addToInventory(part);
            int took = want - rest.getCount();
            s.shrink(took); moved += took;
            if (s.isEmpty()) c.setItem(i, ItemStack.EMPTY);
            if (took < want) break;
        }
        c.setChanged();
        return moved;
    }
    private static ItemStack insert(Container c, ItemStack s) {
        for (int i = 0; i < c.getContainerSize() && !s.isEmpty(); i++) {
            ItemStack t = c.getItem(i);
            if (t.isEmpty()) { if (c.canPlaceItem(i, s)) { c.setItem(i, s.copy()); s.setCount(0); } }
            else if (ItemStack.isSameItemSameComponents(t, s) && t.getCount() < t.getMaxStackSize()) {
                int add = Math.min(s.getCount(), t.getMaxStackSize() - t.getCount()); t.grow(add); s.shrink(add);
            }
        }
        return s;
    }

    // ------------------------------------------------------------------ gear
    /** Equip the best weapon/armor carried. Works for any mod's gear via attribute modifiers and equippable components. */
    public void equipBest() {
        if (a.isUsingItem()) return;
        // weapon
        double cur = ItemValues.weaponScore(a.getMainHandItem()); int best = -1;
        for (int i = 0; i < a.inventory.getContainerSize(); i++) {
            ItemStack s = a.inventory.getItem(i);
            if (!ItemValues.isMeleeWeapon(s)) continue;
            double sc = ItemValues.weaponScore(s);
            if (sc > cur + 0.05) { cur = sc; best = i; }
        }
        if (best >= 0) { String oldName = a.getMainHandItem().isEmpty() ? null : ItemValues.displayName(a.getMainHandItem());
            swapIntoHand(best); a.mind.noticeUpgrade(a.getMainHandItem(), oldName); }
        // armor
        for (EquipmentSlot slot : new EquipmentSlot[]{EquipmentSlot.HEAD, EquipmentSlot.CHEST, EquipmentSlot.LEGS, EquipmentSlot.FEET}) {
            ItemStack worn = a.getItemBySlot(slot);
            double ws = ItemValues.armorScore(worn, slot); int bi = -1;
            for (int i = 0; i < a.inventory.getContainerSize(); i++) {
                ItemStack s = a.inventory.getItem(i);
                if (ItemValues.armorSlot(s) != slot) continue;
                double sc = ItemValues.armorScore(s, slot);
                if (sc > ws + 0.05) { ws = sc; bi = i; }
            }
            if (bi >= 0) {
                ItemStack old = worn.copy(); String oldName = old.isEmpty() ? null : ItemValues.displayName(old);
                a.setItemSlot(slot, a.inventory.getItem(bi).copy()); a.inventory.setItem(bi, old);
                a.mind.noticeUpgrade(a.getItemBySlot(slot), oldName);
            }
        }
        // shield in offhand
        if (a.getOffhandItem().isEmpty()) {
            for (int i = 0; i < a.inventory.getContainerSize(); i++) if (ItemValues.isShield(a.inventory.getItem(i))) {
                a.setItemSlot(EquipmentSlot.OFFHAND, a.inventory.getItem(i).copy()); a.inventory.setItem(i, ItemStack.EMPTY); break;
            }
        }
    }

    /** Item entities nearby that the adventurer wants, nearest first. */
    public List<ItemEntity> wantedDrops(double radius) {
        List<ItemEntity> l = a.level().getEntitiesOfClass(ItemEntity.class, a.getBoundingBox().inflate(radius), ie -> ie.isAlive() && !ie.hasPickUpDelay() && a.mind.wantsItem(ie.getItem()) && a.inventory.canAddItem(ie.getItem()));
        l.sort(Comparator.comparingDouble(a::distanceToSqr));
        return l;
    }
}
