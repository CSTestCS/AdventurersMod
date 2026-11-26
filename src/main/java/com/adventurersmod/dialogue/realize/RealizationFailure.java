package com.adventurersmod.dialogue.realize;

/** A construction or frame cannot express the requested meaning; the realizer tries alternatives. */
public final class RealizationFailure extends RuntimeException {
    public RealizationFailure(String msg) { super(msg, null, false, false); }
}
