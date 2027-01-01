package com.kuronami.cubic.compat.geckolib.v1;

import com.kuronami.cubic.api.rig.RigPose;
import java.util.ArrayList;
import java.util.List;
import software.bernie.geckolib.animation.state.BoneSnapshot;
import software.bernie.geckolib.cache.object.BakedGeoModel;
import software.bernie.geckolib.cache.object.GeoBone;

public final class GeoPoseBridge {
    private GeoPoseBridge() {
    }

    public static RigPose extractPose(BakedGeoModel model) {
        if (model == null) {
            return RigPose.IDENTITY;
        }
        RigPose.Builder builder = RigPose.builder();
        for (GeoBone bone : model.topLevelBones()) {
            walk(builder, bone);
        }
        return builder.build();
    }

    public static RigPose extractPose(GeoBone topLevelBone) {
        if (topLevelBone == null) {
            return RigPose.IDENTITY;
        }
        RigPose.Builder builder = RigPose.builder();
        walk(builder, topLevelBone);
        return builder.build();
    }

    public static List<GeoBone> collectBones(BakedGeoModel model) {
        List<GeoBone> out = new ArrayList<>();
        if (model != null) {
            for (GeoBone bone : model.topLevelBones()) {
                collectRecursive(bone, out);
            }
        }
        return out;
    }

    private static void collectRecursive(GeoBone bone, List<GeoBone> out) {
        if (bone == null) {
            return;
        }
        out.add(bone);
        for (GeoBone child : bone.getChildBones()) {
            collectRecursive(child, out);
        }
    }

    private static void walk(RigPose.Builder builder, GeoBone bone) {
        if (bone == null) {
            return;
        }
        String name = bone.getName();
        if (name != null) {
            BoneSnapshot init = bone.getInitialSnapshot();
            double baseX = init != null ? init.getRotX() : 0.0;
            double baseY = init != null ? init.getRotY() : 0.0;
            double baseZ = init != null ? init.getRotZ() : 0.0;
            double drx = bone.getRotX() - baseX;
            double dry = bone.getRotY() - baseY;
            double drz = bone.getRotZ() - baseZ;
            double tx = -bone.getPosX() / 16.0;
            double ty = bone.getPosY() / 16.0;
            double tz = bone.getPosZ() / 16.0;
            double sx = bone.getScaleX();
            double sy = bone.getScaleY();
            double sz = bone.getScaleZ();
            boolean changed = drx != 0.0 || dry != 0.0 || drz != 0.0
                    || tx != 0.0 || ty != 0.0 || tz != 0.0
                    || sx != 1.0 || sy != 1.0 || sz != 1.0;
            if (changed) {
                // GeckoLib 4 GeoBone.getRotX/Y/Z() are already in radians (signed for Axis.XP/YP/ZP)
                // and include initialSnapshot rest rotation, so the delta is directly addEulerXYZ.
                builder.addEulerXYZ(name, drx, dry, drz)
                        .translate(name, tx, ty, tz)
                        .scale(name, sx, sy, sz);
            }
            if (bone.isHidingChildren()) {
                builder.hideSubtree(name);
            } else if (bone.isHidden()) {
                builder.hideSelf(name);
            }
        }
        for (GeoBone child : bone.getChildBones()) {
            walk(builder, child);
        }
    }

    public static HiddenBoneScope hideBones(BakedGeoModel model, RigPose pose) {
        List<BoneState> saved = new ArrayList<>();
        if (model == null) {
            return new HiddenBoneScope(saved);
        }
        RigPose effective = pose != null ? pose : RigPose.IDENTITY;
        List<GeoBone> bones = collectBones(model);
        for (GeoBone bone : bones) {
            saved.add(new BoneState(bone, bone.isHidden(), bone.isHidingChildren()));
        }
        for (GeoBone bone : bones) {
            String name = bone.getName();
            if (name == null) {
                continue;
            }
            if (effective.isSubtreeHidden(name)) {
                bone.setHidden(true);
            } else if (effective.isSelfHidden(name)) {
                bone.setHidden(true);
                bone.setChildrenHidden(false);
            }
        }
        return new HiddenBoneScope(saved);
    }

    private record BoneState(GeoBone bone, boolean hidden, boolean childrenHidden) {
    }

    public static final class HiddenBoneScope implements AutoCloseable {
        private final List<BoneState> saved;
        private boolean closed;

        private HiddenBoneScope(List<BoneState> saved) {
            this.saved = saved;
        }

        @Override
        public void close() {
            if (closed) {
                return;
            }
            closed = true;
            for (BoneState state : saved) {
                state.bone().setHidden(state.hidden());
                state.bone().setChildrenHidden(state.childrenHidden());
            }
        }
    }
}
