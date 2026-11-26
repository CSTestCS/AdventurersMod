package com.adventurersmod.build;

import com.adventurersmod.entity.Adventurer;
import com.adventurersmod.lore.WorldKnowledge;
import java.util.*;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Vec3i;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.*;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.*;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.levelgen.structure.templatesystem.*;

/** A concrete construction job derived from a structure template, a site, a rotation and a palette. */
public final class BuildPlan {
    public record Placement(BlockPos pos, BlockState state, Item item) {}
    public final Identifier templateId;
    public final BlockPos origin;
    public final Rotation rotation;
    public final Palette palette;
    public final List<Placement> placements = new ArrayList<>();
    public final List<BlockPos> clear = new ArrayList<>();
    public final Map<Item, Integer> materials = new LinkedHashMap<>();
    public final Vec3i size;

    private BuildPlan(Identifier id, BlockPos origin, Rotation rot, Palette pal, Vec3i size) { this.templateId = id; this.origin = origin; this.rotation = rot; this.palette = pal; this.size = size; }

    public static Optional<StructureTemplate> template(ServerLevel level, Identifier id) {
        try { return level.getServer().getStructureTemplateManager().get(id); } catch (RuntimeException e) { return Optional.empty(); }
    }

    public static BuildPlan create(ServerLevel level, Identifier id, BlockPos origin, Rotation rot, Palette pal) {
        StructureTemplate t = template(level, id).orElse(null);
        if (t == null || t.palettes.isEmpty()) return null;
        StructurePlaceSettings settings = new StructurePlaceSettings().setRotation(rot);
        BuildPlan plan = new BuildPlan(id, origin, rot, pal, t.getSize(rot));
        List<StructureTemplate.StructureBlockInfo> infos = t.palettes.get(0).blocks();
        List<Placement> solid = new ArrayList<>(), attached = new ArrayList<>();
        for (StructureTemplate.StructureBlockInfo bi : infos) {
            BlockState st = bi.state();
            Block b = st.getBlock();
            if (b == Blocks.JIGSAW || b == Blocks.STRUCTURE_VOID || b == Blocks.STRUCTURE_BLOCK) continue;
            BlockPos wp = StructureTemplate.calculateRelativePosition(settings, bi.pos()).offset(origin);
            if (st.isAir()) { plan.clear.add(wp); continue; }
            if (!st.getFluidState().isEmpty() && st.getBlock() instanceof LiquidBlock) continue;
            BlockState target = pal.apply(st.rotate(rot));
            Item item = itemFor(target);
            Placement p = new Placement(wp, target, item);
            (needsSupport(target) ? attached : solid).add(p);
            if (item != Items.AIR) plan.materials.merge(item, 1, Integer::sum);
        }
        Comparator<Placement> bottomUp = Comparator.comparingInt((Placement p) -> p.pos().getY()).thenComparingInt(p -> p.pos().getX()).thenComparingInt(p -> p.pos().getZ());
        solid.sort(bottomUp); attached.sort(bottomUp);
        plan.placements.addAll(solid); plan.placements.addAll(attached);
        plan.clear.sort(Comparator.comparingInt((BlockPos p) -> -p.getY()));
        return plan;
    }

    /** Upper halves of doors and heads of beds come with their other half: no extra item. */
    static Item itemFor(BlockState s) {
        if (s.hasProperty(BlockStateProperties.DOUBLE_BLOCK_HALF) && s.getValue(BlockStateProperties.DOUBLE_BLOCK_HALF) == DoubleBlockHalf.UPPER) return Items.AIR;
        if (s.hasProperty(BlockStateProperties.BED_PART) && s.getValue(BlockStateProperties.BED_PART) == BedPart.HEAD) return Items.AIR;
        return s.getBlock().asItem();
    }
    static boolean needsSupport(BlockState s) {
        Block b = s.getBlock();
        return !s.isSolidRender() && (b instanceof TorchBlock || b instanceof DoorBlock || b instanceof BedBlock || b instanceof LanternBlock || b instanceof FlowerPotBlock
            || b instanceof CarpetBlock || b instanceof TrapDoorBlock || b instanceof ButtonBlock || b instanceof BaseRailBlock || b instanceof FlowerBlock || s.is(BlockTags.BANNERS)
            || b instanceof LadderBlock || b instanceof PressurePlateBlock || b instanceof SignBlock);
    }

    // ------------------------------------------------------------------ choosing what to build with
    /**
     * Pick a consistent palette: for each replaceable material in the template, choose the adventurer's favourite
     * (or a material they actually own in quantity) that has every shape the template needs; otherwise keep it.
     */
    public static Palette choosePalette(Adventurer a, ServerLevel level, Identifier id) {
        Palette pal = new Palette();
        StructureTemplate t = template(level, id).orElse(null);
        if (t == null || t.palettes.isEmpty()) return pal;
        Map<Block, Set<String>> shapesUsed = new LinkedHashMap<>();
        Map<Block, Integer> counts = new HashMap<>();
        for (var bi : t.palettes.get(0).blocks()) {
            if (bi.state().isAir()) continue;
            Palette.Form f = Palette.decompose(bi.state().getBlock());
            if (!WorldKnowledge.isBuildingMaterial(f.material().defaultBlockState())) continue;
            shapesUsed.computeIfAbsent(f.material(), k -> new HashSet<>()).add(f.shape());
            counts.merge(f.material(), 1, Integer::sum);
        }
        Set<Block> taken = new HashSet<>();
        List<Block> materials = new ArrayList<>(shapesUsed.keySet());
        materials.sort(Comparator.comparingInt(m -> -counts.getOrDefault(m, 0)));
        for (Block src : materials) {
            Set<String> shapes = shapesUsed.get(src);
            Block best = null; double bestScore = 0.25;
            for (Block cand : candidates(a, src)) {
                if (cand == src || taken.contains(cand) || !Palette.supports(cand, shapes)) continue;
                if (sameKind(src) != sameKind(cand)) continue; // keep wood-for-wood and stone-for-stone so the design still reads right
                String key = "block:" + BuiltInRegistries.BLOCK.getKey(cand);
                double s = a.persona.preferences.getOrDefault(key, 0.0);
                if (key.equals(a.persona.favoriteBlock)) s += 0.6;
                int owned = a.count(st -> st.is(cand.asItem()));
                if (owned >= counts.get(src)) s += 0.3;
                if (s > bestScore) { bestScore = s; best = cand; }
            }
            if (best != null) { pal.mapping.put(src, best); taken.add(best); }
        }
        return pal;
    }
    private static Collection<Block> candidates(Adventurer a, Block src) {
        Set<Block> c = new LinkedHashSet<>();
        if (a.persona.favoriteBlock != null) {
            Identifier fid = Identifier.tryParse(a.persona.favoriteBlock.replace("block:", ""));
            if (fid != null) BuiltInRegistries.BLOCK.getOptional(fid).ifPresent(c::add);
        }
        for (String k : a.persona.preferences.keySet()) if (k.startsWith("block:")) {
            Identifier rid = Identifier.tryParse(k.substring(6)); if (rid != null) BuiltInRegistries.BLOCK.getOptional(rid).ifPresent(c::add);
        }
        for (int i = 0; i < a.inventory.getContainerSize(); i++) {
            Block b = Block.byItem(a.inventory.getItem(i).getItem());
            if (b != Blocks.AIR && WorldKnowledge.isBuildingMaterial(b.defaultBlockState())) c.add(b);
        }
        return c;
    }
    private static int sameKind(Block b) {
        BlockState s = b.defaultBlockState();
        if (s.is(BlockTags.PLANKS) || s.is(BlockTags.LOGS)) return 1;
        return 0;
    }

    /** Find a reasonably flat, unobstructed site near a point for a footprint. */
    public static BlockPos findSite(ServerLevel level, BlockPos near, Vec3i size, Random rnd) {
        BlockPos best = null; int bestScore = Integer.MAX_VALUE;
        for (int attempt = 0; attempt < 24; attempt++) {
            int dx = rnd.nextInt(41) - 20, dz = rnd.nextInt(41) - 20;
            BlockPos c = level.getHeightmapPos(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, near.offset(dx, 0, dz));
            int minY = Integer.MAX_VALUE, maxY = Integer.MIN_VALUE; boolean bad = false;
            for (int x = 0; x < size.getX() && !bad; x += 2) for (int z = 0; z < size.getZ() && !bad; z += 2) {
                BlockPos p = level.getHeightmapPos(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, c.offset(x, 0, z));
                BlockState below = level.getBlockState(p.below());
                if (!below.getFluidState().isEmpty() || below.is(BlockTags.LEAVES) || below.hasBlockEntity()) bad = true;
                minY = Math.min(minY, p.getY()); maxY = Math.max(maxY, p.getY());
            }
            if (bad) continue;
            int score = (maxY - minY) * 10 + Math.abs(dx) + Math.abs(dz);
            if (maxY - minY <= 2 && score < bestScore) { bestScore = score; best = new BlockPos(c.getX(), minY, c.getZ()); }
        }
        return best;
    }
}
