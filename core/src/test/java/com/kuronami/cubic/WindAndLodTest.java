package com.kuronami.cubic;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.kuronami.cubic.api.lod.DistanceBudget;
import com.kuronami.cubic.api.lod.LodTier;
import com.kuronami.cubic.api.wind.WindSample;
import com.kuronami.cubic.api.wind.WindSampler;
import com.kuronami.cubic.api.wind.WorldWind;
import com.kuronami.cubic.internal.wind.SimplexNoise;
import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import org.junit.jupiter.api.Test;

/**
 * Verifies WorldWind strict immutability and dimension/weather/shelter behavior,
 * plus DistanceBudget boundary classification and tick-cadence thinning.
 */
final class WindAndLodTest {
    @Test
    void worldWindAndSupportingClassesHaveZeroMutableFields() {
        assertAllFieldsFinal(WorldWind.class);
        assertAllFieldsFinal(WindSample.class);
        assertAllFieldsFinal(SimplexNoise.class);
    }

    @Test
    void overworldWindIsSpatiallyContinuousAndScalesWithWeatherAndShelter() {
        WorldWind wind = WorldWind.DEFAULT;

        // Spatial continuity
        WindSample a = wind.sample(12.0, 64.0, -8.0, 10.5, 1.0f, 0.0f, 0.0f, WindSampler.DIM_OVERWORLD);
        WindSample b = wind.sample(12.02, 64.0, -8.0, 10.5, 1.0f, 0.0f, 0.0f, WindSampler.DIM_OVERWORLD);
        double delta = Math.sqrt(
                Math.pow(a.x() - b.x(), 2) + Math.pow(a.y() - b.y(), 2) + Math.pow(a.z() - b.z(), 2));
        assertTrue(delta < 0.05, "Expected spatial continuity, delta=" + delta);

        // Weather scaling: clear < rain < thunder
        WindSample clear = wind.sample(5.0, 70.0, 3.0, 4.0, 1.0f, 0.0f, 0.0f, WindSampler.DIM_OVERWORLD);
        WindSample rain = wind.sample(5.0, 70.0, 3.0, 4.0, 1.0f, 1.0f, 0.0f, WindSampler.DIM_OVERWORLD);
        WindSample thunder = wind.sample(5.0, 70.0, 3.0, 4.0, 1.0f, 1.0f, 1.0f, WindSampler.DIM_OVERWORLD);
        assertTrue(clear.magnitude() > 0.0f);
        assertTrue(clear.magnitude() < rain.magnitude());
        assertTrue(rain.magnitude() < thunder.magnitude());

        // Sky-light shelter attenuation
        assertTrue(wind.isSheltered(0.0f, WindSampler.DIM_OVERWORLD));
        assertTrue(wind.isSheltered(1.0f / 15.0f, WindSampler.DIM_OVERWORLD));
        assertFalse(wind.isSheltered(1.0f, WindSampler.DIM_OVERWORLD));
        assertEquals(0.05f, WorldWind.shelterFactor(0.0f), 1e-6f);
        assertEquals(1.0f, WorldWind.shelterFactor(1.0f), 1e-6f);

        WindSample indoor = wind.sample(5.0, 70.0, 3.0, 4.0, 0.0f, 0.0f, 0.0f, WindSampler.DIM_OVERWORLD);
        assertEquals(clear.magnitude() * 0.05f, indoor.magnitude(), 1e-4f);
    }

    @Test
    void netherProvidesConstantUpdraftAndEndProvidesGentleSwell() {
        WorldWind wind = WorldWind.DEFAULT;

        for (int i = 0; i < 20; i++) {
            float sky = (i % 2 == 0) ? 0.0f : 1.0f;
            float rain = (i % 3 == 0) ? 1.0f : 0.0f;
            float thunder = (i % 4 == 0) ? 1.0f : 0.0f;
            assertFalse(wind.isSheltered(sky, WindSampler.DIM_NETHER));
            WindSample nether = wind.sample(i * 3.1, 40.0 + i, -i * 2.2, i * 0.7, sky, rain, thunder, WindSampler.DIM_NETHER);
            assertTrue(nether.y() > 0.2f, "Nether wind must always have +Y updraft, got " + nether.y());

            // Weather/skylight independent in Nether
            WindSample netherRef = wind.sample(i * 3.1, 40.0 + i, -i * 2.2, i * 0.7, 0.0f, 0.0f, 0.0f, WindSampler.DIM_NETHER);
            assertEquals(netherRef, nether);

            // End gentle swell
            assertFalse(wind.isSheltered(sky, WindSampler.DIM_END));
            WindSample end = wind.sample(i * 4.0, 64.0, i * 1.5, i * 0.5, sky, rain, thunder, WindSampler.DIM_END);
            assertTrue(end.magnitude() <= wind.baseSpeed() * 1.5);
            WindSample endRef = wind.sample(i * 4.0, 64.0, i * 1.5, i * 0.5, 1.0f, 0.0f, 0.0f, WindSampler.DIM_END);
            assertEquals(endRef, end);
        }
    }

    @Test
    void distanceBudgetEnforcesTierBoundariesSleepFlagDisabledPolicyValidationAndTickCadence() {
        DistanceBudget budget = DistanceBudget.of(32, 16.0, 32.0, 48.0, 64.0);
        assertTrue(budget.isEnabled());
        assertEquals(32, budget.maxInstances());

        // Exact boundaries
        assertEquals(LodTier.FULL, budget.classify(0.0));
        assertEquals(LodTier.FULL, budget.classify(16.0 * 16.0));
        assertEquals(LodTier.REDUCED, budget.classify(16.0 * 16.0 + 0.01));
        assertEquals(LodTier.REDUCED, budget.classify(32.0 * 32.0));
        assertEquals(LodTier.SLEEP, budget.classify(32.0 * 32.0 + 0.01, true));
        assertEquals(LodTier.SLEEP, budget.classify(48.0 * 48.0, true));
        assertEquals(LodTier.CULLED, budget.classify(48.0 * 48.0 + 0.01, true));
        assertEquals(LodTier.CULLED, budget.classify(64.0 * 64.0, true));
        assertEquals(LodTier.CULLED, budget.classify(64.0 * 64.0 + 0.01, true));
        assertEquals(LodTier.CULLED, budget.classify(Double.NaN, true));

        // supportsSleep = false culls beyond reducedDist
        assertEquals(LodTier.FULL, budget.classify(16.0 * 16.0, false));
        assertEquals(LodTier.REDUCED, budget.classify(32.0 * 32.0, false));
        assertEquals(LodTier.CULLED, budget.classify(32.0 * 32.0 + 0.01, false));
        assertEquals(LodTier.CULLED, budget.classify(40.0 * 40.0, false));
        assertEquals(LodTier.CULLED, budget.classify(64.0 * 64.0, false));
        assertEquals(LodTier.CULLED, budget.classify(64.0 * 64.0 + 0.01, false));

        // maxInstances == 0 always culls
        DistanceBudget zeroBudget = DistanceBudget.of(0, 16.0, 32.0, 48.0, 64.0);
        assertEquals(LodTier.CULLED, zeroBudget.classify(0.0));

        // disabled() always returns CULLED
        DistanceBudget disabled = DistanceBudget.disabled();
        assertFalse(disabled.isEnabled());
        assertEquals(LodTier.CULLED, disabled.classify(0.0));
        assertEquals(LodTier.CULLED, disabled.classify(1_000_000.0));
        assertEquals(LodTier.CULLED, disabled.classify(Double.NaN));

        // Invalid parameters throw IllegalArgumentException
        assertThrows(IllegalArgumentException.class, () -> DistanceBudget.of(-1, 10, 20, 30, 40));
        assertThrows(IllegalArgumentException.class, () -> DistanceBudget.of(10, -1, 20, 30, 40));
        assertThrows(IllegalArgumentException.class, () -> DistanceBudget.of(10, 25, 20, 30, 40));
        assertThrows(IllegalArgumentException.class, () -> DistanceBudget.of(10, 10, 35, 30, 40));
        assertThrows(IllegalArgumentException.class, () -> DistanceBudget.of(10, 10, 20, 45, 40));
        assertThrows(IllegalArgumentException.class, () -> DistanceBudget.of(10, Double.NaN, 20, 30, 40));
        assertThrows(IllegalArgumentException.class, () -> budget.shouldTick(0, 0, LodTier.FULL, 0, 4));
        assertThrows(IllegalArgumentException.class, () -> budget.shouldTick(0, 0, LodTier.REDUCED, 2, 0));

        // shouldTick thinning periods
        int fullTicks = 0;
        int reducedTicks = 0;
        for (long t = 0; t < 16; t++) {
            if (budget.shouldTick(t, 0, LodTier.FULL)) {
                fullTicks++;
            }
            if (budget.shouldTick(t, 0, LodTier.REDUCED)) {
                reducedTicks++;
            }
            assertFalse(budget.shouldTick(t, 0, LodTier.SLEEP));
            assertFalse(budget.shouldTick(t, 0, LodTier.CULLED));
        }
        assertEquals(8, fullTicks);
        assertEquals(4, reducedTicks);

        // Custom intervals (3 and 5)
        int customFull = 0;
        int customReduced = 0;
        for (long t = 0; t < 15; t++) {
            if (budget.shouldTick(t, 1, LodTier.FULL, 3, 5)) customFull++;
            if (budget.shouldTick(t, 1, LodTier.REDUCED, 3, 5)) customReduced++;
        }
        assertEquals(5, customFull);
        assertEquals(3, customReduced);
    }

    private static void assertAllFieldsFinal(Class<?> clazz) {
        for (Field f : clazz.getDeclaredFields()) {
            assertTrue(
                    Modifier.isFinal(f.getModifiers()),
                    "Non-final field in " + clazz.getName() + ": " + f.getName());
        }
    }
}
