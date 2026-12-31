package com.kuronami.cubic.common.v1;

import com.kuronami.cubic.api.collision.TranslatingCollider;
import com.kuronami.cubic.api.collision.VoxelCollider;
import com.kuronami.cubic.api.model.CollisionClipTable;
import com.kuronami.cubic.api.rig.GridBaker;
import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;

/**
 * Both-side safe Minecraft {@link VoxelShape} wrapper around a pre-baked {@link CollisionClipTable}
 * (MC 1.20.1).
 */
public final class BakedClipShapes {
    private final CollisionClipTable table;
    private final IdentityHashMap<VoxelCollider, Map<BlockPos, VoxelShape>> shapesByCollider;
    private final List<BlockPos> sweptBlockPositions;

    public BakedClipShapes(CollisionClipTable table) {
        this.table = Objects.requireNonNull(table, "table");
        List<VoxelCollider> uniques = table.uniqueColliders();
        IdentityHashMap<VoxelCollider, Map<BlockPos, VoxelShape>> byCol =
                new IdentityHashMap<>(Math.max(4, uniques.size() * 2));
        for (VoxelCollider collider : uniques) {
            byCol.put(collider, CubicCollision.toBlockShapeMap(collider));
        }
        this.shapesByCollider = byCol;

        List<CollisionClipTable.BlockCoord> coords = table.sweptBlocks();
        List<BlockPos> positions = new ArrayList<>(coords.size());
        for (CollisionClipTable.BlockCoord c : coords) {
            positions.add(new BlockPos(c.x(), c.y(), c.z()));
        }
        this.sweptBlockPositions = Collections.unmodifiableList(positions);
    }

    public VoxelShape shapeAt(double timeSec, BlockPos relPos) {
        Objects.requireNonNull(relPos, "relPos");
        VoxelCollider collider = table.colliderAt(timeSec);
        Map<BlockPos, VoxelShape> map = shapesByCollider.get(collider);
        if (map == null || map.isEmpty()) {
            return Shapes.empty();
        }
        return map.getOrDefault(relPos, Shapes.empty());
    }

    public Map<BlockPos, VoxelShape> blockShapesAt(double timeSec) {
        VoxelCollider collider = table.colliderAt(timeSec);
        Map<BlockPos, VoxelShape> map = shapesByCollider.get(collider);
        return map != null ? map : Collections.emptyMap();
    }

    public List<BlockPos> sweptBlockPositions() {
        return sweptBlockPositions;
    }

    public CollisionClipTable table() {
        return table;
    }

    public boolean isPureTranslation() {
        return table.isPureTranslation();
    }

    public TranslatingCollider createTranslatingCollider(GridBaker baker) {
        return table.createTranslatingCollider(baker);
    }

    public void updateTranslatingCollider(TranslatingCollider collider, double timeSec) {
        table.updateTranslatingCollider(collider, timeSec);
    }
}
