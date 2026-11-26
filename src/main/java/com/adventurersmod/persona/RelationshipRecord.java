package com.adventurersmod.persona;

import java.util.*;

/** How one adventurer regards another being (player or adventurer). Values 0..1. */
public final class RelationshipRecord {
    public String name;                 // what the adventurer calls them (null if unknown)
    public boolean isPlayer;
    public double familiarity, trust = 0.4, affection = 0.4, respect = 0.5, fear, rivalry, hostility, obligation;
    public Set<String> labels = new LinkedHashSet<>(); // friend, rival, enemy, family, partner, mentor, leader, crewmate, neighbor
    public long firstMet, lastSeen;
    public int interactions;
    public Set<String> told = new HashSet<>();     // proposition ids the adventurer has told them
    public Set<String> heardFrom = new HashSet<>(); // proposition ids learned from them
    public int debt;                    // positive: they owe us, negative: we owe them (in emerald-equivalents)
    public boolean nameKnownToThem;     // whether we've introduced ourselves

    public double opinion() { return affection * 0.4 + trust * 0.3 + respect * 0.2 - hostility * 0.7 - rivalry * 0.2; }
    public void nudge(String what, double d) {
        switch (what) {
            case "trust" -> trust = c(trust + d); case "affection" -> affection = c(affection + d); case "respect" -> respect = c(respect + d);
            case "fear" -> fear = c(fear + d); case "rivalry" -> rivalry = c(rivalry + d); case "hostility" -> hostility = c(hostility + d);
            case "familiarity" -> familiarity = c(familiarity + d); case "obligation" -> obligation = c(obligation + d); default -> {}
        }
        if (affection > 0.7 && trust > 0.6) labels.add("friend");
        if (hostility > 0.7) labels.add("enemy");
        if (rivalry > 0.6) labels.add("rival");
    }
    static double c(double v) { return Math.max(0, Math.min(1, v)); }
}
