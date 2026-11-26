package com.adventurersmod.dialogue.engine;

import com.adventurersmod.dialogue.character.StyleVector;
import com.adventurersmod.dialogue.content.*;
import com.adventurersmod.dialogue.context.*;
import com.adventurersmod.dialogue.semantic.*;
import java.util.*;

/** Shared, read-only-ish context for one generation attempt: snapshot, style, rng, trace, guard resolution. */
public final class GenContext implements Guard.Resolver {
    public final DialogueRequest req;
    public final ContentLibrary lib;
    public final StyleVector style;
    public final Random rng;
    public final Trace trace;
    public final GoalDef goal;
    public final EngineConfig config;
    /** Per-node values exposed to guards while evaluating a specific node (conf, source, pred...). */
    public final Map<String, Object> local = new HashMap<>();

    public GenContext(DialogueRequest req, ContentLibrary lib, StyleVector style, Random rng, Trace trace, GoalDef goal, EngineConfig config) {
        this.req = req; this.lib = lib; this.style = style; this.rng = rng; this.trace = trace; this.goal = goal; this.config = config;
    }

    public String locale() { return req.constraints.locale; }

    @Override public Object resolve(String key) {
        if (local.containsKey(key)) return local.get(key);
        int dot = key.indexOf('.');
        String ns = dot < 0 ? key : key.substring(0, dot), k = dot < 0 ? "" : key.substring(dot + 1);
        var sp = req.speaker; var li = req.listener;
        switch (ns) {
            case "style": return style.get(k);
            case "mood": return k.equals("dominant") ? sp.mood.dominant() : k.equals("arousal") ? sp.mood.arousal() : k.equals("valence") ? sp.mood.valence() : sp.mood.get(k);
            case "trait": return sp.personality.get(k);
            case "voice": return switch (k) { case "formality" -> sp.voice.formality; case "directness" -> sp.voice.directness; case "verbosity" -> sp.voice.verbosity;
                case "hedging" -> sp.voice.hedging; case "crudeness" -> sp.voice.crudeness; case "eloquence" -> sp.voice.eloquence; default -> sp.voice.favouredTags.contains(k); };
            case "rel": {
                if (li == null) return null; var r = li.relationship;
                return switch (k) { case "familiarity" -> r.familiarity; case "trust" -> r.trust; case "affection" -> r.affection; case "respect" -> r.respect;
                    case "fear" -> r.fear; case "rivalry" -> r.rivalry; case "hostility" -> r.hostility; case "status" -> r.status; case "obligation" -> r.obligation;
                    case "warmth" -> r.warmth(); case "stranger" -> r.isStranger(); default -> r.labels.contains(k); };
            }
            case "listener": {
                if (li == null) return k.equals("present") ? false : null;
                return switch (k) { case "present" -> true; case "player" -> li.isPlayer; case "audience" -> li.audience;
                    case "named" -> li.self != null && li.self.name != null; case "kind" -> li.self == null ? null : li.self.kind.name(); default -> null; };
            }
            case "situation": return req.situation.contains(k) ? Boolean.TRUE : req.situationValues.get(k);
            case "speaker": return sp.attributes.containsKey(k) ? sp.attributes.get(k) : k.equals("named") ? sp.self != null && sp.self.name != null : null;
            case "concern": return sp.concerns.contains(k);
            case "channel": return req.constraints.channel.name();
            case "trigger": return req.trigger;
            case "goal": return goal == null ? null : goal.id;
            case "bound": return req.bindings.containsKey(k);
            case "flag": {
                if (k.equals("greeted_recently")) {
                    Long t = sp.history.lastGreeted.get(req.listenerId());
                    return t != null && req.now - t < config.greetingCooldown;
                }
                if (k.equals("responding")) return req.respondingTo != null;
                return req.situation.contains(k);
            }
            default: return null;
        }
    }

    /** Stable per-character bias for an option id: keeps a character's voice recognizable. */
    public double voiceBias(String optionId) {
        long h = req.speaker.voice.lexicalSeed * 31 + optionId.hashCode();
        h ^= (h >>> 33); h *= 0xff51afd7ed558ccdL; h ^= (h >>> 33);
        return ((h & 0xffff) / 65535.0 - 0.5) * 2 * config.voiceBiasStrength;
    }

    /** Bounded weighted choice (softmax over scores). Returns index. */
    public int choose(double[] scores, double temperature) {
        if (scores.length == 0) return -1;
        double max = Double.NEGATIVE_INFINITY; for (double s : scores) max = Math.max(max, s);
        double[] w = new double[scores.length]; double sum = 0;
        for (int i = 0; i < scores.length; i++) { w[i] = Math.exp((scores[i] - max) / Math.max(1e-4, temperature)); sum += w[i]; }
        double r = rng.nextDouble() * sum;
        for (int i = 0; i < w.length; i++) { r -= w[i]; if (r <= 0) return i; }
        return w.length - 1;
    }
}
