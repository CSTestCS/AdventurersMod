package com.adventurersmod.task;

import com.adventurersmod.AdventurersMod;
import com.adventurersmod.entity.Adventurer;
import java.util.*;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ChunkPos;
import net.neoforged.neoforge.common.world.chunk.RegisterTicketControllersEvent;
import net.neoforged.neoforge.common.world.chunk.TicketController;

/**
 * Adventurers carrying out a player's task keep the chunks around them loaded and ticking, as a player would.
 * Tickets are owned by the adventurer entity, follow them as they move, and are released when the task ends,
 * the adventurer dies, or (on load) the owner no longer exists.
 */
public final class ChunkLoading {
    private static final Map<UUID, Set<Long>> HELD = new HashMap<>();
    public static final TicketController CONTROLLER = new TicketController(Identifier.fromNamespaceAndPath(AdventurersMod.MODID, "task"), (level, helper) -> {
        // On world load keep the tickets so a working adventurer's chunk loads and their task resumes; remember them
        // so they can be moved or released once the adventurer ticks again.
        helper.getEntityTickets().forEach((uuid, set) -> { Set<Long> h = HELD.computeIfAbsent(uuid, k -> new HashSet<>()); set.getChunks(true).forEach(h::add); set.getChunks(false).forEach(h::add); });
    });

    public static void register(RegisterTicketControllersEvent e) { e.register(CONTROLLER); }

    public static void follow(ServerLevel level, Adventurer a, int radius) {
        ChunkPos c = a.chunkPosition();
        Set<Long> want = new HashSet<>();
        for (int dx = -radius; dx <= radius; dx++) for (int dz = -radius; dz <= radius; dz++) want.add(ChunkPos.pack(c.x() + dx, c.z() + dz));
        Set<Long> held = HELD.computeIfAbsent(a.getUUID(), k -> new HashSet<>());
        for (long l : new ArrayList<>(held)) if (!want.contains(l)) { CONTROLLER.forceChunk(level, a, ChunkPos.getX(l), ChunkPos.getZ(l), false, true); held.remove(l); }
        for (long l : want) if (held.add(l)) CONTROLLER.forceChunk(level, a, ChunkPos.getX(l), ChunkPos.getZ(l), true, true);
    }

    public static void releaseAll(ServerLevel level, Adventurer a) {
        Set<Long> held = HELD.remove(a.getUUID());
        if (held == null) return;
        for (long l : held) CONTROLLER.forceChunk(level, a, ChunkPos.getX(l), ChunkPos.getZ(l), false, true);
    }
    public static int held(Adventurer a) { return HELD.getOrDefault(a.getUUID(), Set.of()).size(); }
}
