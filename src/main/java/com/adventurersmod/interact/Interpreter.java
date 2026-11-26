package com.adventurersmod.interact;

import com.adventurersmod.adapter.*;
import com.adventurersmod.dialogue.engine.DialogueResult;
import com.adventurersmod.dialogue.semantic.*;
import com.adventurersmod.entity.Adventurer;
import com.adventurersmod.lore.WorldKnowledge;
import com.adventurersmod.persona.*;
import java.util.*;
import java.util.regex.*;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;

/**
 * Understanding what a player says in their own words. Utterances are mapped to communicative acts (greeting,
 * question about something, request, insult, compliment, threat, introduction...) with slots; the adventurer then
 * reacts from their own perspective — relationships shift, knowledge is looked up, and a reply is composed.
 */
public final class Interpreter {
    private Interpreter() {}
    private static Pattern p(String re) { return Pattern.compile(re, Pattern.CASE_INSENSITIVE); }

    static final Pattern GREET = p("^\\s*(hi|hello|hey|greetings|howdy|yo|good (morning|evening|day|afternoon)|well met)\\b");
    static final Pattern MY_NAME = p("\\b(?:my name is|my name's|i'm|i am|call me|they call me)\\s+([A-Za-z][\\w-]{1,20})\\b");
    static final Pattern WHO = p("\\b(who are you|your name|what do you do|what's your name|introduce yourself|who're you|what are you)\\b");
    static final Pattern NEWS = p("\\b(news|what's new|whats new|heard anything|anything (interesting|new)|rumou?rs?|gossip|what's going on|any word)\\b");
    static final Pattern HOW = p("\\b(how are you|how's it going|how are things|you ok|are you okay|how do you feel|how you doing)\\b");
    static final Pattern DOING = p("\\b(what are you doing|what're you doing|what are you up to|whatcha doing|busy\\?)");
    static final Pattern ABOUT = p("(?:know about|tell me about|heard (?:about|of)|what is an?|what is the|what's an?|what's the|what are|where is|where are|is (?:an?|the) |are )\\s*([a-z][a-z \\-']{1,40}?)(?:\\?|$| dangerous| safe| around| here| nearby)");
    static final Pattern INSULT = p("\\b(idiot|stupid|ugly|fool|dumb|moron|hate you|shut up|loser|useless|pathetic|coward)\\b");
    static final Pattern NICE = p("\\b(thanks?|thank you|nice|great|awesome|love you|cool|appreciate|good job|well done|brilliant|you're the best)\\b");
    static final Pattern THREAT = p("\\b(i'll kill you|i will kill you|give me your|hand over|or else|you're dead|your money|die\\b)");
    static final Pattern FOLLOW = p("\\b(follow me|come with me|come along|let's go)\\b");
    static final Pattern STAY = p("\\b(stay here|wait here|stay put|wait for me|stop following)\\b");
    static final Pattern TRADE = p("\\b(trade|buy|sell|barter|shop|what do you have)\\b");
    static final Pattern BYE = p("\\b(bye|goodbye|farewell|see you|later|gotta go)\\b");
    static final Pattern TASK = p("\\b(?:can you|could you|would you|please|go)\\s+(?:go\\s+)?(gather|chop|cut|get|collect|mine|dig|quarry|hunt|build|guard|protect|farm|harvest|explore|scout)\\b");

    public static DialogueResult respond(Adventurer a, ServerPlayer pl, ServerLevel level, String text) {
        RelationshipRecord r = a.persona.relationOrNew(pl.getUUID(), pl.getName().getString(), true, a.now());
        r.lastSeen = a.now();
        Matcher m;
        if ((m = MY_NAME.matcher(text)).find() && !m.group(1).equalsIgnoreCase("not") && !m.group(1).equalsIgnoreCase("sorry")) {
            r.name = capitalize(m.group(1)); r.familiarity = Math.max(r.familiarity, 0.12);
            return DialogueService.converse(a, pl, level, r.nameKnownToThem ? "greet" : "introduce_self", DialogueService.introduceBindings(a));
        }
        if (THREAT.matcher(text).find()) {
            r.nudge("hostility", 0.25); r.nudge("fear", 0.2 * (1 - a.persona.trait("bravery"))); r.nudge("trust", -0.2);
            var mood = a.persona.moodObj(); double brave = a.persona.trait("bravery");
            mood.add(brave > 0.5 ? "anger" : "fear", 0.5); a.persona.storeMood(mood);
            if (brave < 0.45) return DialogueService.converse(a, pl, level, "plead", Map.of("plea", Proposition.of("leave").id("plea:leave").arg("agent", Semantics.person(a, pl)).build()));
            Proposition threat = Proposition.of("hurt").id("counter:" + pl.getUUID()).arg("agent", Semantics.self(a)).arg("patient", Semantics.person(a, pl)).build();
            return DialogueService.converse(a, pl, level, "demand_payment", Map.of("demand", Proposition.of("leave").id("demand:leave").arg("agent", Semantics.person(a, pl)).build(), "threat", threat));
        }
        if (INSULT.matcher(text).find()) {
            r.nudge("affection", -0.12); r.nudge("respect", -0.05); r.nudge("hostility", 0.1 * (1.2 - a.persona.trait("agreeableness")));
            var mood = a.persona.moodObj(); mood.add("anger", 0.3 * (1 - a.persona.trait("agreeableness")) + 0.1); mood.add("sadness", 0.2 * a.persona.trait("neuroticism")); a.persona.storeMood(mood);
            if (a.persona.trait("agreeableness") < 0.5) return DialogueService.converse(a, pl, level, "dismiss", Map.of());
            Proposition hurt = Proposition.of("feel").id("self:feel").arg("experiencer", Semantics.self(a)).arg("state", "hurt").epistemic(Epistemic.CERTAIN).build();
            return DialogueService.converse(a, pl, level, "answer", Map.of("answer", hurt));
        }
        if (BYE.matcher(text).find()) return DialogueService.converse(a, pl, level, "farewell", Map.of());
        if (FOLLOW.matcher(text).find()) return TaskNegotiation.propose(a, pl, level, "FOLLOW");
        if (STAY.matcher(text).find()) return TaskNegotiation.propose(a, pl, level, "STAY");
        if ((m = TASK.matcher(text)).find()) {
            String t = switch (m.group(1).toLowerCase(Locale.ROOT)) {
                case "gather", "chop", "cut", "get", "collect" -> text.toLowerCase(Locale.ROOT).contains("stone") ? "QUARRY" : "CHOP";
                case "mine", "dig", "quarry" -> text.toLowerCase(Locale.ROOT).contains("ore") ? "MINE" : "QUARRY";
                case "hunt" -> "HUNT"; case "build" -> "BUILD"; case "guard", "protect" -> "GUARD"; case "farm", "harvest" -> "FARM"; default -> "EXPLORE";
            };
            return TaskNegotiation.propose(a, pl, level, t);
        }
        if (TRADE.matcher(text).find()) return DialogueService.converse(a, pl, level, "offer_trade", Trading.offerBindings(a, pl, level));
        if (WHO.matcher(text).find()) return DialogueService.converse(a, pl, level, "introduce_self", DialogueService.introduceBindings(a));
        if (NEWS.matcher(text).find()) {
            Proposition news = DialogueService.pickNews(a, pl, level);
            return DialogueService.converse(a, pl, level, "share_news", news == null ? Map.of() : Map.of("news", news));
        }
        if (HOW.matcher(text).find()) {
            Proposition feel = Semantics.feelFact(a);
            if (feel == null) feel = Proposition.of("feel").id("self:feel").arg("experiencer", Semantics.self(a)).arg("state", "happy").epistemic(Epistemic.CERTAIN).build();
            return DialogueService.converse(a, pl, level, "answer", Map.of("answer", feel));
        }
        if (DOING.matcher(text).find()) return DialogueService.converse(a, pl, level, "answer", Map.of("answer", Semantics.doingFact(a)));
        if ((m = ABOUT.matcher(text.trim())).find()) return answerAbout(a, pl, level, m.group(1).trim());
        if (NICE.matcher(text).find()) {
            r.nudge("affection", 0.06); r.nudge("trust", 0.02);
            var mood = a.persona.moodObj(); mood.add("joy", 0.2); a.persona.storeMood(mood);
            return DialogueService.converse(a, pl, level, "thank", Map.of("favor", Semantics.thing("favor:kind", "kindness", null)));
        }
        if (GREET.matcher(text).find()) {
            Map<String, Object> b = new HashMap<>(); Proposition feel = Semantics.feelFact(a); if (feel != null) b.put("mood_fact", feel);
            return DialogueService.converse(a, pl, level, "greet", b);
        }
        // Didn't follow: a polite or blunt admission, depending on the person.
        return DialogueService.converse(a, pl, level, "answer_unknown", Map.of("topic", Semantics.thing("topic:that", "that", null)));
    }

    /** Answer from the adventurer's own knowledge, honestly hedged; admit ignorance otherwise. */
    static DialogueResult answerAbout(Adventurer a, ServerPlayer pl, ServerLevel level, String topic) {
        String t = topic.toLowerCase(Locale.ROOT).replaceAll("^(an?|the) ", "").replaceAll("s$", "");
        ThingKnowledge best = null;
        for (ThingKnowledge k : a.persona.lore.values()) {
            String n = k.name == null ? "" : k.name.toLowerCase(Locale.ROOT);
            String path = WorldKnowledge.path(k.key).replace('_', ' ');
            if (n.equals(t) || n.startsWith(t) || path.contains(t) || (t.length() > 3 && n.contains(t))) { if (best == null || k.confidence > best.confidence) best = k; }
        }
        if (best != null) {
            Proposition fact = null;
            if (best.dangerous()) fact = Semantics.dangerFact(best);
            else if (best.key.startsWith("structure:") && best.loot > 0.3) fact = Semantics.lootFact(best);
            else if (best.key.startsWith("structure:") && best.confidence > 0.3) fact = Semantics.safeFact(best);
            else if (best.key.startsWith("entity:") && best.confidence > 0.25) fact = Proposition.of("strong").id("lore:weak:" + best.key).arg("theme", Semantics.kind(best)).negated(true).epistemic(Semantics.epistemic(best)).build();
            if (fact != null) {
                Map<String, Object> b = new HashMap<>(); b.put("answer", fact);
                DialogueResult res = DialogueService.converse(a, pl, level, "answer", b);
                if (!res.fallback) return res;
            }
        }
        for (var e : a.persona.relations.entrySet()) if (e.getValue().name != null && e.getValue().name.toLowerCase(Locale.ROOT).equals(t)) {
            RelationshipRecord rr = e.getValue();
            Referent who = Semantics.personByRecord(e.getKey(), rr, rr.name);
            String pred = rr.labels.contains("deceased") ? "died" : rr.affection > 0.6 ? "friend_of" : rr.rivalry > 0.5 ? "rival_of" : rr.hostility > 0.5 ? "enemy_of" : "friend_of";
            Proposition f = pred.equals("died") ? Proposition.of("died").id("death:" + e.getKey()).arg("patient", who).tense(Proposition.Tense.PAST).epistemic(Epistemic.CERTAIN).build()
                : Proposition.of(pred).id("rel:" + e.getKey()).arg("theme", Semantics.self(a)).arg("other", who).negated(pred.equals("friend_of") && rr.affection < 0.45).epistemic(Epistemic.CERTAIN).build();
            return DialogueService.converse(a, pl, level, "answer", Map.of("answer", f));
        }
        return DialogueService.converse(a, pl, level, "answer_unknown", Map.of("topic", Semantics.thing("topic:" + t, t, null)));
    }

    static String capitalize(String s) { return s.isEmpty() ? s : Character.toUpperCase(s.charAt(0)) + s.substring(1); }
}
