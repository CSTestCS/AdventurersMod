package com.adventurersmod.dialogue;

import com.adventurersmod.dialogue.character.*;
import com.adventurersmod.dialogue.content.ContentLibrary;
import com.adventurersmod.dialogue.context.*;
import com.adventurersmod.dialogue.engine.DialogueEngine;
import com.adventurersmod.dialogue.semantic.*;
import java.util.*;

/** Genre-neutral test fixtures (the scenario words are just data). */
final class Fixtures {
    static ContentLibrary LIB = ContentLibrary.loadDefaults();
    static DialogueEngine engine() { DialogueEngine e = new DialogueEngine(LIB); e.config.trace = true; return e; }

    static Referent me(String name) { return Referent.of("npc:" + name, Referent.Kind.PERSON).name(name).noun("hunter").pronoun("they").attr("self", "true").build(); }
    static Referent player() { return Referent.of("player:1", Referent.Kind.PERSON).name("Alex").noun("traveler").pronoun("they").build(); }
    static Referent zombies = Referent.of("mob:zombie_pack", Referent.Kind.CREATURE).noun("zombie").count(3).build();
    static Referent mine = Referent.of("place:old_mine", Referent.Kind.PLACE).noun("mine").modifier("old").attr("unique", "true").build();

    static SpeakerState speaker(String name, Personality p, Mood m) {
        SpeakerState s = new SpeakerState();
        s.self = me(name); s.personality = p; s.mood = m; s.voice = VoiceProfile.derive(p, new Random(name.hashCode()));
        return s;
    }
    static Personality bold() {
        return new Personality().set("extraversion", 0.85).set("agreeableness", 0.3).set("bravery", 0.9).set("pride", 0.8).set("humor", 0.7)
            .set("conscientiousness", 0.3).set("neuroticism", 0.2).set("openness", 0.6);
    }
    static Personality timid() {
        return new Personality().set("extraversion", 0.2).set("agreeableness", 0.85).set("bravery", 0.15).set("pride", 0.2).set("humor", 0.2)
            .set("conscientiousness", 0.8).set("neuroticism", 0.85).set("openness", 0.4);
    }
    static Proposition dangerProp(double conf, Epistemic.Source src) {
        return Proposition.of("danger").id("p:danger").arg("theme", zombies).arg("place", mine).epistemic(new Epistemic(src, conf, src == Epistemic.Source.REPORTED ? "Mara" : null, 0)).build();
    }
    static DialogueRequest warnRequest(SpeakerState sp, double conf, Epistemic.Source src, long seed) {
        Proposition danger = dangerProp(conf, src);
        sp.knowledge.learn(danger);
        Proposition saw = Proposition.of("saw").id("p:saw").arg("experiencer", sp.self).arg("theme", zombies).arg("place", mine).tense(Proposition.Tense.PAST).epistemic(Epistemic.firsthand(1)).build();
        if (src == Epistemic.Source.FIRSTHAND) sp.knowledge.learn(saw);
        Proposition avoid = Proposition.of("avoid").id("p:avoid").arg("agent", player()).arg("theme", mine).build();
        DialogueRequest r = new DialogueRequest();
        r.trigger = "danger_spotted"; r.speaker = sp;
        r.listener = new ListenerState(); r.listener.self = player(); r.listener.isPlayer = true;
        r.bindings.put("danger", danger);
        if (src == Epistemic.Source.FIRSTHAND) r.bindings.put("evidence", saw);
        r.bindings.put("response", avoid);
        r.constraints.seed = seed;
        return r;
    }
}
