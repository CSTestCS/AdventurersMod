package com.adventurersmod.ai;

import com.adventurersmod.entity.Adventurer;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.Vec3;

/**
 * A unit of purposeful behaviour (eat, chop a tree, explore a ruin, talk to a friend...). Activities are chosen by
 * the {@link Mind} from utility; they can be interrupted by more pressing needs and resumed or abandoned later.
 */
public abstract class Activity {
    public enum Status { RUNNING, DONE, FAILED }
    public final String id;
    protected final Adventurer a;
    protected int ticks;
    protected int stuckTicks; private Vec3 lastPos; private BlockPos navTarget; private int repathTimer;
    /** Long-term activities are deferred (not forgotten) when interrupted. */
    public boolean longTerm;
    /** What the activity is about, for dialogue ("hunting", "building", ...). Must match lexicon activity.* keys. */
    public String verb = "idle";
    public int timeout = 20 * 120;

    protected Activity(String id, Adventurer a) { this.id = id; this.a = a; }

    public void start(ServerLevel level) {}
    public abstract Status tick(ServerLevel level);
    public void stop(ServerLevel level, String reason) { a.getNavigation().stop(); a.body.cancelBreak(level); a.setSprinting(false); }

    /** Utility is recomputed by the provider; activities may refine it while running (e.g. progress makes it stickier). */
    public double stickiness() { return 0.12; }

    public final Status step(ServerLevel level) {
        ticks++;
        if (ticks > timeout) return Status.FAILED;
        return tick(level);
    }

    // ------------------------------------------------------------------ movement helpers
    /** Walk toward a position; returns true once within dist. Detects being stuck. */
    protected boolean walkTo(BlockPos pos, double dist, double speed) {
        Vec3 c = Vec3.atBottomCenterOf(pos);
        if (a.position().distanceToSqr(c) <= dist * dist) { a.getNavigation().stop(); return true; }
        if (!pos.equals(navTarget) || a.getNavigation().isDone() || --repathTimer <= 0) {
            a.getNavigation().moveTo(c.x, c.y, c.z, speed);
            navTarget = pos.immutable(); repathTimer = 40;
        }
        trackStuck();
        return false;
    }
    protected boolean walkTo(Entity e, double dist, double speed) {
        if (a.distanceToSqr(e) <= dist * dist) { a.getNavigation().stop(); return true; }
        if (--repathTimer <= 0 || a.getNavigation().isDone()) { a.getNavigation().moveTo(e, speed); repathTimer = 15; }
        trackStuck();
        return false;
    }
    private void trackStuck() {
        Vec3 p = a.position();
        if (lastPos != null && p.distanceToSqr(lastPos) < 0.0025) stuckTicks++; else stuckTicks = Math.max(0, stuckTicks - 2);
        lastPos = p;
    }
    protected boolean stuck() { return stuckTicks > 100; }

    /** Walk until the block is touchable (reach + line of sight), as a player would have to. */
    protected boolean approachToTouch(BlockPos pos, double speed) {
        if (a.body.canTouch(pos)) { a.getNavigation().stop(); return true; }
        walkTo(pos, 1.5, speed);
        return false;
    }

    @Override public String toString() { return id; }
}
