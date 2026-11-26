package com.adventurersmod.adapter;

import com.adventurersmod.entity.Adventurer;
import com.adventurersmod.dialogue.semantic.*;
import com.adventurersmod.lore.WorldKnowledge;
import com.adventurersmod.persona.*;
import java.util.*;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;

/**
 * Game adapter: maps Minecraft state into the engine's genre-neutral semantic vocabulary (referents and
 * propositions with stable ids and honest epistemic status taken from each adventurer's own knowledge).
 */
public final class Semantics {
    private Semantics() {}

    public static Referent self(Adventurer a) {
        return Referent.of(a.getUUID().toString(), Referent.Kind.PERSON).name(a.name()).noun(a.persona.archetype.noun).pronoun(a.persona.pronoun).attr("self", "true").build();
    }
    public static Referent we(Adventurer a) {
        return Referent.of(a.getUUID().toString(), Referent.Kind.GROUP).pronoun("we").attr("self", "true").attr("group", "true").build();
    }
    public static Referent person(Adventurer viewer, Entity e) {
        RelationshipRecord r = viewer.persona.relation(e.getUUID());
        String name = r != null && r.name != null && (r.familiarity > 0.05 || !(e instanceof Player)) ? r.name : null;
        if (e instanceof Adventurer o && r == null) name = null;
        Referent.Builder b = Referent.of(e.getUUID().toString(), Referent.Kind.PERSON).name(name)
            .noun(e instanceof Adventurer o ? o.persona.archetype.noun : "traveler").pronoun(e instanceof Adventurer o ? o.persona.pronoun : "they");
        if (r != null) for (String l : List.of("friend", "rival", "enemy", "family", "partner", "mentor", "leader", "crewmate", "neighbor")) if (r.labels.contains(l)) { b.attr("relation_to_speaker", l); break; }
        return b.build();
    }
    public static Referent personByRecord(String uuid, RelationshipRecord r, String fallbackName) {
        Referent.Builder b = Referent.of(uuid, Referent.Kind.PERSON).name(r != null && r.name != null ? r.name : fallbackName).noun("person").pronoun("they");
        if (r != null) for (String l : List.of("friend", "rival", "enemy", "family", "partner", "mentor", "leader", "crewmate")) if (r.labels.contains(l)) { b.attr("relation_to_speaker", l); break; }
        return b.build();
    }
    /** A kind of thing, referred to generically ("zombies", "desert pyramids"). */
    public static Referent kind(ThingKnowledge k) {
        Referent.Kind kind = k.key.startsWith("structure:") ? Referent.Kind.STRUCTURE : k.key.startsWith("entity:") ? Referent.Kind.CREATURE : Referent.Kind.THING;
        return Referent.of("kind:" + k.key, kind).noun(clean(k.name)).plural(!k.key.startsWith("item:")).attr("generic", "true").build();
    }
    /** A specific creature/group of creatures seen right now. */
    public static Referent creatures(LivingEntity e, int count) {
        return Referent.of("seen:" + WorldKnowledge.key(e.getType()) + ":" + count, Referent.Kind.CREATURE).noun(clean(e.getType().getDescription().getString().toLowerCase(Locale.ROOT)))
            .count(count > 1 ? count : null).attr("visible", "true").build();
    }
    public static Referent place(PlaceMemory p, boolean visible) {
        Referent.Builder b = Referent.of("place:" + p.key, "structure".equals(p.type) ? Referent.Kind.STRUCTURE : Referent.Kind.PLACE).noun(clean(p.name));
        if (visible) b.attr("visible", "true");
        return b.build();
    }
    public static Referent settlement(String name) { return Referent.of("settlement:" + name, Referent.Kind.PLACE).name(name).noun("village").build(); }
    public static Referent thing(String id, String noun, Integer count) { return Referent.of(id, Referent.Kind.THING).noun(clean(noun)).count(count).build(); }
    public static Referent abstractNoun(String noun) { return Referent.of("abs:" + noun, Referent.Kind.ABSTRACT).noun(noun).build(); }
    public static Referent generic(String noun) { return Referent.of("gen:" + noun, Referent.Kind.THING).noun(noun).attr("generic", "true").build(); }

    static String clean(String s) {
        if (s == null) return "thing";
        s = s.replaceAll("§.", "").trim();
        return s.isEmpty() ? "thing" : s;
    }

    public static Epistemic epistemic(ThingKnowledge k) {
        Epistemic.Source src = switch (k.source == null ? "INFERRED" : k.source) {
            case "FIRSTHAND" -> Epistemic.Source.FIRSTHAND; case "REPORTED" -> Epistemic.Source.REPORTED; case "CULTURAL" -> Epistemic.Source.CULTURAL; default -> Epistemic.Source.INFERRED;
        };
        return new Epistemic(src, Math.max(0.05, Math.min(1, k.confidence)), k.sourceName, k.lastSeen);
    }

    // ------------------------------------------------------------------ facts with stable ids
    public static Proposition nameFact(Adventurer a) {
        return Proposition.of("is_named").id("self:name").arg("theme", self(a)).arg("name", a.name()).epistemic(Epistemic.CERTAIN).build();
    }
    public static Proposition occupationFact(Adventurer a) {
        return Proposition.of("occupation").id("self:occupation").arg("theme", self(a)).arg("role", abstractNoun(a.persona.archetype.noun)).epistemic(Epistemic.CERTAIN).build();
    }
    public static Proposition homeFact(Adventurer a) {
        if (a.persona.settlementName == null) return null;
        return Proposition.of("live_at").id("self:home").arg("theme", self(a)).arg("place", settlement(a.persona.settlementName)).epistemic(Epistemic.CERTAIN).build();
    }
    public static Proposition dreamFact(Adventurer a) {
        for (int i = 0; i < a.persona.dreams.size(); i++) {
            Dream d = a.persona.dreams.get(i);
            if (d.fulfilled || d.abandoned) continue;
            Proposition inner = switch (d.type) {
                case "build" -> Proposition.of("build").arg("agent", self(a)).arg("theme", Referent.of("dream:" + i, Referent.Kind.THING).noun(d.label == null ? "house" : d.label).modifier(a.persona.establishment > 2 ? "big" : null).build()).build();
                case "explore" -> Proposition.of("explored").arg("agent", self(a)).arg("place", Referent.of("dreamplace:" + i, Referent.Kind.STRUCTURE).noun(d.label == null ? "ruin" : d.label).plural(true).attr("generic", "true").build()).build();
                case "acquire" -> Proposition.of("have").arg("possessor", self(a)).arg("theme", Referent.of("dreamitem:" + i, Referent.Kind.THING).noun(d.label == null ? "treasure" : d.label).build()).build();
                case "wealth" -> Proposition.of("have").arg("possessor", self(a)).arg("theme", Referent.of("dreamwealth", Referent.Kind.THING).noun("emerald").count(Math.max(64, (int) (d.importance * 300))).build()).build();
                default -> null;
            };
            if (inner == null) continue;
            return Proposition.of("dream").id("self:dream").arg("experiencer", self(a)).arg("theme", inner).epistemic(Epistemic.CERTAIN).build();
        }
        return null;
    }
    public static Proposition dangerFact(ThingKnowledge k) {
        return Proposition.of("danger").id("lore:danger:" + k.key).arg("theme", kind(k)).epistemic(epistemic(k)).build();
    }
    public static Proposition lootFact(ThingKnowledge k) {
        return Proposition.of("has_loot").id("lore:loot:" + k.key).arg("place", kind(k)).arg("loot", Referent.of("abs:treasure", Referent.Kind.THING).noun("treasure").build()).epistemic(epistemic(k)).build();
    }
    public static Proposition safeFact(ThingKnowledge k) {
        return Proposition.of("risk").id("lore:safe:" + k.key).arg("place", kind(k)).arg("state", "safe").epistemic(epistemic(k)).build();
    }
    public static Proposition feelFact(Adventurer a) {
        String dom = a.persona.moodObj().dominant();
        String state = switch (dom) { case "fear" -> "scared"; case "joy" -> "happy"; case "sadness", "grief" -> "sad"; case "anger" -> "angry"; case "boredom" -> "bored"; case "surprise" -> "curious"; default -> null; };
        if (state == null && a.persona.needs.food < 8) state = "hungry";
        if (state == null && a.persona.needs.fatigue > 0.7) state = "tired";
        if (state == null && a.getHealth() < a.getMaxHealth() * 0.4) state = "hurt";
        if (state == null) return null;
        return Proposition.of("feel").id("self:feel").arg("experiencer", self(a)).arg("state", state).epistemic(Epistemic.CERTAIN).build();
    }
    public static Proposition doingFact(Adventurer a) {
        String verb = a.mind.current == null ? "idle" : a.mind.current.verb;
        return Proposition.of("doing").id("self:doing").arg("agent", self(a)).arg("value", verb).aspect(Proposition.Aspect.PROGRESSIVE).epistemic(Epistemic.CERTAIN).build();
    }
    public static Proposition weatherFact(ServerLevel level) {
        if (level.isThundering()) return Proposition.of("weather").id("world:weather").arg("state", "thunder").aspect(Proposition.Aspect.PROGRESSIVE).epistemic(Epistemic.CERTAIN).build();
        if (level.isRaining()) return Proposition.of("weather").id("world:weather").arg("state", "rain").aspect(Proposition.Aspect.PROGRESSIVE).epistemic(Epistemic.CERTAIN).build();
        if (level.isDarkOutside()) return Proposition.of("time_phase").id("world:time").arg("state", "dark").aspect(Proposition.Aspect.PROGRESSIVE).epistemic(Epistemic.CERTAIN).build();
        return null;
    }
    public static Proposition deathFact(String uuid, String name, RelationshipRecord r, String killerName) {
        Referent who = personByRecord(uuid, r, name);
        if (killerName != null) return Proposition.of("killed").id("death:" + uuid).arg("agent", Referent.of("killer:" + uuid, Referent.Kind.CREATURE).noun(clean(killerName)).build())
            .arg("patient", who).tense(Proposition.Tense.PAST).epistemic(Epistemic.CERTAIN).build();
        return Proposition.of("died").id("death:" + uuid).arg("patient", who).tense(Proposition.Tense.PAST).epistemic(Epistemic.CERTAIN).build();
    }
    /** A past event from memory, as a proposition. Only events that really happened are ever expressed. */
    public static Proposition memoryFact(Adventurer a, MemoryEvent m, int idx) {
        Referent me = self(a);
        String id = "mem:" + m.time + ":" + idx;
        Epistemic ep = Epistemic.firsthand(0.95);
        return switch (m.type) {
            case "explored" -> Proposition.of("explored").id(id).arg("agent", me).arg("place", Referent.of("m:" + m.subject, Referent.Kind.STRUCTURE).noun(clean(m.subjectName)).build()).tense(Proposition.Tense.PAST).epistemic(ep).build();
            case "found_loot" -> Proposition.of("found").id(id).arg("agent", me).arg("theme", Referent.of("abs:treasure", Referent.Kind.THING).noun("treasure").build())
                .arg("place", Referent.of("m:" + m.subject, Referent.Kind.STRUCTURE).noun(clean(m.subjectName)).build()).tense(Proposition.Tense.PAST).epistemic(ep).build();
            case "defeated" -> Proposition.of("killed").id(id).arg("agent", me).arg("patient", Referent.of("m:" + m.subject + m.time, Referent.Kind.CREATURE).noun(clean(m.subjectName)).build()).tense(Proposition.Tense.PAST).epistemic(ep).build();
            case "built" -> Proposition.of("build").id(id).arg("agent", me).arg("theme", Referent.of("m:built" + m.time, Referent.Kind.THING).noun(m.subjectName == null ? "house" : clean(m.subjectName)).build()).tense(Proposition.Tense.PAST).epistemic(ep).build();
            case "saw_new" -> Proposition.of("saw").id(id).arg("experiencer", me).arg("theme", Referent.of("m:" + m.subject + m.time, Referent.Kind.CREATURE).noun(clean(m.subjectName)).build()).tense(Proposition.Tense.PAST).epistemic(ep).build();
            default -> null;
        };
    }
}
