package com.adventurersmod.dialogue.realize;

import com.adventurersmod.dialogue.content.*;
import com.adventurersmod.dialogue.engine.GenContext;
import com.adventurersmod.dialogue.semantic.*;
import java.util.*;
import java.util.regex.*;

/** Services the language pack and realizer share during one realization: lexical choice, recording, discourse state. */
public final class RealizerEnv {
    public final GenContext ctx;
    public final DiscourseState discourse;
    public final RealizedOutput out;
    public final LanguagePack lang;
    public List<String> currentLex = new ArrayList<>();
    private int depth;
    private boolean addressed;

    public RealizerEnv(GenContext ctx, DiscourseState d, RealizedOutput out, LanguagePack lang) {
        this.ctx = ctx; this.discourse = d; this.out = out; this.lang = lang;
    }

    public String speakerId() { return ctx.req.speaker.self == null ? "@speaker" : ctx.req.speaker.self.id; }
    public String listenerId() { return ctx.req.listenerId(); }
    public boolean isSpeaker(Referent r) { return r != null && (r.isSpeakerSelf() || r.id.equals(speakerId())); }
    public boolean isListener(Referent r) { return r != null && ctx.req.listener != null && ctx.req.listener.self != null && r.id.equals(ctx.req.listener.self.id); }

    /** Choose among lexical alternatives for a key, scored by guards, style, character bias and recent use. Null if none eligible. */
    public LexEntry chooseLex(String key) {
        List<LexEntry> alts = ctx.lib.lex(ctx.locale(), key);
        List<LexEntry> ok = new ArrayList<>(); List<Double> sc = new ArrayList<>();
        for (LexEntry e : alts) {
            if (!e.guards.test(ctx)) continue;
            if (e.tags.stream().anyMatch(ctx.req.speaker.voice.avoidedTags::contains)) continue;
            double s = ctx.style.fit(e.style) + Math.log(e.weight) * 0.2 + ctx.voiceBias(key + "=" + e.text);
            for (String t : e.tags) if (ctx.req.speaker.voice.favouredTags.contains(t)) s += 0.25;
            double rec = ctx.req.speaker.history.recency(r -> r.texts(), e.text, 6); // crude: whole-text match
            if (usedInThisOutput(e.text)) s -= 0.6;
            s -= rec * 0.1;
            ok.add(e); sc.add(s);
        }
        if (ok.isEmpty()) return null;
        double[] arr = sc.stream().mapToDouble(Double::doubleValue).toArray();
        LexEntry pick = ok.get(ctx.choose(arr, ctx.config.lexTemperature));
        currentLex.add(key + "=" + pick.text);
        return pick;
    }
    private final Set<String> usedLexText = new HashSet<>();
    private boolean usedInThisOutput(String t) { return usedLexText.contains(t); }

    public static String substLocals(String key, GenContext ctx) {
        StringBuilder sb = new StringBuilder(); int i = 0;
        while (i < key.length()) {
            char ch = key.charAt(i);
            if (ch == '$') {
                int j = i + 1; while (j < key.length() && (Character.isLetterOrDigit(key.charAt(j)) || key.charAt(j) == '_')) j++;
                Object v = ctx.local.get(key.substring(i + 1, j));
                sb.append(v == null ? "none" : String.valueOf(v).toLowerCase(Locale.ROOT)); i = j;
            } else { sb.append(ch); i++; }
        }
        return sb.toString();
    }

    private static final Pattern TOKEN = Pattern.compile("\\{([a-z_]+)(?::([^}]+))?}");

    /** Choose and fully expand a lexical key (recursively). Returns null if the key has no eligible entry. */
    public String lex(String key, Map<String, Object> roles) {
        if (key.indexOf('$') >= 0) key = substLocals(key, ctx);
        LexEntry e = chooseLex(key);
        if (e == null) return null;
        usedLexText.add(e.text);
        return expand(e.text, roles);
    }

    /** Expand {lex:..} {np:..} {addr} {name:self} {value:role} tokens in a text. */
    public String expand(String text, Map<String, Object> roles) {
        if (text.indexOf('{') < 0) return text;
        if (++depth > ctx.config.maxRecursion) { depth--; throw new RealizationFailure("recursion limit in lexical expansion"); }
        try {
            Matcher m = TOKEN.matcher(text); StringBuilder sb = new StringBuilder();
            while (m.find()) {
                String kind = m.group(1), arg = m.group(2), rep;
                switch (kind) {
                    case "lex" -> { rep = lex(arg, roles); if (rep == null) throw new RealizationFailure("no lexical entry for " + arg); }
                    case "np" -> {
                        Object o = roles == null ? null : roles.get(arg);
                        if (!(o instanceof Referent r)) throw new RealizationFailure("token np:" + arg + " has no referent");
                        LanguagePack.NpOpts no = new LanguagePack.NpOpts(); rep = lang.np(r, no, this);
                    }
                    case "subj" -> {
                        Object o = roles == null ? null : roles.get(arg);
                        if (!(o instanceof Referent r)) throw new RealizationFailure("token subj:" + arg + " has no referent");
                        LanguagePack.NpOpts no = new LanguagePack.NpOpts(); no.grammaticalCase = LanguagePack.NpOpts.Case.SUBJ; rep = lang.np(r, no, this);
                    }
                    case "addr" -> rep = address();
                    case "name" -> {
                        Referent r = "self".equals(arg) ? ctx.req.speaker.self : ctx.req.listener == null ? null : ctx.req.listener.self;
                        if (r == null || r.name == null) throw new RealizationFailure("no name for " + arg);
                        rep = r.name;
                        if ("listener".equals(arg)) discourse.listener.knownNames.add(r.id);
                    }
                    case "value" -> { Object o = roles == null ? null : roles.get(arg); if (o == null) throw new RealizationFailure("no value " + arg); rep = lang.value(o, this); }
                    default -> throw new RealizationFailure("unknown token " + kind);
                }
                m.appendReplacement(sb, Matcher.quoteReplacement(rep));
            }
            m.appendTail(sb);
            return sb.toString();
        } finally { depth--; }
    }

    /** Vocative address term chosen from the relationship: a name if familiar, otherwise a social address term. */
    public String address() {
        var li = ctx.req.listener;
        if (li == null) throw new RealizationFailure("no listener to address");
        if (out.components.stream().anyMatch(c -> c.lexChoices() != null && c.lexChoices().contains("@addr")) || addressed)
            throw new RealizationFailure("listener already addressed in this output");
        addressed = true; currentLex.add("@addr");
        var rel = li.relationship;
        if (li.self != null && li.self.name != null && rel.familiarity > 0.35 && ctx.rng.nextDouble() < 0.7) {
            discourse.listener.knownNames.add(li.self.id);
            return li.self.name;
        }
        String key = rel.hostility > 0.5 ? "addr.hostile" : rel.familiarity > 0.5 || rel.affection > 0.6 ? ctx.req.speaker.voice.friendAddress
            : ctx.req.speaker.voice.strangerAddress;
        String s = lex(key, Map.of());
        if (s == null) s = lex("addr.stranger", Map.of());
        if (s == null) throw new RealizationFailure("no address term");
        return s;
    }

    public void claim(String propId, Epistemic.Certainty claimed, Epistemic.Certainty actual) { out.claims.add(new RealizedOutput.Claim(propId, claimed, actual)); }
    public void cover(String id) { out.covered.add(id); }
}
