package com.adventurersmod.dialogue.realize;

import com.adventurersmod.dialogue.content.*;
import com.adventurersmod.dialogue.engine.GenContext;
import com.adventurersmod.dialogue.plan.*;
import com.adventurersmod.dialogue.semantic.*;
import java.util.*;

/**
 * Language-independent realization driver. For each planned move it selects an eligible construction
 * (hard filters, then style/novelty/voice scoring with bounded weighted choice) and recursively realizes
 * the construction's parts: lexical items (which may themselves contain recursive tokens), clauses and
 * noun phrases through the language pack, hedges/evidentials tied to the speaker's real certainty,
 * absorbed child moves (aggregation into one sentence), and sentence breaks.
 */
public final class Realizer {
    private final LanguagePack lang;
    public Realizer(LanguagePack lang) { this.lang = lang; }
    public LanguagePack language() { return lang; }

    public RealizedOutput realize(DiscoursePlan plan, GenContext ctx, Set<String> banned) {
        RealizedOutput out = new RealizedOutput();
        DiscourseState ds = new DiscourseState(ctx.req.listener == null ? null : ctx.req.listener.model);
        RealizerEnv env = new RealizerEnv(ctx, ds, out, lang);
        List<PlanNode> order = plan.linearize();
        Map<String, Integer> unitOf = new HashMap<>();
        for (int i = 0; i < plan.units.size(); i++) for (PlanNode n : subtree(plan.units.get(i))) unitOf.put(n.id, i);

        int currentUnit = -1; RealizedOutput.Utterance utt = null;
        PlanNode prev = null;
        for (int idx = 0; idx < order.size(); idx++) {
            PlanNode node = order.get(idx);
            if (out.consumedNodes.contains(node.id)) continue;
            int unit = unitOf.getOrDefault(node.id, 0);
            if (unit != currentUnit || utt == null) {
                utt = new RealizedOutput.Utterance(); out.utterances.add(utt); currentUnit = unit;
            }
            List<String> sentences;
            try {
                sentences = realizeNode(node, prev, order, idx, env, banned);
            } catch (RealizationFailure f) {
                if (node.required) throw new RealizationFailure("required move " + node.move + " failed: " + f.getMessage());
                ctx.trace.add("optional move %s dropped: %s", node.move, f.getMessage());
                out.problems.add("dropped optional " + node.move);
                continue;
            }
            if (sentences.isEmpty()) continue;
            utt.sentences.addAll(sentences);
            utt.moveIds.add(node.id); utt.moves.add(node.move);
            if (node.move.equals("react") && node.content instanceof String em) utt.emotion = em;
            else if (utt.emotion.equals("neutral")) {
                String dom = ctx.req.speaker.mood.dominant();
                if (!dom.equals("neutral")) utt.emotion = dom;
            }
            for (String s : sentences) if (s.contains("...")) utt.cues.add("pause");
            prev = node;
        }
        out.utterances.removeIf(u -> u.sentences.isEmpty());
        return out;
    }

    private static List<PlanNode> subtree(PlanNode n) { List<PlanNode> l = new ArrayList<>(); l.add(n); for (PlanNode c : n.children) l.addAll(subtree(c)); return l; }

    // ------------------------------------------------------------------ node realization
    private List<String> realizeNode(PlanNode node, PlanNode prev, List<PlanNode> order, int idx, RealizerEnv env, Set<String> banned) {
        GenContext ctx = env.ctx;
        setLocals(node, prev, idx, ctx);
        List<ConstructionDef> all = ctx.lib.constructionsFor(ctx.locale(), node.move);
        List<ConstructionDef> eligible = new ArrayList<>(); List<Double> scores = new ArrayList<>();
        for (ConstructionDef c : all) {
            if (banned.contains(c.id)) { ctx.trace.add("  %s banned by repair", c.id); continue; }
            String gf = c.guards.firstFailure(ctx);
            if (gf != null) { ctx.trace.add("  %s rejected: %s", c.id, gf); continue; }
            String rf = requiresFailure(c, node, env);
            if (rf != null) { ctx.trace.add("  %s rejected: requires %s", c.id, rf); continue; }
            if (!claimsAllowed(c, node)) { ctx.trace.add("  %s rejected: claims %s beyond speaker certainty", c.id, c.claims); continue; }
            double s = ctx.style.fit(c.style) + Math.log(Math.max(0.01, c.weight)) * 0.3 + ctx.voiceBias(c.id);
            double rec = ctx.req.speaker.history.recency(r -> r.constructionFamilies(), c.family, ctx.config.historyWindow);
            s -= rec * 0.3;
            if (env.out.families().contains(c.family)) s -= 0.8;
            eligible.add(c); scores.add(s);
        }
        while (!eligible.isEmpty()) {
            double[] arr = scores.stream().mapToDouble(Double::doubleValue).toArray();
            int pick = ctx.choose(arr, ctx.config.constructionTemperature);
            ConstructionDef c = eligible.get(pick);
            int claimsBefore = env.out.claims.size(), refsBefore = env.out.refs.size();
            Set<String> coveredBefore = new LinkedHashSet<>(env.out.covered), consumedBefore = new HashSet<>(env.out.consumedNodes);
            DiscourseSnapshot snap = DiscourseSnapshot.take(env.discourse);
            try {
                env.currentLex = new ArrayList<>();
                List<String> sentences = realizeParts(c, node, prev, env);
                // auto claims: an unmarked assertion claims certainty
                if (node.content instanceof Proposition p && isAssertive(node, ctx) && env.out.claims.size() == claimsBefore) {
                    Epistemic.Certainty actual = actualCertainty(p, ctx);
                    Epistemic.Certainty claimed = "auto".equals(c.claims) ? Epistemic.Certainty.SURE : Epistemic.Certainty.valueOf(c.claims);
                    if (claimed.ordinal() > actual.ordinal()) throw new RealizationFailure("unmarked assertion overstates certainty (" + actual + ")");
                    env.claim(p.id, claimed, actual);
                }
                if (c.coversContent) {
                    if (node.content instanceof Proposition cp) env.cover(cp.id);
                    else if (node.content instanceof Referent cr) env.cover("ref:" + cr.id);
                }
                env.out.components.add(new RealizedOutput.Component(node.id, node.move, c.id, c.family, env.currentLex));
                ctx.trace.add("  node %s realized with %s", node.move, c.id);
                return sentences;
            } catch (RealizationFailure f) {
                ctx.trace.add("  %s failed: %s", c.id, f.getMessage());
                while (env.out.claims.size() > claimsBefore) env.out.claims.remove(env.out.claims.size() - 1);
                while (env.out.refs.size() > refsBefore) env.out.refs.remove(env.out.refs.size() - 1);
                env.out.covered.clear(); env.out.covered.addAll(coveredBefore);
                env.out.consumedNodes.clear(); env.out.consumedNodes.addAll(consumedBefore);
                snap.restore(env.discourse);
                eligible.remove(pick); scores.remove(pick);
            }
        }
        throw new RealizationFailure("no construction can realize move " + node.move + " (" + all.size() + " candidates)");
    }

    private void setLocals(PlanNode node, PlanNode prev, int idx, GenContext ctx) {
        ctx.local.clear();
        ctx.local.put("first", idx == 0);
        ctx.local.put("prev", prev == null ? "none" : prev.move);
        ctx.local.put("rel", node.relation == null ? "none" : node.relation);
        ctx.local.put("pos", node.position);
        ctx.local.put("reminder", node.reminder);
        ctx.local.put("origin", node.origin);
        ctx.local.put("parent", node.parent == null ? "none" : node.parent.move);
        if (node.content instanceof Proposition p) {
            ctx.local.put("pred", p.predicate);
            ctx.local.put("neg", p.negated);
            ctx.local.put("tense", p.tense.name());
            Epistemic e = ctx.req.speaker.knowledge.get(p.id).map(en -> en.prop().epistemic).orElse(p.epistemic);
            ctx.local.put("conf", e == null ? 1.0 : e.confidence());
            ctx.local.put("certainty", e == null ? "SURE" : e.certainty().name());
            ctx.local.put("source", e == null ? "FIRSTHAND" : e.source().name());
            ctx.local.put("has_src", e != null && e.sourceName() != null);
            for (String t : p.tags) { ctx.local.put("tag." + t, true); if (t.startsWith("wh:")) ctx.local.put("wh", t.substring(3)); }
            Object st = p.arg("state"); if (st instanceof String s2) ctx.local.put("state", s2);
            Object val = p.arg("value"); if (val instanceof String s3) ctx.local.put("value", s3);
            for (var a : p.args.entrySet()) {
                ctx.local.put("arg." + a.getKey(), true);
                if (a.getValue() instanceof Referent r) {
                    ctx.local.put("kind." + a.getKey(), r.kind.name());
                    ctx.local.put("self." + a.getKey(), r.isSpeakerSelf() || (ctx.req.speaker.self != null && r.id.equals(ctx.req.speaker.self.id)));
                    ctx.local.put("listener." + a.getKey(), ctx.req.listener != null && ctx.req.listener.self != null && r.id.equals(ctx.req.listener.self.id));
                }
            }
        } else if (node.content instanceof Referent r) {
            ctx.local.put("kind", r.kind.name());
            ctx.local.put("named", r.name != null);
        } else if (node.content instanceof String s) {
            ctx.local.put("emotion", s);
            ctx.local.put("value", s);
        }
        ctx.local.put("content", node.content != null);
        ctx.local.put("move", node.move);
        Referent tp = topicOf(node.content, null);
        ctx.local.put("has_topic", tp != null);
        ctx.local.put("topic_kind", tp == null ? "none" : tp.kind.name());
        for (PlanNode c : node.children) ctx.local.put("has." + c.relation, true);
    }

    private String requiresFailure(ConstructionDef c, PlanNode node, RealizerEnv env) {
        for (String r : c.requires) {
            if (r.startsWith("rel:")) {
                String rel = r.substring(4); boolean ok = false;
                for (PlanNode ch : node.children) if (rel.equals(ch.relation) && !env.out.consumedNodes.contains(ch.id) && "after".equals(ch.position) && ch.content instanceof Proposition) ok = true;
                if (!ok) return r;
            } else if (r.equals("content") && node.content == null) return r;
            else if (r.equals("prop") && !(node.content instanceof Proposition)) return r;
            else if (r.equals("ref") && !(node.content instanceof Referent)) return r;
            else if (r.equals("listener") && env.ctx.req.listener == null) return r;
            else if (r.equals("named_listener") && (env.ctx.req.listener == null || env.ctx.req.listener.self == null || env.ctx.req.listener.self.name == null)) return r;
            else if (r.equals("named_self") && (env.ctx.req.speaker.self == null || env.ctx.req.speaker.self.name == null)) return r;
            else if (r.startsWith("arg:") && !(node.content instanceof Proposition p && p.args.containsKey(r.substring(4)))) return r;
        }
        return null;
    }

    private boolean claimsAllowed(ConstructionDef c, PlanNode node) {
        if ("auto".equals(c.claims) || !(node.content instanceof Proposition p)) return true;
        return true; // explicit claims validated after realization with actual knowledge
    }

    private boolean isAssertive(PlanNode node, GenContext ctx) {
        MoveDef md = ctx.lib.moves.get(node.move); return md != null && md.assertive;
    }
    private Epistemic.Certainty actualCertainty(Proposition p, GenContext ctx) {
        return ctx.req.speaker.knowledge.get(p.id).map(e -> e.prop().epistemic == null ? Epistemic.Certainty.SURE : e.prop().epistemic.certainty())
            .orElse(p.epistemic == null ? Epistemic.Certainty.SURE : p.epistemic.certainty());
    }

    // ------------------------------------------------------------------ parts
    private List<String> realizeParts(ConstructionDef c, PlanNode node, PlanNode prev, RealizerEnv env) {
        GenContext ctx = env.ctx;
        List<String> sentences = new ArrayList<>();
        List<String> chunks = new ArrayList<>();
        Map<String, Object> roles = roles(node, env);
        // A relation connective is only added when the construction doesn't open with its own lead-in or a question.
        boolean opensWithLead = !c.parts.isEmpty() && Set.of("lex", "marker", "text", "addr", "name").contains(c.parts.get(0).kind);
        boolean connectiveDone = c.tags.contains("connective") || opensWithLead || "question".equals(c.mood);
        String marker = relationMarker(node, prev, env, connectiveDone);
        if (marker != null) chunks.add(marker);
        for (ConstructionDef.Part part : c.parts) {
            if (part.optional > 0 && !include(part, ctx)) continue;
            String piece;
            try {
                piece = realizePart(part, node, roles, env, c);
            } catch (RealizationFailure f) {
                if (part.optional > 0) { ctx.trace.add("    optional part %s skipped: %s", part.kind, f.getMessage()); continue; }
                throw f;
            }
            if (piece == null) {
                if (part.kind.equals("break")) {
                    if (!chunks.isEmpty()) { sentences.add(lang.finishSentence(lang.join(chunks), part.opt("mood", c.mood), env)); env.discourse.sentenceIndex++; }
                    chunks.clear();
                    continue;
                }
                if (part.optional > 0) continue;
                throw new RealizationFailure("required part " + part.kind + ":" + part.value + " produced nothing");
            }
            if (!piece.isEmpty()) chunks.add(piece);
        }
        if (!chunks.isEmpty()) { sentences.add(lang.finishSentence(lang.join(chunks), c.mood, env)); env.discourse.sentenceIndex++; }
        return sentences;
    }

    private boolean include(ConstructionDef.Part part, GenContext ctx) {
        double p = part.optional * (0.5 + ctx.style.fit(part.optStyle));
        return ctx.rng.nextDouble() < Math.min(0.95, p);
    }

    /** The most salient non-participant referent of some content (what a topic-introducing move talks about). */
    static Referent topicOf(Object content, RealizerEnv env) {
        if (content instanceof Referent r) return r;
        if (content instanceof Proposition p) {
            for (String pref : List.of("place", "theme", "destination", "patient", "agent", "other")) {
                if (p.arg(pref) instanceof Referent r && !participant(r, env)) return r;
            }
            for (Referent r : p.referents()) if (!participant(r, env)) return r;
        }
        return null;
    }

    private static boolean participant(Referent r, RealizerEnv env) {
        if (r.isSpeakerSelf()) return true;
        return env != null && (env.isSpeaker(r) || env.isListener(r));
    }

    private Map<String, Object> roles(PlanNode node, RealizerEnv env) {
        Map<String, Object> m = new HashMap<>();
        if (node.content instanceof Proposition p) m.putAll(p.args);
        Referent topic = topicOf(node.content, env); if (topic != null) m.put("topic", topic);
        if (node.content != null) m.put("content", node.content);
        if (env.ctx.req.speaker.self != null) m.put("self", env.ctx.req.speaker.self);
        if (env.ctx.req.listener != null && env.ctx.req.listener.self != null) m.put("listener", env.ctx.req.listener.self);
        if (node.parent != null && node.parent.content != null) m.put("parent", node.parent.content);
        Proposition p = node.content instanceof Proposition pp ? pp : null;
        if (p != null) {
            Epistemic e = env.ctx.req.speaker.knowledge.get(p.id).map(en -> en.prop().epistemic).orElse(p.epistemic);
            if (e != null && e.sourceName() != null) m.put("src", e.sourceName());
        }
        return m;
    }

    private Object resolvePath(String path, PlanNode node, RealizerEnv env) {
        Object base; String rest;
        if (path.startsWith("@self")) { base = env.ctx.req.speaker.self; rest = path.substring(5); }
        else if (path.startsWith("@listener")) { base = env.ctx.req.listener == null ? null : env.ctx.req.listener.self; rest = path.substring(9); }
        else if (path.startsWith("parent")) { base = node.parent == null ? null : node.parent.content; rest = path.substring(6); }
        else if (path.startsWith("content")) { base = node.content; rest = path.substring(7); }
        else if (path.equals("topic")) { return topicOf(node.content, env); }
        else { base = node.content; rest = "." + path; }
        for (String seg : rest.split("\\.")) {
            if (seg.isEmpty()) continue;
            if (base instanceof Proposition p) base = p.arg(seg); else return null;
        }
        return base;
    }

    private String realizePart(ConstructionDef.Part part, PlanNode node, Map<String, Object> roles, RealizerEnv env, ConstructionDef c) {
        GenContext ctx = env.ctx;
        switch (part.kind) {
            case "text": return env.expand(part.value, roles);
            case "lex": return env.lex(subst(part.value, ctx), roles);
            case "marker": return env.lex("marker." + subst(part.value, ctx), roles);
            case "addr": { String a = env.address(); String sep = part.opt("sep", null); return sep == null ? a : sep + " " + a; }
            case "name": {
                Object o = resolvePath(part.value.isEmpty() ? "@self" : part.value, node, env);
                if (o instanceof Referent r && r.name != null) { env.discourse.mention(r, true); return r.name; }
                throw new RealizationFailure("no name at " + part.value);
            }
            case "break": return null;
            case "np": {
                Object o = resolvePath(part.value, node, env);
                if (!(o instanceof Referent r)) throw new RealizationFailure("np path " + part.value + " is not a referent");
                LanguagePack.NpOpts no = new LanguagePack.NpOpts();
                String cs = part.opt("case", "obj");
                no.grammaticalCase = cs.equals("subj") ? LanguagePack.NpOpts.Case.SUBJ : cs.equals("poss") ? LanguagePack.NpOpts.Case.POSS : LanguagePack.NpOpts.Case.OBJ;
                no.mode = part.opt("mode", "auto");
                String s = lang.np(r, no, env);
                env.cover("ref:" + r.id);
                return s;
            }
            case "clause": {
                Object o = resolvePath(part.value, node, env);
                if (!(o instanceof Proposition p)) throw new RealizationFailure("clause path " + part.value + " is not a proposition");
                return lang.clause(p, clauseOpts(part, env, roles), env);
            }
            case "hedge": {
                if (!(node.content instanceof Proposition p)) throw new RealizationFailure("hedge without proposition");
                Epistemic.Certainty cert = actualCertainty(p, ctx);
                String key = part.value.isEmpty() || part.value.equals("auto") ? "hedge." + cert.name().toLowerCase(Locale.ROOT) : part.value;
                if (cert == Epistemic.Certainty.SURE && part.optional > 0) return "";
                LexEntry e = env.chooseLex(key);
                if (e == null) throw new RealizationFailure("no hedge " + key);
                Epistemic.Certainty claimed = e.claims != null ? Epistemic.Certainty.valueOf(e.claims) : cert;
                if (claimed.ordinal() > cert.ordinal()) throw new RealizationFailure("hedge overstates certainty");
                env.claim(p.id, claimed, cert);
                return env.expand(e.text, roles);
            }
            case "evidential": {
                if (!(node.content instanceof Proposition p)) throw new RealizationFailure("evidential without proposition");
                Epistemic e = ctx.req.speaker.knowledge.get(p.id).map(en -> en.prop().epistemic).orElse(p.epistemic);
                Epistemic.Source src = e == null ? Epistemic.Source.FIRSTHAND : e.source();
                Epistemic.Certainty cert = actualCertainty(p, ctx);
                LexEntry le = env.chooseLex("evid." + src.name().toLowerCase(Locale.ROOT));
                if (le == null) throw new RealizationFailure("no evidential for " + src);
                Epistemic.Certainty claimed = le.claims != null ? Epistemic.Certainty.valueOf(le.claims) : cert;
                if (claimed.ordinal() > cert.ordinal()) throw new RealizationFailure("evidential overstates certainty");
                env.claim(p.id, claimed, cert);
                return env.expand(le.text, roles);
            }
            case "absorb": {
                String rel = part.value;
                PlanNode child = null;
                for (PlanNode ch : node.children) if (rel.equals(ch.relation) && "after".equals(ch.position) && !env.out.consumedNodes.contains(ch.id) && ch.content instanceof Proposition) { child = ch; break; }
                if (child == null) throw new RealizationFailure("no " + rel + " child to absorb");
                String join = env.lex(part.opt("join", "join." + rel), roles);
                if (join == null) throw new RealizationFailure("no join for " + rel);
                LanguagePack.ClauseOpts co = clauseOpts(part, env, roles);
                Proposition cp = (Proposition) child.content;
                // Epistemic honesty for the absorbed child: an uncertain child gets a hedge inside the clause.
                Epistemic.Certainty cert = actualCertainty(cp, ctx);
                String hedge = "";
                if (cert.ordinal() < Epistemic.Certainty.SURE.ordinal() && isAssertive(child, ctx)) {
                    LexEntry h = env.chooseLex("hedge.inline." + cert.name().toLowerCase(Locale.ROOT));
                    if (h == null) throw new RealizationFailure("cannot hedge absorbed child");
                    hedge = env.expand(h.text, roles) + " ";
                    env.claim(cp.id, h.claims != null ? Epistemic.Certainty.valueOf(h.claims) : cert, cert);
                } else if (isAssertive(child, ctx)) env.claim(cp.id, Epistemic.Certainty.SURE, cert);
                String clause = lang.clause(cp, co, env);
                env.out.consumedNodes.add(child.id);
                env.out.components.add(new RealizedOutput.Component(child.id, child.move, c.id + "#absorb", c.family + "#absorb", List.of()));
                return join + " " + hedge + clause;
            }
            default: throw new RealizationFailure("unknown part kind " + part.kind);
        }
    }

    private LanguagePack.ClauseOpts clauseOpts(ConstructionDef.Part part, RealizerEnv env, Map<String, Object> roles) {
        LanguagePack.ClauseOpts co = new LanguagePack.ClauseOpts();
        String form = part.opt("form", "decl");
        co.form = switch (form) {
            case "ynq" -> LanguagePack.Form.YNQ; case "whq" -> LanguagePack.Form.WHQ; case "imp" -> LanguagePack.Form.IMP;
            case "inf" -> LanguagePack.Form.INF; case "bare_inf" -> LanguagePack.Form.BARE_INF; case "that" -> LanguagePack.Form.THAT; case "ger" -> LanguagePack.Form.GER;
            case "bare" -> LanguagePack.Form.BARE; case "let" -> LanguagePack.Form.IMP; default -> LanguagePack.Form.DECL;
        };
        co.inclusiveWe = form.equals("let");
        co.modal = part.opt("modal", null);
        String t = part.opt("tense", null); if (t != null) co.tense = Proposition.Tense.valueOf(t.toUpperCase(Locale.ROOT));
        String a = part.opt("aspect", null); if (a != null) co.aspect = Proposition.Aspect.valueOf(a.toUpperCase(Locale.ROOT));
        co.negate = Boolean.parseBoolean(part.opt("negate", "false"));
        co.whRole = part.opt("wh", null);
        if (co.whRole != null) co.whRole = subst(co.whRole, env.ctx);
        co.subjectOverride = part.opt("subject", null);
        String adv = part.opt("adv", null); if (adv != null) co.adverb = env.lex(adv, roles);
        String tail = part.opt("tail", null); if (tail != null) co.tail = env.lex(tail, roles);
        co.dropOptionalComps = Boolean.parseBoolean(part.opt("brief", "false"));
        return co;
    }

    private static String subst(String key, GenContext ctx) {
        if (key.indexOf('$') < 0) return key;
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

    /** Connective for a node's rhetorical relation when it is realized as its own sentence. */
    private String relationMarker(PlanNode node, PlanNode prev, RealizerEnv env, boolean constructionHasConnective) {
        if (constructionHasConnective) return null;
        GenContext ctx = env.ctx;
        // child after its parent (or after a sibling under the same parent)
        if (node.relation != null && node.parent != null && "after".equals(node.position) && prev != null) {
            String key = "rel." + node.relation;
            boolean mandatory = Set.of("contrast", "concession", "consequence").contains(node.relation);
            if (mandatory || ctx.rng.nextDouble() < 0.55 + 0.3 * ctx.style.get("eloquence")) return env.lex(key, Map.of());
        }
        // parent after a fronted child: "So", "That's why"
        if (prev != null && prev.parent == node && "before".equals(prev.position) && prev.relation != null) {
            String s = env.lex("rel." + prev.relation + ".fronted", Map.of());
            if (s != null) return s;
        }
        return null;
    }

    /** Captures discourse state so a failed construction attempt can be rolled back. */
    private record DiscourseSnapshot(Set<String> known, Set<String> names, Map<String, Integer> counts, Map<String, Integer> last, int sentence) {
        static DiscourseSnapshot take(DiscourseState d) {
            return new DiscourseSnapshot(new HashSet<>(d.listener.knownReferents), new HashSet<>(d.listener.knownNames),
                new HashMap<>(d.mentionCount), new HashMap<>(d.lastMentionSentence), d.sentenceIndex);
        }
        void restore(DiscourseState d) {
            d.listener.knownReferents.clear(); d.listener.knownReferents.addAll(known);
            d.listener.knownNames.clear(); d.listener.knownNames.addAll(names);
            d.mentionCount.clear(); d.mentionCount.putAll(counts);
            d.lastMentionSentence.clear(); d.lastMentionSentence.putAll(last);
            d.sentenceIndex = sentence;
        }
    }
}
