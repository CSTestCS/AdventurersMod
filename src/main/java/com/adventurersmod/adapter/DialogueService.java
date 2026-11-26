package com.adventurersmod.adapter;

import com.adventurersmod.AdventurersMod;
import com.adventurersmod.Config;
import com.adventurersmod.ai.*;
import com.adventurersmod.dialogue.character.*;
import com.adventurersmod.dialogue.content.ContentLibrary;
import com.adventurersmod.dialogue.context.*;
import com.adventurersmod.dialogue.engine.*;
import com.adventurersmod.dialogue.history.DialogueHistory;
import com.adventurersmod.dialogue.knowledge.KnowledgeBase;
import com.adventurersmod.dialogue.semantic.*;
import com.adventurersmod.entity.Adventurer;
import com.adventurersmod.lore.*;
import com.adventurersmod.persona.*;
import com.adventurersmod.world.Chronicle;
import java.util.*;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.*;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.*;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;

/**
 * Game-side driver of the dialogue engine: snapshot construction (speaker, listener, knowledge, history),
 * goal selection from game events, delivery to players, and application of structured effects.
 */
public final class DialogueService {
    private static DialogueEngine engine;
    /** Last generation result per adventurer, for /adventurers inspect (plan, components, trace). */
    public static final Map<UUID, DialogueResult> LAST = Collections.synchronizedMap(new WeakHashMap<>());
    public static boolean traceAll = false;

    public static void init() { engine = new DialogueEngine(ContentLibrary.loadDefaults()); }
    public static DialogueEngine engine() { if (engine == null) init(); return engine; }
    public static void setContent(ContentLibrary lib) { engine().setContent(lib); }

    // ======================================================================= snapshot construction
    public static DialogueRequest request(Adventurer a, Entity listener, ServerLevel level, String goal) {
        DialogueRequest r = new DialogueRequest();
        r.goalId = goal; r.trigger = goal; r.now = level.getGameTime();
        SpeakerState s = new SpeakerState();
        s.self = Semantics.self(a);
        s.personality = a.persona.personality();
        s.mood = a.persona.moodObj();
        s.voice = a.persona.voiceProfile();
        s.history = a.persona.historyView();
        s.knowledge = knowledge(a, level);
        s.attributes.put("health", (double) (a.getHealth() / a.getMaxHealth()));
        s.attributes.put("hunger", a.persona.needs.hunger());
        r.speaker = s;
        if (listener != null) {
            ListenerState l = new ListenerState();
            l.isPlayer = listener instanceof Player;
            l.self = Semantics.person(a, listener);
            RelationshipRecord rec = a.persona.relation(listener.getUUID());
            l.relationship = toRelationship(rec, a, listener);
            if (rec != null) l.model.knownPropositions.addAll(rec.told);
            if (listener instanceof Adventurer o) for (var k : o.persona.lore.values()) if (k.confidence > 0.4) { l.model.knownPropositions.add("lore:danger:" + k.key); l.model.knownPropositions.add("lore:loot:" + k.key); }
            l.audience = level.getEntitiesOfClass(Player.class, a.getBoundingBox().inflate(12)).size() + level.getEntitiesOfClass(Adventurer.class, a.getBoundingBox().inflate(8)).size() - 1;
            r.listener = l;
        }
        long t = level.getOverworldClockTime() % 24000;
        if (t < 3000) r.situation.add("morning"); else if (t > 12000 && t < 13500) r.situation.add("evening");
        if (level.isDarkOutside()) r.situation.add("night");
        if (level.isRaining()) r.situation.add("raining");
        if (!a.mind.perception.threats.isEmpty()) { r.situation.add("in_danger"); r.situationValues.put("urgency", Math.min(1, 0.4 + a.mind.perception.dangerLevel)); }
        r.constraints.channel = OutputConstraints.Channel.CONVERSATION;
        r.constraints.maxChars = 320;
        r.constraints.seed = a.getRandom().nextLong();
        return r;
    }

    static Relationship toRelationship(RelationshipRecord rec, Adventurer a, Entity listener) {
        Relationship rel = new Relationship();
        if (rec != null) {
            rel.familiarity = rec.familiarity; rel.trust = rec.trust; rel.affection = rec.affection; rel.respect = rec.respect; rel.fear = rec.fear;
            rel.rivalry = rec.rivalry; rel.hostility = rec.hostility; rel.obligation = rec.obligation; rel.labels.addAll(rec.labels);
        } else { rel.familiarity = 0; rel.trust = 0.35 + a.persona.trait("agreeableness") * 0.2; rel.affection = 0.35; }
        if (a.mind.group != null && a.mind.group.leader != null && a.mind.group.leader.equals(listener.getUUID())) rel.status = 0.4;
        return rel;
    }

    /** The speaker's own knowledge — never world truth. Built fresh as a consistent snapshot per request. */
    static KnowledgeBase knowledge(Adventurer a, ServerLevel level) {
        KnowledgeBase kb = new KnowledgeBase();
        kb.learn(Semantics.nameFact(a)); kb.learn(Semantics.occupationFact(a)); kb.learn(Semantics.doingFact(a));
        Optional.ofNullable(Semantics.homeFact(a)).ifPresent(kb::learn);
        Optional.ofNullable(Semantics.dreamFact(a)).ifPresent(kb::learn);
        Optional.ofNullable(Semantics.feelFact(a)).ifPresent(kb::learn);
        Optional.ofNullable(Semantics.weatherFact(level)).ifPresent(kb::learn);
        for (ThingKnowledge k : a.persona.lore.values()) {
            if (k.dangerous()) kb.learn(Semantics.dangerFact(k));
            if (k.key.startsWith("structure:") && k.loot > 0.3 && k.confidence > 0.2) kb.learn(Semantics.lootFact(k));
        }
        int i = 0;
        for (MemoryEvent m : a.persona.memories) { Proposition p = Semantics.memoryFact(a, m, i++); if (p != null) kb.learn(p); }
        for (var e : a.persona.relations.entrySet()) if (e.getValue().labels.contains("deceased")) {
            String killer = null;
            for (MemoryEvent m : a.persona.memories) if (e.getKey().equals(m.subject) && m.place != null) killer = m.place;
            kb.learn(Semantics.deathFact(e.getKey(), e.getValue().name, e.getValue(), killer));
        }
        return kb;
    }

    // ======================================================================= generation & delivery
    public static DialogueResult generate(Adventurer a, Entity listener, ServerLevel level, DialogueRequest r) {
        // Bound propositions carrying an epistemic status were constructed by game code from this adventurer's own
        // knowledge (lore, memories, perception), so they are the speaker's beliefs for this snapshot.
        for (Object v : r.bindings.values()) if (v instanceof Proposition p && p.epistemic != null && !r.speaker.knowledge.knows(p.id)) r.speaker.knowledge.learn(p);
        DialogueResult res = (traceAll ? engine().preview(r, true) : engine().generate(r));
        if (traceAll) engine().generate(r);
        LAST.put(a.getUUID(), res);
        if (!res.isEmpty()) {
            a.persona.absorbHistory(r.speaker.history, res.text(), res.strategyId == null ? "fallback" : res.strategyId, res.plan == null ? "" : res.plan.signature(),
                res.output.families());
            applyEffects(a, listener, res);
        }
        return res;
    }

    public static void say(Adventurer a, ServerLevel level, DialogueResult res, int radius) {
        if (res == null || res.isEmpty()) return;
        String emotion = res.utterances().isEmpty() ? "neutral" : res.utterances().get(0).emotion;
        ChatFormatting color = switch (emotion) { case "anger" -> ChatFormatting.RED; case "fear" -> ChatFormatting.LIGHT_PURPLE; case "grief", "sadness" -> ChatFormatting.GRAY; case "joy" -> ChatFormatting.GREEN; default -> ChatFormatting.WHITE; };
        MutableComponent line = Component.literal("<" + a.name() + "> ").withStyle(ChatFormatting.GOLD).append(Component.literal(res.text()).withStyle(color));
        for (ServerPlayer p : level.players()) if (p.distanceToSqr(a) < (double) radius * radius) p.sendSystemMessage(line);
        a.lastLine = res.text();
    }

    /** Apply explicit structured effects (never inferred from text). */
    static void applyEffects(Adventurer a, Entity listener, DialogueResult res) {
        RelationshipRecord rec = listener == null ? null : a.persona.relationOrNew(listener.getUUID(), listener.getName().getString(), listener instanceof Player, a.now());
        for (StateEffect e : res.effects) {
            switch (e.type()) {
                case "DISCLOSE" -> {
                    if (rec != null && e.subjectId() != null) rec.told.add(e.subjectId());
                    if (listener instanceof Adventurer o && e.subjectId() != null && e.subjectId().startsWith("lore:")) {
                        String key = e.subjectId().replaceFirst("^lore:[a-z]+:", "");
                        ThingKnowledge k = a.persona.lore.get(key);
                        if (k != null) Learning.share(a, o, k);
                    }
                    if (listener instanceof Adventurer o && e.subjectId() != null && e.subjectId().startsWith("death:")) {
                        String uuid = e.subjectId().substring(6);
                        RelationshipRecord theirs = o.persona.relation(UUID.fromString(uuid));
                        if (theirs != null && !theirs.labels.contains("deceased")) { theirs.labels.add("deceased"); var m = o.persona.moodObj(); m.add("grief", theirs.affection * 0.7); o.persona.storeMood(m); }
                    }
                }
                case "GREETED" -> { if (listener != null) a.persona.lastGreeted.put(listener.getUUID().toString(), a.now()); }
                default -> {}
            }
        }
        if (rec != null) { rec.interactions++; rec.lastSeen = a.now(); rec.familiarity = Math.min(1, rec.familiarity + 0.04); }
        if (rec != null && res.goalId != null && res.goalId.equals("introduce_self")) rec.nameKnownToThem = true;
    }

    // ======================================================================= situations
    public static DialogueResult converse(Adventurer a, Player p, ServerLevel level, String goal, Map<String, Object> bindings) {
        DialogueRequest r = request(a, p, level, goal);
        if (bindings != null) r.bindings.putAll(bindings);
        return generate(a, p, level, r);
    }

    public static Map<String, Object> introduceBindings(Adventurer a) {
        Map<String, Object> b = new HashMap<>();
        b.put("identity", Semantics.nameFact(a));
        b.put("occupation", Semantics.occupationFact(a));
        Optional.ofNullable(Semantics.homeFact(a)).ifPresent(x -> b.put("home", x));
        Optional.ofNullable(Semantics.dreamFact(a)).ifPresent(x -> b.put("dream", x));
        return b;
    }

    /** Pick the most newsworthy thing the speaker knows that the listener (as far as they know) doesn't. */
    public static Proposition pickNews(Adventurer a, Entity listener, ServerLevel level) {
        KnowledgeBase kb = knowledge(a, level);
        RelationshipRecord rec = listener == null ? null : a.persona.relation(listener.getUUID());
        Proposition best = null; double bs = 0;
        for (var e : kb.all()) {
            Proposition p = e.prop();
            if (p.id.startsWith("self:") || p.id.startsWith("world:")) continue;
            if (rec != null && rec.told.contains(p.id)) continue;
            if (listener instanceof Adventurer o && p.id.startsWith("lore:")) {
                ThingKnowledge theirs = o.persona.lore.get(p.id.replaceFirst("^lore:[a-z]+:", ""));
                if (theirs != null && theirs.confidence >= p.confidence() * 0.8) continue;
            }
            double s = 0.3;
            if (p.id.startsWith("death:")) s += 0.6;
            if (p.id.startsWith("lore:danger")) s += 0.3 + (a.persona.trait("altruism") * 0.2);
            if (p.id.startsWith("lore:loot")) s += 0.2 + (1 - a.persona.trait("greed")) * 0.2; // greedy folk keep good spots to themselves
            if (p.id.startsWith("mem:")) s += 0.15 + a.persona.trait("extraversion") * 0.1;
            s *= 0.6 + p.confidence() * 0.4;
            s += a.getRandom().nextDouble() * 0.15;
            if (s > bs) { bs = s; best = p; }
        }
        return best;
    }

    /** Ambient remark when something unfamiliar appears. */
    public static void wonderAt(Adventurer a, ServerLevel level, LivingEntity e) {
        if (a.tickCount < 40 || a.getRandom().nextDouble() > 0.35 + a.persona.trait("extraversion") * 0.4) return;
        DialogueRequest r = request(a, nearestPlayer(a, level), level, "wonder_unknown");
        r.constraints.channel = OutputConstraints.Channel.BARK;
        Referent u = Semantics.creatures(e, 1);
        r.bindings.put("unknown", u);
        r.bindings.put("question", Proposition.of("is_kind").id("q:kind:" + e.getUUID()).arg("theme", u).arg("kind", "?").tag("wh:kind").build());
        say(a, level, generate(a, r.listener == null ? null : nearestPlayer(a, level), level, r), 16);
    }

    public static void reactToAttack(Adventurer a, ServerLevel level, Player p) {
        DialogueRequest r = request(a, p, level, "react_attacked");
        r.situationValues.put("urgency", 0.8);
        Referent me = Semantics.self(a), you = r.listener.self;
        r.bindings.put("attack", Proposition.of("attacked").id("q:attack").arg("agent", you).arg("patient", me).tense(Proposition.Tense.PAST).tag("wh:reason").build());
        r.bindings.put("threat", Proposition.of("hurt").id("p:retaliate").arg("agent", me).arg("patient", you).build());
        r.bindings.put("plea", Proposition.of("leave").id("p:plea").arg("agent", you).build());
        say(a, level, generate(a, p, level, r), Config.CHAT_RADIUS.get());
    }

    public static void commentGear(Adventurer a, ServerLevel level, ItemStack now, String oldName) {
        if (a.getRandom().nextDouble() > 0.5 || level.getEntitiesOfClass(Player.class, a.getBoundingBox().inflate(10)).isEmpty()) return;
        DialogueRequest r = request(a, nearestPlayer(a, level), level, "comment_gear");
        Referent nw = Referent.of("gear:new", Referent.Kind.THING).noun(Semantics.clean(now.getHoverName().getString().toLowerCase(Locale.ROOT))).attr("visible", "true").build();
        Referent old = Referent.of("gear:old", Referent.Kind.THING).noun(Semantics.clean(oldName.toLowerCase(Locale.ROOT))).owner(a.getUUID().toString()).build();
        Proposition cmp = Proposition.of("better_than").id("p:gear").arg("theme", nw).arg("other", old).epistemic(Epistemic.firsthand(0.9)).build();
        r.speaker.knowledge.learn(cmp);
        r.bindings.put("comparison", cmp);
        r.constraints.channel = OutputConstraints.Channel.BARK;
        say(a, level, generate(a, null, level, r), 12);
    }

    public static void approachPlayer(Adventurer a, ServerLevel level, Player p, String purpose) {
        DialogueResult res;
        RelationshipRecord rec = a.persona.relation(p.getUUID());
        if ("trade".equals(purpose)) {
            res = converse(a, p, level, "offer_trade", Trading.offerBindings(a, p, level));
            if (res.fallback) res = converse(a, p, level, "greet", Map.of());
        } else if (a.persona.moodObj().get("grief") > 0.4 && rec != null && rec.familiarity > 0.2) {
            Proposition death = null;
            for (var e : knowledge(a, level).all()) if (e.prop().id.startsWith("death:")) death = e.prop();
            res = death != null ? converse(a, p, level, "mourn", Map.of("death", death)) : converse(a, p, level, "greet", Map.of());
        } else {
            Proposition news = pickNews(a, p, level);
            Map<String, Object> b = new HashMap<>();
            if (news != null && a.getRandom().nextDouble() < 0.5 + a.persona.trait("extraversion") * 0.3) b.put("news", news);
            Proposition feel = Semantics.feelFact(a);
            if (feel != null) b.put("mood_fact", feel);
            res = converse(a, p, level, rec == null || rec.familiarity < 0.1 ? (a.getRandom().nextBoolean() ? "introduce_self" : "greet") : "greet", rec == null ? introduceBindingsPlus(a, b) : b);
        }
        say(a, level, res, Config.CHAT_RADIUS.get());
    }
    private static Map<String, Object> introduceBindingsPlus(Adventurer a, Map<String, Object> extra) { Map<String, Object> m = introduceBindings(a); m.putAll(extra); return m; }

    /** One turn of conversation between two adventurers (with real knowledge exchange). */
    public static boolean npcExchange(Adventurer a, Adventurer b, ServerLevel level, int turn) {
        RelationshipRecord ab = a.persona.relationOrNew(b.getUUID(), b.name(), false, a.now());
        RelationshipRecord ba = b.persona.relationOrNew(a.getUUID(), a.name(), false, b.now());
        int radius = Config.OVERHEAR_NPC_CHATTER.get() ? 12 : 0;
        DialogueResult first, reply;
        if (ab.familiarity < 0.08) {
            first = generate(a, b, level, withBindings(request(a, b, level, "introduce_self"), introduceBindings(a)));
            say(a, level, first, radius);
            reply = generate(b, a, level, withBindings(request(b, a, level, "introduce_self"), introduceBindings(b)));
            delayedSay(b, level, reply, radius, 50);
            ab.nudge("familiarity", 0.1); ba.nudge("familiarity", 0.1);
            return true;
        }
        Proposition news = pickNews(a, b, level);
        if (news != null && (turn == 0 || a.getRandom().nextBoolean())) {
            first = generate(a, b, level, withBindings(request(a, b, level, "share_news"), Map.of("news", news)));
            say(a, level, first, radius);
            // The listener reacts according to their own view: agree, doubt, or add what they know.
            Map<String, Object> rb = new HashMap<>();
            boolean believes = ba.trust > 0.35 || b.persona.trait("agreeableness") > 0.6;
            rb.put(believes ? "agree" : "disagree", true);
            rb.put("stance", Proposition.of("trust").id("stance:" + news.id).arg("experiencer", Semantics.self(b)).arg("theme", Semantics.person(b, a)).negated(!believes).epistemic(Epistemic.firsthand(0.8)).build());
            DialogueRequest rr = withBindings(request(b, a, level, "respond_proposal"), rb);
            rr.speaker.knowledge.learn((Proposition) rb.get("stance"));
            reply = generate(b, a, level, rr);
            delayedSay(b, level, reply, radius, 50);
            ab.nudge("familiarity", 0.03); ba.nudge("affection", believes ? 0.02 : -0.01);
            return true;
        }
        // small talk about the weather, what they're doing, how they feel
        // small talk: weather, mood, a shared or personal memory, or a dream — whatever this person would bring up
        List<Proposition> topics = new ArrayList<>();
        Optional.ofNullable(Semantics.weatherFact(level)).ifPresent(topics::add);
        Optional.ofNullable(Semantics.feelFact(a)).ifPresent(topics::add);
        if (a.persona.trait("openness") > 0.4) Optional.ofNullable(Semantics.dreamFact(a)).filter(x -> !ab.told.contains(x.id)).ifPresent(topics::add);
        int mi = 0; for (MemoryEvent m : a.persona.memories) { Proposition mp = Semantics.memoryFact(a, m, mi++); if (mp != null && !ab.told.contains(mp.id)) topics.add(mp); }
        if (topics.isEmpty()) topics.add(Semantics.occupationFact(a));
        Proposition topic = topics.get(a.getRandom().nextInt(topics.size()));
        Map<String, Object> sb = new HashMap<>(); sb.put("topic", topic);
        Proposition q = Proposition.of("like").id("q:like:" + b.getUUID()).arg("experiencer", Semantics.person(a, b)).arg("theme", Semantics.generic(a.persona.interests.isEmpty() ? "work" : a.persona.interests.get(0))).build();
        sb.put("question", q);
        first = generate(a, b, level, withBindings(request(a, b, level, "small_talk"), sb));
        say(a, level, first, radius);
        Proposition own = Optional.ofNullable(Semantics.dreamFact(b)).filter(x -> !ba.told.contains(x.id)).orElse(Optional.ofNullable(Semantics.feelFact(b)).orElse(Semantics.occupationFact(b)));
        DialogueRequest rr = withBindings(request(b, a, level, "answer"), Map.of("answer", own));
        reply = generate(b, a, level, rr);
        delayedSay(b, level, reply, radius, 50);
        double compat = 1 - Math.abs(a.persona.trait("extraversion") - b.persona.trait("extraversion")) * 0.5 - Math.abs(a.persona.trait("agreeableness") - b.persona.trait("agreeableness")) * 0.5;
        ab.nudge("affection", (compat - 0.5) * 0.05); ba.nudge("affection", (compat - 0.5) * 0.05);
        ab.nudge("familiarity", 0.03); ba.nudge("familiarity", 0.03);
        return turn < 1;
    }
    static DialogueRequest withBindings(DialogueRequest r, Map<String, Object> b) { r.bindings.putAll(b); return r; }

    static void delayedSay(Adventurer a, ServerLevel level, DialogueResult res, int radius, int delayTicks) {
        long at = level.getGameTime() + delayTicks;
        Scheduler.schedule(level, at, () -> { if (a.isAlive()) say(a, level, res, radius); });
    }

    // ----------------------------------------------------------------------- groups
    public static void debate(Adventurer s, ServerLevel level, Group g, GroupActs.RiskView v, List<Adventurer> crew) {
        Adventurer addressee = crew.stream().filter(o -> o != s && g.isLeader(o.getUUID())).findFirst().orElse(crew.stream().filter(o -> o != s).findFirst().orElse(null));
        DialogueRequest r = request(s, addressee, level, "debate_risk");
        Referent place = Referent.of("place:" + g.targetKey + "@" + g.target, Referent.Kind.STRUCTURE).noun(g.targetName == null ? "place" : g.targetName).attr("visible", "true").build();
        String state = v.vote() < -0.15 ? "too_dangerous" : v.vote() < 0.1 ? "risky" : "worth_it";
        ThingKnowledge sk = g.targetKey == null ? null : s.persona.lore.get(g.targetKey);
        Epistemic ep = sk == null ? Epistemic.inferred(0.5) : new Epistemic(Semantics.epistemic(sk).source(), Math.max(0.4, sk.confidence), sk.sourceName, 0);
        Proposition opinion = Proposition.of("risk").id("opinion:" + g.targetKey).arg("place", place).arg("state", state).epistemic(ep).build();
        r.speaker.knowledge.learn(opinion); r.bindings.put("opinion", opinion);
        if (v.sawThreat() && v.dangerName() != null) {
            Proposition saw = Proposition.of("saw").id("saw:" + v.dangerKey()).arg("experiencer", Semantics.self(s))
                .arg("theme", Referent.of("seen:" + v.dangerKey(), Referent.Kind.CREATURE).noun(v.dangerName()).plural(true).build()).arg("place", place).tense(Proposition.Tense.PAST).epistemic(Epistemic.firsthand(1)).build();
            r.speaker.knowledge.learn(saw); r.bindings.put("evidence", saw); r.bindings.put("reason", saw);
        } else if (sk != null && sk.loot > 0.3 && v.vote() > 0) {
            Proposition loot = Semantics.lootFact(sk); r.speaker.knowledge.learn(loot); r.bindings.put("reason", loot);
        } else if (sk != null && sk.dangerous()) {
            Proposition d = Proposition.of("dangerous_place").id("dp:" + sk.key).arg("place", Semantics.kind(sk)).epistemic(Semantics.epistemic(sk)).build();
            r.speaker.knowledge.learn(d); r.bindings.put("reason", d);
        }
        Proposition proposal = v.vote() > 0 ? Proposition.of("enter").id("prop:enter").arg("agent", Semantics.we(s)).arg("place", place).build()
            : Proposition.of("leave").id("prop:leave").arg("agent", Semantics.we(s)).arg("place", place).build();
        r.bindings.put("proposal", proposal);
        say(s, level, generate(s, addressee, level, r), Config.CHAT_RADIUS.get());
    }
    public static void announceDecision(Adventurer leader, ServerLevel level, Group g, boolean enter) {
        DialogueRequest r = request(leader, null, level, "debate_risk");
        Referent place = Referent.of("place:" + g.targetKey + "@" + g.target, Referent.Kind.STRUCTURE).noun(g.targetName == null ? "place" : g.targetName).attr("visible", "true").build();
        Proposition opinion = Proposition.of("risk").id("decision").arg("place", place).arg("state", enter ? "worth_it" : "too_dangerous").epistemic(Epistemic.firsthand(0.9)).build();
        r.speaker.knowledge.learn(opinion);
        r.bindings.put("opinion", opinion);
        r.bindings.put("proposal", enter ? Proposition.of("enter").id("decide:enter").arg("agent", Semantics.we(leader)).arg("place", place).build()
            : Proposition.of("leave").id("decide:leave").arg("agent", Semantics.we(leader)).arg("place", place).build());
        say(leader, level, generate(leader, null, level, r), Config.CHAT_RADIUS.get());
    }

    public static void demandPayment(Adventurer a, ServerLevel level, ServerPlayer p, int price) {
        DialogueRequest r = request(a, p, level, "demand_payment");
        Referent you = r.listener.self, us = Semantics.we(a);
        r.bindings.put("demand", Proposition.of("give").id("demand:" + p.getUUID()).arg("agent", you).arg("recipient", Semantics.self(a))
            .arg("theme", Referent.of("emeralds:" + price, Referent.Kind.THING).noun("emerald").count(price).build()).build());
        r.bindings.put("threat", Proposition.of("hurt").id("threat:" + p.getUUID()).arg("agent", us).arg("patient", you).build());
        Proposition reason = Proposition.of("need").id("reason:need").arg("experiencer", us).arg("theme", Semantics.generic("money")).epistemic(Epistemic.CERTAIN).build();
        r.speaker.knowledge.learn(reason); r.bindings.put("reason", reason);
        DialogueResult res = generate(a, p, level, r);
        say(a, level, res, Config.CHAT_RADIUS.get());
        com.adventurersmod.interact.Conversations.openExtortion(p, a, res.text(), price);
    }
    public static void extortionOutcome(Adventurer a, ServerLevel level, ServerPlayer p, String outcome, String choice) {
        DialogueResult res;
        switch (outcome) {
            case "paid" -> res = converse(a, p, level, "thank", Map.of("favor", Semantics.thing("favor", "payment", null)));
            case "fight" -> { DialogueRequest r = request(a, p, level, "react_attacked"); r.situationValues.put("urgency", 0.9);
                r.bindings.put("attack", Proposition.of("attacked").id("q:refuse").arg("agent", r.listener.self).arg("patient", Semantics.self(a)).tag("wh:reason").build());
                r.bindings.put("threat", Proposition.of("hurt").id("threat:now").arg("agent", Semantics.we(a)).arg("patient", r.listener.self).build());
                var m = a.persona.moodObj(); m.add("anger", 0.6); a.persona.storeMood(m); res = generate(a, p, level, r); }
            default -> res = converse(a, p, level, "farewell", Map.of());
        }
        say(a, level, res, Config.CHAT_RADIUS.get());
    }

    public static void announceAchievement(Adventurer a, ServerLevel level, String what, String label) {
        if (level.getEntitiesOfClass(Player.class, a.getBoundingBox().inflate(24)).isEmpty()) return;
        Proposition p = Proposition.of("finish").id("ach:" + a.now()).arg("agent", Semantics.self(a))
            .arg("task", Proposition.of("build").arg("agent", Semantics.self(a)).arg("theme", Semantics.thing("ach", label == null ? "house" : label, null)).build()).tense(Proposition.Tense.PAST).aspect(Proposition.Aspect.PERFECT).epistemic(Epistemic.CERTAIN).build();
        DialogueRequest r = request(a, nearestPlayer(a, level), level, "boast");
        r.speaker.knowledge.learn(p); r.bindings.put("achievement", p);
        say(a, level, generate(a, null, level, r), Config.CHAT_RADIUS.get());
    }

    public static Player nearestPlayer(Adventurer a, ServerLevel level) {
        return level.getNearestPlayer(a, 24);
    }
}
