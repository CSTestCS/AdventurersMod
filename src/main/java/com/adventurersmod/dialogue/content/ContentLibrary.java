package com.adventurersmod.dialogue.content;

import com.google.gson.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.regex.*;

/**
 * All data-driven dialogue content. Documents are merged in load order; later definitions with the same
 * id override earlier ones (so content packs/datapacks can extend or replace behaviour).
 * Document shape: {"moves":[...], "goals":[...], "strategies":[...], "constructions":[...],
 *                  "lexicon":{"en_us":{key:[alts]}}, "predicates":{"en_us":{pred:[frames]}}}
 */
public final class ContentLibrary {
    public final Map<String, MoveDef> moves = new LinkedHashMap<>();
    public final Map<String, GoalDef> goals = new LinkedHashMap<>();
    public final Map<String, StrategyDef> strategies = new LinkedHashMap<>();
    public final Map<String, ConstructionDef> constructions = new LinkedHashMap<>();
    /** locale -> key -> alternatives */
    public final Map<String, Map<String, List<LexEntry>>> lexicon = new HashMap<>();
    /** locale -> predicate -> frames */
    public final Map<String, Map<String, List<PredicateFrame>>> predicates = new HashMap<>();
    /** locale -> lemma -> irregular forms / noun data (supplied to the language pack) */
    public final Map<String, JsonObject> morphology = new HashMap<>();
    private final Map<String, List<ConstructionDef>> constructionIndex = new HashMap<>();
    private final Map<String, List<StrategyDef>> strategyIndex = new HashMap<>();
    public final List<String> loadErrors = new ArrayList<>();

    public void load(String sourceName, Reader reader) {
        try {
            JsonObject root = JsonParser.parseReader(reader).getAsJsonObject();
            load(sourceName, root);
        } catch (Exception e) {
            loadErrors.add(sourceName + ": " + e.getMessage());
        }
    }

    public void load(String sourceName, JsonObject root) {
        each(sourceName, root, "moves", o -> { MoveDef d = new MoveDef(o); moves.put(d.id, d); });
        each(sourceName, root, "goals", o -> { GoalDef d = new GoalDef(o); goals.put(d.id, d); });
        each(sourceName, root, "strategies", o -> { StrategyDef d = new StrategyDef(o); strategies.put(d.id, d); });
        each(sourceName, root, "constructions", o -> { ConstructionDef d = new ConstructionDef(o); constructions.put(d.id, d); });
        if (root.has("lexicon")) for (var loc : root.getAsJsonObject("lexicon").entrySet()) {
            Map<String, List<LexEntry>> lx = lexicon.computeIfAbsent(loc.getKey(), k -> new HashMap<>());
            for (var e : loc.getValue().getAsJsonObject().entrySet()) {
                try {
                    List<LexEntry> alts = new ArrayList<>();
                    JsonElement v = e.getValue();
                    String key = e.getKey(); boolean append = key.startsWith("+");
                    if (append) key = key.substring(1);
                    if (v.isJsonArray()) v.getAsJsonArray().forEach(x -> alts.add(new LexEntry(x))); else alts.add(new LexEntry(v));
                    if (append) lx.computeIfAbsent(key, k -> new ArrayList<>()).addAll(alts); else lx.put(key, alts);
                } catch (Exception ex) { loadErrors.add(sourceName + ": lexicon " + e.getKey() + ": " + ex.getMessage()); }
            }
        }
        if (root.has("predicates")) for (var loc : root.getAsJsonObject("predicates").entrySet()) {
            Map<String, List<PredicateFrame>> pm = predicates.computeIfAbsent(loc.getKey(), k -> new HashMap<>());
            for (var e : loc.getValue().getAsJsonObject().entrySet()) {
                try {
                    List<PredicateFrame> frames = new ArrayList<>(); int i = 0;
                    for (JsonElement f : e.getValue().getAsJsonArray()) frames.add(new PredicateFrame(e.getKey(), i++, f.getAsJsonObject()));
                    pm.put(e.getKey(), frames);
                } catch (Exception ex) { loadErrors.add(sourceName + ": predicate " + e.getKey() + ": " + ex.getMessage()); }
            }
        }
        if (root.has("morphology")) for (var loc : root.getAsJsonObject("morphology").entrySet()) {
            JsonObject m = morphology.computeIfAbsent(loc.getKey(), k -> new JsonObject());
            for (var e : loc.getValue().getAsJsonObject().entrySet()) {
                if (m.has(e.getKey()) && m.get(e.getKey()).isJsonObject() && e.getValue().isJsonObject())
                    for (var x : e.getValue().getAsJsonObject().entrySet()) m.getAsJsonObject(e.getKey()).add(x.getKey(), x.getValue());
                else m.add(e.getKey(), e.getValue());
            }
        }
        reindex();
    }

    private void each(String src, JsonObject root, String key, java.util.function.Consumer<JsonObject> f) {
        if (!root.has(key)) return;
        for (JsonElement e : root.getAsJsonArray(key)) {
            try { f.accept(e.getAsJsonObject()); } catch (Exception ex) { loadErrors.add(src + ": " + key + ": " + ex.getMessage() + " in " + e); }
        }
    }

    private void reindex() {
        constructionIndex.clear(); strategyIndex.clear();
        for (ConstructionDef c : constructions.values()) constructionIndex.computeIfAbsent(c.locale + "|" + c.accepts, k -> new ArrayList<>()).add(c);
        for (StrategyDef s : strategies.values()) strategyIndex.computeIfAbsent(s.goal, k -> new ArrayList<>()).add(s);
    }

    public List<ConstructionDef> constructionsFor(String locale, String accepts) {
        return constructionIndex.getOrDefault(locale + "|" + accepts, List.of());
    }
    public List<StrategyDef> strategiesFor(String goal) { return strategyIndex.getOrDefault(goal, List.of()); }
    public List<LexEntry> lex(String locale, String key) {
        Map<String, List<LexEntry>> m = lexicon.get(locale);
        return m == null ? List.of() : m.getOrDefault(key, List.of());
    }
    public List<PredicateFrame> frames(String locale, String predicate) {
        Map<String, List<PredicateFrame>> m = predicates.get(locale);
        return m == null ? List.of() : m.getOrDefault(predicate, List.of());
    }

    /** Loads bundled default content from the classpath. */
    public static ContentLibrary loadDefaults() {
        ContentLibrary lib = new ContentLibrary();
        for (String f : DEFAULT_FILES) {
            InputStream in = ContentLibrary.class.getResourceAsStream("/dialogue/" + f);
            if (in == null) { lib.loadErrors.add("missing bundled file " + f); continue; }
            try (Reader r = new InputStreamReader(in, StandardCharsets.UTF_8)) { lib.load(f, r); } catch (IOException e) { lib.loadErrors.add(f + ": " + e); }
        }
        return lib;
    }
    public static final List<String> DEFAULT_FILES = List.of("core_moves.json", "core_goals.json", "core_strategies.json",
        "en_us/morphology.json", "en_us/lexicon.json", "en_us/predicates.json", "en_us/constructions.json");

    // ---------------------------------------------------------------- authoring diagnostics
    private static final Pattern TOKEN = Pattern.compile("\\{(lex):([a-zA-Z0-9_.\\-]+)}");

    /** Static content validation: unknown references, recursion cycles, unreachable or unused content. */
    public List<String> lint() {
        List<String> issues = new ArrayList<>(loadErrors);
        Set<String> usedLex = new HashSet<>(), usedMoves = new HashSet<>();
        for (StrategyDef s : strategies.values()) {
            if (!goals.containsKey(s.goal)) issues.add("strategy " + s.id + " targets unknown goal " + s.goal);
            walk(s.units, n -> {
                usedMoves.add(n.move);
                if (!moves.containsKey(n.move)) issues.add("strategy " + s.id + " uses unknown move " + n.move);
                GoalDef g = goals.get(s.goal);
                if (g != null && n.bind != null && !n.bind.startsWith("@") && !g.required.contains(n.bind) && !g.optional.contains(n.bind))
                    issues.add("strategy " + s.id + " binds role '" + n.bind + "' not declared by goal " + g.id);
            });
        }
        for (GoalDef g : goals.values()) if (strategiesFor(g.id).isEmpty()) issues.add("goal " + g.id + " has no strategies (unreachable)");
        for (String loc : lexicon.keySet()) {
            for (ConstructionDef c : constructions.values()) {
                if (!c.locale.equals(loc)) continue;
                if (!moves.containsKey(c.accepts) && !c.level.equals("relation")) issues.add("construction " + c.id + " accepts unknown move " + c.accepts);
                for (ConstructionDef.Part p : c.parts) if (p.kind.equals("lex") && !p.value.contains("$")) {
                    usedLex.add(p.value);
                    if (lex(loc, p.value).isEmpty()) issues.add("construction " + c.id + " references missing lexicon key " + p.value);
                }
            }
            for (MoveDef m : moves.values()) if (constructionsFor(loc, m.id).isEmpty() && usedMoves.contains(m.id))
                issues.add("move " + m.id + " has no " + loc + " construction");
            // lexical recursion cycles
            Map<String, List<LexEntry>> lx = lexicon.get(loc);
            for (String key : lx.keySet()) {
                if (cycle(lx, key, new ArrayDeque<>(), usedLex)) issues.add("lexicon cycle through " + key + " (" + loc + ")");
            }
        }
        for (MoveDef m : moves.values()) if (!usedMoves.contains(m.id) && !PLANNER_MOVES.contains(m.id)) issues.add("move " + m.id + " is never used by a strategy or operator");
        return issues;
    }
    /** Moves the planner may insert by itself through generic operators. */
    public static final Set<String> PLANNER_MOVES = Set.of("greet", "farewell", "react", "aside", "joke", "elaborate", "check_awareness", "address_name", "uncertainty");

    private boolean cycle(Map<String, List<LexEntry>> lx, String key, Deque<String> stack, Set<String> used) {
        if (stack.contains(key)) return true;
        List<LexEntry> alts = lx.get(key); if (alts == null) return false;
        stack.push(key);
        for (LexEntry e : alts) {
            Matcher m = TOKEN.matcher(e.text);
            while (m.find()) { used.add(m.group(2)); if (cycle(lx, m.group(2), stack, used)) { stack.pop(); return true; } }
        }
        stack.pop(); return false;
    }
    private static void walk(List<StrategyDef.NodeTemplate> ns, java.util.function.Consumer<StrategyDef.NodeTemplate> f) {
        for (var n : ns) { f.accept(n); walk(n.children, f); }
    }
}
