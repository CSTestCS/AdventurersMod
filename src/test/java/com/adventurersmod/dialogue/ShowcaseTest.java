package com.adventurersmod.dialogue;

import static org.junit.jupiter.api.Assertions.*;
import com.adventurersmod.dialogue.character.*;
import com.adventurersmod.dialogue.context.*;
import com.adventurersmod.dialogue.engine.*;
import com.adventurersmod.dialogue.semantic.*;
import java.util.*;
import java.util.function.Consumer;
import org.junit.jupiter.api.Test;

/** Exercises every core goal with contrasting characters; asserts no fallbacks and prints samples. */
class ShowcaseTest {
    static final Referent ALEX = Fixtures.player();
    static Referent we(SpeakerState s) { return Referent.of(s.self.id, Referent.Kind.GROUP).attr("self", "true").attr("group", "true").pronoun("we").build(); }
    static Referent ref(String id, Referent.Kind k, String noun) { return Referent.of(id, k).noun(noun).build(); }
    static Proposition prop(String id, String pred, Object... kv) {
        Proposition.Builder b = Proposition.of(pred).id(id).epistemic(Epistemic.firsthand(1));
        for (int i = 0; i < kv.length; i += 2) b.arg((String) kv[i], kv[i + 1]);
        return b.build();
    }

    record Scenario(String name, String goal, Consumer<DialogueRequest> setup) {}

    DialogueRequest base(SpeakerState sp, String goal, long seed) {
        DialogueRequest r = new DialogueRequest();
        r.goalId = goal; r.speaker = sp; r.listener = new ListenerState(); r.listener.self = ALEX; r.listener.isPlayer = true;
        r.constraints.seed = seed; return r;
    }
    void know(DialogueRequest r, String role, Proposition p) { r.speaker.knowledge.learn(p); r.bindings.put(role, p); }

    @Test void allGoalsRealize() {
        DialogueEngine e = Fixtures.engine();
        Referent ruins = Referent.of("s:ruins", Referent.Kind.STRUCTURE).noun("ruins").plural(true).attr("plural_noun", "ruins").attr("visible", "true").build();
        List<Scenario> scenarios = List.of(
            new Scenario("introduce", "introduce_self", r -> {
                Referent self = r.speaker.self;
                know(r, "identity", prop("p:name", "is_named", "theme", self, "name", self.name));
                know(r, "occupation", prop("p:occ", "occupation", "theme", self, "role", ref("role:hunter", Referent.Kind.ABSTRACT, "hunter")));
                know(r, "home", prop("p:home", "live_at", "theme", self, "place", Referent.of("v:oak", Referent.Kind.PLACE).name("Oakvale").noun("village").build()));
                Proposition build = Proposition.of("build").id("p:b").arg("agent", self).arg("theme", Referent.of("t:tower", Referent.Kind.THING).noun("tower").modifier("big").build()).build();
                know(r, "dream", prop("p:dream", "dream", "experiencer", self, "theme", build));
            }),
            new Scenario("extort", "demand_payment", r -> {
                Referent w = we(r.speaker);
                r.bindings.put("demand", prop("p:give", "give", "agent", ALEX, "recipient", r.speaker.self, "theme", Referent.of("i:em", Referent.Kind.THING).noun("emerald").count(10).build()));
                Proposition hurt = Proposition.of("hurt").id("p:hurt").arg("agent", w).arg("patient", ALEX).build();
                r.bindings.put("threat", hurt);
                know(r, "reason", prop("p:hungry", "need", "experiencer", w, "theme", ref("i:food", Referent.Kind.THING, "food")));
                r.listener.relationship.hostility = 0.8; r.listener.relationship.familiarity = 0;
            }),
            new Scenario("debate", "debate_risk", r -> {
                know(r, "opinion", Proposition.of("risk").id("p:risk").arg("place", ruins).arg("state", "too_dangerous").epistemic(Epistemic.inferred(0.7)).build());
                know(r, "reason", prop("p:saw_sk", "saw", "experiencer", r.speaker.self, "theme", Referent.of("m:sk", Referent.Kind.CREATURE).noun("skeleton").count(4).build(), "place", ruins)
                    .toBuilder().tense(Proposition.Tense.PAST).build());
                r.bindings.put("proposal", prop("p:leave", "leave", "agent", we(r.speaker), "place", ruins));
                r.listener.relationship.familiarity = 0.7; r.listener.relationship.affection = 0.6;
            }),
            new Scenario("wonder", "wonder_unknown", r -> {
                Referent beast = Referent.of("m:glowbeast", Referent.Kind.CREATURE).noun("glowing beast").attr("visible", "true").build();
                r.bindings.put("unknown", beast);
                r.bindings.put("question", Proposition.of("is_kind").id("q:kind").arg("theme", beast).arg("kind", "?").tag("wh:kind").build());
            }),
            new Scenario("mourn", "mourn", r -> {
                Referent mara = Referent.of("npc:mara", Referent.Kind.PERSON).name("Mara").noun("woman").pronoun("she").attr("relation_to_speaker", "friend").build();
                know(r, "death", prop("p:died", "died", "patient", mara, "place", ref("pl:swamp", Referent.Kind.PLACE, "swamp")).toBuilder().tense(Proposition.Tense.PAST).build());
                know(r, "cause", prop("p:killed", "killed", "agent", Referent.of("m:witch", Referent.Kind.CREATURE).noun("witch").build(), "patient", mara).toBuilder().tense(Proposition.Tense.PAST).build());
                r.speaker.mood.set(Mood.GRIEF, 0.9);
            }),
            new Scenario("accept", "accept_task", r -> know(r, "task", prop("p:gather", "gather", "agent", r.speaker.self, "theme", ref("i:wood", Referent.Kind.THING, "wood")))),
            new Scenario("refuse", "refuse_task", r -> {
                know(r, "task", prop("p:enter", "enter", "agent", r.speaker.self, "place", ruins));
                know(r, "reason", prop("p:scared", "feel", "experiencer", r.speaker.self, "state", "scared"));
            }),
            new Scenario("smalltalk", "small_talk", r -> {
                know(r, "topic", Proposition.of("weather").id("p:rain").arg("state", "rain").aspect(Proposition.Aspect.PROGRESSIVE).epistemic(Epistemic.firsthand(1)).build());
                r.bindings.put("question", prop("q:likerain", "like", "experiencer", ALEX, "theme", Referent.of("w:rain", Referent.Kind.ABSTRACT).noun("rain").attr("generic", "true").build()));
                know(r, "opinion", prop("p:likerain", "like", "experiencer", r.speaker.self, "theme", Referent.of("w:rain", Referent.Kind.ABSTRACT).noun("rain").attr("generic", "true").build()));
            }),
            new Scenario("trade", "offer_trade", r -> {
                r.bindings.put("offer", prop("p:trade", "trade", "agent", r.speaker.self, "recipient", ALEX, "theme", Referent.of("i:apple", Referent.Kind.THING).noun("apple").count(3).build(),
                    "price", Referent.of("i:em1", Referent.Kind.THING).noun("emerald").count(1).build()));
                know(r, "reason", prop("p:surplus", "have", "possessor", r.speaker.self, "theme", Referent.of("i:apples", Referent.Kind.THING).noun("apple").count(30).build()));
            }),
            new Scenario("attacked", "react_attacked", r -> {
                r.bindings.put("attack", Proposition.of("attacked").id("q:why").arg("agent", ALEX).arg("patient", r.speaker.self).tense(Proposition.Tense.PAST).tag("wh:reason").build());
                r.bindings.put("threat", Proposition.of("hurt").id("p:retal").arg("agent", r.speaker.self).arg("patient", ALEX).build());
                r.bindings.put("plea", prop("p:stop", "leave", "agent", ALEX));
                r.speaker.mood.set(Mood.ANGER, 0.7).set(Mood.FEAR, 0.4);
                r.situationValues.put("urgency", 0.8);
            }),
            new Scenario("gear", "comment_gear", r -> {
                Referent newSword = Referent.of("i:newsword", Referent.Kind.THING).noun("sword").modifier("diamond").attr("visible", "true").build();
                Referent oldSword = Referent.of("i:oldsword", Referent.Kind.THING).noun("sword").owner(r.speaker.self.id).build();
                know(r, "comparison", prop("p:better", "better_than", "theme", newSword, "other", oldSword));
            }),
            new Scenario("news", "share_news", r -> {
                Referent bram = Referent.of("npc:bram", Referent.Kind.PERSON).name("Bram").noun("miner").pronoun("he").build();
                know(r, "news", Proposition.of("found").id("p:found").arg("agent", bram).arg("theme", ref("i:dia", Referent.Kind.THING, "diamond").toBuilder().plural(true).build())
                    .arg("place", Fixtures.mine).tense(Proposition.Tense.PAST).epistemic(Epistemic.reported(0.7, "Ilsa")).build());
            })
        );
        Map<String, Personality> people = new LinkedHashMap<>();
        people.put("bold", Fixtures.bold()); people.put("timid", Fixtures.timid());
        int fallbacks = 0;
        for (Scenario sc : scenarios) {
            for (var person : people.entrySet()) {
                for (long seed = 0; seed < 4; seed++) {
                    SpeakerState sp = Fixtures.speaker(person.getKey().equals("bold") ? "Bram" : "Wren", person.getValue(), new Mood());
                    DialogueRequest r = base(sp, sc.goal(), seed * 7 + sc.name().hashCode());
                    sc.setup().accept(r);
                    DialogueResult res = e.preview(r, true);
                    System.out.printf("[%s/%s] %s%s%n", sc.name(), person.getKey(), res.text(), res.fallback ? "   <<FALLBACK " + res.validationIssues + ">>" : "");
                    if (res.fallback) { fallbacks++; if (seed == 0) System.out.println(res.trace.toString().lines().filter(l -> l.contains("fail") || l.contains("reject") || l.contains("blocked")).limit(25).reduce("", (a, b) -> a + "\n      " + b)); }
                }
            }
        }
        assertEquals(0, fallbacks, "fallbacks occurred");
    }
}
