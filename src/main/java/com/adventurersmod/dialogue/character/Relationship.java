package com.adventurersmod.dialogue.character;

import java.util.*;

/** Speaker's stance toward a listener. Values in [0,1] except where noted. */
public final class Relationship {
    public double familiarity, trust = 0.4, affection = 0.4, respect = 0.5, fear, rivalry, hostility, obligation;
    /** Status of the listener relative to the speaker in [-1,1]: positive = listener is higher status. */
    public double status;
    public final Set<String> labels = new LinkedHashSet<>(); // "friend","enemy","rival","family","partner","leader"... game supplied

    public boolean isStranger() { return familiarity < 0.15; }
    public double warmth() { return clamp(0.5 * affection + 0.3 * trust + 0.2 * familiarity - 0.6 * hostility); }
    public Relationship copy() {
        Relationship r = new Relationship();
        r.familiarity = familiarity; r.trust = trust; r.affection = affection; r.respect = respect; r.fear = fear; r.rivalry = rivalry;
        r.hostility = hostility; r.obligation = obligation; r.status = status; r.labels.addAll(labels); return r;
    }
    static double clamp(double v) { return Math.max(0, Math.min(1, v)); }
}
