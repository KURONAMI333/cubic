package com.kuronami.cubic.api.model;

import com.kuronami.cubic.api.rig.RigPose;

/**
 * Final-stage functional hook applied once to the composed pose builder after all animation
 * layers have been blended. Intended for code-driven overrides such as head tracking, load
 * sway, or part hiding ({@link RigPose.Builder#hideSubtree(String)}).
 */
@FunctionalInterface
public interface PoseModifier {
    void apply(RigPose.Builder builder, MolangContext context, double elapsedTimeSec);
}
