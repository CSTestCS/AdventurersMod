package com.adventurersmod.dialogue.validate;

import com.adventurersmod.dialogue.content.*;
import com.adventurersmod.dialogue.engine.GenContext;
import com.adventurersmod.dialogue.plan.*;
import com.adventurersmod.dialogue.realize.RealizedOutput;
import com.adventurersmod.dialogue.semantic.*;
import java.util.*;
import java.util.regex.Pattern;

/** Whole-dialogue validation: coverage, epistemic honesty, coherence, linguistic form, character, variety, presentation. */
public final class Validator {
    public record Issue(String category, String message, boolean repairable) {}
    public static final class Result {
        public final List<Issue> issues = new ArrayList<>();
        public final Set<String> banConstructions = new HashSet<>();
        public final Set<String> dropNodes = new HashSet<>();
        public boolean passes() { return issues.isEmpty(); }
        public boolean repairable() { return !issues.isEmpty() && issues.stream().allMatch(Issue::repairable); }
        void add(String cat, String msg, boolean rep) { issues.add(new Issue(cat, msg, rep)); }
        @Override public String toString() { return issues.toString(); }
    }

    private static final Pattern BAD_A = Pattern.compile("\\b[Aa] (?!uni|use|usu|one|eu|ewe|once)[aeiouAEIOU]\\w*");
    private static final Pattern BAD_AN = Pattern.compile("\\b[Aa]n (?!hour|honest|honou?r|heir|herb)[^aeiouAEIOU\\d\\W]\\w*");
    private static final Pattern DOUBLE_WORD = Pattern.compile("\\b(\\w+) \\1\\b", Pattern.CASE_INSENSITIVE);

    public Result validate(RealizedOutput out, DiscoursePlan plan, GenContext ctx) {
        Result r = new Result();
        GoalDef goal = ctx.goal;
        // ---- semantic coverage
        for (String role : goal.required) {
            Object v = ctx.req.bindings.get(role);
            if (role.equals("@listener") || v == null) continue;
            if (v instanceof List<?> l) v = l.isEmpty() ? null : l.get(0);
            String id = v instanceof Proposition p ? p.id : v instanceof Referent ref ? "ref:" + ref.id : null;
            if (id != null && !out.covered.contains(id)) r.add("coverage", "required role " + role + " (" + id + ") not communicated", false);
        }
        // ---- epistemic validity
        for (RealizedOutput.Claim c : out.claims) {
            if (c.claimed().ordinal() > c.actual().ordinal()) r.add("epistemic", "claim on " + c.propId() + " overstates " + c.actual() + " as " + c.claimed(), true);
        }
        Set<String> assertedProps = new HashSet<>();
        for (RealizedOutput.Component comp : out.components) {
            MoveDef md = ctx.lib.moves.get(comp.move());
            PlanNode n = findNode(plan, comp.nodeId());
            if (md != null && md.assertive && n != null && n.content instanceof Proposition p) {
                assertedProps.add(p.id);
                if (!ctx.req.speaker.knowledge.knows(p.id)) r.add("epistemic", "asserts unknown proposition " + p.id, false);
                if (p.secret && !ctx.req.situation.contains("authorized:" + p.id)) r.add("epistemic", "reveals secret " + p.id, false);
            }
        }
        // ---- coherence: contradiction among asserted propositions; pronouns need antecedents
        List<Proposition> asserted = new ArrayList<>();
        for (String id : assertedProps) ctx.req.speaker.knowledge.get(id).ifPresent(e -> asserted.add(e.prop()));
        for (int i = 0; i < asserted.size(); i++) for (int j = i + 1; j < asserted.size(); j++) {
            Proposition a = asserted.get(i), b = asserted.get(j);
            if (a.predicate.equals(b.predicate) && a.negated != b.negated && sameArgs(a, b)) r.add("coherence", "contradiction between " + a.id + " and " + b.id, false);
        }
        for (RealizedOutput.RefEvent e : out.refs) if (e.mode().equals("pronoun") && !e.antecedent()) r.add("reference", "pronoun without antecedent for " + e.refId(), true);
        // ---- linguistic validity
        Set<String> seenSentences = new HashSet<>();
        for (RealizedOutput.Utterance u : out.utterances) for (String s : u.sentences) {
            if (s.isBlank()) { r.add("linguistic", "empty sentence", true); continue; }
            if (s.contains("{") || s.contains("}")) r.add("linguistic", "unresolved token in: " + s, false);
            if (!Character.isUpperCase(firstLetter(s)) && Character.isLetter(firstLetter(s))) r.add("linguistic", "sentence not capitalized: " + s, true);
            char last = s.charAt(s.length() - 1);
            if (".?!".indexOf(last) < 0) r.add("linguistic", "sentence lacks final punctuation: " + s, true);
            if (s.contains("  ") || s.contains(" ,") || s.contains(" .")) r.add("linguistic", "spacing error: " + s, true);
            if (BAD_A.matcher(s).find() || BAD_AN.matcher(s).find()) r.add("linguistic", "article agreement: " + s, true);
            var dm = DOUBLE_WORD.matcher(s);
            while (dm.find()) if (!dm.group(1).equalsIgnoreCase("that") && !dm.group(1).equalsIgnoreCase("had")) { r.add("linguistic", "repeated word '" + dm.group(1) + "': " + s, true); break; }
            if (!seenSentences.add(s.toLowerCase(Locale.ROOT))) r.add("variety", "sentence repeated within output: " + s, true);
        }
        // ---- character consistency: constructions tagged with a register the speaker can't use
        for (RealizedOutput.Component comp : out.components) {
            ConstructionDef cd = ctx.lib.constructions.get(comp.constructionId());
            if (cd == null) continue;
            if (cd.tags.contains("crude") && ctx.style.get("crudeness") < 0.15) { r.add("character", cd.id + " too crude for speaker", true); r.banConstructions.add(cd.id); }
            if (cd.tags.contains("formal_only") && ctx.style.get("formality") < 0.3) { r.add("character", cd.id + " too formal for speaker", true); r.banConstructions.add(cd.id); }
            if (cd.tags.contains("warm") && ctx.style.get("hostility") > 0.65) { r.add("character", cd.id + " too warm for hostile speaker", true); r.banConstructions.add(cd.id); }
        }
        // ---- variety and continuity
        String text = out.text();
        if (ctx.req.speaker.history.saidRecently(text, ctx.config.historyWindow)) {
            r.add("variety", "exact repetition of a recent line", true);
            for (RealizedOutput.Component c : out.components) r.banConstructions.add(c.constructionId());
        }
        // ---- presentation
        int max = ctx.req.constraints.maxChars; if (goal.maxChars > 0) max = Math.min(max, goal.maxChars);
        if (text.length() > max) {
            r.add("presentation", "length " + text.length() + " > " + max, true);
            List<PlanNode> lin = plan.linearize();
            for (int i = lin.size() - 1; i >= 0; i--) if (!lin.get(i).required) { r.dropNodes.add(lin.get(i).id); break; }
        }
        if (out.utterances.size() > ctx.req.constraints.maxUtterances) {
            r.add("presentation", "too many utterances", true);
            List<PlanNode> lin = plan.linearize();
            for (int i = lin.size() - 1; i >= 0; i--) if (!lin.get(i).required) { r.dropNodes.add(lin.get(i).id); break; }
        }
        if (out.utterances.isEmpty()) r.add("presentation", "no output", false);
        // map repairable sentence-level failures to banning the construction that produced it
        if (!r.passes() && r.banConstructions.isEmpty() && r.dropNodes.isEmpty())
            for (RealizedOutput.Component c : out.components) if (c.lexChoices() != null) r.banConstructions.add(c.constructionId());
        return r;
    }

    private static char firstLetter(String s) { for (char c : s.toCharArray()) if (Character.isLetterOrDigit(c)) return c; return 'A'; }
    private static boolean sameArgs(Proposition a, Proposition b) {
        if (!a.args.keySet().equals(b.args.keySet())) return false;
        for (String k : a.args.keySet()) {
            Object x = a.args.get(k), y = b.args.get(k);
            String xi = x instanceof Referent r ? r.id : x instanceof Proposition p ? p.id : String.valueOf(x);
            String yi = y instanceof Referent r ? r.id : y instanceof Proposition p ? p.id : String.valueOf(y);
            if (!xi.equals(yi)) return false;
        }
        return true;
    }
    private static PlanNode findNode(DiscoursePlan p, String id) { for (PlanNode n : p.all()) if (n.id.equals(id)) return n; return null; }
}
