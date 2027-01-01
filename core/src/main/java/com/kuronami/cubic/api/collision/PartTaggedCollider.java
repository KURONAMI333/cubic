package com.kuronami.cubic.api.collision;

import com.kuronami.cubic.api.rig.PartMask;
import com.kuronami.cubic.api.rig.PartTransform;
import com.kuronami.cubic.api.rig.RigKinematics;
import com.kuronami.cubic.api.rig.VoxelRigDef;
import com.kuronami.cubic.api.voxel.GridSpec;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;

/**
 * Immutable voxel collider with owner-part attribution, deterministic overlap priority, and
 * kinematics-backed local hit conversion.
 */
public final class PartTaggedCollider {
    private final VoxelCollider combined;
    private final GridSpec spec;
    private final RigKinematics kinematics;
    private final Map<Integer, VoxelCollider> partColliders;
    private final Map<String, VoxelCollider> partCollidersByName;
    private final int[] priorityOwnerIndices;
    private final List<String> priorityOrder;
    private final PartMask mask;
    private final long estimatedMemoryBytes;

    public PartTaggedCollider(
            VoxelCollider combined,
            GridSpec spec,
            RigKinematics kinematics,
            Map<Integer, VoxelCollider> partColliders,
            List<String> priorityOrder,
            PartMask mask) {
        this.combined = Objects.requireNonNull(combined, "combined");
        this.spec = Objects.requireNonNull(spec, "spec");
        this.kinematics = Objects.requireNonNull(kinematics, "kinematics");
        this.mask = mask != null ? mask : PartMask.ALL;

        VoxelRigDef def = kinematics.definition();
        TreeMap<Integer, VoxelCollider> sorted = new TreeMap<>();
        if (partColliders != null) {
            for (Map.Entry<Integer, VoxelCollider> entry : partColliders.entrySet()) {
                Integer idx = entry.getKey();
                VoxelCollider collider = entry.getValue();
                if (idx == null || collider == null || collider.isEmpty()) {
                    continue;
                }
                sorted.put(idx, collider);
            }
        }
        LinkedHashMap<Integer, VoxelCollider> byIndex = new LinkedHashMap<>();
        LinkedHashMap<String, VoxelCollider> byName = new LinkedHashMap<>();
        for (Map.Entry<Integer, VoxelCollider> entry : sorted.entrySet()) {
            int ownerIdx = entry.getKey();
            byIndex.put(ownerIdx, entry.getValue());
            if (ownerIdx >= 0 && ownerIdx < def.partCount()) {
                byName.put(def.partName(ownerIdx), entry.getValue());
            }
        }
        this.partColliders = Collections.unmodifiableMap(byIndex);
        this.partCollidersByName = Collections.unmodifiableMap(byName);

        List<String> explicit = priorityOrder != null ? priorityOrder : Collections.emptyList();
        ArrayList<String> explicitCopy = new ArrayList<>(explicit.size());
        LinkedHashSet<Integer> ordered = new LinkedHashSet<>();
        for (String name : explicit) {
            if (name == null) {
                throw new IllegalArgumentException("priorityOrder must not contain null");
            }
            explicitCopy.add(name);
            int partIndex = def.partIndex(name);
            if (partIndex >= 0) {
                int owner = def.ownerPartIndex(partIndex);
                if (byIndex.containsKey(owner)) {
                    ordered.add(owner);
                }
            }
        }
        this.priorityOrder = Collections.unmodifiableList(explicitCopy);

        ArrayList<Integer> remaining = new ArrayList<>(byIndex.keySet());
        remaining.sort(Collections.reverseOrder());
        for (Integer owner : remaining) {
            ordered.add(owner);
        }
        int[] priority = new int[ordered.size()];
        int p = 0;
        for (Integer owner : ordered) {
            priority[p++] = owner;
        }
        this.priorityOwnerIndices = priority;

        long mem = combined.estimatedMemoryBytes();
        for (VoxelCollider collider : byIndex.values()) {
            mem += collider.estimatedMemoryBytes() + 64L;
        }
        mem += 128L + (long) byIndex.size() * 32L + (long) priority.length * 4L;
        this.estimatedMemoryBytes = mem;
    }

    public VoxelCollider combined() {
        return combined;
    }

    public boolean isEmpty() {
        return combined.isEmpty();
    }

    public GridSpec spec() {
        return spec;
    }

    public RigKinematics kinematics() {
        return kinematics;
    }

    public PartMask mask() {
        return mask;
    }

    public List<String> priorityOrder() {
        return priorityOrder;
    }

    public Set<String> presentParts() {
        return partCollidersByName.keySet();
    }

    public Set<Integer> presentPartIndices() {
        return partColliders.keySet();
    }

    public VoxelCollider colliderForPart(String partName) {
        if (partName == null) {
            return VoxelCollider.EMPTY;
        }
        VoxelCollider direct = partCollidersByName.get(partName);
        if (direct != null) {
            return direct;
        }
        VoxelRigDef def = kinematics.definition();
        int partIndex = def.partIndex(partName);
        if (partIndex < 0) {
            return VoxelCollider.EMPTY;
        }
        return colliderForPart(partIndex);
    }

    public VoxelCollider colliderForPart(int partIndex) {
        VoxelRigDef def = kinematics.definition();
        if (partIndex < 0 || partIndex >= def.partCount()) {
            return VoxelCollider.EMPTY;
        }
        int owner = def.ownerPartIndex(partIndex);
        VoxelCollider collider = partColliders.get(owner);
        return collider != null ? collider : VoxelCollider.EMPTY;
    }

    public int partIndexAt(int vx, int vy, int vz) {
        for (int owner : priorityOwnerIndices) {
            VoxelCollider collider = partColliders.get(owner);
            if (collider != null && collider.isOccupied(vx, vy, vz)) {
                return owner;
            }
        }
        return -1;
    }

    public String partNameAt(int vx, int vy, int vz) {
        int index = partIndexAt(vx, vy, vz);
        if (index < 0) {
            return null;
        }
        return kinematics.definition().partName(index);
    }

    public String partNameAtPoint(double x, double y, double z) {
        if (!Double.isFinite(x) || !Double.isFinite(y) || !Double.isFinite(z)) {
            return null;
        }
        double n = spec.cellsPerBlock();
        double fx = StrictMath.floor(x * n);
        double fy = StrictMath.floor(y * n);
        double fz = StrictMath.floor(z * n);
        if (fx < Integer.MIN_VALUE || fx > Integer.MAX_VALUE
                || fy < Integer.MIN_VALUE || fy > Integer.MAX_VALUE
                || fz < Integer.MIN_VALUE || fz > Integer.MAX_VALUE) {
            return null;
        }
        return partNameAt((int) fx, (int) fy, (int) fz);
    }

    public Optional<PartRaycastHit> raycast(
            double ox, double oy, double oz,
            double dx, double dy, double dz,
            double maxDist) {
        Optional<VoxelRaycastHit> hitOpt = combined.raycast(ox, oy, oz, dx, dy, dz, maxDist);
        if (hitOpt.isEmpty()) {
            return Optional.empty();
        }
        VoxelRaycastHit hit = hitOpt.get();
        int owner = partIndexAt(hit.vx(), hit.vy(), hit.vz());
        if (owner < 0) {
            return Optional.empty();
        }
        boolean hasLocal = false;
        double lx = 0.0;
        double ly = 0.0;
        double lz = 0.0;
        PartTransform transform = kinematics.transform(owner);
        if (transform != null && !transform.isPruned()) {
            double[] local = new double[3];
            if (transform.toLocalPoint(hit.hitX(), hit.hitY(), hit.hitZ(), local)) {
                hasLocal = true;
                lx = local[0];
                ly = local[1];
                lz = local[2];
            }
        }
        return Optional.of(new PartRaycastHit(
                hit,
                owner,
                kinematics.definition().partName(owner),
                hasLocal,
                lx,
                ly,
                lz));
    }

    public long estimatedMemoryBytes() {
        return estimatedMemoryBytes;
    }

    @Override
    public boolean equals(Object obj) {
        if (this == obj) {
            return true;
        }
        if (!(obj instanceof PartTaggedCollider other)) {
            return false;
        }
        return combined.equals(other.combined)
                && spec.equals(other.spec)
                && kinematics.equals(other.kinematics)
                && partColliders.equals(other.partColliders)
                && Arrays.equals(priorityOwnerIndices, other.priorityOwnerIndices)
                && priorityOrder.equals(other.priorityOrder)
                && mask.equals(other.mask);
    }

    @Override
    public int hashCode() {
        int h = combined.hashCode();
        h = 31 * h + spec.hashCode();
        h = 31 * h + kinematics.hashCode();
        h = 31 * h + partColliders.hashCode();
        h = 31 * h + Arrays.hashCode(priorityOwnerIndices);
        h = 31 * h + priorityOrder.hashCode();
        h = 31 * h + mask.hashCode();
        return h;
    }

    @Override
    public String toString() {
        return "PartTaggedCollider[spec=" + spec
                + ", parts=" + partColliders.size()
                + ", voxels=" + combined.occupiedVoxelCount() + "]";
    }
}
