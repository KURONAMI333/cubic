package com.kuronami.cubic;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.kuronami.cubic.api.motion.ClothConfig;
import com.kuronami.cubic.api.motion.ClothSim;
import com.kuronami.cubic.api.motion.MotionStep;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.junit.jupiter.api.Test;

/**
 * Verifies exact v1.0.0 backward regression compatibility of {@link ClothSim} across the three
 * Voxel Sway presets (banner 8x14, cape 6x10, captain banner 8x14) over 200 steps.
 */
final class ClothV10RegressionTest {
    private static final int STEPS = 200;
    private static final double TOLERANCE = 1e-12;
    private static final String RESOURCE_NAME = "/cloth_v10_golden.txt";

    @Test
    void voxelSwayThreePresetsMatchV10GoldenWithin1e12Over200Steps() throws IOException {
        Map<String, double[]> actual = new LinkedHashMap<>();
        actual.put("banner", runBannerPreset());
        actual.put("cape", runCapePreset());
        actual.put("captain", runCaptainPreset());

        String writeOut = System.getProperty("cubic.writeClothGolden");
        if (writeOut != null && !writeOut.isBlank()) {
            Path target = Path.of(writeOut);
            Path parent = target.getParent();
            if (parent != null) {
                Files.createDirectories(parent);
            }
            Files.writeString(target, serialize(actual), StandardCharsets.UTF_8);
            return;
        }

        Map<String, double[]> expected = loadGolden();
        assertEquals(expected.keySet(), actual.keySet(), "Preset key mismatch");

        for (Map.Entry<String, double[]> entry : expected.entrySet()) {
            String preset = entry.getKey();
            double[] exp = entry.getValue();
            double[] act = actual.get(preset);
            assertNotNull(act, "Missing actual preset: " + preset);
            assertEquals(exp.length, act.length, "Length mismatch for preset " + preset);
            double maxErr = 0.0;
            for (int i = 0; i < exp.length; i++) {
                double err = Math.abs(act[i] - exp[i]);
                if (err > maxErr) {
                    maxErr = err;
                }
                assertTrue(
                        err <= TOLERANCE,
                        String.format(
                                Locale.ROOT,
                                "Preset %s index %d diverged: expected=%.17g actual=%.17g err=%.3e",
                                preset, i, exp[i], act[i], err));
            }
            assertTrue(maxErr <= TOLERANCE, "Preset " + preset + " maxErr=" + maxErr);
        }
    }

    private static double[] runBannerPreset() {
        ClothConfig cfg = ClothConfig.builder()
                .cols(8)
                .rows(14)
                .width(20.0 / 24.0)
                .height(40.0 / 24.0)
                .cellSize(1.0 / 16.0)
                .dragNormal(3.8)
                .dragTangential(2.6)
                .velocityDamping(0.92)
                .gravity(9.8)
                .hysteresisCells(0.62)
                .pbdIterations(3)
                .maxDispPerStep(0.25)
                .build();
        ClothSim cloth = new ClothSim(cfg);
        cloth.initPinnedStrip(0.0, 1.8125, 1.5 / 24.0 + 1.0 / 32.0, 1.0, 0.0);

        MotionStep step = new MotionStep();
        step.dt = 0.05;
        for (int i = 0; i < STEPS; i++) {
            double t = i * 0.05;
            step.timeSec = t;
            step.clearAllConstraints();
            float wx = (float) (2.4 + 1.2 * Math.sin(t * 0.9));
            float wz = (float) (1.8 + 0.9 * Math.cos(t * 0.6));
            step.setWind(wx, 0.0f, wz);
            step.setCylinderExclusion(0.0, 0.0, 0.0, 1.75, 0.095);
            if (i >= 60 && i < 120) {
                step.setSphereCollider(0.25, 0.95, 0.35, 0.55);
            }
            cloth.step(step);
        }
        return concat(cloth.positions(), cloth.stablePositions());
    }

    private static double[] runCapePreset() {
        ClothConfig cfg = ClothConfig.builder()
                .cols(6)
                .rows(10)
                .width(10.0 / 16.0)
                .height(16.0 / 16.0)
                .cellSize(1.0 / 16.0)
                .dragNormal(3.8)
                .dragTangential(2.6)
                .velocityDamping(0.92)
                .gravity(9.8)
                .hysteresisCells(0.62)
                .pbdIterations(3)
                .maxDispPerStep(0.25)
                .build();
        ClothSim cloth = new ClothSim(cfg);
        cloth.initPinnedStrip(0.0, 0.0, 0.0, 1.0, 0.0);

        MotionStep step = new MotionStep();
        step.dt = 0.05;
        for (int i = 0; i < STEPS; i++) {
            double t = i * 0.05;
            step.timeSec = t;
            step.clearAllConstraints();
            step.setWind((float) (1.5 * Math.cos(t * 0.7)), 0.0f, (float) (2.2 + 0.8 * Math.sin(t * 1.1)));
            double yaw = 0.35 * Math.sin(t * 0.5);
            double rx = Math.cos(yaw);
            double rz = Math.sin(yaw);
            double bnx = -rz;
            double bnz = rx;
            double vx = 4.2 * Math.sin(t * 0.4);
            double vz = -3.8 * Math.cos(t * 0.4);
            cloth.stepMovingPinStrip(
                    step,
                    0.0, 0.0, 0.0,
                    rx, rz,
                    bnx, 0.15, bnz, 0.0625,
                    vx, 0.0, vz);
        }
        return concat(cloth.positions(), cloth.stablePositions());
    }

    private static double[] runCaptainPreset() {
        ClothConfig cfg = ClothConfig.builder()
                .cols(8)
                .rows(14)
                .width(20.0 / 24.0)
                .height(40.0 / 24.0)
                .cellSize(1.0 / 16.0)
                .dragNormal(3.8)
                .dragTangential(2.6)
                .velocityDamping(0.92)
                .gravity(9.8)
                .hysteresisCells(0.62)
                .pbdIterations(3)
                .maxDispPerStep(0.25)
                .build();
        ClothSim cloth = new ClothSim(cfg);
        cloth.initPinnedStrip(0.0, 0.0, 0.0, 1.0, 0.0);

        MotionStep step = new MotionStep();
        step.dt = 0.05;
        for (int i = 0; i < STEPS; i++) {
            double t = i * 0.05;
            step.timeSec = t;
            step.clearAllConstraints();
            step.setWind((float) (3.0 * Math.sin(t * 0.8)), 0.1f, (float) (2.5 * Math.cos(t * 0.5)));
            step.addCapsuleCollider(0.0, -1.6, -0.2, 0.0, 0.28);
            double yaw = 0.6 * Math.sin(t * 0.3);
            double rx = Math.cos(yaw);
            double rz = Math.sin(yaw);
            double bnx = -rz;
            double bnz = rx;
            cloth.stepMovingPinStrip(
                    step,
                    0.05 * Math.sin(t), 0.0, 0.05 * Math.cos(t),
                    rx, rz,
                    bnx, 0.0, bnz, 0.0625,
                    2.5, 0.0, -2.0);
        }
        return concat(cloth.positions(), cloth.stablePositions());
    }

    private static double[] concat(double[] a, double[] b) {
        double[] out = new double[a.length + b.length];
        System.arraycopy(a, 0, out, 0, a.length);
        System.arraycopy(b, 0, out, a.length, b.length);
        return out;
    }

    private static String serialize(Map<String, double[]> data) {
        StringBuilder sb = new StringBuilder();
        for (Map.Entry<String, double[]> e : data.entrySet()) {
            sb.append("# ").append(e.getKey()).append(" ").append(e.getValue().length).append('\n');
            for (double v : e.getValue()) {
                sb.append(Long.toHexString(Double.doubleToRawLongBits(v))).append('\n');
            }
        }
        return sb.toString();
    }

    private static Map<String, double[]> loadGolden() throws IOException {
        try (InputStream in = ClothV10RegressionTest.class.getResourceAsStream(RESOURCE_NAME)) {
            assertNotNull(in, "Missing golden resource: " + RESOURCE_NAME);
            Map<String, double[]> map = new LinkedHashMap<>();
            try (BufferedReader br = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8))) {
                String line;
                String currentKey = null;
                List<Double> values = null;
                while ((line = br.readLine()) != null) {
                    line = line.trim();
                    if (line.isEmpty()) {
                        continue;
                    }
                    if (line.startsWith("# ")) {
                        if (currentKey != null) {
                            map.put(currentKey, toArray(values));
                        }
                        String[] parts = line.substring(2).split("\\s+");
                        currentKey = parts[0];
                        values = new ArrayList<>(Integer.parseInt(parts[1]));
                    } else {
                        long bits = Long.parseUnsignedLong(line, 16);
                        values.add(Double.longBitsToDouble(bits));
                    }
                }
                if (currentKey != null) {
                    map.put(currentKey, toArray(values));
                }
            }
            return map;
        }
    }

    private static double[] toArray(List<Double> list) {
        double[] arr = new double[list.size()];
        for (int i = 0; i < arr.length; i++) {
            arr[i] = list.get(i);
        }
        return arr;
    }
}
