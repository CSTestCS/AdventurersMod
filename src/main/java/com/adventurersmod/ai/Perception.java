package com.adventurersmod.ai;

import com.adventurersmod.entity.Adventurer;
import com.adventurersmod.lore.Learning;
import com.adventurersmod.lore.WorldKnowledge;
import com.adventurersmod.persona.ThingKnowledge;
import java.util.*;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.entity.*;
import net.minecraft.world.entity.animal.Animal;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.block.*;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.Container;

/**
 * What the adventurer currently notices. Entities are classified from the adventurer's OWN knowledge
 * (lore), not from world truth: an unfamiliar modded creature is "unknown" until experienced or heard about.
 */
public final class Perception {
    private final Adventurer a;
    public final List<LivingEntity> threats = new ArrayList<>();
    public final List<LivingEntity> prey = new ArrayList<>();
    public final List<Adventurer> people = new ArrayList<>();
    public final List<Player> players = new ArrayList<>();
    public final List<Mob> mounts = new ArrayList<>();
    public LivingEntity unknownCreature;
    public final List<BlockPos> containers = new ArrayList<>(), beds = new ArrayList<>(), logs = new ArrayList<>(), ores = new ArrayList<>(),
        matureCrops = new ArrayList<>(), farmland = new ArrayList<>(), craftingTables = new ArrayList<>(), water = new ArrayList<>(), unknownBlocks = new ArrayList<>();
    public double dangerLevel;     // aggregate perceived danger nearby
    public Set<String> structuresHere = new HashSet<>();
    private int timer, blockTimer;

    Perception(Adventurer a) { this.a = a; }

    void tick(ServerLevel level) {
        if (++timer % 10 == 0) scanEntities(level);
        if (++blockTimer % 100 == 7) { scanBlocks(level); structuresHere = Learning.structuresAt(a, level); }
    }

    private void scanEntities(ServerLevel level) {
        threats.clear(); prey.clear(); people.clear(); players.clear(); mounts.clear(); unknownCreature = null; dangerLevel = 0;
        double r = 24;
        for (LivingEntity e : level.getEntitiesOfClass(LivingEntity.class, a.getBoundingBox().inflate(r), e -> e != a && e.isAlive())) {
            if (!a.hasLineOfSight(e) && a.distanceToSqr(e) > 36) continue; // can't see it, too far to hear
            if (e instanceof Adventurer o) { people.add(o); continue; }
            if (e instanceof Player p) { if (!p.isSpectator() && !p.isCreative() || a.distanceToSqr(p) < 400) players.add(p); if (a.mind.isHostileTo(p)) threats.add(p); continue; }
            ThingKnowledge k = Learning.observe(a, e);
            if (!k.understood && k.isModded() && (unknownCreature == null || a.distanceToSqr(e) < a.distanceToSqr(unknownCreature))) unknownCreature = e;
            boolean dangerous = k.dangerous() || (k.confidence < 0.3 && WorldKnowledge.looksDangerous(e) && k.danger > 0.25);
            if (e instanceof Mob m && m.getTarget() == a) dangerous = true;
            if (dangerous) { threats.add(e); dangerLevel += k.danger * (1 - Math.min(1, Math.sqrt(a.distanceToSqr(e)) / r)) * 1.5; }
            else if (e instanceof Animal an && !an.isBaby() && WorldKnowledge.isFoodAnimal(an) && !(e instanceof OwnableEntity oe && oe.getOwnerReference() != null)) prey.add(e);
            if (e instanceof Mob m && WorldKnowledge.isMount(m) && !dangerous) mounts.add(m);
        }
        threats.sort(Comparator.comparingDouble(a::distanceToSqr));
        prey.sort(Comparator.comparingDouble(a::distanceToSqr));
    }

    private void scanBlocks(ServerLevel level) {
        containers.clear(); beds.clear(); logs.clear(); ores.clear(); matureCrops.clear(); farmland.clear(); craftingTables.clear(); water.clear(); unknownBlocks.clear();
        BlockPos c = a.blockPosition();
        int R = 10;
        BlockPos.MutableBlockPos m = new BlockPos.MutableBlockPos();
        for (int dx = -R; dx <= R; dx++) for (int dy = -5; dy <= 6; dy++) for (int dz = -R; dz <= R; dz++) {
            m.set(c.getX() + dx, c.getY() + dy, c.getZ() + dz);
            BlockState s = level.getBlockState(m);
            if (s.isAir()) continue;
            Block b = s.getBlock();
            if (s.is(BlockTags.LOGS)) { if (logs.size() < 24) logs.add(m.immutable()); continue; }
            if (WorldKnowledge.isOre(s)) { if (ores.size() < 24 && exposed(level, m)) ores.add(m.immutable()); continue; }
            if (b instanceof CropBlock crop) { if (crop.isMaxAge(s)) matureCrops.add(m.immutable()); continue; }
            if (b instanceof FarmlandBlock) { if (level.getBlockState(m.above()).isAir() && farmland.size() < 24) farmland.add(m.immutable()); continue; }
            if (b instanceof BedBlock) { if (s.getValue(BedBlock.PART) == net.minecraft.world.level.block.state.properties.BedPart.HEAD) beds.add(m.immutable()); continue; }
            if (b == Blocks.CRAFTING_TABLE || b instanceof CraftingTableBlock) { craftingTables.add(m.immutable()); continue; }
            if (s.getFluidState().isSource() && s.getFluidState().is(net.minecraft.tags.FluidTags.WATER) && level.getBlockState(m.above()).isAir()) { if (water.size() < 8) water.add(m.immutable()); continue; }
            if (s.hasBlockEntity()) {
                BlockEntity be = level.getBlockEntity(m);
                if (be instanceof Container && containers.size() < 16) containers.add(m.immutable());
            }
            if (unknownBlocks.size() < 3 && Learning.isUnfamiliarBlock(a, s) && exposed(level, m)) unknownBlocks.add(m.immutable());
        }
    }
    private static boolean exposed(ServerLevel l, BlockPos p) {
        for (var d : net.minecraft.core.Direction.values()) if (!l.getBlockState(p.relative(d)).isSolidRender()) return true;
        return false;
    }

    public LivingEntity nearestThreat() { return threats.isEmpty() ? null : threats.get(0); }
    public <T> T nearest(List<T> l) { return l.isEmpty() ? null : l.get(0); }
    public BlockPos nearestPos(List<BlockPos> l) {
        BlockPos best = null; double bd = Double.MAX_VALUE;
        for (BlockPos p : l) { double d = a.distanceToSqr(p.getX() + 0.5, p.getY() + 0.5, p.getZ() + 0.5); if (d < bd) { bd = d; best = p; } }
        return best;
    }
}
