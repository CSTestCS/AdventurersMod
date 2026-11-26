package com.adventurersmod.dialogue.engine;

/**
 * Explicit, structured outcome of a dialogue (never inferred from text). The game adapter applies these.
 * type: DISCLOSE, GREETED, PROPOSE, QUESTION, PROMISE, DEMAND, THREAT, REFUSE, ACCEPT, OFFER, END, TOPIC, or goal-defined.
 */
public record StateEffect(String type, String subjectId, Object payload, String listenerId) {}
