package com.adventurersmod.dialogue.character;

import java.util.*;

/**
 * Current emotional condition. Dimensional (valence/arousal/dominance) plus named emotion intensities.
 * Mood frames how facts are expressed; it never changes the facts themselves.
 */
public final class Mood {
    public static final String JOY = "joy", FEAR = "fear", ANGER = "anger", SADNESS = "sadness", SURPRISE = "surprise",
        DISGUST = "disgust", TRUST = "trust", ANTICIPATION = "anticipation", BOREDOM = "boredom", GRIEF = "grief";
    private final Map<String, Double> emotions = new LinkedHashMap<>();

    public double get(String e) { return emotions.getOrDefault(e, 0.0); }
    public Mood set(String e, double v) { emotions.put(e, Math.max(0, Math.min(1, v))); return this; }
    public Mood add(String e, double dv) { return set(e, get(e) + dv); }
    public Map<String, Double> asMap() { return Collections.unmodifiableMap(emotions); }

    public double valence() { return clamp01(0.5 + 0.5 * (get(JOY) + 0.5 * get(TRUST) - get(SADNESS) - get(FEAR) * 0.6 - get(ANGER) * 0.6 - get(GRIEF) - get(DISGUST) * 0.4)); }
    public double arousal() { return clamp01(0.3 + 0.7 * Math.max(Math.max(get(FEAR), get(ANGER)), Math.max(get(SURPRISE), get(JOY) * 0.7)) - get(BOREDOM) * 0.3 - get(SADNESS) * 0.2); }

    /** Name of the strongest emotion, or "neutral". */
    public String dominant() {
        String best = "neutral"; double bv = 0.25;
        for (var e : emotions.entrySet()) if (e.getValue() > bv) { bv = e.getValue(); best = e.getKey(); }
        return best;
    }
    /** Emotions drift back toward neutral over time. */
    public void decay(double rate) { emotions.replaceAll((k, v) -> Math.max(0, v - rate * (k.equals(GRIEF) ? 0.1 : 1))); }
    public Mood copy() { Mood m = new Mood(); m.emotions.putAll(emotions); return m; }
    static double clamp01(double v) { return Math.max(0, Math.min(1, v)); }
}
