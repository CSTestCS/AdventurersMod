package com.adventurersmod;

import net.neoforged.neoforge.common.ModConfigSpec;

public final class Config {
    private static final ModConfigSpec.Builder B = new ModConfigSpec.Builder();
    public static final ModConfigSpec.DoubleValue SETTLEMENT_CHANCE = B.comment("Chance that a newly generated village is home to adventurers").defineInRange("population.settlementChance", 0.6, 0, 1);
    public static final ModConfigSpec.DoubleValue WILD_GROUP_CHANCE = B.comment("Chance per new chunk of a wild encounter group (hunters, expeditions, bandits, wanderers)").defineInRange("population.wildGroupChance", 0.012, 0, 1);
    public static final ModConfigSpec.IntValue MAX_LOADED = B.comment("Soft cap on loaded adventurers before new populations stop spawning").defineInRange("population.maxLoaded", 60, 0, 1000);
    public static final ModConfigSpec.IntValue CHAT_RADIUS = B.comment("Radius in blocks within which players overhear adventurer speech").defineInRange("dialogue.chatRadius", 20, 4, 128);
    public static final ModConfigSpec.BooleanValue OVERHEAR_NPC_CHATTER = B.comment("Show conversations between adventurers in nearby players' chat").define("dialogue.overhear", true);
    public static final ModConfigSpec.IntValue TASK_CHUNK_RADIUS = B.comment("Chunk radius kept loaded around an adventurer working on a player task").defineInRange("tasks.chunkRadius", 1, 0, 3);
    public static final ModConfigSpec.BooleanValue GRIEFING = B.comment("Allow adventurers to break and place blocks in the world").define("world.allowBlockChanges", true);
    public static final ModConfigSpec SPEC = B.build();
    private Config() {}
}
