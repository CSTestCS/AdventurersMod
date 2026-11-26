package com.adventurersmod.dialogue.character;

import java.util.*;

/**
 * Recognizable manner of expression. Numeric dimensions in [0,1] plus a lexical seed that makes a
 * character stably prefer some alternatives over others, and optional tagged lexical preferences.
 */
public final class VoiceProfile {
    public double formality = 0.5, directness = 0.5, verbosity = 0.5, hedging = 0.4, crudeness = 0.2, eloquence = 0.5,
        exclamativeness = 0.4, contraction = 0.7;
    /** Stable per-character seed: biases choices so the same character keeps sounding like themself. */
    public long lexicalSeed;
    /** Lexical tags the character favours ("rustic", "nautical", "bookish", ...). Content packs define their meaning. */
    public final Set<String> favouredTags = new LinkedHashSet<>();
    public final Set<String> avoidedTags = new LinkedHashSet<>();
    /** Address term the character tends to use for strangers / friends ("friend", "traveler" ...) as lexicon keys. */
    public String strangerAddress = "addr.stranger", friendAddress = "addr.friend";

    public static VoiceProfile derive(Personality p, Random r) {
        VoiceProfile v = new VoiceProfile();
        v.formality = clamp(0.5 + (p.get(Personality.CONSCIENTIOUSNESS) - 0.5) * 0.6 - (p.get(Personality.EXTRAVERSION) - 0.5) * 0.3 + r.nextGaussian() * 0.15);
        v.directness = clamp(0.5 + (0.5 - p.get(Personality.AGREEABLENESS)) * 0.5 + (p.get(Personality.BRAVERY) - 0.5) * 0.4 + r.nextGaussian() * 0.12);
        v.verbosity = clamp(0.5 + (p.get(Personality.EXTRAVERSION) - 0.5) * 0.8 + r.nextGaussian() * 0.15);
        v.hedging = clamp(0.4 + (p.get(Personality.NEUROTICISM) - 0.5) * 0.6 - (p.get(Personality.PRIDE) - 0.5) * 0.4 + r.nextGaussian() * 0.1);
        v.crudeness = clamp(0.2 + (0.5 - p.get(Personality.AGREEABLENESS)) * 0.4 + (0.5 - p.get(Personality.CONSCIENTIOUSNESS)) * 0.3 + r.nextGaussian() * 0.1);
        v.eloquence = clamp(0.5 + (p.get(Personality.OPENNESS) - 0.5) * 0.7 + r.nextGaussian() * 0.15);
        v.exclamativeness = clamp(0.4 + (p.get(Personality.EXTRAVERSION) - 0.5) * 0.5 + (p.get(Personality.NEUROTICISM) - 0.5) * 0.3);
        v.contraction = clamp(0.8 - v.formality * 0.6);
        v.lexicalSeed = r.nextLong();
        return v;
    }
    static double clamp(double v) { return Math.max(0, Math.min(1, v)); }
}
