package com.kuronami.cubic.api.rig;

import com.kuronami.cubic.api.voxel.VoxelTexture;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Immutable hierarchical definition of a voxel rig composed of named parts and local boxes.
 *
 * <p>Parts are stored in topological order (parents always precede their children).
 *
 * <p><strong>Placement guideline:</strong> When authoring animated parts near solid walls or
 * adjacent blocks, keep at least 1 voxel of clearance (at the target {@code GridSpec} resolution)
 * from wall surfaces so rotations do not clip into neighboring geometry.
 */
public final class VoxelRigDef {
    private final String[] partNames;
    private final int[] parentIndices;
    private final double[] pivotX;
    private final double[] pivotY;
    private final double[] pivotZ;
    private final VoxelBox[][] boxes;
    private final Map<String, Integer> nameToIndex;

    private VoxelRigDef(
            String[] partNames,
            int[] parentIndices,
            double[] pivotX,
            double[] pivotY,
            double[] pivotZ,
            VoxelBox[][] boxes,
            Map<String, Integer> nameToIndex) {
        this.partNames = partNames;
        this.parentIndices = parentIndices;
        this.pivotX = pivotX;
        this.pivotY = pivotY;
        this.pivotZ = pivotZ;
        this.boxes = boxes;
        this.nameToIndex = nameToIndex;
    }

    public static Builder builder() {
        return new Builder();
    }

    public int partCount() {
        return partNames.length;
    }

    public boolean hasPart(String name) {
        return name != null && nameToIndex.containsKey(name);
    }

    public int partIndex(String name) {
        if (name == null) {
            return -1;
        }
        Integer idx = nameToIndex.get(name);
        return idx != null ? idx : -1;
    }

    public String partName(int index) {
        return partNames[index];
    }

    public int parentIndex(int index) {
        return parentIndices[index];
    }

    public double pivotX(int index) {
        return pivotX[index];
    }

    public double pivotY(int index) {
        return pivotY[index];
    }

    public double pivotZ(int index) {
        return pivotZ[index];
    }

    public int boxCount(int partIdx) {
        return boxes[partIdx].length;
    }

    public VoxelBox box(int partIdx, int boxIdx) {
        return boxes[partIdx][boxIdx];
    }

    public static final class Builder {
        private static final class PartEntry {
            final String name;
            final String parent;
            final double px;
            final double py;
            final double pz;
            final List<VoxelBox> boxes = new ArrayList<>();

            PartEntry(String name, String parent, double px, double py, double pz) {
                this.name = name;
                this.parent = parent;
                this.px = px;
                this.py = py;
                this.pz = pz;
            }
        }

        private final Map<String, PartEntry> entries = new LinkedHashMap<>();

        private Builder() {
        }

        public Builder part(String name, double pivotX, double pivotY, double pivotZ) {
            validatePartName(name);
            validateFinitePivot(pivotX, pivotY, pivotZ);
            if (entries.containsKey(name)) {
                throw new IllegalArgumentException("Duplicate rig part name: " + name);
            }
            entries.put(name, new PartEntry(name, null, pivotX, pivotY, pivotZ));
            return this;
        }

        public Builder child(String parent, String name, double pivotX, double pivotY, double pivotZ) {
            validatePartName(parent);
            validatePartName(name);
            validateFinitePivot(pivotX, pivotY, pivotZ);
            if (parent.equals(name)) {
                throw new IllegalArgumentException("Part cannot be its own parent: " + name);
            }
            if (entries.containsKey(name)) {
                throw new IllegalArgumentException("Duplicate rig part name: " + name);
            }
            entries.put(name, new PartEntry(name, parent, pivotX, pivotY, pivotZ));
            return this;
        }

        public Builder addBox(String part, VoxelBox box) {
            Objects.requireNonNull(part, "part");
            Objects.requireNonNull(box, "box");
            PartEntry entry = entries.get(part);
            if (entry == null) {
                throw new IllegalArgumentException("Unknown rig part: " + part);
            }
            entry.boxes.add(box);
            return this;
        }

        public Builder addBox(
                String part,
                double ox,
                double oy,
                double oz,
                double sx,
                double sy,
                double sz,
                VoxelTexture sideTex,
                VoxelTexture topTex,
                boolean detectEmissive) {
            return addBox(part, new VoxelBox(ox, oy, oz, sx, sy, sz, sideTex, topTex, detectEmissive));
        }

        public Builder addBox(
                String part,
                double ox,
                double oy,
                double oz,
                double sx,
                double sy,
                double sz,
                BoxUvLayout uvLayout,
                boolean detectEmissive) {
            return addBox(part, new VoxelBox(ox, oy, oz, sx, sy, sz, uvLayout, detectEmissive));
        }

        public Builder addSolidBox(
                String part, double ox, double oy, double oz, double sx, double sy, double sz, int rgb) {
            return addBox(part, VoxelBox.solid(ox, oy, oz, sx, sy, sz, rgb, false));
        }

        public Builder addSolidBox(
                String part,
                double ox,
                double oy,
                double oz,
                double sx,
                double sy,
                double sz,
                int rgb,
                boolean emissive) {
            return addBox(part, VoxelBox.solid(ox, oy, oz, sx, sy, sz, rgb, emissive));
        }

        public VoxelRigDef build() {
            int count = entries.size();
            for (PartEntry entry : entries.values()) {
                if (entry.parent != null && !entries.containsKey(entry.parent)) {
                    throw new IllegalArgumentException(
                            "Parent part '" + entry.parent + "' not found for child '" + entry.name + "'");
                }
            }

            List<PartEntry> ordered = new ArrayList<>(count);
            Map<String, Integer> state = new HashMap<>(count * 2);
            for (PartEntry entry : entries.values()) {
                visitTopo(entry, state, ordered);
            }

            String[] names = new String[count];
            int[] parentIdx = new int[count];
            double[] px = new double[count];
            double[] py = new double[count];
            double[] pz = new double[count];
            VoxelBox[][] boxArr = new VoxelBox[count][];
            Map<String, Integer> map = new HashMap<>(count * 2);

            for (int i = 0; i < count; i++) {
                PartEntry e = ordered.get(i);
                names[i] = e.name;
                px[i] = e.px;
                py[i] = e.py;
                pz[i] = e.pz;
                boxArr[i] = e.boxes.toArray(new VoxelBox[0]);
                map.put(e.name, i);
                if (e.parent == null) {
                    parentIdx[i] = -1;
                } else {
                    Integer pIdx = map.get(e.parent);
                    if (pIdx == null || pIdx >= i) {
                        throw new IllegalArgumentException("Cycle detected in rig hierarchy at part: " + e.name);
                    }
                    parentIdx[i] = pIdx;
                }
            }

            return new VoxelRigDef(names, parentIdx, px, py, pz, boxArr, Collections.unmodifiableMap(map));
        }

        private void visitTopo(PartEntry entry, Map<String, Integer> state, List<PartEntry> ordered) {
            Integer st = state.get(entry.name);
            if (st != null) {
                if (st == 1) {
                    throw new IllegalArgumentException("Cycle detected in rig hierarchy involving: " + entry.name);
                }
                return;
            }
            state.put(entry.name, 1);
            if (entry.parent != null) {
                visitTopo(entries.get(entry.parent), state, ordered);
            }
            state.put(entry.name, 2);
            ordered.add(entry);
        }

        private static void validatePartName(String name) {
            Objects.requireNonNull(name, "name");
            if (name.isEmpty()) {
                throw new IllegalArgumentException("Part name must not be empty");
            }
        }

        private static void validateFinitePivot(double x, double y, double z) {
            if (!Double.isFinite(x) || !Double.isFinite(y) || !Double.isFinite(z)) {
                throw new IllegalArgumentException("Pivot coordinates must be finite");
            }
        }
    }
}
