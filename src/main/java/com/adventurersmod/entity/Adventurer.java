package com.adventurersmod.entity;

import com.adventurersmod.ai.Mind;
import com.adventurersmod.interact.Conversations;
import com.adventurersmod.lore.Learning;
import com.adventurersmod.persona.*;
import com.adventurersmod.task.PlayerTask;
import com.adventurersmod.world.Chronicle;
import java.util.*;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.network.syncher.*;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.*;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.*;
import net.minecraft.world.entity.ai.goal.FloatGoal;
import net.minecraft.world.entity.ai.goal.OpenDoorGoal;
import net.minecraft.world.entity.ai.navigation.GroundPathNavigation;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.SwingAnimation;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.entity.ContainerOpenersCounter;
import net.minecraft.world.level.storage.ValueInput;
import net.minecraft.world.level.storage.ValueOutput;

/**
 * A person who lives in the world. Player-like: carries an inventory, equips gear, breaks and places blocks under
 * the same reach and line-of-sight rules, uses containers, eats, sleeps, talks, and has exactly one life.
 */
public class Adventurer extends PathfinderMob implements ContainerUser {
    private static final EntityDataAccessor<Integer> DATA_SKIN = SynchedEntityData.defineId(Adventurer.class, EntityDataSerializers.INT);
    private static final EntityDataAccessor<Boolean> DATA_SLIM = SynchedEntityData.defineId(Adventurer.class, EntityDataSerializers.BOOLEAN);

    public Persona persona = new Persona();
    public final SimpleContainer inventory = new SimpleContainer(36);
    public final Body body = new Body(this);
    public final Mind mind = new Mind(this);
    public PlayerTask task;
    public BlockPos home;
    public BlockPos openContainer;
    public UUID talkingTo;
    public long busyTalkingUntil;
    public String lastLine = "";
    private int needsTicker;
    private boolean initialized;

    public Adventurer(EntityType<? extends Adventurer> type, Level level) {
        super(type, level);
        setCanPickUpLoot(true);
        setPersistenceRequired();
        if (getNavigation() instanceof GroundPathNavigation nav) { nav.setCanOpenDoors(true); nav.setCanFloat(true); }
        setDropChance(EquipmentSlot.MAINHAND, 1f); setDropChance(EquipmentSlot.OFFHAND, 1f);
        for (EquipmentSlot s : List.of(EquipmentSlot.HEAD, EquipmentSlot.CHEST, EquipmentSlot.LEGS, EquipmentSlot.FEET)) setDropChance(s, 1f);
    }

    @Override protected void defineSynchedData(SynchedEntityData.Builder b) {
        super.defineSynchedData(b);
        b.define(DATA_SKIN, 0); b.define(DATA_SLIM, false);
    }
    public int skinIndex() { return entityData.get(DATA_SKIN); }
    public boolean slim() { return entityData.get(DATA_SLIM); }

    @Override protected void registerGoals() {
        goalSelector.addGoal(0, new FloatGoal(this));
        goalSelector.addGoal(1, new OpenDoorGoal(this, true));
        // Everything else is decided by the Mind (utility-based, personality-driven), not by fixed goals.
    }

    /** Apply a freshly generated persona (used by population generation and commands). */
    public void adopt(Persona p) {
        this.persona = p;
        entityData.set(DATA_SKIN, p.skin); entityData.set(DATA_SLIM, p.slim);
        setCustomName(Component.literal(p.name));
        setCustomNameVisible(true);
        initialized = true;
    }

    public String name() { return persona.name; }
    public long now() { return level().getGameTime(); }

    // ------------------------------------------------------------------ ticking
    @Override protected void customServerAiStep(ServerLevel level) {
        super.customServerAiStep(level);
        if (!initialized) { initialized = true; if (persona.name.equals("Nobody")) adopt(com.adventurersmod.world.PersonaFactory.random(level, blockPosition(), null, getRandom().nextLong())); }
        tickNeeds(level);
        body.tick(level);
        mind.tick(level);
        if (task != null) task.tick(this, level);
    }

    private void tickNeeds(ServerLevel level) {
        if (++needsTicker % 20 != 0) return;
        Needs n = persona.needs;
        double moving = getDeltaMovement().horizontalDistanceSqr() > 0.001 ? 1 : 0.3;
        n.exhaustion += 0.02 * moving + (isSprinting() ? 0.05 : 0);
        if (n.exhaustion > 1) { n.exhaustion -= 1; if (n.saturation > 0) n.saturation = Math.max(0, n.saturation - 1); else n.food = Math.max(0, n.food - 1); }
        if (n.food >= 18 && getHealth() < getMaxHealth() && needsTicker % 80 == 0) { heal(1); n.exhaustion += 1.5; }
        if (n.food <= 0 && needsTicker % 80 == 0 && getHealth() > 1) hurtServer(level, damageSources().starve(), 1);
        boolean night = level.isDarkOutside();
        n.fatigue = Math.min(1, n.fatigue + (night ? 0.0025 : 0.0008));
        if (isSleeping()) n.fatigue = Math.max(0, n.fatigue - 0.02);
        n.loneliness = Math.min(1, n.loneliness + 0.0006 * persona.trait("extraversion"));
        n.boredom = Math.min(1, n.boredom + 0.0005 * persona.trait("openness"));
        var mood = persona.moodObj(); mood.decay(0.004); persona.storeMood(mood);
    }

    // ------------------------------------------------------------------ inventory
    public ItemStack addToInventory(ItemStack s) { return inventory.addItem(s); }
    public int count(java.util.function.Predicate<ItemStack> p) {
        int c = 0; for (int i = 0; i < inventory.getContainerSize(); i++) { ItemStack s = inventory.getItem(i); if (!s.isEmpty() && p.test(s)) c += s.getCount(); } return c;
    }
    /** Removes up to n matching items; returns how many were removed. */
    public int take(java.util.function.Predicate<ItemStack> p, int n) {
        int left = n;
        for (int i = 0; i < inventory.getContainerSize() && left > 0; i++) {
            ItemStack s = inventory.getItem(i);
            if (!s.isEmpty() && p.test(s)) { int t = Math.min(left, s.getCount()); s.shrink(t); left -= t; if (s.isEmpty()) inventory.setItem(i, ItemStack.EMPTY); }
        }
        return n - left;
    }
    public ItemStack find(java.util.function.Predicate<ItemStack> p) {
        for (int i = 0; i < inventory.getContainerSize(); i++) { ItemStack s = inventory.getItem(i); if (!s.isEmpty() && p.test(s)) return s; }
        return ItemStack.EMPTY;
    }
    public int freeSlots() { int f = 0; for (int i = 0; i < inventory.getContainerSize(); i++) if (inventory.getItem(i).isEmpty()) f++; return f; }

    @Override public boolean wantsToPickUp(ServerLevel level, ItemStack stack) { return inventory.canAddItem(stack) && mind.wantsItem(stack); }
    @Override protected void pickUpItem(ServerLevel level, ItemEntity entity) {
        ItemStack stack = entity.getItem();
        if (!wantsToPickUp(level, stack)) return;
        onItemPickup(entity);
        int before = stack.getCount();
        ItemStack rest = addToInventory(stack.copy());
        take(entity, before - rest.getCount());
        if (rest.isEmpty()) entity.discard(); else entity.setItem(rest);
        Learning.onItemObtained(this, stack);
        body.equipBest();
    }
    @Override public boolean canHoldItem(ItemStack stack) { return false; } // equipment is chosen deliberately by Body.equipBest

    // ------------------------------------------------------------------ container user (player-like chest use)
    @Override public boolean hasContainerOpen(ContainerOpenersCounter counter, BlockPos pos) { return pos.equals(openContainer); }
    @Override public double getContainerInteractionRange() { return 4.5; }

    // ------------------------------------------------------------------ interaction / combat
    @Override protected InteractionResult mobInteract(Player player, InteractionHand hand) {
        if (level() instanceof ServerLevel sl && player instanceof ServerPlayer sp) {
            Conversations.open(sp, this, sl);
            return InteractionResult.SUCCESS_SERVER;
        }
        return InteractionResult.SUCCESS;
    }

    @Override public boolean hurtServer(ServerLevel level, DamageSource source, float amount) {
        boolean hurt = super.hurtServer(level, source, amount);
        if (hurt) mind.onHurt(level, source, amount);
        return hurt;
    }

    @Override public void die(DamageSource source) {
        if (level() instanceof ServerLevel sl && !isRemoved() && !dead) {
            Chronicle.get(sl).recordDeath(sl, this, source);
            if (task != null) task.release(this, sl);
            com.adventurersmod.task.ChunkLoading.releaseAll(sl, this);
        }
        super.die(source);
    }

    @Override protected void dropCustomDeathLoot(ServerLevel level, DamageSource source, boolean killedByPlayer) {
        super.dropCustomDeathLoot(level, source, killedByPlayer);
        for (int i = 0; i < inventory.getContainerSize(); i++) {
            ItemStack s = inventory.removeItemNoUpdate(i);
            if (!s.isEmpty()) spawnAtLocation(level, s);
        }
    }

    public void swingMain() { swing(InteractionHand.MAIN_HAND, SwingAnimation.DEFAULT, false); }

    @Override public boolean removeWhenFarAway(double d) { return false; }
    @Override public boolean requiresCustomPersistence() { return true; }
    @Override public boolean canBeLeashed() { return false; }

    // ------------------------------------------------------------------ persistence
    @Override protected void addAdditionalSaveData(ValueOutput out) {
        super.addAdditionalSaveData(out);
        out.putString("persona", persona.toJson());
        ValueOutput.TypedOutputList<ItemStack> inv = out.list("inventory", ItemStack.OPTIONAL_CODEC);
        for (int i = 0; i < inventory.getContainerSize(); i++) inv.add(inventory.getItem(i));
        if (home != null) out.store("home", BlockPos.CODEC, home);
        if (task != null) out.putString("task", task.save());
        out.putString("mind", mind.save());
    }

    @Override protected void readAdditionalSaveData(ValueInput in) {
        super.readAdditionalSaveData(in);
        in.getString("persona").ifPresent(s -> { adopt(Persona.fromJson(s)); });
        int i = 0;
        for (ItemStack s : in.listOrEmpty("inventory", ItemStack.OPTIONAL_CODEC)) { if (i < inventory.getContainerSize()) inventory.setItem(i++, s); }
        home = in.read("home", BlockPos.CODEC).orElse(null);
        task = in.getString("task").map(PlayerTask::load).orElse(null);
        in.getString("mind").ifPresent(mind::load);
    }

    @Override protected void completeUsingItem() {
        ItemStack used = getUseItem().copy();
        super.completeUsingItem();
        body.onConsumed(used);
    }

    @Override public Component getDisplayName() { return Component.literal(persona.name); }
}
