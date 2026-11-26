package com.adventurersmod.persona;

import com.adventurersmod.dialogue.character.*;
import com.adventurersmod.dialogue.history.DialogueHistory;
import com.google.gson.*;
import java.util.*;

/** Everything that makes one adventurer a particular person. Serialized as JSON inside the entity's save data. */
public final class Persona {
    public String name = "Nobody", pronoun = "they";
    public int skin; public boolean slim;
    public Archetype archetype = Archetype.WANDERER;
    public int establishment;            // 0 newcomer .. 4 wealthy and settled
    public Map<String, Double> traits = new LinkedHashMap<>();
    public Map<String, Double> skills = new LinkedHashMap<>();
    public Voice voice = new Voice();
    public List<Dream> dreams = new ArrayList<>();
    public List<String> interests = new ArrayList<>();       // free tags: "flowers", "treasure", "monsters", "building", "stories", item/structure keys
    public Map<String, Double> preferences = new LinkedHashMap<>(); // key -> -1..1 (items, blocks, biomes, foods, palettes)
    public String favoriteBlock;          // preferred building material
    public String groupId, groupRole;     // settlement / crew / gang membership ("leader","member")
    public String settlementName;
    public Map<String, RelationshipRecord> relations = new LinkedHashMap<>(); // uuid string -> record
    public List<MemoryEvent> memories = new ArrayList<>();
    public Map<String, ThingKnowledge> lore = new LinkedHashMap<>();
    public Map<String, PlaceMemory> places = new LinkedHashMap<>();
    public Map<String, Double> mood = new LinkedHashMap<>();
    public Needs needs = new Needs();
    public long born, lastSimulated;
    public int timesInjuredBadly, kills;
    public boolean recklessStreak;
    // dialogue continuity
    public Map<String, Long> lastGreeted = new HashMap<>();
    public List<String> recentLines = new ArrayList<>();
    public List<String> recentFamilies = new ArrayList<>();
    public List<String> recentStrategies = new ArrayList<>();

    public static final class Voice {
        public double formality = 0.5, directness = 0.5, verbosity = 0.5, hedging = 0.4, crudeness = 0.2, eloquence = 0.5, exclamativeness = 0.4, contraction = 0.7;
        public long seed;
        public List<String> favoured = new ArrayList<>();
        public String strangerAddress = "addr.stranger", friendAddress = "addr.friend";
    }

    public double trait(String t) { return traits.getOrDefault(t, 0.5); }
    public double skill(String s) { return skills.getOrDefault(s, 0.1); }
    public void improveSkill(String s, double d) { skills.put(s, Math.min(1, skill(s) + d * (1.1 - skill(s)))); }
    public RelationshipRecord relation(UUID id) { return relations.get(id.toString()); }
    public RelationshipRecord relationOrNew(UUID id, String nm, boolean player, long now) {
        return relations.computeIfAbsent(id.toString(), k -> { RelationshipRecord r = new RelationshipRecord(); r.name = nm; r.isPlayer = player; r.firstMet = now; return r; });
    }
    public ThingKnowledge lore(String key, String name) { return lore.computeIfAbsent(key, k -> new ThingKnowledge(k, name)); }

    public void remember(MemoryEvent e) {
        memories.add(e);
        if (memories.size() > 120) {
            memories.sort(Comparator.comparingDouble(m -> -(m.weight - (e.time - m.time) / 2_000_000.0)));
            memories = new ArrayList<>(memories.subList(0, 100));
            memories.sort(Comparator.comparingLong(m -> m.time));
        }
    }

    // ------------------------------------------------------------ bridges to the dialogue engine
    public Personality personality() { return new Personality(traits); }
    public Mood moodObj() { Mood m = new Mood(); mood.forEach(m::set); return m; }
    public void storeMood(Mood m) { mood.clear(); m.asMap().forEach((k, v) -> { if (v > 0.01) mood.put(k, v); }); }
    public VoiceProfile voiceProfile() {
        VoiceProfile v = new VoiceProfile();
        v.formality = voice.formality; v.directness = voice.directness; v.verbosity = voice.verbosity; v.hedging = voice.hedging; v.crudeness = voice.crudeness;
        v.eloquence = voice.eloquence; v.exclamativeness = voice.exclamativeness; v.contraction = voice.contraction; v.lexicalSeed = voice.seed;
        v.favouredTags.addAll(voice.favoured); v.strangerAddress = voice.strangerAddress; v.friendAddress = voice.friendAddress;
        return v;
    }
    public static Voice voiceFrom(VoiceProfile v) {
        Voice o = new Voice();
        o.formality = v.formality; o.directness = v.directness; o.verbosity = v.verbosity; o.hedging = v.hedging; o.crudeness = v.crudeness;
        o.eloquence = v.eloquence; o.exclamativeness = v.exclamativeness; o.contraction = v.contraction; o.seed = v.lexicalSeed; return o;
    }

    // ------------------------------------------------------------ persistence
    private static final Gson GSON = new GsonBuilder().serializeSpecialFloatingPointValues().create();
    public String toJson() { return GSON.toJson(this); }
    public static Persona fromJson(String s) {
        try { Persona p = GSON.fromJson(s, Persona.class); return p == null ? new Persona() : p.fixNulls(); }
        catch (Exception e) { return new Persona(); }
    }
    private Persona fixNulls() {
        if (traits == null) traits = new LinkedHashMap<>(); if (skills == null) skills = new LinkedHashMap<>(); if (voice == null) voice = new Voice();
        if (dreams == null) dreams = new ArrayList<>(); if (interests == null) interests = new ArrayList<>(); if (preferences == null) preferences = new LinkedHashMap<>();
        if (relations == null) relations = new LinkedHashMap<>(); if (memories == null) memories = new ArrayList<>(); if (lore == null) lore = new LinkedHashMap<>();
        if (places == null) places = new LinkedHashMap<>(); if (mood == null) mood = new LinkedHashMap<>(); if (needs == null) needs = new Needs();
        if (lastGreeted == null) lastGreeted = new HashMap<>(); if (recentLines == null) recentLines = new ArrayList<>(); if (recentFamilies == null) recentFamilies = new ArrayList<>();
        if (recentStrategies == null) recentStrategies = new ArrayList<>(); if (archetype == null) archetype = Archetype.WANDERER;
        return this;
    }

    /** Rebuilds a dialogue history view from persisted continuity data. */
    public DialogueHistory historyView() {
        DialogueHistory h = new DialogueHistory(48);
        int n = Math.min(recentLines.size(), Math.max(recentFamilies.size(), recentStrategies.size()));
        for (int i = Math.max(recentLines.size(), recentStrategies.size()) - 1; i >= 0; i--) {
            String line = i < recentLines.size() ? recentLines.get(i) : "";
            String strat = i < recentStrategies.size() ? recentStrategies.get(i) : "";
            List<String> fams = i < recentFamilies.size() ? Arrays.asList(recentFamilies.get(i).split(",")) : List.of();
            h.add(new DialogueHistory.Record(0, "", "", strat.contains("|") ? strat.split("\\|")[0] : strat, strat.contains("|") ? strat.split("\\|", 2)[1] : "", fams, List.of(line), Set.of()));
        }
        h.lastGreeted.putAll(lastGreeted);
        for (var e : relations.entrySet()) h.told.put(e.getKey(), new HashSet<>(e.getValue().told));
        return h;
    }
    public void absorbHistory(DialogueHistory h, String line, String strategy, String signature, List<String> families) {
        recentLines.add(0, line); recentStrategies.add(0, strategy + "|" + signature); recentFamilies.add(0, String.join(",", families));
        while (recentLines.size() > 24) recentLines.remove(recentLines.size() - 1);
        while (recentStrategies.size() > 24) recentStrategies.remove(recentStrategies.size() - 1);
        while (recentFamilies.size() > 24) recentFamilies.remove(recentFamilies.size() - 1);
        lastGreeted.putAll(h.lastGreeted);
    }
}
