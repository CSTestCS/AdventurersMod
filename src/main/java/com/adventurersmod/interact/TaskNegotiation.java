package com.adventurersmod.interact;

import com.adventurersmod.adapter.*;
import com.adventurersmod.dialogue.engine.DialogueResult;
import com.adventurersmod.dialogue.semantic.*;
import com.adventurersmod.entity.Adventurer;
import com.adventurersmod.persona.*;
import com.adventurersmod.task.PlayerTask;
import java.util.*;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

/** Whether an adventurer agrees to work for a player is their own decision: relationship, temperament, risk, pay. */
public final class TaskNegotiation {
    private TaskNegotiation() {}

    public static DialogueResult propose(Adventurer a, ServerPlayer p, ServerLevel level, String typeName) {
        RelationshipRecord r = a.persona.relationOrNew(p.getUUID(), p.getName().getString(), true, a.now());
        Referent you = Semantics.person(a, p), me = Semantics.self(a);
        if ("CANCEL".equals(typeName)) {
            if (a.task != null) { a.task.release(a, level); a.task = null; }
            return DialogueService.converse(a, p, level, "accept_task", Map.of("task", Proposition.of("stay").id("task:cancel").arg("agent", me).build()));
        }
        PlayerTask.Type t;
        try { t = PlayerTask.Type.valueOf(typeName); } catch (IllegalArgumentException e) { return DialogueService.converse(a, p, level, "answer_unknown", Map.of("topic", Semantics.thing("x", "that", null))); }
        Proposition task = PlayerTask.asProposition(a, t, you);
        Persona ps = a.persona;
        double willing = 0.15 + r.affection * 0.35 + r.trust * 0.2 + r.obligation * 0.35 + ps.trait("agreeableness") * 0.2 + ps.trait("altruism") * 0.2
            - r.hostility * 0.8 - (ps.archetype == Archetype.BANDIT ? 0.3 : 0);
        double risk = switch (t) { case GUARD, HUNT, EXPLORE -> 0.25; case MINE -> 0.15; default -> 0.0; };
        willing -= risk * (1 - ps.trait("bravery"));
        boolean skilled = switch (t) { case CHOP -> ps.skill("woodcutting") > 0.4; case MINE, QUARRY -> ps.skill("mining") > 0.4; case HUNT -> ps.skill("hunting") > 0.4;
            case FARM -> ps.skill("farming") > 0.4; case BUILD -> ps.skill("building") > 0.4; case GUARD -> ps.skill("combat") > 0.4; case EXPLORE -> ps.skill("exploration") > 0.4; default -> true; };
        if (skilled) willing += 0.1;
        boolean wantsPay = ps.trait("greed") > 0.55 && r.affection < 0.7 && t.loadsChunks;
        int price = wantsPay ? (int) Math.ceil(2 + ps.trait("greed") * 8 * (t == PlayerTask.Type.BUILD ? 3 : 1)) : 0;
        if (willing < 0.35) {
            Map<String, Object> b = new HashMap<>(); b.put("task", task);
            if (risk > 0 && ps.trait("bravery") < 0.5) b.put("reason", Proposition.of("feel").id("self:feel:scared").arg("experiencer", me).arg("state", "scared").epistemic(Epistemic.CERTAIN).build());
            else if (r.hostility > 0.3) b.put("reason", Proposition.of("trust").id("self:distrust").arg("experiencer", me).arg("theme", you).negated(true).epistemic(Epistemic.CERTAIN).build());
            else if (a.mind.current != null && a.mind.current.longTerm) b.put("reason", Proposition.of("busy").id("self:busy").arg("agent", me).epistemic(Epistemic.CERTAIN).build());
            return DialogueService.converse(a, p, level, "refuse_task", b);
        }
        if (wantsPay) {
            int have = 0; for (ItemStack s : p.getInventory().getNonEquipmentItems()) if (s.is(Items.EMERALD)) have += s.getCount();
            Proposition cond = Proposition.of("pay").id("cond:pay").arg("agent", you).arg("recipient", me).arg("theme", Semantics.thing("pay:em", "emerald", price)).build();
            if (have < price) return DialogueService.converse(a, p, level, "refuse_task", Map.of("task", task, "reason", Proposition.of("need").id("self:needpay").arg("experiencer", me)
                .arg("theme", Semantics.thing("pay:em2", "emerald", price)).epistemic(Epistemic.CERTAIN).build()));
            int left = price;
            for (int i = 0; i < p.getInventory().getContainerSize() && left > 0; i++) { ItemStack s = p.getInventory().getItem(i); if (s.is(Items.EMERALD)) { int k = Math.min(left, s.getCount()); s.shrink(k); left -= k; } }
            a.addToInventory(new ItemStack(Items.EMERALD, price));
            assign(a, p, level, t);
            return DialogueService.converse(a, p, level, "accept_task", Map.of("task", task, "condition", cond));
        }
        assign(a, p, level, t);
        r.nudge("obligation", -0.05);
        return DialogueService.converse(a, p, level, "accept_task", Map.of("task", task));
    }

    static void assign(Adventurer a, ServerPlayer p, ServerLevel level, PlayerTask.Type t) {
        if (a.task != null) a.task.release(a, level);
        a.task = new PlayerTask(t, p, t == PlayerTask.Type.FOLLOW ? a.blockPosition() : p.blockPosition(), level.getGameTime());
        if (t == PlayerTask.Type.BUILD) {
            String tpl = a.persona.dreams.stream().filter(d -> "build".equals(d.type)).map(d -> d.target).findFirst().orElse("minecraft:village/plains/houses/plains_small_house_1");
            Dream d = new Dream("build", tpl, "task_build", 0.9);
            d.sx = p.getBlockX(); d.sy = p.getBlockY() - 1; d.sz = p.getBlockZ(); d.rotation = p.getDirection().getOpposite().name().equals("NORTH") ? "NONE" : "CLOCKWISE_90";
            d.palette = com.adventurersmod.build.BuildPlan.choosePalette(a, level, net.minecraft.resources.Identifier.parse(tpl)).serialize();
            a.persona.dreams.add(d);
        }
        a.mind.interrupt(level);
    }

    public static void report(Adventurer a, ServerPlayer p, ServerLevel level, PlayerTask t) {
        Proposition task = PlayerTask.asProposition(a, t.type, Semantics.person(a, p));
        Proposition done = Proposition.of("finish").id("report:" + t.type).arg("agent", Semantics.self(a)).arg("task", task.toBuilder().tense(Proposition.Tense.PRESENT).build())
            .tense(Proposition.Tense.PAST).aspect(Proposition.Aspect.PERFECT).epistemic(Epistemic.CERTAIN).build();
        DialogueResult res = DialogueService.converse(a, p, level, "report", Map.of("report", done));
        DialogueService.say(a, level, res, 64);
    }
}
