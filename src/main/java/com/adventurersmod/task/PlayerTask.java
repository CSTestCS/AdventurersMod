package com.adventurersmod.task;

import com.adventurersmod.Config;
import com.adventurersmod.adapter.DialogueService;
import com.adventurersmod.ai.*;
import com.adventurersmod.build.BuildActivity;
import com.adventurersmod.dialogue.semantic.*;
import com.adventurersmod.entity.Adventurer;
import com.adventurersmod.lore.WorldKnowledge;
import com.adventurersmod.persona.Dream;
import com.adventurersmod.interact.TaskNegotiation;
import com.google.gson.*;
import java.util.*;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Blocks;

/**
 * Work a player asked for. While a task is active the adventurer keeps nearby chunks loaded (like a player),
 * so they keep working when the player goes elsewhere. Survival still comes first; the task is resumed after.
 */
public final class PlayerTask {
    public enum Type {
        FOLLOW("Follow me", "follow", false), STAY("Wait here", "stay", false), GUARD("Guard this area", "protect", true),
        CHOP("Gather wood", "gather", true), QUARRY("Quarry stone", "mine", true), MINE("Mine ore", "mine", true),
        HUNT("Hunt for food", "hunt", true), FARM("Tend the crops", "gather", true), BUILD("Build a house here", "build", true),
        EXPLORE("Scout the area", "explored", true);
        public final String label, predicate; public final boolean loadsChunks;
        Type(String label, String predicate, boolean loadsChunks) { this.label = label; this.predicate = predicate; this.loadsChunks = loadsChunks; }
    }

    public Type type; public UUID owner; public String ownerName; public BlockPos origin; public int goal, progress; public long started; public boolean done;
    public int payment;
    private transient int failedRuns;

    public PlayerTask() {}
    public PlayerTask(Type t, Player owner, BlockPos origin, long now) {
        this.type = t; this.owner = owner.getUUID(); this.ownerName = owner.getName().getString(); this.origin = origin; this.started = now;
        this.goal = switch (t) { case CHOP -> 32; case QUARRY -> 48; case MINE -> 12; case HUNT -> 4; case FARM -> 24000; case GUARD -> 24000; case EXPLORE -> 1; default -> 0; };
    }

    /** The task as a proposition for dialogue ("I'll gather wood for you"). */
    public static Proposition asProposition(Adventurer a, Type t, Referent listener) {
        Referent me = com.adventurersmod.adapter.Semantics.self(a);
        Proposition.Builder b = Proposition.of(t.predicate).id("task:" + t.name());
        switch (t) {
            case FOLLOW -> b.arg("agent", me).arg("theme", listener);
            case STAY -> b.arg("agent", me);
            case GUARD -> b.arg("agent", me).arg("theme", Referent.of("task:area", Referent.Kind.PLACE).noun("area").attr("visible", "true").build());
            case CHOP -> b.arg("agent", me).arg("theme", com.adventurersmod.adapter.Semantics.thing("task:wood", "wood", null));
            case QUARRY -> b.arg("agent", me).arg("theme", com.adventurersmod.adapter.Semantics.thing("task:stone", "stone", null));
            case MINE -> b.arg("agent", me).arg("theme", Referent.of("task:ore", Referent.Kind.THING).noun("ore").plural(true).build());
            case HUNT -> b.arg("agent", me).arg("theme", com.adventurersmod.adapter.Semantics.thing("task:food", "food", null));
            case FARM -> b.arg("agent", me).arg("theme", Referent.of("task:crops", Referent.Kind.THING).noun("crop").plural(true).build());
            case BUILD -> b.arg("agent", me).arg("theme", Referent.of("task:house", Referent.Kind.THING).noun("house").build());
            case EXPLORE -> b.arg("agent", me).arg("place", Referent.of("task:surroundings", Referent.Kind.PLACE).noun("area").build()).tense(Proposition.Tense.FUTURE);
        }
        return b.build();
    }

    public double utility(Adventurer a) {
        var rel = a.persona.relation(owner);
        double base = 0.62 + (rel == null ? 0 : rel.obligation * 0.2 + rel.affection * 0.1) + a.persona.trait("conscientiousness") * 0.1;
        return done ? 0.3 : base;
    }

    public void tick(Adventurer a, ServerLevel level) {
        if (type.loadsChunks && !done) { if (a.tickCount % 20 == 0) ChunkLoading.follow(level, a, Config.TASK_CHUNK_RADIUS.get()); }
        else if (a.tickCount % 40 == 0) ChunkLoading.releaseAll(level, a);
        if (!done && type == Type.GUARD && level.getGameTime() - started > goal) complete(a, level);
        if (!done && type == Type.FARM && level.getGameTime() - started > goal) complete(a, level);
    }

    public Activity activity(Adventurer a, ServerLevel level) {
        Player p = level.getPlayerByUUID(owner);
        if (done) {
            // Hand over the results when the owner is near; otherwise wait at the work site.
            if (p != null && p.distanceToSqr(a) < 48 * 48) return new HandOver(a, p, this);
            return new Acts.Wander(a, origin, 4);
        }
        return switch (type) {
            case FOLLOW -> p == null ? new Acts.Wander(a, a.blockPosition(), 3) : new Acts.Follow(a, p, 3.5, "wandering");
            case STAY -> a.blockPosition().distSqr(origin) > 9 ? new Acts.GoTo(a, "task:STAY", origin, 1.5, "idle") : new Acts.Wander(a, origin, 2);
            case GUARD -> new Acts.Patrol(a, origin);
            case CHOP -> counting(a, new Acts.Gather(a, "task:CHOP", "gathering", s -> s.is(BlockTags.LOGS), 8, 16));
            case QUARRY -> counting(a, new Acts.Gather(a, "task:QUARRY", "mining", s -> s.is(Blocks.STONE) || s.is(Blocks.COBBLESTONE) || s.is(BlockTags.BASE_STONE_OVERWORLD), 12, 8));
            case MINE -> counting(a, new Acts.Gather(a, "task:MINE", "mining", WorldKnowledge::isOre, 4, 12));
            case HUNT -> { var prey = a.mind.perception.nearest(a.mind.perception.prey); yield prey == null ? new Acts.Travel(a, "task:HUNT", origin.offset(a.getRandom().nextInt(64) - 32, 0, a.getRandom().nextInt(64) - 32), "hunting") : counting(a, new Acts.Hunt(a, prey, 2)); }
            case FARM -> a.mind.perception.matureCrops.isEmpty() ? new Acts.Wander(a, origin, 8) : new Acts.Harvest(a);
            case BUILD -> {
                Dream d = a.persona.dreams.stream().filter(x -> "task_build".equals(x.label) && !x.fulfilled).findFirst().orElse(null);
                if (d == null) { done = true; yield new Acts.Wander(a, origin, 3); }
                Activity b = BuildActivity.forDream(a, level, d); yield b == null ? new Acts.Wander(a, origin, 3) : b;
            }
            case EXPLORE -> new Acts.Travel(a, "task:EXPLORE", origin.offset(a.getRandom().nextInt(160) - 80, 0, a.getRandom().nextInt(160) - 80), "exploring") {
                @Override public Status tick(ServerLevel l) { Status s = super.tick(l); if (s != Status.RUNNING && ++progress >= 4) complete(a, l); return s; }
            };
        };
    }

    /** Wrap an activity so finishing it counts towards the task. */
    private Activity counting(Adventurer a, Activity inner) {
        return new Activity("task:" + type.name(), a) {
            { verb = inner.verb; timeout = inner.timeout; }
            @Override public void start(ServerLevel l) { inner.start(l); }
            @Override public Status tick(ServerLevel l) {
                Status s = inner.tick(l);
                if (s == Status.DONE) { progress += type == Type.HUNT ? 2 : type == Type.MINE ? 4 : 8; if (progress >= goal) complete(a, l); }
                if (s == Status.FAILED && ++failedRuns > 6) { complete(a, l); }
                return s;
            }
            @Override public void stop(ServerLevel l, String r) { inner.stop(l, r); }
        };
    }

    void complete(Adventurer a, ServerLevel level) {
        if (done) return;
        done = true;
        ChunkLoading.releaseAll(level, a);
        if (type == Type.FOLLOW || type == Type.STAY) return;
        Player p = level.getPlayerByUUID(owner);
        if (p instanceof ServerPlayer sp && sp.distanceToSqr(a) < 64 * 64) TaskNegotiation.report(a, sp, level, this);
    }

    public void release(Adventurer a, ServerLevel level) { ChunkLoading.releaseAll(level, a); }

    /** Return to the owner and hand over what was gathered for them. */
    static final class HandOver extends Activity {
        private final Player p; private final PlayerTask t;
        HandOver(Adventurer a, Player p, PlayerTask t) { super("task:handover", a); this.p = p; this.t = t; verb = "idle"; timeout = 20 * 60; }
        @Override public Status tick(ServerLevel level) {
            if (!walkTo(p, 2.5, 1.0)) return stuck() ? Status.FAILED : Status.RUNNING;
            java.util.function.Predicate<ItemStack> what = switch (t.type) {
                case CHOP -> s -> s.is(net.minecraft.tags.ItemTags.LOGS) || s.is(net.minecraft.tags.ItemTags.SAPLINGS);
                case QUARRY -> s -> s.is(net.minecraft.world.item.Items.COBBLESTONE) || s.is(net.minecraft.world.item.Items.COBBLED_DEEPSLATE) || s.is(net.minecraft.world.item.Items.STONE);
                case MINE -> s -> s.is(net.neoforged.neoforge.common.Tags.Items.RAW_MATERIALS) || s.is(net.neoforged.neoforge.common.Tags.Items.GEMS) || s.is(net.minecraft.world.item.Items.COAL);
                case HUNT -> s -> com.adventurersmod.lore.ItemValues.food(s) != null;
                case FARM -> s -> s.is(net.neoforged.neoforge.common.Tags.Items.CROPS);
                default -> s -> false;
            };
            for (int i = 0; i < a.inventory.getContainerSize(); i++) {
                ItemStack s = a.inventory.getItem(i);
                if (!s.isEmpty() && what.test(s)) { ItemStack give = s.copy(); a.inventory.setItem(i, ItemStack.EMPTY);
                    net.minecraft.world.entity.item.ItemEntity ie = new net.minecraft.world.entity.item.ItemEntity(level, p.getX(), p.getY() + 0.5, p.getZ(), give); ie.setPickUpDelay(0); level.addFreshEntity(ie); }
            }
            var rel = a.persona.relationOrNew(p.getUUID(), p.getName().getString(), true, a.now());
            rel.nudge("obligation", -0.2); rel.nudge("familiarity", 0.05);
            a.persona.remember(new com.adventurersmod.persona.MemoryEvent(a.now(), "task_done", p.getUUID().toString(), p.getName().getString(), 0.3, 0.5));
            a.task = null;
            return Status.DONE;
        }
    }

    // ------------------------------------------------------------------ persistence
    private static final Gson GSON = new Gson();
    public String save() {
        JsonObject o = new JsonObject();
        o.addProperty("type", type.name()); o.addProperty("owner", owner.toString()); o.addProperty("ownerName", ownerName);
        o.addProperty("origin", origin.asLong()); o.addProperty("goal", goal); o.addProperty("progress", progress); o.addProperty("started", started); o.addProperty("done", done);
        return o.toString();
    }
    public static PlayerTask load(String s) {
        try {
            JsonObject o = JsonParser.parseString(s).getAsJsonObject();
            PlayerTask t = new PlayerTask();
            t.type = Type.valueOf(o.get("type").getAsString()); t.owner = UUID.fromString(o.get("owner").getAsString()); t.ownerName = o.get("ownerName").getAsString();
            t.origin = BlockPos.of(o.get("origin").getAsLong()); t.goal = o.get("goal").getAsInt(); t.progress = o.get("progress").getAsInt();
            t.started = o.get("started").getAsLong(); t.done = o.get("done").getAsBoolean();
            return t;
        } catch (Exception e) { return null; }
    }
}
