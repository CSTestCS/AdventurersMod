package com.adventurersmod.persona;

/**
 * What an adventurer has learned about a kind of thing (entity type, item, block, structure) — including
 * things added by other mods. Learned from experience, observation, and other people.
 */
public final class ThingKnowledge {
    public String key;           // "entity:modid:path" | "item:..." | "block:..." | "structure:..."
    public String name;          // display name as learned
    public int encounters;
    public double danger;        // 0..1 learned danger
    public double value;         // 0..1 learned usefulness / worth
    public double loot;          // 0..1 for structures: how rewarding
    public double confidence;    // 0..1
    public String source = "FIRSTHAND"; // FIRSTHAND | REPORTED | INFERRED | CULTURAL
    public String sourceName;
    public long firstSeen, lastSeen;
    public boolean understood;   // curiosity satisfied
    public int kills, deathsCaused, hitsTaken;
    public ThingKnowledge() {}
    public ThingKnowledge(String key, String name) { this.key = key; this.name = name; }
    public boolean dangerous() { return danger > 0.35 && confidence > 0.25; }
    public boolean isModded() { int a = key.indexOf(':'); int b = key.indexOf(':', a + 1); return a >= 0 && b > a && !key.substring(a + 1, b).equals("minecraft"); }
}
