package com.adventurersmod.build;

import com.adventurersmod.ai.*;
import com.adventurersmod.entity.Adventurer;
import com.adventurersmod.entity.Body;
import com.adventurersmod.persona.*;
import java.util.*;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.BlockTags;
import net.minecraft.tags.ItemTags;
import net.minecraft.world.Container;
import net.minecraft.world.item.*;
import net.minecraft.world.level.block.*;
import net.minecraft.world.level.block.state.BlockState;

/**
 * Builds a structure template block by block. Materials must really be owned (fetched from the home chest,
 * crafted from what's on hand, or gathered); every block is placed through Body.placeBlock, i.e. within reach and
 * with line of sight to a supporting face. Palette substitution is consistent across the whole structure.
 */
public final class BuildActivity extends Activity {
    private final Dream dream; private BuildPlan plan;
    private int index; private int clearIndex; private String phase = "plan";
    private Activity sub; private int skipped; private final Set<Integer> deferredIdx = new LinkedHashSet<>();
    private int idleCycles, gatherRuns; private boolean exhausted; private int lacking;

    private BuildActivity(Adventurer a, Dream d) { super("dream:build", a); this.dream = d; verb = "building"; longTerm = true; timeout = 20 * 60 * 10; }

    public static Activity forDream(Adventurer a, ServerLevel level, Dream d) {
        Identifier id = Identifier.tryParse(d.target);
        if (id == null || BuildPlan.template(level, id).isEmpty()) { d.abandoned = true; return null; }
        return new BuildActivity(a, d);
    }

    @Override public void start(ServerLevel level) {
        Identifier id = Identifier.parse(dream.target);
        if (dream.sx == null) {
            var t = BuildPlan.template(level, id).orElseThrow();
            Rotation rot = Rotation.values()[a.getRandom().nextInt(4)];
            BlockPos near = a.home != null ? a.home : a.blockPosition();
            BlockPos site = BuildPlan.findSite(level, near, t.getSize(rot), new Random(a.getRandom().nextLong()));
            if (site == null) { dream.failures++; dream.cooldownUntil = a.now() + 6000; return; }
            dream.sx = site.getX(); dream.sy = site.getY() - 1; dream.sz = site.getZ(); dream.rotation = rot.name();
            dream.palette = BuildPlan.choosePalette(a, level, id).serialize();
        }
        plan = BuildPlan.create(level, id, new BlockPos(dream.sx, dream.sy, dream.sz), Rotation.valueOf(dream.rotation), Palette.deserialize(dream.palette));
        if (plan == null) { dream.abandoned = true; return; }
        phase = "materials";
        index = 0; // already-placed blocks are skipped quickly
    }

    @Override public Status tick(ServerLevel level) {
        if (plan == null) return Status.FAILED;
        if (sub != null) {
            Status s = sub.step(level);
            if (s == Status.RUNNING && sub.toString() != null) return Status.RUNNING;
            sub.stop(level, s.name()); sub = null;
        }
        switch (phase) {
            case "materials" -> {
                Map<Item, Integer> missing = missing();
                if (missing.isEmpty()) { phase = "clear"; return Status.RUNNING; }
                if (fetchFromHome(level, missing)) return Status.RUNNING;
                if (craftMissing(level, missing)) return Status.RUNNING;
                if (dream.materialRuns < 4 && gatherFor(level, missing)) { dream.materialRuns++; return Status.RUNNING; }
                // Can't get everything right now: build what we can and come back for the rest later.
                boolean haveSome = plan.materials.keySet().stream().anyMatch(it -> a.count(st -> st.is(it)) > 0);
                if (haveSome) { exhausted = true; phase = "clear"; return Status.RUNNING; }
                dream.failures++; dream.cooldownUntil = a.now() + 4000;
                return Status.FAILED;
            }
            case "clear" -> {
                while (clearIndex < plan.clear.size() && level.getBlockState(plan.clear.get(clearIndex)).isAir()) clearIndex++;
                if (clearIndex >= plan.clear.size()) { phase = "place"; return Status.RUNNING; }
                BlockPos p = plan.clear.get(clearIndex);
                BlockState st = level.getBlockState(p);
                if (st.canBeReplaced() && !st.isAir() || st.getDestroySpeed(level, p) < 0) { clearIndex++; return Status.RUNNING; }
                if (!approachToTouch(p, 1.0)) { if (stuck()) { clearIndex++; stuckTicks = 0; } return Status.RUNNING; }
                if (a.body.breakBlock(level, p) != Body.Result.RUNNING) clearIndex++;
            }
            case "place" -> {
                if (index >= plan.placements.size()) {
                    if (!deferredIdx.isEmpty() && skipped < plan.placements.size() * 2) { index = deferredIdx.iterator().next(); deferredIdx.remove(index); return Status.RUNNING; }
                    if (lacking > 0) { // partially built: resume when materials are available again
                        dream.progress = Math.max(dream.progress, 1 - (double) lacking / plan.placements.size());
                        dream.cooldownUntil = a.now() + 2400;
                        com.adventurersmod.AdventurersMod.LOG.debug("{} paused building {} ({} blocks lacking)", a.name(), dream.target, lacking);
                        return Status.DONE;
                    }
                    return finish(level);
                }
                BuildPlan.Placement pl = plan.placements.get(index);
                BlockState cur = level.getBlockState(pl.pos());
                if (cur.getBlock() == pl.state().getBlock()) { advance(); return Status.RUNNING; }
                if (pl.item() == Items.AIR) { // second half of a door/bed: placed together with its partner
                    if (cur.canBeReplaced()) level.setBlock(pl.pos(), pl.state(), Block.UPDATE_ALL);
                    advance(); return Status.RUNNING;
                }
                if (a.count(s -> s.is(pl.item())) == 0) {
                    if (exhausted) { lacking++; index++; return Status.RUNNING; }
                    phase = "materials"; return Status.RUNNING;
                }
                if (!cur.canBeReplaced()) {
                    if (!approachToTouch(pl.pos(), 1.0)) { if (stuck()) { skip(); } return Status.RUNNING; }
                    if (a.body.breakBlock(level, pl.pos()) == Body.Result.FAILED) skip();
                    return Status.RUNNING;
                }
                if (a.body.placementFace(pl.pos()) == null) {
                    BlockPos stand = pl.pos().offset(0, -1, 0);
                    if (a.blockPosition().distSqr(pl.pos()) > 9) { walkTo(pl.pos(), 2.5, 1.0); if (stuck()) skip(); return Status.RUNNING; }
                    skip(); return Status.RUNNING; // no support yet (e.g. overhang): come back to it
                }
                Body.Result r = a.body.placeBlock(level, pl.pos(), pl.state());
                if (r == Body.Result.DONE) { advance(); stuckTicks = 0; }
                else if (r == Body.Result.FAILED) { walkTo(pl.pos(), 2.0, 1.0); if (stuck() || ticks % 200 == 0) skip(); }
            }
            default -> { return Status.FAILED; }
        }
        return Status.RUNNING;
    }
    private void advance() { index++; dream.materialRuns = 0; dream.progress = Math.max(dream.progress, Math.min(0.999, (double) index / plan.placements.size())); }
    private void skip() { deferredIdx.add(index); skipped++; index++; stuckTicks = 0; }

    private Status finish(ServerLevel level) {
        dream.fulfilled = true; dream.progress = 1;
        a.persona.remember(new MemoryEvent(a.now(), "built", dream.target, dream.label, 0.8, 0.9));
        var mood = a.persona.moodObj(); mood.add("joy", 0.7); a.persona.storeMood(mood);
        // move into the new house if it has a bed
        for (BuildPlan.Placement p : plan.placements) if (p.state().getBlock() instanceof BedBlock && p.state().getValue(BedBlock.PART) == net.minecraft.world.level.block.state.properties.BedPart.HEAD) { a.home = p.pos(); break; }
        com.adventurersmod.adapter.DialogueService.announceAchievement(a, level, "built", dream.label);
        return Status.DONE;
    }

    private Map<Item, Integer> missing() {
        Map<Item, Integer> need = new LinkedHashMap<>();
        Map<Item, Integer> remaining = new LinkedHashMap<>();
        for (int i = index; i < plan.placements.size(); i++) { Item it = plan.placements.get(i).item(); if (it != Items.AIR) remaining.merge(it, 1, Integer::sum); }
        for (int i : deferredIdx) { Item it = plan.placements.get(i).item(); if (it != Items.AIR) remaining.merge(it, 1, Integer::sum); }
        remaining.forEach((it, n) -> { int have = a.count(s -> s.is(it)); if (have < n) need.put(it, n - have); });
        return need;
    }

    private boolean fetchFromHome(ServerLevel level, Map<Item, Integer> missing) {
        BlockPos chest = ActivityPlanner.homeChest(a, level);
        if (chest == null || !(level.getBlockEntity(chest) instanceof Container c)) return false;
        boolean any = false;
        for (int i = 0; i < c.getContainerSize(); i++) { ItemStack s = c.getItem(i); if (!s.isEmpty() && (missing.containsKey(s.getItem()) || s.is(ItemTags.LOGS) || s.is(ItemTags.PLANKS))) any = true; }
        if (!any || a.mind.cooldowns.getOrDefault("build_fetch", 0L) > a.now()) return false;
        a.mind.cooldowns.put("build_fetch", a.now() + 1200);
        sub = new Acts.UseChest(a, "fetch_materials", chest, null, s -> missing.containsKey(s.getItem()) || s.is(ItemTags.LOGS) || s.is(ItemTags.PLANKS), 64 * 8);
        return true;
    }

    private boolean craftMissing(ServerLevel level, Map<Item, Integer> missing) {
        // Stripping logs with an axe (a player right-clicks the log); modelled as a short tool action.
        boolean hasAxe = a.count(s -> s.is(ItemTags.AXES)) > 0 || a.getMainHandItem().is(ItemTags.AXES);
        for (var e : missing.entrySet()) {
            var id = net.minecraft.core.registries.BuiltInRegistries.ITEM.getKey(e.getKey());
            if (!id.getPath().startsWith("stripped_") || !hasAxe) continue;
            var raw = net.minecraft.core.registries.BuiltInRegistries.ITEM.getOptional(Identifier.fromNamespaceAndPath(id.getNamespace(), id.getPath().substring(9))).orElse(null);
            if (raw == null) continue;
            int n = a.take(s -> s.is(raw), e.getValue());
            if (n > 0) { a.addToInventory(new ItemStack(e.getKey(), n)); a.swingMain(); return true; }
        }
        for (Item it : missing.keySet()) {
            for (var p : Crafting.recipesFor(level, s -> s.is(it))) {
                if (!Crafting.canCraft(a, p)) continue;
                if (p.needsTable() && a.mind.perception.craftingTables.isEmpty()) {
                    // make and set down a crafting table, as a player would
                    if (a.count(s -> s.is(Items.CRAFTING_TABLE)) == 0) {
                        for (var tp : Crafting.recipesFor(level, s -> s.is(Items.CRAFTING_TABLE))) if (Crafting.canCraft(a, tp)) { sub = new Acts.Craft(a, tp); return true; }
                        continue;
                    }
                    for (var d : net.minecraft.core.Direction.Plane.HORIZONTAL) {
                        BlockPos spot = a.blockPosition().relative(d);
                        if (level.getBlockState(spot).canBeReplaced() && a.body.placeBlock(level, spot, Blocks.CRAFTING_TABLE.defaultBlockState()) == Body.Result.DONE) { a.mind.perception.craftingTables.add(spot); return true; }
                    }
                    continue;
                }
                sub = new Acts.Craft(a, p); return true;
            }
        }
        // planks from logs are the most common intermediate
        boolean wantsPlanks = missing.keySet().stream().anyMatch(i -> new ItemStack(i).is(ItemTags.PLANKS) || Block.byItem(i).defaultBlockState().is(BlockTags.PLANKS)
            || net.minecraft.core.registries.BuiltInRegistries.ITEM.getKey(i).getPath().contains("oak") || net.minecraft.core.registries.BuiltInRegistries.ITEM.getKey(i).getPath().contains("planks"));
        if (wantsPlanks && a.count(s -> s.is(ItemTags.LOGS)) > 0) {
            for (var p : Crafting.recipesFor(level, s -> s.is(ItemTags.PLANKS))) if (Crafting.canCraft(a, p)) { sub = new Acts.Craft(a, p); return true; }
        }
        return false;
    }

    private boolean gatherFor(ServerLevel level, Map<Item, Integer> missing) {
        for (Item it : missing.keySet()) {
            ItemStack probe = new ItemStack(it);
            String path = net.minecraft.core.registries.BuiltInRegistries.ITEM.getKey(it).getPath();
            if (probe.is(ItemTags.PLANKS) || probe.is(ItemTags.LOGS) || path.contains("planks") || path.contains("oak") || path.contains("spruce") || path.contains("birch") || path.contains("log")) {
                sub = new Acts.Gather(a, "chop", "gathering", st -> st.is(BlockTags.LOGS), 8, 16); return true;
            }
            if (it == Items.COBBLESTONE || path.contains("cobblestone")) {
                sub = new Acts.Gather(a, "quarry", "mining", st -> st.is(Blocks.STONE) || st.is(Blocks.COBBLESTONE), 16, 8); return true;
            }
            if (it == Items.DIRT || it == Items.GRAVEL || it == Items.SAND) {
                Block b = Block.byItem(it); sub = new Acts.Gather(a, "dig", "gathering", st -> st.is(b), 8, 8); return true;
            }
        }
        return false;
    }
    @Override public double stickiness() { return 0.18; }
    @Override public String toString() {
        return "build " + dream.target + " phase=" + phase + (plan == null ? "" : " " + index + "/" + plan.placements.size() + " clear " + clearIndex + "/" + plan.clear.size()
            + " missing " + missing().entrySet().stream().limit(3).map(e -> e.getValue() + "x" + e.getKey()).toList()) + (sub != null ? " sub=" + sub.id : "");
    }
}
