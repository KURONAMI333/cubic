package com.kuronami.cubic.api.lod;

/**
 * Immutable distance-based level-of-detail budget and cadence policy.
 */
public final class DistanceBudget {
    private static final DistanceBudget DISABLED = new DistanceBudget(false, 0, 0.0, 0.0, 0.0, 0.0);

    private final boolean enabled;
    private final int maxInstances;
    private final double fullDist;
    private final double reducedDist;
    private final double sleepDist;
    private final double cullDist;
    private final double fullDistSq;
    private final double reducedDistSq;
    private final double sleepDistSq;
    private final double cullDistSq;

    private DistanceBudget(
        boolean enabled,
        int maxInstances,
        double fullDist,
        double reducedDist,
        double sleepDist,
        double cullDist
    ) {
        this.enabled = enabled;
        this.maxInstances = maxInstances;
        this.fullDist = fullDist;
        this.reducedDist = reducedDist;
        this.sleepDist = sleepDist;
        this.cullDist = cullDist;
        this.fullDistSq = fullDist * fullDist;
        this.reducedDistSq = reducedDist * reducedDist;
        this.sleepDistSq = sleepDist * sleepDist;
        this.cullDistSq = cullDist * cullDist;
    }

    public static DistanceBudget of(
        int maxInstances,
        double fullDist,
        double reducedDist,
        double sleepDist,
        double cullDist
    ) {
        if (maxInstances < 0) {
            throw new IllegalArgumentException("maxInstances must be >= 0");
        }
        if (!Double.isFinite(fullDist) || !Double.isFinite(reducedDist)
            || !Double.isFinite(sleepDist) || !Double.isFinite(cullDist)) {
            throw new IllegalArgumentException("All distances must be finite");
        }
        if (fullDist < 0.0 || fullDist > reducedDist || reducedDist > sleepDist || sleepDist > cullDist) {
            throw new IllegalArgumentException("Distances must satisfy 0 <= full <= reduced <= sleep <= cull");
        }
        return new DistanceBudget(true, maxInstances, fullDist, reducedDist, sleepDist, cullDist);
    }

    public static DistanceBudget disabled() {
        return DISABLED;
    }

    public LodTier classify(double distSq) {
        return classify(distSq, true);
    }

    public LodTier classify(double distSq, boolean supportsSleep) {
        if (!enabled || maxInstances == 0 || Double.isNaN(distSq) || distSq > cullDistSq) {
            return LodTier.CULLED;
        }
        if (distSq <= fullDistSq) {
            return LodTier.FULL;
        }
        if (distSq <= reducedDistSq) {
            return LodTier.REDUCED;
        }
        if (supportsSleep && distSq <= sleepDistSq) {
            return LodTier.SLEEP;
        }
        return LodTier.CULLED;
    }

    public boolean shouldTick(long simTick, int instanceHash, LodTier tier) {
        if (tier == LodTier.FULL) {
            return ((simTick + instanceHash) & 1L) == 0L;
        }
        if (tier == LodTier.REDUCED) {
            return ((simTick + instanceHash) & 3L) == 0L;
        }
        return false;
    }

    public boolean shouldTick(long simTick, int instanceHash, LodTier tier, int fullInterval, int reducedInterval) {
        if (fullInterval < 1 || reducedInterval < 1) {
            throw new IllegalArgumentException("Intervals must be >= 1");
        }
        if (tier == LodTier.FULL) {
            return Math.floorMod(simTick + instanceHash, fullInterval) == 0;
        }
        if (tier == LodTier.REDUCED) {
            return Math.floorMod(simTick + instanceHash, reducedInterval) == 0;
        }
        return false;
    }

    public int maxInstances() {
        return maxInstances;
    }

    public double fullDist() {
        return fullDist;
    }

    public double reducedDist() {
        return reducedDist;
    }

    public double sleepDist() {
        return sleepDist;
    }

    public double cullDist() {
        return cullDist;
    }

    public boolean isEnabled() {
        return enabled;
    }
}
