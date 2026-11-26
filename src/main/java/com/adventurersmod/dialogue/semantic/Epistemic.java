package com.adventurersmod.dialogue.semantic;

/** How (and how well) a speaker knows a proposition. */
public record Epistemic(Source source, double confidence, String sourceName, long acquiredAt) {
    public enum Source { FIRSTHAND, REPORTED, INFERRED, ASSUMED, CULTURAL }

    public static final Epistemic CERTAIN = new Epistemic(Source.FIRSTHAND, 1.0, null, 0);

    public static Epistemic firsthand(double c) { return new Epistemic(Source.FIRSTHAND, c, null, 0); }
    public static Epistemic reported(double c, String who) { return new Epistemic(Source.REPORTED, c, who, 0); }
    public static Epistemic inferred(double c) { return new Epistemic(Source.INFERRED, c, null, 0); }

    /** Bucketed certainty, used by constructions so a marker can never claim more than is known. */
    public Certainty certainty() { return Certainty.of(confidence); }

    public enum Certainty {
        DOUBT(0.0), SUSPECT(0.35), LIKELY(0.6), SURE(0.85);
        public final double floor;
        Certainty(double f) { floor = f; }
        public static Certainty of(double c) {
            if (c >= SURE.floor) return SURE; if (c >= LIKELY.floor) return LIKELY; if (c >= SUSPECT.floor) return SUSPECT; return DOUBT;
        }
    }
}
