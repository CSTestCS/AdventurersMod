package com.adventurersmod.world;

import com.adventurersmod.AdventurersMod;
import com.adventurersmod.entity.Adventurer;
import com.adventurersmod.lore.Learning;
import com.adventurersmod.persona.*;
import com.google.gson.*;
import com.mojang.serialization.Codec;
import java.util.*;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraft.world.level.saveddata.SavedDataType;

/**
 * World-level memory: who lived and died (one life each), news travelling between people who are not loaded,
 * common knowledge (facts enough people have learned that newcomers grow up knowing them), and pending
 * settlements awaiting generation.
 */
public final class Chronicle extends SavedData {
    public static final class Death { public String uuid, name, cause, killerKey, killerName, groupId; public long time; public int x, y, z; }
    public static final class Common { public double danger, loot, value; public int contributors; public String name; public Set<String> who = new HashSet<>(); }
    public static final class Pending { public String kind; public int x, y, z; public long seed; }
    public static final class Resident { public String name, groupId, archetype; public boolean alive = true; public int x, y, z; }

    public List<Death> deaths = new ArrayList<>();
    public Map<String, Common> common = new LinkedHashMap<>();
    public Map<String, List<String>> news = new HashMap<>(); // recipient uuid -> death uuids
    public List<Pending> pending = new ArrayList<>();
    public Map<String, Resident> residents = new LinkedHashMap<>();
    public Set<String> handledVillages = new HashSet<>();

    private static final Gson GSON = new Gson();
    public static final Codec<Chronicle> CODEC = Codec.STRING.xmap(s -> { Chronicle c = GSON.fromJson(s, Chronicle.class); return c == null ? new Chronicle() : c.fix(); }, GSON::toJson);
    public static final SavedDataType<Chronicle> TYPE = new SavedDataType<>(Identifier.fromNamespaceAndPath(AdventurersMod.MODID, "chronicle"), Chronicle::new, CODEC);

    private Chronicle fix() {
        if (deaths == null) deaths = new ArrayList<>(); if (common == null) common = new LinkedHashMap<>(); if (news == null) news = new HashMap<>();
        if (pending == null) pending = new ArrayList<>(); if (residents == null) residents = new LinkedHashMap<>(); if (handledVillages == null) handledVillages = new HashSet<>();
        return this;
    }

    public static Chronicle get(ServerLevel level) { return level.getServer().overworld().getDataStorage().computeIfAbsent(TYPE); }

    public void register(Adventurer a) {
        Resident r = residents.computeIfAbsent(a.getUUID().toString(), k -> new Resident());
        r.name = a.name(); r.groupId = a.persona.groupId; r.archetype = a.persona.archetype.noun; r.alive = true;
        r.x = a.getBlockX(); r.y = a.getBlockY(); r.z = a.getBlockZ();
        setDirty();
    }

    public void recordDeath(ServerLevel level, Adventurer a, DamageSource src) {
        Death d = new Death();
        d.uuid = a.getUUID().toString(); d.name = a.name(); d.time = level.getGameTime(); d.groupId = a.persona.groupId;
        d.x = a.getBlockX(); d.y = a.getBlockY(); d.z = a.getBlockZ();
        Entity killer = src.getEntity();
        d.cause = src.getMsgId();
        if (killer != null) { d.killerKey = killer instanceof Player ? "player:" + killer.getUUID() : com.adventurersmod.lore.WorldKnowledge.key(killer.getType());
            d.killerName = killer instanceof Player p ? p.getName().getString() : killer.getType().getDescription().getString().toLowerCase(Locale.ROOT); }
        deaths.add(d);
        Resident r = residents.get(d.uuid); if (r != null) r.alive = false;
        // Witnesses learn firsthand; friends and group members elsewhere will hear of it.
        for (Adventurer w : level.getEntitiesOfClass(Adventurer.class, a.getBoundingBox().inflate(32), o -> o != a && o.isAlive() && o.hasLineOfSight(a))) {
            Learning.onWitnessDeath(w, a, killer);
            grieve(w, a.getUUID().toString(), a.name(), d, true);
        }
        for (var e : a.persona.relations.entrySet()) if (!e.getValue().isPlayer && e.getValue().affection > 0.45)
            news.computeIfAbsent(e.getKey(), k -> new ArrayList<>()).add(d.uuid);
        for (var res : residents.entrySet()) if (d.groupId != null && d.groupId.equals(res.getValue().groupId) && !res.getKey().equals(d.uuid))
            news.computeIfAbsent(res.getKey(), k -> new ArrayList<>()).add(d.uuid);
        Component msg = Component.literal(a.name() + (d.killerName != null ? " was killed by " + d.killerName : " has died") + ".");
        for (ServerPlayer p : level.players()) if (p.distanceToSqr(a) < 64 * 64) p.sendSystemMessage(msg);
        setDirty();
    }

    /** Called when an adventurer ticks: deliver any news of deaths that happened while they were elsewhere. */
    public void deliverNews(Adventurer a) {
        List<String> ids = news.remove(a.getUUID().toString());
        if (ids == null) return;
        for (String id : ids) for (Death d : deaths) if (d.uuid.equals(id)) grieve(a, d.uuid, d.name, d, false);
        setDirty();
    }

    private static void grieve(Adventurer w, String uuid, String name, Death d, boolean witnessed) {
        RelationshipRecord r = w.persona.relations.get(uuid);
        double closeness = r == null ? 0.1 : Math.max(0, r.affection * 0.7 + r.familiarity * 0.3 - r.hostility);
        var mood = w.persona.moodObj();
        mood.add("grief", closeness * 0.9); mood.add("fear", witnessed ? 0.4 : 0.1); mood.add("sadness", closeness * 0.5);
        if (r != null && r.hostility > 0.6) mood.add("joy", 0.2);
        w.persona.storeMood(mood);
        MemoryEvent m = new MemoryEvent(d.time, witnessed ? "saw_death" : "heard_death", uuid, name, 0.5 + closeness * 0.5, -closeness);
        m.other = d.killerKey; m.place = d.killerName;
        w.persona.remember(m);
        if (r != null) r.labels.add("deceased");
    }

    // ------------------------------------------------------------------ common knowledge
    public static void contribute(Adventurer a, ThingKnowledge k) {
        if (!(a.level() instanceof ServerLevel sl) || k.confidence < 0.5 || !"FIRSTHAND".equals(k.source)) return;
        Chronicle c = get(sl);
        Common cm = c.common.computeIfAbsent(k.key, x -> new Common());
        if (cm.who.add(a.getUUID().toString())) {
            cm.contributors++; cm.name = k.name;
            double w = 1.0 / cm.contributors;
            cm.danger = cm.danger * (1 - w) + k.danger * w; cm.loot = cm.loot * (1 - w) + k.loot * w; cm.value = cm.value * (1 - w) + k.value * w;
            c.setDirty();
        }
    }
    /** Newcomers and people meeting something for the first time already know what "everyone knows". */
    public static void inheritCommonKnowledge(Adventurer a, String key) {
        if (!(a.level() instanceof ServerLevel sl)) return;
        Common cm = get(sl).common.get(key);
        if (cm == null || cm.contributors < 3) return;
        ThingKnowledge k = a.persona.lore(key, cm.name);
        if ("FIRSTHAND".equals(k.source) && k.confidence > 0.5) return;
        k.danger = cm.danger; k.loot = cm.loot; k.value = cm.value; k.confidence = Math.max(k.confidence, Math.min(0.75, 0.3 + cm.contributors * 0.08));
        k.source = "CULTURAL"; k.understood = true;
    }
    public static void inheritAll(Adventurer a) {
        if (!(a.level() instanceof ServerLevel sl)) return;
        for (String key : get(sl).common.keySet()) inheritCommonKnowledge(a, key);
    }
}
