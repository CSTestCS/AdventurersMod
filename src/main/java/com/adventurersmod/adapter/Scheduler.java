package com.adventurersmod.adapter;

import java.util.*;
import net.minecraft.server.level.ServerLevel;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

/** Tiny delayed-task queue (used to pace conversational turns). */
@EventBusSubscriber(modid = com.adventurersmod.AdventurersMod.MODID)
public final class Scheduler {
    private record Job(long at, Runnable r) {}
    private static final PriorityQueue<Job> JOBS = new PriorityQueue<>(Comparator.comparingLong(Job::at));
    private static long now;
    public static synchronized void schedule(ServerLevel level, long at, Runnable r) { JOBS.add(new Job(at, r)); }
    @SubscribeEvent public static void tick(ServerTickEvent.Post e) {
        now = e.getServer().overworld().getGameTime();
        List<Job> due = new ArrayList<>();
        synchronized (Scheduler.class) { while (!JOBS.isEmpty() && JOBS.peek().at() <= now) due.add(JOBS.poll()); }
        for (Job j : due) try { j.r().run(); } catch (RuntimeException ex) { com.adventurersmod.AdventurersMod.LOG.warn("scheduled dialogue task failed", ex); }
    }
}
