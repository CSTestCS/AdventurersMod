package com.adventurersmod.build;

import java.util.*;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.world.level.block.*;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.Property;

/**
 * Consistent material substitution. A template's blocks are decomposed into (material, shape) — e.g.
 * cobblestone_stairs = (cobblestone, stairs) — and a chosen mapping replaces a material EVERYWHERE it appears,
 * in every shape, or not at all. Variant lookup follows the common naming conventions, so it works for modded
 * block families too (modid:foo, modid:foo_stairs, modid:foo_slab, ...).
 */
public final class Palette {
    public static final List<String> SHAPES = List.of("stairs", "slab", "wall", "fence_gate", "fence", "pressure_plate", "button", "door", "trapdoor");
    public record Form(Block material, String shape) {}

    /** source material -> target material */
    public final Map<Block, Block> mapping = new LinkedHashMap<>();

    public static Form decompose(Block b) {
        Identifier id = BuiltInRegistries.BLOCK.getKey(b);
        String path = id.getPath();
        for (String shape : SHAPES) {
            if (!path.endsWith("_" + shape)) continue;
            String stem = path.substring(0, path.length() - shape.length() - 1);
            for (String cand : List.of(stem, stem + "s", stem + "_planks", stem + "_block", stem.replace("_brick", "_bricks"))) {
                Block m = byId(id.getNamespace(), cand);
                if (m != null && m != b) return new Form(m, shape);
            }
            return new Form(b, "full");
        }
        return new Form(b, "full");
    }

    /** The block of the given shape for a material, or null if that variant doesn't exist. */
    public static Block variant(Block material, String shape) {
        if (shape.equals("full")) return material;
        Identifier id = BuiltInRegistries.BLOCK.getKey(material);
        String p = id.getPath();
        List<String> stems = new ArrayList<>();
        stems.add(p);
        if (p.endsWith("_planks")) stems.add(p.substring(0, p.length() - 7));
        if (p.endsWith("s")) stems.add(p.substring(0, p.length() - 1));
        if (p.endsWith("_block")) stems.add(p.substring(0, p.length() - 6));
        if (p.endsWith("bricks")) stems.add(p.substring(0, p.length() - 1));
        for (String stem : stems) { Block v = byId(id.getNamespace(), stem + "_" + shape); if (v != null) return v; }
        return null;
    }

    static Block byId(String ns, String path) {
        Identifier rid = Identifier.tryBuild(ns, path);
        if (rid == null) return null;
        return BuiltInRegistries.BLOCK.getOptional(rid).orElse(null);
    }

    /** True if target can stand in for source in every shape the template uses. */
    public static boolean supports(Block target, Set<String> shapes) {
        for (String s : shapes) if (variant(target, s) == null) return false;
        return true;
    }

    public BlockState apply(BlockState src) {
        Form f = decompose(src.getBlock());
        Block to = mapping.get(f.material());
        if (to == null) return src;
        Block v = variant(to, f.shape());
        if (v == null) return src; // never partially substitute: callers only map materials that support all shapes
        return copyProperties(src, v.defaultBlockState());
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    public static BlockState copyProperties(BlockState from, BlockState to) {
        for (Property p : from.getProperties()) {
            for (Property q : to.getProperties()) {
                if (!q.getName().equals(p.getName())) continue;
                Comparable v = from.getValue(p);
                if (q.getPossibleValues().contains(v)) to = to.setValue(q, v);
            }
        }
        return to;
    }

    public String serialize() {
        StringBuilder sb = new StringBuilder();
        mapping.forEach((k, v) -> sb.append(BuiltInRegistries.BLOCK.getKey(k)).append('=').append(BuiltInRegistries.BLOCK.getKey(v)).append(';'));
        return sb.toString();
    }
    public static Palette deserialize(String s) {
        Palette p = new Palette();
        if (s == null) return p;
        for (String kv : s.split(";")) {
            String[] parts = kv.split("=");
            if (parts.length != 2) continue;
            Block a = BuiltInRegistries.BLOCK.getOptional(Identifier.parse(parts[0])).orElse(null), b = BuiltInRegistries.BLOCK.getOptional(Identifier.parse(parts[1])).orElse(null);
            if (a != null && b != null) p.mapping.put(a, b);
        }
        return p;
    }
}
