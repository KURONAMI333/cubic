package com.kuronami.cubic.api.rig;

import com.kuronami.cubic.api.voxel.VoxelTexture;
import com.kuronami.cubic.api.voxel.VoxelTile;
import java.util.Arrays;
import java.util.Objects;

/**
 * Immutable 6-face UV layout for a {@link VoxelBox}, indexed by standard face directions
 * ({@code +X, -X, +Y, -Y, +Z, -Z}).
 */
public final class BoxUvLayout {
    public static final int POS_X = VoxelTile.FACE_POS_X;
    public static final int NEG_X = VoxelTile.FACE_NEG_X;
    public static final int POS_Y = VoxelTile.FACE_POS_Y;
    public static final int NEG_Y = VoxelTile.FACE_NEG_Y;
    public static final int POS_Z = VoxelTile.FACE_POS_Z;
    public static final int NEG_Z = VoxelTile.FACE_NEG_Z;

    private final FaceUv[] faces;

    private BoxUvLayout(FaceUv posX, FaceUv negX, FaceUv posY, FaceUv negY, FaceUv posZ, FaceUv negZ) {
        this.faces = new FaceUv[] {
            Objects.requireNonNull(posX, "posX"),
            Objects.requireNonNull(negX, "negX"),
            Objects.requireNonNull(posY, "posY"),
            Objects.requireNonNull(negY, "negY"),
            Objects.requireNonNull(posZ, "posZ"),
            Objects.requireNonNull(negZ, "negZ")
        };
    }

    public static BoxUvLayout ofAll(FaceUv face) {
        Objects.requireNonNull(face, "face");
        return new BoxUvLayout(face, face, face, face, face, face);
    }

    public static BoxUvLayout ofAll(VoxelTexture texture) {
        return ofAll(FaceUv.of(texture));
    }

    /**
     * Backward-compatible layout mapping {@code topTex} onto {@code +Y / -Y} and {@code sideTex}
     * onto {@code +X / -X / +Z / -Z}.
     */
    public static BoxUvLayout ofSideTop(VoxelTexture sideTex, VoxelTexture topTex) {
        FaceUv side = FaceUv.of(sideTex);
        FaceUv top = FaceUv.of(topTex);
        return new BoxUvLayout(side, side, top, top, side, side);
    }

    public static BoxUvLayout ofFaces(
            FaceUv posX, FaceUv negX, FaceUv posY, FaceUv negY, FaceUv posZ, FaceUv negZ) {
        return new BoxUvLayout(posX, negX, posY, negY, posZ, negZ);
    }

    public static Builder builder() {
        return new Builder();
    }

    public static Builder builder(VoxelTexture defaultTexture) {
        return new Builder(FaceUv.of(defaultTexture));
    }

    public FaceUv face(int faceDir) {
        if (faceDir < 0 || faceDir >= 6) {
            throw new IllegalArgumentException("faceDir must be in [0, 5], got: " + faceDir);
        }
        return faces[faceDir];
    }

    public FaceUv posX() {
        return faces[POS_X];
    }

    public FaceUv negX() {
        return faces[NEG_X];
    }

    public FaceUv posY() {
        return faces[POS_Y];
    }

    public FaceUv negY() {
        return faces[NEG_Y];
    }

    public FaceUv posZ() {
        return faces[POS_Z];
    }

    public FaceUv negZ() {
        return faces[NEG_Z];
    }

    @Override
    public boolean equals(Object obj) {
        if (this == obj) {
            return true;
        }
        if (!(obj instanceof BoxUvLayout other)) {
            return false;
        }
        return Arrays.equals(faces, other.faces);
    }

    @Override
    public int hashCode() {
        return Arrays.hashCode(faces);
    }

    @Override
    public String toString() {
        return "BoxUvLayout[+X=" + faces[POS_X]
                + ", -X=" + faces[NEG_X]
                + ", +Y=" + faces[POS_Y]
                + ", -Y=" + faces[NEG_Y]
                + ", +Z=" + faces[POS_Z]
                + ", -Z=" + faces[NEG_Z] + "]";
    }

    public static final class Builder {
        private FaceUv posX;
        private FaceUv negX;
        private FaceUv posY;
        private FaceUv negY;
        private FaceUv posZ;
        private FaceUv negZ;

        private Builder() {
            this(FaceUv.hidden());
        }

        private Builder(FaceUv initial) {
            this.posX = initial;
            this.negX = initial;
            this.posY = initial;
            this.negY = initial;
            this.posZ = initial;
            this.negZ = initial;
        }

        public Builder posX(FaceUv face) {
            this.posX = Objects.requireNonNull(face, "posX");
            return this;
        }

        public Builder negX(FaceUv face) {
            this.negX = Objects.requireNonNull(face, "negX");
            return this;
        }

        public Builder posY(FaceUv face) {
            this.posY = Objects.requireNonNull(face, "posY");
            return this;
        }

        public Builder negY(FaceUv face) {
            this.negY = Objects.requireNonNull(face, "negY");
            return this;
        }

        public Builder posZ(FaceUv face) {
            this.posZ = Objects.requireNonNull(face, "posZ");
            return this;
        }

        public Builder negZ(FaceUv face) {
            this.negZ = Objects.requireNonNull(face, "negZ");
            return this;
        }

        public Builder sides(FaceUv face) {
            Objects.requireNonNull(face, "face");
            this.posX = face;
            this.negX = face;
            this.posZ = face;
            this.negZ = face;
            return this;
        }

        public Builder topBottom(FaceUv face) {
            Objects.requireNonNull(face, "face");
            this.posY = face;
            this.negY = face;
            return this;
        }

        public BoxUvLayout build() {
            return new BoxUvLayout(posX, negX, posY, negY, posZ, negZ);
        }
    }
}
