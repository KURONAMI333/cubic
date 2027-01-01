package com.kuronami.cubic.api.rig;

import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.Objects;
import java.util.Set;

/**
 * Immutable owner-part selection mask used when baking a subset of a {@link VoxelRigDef}.
 * Matching is always performed against {@link VoxelRigDef#ownerPartName(int)} so synthetic cube
 * parts stay attributed to their originating bone.
 */
public final class PartMask {
    public static final PartMask ALL = new PartMask(true, Collections.emptySet(), Collections.emptySet());

    private final boolean all;
    private final Set<String> included;
    private final Set<String> excluded;

    private PartMask(boolean all, Set<String> included, Set<String> excluded) {
        this.all = all;
        this.included = Collections.unmodifiableSet(included);
        this.excluded = Collections.unmodifiableSet(excluded);
    }

    public static PartMask only(String... partNames) {
        Objects.requireNonNull(partNames, "partNames");
        Set<String> names = new LinkedHashSet<>();
        for (String name : partNames) {
            if (name == null) {
                throw new IllegalArgumentException("Part mask names must not be null");
            }
            names.add(name);
        }
        if (names.isEmpty()) {
            return new PartMask(false, Collections.emptySet(), Collections.emptySet());
        }
        return new PartMask(false, names, Collections.emptySet());
    }

    public static PartMask subtree(VoxelRigDef def, String... rootPartNames) {
        Set<String> owners = ownersInSubtree(def, rootPartNames);
        if (owners.isEmpty()) {
            return new PartMask(false, Collections.emptySet(), Collections.emptySet());
        }
        return new PartMask(false, owners, Collections.emptySet());
    }

    public static PartMask excluding(String... partNames) {
        Objects.requireNonNull(partNames, "partNames");
        Set<String> names = new HashSet<>();
        for (String name : partNames) {
            if (name == null) {
                throw new IllegalArgumentException("Part mask names must not be null");
            }
            names.add(name);
        }
        if (names.isEmpty()) {
            return ALL;
        }
        return new PartMask(true, Collections.emptySet(), names);
    }

    public static PartMask excludingSubtree(VoxelRigDef def, String... rootPartNames) {
        Set<String> owners = ownersInSubtree(def, rootPartNames);
        if (owners.isEmpty()) {
            return ALL;
        }
        return new PartMask(true, Collections.emptySet(), owners);
    }

    private static Set<String> ownersInSubtree(VoxelRigDef def, String... rootPartNames) {
        Objects.requireNonNull(def, "def");
        Objects.requireNonNull(rootPartNames, "rootPartNames");
        int count = def.partCount();
        boolean[] inSubtree = new boolean[count];
        Set<String> roots = new HashSet<>(Arrays.asList(rootPartNames));
        for (int i = 0; i < count; i++) {
            if (roots.contains(def.partName(i))) {
                inSubtree[i] = true;
            }
        }
        for (int i = 0; i < count; i++) {
            int parent = def.parentIndex(i);
            if (parent >= 0 && inSubtree[parent]) {
                inSubtree[i] = true;
            }
        }
        Set<String> owners = new LinkedHashSet<>();
        for (int i = 0; i < count; i++) {
            if (inSubtree[i]) {
                owners.add(def.ownerPartName(i));
            }
        }
        return owners;
    }

    public boolean isAll() {
        return all && excluded.isEmpty();
    }

    /**
     * Name-based fallback matching used when no {@link VoxelRigDef} is available.
     */
    public boolean matches(String partName) {
        if (partName == null) {
            return false;
        }
        if (excluded.contains(partName)) {
            return false;
        }
        return all || included.contains(partName);
    }

    public boolean matches(VoxelRigDef def, int partIndex) {
        if (def == null) {
            return false;
        }
        if (partIndex < 0 || partIndex >= def.partCount()) {
            return false;
        }
        String owner = def.ownerPartName(partIndex);
        if (excluded.contains(owner)) {
            return false;
        }
        return all || included.contains(owner);
    }

    @Override
    public boolean equals(Object obj) {
        if (this == obj) {
            return true;
        }
        if (!(obj instanceof PartMask other)) {
            return false;
        }
        return all == other.all
                && included.equals(other.included)
                && excluded.equals(other.excluded);
    }

    @Override
    public int hashCode() {
        int h = Boolean.hashCode(all);
        h = 31 * h + included.hashCode();
        h = 31 * h + excluded.hashCode();
        return h;
    }

    @Override
    public String toString() {
        if (isAll()) {
            return "PartMask[ALL]";
        }
        return "PartMask[all=" + all + ", included=" + included + ", excluded=" + excluded + "]";
    }
}
