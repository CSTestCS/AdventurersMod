package com.adventurersmod.world;

import com.adventurersmod.AdventurersMod;
import com.adventurersmod.Config;
import com.adventurersmod.ai.Group;
import com.adventurersmod.build.*;
import com.adventurersmod.entity.Adventurer;
import com.adventurersmod.lore.WorldKnowledge;
import com.adventurersmod.persona.*;
import com.adventurersmod.registry.ModEntities;
import java.util.*;
import java.util.concurrent.ConcurrentLinkedQueue;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.StructureTags;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.ai.village.poi.*;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.levelgen.structure.*;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.level.ChunkEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

/**
 * Populates the world with people who were already living there: settlements in villages, homesteads,
 * and parties out in the wild (hunters, expedition crews near structures, travelling merchants, bandit gangs).
 * Nothing here scripts what they will do — only who they are, what they own, whom they know, and where they are.
 */
@EventBusSubscriber(modid = AdventurersMod.MODID)
public final class Population {
    private record NewChunk(ServerLevel level, ChunkPos pos) {}
    private static final ConcurrentLinkedQueue<NewChunk> NEW = new ConcurrentLinkedQueue<>();

    @SubscribeEvent
    public static void onChunk(ChunkEvent.Load e) {
        if (e.isNewChunk() && e.getLevel() instanceof ServerLevel sl && sl.dimension() == Level.OVERWORLD) NEW.add(new NewChunk(sl, e.getChunk().getPos()));
    }

    @SubscribeEvent
    public static void onTick(ServerTickEvent.Post e) {
        for (int i = 0; i < 8 && !NEW.isEmpty(); i++) examine(NEW.poll());
        if (e.getServer().getTickCount() % 40 == 0) processPending(e.getServer().overworld());
    }

    private static void examine(NewChunk nc) {
        ServerLevel level = nc.level();
        if (!level.hasChunk(nc.pos().x(), nc.pos().z())) return;
        LevelChunk chunk = level.getChunk(nc.pos().x(), nc.pos().z());
        Chronicle ch = Chronicle.get(level);
        Random r = new Random(level.getSeed() ^ ChunkPos.pack(nc.pos().x(), nc.pos().z()) * 31);
        var structs = level.registryAccess().lookupOrThrow(Registries.STRUCTURE);
        for (var en : chunk.getAllStarts().entrySet()) {
            StructureStart st = en.getValue();
            if (st == null || !st.isValid()) continue;
            Holder<Structure> h = structs.wrapAsHolder(en.getKey());
            BlockPos c = st.getBoundingBox().getCenter();
            String key = c.toShortString();
            if (h.is(StructureTags.VILLAGE)) {
                if (ch.handledVillages.add(key) && r.nextDouble() < Config.SETTLEMENT_CHANCE.get()) addPending(ch, "settlement", c, r.nextLong());
            } else if (r.nextDouble() < 0.35 && ch.handledVillages.add("s:" + key)) {
                Chronicle.Pending p = addPending(ch, "crew", c, r.nextLong());
                p.kind = "crew:" + WorldKnowledge.key(level, en.getKey());
            }
        }
        if (r.nextDouble() < Config.WILD_GROUP_CHANCE.get() && nc.pos().getMiddleBlockPosition(64).distSqr(level.getRespawnData().pos()) > 160 * 160) {
            String[] kinds = {"hunters", "hunters", "wanderer", "merchant", "bandits", "homestead", "homestead", "explorer"};
            addPending(ch, kinds[r.nextInt(kinds.length)], nc.pos().getMiddleBlockPosition(64), r.nextLong());
        }
    }
    private static Chronicle.Pending addPending(Chronicle ch, String kind, BlockPos p, long seed) {
        Chronicle.Pending pd = new Chronicle.Pending(); pd.kind = kind; pd.x = p.getX(); pd.y = p.getY(); pd.z = p.getZ(); pd.seed = seed;
        ch.pending.add(pd); ch.setDirty(); return pd;
    }

    private static void processPending(ServerLevel level) {
        Chronicle ch = Chronicle.get(level);
        if (ch.pending.isEmpty()) return;
        int loaded = level.getEntities(ModEntities.ADVENTURER.get(), x -> true).size();
        if (loaded >= Config.MAX_LOADED.get()) return;
        Iterator<Chronicle.Pending> it = ch.pending.iterator();
        while (it.hasNext()) {
            Chronicle.Pending p = it.next();
            BlockPos pos = new BlockPos(p.x, p.y, p.z);
            if (level.getNearestPlayer(p.x, p.y, p.z, 96, false) == null) continue;
            if (!level.isLoaded(pos) || !level.isLoaded(pos.offset(32, 0, 32)) || !level.isLoaded(pos.offset(-32, 0, -32))) continue;
            if (level.getNearestPlayer(p.x, p.y, p.z, 24, false) != null) { it.remove(); ch.setDirty(); continue; } // don't pop into existence in view
            Random r = new Random(p.seed);
            try {
                if (p.kind.equals("settlement")) spawnSettlement(level, pos, r);
                else if (p.kind.startsWith("crew:")) spawnCrew(level, pos, p.kind.substring(5), r);
                else spawnWild(level, pos, p.kind, r);
            } catch (RuntimeException ex) { AdventurersMod.LOG.warn("Failed to populate {} at {}", p.kind, pos, ex); }
            it.remove(); ch.setDirty();
            return; // one population per cycle
        }
    }

    // ------------------------------------------------------------------ people
    public static Adventurer spawnPerson(ServerLevel level, BlockPos near, Archetype archetype, Random r) {
        BlockPos pos = surface(level, near);
        if (pos == null) return null;
        Adventurer a = ModEntities.ADVENTURER.get().create(level, EntitySpawnReason.NATURAL);
        if (a == null) return null;
        a.snapTo(pos.getX() + 0.5, pos.getY(), pos.getZ() + 0.5, r.nextFloat() * 360, 0);
        a.adopt(PersonaFactory.random(level, pos, archetype, r.nextLong()));
        level.addFreshEntity(a);
        Chronicle.inheritAll(a);
        Outfitter.outfit(a, new Outfitter.RandomSourceAdapter(a.getRandom()));
        Chronicle.get(level).register(a);
        return a;
    }

    public static BlockPos surface(ServerLevel level, BlockPos near) {
        for (int i = 0; i < 12; i++) {
            BlockPos p = level.getHeightmapPos(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, near.offset(i == 0 ? 0 : new Random(i * 31L + near.asLong()).nextInt(9) - 4, 0, i == 0 ? 0 : new Random(i * 17L + near.asLong()).nextInt(9) - 4));
            if (level.getBlockState(p.below()).getFluidState().isEmpty() && level.getBlockState(p).isAir() && level.getBlockState(p.above()).isAir()) return p;
        }
        return null;
    }

    public static List<Adventurer> spawnSettlement(ServerLevel level, BlockPos center, Random r) {
        String name = Names.place(r);
        String gid = "settlement:" + UUID.randomUUID();
        List<BlockPos> beds = level.getPoiManager().findAll(h -> h.is(PoiTypes.HOME), b -> true, center, 64, PoiManager.Occupancy.ANY).toList();
        int n = Math.max(2, Math.min(beds.isEmpty() ? 4 : beds.size(), 3 + r.nextInt(5)));
        List<Adventurer> people = new ArrayList<>();
        Archetype[] roles = {Archetype.FARMER, Archetype.GUARD, Archetype.BUILDER, Archetype.MERCHANT, Archetype.LUMBERJACK, Archetype.MINER, Archetype.FISHER, Archetype.HUNTER, Archetype.SMITH, Archetype.SCHOLAR};
        for (int i = 0; i < n; i++) {
            BlockPos bed = i < beds.size() ? beds.get(i) : null;
            Archetype role = i < 2 ? roles[i] : roles[r.nextInt(roles.length)];
            Adventurer a = spawnPerson(level, bed != null ? bed.above() : center.offset(r.nextInt(16) - 8, 0, r.nextInt(16) - 8), role, r);
            if (a == null) continue;
            a.persona.settlementName = name; a.persona.groupId = gid; a.persona.establishment = Math.max(a.persona.establishment, 2);
            if (bed != null) { a.home = bed; Outfitter.stockHome(level, a, new Outfitter.RandomSourceAdapter(a.getRandom())); }
            people.add(a);
        }
        knit(people, r, "neighbor");
        Group g = new Group(); g.id = gid; g.kind = "settlement"; g.camp = center;
        Adventurer elder = people.stream().max(Comparator.comparingInt(x -> x.persona.establishment)).orElse(null);
        if (elder != null) g.leader = elder.getUUID();
        for (Adventurer a : people) { a.mind.group = copy(g); if (a == elder) a.persona.groupRole = "leader"; }
        AdventurersMod.LOG.info("Settled {} adventurers in {} at {}", people.size(), name, center);
        return people;
    }

    /** A crew camped near a structure they've heard rumours about — they still have to decide whether to go in. */
    public static List<Adventurer> spawnCrew(ServerLevel level, BlockPos target, String structureKey, Random r) {
        BlockPos camp = surface(level, target.offset((r.nextBoolean() ? 1 : -1) * (36 + r.nextInt(12)), 0, (r.nextBoolean() ? 1 : -1) * (36 + r.nextInt(12))));
        if (camp == null) return List.of();
        String gid = "crew:" + UUID.randomUUID();
        int n = 2 + r.nextInt(3);
        Archetype[] roles = {Archetype.EXPLORER, Archetype.GUARD, Archetype.SCHOLAR, Archetype.HUNTER, Archetype.MINER, Archetype.WANDERER};
        List<Adventurer> crew = new ArrayList<>();
        for (int i = 0; i < n; i++) {
            Adventurer a = spawnPerson(level, camp.offset(r.nextInt(5) - 2, 0, r.nextInt(5) - 2), i == 0 ? Archetype.EXPLORER : roles[r.nextInt(roles.length)], r);
            if (a == null) continue;
            a.persona.groupId = gid;
            // rumours they've heard about the place: uncertain, second-hand
            ThingKnowledge k = a.persona.lore(structureKey, WorldKnowledge.structureNoun(structureKey));
            if (!"FIRSTHAND".equals(k.source)) { k.loot = Math.max(k.loot, 0.3 + r.nextDouble() * 0.5); k.danger = Math.max(k.danger, 0.2 + r.nextDouble() * 0.6); k.confidence = 0.25 + r.nextDouble() * 0.3; k.source = "REPORTED"; k.sourceName = Names.person(r); }
            crew.add(a);
        }
        knit(crew, r, "crewmate");
        Group g = new Group(); g.id = gid; g.kind = "crew"; g.camp = camp; g.target = target; g.targetKey = structureKey; g.targetName = WorldKnowledge.structureNoun(structureKey);
        if (!crew.isEmpty()) { g.leader = crew.get(0).getUUID(); crew.get(0).persona.groupRole = "leader"; }
        for (Adventurer a : crew) a.mind.group = copy(g);
        return crew;
    }

    public static List<Adventurer> spawnWild(ServerLevel level, BlockPos pos, String kind, Random r) {
        List<Adventurer> out = new ArrayList<>();
        switch (kind) {
            case "hunters" -> {
                int n = 1 + r.nextInt(2);
                for (int i = 0; i < n; i++) { Adventurer a = spawnPerson(level, pos, Archetype.HUNTER, r); if (a == null) continue;
                    // out of food: that's why they're out here
                    a.take(s -> com.adventurersmod.lore.ItemValues.food(s) != null, 999); a.persona.needs.food = 5 + r.nextInt(5); out.add(a); }
                group(out, "hunters", r, "companion");
            }
            case "bandits" -> {
                int n = 3 + r.nextInt(3);
                for (int i = 0; i < n; i++) { Adventurer a = spawnPerson(level, pos.offset(r.nextInt(7) - 3, 0, r.nextInt(7) - 3), Archetype.BANDIT, r); if (a != null) out.add(a); }
                out.sort(Comparator.comparingDouble(a -> -(a.persona.trait("pride") + a.persona.trait("bravery"))));
                group(out, "gang", r, "crewmate");
            }
            case "merchant" -> { Adventurer a = spawnPerson(level, pos, Archetype.MERCHANT, r); if (a != null) out.add(a); }
            case "explorer" -> { Adventurer a = spawnPerson(level, pos, Archetype.EXPLORER, r); if (a != null) out.add(a); }
            case "homestead" -> {
                Adventurer a = spawnPerson(level, pos, List.of(Archetype.FARMER, Archetype.HUNTER, Archetype.LUMBERJACK, Archetype.SCHOLAR, Archetype.BUILDER).get(r.nextInt(5)), r);
                if (a != null) { homestead(level, a, r); out.add(a); }
            }
            default -> { Adventurer a = spawnPerson(level, pos, Archetype.WANDERER, r); if (a != null) out.add(a); }
        }
        return out;
    }

    /** An established loner: a house already standing (built in their chosen palette), a bed, a stocked chest. */
    static void homestead(ServerLevel level, Adventurer a, Random r) {
        if (!Config.GRIEFING.get()) return;
        String tpl = PersonaFactory.HOUSE_TEMPLATES.get(r.nextInt(7));
        Identifier id = Identifier.parse(tpl);
        var t = BuildPlan.template(level, id).orElse(null);
        if (t == null) return;
        Rotation rot = Rotation.values()[r.nextInt(4)];
        BlockPos site = BuildPlan.findSite(level, a.blockPosition(), t.getSize(rot), r);
        if (site == null) return;
        BuildPlan plan = BuildPlan.create(level, id, site.below(), rot, BuildPlan.choosePalette(a, level, id));
        if (plan == null) return;
        for (BlockPos c : plan.clear) if (!level.getBlockState(c).isAir()) level.setBlock(c, net.minecraft.world.level.block.Blocks.AIR.defaultBlockState(), Block.UPDATE_CLIENTS);
        for (BuildPlan.Placement p : plan.placements) level.setBlock(p.pos(), p.state(), Block.UPDATE_CLIENTS);
        for (BuildPlan.Placement p : plan.placements) if (p.state().getBlock() instanceof net.minecraft.world.level.block.BedBlock && p.state().getValue(net.minecraft.world.level.block.BedBlock.PART) == net.minecraft.world.level.block.state.properties.BedPart.HEAD) { a.home = p.pos(); break; }
        if (a.home == null) a.home = site;
        a.teleportTo(a.home.getX() + 0.5, a.home.getY() + 0.6, a.home.getZ() + 1.5);
        a.persona.establishment = Math.max(2, a.persona.establishment);
        a.persona.dreams.removeIf(d -> "build".equals(d.type) && d.target.equals(tpl));
        Outfitter.stockHome(level, a, new Outfitter.RandomSourceAdapter(a.getRandom()));
    }

    static void group(List<Adventurer> members, String kind, Random r, String label) {
        if (members.isEmpty()) return;
        knit(members, r, label);
        Group g = new Group(); g.id = kind + ":" + UUID.randomUUID(); g.kind = kind; g.leader = members.get(0).getUUID(); g.camp = members.get(0).blockPosition();
        members.get(0).persona.groupRole = "leader";
        for (Adventurer a : members) { a.mind.group = copy(g); a.persona.groupId = g.id; }
    }

    /** Pre-existing relationships: people in a group already know each other, with friendships, rivalries and family. */
    static void knit(List<Adventurer> people, Random r, String baseLabel) {
        for (Adventurer a : people) for (Adventurer b : people) {
            if (a == b) continue;
            RelationshipRecord rec = a.persona.relationOrNew(b.getUUID(), b.name(), false, a.now() - 24000L * (5 + r.nextInt(300)));
            rec.familiarity = 0.5 + r.nextDouble() * 0.45; rec.affection = 0.35 + r.nextDouble() * 0.35; rec.trust = 0.4 + r.nextDouble() * 0.35; rec.respect = 0.4 + r.nextDouble() * 0.4;
            rec.labels.add(baseLabel); rec.nameKnownToThem = true;
        }
        for (int i = 0; i < people.size(); i++) for (int j = i + 1; j < people.size(); j++) {
            Adventurer a = people.get(i), b = people.get(j);
            RelationshipRecord ab = a.persona.relation(b.getUUID()), ba = b.persona.relation(a.getUUID());
            double roll = r.nextDouble();
            if (roll < 0.25) { for (RelationshipRecord x : List.of(ab, ba)) { x.affection = 0.8; x.trust = 0.75; x.labels.add("friend"); } }
            else if (roll < 0.35) { for (RelationshipRecord x : List.of(ab, ba)) { x.rivalry = 0.7; x.affection = 0.3; x.labels.add("rival"); } }
            else if (roll < 0.45) { for (RelationshipRecord x : List.of(ab, ba)) { x.affection = 0.85; x.trust = 0.85; x.labels.add("family"); } }
            else if (roll < 0.5) { ab.hostility = 0.4; ba.hostility = 0.3; ab.labels.add("enemy"); }
        }
    }

    static Group copy(Group g) { return Group.fromJson(g.toJson()); }
}
