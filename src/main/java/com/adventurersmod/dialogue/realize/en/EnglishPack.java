package com.adventurersmod.dialogue.realize.en;

import com.adventurersmod.dialogue.content.*;
import com.adventurersmod.dialogue.realize.*;
import com.adventurersmod.dialogue.realize.en.EnglishMorphology.Agr;
import com.adventurersmod.dialogue.semantic.*;
import java.util.*;

/**
 * English grammar for the recursive realizer: predicate frames become clauses through subject/verb-group/
 * complement composition with agreement, tense, aspect, modality, negation, inversion and contraction;
 * referents become context-appropriate referring expressions (pronoun, name, definite, indefinite, possessive).
 */
public final class EnglishPack implements LanguagePack {
    private final ContentLibrary lib;
    private final EnglishMorphology morph;

    public EnglishPack(ContentLibrary lib) {
        this.lib = lib;
        this.morph = new EnglishMorphology(lib.morphology.get("en_us"));
    }
    @Override public String locale() { return "en_us"; }
    private static final Referent DUMMY_IT = Referent.of("@it", Referent.Kind.ABSTRACT).pronoun("it").attr("dummy", "true").build();
    public EnglishMorphology morphology() { return morph; }

    // ======================================================================= clauses
    private record VerbGroup(String first, List<String> rest, boolean firstIsAux) {}

    @Override
    public String clause(Proposition p, ClauseOpts o, RealizerEnv env) {
        List<PredicateFrame> frames = selectFrames(p, o, env);
        if (frames.isEmpty()) throw new RealizationFailure("no en_us frame can express predicate " + p.predicate + " with roles " + p.args.keySet());
        RealizationFailure last = null;
        for (PredicateFrame f : frames) {
            try { return clauseWithFrame(p, f, o, env); }
            catch (RealizationFailure e) { last = e; }
        }
        throw last;
    }

    private List<PredicateFrame> selectFrames(Proposition p, ClauseOpts o, RealizerEnv env) {
        List<PredicateFrame> all = lib.frames(locale(), p.predicate);
        List<PredicateFrame> ok = new ArrayList<>(); List<Double> sc = new ArrayList<>();
        for (PredicateFrame f : all) {
            boolean fits = true;
            for (String r : f.requiredRoles()) if (!p.args.containsKey(r)) { fits = false; break; }
            if (!fits) continue;
            for (var t : f.types.entrySet()) {
                Object v = p.args.get(t.getKey()); if (v == null) continue;
                boolean wantProp = t.getValue().startsWith("prop");
                if (wantProp != (v instanceof Proposition)) { fits = false; break; }
            }
            if (!fits || !f.guards.test(env.ctx)) continue;
            // The frame's subject must be imperative-compatible for IMP.
            if (o.form == Form.IMP && f.exist != null) continue;
            // Prefer frames that express more of what the proposition says (don't silently drop known roles).
            int expressed = 0;
            for (String role : p.args.keySet()) if (role.equals(f.subj) || role.equals(f.obj) || role.equals(f.iobj) || role.equals(f.xcomp) || role.equals(f.exist)
                || f.comps.stream().anyMatch(c -> c.role().equals(role)) || f.adj.contains("role:" + role)) expressed++;
            double coverage = p.args.isEmpty() ? 1 : (double) expressed / p.args.size();
            ok.add(f); sc.add(env.ctx.style.fit(f.style) + env.ctx.voiceBias(f.id) + env.ctx.rng.nextDouble() * 0.15 + coverage * 0.5);
        }
        // order by score, best first (still deterministic under seed)
        Integer[] idx = new Integer[ok.size()]; for (int i = 0; i < idx.length; i++) idx[i] = i;
        Arrays.sort(idx, (a, b) -> Double.compare(sc.get(b), sc.get(a)));
        List<PredicateFrame> out = new ArrayList<>(); for (int i : idx) out.add(ok.get(i));
        return out;
    }

    private String clauseWithFrame(Proposition p, PredicateFrame f, ClauseOpts o, RealizerEnv env) {
        Proposition.Tense tense = o.tense != null ? o.tense : p.tense;
        Proposition.Aspect aspect = o.aspect != null ? o.aspect : p.aspect;
        if (o.aspect == null && p.aspect == Proposition.Aspect.SIMPLE && f.aspect != null) aspect = Proposition.Aspect.valueOf(f.aspect.toUpperCase(Locale.ROOT));
        boolean neg = p.negated ^ o.negate;
        String modal = o.modal;
        if (tense == Proposition.Tense.FUTURE && modal == null) modal = "will";

        // ---- subject
        Referent subj = null; String subjText; Agr agr;
        boolean existential = f.exist != null;
        Referent existRef = existential ? asRef(p.arg(f.exist), f.exist) : null;
        if (existential) {
            subjText = "there";
            agr = existRef != null && (existRef.plural || (existRef.count != null && existRef.count != 1)) ? Agr.P3 : Agr.S3;
        } else {
            String sr = o.subjectOverride != null ? o.subjectOverride : f.subj;
            if (sr == null) throw new RealizationFailure("frame without subject");
            if (sr.equals("@it")) subj = DUMMY_IT;
            else if (sr.equals("@listener")) subj = env.ctx.req.listener == null ? null : env.ctx.req.listener.self;
            else if (sr.equals("@self")) subj = env.ctx.req.speaker.self;
            else subj = asRef(p.arg(sr), sr);
            if (subj == null) throw new RealizationFailure("missing subject role " + sr);
            agr = agreement(subj, env);
            subjText = null; // realized later (pronoun choice depends on order)
        }
        boolean whOnSubject = o.form == Form.WHQ && o.whRole != null && (o.whRole.equals(f.subj) || o.whRole.equals(f.exist));
        if (whOnSubject) agr = Agr.S3;

        // ---- predicate head
        String lemma; String adjText = null;
        if (!f.adj.isEmpty()) {
            lemma = f.verb != null ? f.verb : "be";
            String a = pick(f.adj, f.id + ":adj", env);
            if (a.startsWith("lex:")) adjText = requireLex(a.substring(4), p, env);
            else if (a.startsWith("role:")) {
                Object v = p.arg(a.substring(5));
                if (v == null) throw new RealizationFailure("adjective role " + a + " missing");
                String lx = env.lex("state." + v, p.args);
                adjText = lx != null ? lx : String.valueOf(v).replace('_', ' ');
            } else adjText = a;
        } else if (existential) lemma = "be";
        else {
            lemma = f.verb;
            if (lemma == null) throw new RealizationFailure("frame without verb");
            if (lemma.startsWith("lex:")) lemma = requireLex(lemma.substring(4), p, env);
        }
        if (o.form == Form.IMP) { tense = Proposition.Tense.PRESENT; modal = null; }

        // ---- complements (realized after the subject so reference order follows surface order)
        List<java.util.function.Supplier<String>> tailBuilders = new ArrayList<>();
        Set<String> skip = new HashSet<>();
        if (o.whRole != null) skip.add(o.whRole);
        if (f.particle != null) tailBuilders.add(() -> f.particle);
        if (f.iobj != null && !skip.contains(f.iobj)) tailBuilders.add(() -> roleNp(p, f.iobj, env));
        if (adjText != null) { String at = adjText; tailBuilders.add(() -> at); }
        if (f.obj != null && !skip.contains(f.obj)) {
            String objType = f.types.getOrDefault(f.obj, "ref");
            tailBuilders.add(() -> objectPhrase(p, f.obj, objType, env));
        }
        if (existential && !skip.contains(f.exist)) { Referent er = existRef; tailBuilders.add(() -> np(er, objCase(), env)); }
        Referent subjFinal = subj;
        if (f.xcomp != null) tailBuilders.add(() -> {
            Proposition x = p.prop(f.xcomp);
            if (x == null) throw new RealizationFailure("xcomp role " + f.xcomp + " is not a proposition");
            return infinitival(x, subjFinal, env);
        });
        for (PredicateFrame.Comp c : f.comps) {
            if (skip.contains(c.role()) || !p.args.containsKey(c.role())) {
                if (!c.optional() && !skip.contains(c.role())) throw new RealizationFailure("missing comp " + c.role());
                continue;
            }
            if (o.dropOptionalComps && c.optional()) continue;
            tailBuilders.add(() -> compPhrase(p, c, f, env));
        }
        for (String extra : List.of("time", "manner", "frequency", "duration")) {
            Object v = p.arg(extra);
            if (v instanceof String s && !skip.contains(extra)) tailBuilders.add(() -> { String t = env.lex(extra + "." + s, p.args); return t != null ? t : s.replace('_', ' '); });
        }
        if (o.tail != null) tailBuilders.add(() -> o.tail);

        VerbGroup vg = verbGroup(lemma, agr, tense, aspect, modal, neg, o.form, env);
        List<String> out = new ArrayList<>();
        String adverb = o.adverb;

        switch (o.form) {
            case DECL, THAT, BARE -> {
                if (o.form == Form.THAT && env.ctx.style.get("formality") > 0.35) out.add("that");
                String st = subjText != null ? subjText : np(subj, subjCase(), env);
                appendFinite(out, st, vg, adverb, env, subj);
                for (var b : tailBuilders) addNonEmpty(out, b.get());
            }
            case YNQ, EXIST_Q -> {
                VerbGroup q = vg.firstIsAux ? vg : verbGroup(lemma, agr, tense, aspect, modal, neg, Form.YNQ, env);
                String st = subjText != null ? subjText : np(subj, subjCase(), env);
                String first = q.first;
                boolean contractNeg = neg && contract(env);
                if (neg && contractNeg) first = negContract(first);
                out.add(first); out.add(st);
                if (neg && !contractNeg) out.add("not");
                if (adverb != null) out.add(adverb);
                out.addAll(q.rest);
                for (var b : tailBuilders) addNonEmpty(out, b.get());
            }
            case WHQ -> {
                String wh = whWord(p, o.whRole, f, env);
                out.add(wh);
                if (whOnSubject) {
                    if (existential) { out.add(morph.be(tense == Proposition.Tense.PAST, Agr.S3)); }
                    else {
                        VerbGroup s3 = verbGroup(lemma, Agr.S3, tense, aspect, modal, neg, Form.DECL, env);
                        if (s3.first != null) out.add(neg && contract(env) ? negContract(s3.first) : s3.first);
                        if (neg && !contract(env) && s3.first != null) out.add("not");
                        out.addAll(s3.rest);
                    }
                } else {
                    VerbGroup q = verbGroup(lemma, agr, tense, aspect, modal, neg, Form.YNQ, env);
                    String st = subjText != null ? subjText : np(subj, subjCase(), env);
                    String first = neg && contract(env) ? negContract(q.first) : q.first;
                    out.add(first); out.add(st);
                    if (neg && !contract(env)) out.add("not");
                    out.addAll(q.rest);
                }
                for (var b : tailBuilders) addNonEmpty(out, b.get());
                String strand = strandedPrep(o.whRole, f);
                if (strand != null) out.add(strand);
            }
            case IMP -> {
                if (o.inclusiveWe) { out.add(neg ? "let's not" : "let's"); out.add(lemma); }
                else {
                    if (subj != null && !env.isListener(subj) && !"@listener".equals(o.subjectOverride))
                        throw new RealizationFailure("imperative needs the listener as subject");
                    if (neg) out.add(contract(env) ? "don't" : "do not");
                    if (adverb != null) out.add(adverb);
                    out.add(lemma);
                }
                for (var b : tailBuilders) addNonEmpty(out, b.get());
            }
            case INF, BARE_INF -> {
                if (neg) out.add("not");
                if (o.form == Form.INF) out.add("to");
                if (aspect == Proposition.Aspect.PERFECT) { out.add("have"); out.add(morph.participle(lemma)); } else out.add(lemma);
                for (var b : tailBuilders) addNonEmpty(out, b.get());
            }
            case GER -> {
                if (neg) out.add("not");
                out.add(morph.gerund(lemma));
                for (var b : tailBuilders) addNonEmpty(out, b.get());
            }
        }
        env.cover(p.id);
        return join(out);
    }

    private void appendFinite(List<String> out, String st, VerbGroup vg, String adverb, RealizerEnv env, Referent subj) {
        boolean pron = isPronoun(st);
        if (vg.first == null) { out.add(st); if (adverb != null) out.add(adverb); out.addAll(vg.rest); return; }
        String first = vg.first; boolean negNext = !vg.rest.isEmpty() && vg.rest.get(0).equals("not");
        List<String> rest = new ArrayList<>(vg.rest);
        if (negNext && contract(env)) {
            rest.remove(0);
            if (first.equals("am")) { out.add(subjContract(st, "am")); out.add("not"); }
            else if (pron && (first.equals("is") || first.equals("are")) && env.ctx.rng.nextDouble() < 0.4) { out.add(subjContract(st, first)); out.add("not"); }
            else { out.add(st); out.add(negContract(first)); }
        } else if (pron && contract(env) && contractible(st, first, rest)) {
            out.add(subjContract(st, first));
        } else { out.add(st); out.add(first); }
        if (adverb != null) out.add(adverb);
        out.addAll(rest);
    }

    private static boolean contractible(String subj, String aux, List<String> rest) {
        String s = subj.toLowerCase(Locale.ROOT);
        switch (aux) {
            case "am": return s.equals("i");
            case "is": return Set.of("he", "she", "it", "there", "that", "what", "who", "where").contains(s);
            case "are": return Set.of("you", "we", "they").contains(s);
            case "will": return Set.of("i", "you", "we", "they", "he", "she", "it").contains(s);
            case "have": case "has": return !rest.isEmpty() && !rest.get(0).equals("not") && Set.of("i", "you", "we", "they", "he", "she", "it").contains(s) && rest.get(0).matches("[a-z]+(ed|en|wn|ne|ht|ld|ft|pt|nt|ck|un|ung|ade|aid|ost|ound|ept|eard|ard|een|old|ot|it|uck|ought|ew)$");
            default: return false;
        }
    }
    private static String subjContract(String subj, String aux) {
        String suffix = switch (aux) { case "am" -> "'m"; case "is", "has" -> "'s"; case "are" -> "'re"; case "will" -> "'ll"; case "have" -> "'ve"; default -> " " + aux; };
        return subj + suffix;
    }
    private static String negContract(String aux) {
        return switch (aux) {
            case "will" -> "won't"; case "can" -> "can't"; case "shall" -> "shan't"; case "am" -> "am not";
            case "do", "does", "did", "is", "are", "was", "were", "have", "has", "had", "should", "would", "could", "must", "might", "need" -> aux + "n't";
            default -> aux + " not";
        };
    }
    private boolean contract(RealizerEnv env) { return env.ctx.style.get("contraction") > 0.45; }
    private static boolean isPronoun(String s) { return Set.of("I", "you", "he", "she", "it", "we", "they", "there", "that").contains(s); }

    private VerbGroup verbGroup(String lemma, Agr agr, Proposition.Tense tense, Proposition.Aspect aspect, String modal, boolean neg, Form form, RealizerEnv env) {
        boolean past = tense == Proposition.Tense.PAST;
        boolean question = form == Form.YNQ || form == Form.WHQ || form == Form.EXIST_Q;
        List<String> rest = new ArrayList<>();
        if (modal != null) {
            String m = modal;
            if (past && m.equals("can")) m = "could"; else if (past && m.equals("will")) m = "would";
            if (neg && !question) rest.add("not");
            if (aspect == Proposition.Aspect.PERFECT) { rest.add("have"); rest.add(morph.participle(lemma)); }
            else if (aspect == Proposition.Aspect.PROGRESSIVE) { rest.add("be"); rest.add(morph.gerund(lemma)); }
            else rest.add(lemma);
            return new VerbGroup(m, rest, true);
        }
        if (aspect == Proposition.Aspect.PERFECT) {
            if (neg && !question) rest.add("not");
            rest.add(morph.participle(lemma));
            return new VerbGroup(morph.have(past, agr), rest, true);
        }
        if (aspect == Proposition.Aspect.PROGRESSIVE) {
            if (neg && !question) rest.add("not");
            rest.add(morph.gerund(lemma));
            return new VerbGroup(morph.be(past, agr), rest, true);
        }
        String[] parts = lemma.split(" ", 2);
        String tailWords = parts.length > 1 ? parts[1] : null;
        if (parts[0].equals("be")) {
            if (neg && !question) rest.add("not");
            if (tailWords != null) rest.add(tailWords);
            return new VerbGroup(morph.be(past, agr), rest, true);
        }
        if (neg || question) {
            if (neg && !question) rest.add("not");
            rest.add(lemma);
            return new VerbGroup(morph.doAux(past, agr), rest, true);
        }
        rest.add(past ? morph.past(lemma, agr) : morph.present(lemma, agr));
        return new VerbGroup(null, rest, false);
    }

    private String infinitival(Proposition x, Referent mainSubj, RealizerEnv env) {
        ClauseOpts io = new ClauseOpts(); io.form = Form.INF;
        // If the embedded subject differs from the main subject it surfaces as an object: "I want you to leave".
        List<PredicateFrame> fr = selectFrames(x, io, env);
        String prefix = "";
        if (!fr.isEmpty() && fr.get(0).subj != null) {
            Referent es = asRef(x.arg(fr.get(0).subj), fr.get(0).subj);
            if (es != null && mainSubj != null && !es.equals(mainSubj)) prefix = np(es, objCase(), env) + " ";
        }
        return prefix + clause(x, io, env);
    }

    private String objectPhrase(Proposition p, String role, String type, RealizerEnv env) {
        Object v = p.arg(role);
        if (v instanceof Proposition sub) {
            ClauseOpts so = new ClauseOpts();
            so.form = type.endsWith(":ger") ? Form.GER : type.endsWith(":inf") ? Form.INF : Form.THAT;
            if (so.form == Form.THAT) { so.form = Form.THAT; }
            return clause(sub, so, env);
        }
        return roleNp(p, role, env);
    }

    private String compPhrase(Proposition p, PredicateFrame.Comp c, PredicateFrame f, RealizerEnv env) {
        Object v = p.arg(c.role());
        String prep = pick(c.preps(), f.id + ":" + c.role(), env);
        if (v instanceof Referent r) return (prep.equals("-") ? "" : prep + " ") + np(r, objCase(), env);
        if (v instanceof Proposition sub) { ClauseOpts so = new ClauseOpts(); so.form = Form.GER; return prep + " " + clause(sub, so, env); }
        if (v instanceof String s) {
            String lx = env.lex(c.role() + "." + s, p.args);
            if (lx != null) return lx;
            return (prep.equals("-") ? "" : prep + " ") + s.replace('_', ' ');
        }
        return prep + " " + value(v, env);
    }

    private String roleNp(Proposition p, String role, RealizerEnv env) {
        Object v = p.arg(role);
        if (v instanceof Referent r) return np(r, objCase(), env);
        if (v instanceof Proposition sub) { ClauseOpts so = new ClauseOpts(); so.form = Form.GER; return clause(sub, so, env); }
        if (v != null) return value(v, env);
        throw new RealizationFailure("missing role " + role);
    }

    private String whWord(Proposition p, String role, PredicateFrame f, RealizerEnv env) {
        Object v = p.arg(role);
        if (v instanceof Referent r) {
            switch (r.kind) {
                case PERSON: return "who";
                case PLACE: case STRUCTURE: return "where";
                case TIME: return "when";
                case QUANTITY: return "how many";
                default: break;
            }
        }
        return switch (role) {
            case "place", "location", "destination", "source" -> "where";
            case "time" -> "when";
            case "reason", "cause" -> "why";
            case "manner" -> "how";
            case "agent", "experiencer", "recipient", "beneficiary", "companion" -> "who";
            case "count", "quantity" -> "how many";
            default -> "what";
        };
    }
    private String strandedPrep(String role, PredicateFrame f) {
        if (role == null) return null;
        for (PredicateFrame.Comp c : f.comps) if (c.role().equals(role)) {
            String prep = c.preps().get(0);
            if (Set.of("place", "location", "destination", "time", "source").contains(role) || prep.equals("-")) return null;
            return prep;
        }
        return null;
    }

    private Agr agreement(Referent r, RealizerEnv env) {
        if (env.isSpeaker(r)) return "true".equals(r.attr("group")) ? Agr.P1 : Agr.S1;
        if (env.isListener(r)) return Agr.S2;
        if (r.plural || (r.count != null && r.count != 1) || "they".equals(r.pronoun)) return Agr.P3;
        return Agr.S3;
    }

    private Referent asRef(Object o, String role) {
        if (o instanceof Referent r) return r;
        return null;
    }

    private String requireLex(String key, Proposition p, RealizerEnv env) {
        if (key.indexOf('$') >= 0) {
            StringBuilder sb = new StringBuilder(); int i = 0;
            while (i < key.length()) {
                char ch = key.charAt(i);
                if (ch == '$') { int j = i + 1; while (j < key.length() && (Character.isLetterOrDigit(key.charAt(j)) || key.charAt(j) == '_')) j++;
                    Object v = p.arg(key.substring(i + 1, j)); sb.append(v == null ? "none" : String.valueOf(v).toLowerCase(Locale.ROOT)); i = j; }
                else { sb.append(ch); i++; }
            }
            key = sb.toString();
        }
        String s = env.lex(key, p.args);
        if (s == null) throw new RealizationFailure("no lexical entry " + key);
        return s;
    }

    private String pick(List<String> alts, String key, RealizerEnv env) {
        if (alts.size() == 1) return alts.get(0);
        double[] sc = new double[alts.size()];
        for (int i = 0; i < sc.length; i++) sc[i] = env.ctx.voiceBias(key + "=" + alts.get(i)) * 3;
        return alts.get(env.ctx.choose(sc, 0.15));
    }

    private static NpOpts subjCase() { NpOpts o = new NpOpts(); o.grammaticalCase = NpOpts.Case.SUBJ; return o; }
    private static NpOpts objCase() { return new NpOpts(); }
    private static void addNonEmpty(List<String> l, String s) { if (s != null && !s.isBlank()) l.add(s); }

    // ======================================================================= referring expressions
    @Override
    public String np(Referent r, NpOpts o, RealizerEnv env) {
        if (r == null) throw new RealizationFailure("null referent");
        NpOpts.Case cs = o.grammaticalCase;
        if (r == DUMMY_IT) return "it";
        if (env.isSpeaker(r)) {
            boolean we = "true".equals(r.attr("group"));
            env.out.refs.add(new RealizedOutput.RefEvent(r.id, "self", true, true));
            return switch (cs) { case SUBJ -> we ? "we" : "I"; case OBJ -> we ? "us" : "me"; case POSS -> we ? "our" : "my"; };
        }
        if (env.isListener(r)) {
            env.out.refs.add(new RealizedOutput.RefEvent(r.id, "listener", true, true));
            return cs == NpOpts.Case.POSS ? "your" : "you";
        }
        DiscourseState d = env.discourse;
        boolean listenerKnew = d.listener.knowsRef(r.id);
        String mode = o.mode;
        if (mode.equals("auto")) {
            String pc = pronounClass(r);
            if (d.mentioned(r) && d.pronounSafe(r, pc, this::pronounClass)) mode = "pronoun";
            else if (r.name != null && (d.listener.knowsName(r.id))) mode = "name";
            else if (r.name != null) mode = "intro";
            else if ("true".equals(r.attr("generic"))) mode = "indef";
            else if (listenerKnew || d.mentioned(r) || "true".equals(r.attr("unique"))) mode = "def";
            else mode = "indef";
        }
        String text;
        switch (mode) {
            case "pronoun" -> {
                boolean ant = d.mentioned(r);
                env.out.refs.add(new RealizedOutput.RefEvent(r.id, "pronoun", ant, listenerKnew));
                text = pronoun(r, cs);
                d.mention(r, false);
                return text;
            }
            case "name" -> { text = r.name; d.mention(r, true); env.out.refs.add(new RealizedOutput.RefEvent(r.id, "name", true, listenerKnew)); return poss(text, cs); }
            case "intro" -> {
                String rel = r.attr("relation_to_speaker");
                if (rel != null) {
                    String relWord = env.lex("relword." + rel, Map.of());
                    text = "my " + (relWord != null ? relWord : rel.replace('_', ' ')) + " " + r.name;
                } else if (r.noun != null && r.kind == Referent.Kind.PERSON && env.ctx.rng.nextDouble() < 0.6) {
                    String core = nounCore(r, env, false);
                    String named = env.lex("np.named", Map.of());
                    text = morph.article(core) + " " + core + " " + (named != null ? named : "named") + " " + r.name;
                } else text = r.name;
                d.mention(r, true);
                env.out.refs.add(new RealizedOutput.RefEvent(r.id, "intro", true, listenerKnew));
                return cs == NpOpts.Case.POSS ? text + "'s" : text;
            }
            case "def" -> {
                text = determinedNp(r, true, env, cs);
                d.mention(r, false);
                env.out.refs.add(new RealizedOutput.RefEvent(r.id, "def", true, listenerKnew));
                return text;
            }
            default -> {
                text = determinedNp(r, false, env, cs);
                d.mention(r, false);
                env.out.refs.add(new RealizedOutput.RefEvent(r.id, "indef", true, listenerKnew));
                return text;
            }
        }
    }

    private String determinedNp(Referent r, boolean definite, RealizerEnv env, NpOpts.Case cs) {
        boolean plural = r.plural || (r.count != null && r.count != 1);
        if (r.noun == null) {
            if (r.name != null) return poss(r.name, cs);
            throw new RealizationFailure("referent " + r.id + " has neither noun nor name");
        }
        String core = nounCore(r, env, plural);
        String det;
        if (r.owner != null) {
            Referent ownerRef = r.owner.equals(env.speakerId()) || r.owner.equals("@speaker") ? env.ctx.req.speaker.self
                : env.ctx.req.listener != null && env.ctx.req.listener.self != null && r.owner.equals(env.ctx.req.listener.self.id) ? env.ctx.req.listener.self : null;
            if (ownerRef != null) { NpOpts po = new NpOpts(); po.grammaticalCase = NpOpts.Case.POSS; det = np(ownerRef, po, env); }
            else if (r.attr("owner_name") != null) det = r.attr("owner_name") + "'s";
            else det = definite ? "the" : morph.article(core);
        } else if ("true".equals(r.attr("visible")) && !definite) {
            det = plural ? "those" : "that";
        } else if ("true".equals(r.attr("generic"))) {
            // generic reference: bare plural / bare mass noun ("I like rain", "Wolves are dangerous")
            return poss(core, cs);
        } else if (definite) {
            det = "the";
        } else if (r.count != null && r.count != 1) {
            det = quantity(r.count, env);
        } else if (plural || morph.isUncountable(r.noun)) {
            det = env.ctx.style.get("eloquence") > 0.6 || env.ctx.rng.nextBoolean() ? "some" : "";
        } else det = morph.article(core);
        String s = (det.isEmpty() ? "" : det + " ") + core;
        if (cs == NpOpts.Case.POSS) s = poss(s, cs);
        return s;
    }

    private String quantity(int n, RealizerEnv env) {
        if (n > 20) { String q = env.lex("quant.many", Map.of()); return q != null ? q : "a lot of"; }
        if (n > 12) return "a dozen or so";
        return morph.number(n);
    }

    private String nounCore(Referent r, RealizerEnv env, boolean plural) {
        String cacheKey = r.id + (plural ? "#pl" : "#sg");
        String cached = env.discourse.descriptions.get(cacheKey);
        if (cached != null) return cached;
        String built = buildNounCore(r, env, plural);
        env.discourse.descriptions.put(cacheKey, built);
        return built;
    }

    private String buildNounCore(Referent r, RealizerEnv env, boolean plural) {
        StringBuilder sb = new StringBuilder();
        for (String m : r.modifiers) {
            String a = env.lex("adj." + m, Map.of());
            sb.append(a != null ? a : m.replace('_', ' ')).append(' ');
        }
        String noun = r.noun.replace('_', ' ');
        String syn = env.lex("noun." + r.noun, Map.of());
        if (syn != null) noun = syn;
        if (plural && r.attr("plural_noun") != null) noun = r.attr("plural_noun");
        else if (plural) noun = morph.plural(noun);
        sb.append(noun);
        return sb.toString();
    }

    private String poss(String s, NpOpts.Case cs) {
        if (cs != NpOpts.Case.POSS) return s;
        return s.endsWith("s") ? s + "'" : s + "'s";
    }

    @Override public String pronounClass(Referent r) {
        if (r.pronoun != null) return r.pronoun;
        if (r.plural || (r.count != null && r.count != 1)) return "they";
        return r.kind == Referent.Kind.PERSON ? "they" : "it";
    }
    private String pronoun(Referent r, NpOpts.Case cs) {
        String c = pronounClass(r);
        return switch (c) {
            case "he" -> cs == NpOpts.Case.SUBJ ? "he" : cs == NpOpts.Case.OBJ ? "him" : "his";
            case "she" -> cs == NpOpts.Case.SUBJ ? "she" : "her";
            case "it" -> cs == NpOpts.Case.POSS ? "its" : "it";
            default -> cs == NpOpts.Case.SUBJ ? "they" : cs == NpOpts.Case.OBJ ? "them" : "their";
        };
    }

    // ======================================================================= surface
    @Override
    public String join(List<String> chunks) {
        StringBuilder sb = new StringBuilder();
        for (String c : chunks) {
            if (c == null) continue;
            String t = c.trim();
            if (t.isEmpty()) continue;
            boolean attach = t.startsWith(",") || t.startsWith(".") || t.startsWith("?") || t.startsWith("!") || t.startsWith(";") || t.startsWith(":") || t.startsWith("'s") || t.startsWith("n't");
            if (sb.length() > 0 && !attach) sb.append(' ');
            sb.append(t);
        }
        return sb.toString().replaceAll("\\s+", " ").replaceAll(",\\s*,", ",").replaceAll(",([.?!])", "$1");
    }

    @Override
    public String finishSentence(String text, String mood, RealizerEnv env) {
        String t = text.trim();
        if (t.isEmpty()) return t;
        while (t.endsWith(",")) t = t.substring(0, t.length() - 1).trim();
        int i = 0;
        while (i < t.length() && !Character.isLetterOrDigit(t.charAt(i))) i++;
        if (i < t.length()) t = t.substring(0, i) + Character.toUpperCase(t.charAt(i)) + t.substring(i + 1);
        t = t.replaceAll("\\bi\\b", "I").replaceAll("\\bi'(m|ll|ve|d)\\b", "I'$1");
        char last = t.charAt(t.length() - 1);
        if (".?!…".indexOf(last) >= 0) return t;
        String punct = switch (mood) {
            case "question" -> "?";
            case "exclaim" -> "!";
            case "trail" -> "...";
            default -> env.ctx.style.get("exclaim") > 0.72 && env.ctx.rng.nextDouble() < 0.6 ? "!" : ".";
        };
        return t + punct;
    }

    @Override
    public String value(Object v, RealizerEnv env) {
        if (v instanceof Number n) return morph.number(n.longValue());
        if (v instanceof Referent r) return np(r, objCase(), env);
        String s = String.valueOf(v);
        String lx = env.lex("value." + s, Map.of());
        return lx != null ? lx : s.replace('_', ' ');
    }
}
