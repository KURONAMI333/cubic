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
    private final int[] ownerPartIndices;
    private final double[] pivotX;
    private final double[] pivotY;
    private final double[] pivotZ;
    private final double[] restEulerX;
    private final double[] restEulerY;
    private final double[] restEulerZ;
    private final VoxelBox[][] boxes;
    private final Map<String, Integer> nameToIndex;
    private final double rootTx;
    private final double rootTy;
    private final double rootTz;
    private final double rootScaleW;
    private final double rootScaleH;
    private final double rootRotX;
    private final double rootRotY;
    private final double rootRotZ;
    private final boolean hasRootPlacement;
    private final boolean hasNonUnitRootScale;

    private VoxelRigDef(
            String[] partNames,
            int[] parentIndices,
            int[] ownerPartIndices,
            double[] pivotX,
            double[] pivotY,
            double[] pivotZ,
            double[] restEulerX,
            double[] restEulerY,
            double[] restEulerZ,
            VoxelBox[][] boxes,
            Map<String, Integer> nameToIndex,
            double rootTx,
            double rootTy,
            double rootTz,
            double rootScaleW,
            double rootScaleH,
            double rootRotX,
            double rootRotY,
            double rootRotZ,
            boolean hasRootPlacement) {
        this.partNames = partNames;
        this.parentIndices = parentIndices;
        this.ownerPartIndices = ownerPartIndices;
        this.pivotX = pivotX;
        this.pivotY = pivotY;
        this.pivotZ = pivotZ;
        this.restEulerX = restEulerX;
        this.restEulerY = restEulerY;
        this.restEulerZ = restEulerZ;
        this.boxes = boxes;
        this.nameToIndex = nameToIndex;
        this.rootTx = rootTx;
        this.rootTy = rootTy;
        this.rootTz = rootTz;
        this.rootScaleW = rootScaleW;
        this.rootScaleH = rootScaleH;
        this.rootRotX = rootRotX;
        this.rootRotY = rootRotY;
        this.rootRotZ = rootRotZ;
        this.hasRootPlacement = hasRootPlacement;
        this.hasNonUnitRootScale = rootScaleW != 1.0 || rootScaleH != 1.0;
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

    /**
     * Returns the index of the part that owns this part's boxes. For ordinary parts this is
     * {@code index}; for synthetic cube parts it is the originating bone part.
     */
    public int ownerPartIndex(int index) {
        return ownerPartIndices[index];
    }

    /**
     * Returns the name of the part that owns this part's boxes.
     */
    public String ownerPartName(int index) {
        return partNames[ownerPartIndices[index]];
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

    /**
     * Rest-pose intrinsic ZYX Euler X angle (radians) for part {@code index}; defaults to {@code 0}.
     */
    public double restEulerX(int index) {
        return restEulerX[index];
    }

    /**
     * Rest-pose intrinsic ZYX Euler Y angle (radians) for part {@code index}; defaults to {@code 0}.
     */
    public double restEulerY(int index) {
        return restEulerY[index];
    }

    /**
     * Rest-pose intrinsic ZYX Euler Z angle (radians) for part {@code index}; defaults to {@code 0}.
     */
    public double restEulerZ(int index) {
        return restEulerZ[index];
    }

    public double rootTx() {
        return rootTx;
    }

    public double rootTy() {
        return rootTy;
    }

    public double rootTz() {
        return rootTz;
    }

    public double rootScaleW() {
        return rootScaleW;
    }

    public double rootScaleH() {
        return rootScaleH;
    }

    public double rootRotX() {
        return rootRotX;
    }

    public double rootRotY() {
        return rootRotY;
    }

    public double rootRotZ() {
        return rootRotZ;
    }

    /**
     * Returns {@code true} if a non-identity root placement transform ({@code T * S * R}) was configured.
     */
    public boolean hasRootPlacement() {
        return hasRootPlacement;
    }

    /**
     * Returns {@code true} if root horizontal or vertical scale differs from {@code 1.0}.
     */
    public boolean hasNonUnitRootScale() {
        return hasNonUnitRootScale;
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
            final String ownerName;
            final double px;
            final double py;
            final double pz;
            double restRx;
            double restRy;
            double restRz;
            final List<VoxelBox> boxes = new ArrayList<>();

            PartEntry(
                    String name,
                    String parent,
                    String ownerName,
                    double px,
                    double py,
                    double pz,
                    double restRx,
                    double restRy,
                    double restRz) {
                this.name = name;
                this.parent = parent;
                this.ownerName = ownerName;
                this.px = px;
                this.py = py;
                this.pz = pz;
                this.restRx = restRx;
                this.restRy = restRy;
                this.restRz = restRz;
            }
        }

        private final Map<String, PartEntry> entries = new LinkedHashMap<>();
        private double rootTx;
        private double rootTy;
        private double rootTz;
        private double rootScaleW = 1.0;
        private double rootScaleH = 1.0;
        private double rootRotX;
        private double rootRotY;
        private double rootRotZ;
        private boolean hasRootPlacement;

        private Builder() {
        }

        public Builder part(String name, double pivotX, double pivotY, double pivotZ) {
            return part(name, pivotX, pivotY, pivotZ, 0.0, 0.0, 0.0);
        }

        public Builder part(
                String name,
                double pivotX,
                double pivotY,
                double pivotZ,
                double restRx,
                double restRy,
                double restRz) {
            validatePartName(name);
            validateFiniteTriple(pivotX, pivotY, pivotZ, "Pivot coordinates");
            validateFiniteTriple(restRx, restRy, restRz, "Rest Euler angles");
            if (entries.containsKey(name)) {
                throw new IllegalArgumentException("Duplicate rig part name: " + name);
            }
            entries.put(name, new PartEntry(name, null, null, pivotX, pivotY, pivotZ, restRx, restRy, restRz));
            return this;
        }

        public Builder child(String parent, String name, double pivotX, double pivotY, double pivotZ) {
            return child(parent, name, pivotX, pivotY, pivotZ, 0.0, 0.0, 0.0);
        }

        public Builder child(
                String parent,
                String name,
                double pivotX,
                double pivotY,
                double pivotZ,
                double restRx,
                double restRy,
                double restRz) {
            validatePartName(parent);
            validatePartName(name);
            validateFiniteTriple(pivotX, pivotY, pivotZ, "Pivot coordinates");
            validateFiniteTriple(restRx, restRy, restRz, "Rest Euler angles");
            if (parent.equals(name)) {
                throw new IllegalArgumentException("Part cannot be its own parent: " + name);
            }
            if (entries.containsKey(name)) {
                throw new IllegalArgumentException("Duplicate rig part name: " + name);
            }
            entries.put(name, new PartEntry(name, parent, null, pivotX, pivotY, pivotZ, restRx, restRy, restRz));
            return this;
        }

        /**
         * Adds a child part whose boxes logically belong to {@code ownerPartName}. Used for
         * synthetic cube parts so owner-based masks and collision attribution can map back to the
         * originating bone without parsing part names.
         */
        public Builder ownedChild(
                String parent,
                String name,
                String ownerPartName,
                double pivotX,
                double pivotY,
                double pivotZ,
                double restRx,
                double restRy,
                double restRz) {
            validatePartName(parent);
            validatePartName(name);
            validatePartName(ownerPartName);
            validateFiniteTriple(pivotX, pivotY, pivotZ, "Pivot coordinates");
            validateFiniteTriple(restRx, restRy, restRz, "Rest Euler angles");
            if (!entries.containsKey(ownerPartName)) {
                throw new IllegalArgumentException("Unknown owner rig part: " + ownerPartName);
            }
            if (parent.equals(name)) {
                throw new IllegalArgumentException("Part cannot be its own parent: " + name);
            }
            if (entries.containsKey(name)) {
                throw new IllegalArgumentException("Duplicate rig part name: " + name);
            }
            entries.put(
                    name,
                    new PartEntry(
                            name, parent, ownerPartName, pivotX, pivotY, pivotZ, restRx, restRy, restRz));
            return this;
        }

        /**
         * Sets the rest-pose intrinsic ZYX Euler angles (radians) for an existing part.
         */
        public Builder restEuler(String part, double restRx, double restRy, double restRz) {
            Objects.requireNonNull(part, "part");
            validateFiniteTriple(restRx, restRy, restRz, "Rest Euler angles");
            PartEntry entry = entries.get(part);
            if (entry == null) {
                throw new IllegalArgumentException("Unknown rig part: " + part);
            }
            entry.restRx = restRx;
            entry.restRy = restRy;
            entry.restRz = restRz;
            return this;
        }

        /**
         * Configures an implicit root placement transform applied in {@code T * S * R} order
         * without injecting a synthetic part name into the rig namespace.
         */
        public Builder rootPlacement(
                double tx,
                double ty,
                double tz,
                double scaleW,
                double scaleH,
                double rotX,
                double rotY,
                double rotZ) {
            validateFiniteTriple(tx, ty, tz, "Root translation");
            validateFiniteTriple(rotX, rotY, rotZ, "Root rotation");
            if (!Double.isFinite(scaleW) || !Double.isFinite(scaleH)) {
                throw new IllegalArgumentException("Root scale must be finite");
            }
            this.rootTx = tx;
            this.rootTy = ty;
            this.rootTz = tz;
            this.rootScaleW = scaleW;
            this.rootScaleH = scaleH;
            this.rootRotX = rotX;
            this.rootRotY = rotY;
            this.rootRotZ = rotZ;
            this.hasRootPlacement = tx != 0.0
                    || ty != 0.0
                    || tz != 0.0
                    || scaleW != 1.0
                    || scaleH != 1.0
                    || rotX != 0.0
                    || rotY != 0.0
                    || rotZ != 0.0;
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
            int[] ownerIdx = new int[count];
            double[] px = new double[count];
            double[] py = new double[count];
            double[] pz = new double[count];
            double[] rrx = new double[count];
            double[] rry = new double[count];
            double[] rrz = new double[count];
            VoxelBox[][] boxArr = new VoxelBox[count][];
            Map<String, Integer> map = new HashMap<>(count * 2);

            for (int i = 0; i < count; i++) {
                PartEntry e = ordered.get(i);
                names[i] = e.name;
                px[i] = e.px;
                py[i] = e.py;
                pz[i] = e.pz;
                rrx[i] = e.restRx;
                rry[i] = e.restRy;
                rrz[i] = e.restRz;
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

            for (int i = 0; i < count; i++) {
                PartEntry e = ordered.get(i);
                if (e.ownerName == null) {
                    ownerIdx[i] = i;
                } else {
                    Integer oIdx = map.get(e.ownerName);
                    if (oIdx == null) {
                        throw new IllegalArgumentException("Unknown owner rig part: " + e.ownerName);
                    }
                    ownerIdx[i] = oIdx;
                }
            }

            return new VoxelRigDef(
                    names, parentIdx, ownerIdx, px, py, pz, rrx, rry, rrz, boxArr, Collections.unmodifiableMap(map),
                    rootTx, rootTy, rootTz, rootScaleW, rootScaleH, rootRotX, rootRotY, rootRotZ, hasRootPlacement);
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

        private static void validateFiniteTriple(double x, double y, double z, String label) {
            if (!Double.isFinite(x) || !Double.isFinite(y) || !Double.isFinite(z)) {
                throw new IllegalArgumentException(label + " must be finite");
            }
        }
    }
}
