package com.adventurersmod.command;

import com.adventurersmod.AdventurersMod;
import com.adventurersmod.adapter.DialogueService;
import com.adventurersmod.dialogue.engine.DialogueResult;
import com.adventurersmod.entity.Adventurer;
import com.adventurersmod.persona.*;
import com.adventurersmod.world.*;
import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.*;
import com.mojang.brigadier.context.CommandContext;
import java.util.*;
import net.minecraft.ChatFormatting;
import net.minecraft.commands.*;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.tags.StructureTags;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.*;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.RegisterCommandsEvent;

/** Authoring, debugging and testing tools (spec §17): spawn, inspect, trace, preview variations, lint content. */
@EventBusSubscriber(modid = AdventurersMod.MODID)
public final class AdventurersCommand {
    @SubscribeEvent public static void register(RegisterCommandsEvent e) { register(e.getDispatcher()); }

    static void register(CommandDispatcher<CommandSourceStack> d) {
        d.register(Commands.literal("adventurers").requires(Commands.hasPermission(Commands.LEVEL_GAMEMASTERS))
            .then(Commands.literal("spawn").executes(c -> spawn(c, null))
                .then(Commands.argument("archetype", StringArgumentType.word()).suggests((c, b) -> { for (Archetype a : Archetype.values()) b.suggest(a.name().toLowerCase(Locale.ROOT)); return b.buildFuture(); })
                    .executes(c -> spawn(c, StringArgumentType.getString(c, "archetype")))))
            .then(Commands.literal("group").then(Commands.argument("kind", StringArgumentType.word()).suggests((c, b) -> { for (String k : List.of("settlement", "crew", "bandits", "hunters", "merchant", "homestead", "explorer", "wanderer")) b.suggest(k); return b.buildFuture(); })
                .executes(AdventurersCommand::group)))
            .then(Commands.literal("inspect").executes(AdventurersCommand::inspect).then(Commands.argument("name", StringArgumentType.word()).executes(AdventurersCommand::inspect)))
            .then(Commands.literal("list").executes(AdventurersCommand::list))
            .then(Commands.literal("dream").then(Commands.argument("name", StringArgumentType.word()).then(Commands.argument("template", StringArgumentType.greedyString()).executes(c -> {
                Adventurer a = target(c); if (a == null) return ok(c, "No such adventurer");
                Dream dr = new Dream("build", StringArgumentType.getString(c, "template"), "house", 1.0);
                a.persona.dreams.add(0, dr); a.mind.interrupt(c.getSource().getLevel());
                return ok(c, a.name() + " now dreams of building " + dr.target); }))))
            .then(Commands.literal("lore").executes(AdventurersCommand::lore).then(Commands.argument("name", StringArgumentType.word()).executes(AdventurersCommand::lore)))
            .then(Commands.literal("trace").executes(AdventurersCommand::trace).then(Commands.argument("name", StringArgumentType.word()).executes(AdventurersCommand::trace)))
            .then(Commands.literal("tracemode").then(Commands.argument("on", BoolArgumentType.bool()).executes(c -> { DialogueService.traceAll = BoolArgumentType.getBool(c, "on"); return ok(c, "Dialogue tracing " + (DialogueService.traceAll ? "on" : "off")); })))
            .then(Commands.literal("preview").then(Commands.argument("goal", StringArgumentType.word()).suggests((c, b) -> { DialogueService.engine().content().goals.keySet().forEach(b::suggest); return b.buildFuture(); })
                .executes(c -> preview(c, 6)).then(Commands.argument("count", IntegerArgumentType.integer(1, 30)).executes(c -> preview(c, IntegerArgumentType.getInteger(c, "count"))))))
            .then(Commands.literal("lint").executes(AdventurersCommand::lint))
            .then(Commands.literal("chronicle").executes(AdventurersCommand::chronicle)));
    }

    static int ok(CommandContext<CommandSourceStack> c, String s) { c.getSource().sendSuccess(() -> Component.literal(s), false); return 1; }
    static void line(CommandContext<CommandSourceStack> c, String s, ChatFormatting f) { c.getSource().sendSystemMessage(Component.literal(s).withStyle(f)); }

    static int spawn(CommandContext<CommandSourceStack> c, String arch) {
        ServerLevel level = c.getSource().getLevel();
        Archetype a = null;
        if (arch != null) try { a = Archetype.valueOf(arch.toUpperCase(Locale.ROOT)); } catch (IllegalArgumentException ex) { return ok(c, "Unknown archetype " + arch); }
        Adventurer ad = Population.spawnPerson(level, BlockPos.containing(c.getSource().getPosition()).offset(2, 0, 0), a, new Random());
        return ok(c, ad == null ? "No room to spawn" : "Spawned " + ad.name() + " the " + ad.persona.archetype.noun);
    }

    static int group(CommandContext<CommandSourceStack> c) {
        ServerLevel level = c.getSource().getLevel();
        String kind = StringArgumentType.getString(c, "kind");
        BlockPos pos = BlockPos.containing(c.getSource().getPosition());
        Random r = new Random();
        List<Adventurer> out;
        switch (kind) {
            case "settlement" -> {
                BlockPos v = level.findNearestMapStructure(StructureTags.VILLAGE, pos, 50, false);
                out = Population.spawnSettlement(level, v != null && v.distSqr(pos) < 200 * 200 ? v : pos, r);
            }
            case "crew" -> {
                Entity looking = c.getSource().getEntity();
                BlockPos target = pos.offset(40, 0, 0);
                String key = "structure:minecraft:ruined_portal";
                var sm = level.structureManager();
                for (var s : sm.getAllStructuresAt(pos).keySet()) { var st = sm.getStructureAt(pos, s); if (st.isValid()) { target = st.getBoundingBox().getCenter(); key = com.adventurersmod.lore.WorldKnowledge.key(level, s); } }
                out = Population.spawnCrew(level, target, key, r);
            }
            default -> out = Population.spawnWild(level, pos.offset(4, 0, 4), kind, r);
        }
        return ok(c, "Spawned " + out.size() + " (" + kind + "): " + String.join(", ", out.stream().map(Adventurer::name).toList()));
    }

    static Adventurer target(CommandContext<CommandSourceStack> c) {
        String name = null;
        try { name = StringArgumentType.getString(c, "name"); } catch (IllegalArgumentException ignored) {}
        if (name != null) {
            for (ServerLevel l : c.getSource().getServer().getAllLevels())
                for (Entity x : l.getAllEntities()) if (x instanceof Adventurer a && a.name().equalsIgnoreCase(name)) return a;
            return null;
        }
        Entity e = c.getSource().getEntity();
        if (e == null) return null;
        Vec3 eye = e.getEyePosition(), look = e.getViewVector(1);
        Adventurer best = null; double bd = 32 * 32;
        for (Adventurer a : c.getSource().getLevel().getEntitiesOfClass(Adventurer.class, e.getBoundingBox().inflate(32))) {
            Vec3 to = a.getEyePosition().subtract(eye);
            if (look.dot(to.normalize()) < 0.9) continue;
            if (to.lengthSqr() < bd) { bd = to.lengthSqr(); best = a; }
        }
        return best;
    }

    static int list(CommandContext<CommandSourceStack> c) {
        int n = 0;
        for (ServerLevel l : c.getSource().getServer().getAllLevels()) for (Entity x : l.getAllEntities()) if (x instanceof Adventurer a) {
            n++;
            line(c, String.format("%s the %s @%s hp %.0f doing %s%s | \"%s\"", a.name(), a.persona.archetype.noun, a.blockPosition().toShortString(), a.getHealth(), a.mind.currentKey,
                a.mind.group != null ? " [" + a.mind.group.kind + ":" + a.mind.group.phase + "]" : "", a.lastLine), ChatFormatting.WHITE);
        }
        return ok(c, n + " adventurers loaded");
    }

    static int inspect(CommandContext<CommandSourceStack> c) {
        Adventurer a = target(c);
        if (a == null) return ok(c, "Look at an adventurer.");
        Persona p = a.persona;
        line(c, "== " + p.name + " (" + p.pronoun + "), " + p.archetype.noun + ", establishment " + p.establishment + (p.settlementName != null ? ", of " + p.settlementName : ""), ChatFormatting.GOLD);
        StringBuilder t = new StringBuilder("Traits: ");
        p.traits.forEach((k, v) -> t.append(k).append('=').append(String.format("%.2f ", v)));
        line(c, t.toString(), ChatFormatting.GRAY);
        StringBuilder sk = new StringBuilder("Skills: ");
        p.skills.entrySet().stream().sorted((x, y) -> Double.compare(y.getValue(), x.getValue())).limit(5).forEach(e -> sk.append(e.getKey()).append('=').append(String.format("%.2f ", e.getValue())));
        line(c, sk.toString(), ChatFormatting.GRAY);
        line(c, "Mood: " + p.moodObj().dominant() + " " + p.mood + " | food " + String.format("%.1f", p.needs.food) + " fatigue " + String.format("%.2f", p.needs.fatigue) + " lonely " + String.format("%.2f", p.needs.loneliness), ChatFormatting.GRAY);
        line(c, "Doing: " + a.mind.currentKey + (a.mind.current != null ? " [" + a.mind.current + "]" : "") + " — " + a.mind.lastThought + (a.task != null ? " | task " + a.task.type + (a.task.done ? " (done)" : " " + a.task.progress + "/" + a.task.goal) + ", chunks held " + com.adventurersmod.task.ChunkLoading.held(a) : ""), ChatFormatting.AQUA);
        for (Dream d : p.dreams) line(c, "Dream: " + d.type + " " + (d.label == null ? "" : d.label) + String.format(" imp %.2f progress %.2f", d.importance, d.progress) + (d.fulfilled ? " (fulfilled)" : d.abandoned ? " (gave up)" : d.failures > 0 ? " failures " + d.failures : ""), ChatFormatting.LIGHT_PURPLE);
        if (a.mind.group != null) line(c, "Group: " + a.mind.group.kind + " phase " + a.mind.group.phase + (a.mind.group.targetName != null ? " target " + a.mind.group.targetName : "") + (a.mind.group.isLeader(a.getUUID()) ? " (leader)" : ""), ChatFormatting.YELLOW);
        int shown = 0;
        for (var e : p.relations.entrySet()) { if (shown++ >= 6) break; RelationshipRecord r = e.getValue();
            line(c, "  " + (r.name == null ? "?" : r.name) + (r.isPlayer ? " [player]" : "") + " " + r.labels + String.format(" fam %.2f aff %.2f trust %.2f host %.2f", r.familiarity, r.affection, r.trust, r.hostility), ChatFormatting.WHITE); }
        line(c, "Knows " + p.lore.size() + " things, " + p.places.size() + " places, " + p.memories.size() + " memories. Home: " + (a.home == null ? "none" : a.home.toShortString()), ChatFormatting.GRAY);
        return 1;
    }

    static int lore(CommandContext<CommandSourceStack> c) {
        Adventurer a = target(c);
        if (a == null) return ok(c, "Look at an adventurer.");
        a.persona.lore.values().stream().sorted((x, y) -> Double.compare(y.confidence, x.confidence)).limit(20).forEach(k ->
            line(c, String.format("%s (%s) danger %.2f loot %.2f value %.2f conf %.2f %s%s", k.name, k.key, k.danger, k.loot, k.value, k.confidence, k.source, k.sourceName != null ? " from " + k.sourceName : ""), k.dangerous() ? ChatFormatting.RED : ChatFormatting.WHITE));
        return 1;
    }

    static int trace(CommandContext<CommandSourceStack> c) {
        Adventurer a = target(c);
        if (a == null) return ok(c, "Look at an adventurer.");
        DialogueResult r = DialogueService.LAST.get(a.getUUID());
        if (r == null) return ok(c, "No dialogue yet (enable /adventurers tracemode true for full traces).");
        line(c, "Goal " + r.goalId + " strategy " + r.strategyId + " seed " + r.seed + (r.fallback ? " (fallback)" : ""), ChatFormatting.GOLD);
        if (r.plan != null) for (String l : r.plan.describe().split("\n")) line(c, l, ChatFormatting.AQUA);
        if (r.output != null) for (var comp : r.output.components) line(c, "  " + comp.move() + " <- " + comp.constructionId() + " " + comp.lexChoices(), ChatFormatting.GRAY);
        for (String v : r.validationIssues) line(c, "  rejected attempt: " + v, ChatFormatting.RED);
        if (r.trace != null) r.trace.lines().stream().limit(40).forEach(l -> line(c, "  " + l, ChatFormatting.DARK_GRAY));
        return 1;
    }

    static int preview(CommandContext<CommandSourceStack> c, int count) {
        Adventurer a = target(c);
        if (a == null) return ok(c, "Look at an adventurer.");
        String goal = StringArgumentType.getString(c, "goal");
        ServerLevel level = c.getSource().getLevel();
        Entity listener = c.getSource().getEntity();
        Set<String> structures = new HashSet<>();
        for (int i = 0; i < count; i++) {
            var req = DialogueService.request(a, listener, level, goal);
            req.constraints.seed = (long) i;
            if (goal.equals("introduce_self")) req.bindings.putAll(DialogueService.introduceBindings(a));
            if (goal.equals("share_news")) { var n = DialogueService.pickNews(a, listener, level); if (n != null) req.bindings.put("news", n); }
            for (Object v : req.bindings.values()) if (v instanceof com.adventurersmod.dialogue.semantic.Proposition p && p.epistemic != null) req.speaker.knowledge.learn(p);
            DialogueResult r = DialogueService.engine().preview(req, false);
            String sig = r.plan == null ? "fallback" : r.plan.signature();
            structures.add(sig);
            line(c, "[" + i + "] " + r.text(), r.fallback ? ChatFormatting.RED : ChatFormatting.WHITE);
            line(c, "     " + sig, ChatFormatting.DARK_GRAY);
        }
        return ok(c, structures.size() + " distinct structures in " + count + " variations");
    }

    static int lint(CommandContext<CommandSourceStack> c) {
        List<String> issues = DialogueService.engine().content().lint();
        if (issues.isEmpty()) return ok(c, "Dialogue content OK.");
        issues.forEach(i -> line(c, i, ChatFormatting.YELLOW));
        return ok(c, issues.size() + " issue(s)");
    }

    static int chronicle(CommandContext<CommandSourceStack> c) {
        Chronicle ch = Chronicle.get(c.getSource().getLevel());
        long alive = ch.residents.values().stream().filter(r -> r.alive).count();
        line(c, "Residents: " + alive + " alive, " + ch.deaths.size() + " dead, " + ch.pending.size() + " populations pending, " + ch.common.size() + " things widely known", ChatFormatting.GOLD);
        ch.deaths.stream().skip(Math.max(0, ch.deaths.size() - 5)).forEach(d -> line(c, "  " + d.name + " — " + (d.killerName == null ? d.cause : d.killerName), ChatFormatting.GRAY));
        ch.common.entrySet().stream().filter(e -> e.getValue().contributors >= 3).limit(8).forEach(e -> line(c, String.format("  common knowledge: %s danger %.2f loot %.2f (%d people)", e.getValue().name, e.getValue().danger, e.getValue().loot, e.getValue().contributors), ChatFormatting.WHITE));
        return 1;
    }
}
