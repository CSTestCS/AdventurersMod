package com.adventurersmod.dialogue.context;

/** Delivery constraints. The planner reads these as preferences; the validator enforces hard limits. */
public final class OutputConstraints {
    public enum Channel { BARK, CONVERSATION, RESPONSE, NARRATION }
    public String locale = "en_us";
    public Channel channel = Channel.CONVERSATION;
    public int maxChars = 400;
    public int maxUtterances = 6;
    public Long seed; // optional deterministic seed
}
