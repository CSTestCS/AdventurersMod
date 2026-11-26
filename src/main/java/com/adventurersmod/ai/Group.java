package com.adventurersmod.ai;

import com.google.gson.*;
import java.util.*;
import net.minecraft.core.BlockPos;

/**
 * Membership in a party: settlement, expedition crew, hunting party or gang. Shared intentions (where to go,
 * whether to enter a dangerous place) are negotiated among members through dialogue and personal judgement.
 */
public final class Group {
    public String id, kind;        // kind: settlement | crew | gang | hunters | travelers
    public UUID leader;
    public BlockPos target; public String targetKey, targetName;
    public String phase = "idle";  // idle | travel | debate | explore | return | extort
    public long phaseSince;
    public final Map<UUID, Double> votes = new HashMap<>(); // +1 enter, -1 leave
    public BlockPos camp;

    public boolean isLeader(UUID u) { return u.equals(leader); }

    public JsonObject toJson() {
        JsonObject o = new JsonObject();
        o.addProperty("id", id); o.addProperty("kind", kind); if (leader != null) o.addProperty("leader", leader.toString());
        if (target != null) o.addProperty("target", target.asLong()); if (targetKey != null) o.addProperty("targetKey", targetKey);
        if (targetName != null) o.addProperty("targetName", targetName); o.addProperty("phase", phase);
        if (camp != null) o.addProperty("camp", camp.asLong());
        return o;
    }
    public static Group fromJson(JsonObject o) {
        Group g = new Group();
        g.id = o.has("id") ? o.get("id").getAsString() : null; g.kind = o.has("kind") ? o.get("kind").getAsString() : "travelers";
        if (o.has("leader")) g.leader = UUID.fromString(o.get("leader").getAsString());
        if (o.has("target")) g.target = BlockPos.of(o.get("target").getAsLong());
        if (o.has("targetKey")) g.targetKey = o.get("targetKey").getAsString();
        if (o.has("targetName")) g.targetName = o.get("targetName").getAsString();
        if (o.has("phase")) g.phase = o.get("phase").getAsString();
        if (o.has("camp")) g.camp = BlockPos.of(o.get("camp").getAsLong());
        return g;
    }
}
