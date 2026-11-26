package com.adventurersmod.dialogue.plan;

import com.adventurersmod.dialogue.content.*;
import com.adventurersmod.dialogue.context.OutputConstraints;
import com.adventurersmod.dialogue.engine.GenContext;
import com.adventurersmod.dialogue.semantic.*;
import java.util.*;

/**
 * Builds structurally distinct candidate plans for a goal. Strategies give a starting tree; the planner then
 * includes/omits optional moves, applies generic operators (greeting, reaction, awareness check, elaboration,
 * aside, farewell), reorders frontable relations, and scores every variant. Plans are not slot lists: the
 * number, kind and order of moves emerge from the goal, the bindings, the character and the context.
 */
public final class DiscoursePlanner {
    private int idSeq;

    public List<DiscoursePlan> buildPlans(GenContext ctx) {
        GoalDef goal = ctx.goal;
        List<DiscoursePlan> out = new ArrayList<>();
        for (StrategyDef s : ctx.lib.strategiesFor(goal.id)) {
            String fail = s.guards.firstFailure(ctx);
            if (fail != null) { ctx.trace.add("strategy %s rejected: guard %s", s.id, fail); continue; }
            DiscoursePlan base = instantiate(s, ctx);
            if (base == null) continue;
            List<DiscoursePlan> variants = optionalVariants(base, ctx);
            List<DiscoursePlan> expanded = new ArrayList<>();
            for (DiscoursePlan v : variants) expanded.addAll(applyOperators(v, s, ctx));
            Collections.shuffle(expanded, ctx.rng);
            if (expanded.size() > ctx.config.maxPlansPerStrategy) expanded = expanded.subList(0, ctx.config.maxPlansPerStrategy);
            for (DiscoursePlan p : expanded) { score(p, s, ctx); out.add(p); }
        }
        // dedupe by signature+content, keep best
        Map<String, DiscoursePlan> best = new LinkedHashMap<>();
        for (DiscoursePlan p : out) {
            String key = p.strategyId + "|" + p.signature();
            DiscoursePlan old = best.get(key);
            if (old == null || old.score < p.score) best.put(key, p);
        }
        List<DiscoursePlan> ranked = new ArrayList<>(best.values());
        ranked.sort(Comparator.comparingDouble((DiscoursePlan p) -> -p.score));
        if (ranked.size() > ctx.config.maxCandidatePlans) ranked = new ArrayList<>(ranked.subList(0, ctx.config.maxCandidatePlans));
        // Controlled variation: pick the first plan by softmax among the top few, keep the rest as ranked fallbacks.
        if (!ranked.isEmpty()) {
            int k = Math.min(6, ranked.size());
            double[] sc = new double[k]; for (int i = 0; i < k; i++) sc[i] = ranked.get(i).score;
            int pick = ctx.choose(sc, ctx.config.planTemperature);
            DiscoursePlan chosen = ranked.remove(pick); ranked.add(0, chosen);
            ctx.trace.add("selected plan %s from %d candidates", chosen.signature(), ranked.size());
        }
        return ranked;
    }

    // ------------------------------------------------------------------ instantiation
    private DiscoursePlan instantiate(StrategyDef s, GenContext ctx) {
        DiscoursePlan plan = new DiscoursePlan(s.id, s.family);
        for (StrategyDef.NodeTemplate t : s.units) {
            List<PlanNode> nodes = instantiateNode(t, ctx, s);
            if (nodes == null) { ctx.trace.add("strategy %s rejected: required move %s cannot be bound", s.id, t.move); return null; }
            plan.units.addAll(nodes);
        }
        // required roles must be carried by some node
        Set<String> carried = new HashSet<>();
        for (PlanNode n : plan.all()) if (n.bindRole != null) carried.add(n.bindRole);
        for (String r : ctx.goal.required) {
            if (!carried.contains(r)) { ctx.trace.add("strategy %s rejected: does not carry required role %s", s.id, r); return null; }
        }
        if (plan.units.isEmpty()) return null;
        return plan;
    }

    /** Returns null if a required node can't be built, empty list if an optional one is skipped. */
    private List<PlanNode> instantiateNode(StrategyDef.NodeTemplate t, GenContext ctx, StrategyDef s) {
        boolean required = t.optional <= 0;
        MoveDef md = ctx.lib.moves.get(t.move);
        if (md == null) { ctx.trace.add("unknown move %s", t.move); return required ? null : List.of(); }
        if (!ctx.goal.permits(t.move)) { ctx.trace.add("move %s not permitted by goal %s", t.move, ctx.goal.id); return required ? null : List.of(); }
        String gf = t.guards.firstFailure(ctx);
        if (gf == null) gf = md.guards.firstFailure(ctx);
        if (gf != null) { ctx.trace.add("node %s skipped: %s", t.move, gf); return required ? null : List.of(); }

        List<Object> contents = new ArrayList<>();
        if (t.bind != null) {
            Object v = resolveBinding(t.bind, ctx);
            if (v == null) {
                if (required || ctx.goal.required.contains(t.bind)) { ctx.trace.add("binding %s missing", t.bind); return required ? null : List.of(); }
                return List.of();
            }
            if (v instanceof List<?> l) { for (Object o : l) if (contents.size() < Math.max(1, t.repeat)) contents.add(o); }
            else contents.add(v);
        } else contents.add(null);
        if (md.needsContent && contents.stream().allMatch(Objects::isNull)) return required ? null : List.of();

        List<PlanNode> result = new ArrayList<>();
        for (Object c : contents) {
            String why = epistemicBlock(md, c, ctx);
            if (why != null) {
                ctx.trace.add("node %s content blocked: %s", t.move, why);
                if (required) return null; else continue;
            }
            PlanNode n = new PlanNode("n" + (idSeq++), t.move);
            n.content = c; n.bindRole = t.bind; n.relation = t.relation; n.required = required; n.style = mergeStyle(md.style, t.style);
            n.position = t.position.equals("before") ? "before" : "after";
            if ("either".equals(t.position)) n.position = "after";
            n.origin = t.optional > 0 ? "opt:" + t.optional : "strategy";
            if (c instanceof Proposition p && listenerKnows(p, ctx)) {
                if (!required) { ctx.trace.add("optional %s omitted: listener already knows %s", t.move, p.id); continue; }
                n.reminder = true;
            }
            for (StrategyDef.NodeTemplate ct : t.children) {
                List<PlanNode> kids = instantiateNode(ct, ctx, s);
                if (kids == null) return required ? null : List.of();
                for (PlanNode k : kids) { if ("either".equals(ct.position)) k.position = "after"; k.style = mergeStyle(k.style, Map.of()); n.add(k); }
            }
            result.add(n);
        }
        if (required && result.isEmpty()) return null;
        return result;
    }

    private Map<String, Double> mergeStyle(Map<String, Double> a, Map<String, Double> b) {
        if (b.isEmpty()) return a; Map<String, Double> m = new HashMap<>(a); m.putAll(b); return m;
    }

    private Object resolveBinding(String bind, GenContext ctx) {
        if (bind.equals("@self")) return ctx.req.speaker.self;
        if (bind.equals("@listener")) return ctx.req.listener == null ? null : ctx.req.listener.self;
        if (bind.equals("@emotion")) return ctx.req.speaker.mood.dominant();
        return ctx.req.bindings.get(bind);
    }

    /** Hard epistemic constraint: an assertive move may only carry what the speaker knows/believes. */
    private String epistemicBlock(MoveDef md, Object content, GenContext ctx) {
        if (!(content instanceof Proposition p) || !md.assertive) return null;
        var kb = ctx.req.speaker.knowledge;
        var entry = kb.get(p.id);
        if (entry.isEmpty()) return "speaker does not know " + p.id;
        if (p.secret && !ctx.req.situation.contains("authorized:" + p.id)) return "secret " + p.id;
        if (entry.get().prop().confidence() < md.minConfidence) return "confidence " + entry.get().prop().confidence() + " < " + md.minConfidence;
        return null;
    }

    private boolean listenerKnows(Proposition p, GenContext ctx) {
        if (ctx.req.listener == null) return false;
        return ctx.req.listener.model.knowsProp(p.id) || ctx.req.speaker.history.toldTo(ctx.req.listenerId(), p.id);
    }

    // ------------------------------------------------------------------ optional subsets
    private List<DiscoursePlan> optionalVariants(DiscoursePlan base, GenContext ctx) {
        List<String> optIds = new ArrayList<>();
        for (PlanNode n : base.all()) if (!n.required) optIds.add(n.id);
        List<DiscoursePlan> out = new ArrayList<>();
        int k = optIds.size();
        if (k <= 5) {
            for (int mask = 0; mask < (1 << k); mask++) out.add(prune(base, optIds, mask));
        } else {
            for (int i = 0; i < 32; i++) out.add(prune(base, optIds, ctx.rng.nextInt(1 << Math.min(k, 30))));
        }
        return out;
    }
    private DiscoursePlan prune(DiscoursePlan base, List<String> optIds, int mask) {
        Set<String> keep = new HashSet<>();
        for (int i = 0; i < optIds.size(); i++) if ((mask & (1 << i)) != 0) keep.add(optIds.get(i));
        DiscoursePlan p = base.copy();
        p.units.removeIf(u -> !u.required && !keep.contains(u.id));
        for (PlanNode u : p.units) pruneRec(u, keep);
        return p;
    }
    private void pruneRec(PlanNode n, Set<String> keep) {
        n.children.removeIf(c -> !c.required && !keep.contains(c.id));
        for (PlanNode c : n.children) pruneRec(c, keep);
    }

    // ------------------------------------------------------------------ generic operators
    private List<DiscoursePlan> applyOperators(DiscoursePlan p, StrategyDef s, GenContext ctx) {
        List<DiscoursePlan> out = new ArrayList<>(); out.add(p);
        var req = ctx.req; boolean bark = req.constraints.channel == OutputConstraints.Channel.BARK;
        PlanNode core = coreNode(p);

        // Reordering: frontable relations may be delivered before what they support (narrative-first).
        List<DiscoursePlan> reordered = new ArrayList<>();
        for (DiscoursePlan v : out) {
            for (PlanNode n : v.all()) {
                MoveDef md = ctx.lib.moves.get(n.move);
                if (n.parent != null && md != null && md.frontable && "after".equals(n.position)) {
                    DiscoursePlan c = v.copy(); find(c, n.id).position = "before"; c.notes.add("fronted " + n.move); reordered.add(c);
                }
            }
        }
        out.addAll(reordered);

        // Awareness check: ask whether the listener knows before telling them.
        if (core != null && core.content instanceof Proposition cp && req.listener != null && !bark && ctx.goal.permits("check_awareness")
            && ctx.goal.tags.contains("awareness") && p.all().stream().noneMatch(n -> n.move.equals("check_awareness"))
            && !listenerKnows(cp, ctx) && ctx.lib.moves.containsKey("check_awareness") && core.parent == null) {
            List<DiscoursePlan> add = new ArrayList<>();
            for (DiscoursePlan v : out) {
                DiscoursePlan c = v.copy(); PlanNode q = op("check_awareness", cp, "operator:awareness");
                q.bindRole = null; int idx = indexOfUnit(c, core.id); c.units.add(Math.max(0, idx), q); add.add(c);
            }
            out.addAll(add);
        }

        // Elaboration with relevant optional facts the speaker knows and the listener doesn't.
        if (s.allowsElaboration && core != null && ctx.goal.permits("elaborate") && ctx.lib.moves.containsKey("elaborate")) {
            List<Proposition> extra = new ArrayList<>();
            Set<String> used = new HashSet<>();
            for (PlanNode n : p.all()) if (n.content instanceof Proposition pp) used.add(pp.id);
            for (Proposition f : req.relevantFacts) {
                if (used.contains(f.id) || listenerKnows(f, ctx) || !req.speaker.knowledge.knows(f.id)) continue;
                if (f.secret) continue;
                extra.add(f); if (extra.size() >= 2) break;
            }
            List<DiscoursePlan> add = new ArrayList<>();
            for (DiscoursePlan v : out) {
                if (extra.isEmpty()) break;
                DiscoursePlan c = v.copy(); PlanNode cc = find(c, core.id);
                PlanNode e = op("elaborate", extra.get(0), "operator:elaboration"); e.relation = "elaboration"; cc.add(e); add.add(c);
                if (extra.size() > 1) { DiscoursePlan c2 = c.copy(); PlanNode cc2 = find(c2, core.id);
                    PlanNode e2 = op("elaborate", extra.get(1), "operator:elaboration"); e2.relation = "elaboration"; cc2.add(e2); add.add(c2); }
            }
            out.addAll(add);
        }

        // Reaction / exclamation led by mood.
        if (s.allowsReaction && ctx.goal.permits("react") && ctx.lib.moves.containsKey("react")
            && (req.speaker.mood.arousal() > 0.45 || !"neutral".equals(req.speaker.mood.dominant()))) {
            List<DiscoursePlan> add = new ArrayList<>();
            for (DiscoursePlan v : out) { DiscoursePlan c = v.copy(); c.units.add(0, op("react", req.speaker.mood.dominant(), "operator:reaction")); add.add(c); }
            out.addAll(add);
        }

        // Aside / joke when relaxed and humorous.
        if (s.allowsAside && !bark && ctx.goal.permits("joke") && ctx.goal.tags.contains("jokeable") && ctx.lib.moves.containsKey("joke") && ctx.style.get("humor") > 0.45) {
            List<DiscoursePlan> add = new ArrayList<>();
            for (DiscoursePlan v : out) {
                DiscoursePlan c = v.copy(); PlanNode cc = core == null ? null : find(c, core.id);
                PlanNode j = op("joke", core == null ? null : core.content, "operator:aside"); j.relation = "aside";
                if (cc != null) cc.add(j); else c.units.add(j); add.add(c);
            }
            out.addAll(add);
        }

        // Greeting only when socially appropriate (never forced).
        if (s.allowsGreeting && req.listener != null && !bark && ctx.goal.permits("greet") && ctx.lib.moves.containsKey("greet")
            && !Boolean.TRUE.equals(ctx.resolve("flag.greeted_recently")) && req.respondingTo == null) {
            List<DiscoursePlan> add = new ArrayList<>();
            for (DiscoursePlan v : out) {
                if (v.units.stream().anyMatch(u -> u.move.equals("greet"))) continue;
                DiscoursePlan c = v.copy(); c.units.add(0, op("greet", req.listener.self, "operator:greeting")); add.add(c);
            }
            out.addAll(add);
        }

        // Farewell when the conversation is ending.
        if (req.situation.contains("ending") && ctx.goal.permits("farewell") && ctx.lib.moves.containsKey("farewell")) {
            List<DiscoursePlan> add = new ArrayList<>();
            for (DiscoursePlan v : out) { if (v.units.stream().anyMatch(u -> u.move.equals("farewell"))) continue;
                DiscoursePlan c = v.copy(); c.units.add(op("farewell", null, "operator:farewell")); add.add(c); }
            out.addAll(add);
        }
        return out;
    }

    private PlanNode op(String move, Object content, String origin) {
        PlanNode n = new PlanNode("n" + (idSeq++), move); n.content = content; n.origin = origin; n.required = false; return n;
    }
    private PlanNode coreNode(DiscoursePlan p) {
        for (PlanNode n : p.all()) if (n.required && n.bindRole != null && n.content instanceof Proposition) return n;
        for (PlanNode n : p.all()) if (n.required) return n;
        return p.units.isEmpty() ? null : p.units.get(0);
    }
    private static PlanNode find(DiscoursePlan p, String id) { for (PlanNode n : p.all()) if (n.id.equals(id)) return n; return null; }
    private static int indexOfUnit(DiscoursePlan p, String id) {
        for (int i = 0; i < p.units.size(); i++) if (p.units.get(i).id.equals(id)) return i; return 0;
    }

    // ------------------------------------------------------------------ scoring
    private void score(DiscoursePlan p, StrategyDef s, GenContext ctx) {
        var cfg = ctx.config; var st = ctx.style; var req = ctx.req;
        List<PlanNode> nodes = p.linearize();
        double styleFit = st.fit(s.style) * 0.4;
        double moveFit = 0; for (PlanNode n : nodes) moveFit += st.fit(n.style); moveFit /= Math.max(1, nodes.size());
        styleFit += moveFit * 0.6;

        // Desired length: verbosity, urgency and channel shape how much gets said.
        double target = 1 + st.get("verbosity") * 4.2;
        if (req.constraints.channel == OutputConstraints.Channel.BARK) target = 1 + st.get("verbosity") * 1.2;
        target *= (1 - 0.55 * req.urgency());
        if (req.listener != null && req.listener.relationship.hostility > 0.6) target *= 0.75;
        target = Math.max(1, Math.min(req.constraints.maxUtterances, target));
        double len = nodes.size();
        double lengthFit = 1 - Math.min(1, Math.abs(len - target) / Math.max(1.5, target));

        // Novelty across strategy family and structural signature.
        var hist = req.speaker.history;
        double famRec = hist.recency(r -> List.of(r.strategyId() == null ? "" : r.strategyId()), s.family, cfg.historyWindow);
        double sigRec = hist.recency(r -> List.of(r.moveSignature() == null ? "" : r.moveSignature()), p.signature(), cfg.historyWindow);
        double novelty = 1 - Math.min(1, famRec * 0.35 + sigRec * 0.6);

        // Social appropriateness.
        double social = 1;
        double hostility = st.get("hostility"), urgency = req.urgency();
        for (PlanNode n : nodes) {
            switch (n.move) {
                case "greet" -> social -= urgency * 0.9 + hostility * 0.5 + st.get("sadness") * 0.6 - st.get("politeness") * 0.25 - (req.listener != null && req.listener.relationship.isStranger() ? 0.1 : 0);
                case "joke" -> social -= urgency * 0.9 + st.get("sadness") * 0.8 + st.get("fear") * 0.6 + hostility * 0.4 + (1 - st.get("humor")) * 0.5;
                case "react" -> social += (req.speaker.mood.arousal() - 0.5) * 0.6;
                case "check_awareness" -> social -= urgency * 0.6 - st.get("politeness") * 0.15 - st.get("curiosity") * 0.1;
                case "elaborate" -> social -= urgency * 0.4;
                default -> {}
            }
        }
        social = Math.max(0, Math.min(1.2, social));

        double total = cfg.wStyle * styleFit + cfg.wLength * lengthFit + cfg.wNovelty * novelty + cfg.wSocial * social
            + cfg.wWeight * Math.log(1 + s.weight) + ctx.voiceBias(p.signature()) * 0.5;
        p.score = total;
        p.scoreParts.put("style", round(styleFit)); p.scoreParts.put("length", round(lengthFit)); p.scoreParts.put("target", round(target));
        p.scoreParts.put("novelty", round(novelty)); p.scoreParts.put("social", round(social));
    }
    private static double round(double v) { return Math.round(v * 1000) / 1000.0; }
}
