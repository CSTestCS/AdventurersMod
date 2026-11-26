package com.adventurersmod.dialogue.character;

import java.util.*;

/** Stable traits in [0,1]. Extensible: any trait name may be added by content packs. */
public final class Personality {
    public static final String OPENNESS = "openness", CONSCIENTIOUSNESS = "conscientiousness", EXTRAVERSION = "extraversion",
        AGREEABLENESS = "agreeableness", NEUROTICISM = "neuroticism", HONESTY = "honesty", BRAVERY = "bravery",
        GREED = "greed", HUMOR = "humor", CURIOSITY = "curiosity", PRIDE = "pride", PATIENCE = "patience", ALTRUISM = "altruism";
    public static final List<String> CORE = List.of(OPENNESS, CONSCIENTIOUSNESS, EXTRAVERSION, AGREEABLENESS, NEUROTICISM,
        HONESTY, BRAVERY, GREED, HUMOR, CURIOSITY, PRIDE, PATIENCE, ALTRUISM);

    private final Map<String, Double> traits = new LinkedHashMap<>();

    public Personality() { for (String t : CORE) traits.put(t, 0.5); }
    public Personality(Map<String, Double> m) { this(); m.forEach(this::set); }

    public double get(String t) { return traits.getOrDefault(t, 0.5); }
    public Personality set(String t, double v) { traits.put(t, clamp(v)); return this; }
    public Map<String, Double> asMap() { return Collections.unmodifiableMap(traits); }

    public static Personality random(Random r) {
        Personality p = new Personality();
        for (String t : CORE) p.set(t, clamp(0.5 + r.nextGaussian() * 0.22));
        return p;
    }
    static double clamp(double v) { return Math.max(0, Math.min(1, v)); }
}
