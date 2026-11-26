package com.adventurersmod.dialogue.engine;

import com.adventurersmod.dialogue.character.StyleVector;
import com.adventurersmod.dialogue.content.*;
import com.adventurersmod.dialogue.context.*;
import com.adventurersmod.dialogue.history.DialogueHistory;
import com.adventurersmod.dialogue.plan.*;
import com.adventurersmod.dialogue.realize.*;
import com.adventurersmod.dialogue.realize.en.EnglishPack;
import com.adventurersmod.dialogue.semantic.*;
import com.adventurersmod.dialogue.validate.Validator;
import java.util.*;

/**
 * The generation pipeline (spec section 11):
 * trigger -> snapshot -> goal -> candidate plans -> score/select -> recursive realization -> coordinated
 * voice/delivery -> whole-output validation -> bounded repair/regeneration -> deliberate fallback -> record.
 * Genre-neutral: everything game-specific arrives as data (content library) or through the request.
 */
public final class DialogueEngine {
    private volatile ContentLibrary lib;
    private final Map<String, LanguagePack> languages = new HashMap<>();
    private final Validator validator = new Validator();
    public final EngineConfig config = new EngineConfig();

    public DialogueEngine(ContentLibrary lib) { setContent(lib); }

    public synchronized void setContent(ContentLibrary lib) {
        this.lib = lib;
        languages.clear();
        registerLanguage(new EnglishPack(lib));
    }
    public void registerLanguage(LanguagePack pack) { languages.put(pack.locale(), pack); }
    public ContentLibrary content() { return lib; }

    /** Generate and record (history + effects returned for the game to apply). */
    public DialogueResult generate(DialogueRequest req) { return run(req, true, config.trace); }
    /** Generate without recording anything (authoring previews, batch tests). */
    public DialogueResult preview(DialogueRequest req, boolean trace) { return run(req, false, trace); }

    /** Resolves the communicative goal for a trigger: explicit goal, else best eligible goal listening to the trigger. */
    public GoalDef resolveGoal(DialogueRequest req, GenContext probe) {
        if (req.goalId != null) return lib.goals.get(req.goalId);
        GoalDef best = null;
        for (GoalDef g : lib.goals.values()) {
            if (!g.triggers.contains(req.trigger)) continue;
            if (!g.guards.test(probe)) continue;
            boolean bound = g.required.stream().allMatch(r -> r.startsWith("@") || req.bindings.containsKey(r));
            if (!bound) continue;
            if (best == null || g.priority > best.priority) best = g;
        }
        return best;
    }

    private DialogueResult run(DialogueRequest req, boolean record, boolean traceOn) {
        ContentLibrary lib = this.lib;
        long seed = req.constraints.seed != null ? req.constraints.seed : new Random().nextLong();
        Random rng = new Random(seed);
        Trace trace = new Trace(traceOn);
        DialogueResult res = new DialogueResult();
        res.seed = seed; res.trace = trace;
        res.speakerId = req.speaker.self == null ? "@speaker" : req.speaker.self.id; res.listenerId = req.listenerId();

        var li = req.listener;
        StyleVector style = StyleVector.compute(req.speaker.personality, req.speaker.mood, req.speaker.voice,
            li == null ? new com.adventurersmod.dialogue.character.Relationship() : li.relationship, req.urgency());
        GenContext probe = new GenContext(req, lib, style, rng, trace, null, config);
        GoalDef goal = resolveGoal(req, probe);
        if (goal == null) { trace.add("no applicable goal for trigger %s", req.trigger); res.fallback = true; return res; }
        res.goalId = goal.id;
        GenContext ctx = new GenContext(req, lib, style, rng, trace, goal, config);
        trace.add("goal %s; style %s", goal.id, style.asMap());

        LanguagePack lang = languages.getOrDefault(req.constraints.locale, languages.get("en_us"));
        Realizer realizer = new Realizer(lang);
        List<DiscoursePlan> plans = new DiscoursePlanner().buildPlans(ctx);
        trace.add("%d candidate plans", plans.size());

        int tried = 0;
        for (DiscoursePlan plan : plans) {
            if (tried++ >= config.generationBudget) break;
            trace.add("trying plan: %s", plan.describe());
            Set<String> banned = new HashSet<>();
            DiscoursePlan current = plan;
            for (int attempt = 0; attempt <= config.repairAttempts; attempt++) {
                RealizedOutput out;
                try { out = realizer.realize(current, ctx, banned); }
                catch (RealizationFailure f) { trace.add("realization failed: %s", f.getMessage()); break; }
                applyDelivery(out, ctx);
                Validator.Result v = validator.validate(out, current, ctx);
                if (v.passes()) {
                    res.plan = current; res.output = out; res.strategyId = current.strategyId;
                    buildEffects(res, current, out, ctx);
                    if (record) record(res, current, out, ctx);
                    return res;
                }
                trace.add("validation failed: %s", v);
                res.validationIssues.addAll(v.issues.stream().map(i -> i.category() + ": " + i.message()).toList());
                if (!v.repairable()) break;
                banned.addAll(v.banConstructions);
                if (!v.dropNodes.isEmpty()) {
                    current = current.copy();
                    for (PlanNode n : current.all()) n.children.removeIf(c -> v.dropNodes.contains(c.id));
                    current.units.removeIf(u -> v.dropNodes.contains(u.id));
                }
            }
        }
        // Deliberate fallback appropriate to the goal: never malformed, never inventing facts.
        res.fallback = true;
        res.output = fallback(goal, ctx, lang);
        trace.add("fallback used");
        if (record && !res.output.utterances.isEmpty()) record(res, null, res.output, ctx);
        return res;
    }

    /** Step 7: coordinated delivery metadata and small voice-consistent expression adjustments (no fact changes). */
    private void applyDelivery(RealizedOutput out, GenContext ctx) {
        double fear = ctx.style.get("fear"), urgency = ctx.req.urgency();
        for (RealizedOutput.Utterance u : out.utterances) {
            if (urgency > 0.6 && !u.sentences.isEmpty()) u.cues.add("emphasis:0");
            if (fear > 0.6 && ctx.req.speaker.personality.get("neuroticism") > 0.6 && !u.sentences.isEmpty()) {
                String s = u.sentences.get(0);
                if (s.startsWith("I ") && ctx.rng.nextDouble() < 0.5) u.sentences.set(0, "I-I " + s.substring(2));
                u.cues.add("tremble");
            }
            if (u.moves.contains("react")) u.cues.add("gesture:" + u.emotion);
        }
    }

    private void buildEffects(DialogueResult res, DiscoursePlan plan, RealizedOutput out, GenContext ctx) {
        String lid = ctx.req.listenerId();
        Map<String, PlanNode> byId = new HashMap<>(); for (PlanNode n : plan.all()) byId.put(n.id, n);
        for (RealizedOutput.Component c : out.components) {
            PlanNode n = byId.get(c.nodeId()); MoveDef md = lib.moves.get(c.move());
            if (n == null || md == null) continue;
            String sid = n.content instanceof Proposition p ? p.id : n.content instanceof Referent r ? r.id : null;
            for (String e : md.effects) res.effects.add(new StateEffect(e.toUpperCase(Locale.ROOT), sid, n.content, lid));
        }
        for (String e : ctx.goal.effects) res.effects.add(new StateEffect(e.toUpperCase(Locale.ROOT), ctx.goal.id, null, lid));
    }

    private void record(DialogueResult res, DiscoursePlan plan, RealizedOutput out, GenContext ctx) {
        DialogueHistory h = ctx.req.speaker.history;
        Set<String> props = new HashSet<>();
        for (String id : out.covered) if (!id.startsWith("ref:")) props.add(id);
        List<String> texts = new ArrayList<>(); texts.add(out.text());
        for (var u : out.utterances) texts.addAll(u.sentences);
        h.add(new DialogueHistory.Record(ctx.req.now, ctx.req.listenerId(), ctx.goal.id, plan == null ? "fallback" : plan.family,
            plan == null ? "fallback" : plan.signature(), out.families(), texts, props));
        if (plan != null && plan.all().stream().anyMatch(n -> n.move.equals("greet"))) h.lastGreeted.put(ctx.req.listenerId(), ctx.req.now);
        for (StateEffect e : res.effects) {
            switch (e.type()) {
                case "PROPOSE", "PROMISE", "QUESTION", "DEMAND", "OFFER" -> h.openCommitments.put(e.type().toLowerCase(Locale.ROOT) + ":" + e.subjectId(), e.listenerId());
                default -> {}
            }
        }
    }

    private RealizedOutput fallback(GoalDef goal, GenContext ctx, LanguagePack lang) {
        RealizedOutput out = new RealizedOutput();
        RealizerEnv env = new RealizerEnv(ctx, new DiscourseState(ctx.req.listener == null ? null : ctx.req.listener.model), out, lang);
        String key = goal.fallback != null ? goal.fallback : "fallback.generic";
        String text = null;
        try { text = env.lex(key, new HashMap<>(ctx.req.bindings)); } catch (RealizationFailure ignored) {}
        if (text == null) try { text = env.lex("fallback.generic", Map.of()); } catch (RealizationFailure ignored) {}
        if (text == null) text = "...";
        RealizedOutput.Utterance u = new RealizedOutput.Utterance();
        u.sentences.add(lang.finishSentence(text, "decl", env)); u.moves.add("fallback");
        out.utterances.add(u);
        return out;
    }
}
