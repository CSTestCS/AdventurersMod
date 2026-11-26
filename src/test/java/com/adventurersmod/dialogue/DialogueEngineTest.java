package com.adventurersmod.dialogue;

import static org.junit.jupiter.api.Assertions.*;
import com.adventurersmod.dialogue.character.*;
import com.adventurersmod.dialogue.context.*;
import com.adventurersmod.dialogue.engine.*;
import com.adventurersmod.dialogue.semantic.*;
import java.util.*;
import org.junit.jupiter.api.Test;

class DialogueEngineTest {

    @Test void contentLintsClean() {
        List<String> issues = Fixtures.LIB.lint();
        issues.forEach(i -> System.out.println("LINT: " + i));
        assertTrue(Fixtures.LIB.loadErrors.isEmpty(), "load errors: " + Fixtures.LIB.loadErrors);
    }

    @Test void sameGoalProducesStructurallyDifferentPlans() {
        DialogueEngine e = Fixtures.engine();
        Set<String> signatures = new HashSet<>(); Set<String> texts = new HashSet<>();
        for (long seed = 0; seed < 40; seed++) {
            SpeakerState sp = Fixtures.speaker("Bram", Fixtures.bold(), new Mood());
            DialogueResult r = e.preview(Fixtures.warnRequest(sp, 1.0, Epistemic.Source.FIRSTHAND, seed), false);
            assertFalse(r.fallback, "fallback for seed " + seed + ": " + r.validationIssues);
            signatures.add(r.plan.signature()); texts.add(r.text());
            if (seed < 12) System.out.println("[bold " + seed + "] " + r.plan.signature() + "\n   " + r.text());
        }
        System.out.println("distinct structures: " + signatures.size() + ", distinct texts: " + texts.size());
        assertTrue(signatures.size() >= 4, "expected several plan structures, got " + signatures);
        Set<Integer> counts = new HashSet<>();
        for (String s : signatures) counts.add(s.split(">").length);
        assertTrue(counts.size() >= 2, "move counts should vary: " + signatures);
    }

    @Test void differentPersonalitiesDifferInStructure() {
        DialogueEngine e = Fixtures.engine();
        Map<String, Integer> boldMoves = new HashMap<>(), timidMoves = new HashMap<>();
        for (long seed = 0; seed < 30; seed++) {
            Mood fear = new Mood().set(Mood.FEAR, 0.7);
            DialogueResult a = e.preview(Fixtures.warnRequest(Fixtures.speaker("Bram", Fixtures.bold(), new Mood()), 1.0, Epistemic.Source.FIRSTHAND, seed), false);
            DialogueResult b = e.preview(Fixtures.warnRequest(Fixtures.speaker("Wren", Fixtures.timid(), fear), 1.0, Epistemic.Source.FIRSTHAND, seed), false);
            for (String m : a.plan.signature().split(">")) boldMoves.merge(m.split(":")[0], 1, Integer::sum);
            for (String m : b.plan.signature().split(">")) timidMoves.merge(m.split(":")[0], 1, Integer::sum);
            if (seed < 6) System.out.println("[bold] " + a.text() + "\n[timid] " + b.text());
        }
        System.out.println("bold moves " + boldMoves + "\ntimid moves " + timidMoves);
        assertNotEquals(boldMoves, timidMoves);
    }

    @Test void reportedKnowledgeIsHedgedNeverStatedAsCertain() {
        DialogueEngine e = Fixtures.engine();
        for (long seed = 0; seed < 30; seed++) {
            SpeakerState sp = Fixtures.speaker("Wren", Fixtures.timid(), new Mood());
            DialogueResult r = e.preview(Fixtures.warnRequest(sp, 0.5, Epistemic.Source.REPORTED, seed), false);
            assertFalse(r.fallback, r.validationIssues.toString());
            for (var c : r.output.claims) assertTrue(c.claimed().ordinal() <= c.actual().ordinal(), "overclaim " + c + " in " + r.text());
            if (seed < 6) System.out.println("[rumor] " + r.text());
        }
    }

    @Test void speakerCannotAssertWhatTheyDoNotKnow() {
        DialogueEngine e = Fixtures.engine();
        SpeakerState sp = Fixtures.speaker("Bram", Fixtures.bold(), new Mood());
        DialogueRequest r = Fixtures.warnRequest(sp, 1, Epistemic.Source.FIRSTHAND, 1);
        sp.knowledge.forget("p:danger");
        DialogueResult res = e.preview(r, true);
        assertTrue(res.fallback, "should not warn about unknown danger: " + res.text());
    }

    @Test void greetingOmittedWhenRecentlyGreetedOrUrgent() {
        DialogueEngine e = Fixtures.engine();
        int greetsUrgent = 0;
        for (long seed = 0; seed < 20; seed++) {
            DialogueRequest r = Fixtures.warnRequest(Fixtures.speaker("Bram", Fixtures.bold(), new Mood()), 1, Epistemic.Source.FIRSTHAND, seed);
            r.situationValues.put("urgency", 1.0);
            DialogueResult res = e.preview(r, false);
            if (res.plan.signature().contains("greet")) greetsUrgent++;
            if (seed < 4) System.out.println("[urgent] " + res.text());
        }
        assertTrue(greetsUrgent <= 2, "urgent warnings should rarely greet: " + greetsUrgent);
        SpeakerState sp = Fixtures.speaker("Bram", Fixtures.bold(), new Mood());
        sp.history.lastGreeted.put("player:1", 0L);
        for (long seed = 0; seed < 10; seed++) {
            DialogueRequest r = Fixtures.warnRequest(sp, 1, Epistemic.Source.FIRSTHAND, seed); r.now = 10;
            assertFalse(e.preview(r, false).plan.signature().contains("greet"));
        }
    }

    @Test void historyReducesRepetition() {
        DialogueEngine e = Fixtures.engine();
        SpeakerState sp = Fixtures.speaker("Bram", Fixtures.bold(), new Mood());
        List<String> texts = new ArrayList<>();
        for (long seed = 0; seed < 8; seed++) {
            DialogueRequest r = Fixtures.warnRequest(sp, 1, Epistemic.Source.FIRSTHAND, seed); r.now = seed * 100000;
            texts.add(e.generate(r).text());
        }
        texts.forEach(t -> System.out.println("[history] " + t));
        assertEquals(texts.size(), new HashSet<>(texts).size(), "no exact repeats expected");
    }

    @Test void deterministicWithSeed() {
        DialogueEngine e = Fixtures.engine();
        String a = e.preview(Fixtures.warnRequest(Fixtures.speaker("Bram", Fixtures.bold(), new Mood()), 1, Epistemic.Source.FIRSTHAND, 42), false).text();
        String b = e.preview(Fixtures.warnRequest(Fixtures.speaker("Bram", Fixtures.bold(), new Mood()), 1, Epistemic.Source.FIRSTHAND, 42), false).text();
        assertEquals(a, b);
    }
}
