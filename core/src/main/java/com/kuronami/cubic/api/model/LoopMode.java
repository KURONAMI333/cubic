package com.kuronami.cubic.api.model;

/**
 * Playback loop behavior for a {@link BlockbenchAnimation}.
 */
public enum LoopMode {
    /** Plays once from {@code 0} to {@code lengthSec}, then clamps or resets past the end. */
    PLAY_ONCE,
    /** Repeats periodically modulo {@code lengthSec}. */
    LOOP,
    /** Holds the final pose at {@code lengthSec} once playback reaches the end. */
    HOLD_ON_LAST_FRAME
}
