package com.adventurersmod.persona;

import java.util.*;

/** A way of making a living. Biases skills, routines, gear and dreams; never a script. */
public enum Archetype {
    FARMER("farmer", Map.of("farming", 0.8, "cooking", 0.5), List.of("farming", "gathering")),
    HUNTER("hunter", Map.of("hunting", 0.8, "archery", 0.6, "combat", 0.5, "exploration", 0.5), List.of("hunting")),
    MINER("miner", Map.of("mining", 0.85, "combat", 0.4), List.of("mining")),
    BUILDER("builder", Map.of("building", 0.85, "woodcutting", 0.6, "mining", 0.4), List.of("building", "gathering")),
    LUMBERJACK("woodcutter", Map.of("woodcutting", 0.85, "building", 0.4), List.of("gathering")),
    MERCHANT("merchant", Map.of("trading", 0.9, "persuasion", 0.7), List.of("trading")),
    GUARD("guard", Map.of("combat", 0.85, "archery", 0.5), List.of("guarding")),
    EXPLORER("explorer", Map.of("exploration", 0.9, "combat", 0.5, "archery", 0.4), List.of("exploring")),
    SCHOLAR("scholar", Map.of("lore", 0.9, "persuasion", 0.5), List.of("exploring", "socializing")),
    BANDIT("bandit", Map.of("combat", 0.7, "stealth", 0.6, "persuasion", 0.4), List.of("wandering")),
    FISHER("fisher", Map.of("fishing", 0.85, "cooking", 0.5), List.of("fishing")),
    WANDERER("wanderer", Map.of("exploration", 0.6, "combat", 0.4, "trading", 0.3), List.of("wandering")),
    SMITH("blacksmith", Map.of("crafting", 0.9, "mining", 0.5, "trading", 0.4), List.of("crafting", "mining"));

    public final String noun;
    public final Map<String, Double> skillBias;
    public final List<String> routines;
    Archetype(String noun, Map<String, Double> skillBias, List<String> routines) { this.noun = noun; this.skillBias = skillBias; this.routines = routines; }

    public static final List<String> SKILLS = List.of("combat", "archery", "mining", "woodcutting", "farming", "building", "trading", "persuasion",
        "hunting", "fishing", "cooking", "exploration", "crafting", "stealth", "lore");
}
