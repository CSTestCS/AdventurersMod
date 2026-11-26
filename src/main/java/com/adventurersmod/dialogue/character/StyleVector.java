package com.adventurersmod.dialogue.character;

import java.util.*;

/**
 * One coordinated style vector computed per generation request from personality, mood, voice and
 * relationship. Every planning and realization choice is scored against this same vector, so the
 * output reads as one speaker rather than independently chosen fragments.
 */
public final class StyleVector {
    private final Map<String, Double> dims = new LinkedHashMap<>();

    public double get(String k) { return dims.getOrDefault(k, 0.5); }
    public boolean has(String k) { return dims.containsKey(k); }
    public void put(String k, double v) { dims.put(k, Math.max(0, Math.min(1, v))); }
    public Map<String, Double> asMap() { return Collections.unmodifiableMap(dims); }

    public static StyleVector compute(Personality p, Mood m, VoiceProfile v, Relationship r, double urgency) {
        StyleVector s = new StyleVector();
        double fear = m.get(Mood.FEAR), anger = m.get(Mood.ANGER), joy = m.get(Mood.JOY), sad = Math.max(m.get(Mood.SADNESS), m.get(Mood.GRIEF));
        double warmth = r.warmth();
        // Register is shifted by social distance and status, but bounded around the voice baseline (identity preserved).
        s.put("formality", v.formality + 0.25 * r.status - 0.15 * r.familiarity - 0.1 * anger);
        s.put("directness", v.directness + 0.25 * urgency + 0.2 * anger - 0.1 * fear * (1 - p.get(Personality.BRAVERY)) + 0.1 * r.familiarity);
        // Mood can make the talkative terse (urgency, fear) or the reserved expansive (joy).
        s.put("verbosity", v.verbosity - 0.45 * urgency - 0.2 * anger + 0.2 * joy * p.get(Personality.EXTRAVERSION) - 0.15 * sad + 0.1 * warmth);
        s.put("hedging", v.hedging + 0.25 * fear - 0.2 * anger - 0.15 * urgency);
        s.put("crudeness", v.crudeness + 0.3 * anger + 0.1 * r.familiarity - 0.15 * Math.max(0, r.status));
        s.put("eloquence", v.eloquence);
        s.put("warmth", warmth * 0.7 + p.get(Personality.AGREEABLENESS) * 0.3 - anger * 0.3);
        s.put("hostility", r.hostility * 0.7 + anger * 0.4 - warmth * 0.2);
        s.put("humor", p.get(Personality.HUMOR) * (1 - 0.8 * urgency) * (1 - 0.7 * fear) * (1 - 0.6 * sad) + 0.15 * r.familiarity);
        s.put("energy", m.arousal() * 0.7 + p.get(Personality.EXTRAVERSION) * 0.3);
        s.put("exclaim", v.exclamativeness * 0.5 + m.arousal() * 0.5);
        s.put("assertive", p.get(Personality.PRIDE) * 0.4 + p.get(Personality.BRAVERY) * 0.3 + (1 - p.get(Personality.AGREEABLENESS)) * 0.3 + anger * 0.2 - fear * 0.3);
        s.put("politeness", p.get(Personality.AGREEABLENESS) * 0.5 + v.formality * 0.3 + Math.max(0, r.status) * 0.3 - r.hostility * 0.4 - anger * 0.3);
        s.put("openness", p.get(Personality.HONESTY) * 0.4 + r.trust * 0.4 + p.get(Personality.EXTRAVERSION) * 0.2);
        s.put("fear", fear); s.put("anger", anger); s.put("joy", joy); s.put("sadness", sad); s.put("surprise", m.get(Mood.SURPRISE));
        s.put("curiosity", p.get(Personality.CURIOSITY)); s.put("urgency", urgency);
        s.put("contraction", v.contraction);
        s.put("familiarity", r.familiarity);
        return s;
    }

    /** Fit of a preference map (dim -> preferred value) to this vector, in [0,1]. Empty preference = 0.5 neutral... returns 0.6. */
    public double fit(Map<String, Double> prefs) {
        if (prefs == null || prefs.isEmpty()) return 0.6;
        double sum = 0;
        for (var e : prefs.entrySet()) sum += 1 - Math.abs(e.getValue() - get(e.getKey()));
        return sum / prefs.size();
    }
}
