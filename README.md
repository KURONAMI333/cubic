<p><img src="https://media.forgecdn.net/attachments/description/1915425/description_276859bd-20dd-4e42-9cec-f829f1e8ffc9.png" alt="Cubic — Realtime world-grid-locked voxel engine for Minecraft" width="776"></p>

# Cubic

> **"Keep every moving voxel locked to the world grid."**

Realtime grid-locked voxel animation, articulated rig rasterization, and lightweight physics library for Minecraft.

<p><img src="https://media.forgecdn.net/attachments/description/1915425/description_eb5219a6-bd73-420c-939a-3f52f2ffed69.gif" alt="Standard slanted rotation compared with Cubic realtime world-grid-locked voxelization" width="776"></p>

- **CurseForge**: https://www.curseforge.com/minecraft/mc-mods/cubic-lib
- **Client-only**: Zero server gameplay impact; safe to leave installed on dedicated servers.
- **Zero Mixins · Zero Config Files · Zero External Dependencies**: NeoForge and Forge require no extra libraries; Fabric requires only standard Fabric API (no Forge Config API Port).
- **MIT License**: Free to depend on in both open-source and proprietary mods and modpacks.
- **Multi-loader / Multi-version**: Minecraft `1.21.1` (NeoForge / Fabric), `1.20.1` (Forge / Fabric), and `26.3` (NeoForge / Fabric).

## Architecture

Cubic separates pure Java 17 voxel geometry/physics from thin per-version Minecraft rendering bridges:

- `com.kuronami.cubic.api.*` — Pure Java 17, zero Minecraft dependencies, SemVer 1.x guaranteed:
  - `api.voxel`: `GridSpec` (`SUB_16`, `SUB_8`, `SUB_4`, `SUB_2`, `BLOCK_1`, `1..32` cells/block), `FillMode` (`THIN_SAFE_CENTER`, `CENTER_SAMPLE`, `CONSERVATIVE`), `VoxelColor`, `VoxelBounds`, `VoxelTexture`, immutable `32^3`-tiled `VoxelTile` & `VoxelFrame`, scoped `VoxelWriter`.
  - `api.rig`: `VoxelBox`, hierarchical `VoxelRigDef`, rigid-only `RigPose`, caller-owned `GridBaker` (zero shared static pools, canonical occupancy-hash frame reuse, seamless neighbor-tile culling).
  - `api.motion`: `MotionStep`, `ClothConfig`/`ClothSim`, `RopeConfig`/`RopeSim`, `PendulumConfig`/`PendulumSim`, `AngleHysteresis`.
  - `api.wind`: `WindSample`, read-only `WindSampler`, immutable `WorldWind`.
  - `api.lod`: `LodTier`, `DistanceBudget`.
- `com.kuronami.cubic.client.v1.*` — Thin Minecraft client rendering bridge:
  - `CubicRenderer`: World-grid-locked `draw(...)` and shadow-pass-only `drawShadow(...)` (taking `BlockPos origin, Vec3 cameraPos, ...` on MC 1.21.1/26.3, and additionally the camera-rotated `PoseStack worldCameraPose` on MC 1.20.1), plus explicit `drawWithPose(...)` / `emitToConsumer(...)` escape hatches for entity-attached geometry.
  - `LightSampler`: Per-tile world light sampling (`LightSampler.fromLevel(level)` with 6-neighbor fallback against opaque-block blackouts, or `LightSampler.constant(light)`).
  - `RenderOptions`: Emissive, Nether directional shading, vanilla shading toggle, and offset options.
  - `ShaderCompat`: Cached reflection bridge for Iris / Oculus shader pack and shadow-pass detection.
  - `TextureSampler`: Arbitrary `W×H` ARGB texture reader with negative caching for missing resources, `4096×4096` safety bounds, and resource-reload (`F3+T`) cache clearing (on MC 26.3, vanilla skins/capes are read from `DynamicTexture#getPixels()`, while GPU readback for custom non-`DynamicTexture` subclasses returns `null`).

> **API boundary**: Depend only on `com.kuronami.cubic.api.*` and `com.kuronami.cubic.client.v1.*`. Classes under `com.kuronami.cubic.internal.*` are private and may change without notice.

## Quickstart (Inside a BlockEntityRenderer or World Render Hook)

Keep at least 1 voxel of clearance between rotating rigs and adjacent walls so rasterized cells stay cleanly separated from surrounding blocks.

**Recommended `GridBaker` lifecycle:** Share **one `GridBaker` per thread** (typically one shared instance on the client main thread across all rigs and block entities). Because `VoxelFrame` outputs are completely immutable and the baker clears its scratch grid between calls, sharing one baker across `N` rigs keeps scratch-tile memory equal to a single rig. Call `baker.trimPool()` on level unload to release retained scratch tiles.

```java
// 1. Define a reusable articulated rig once (block units, resolution-independent)
private static final VoxelRigDef WINDMILL = VoxelRigDef.builder()
    .part("hub", 0.5, 0.5, 0.5)
    .addSolidBox("hub", -0.25, -0.25, -0.25, 0.5, 0.5, 0.5, 0x8A6A4A)
    .child("hub", "blades", 0.0, 0.0, 0.375)
    .addSolidBox("blades", -0.25, -3.5, -0.125, 0.5, 7.0, 0.25, 0xD8C7A0)
    .addSolidBox("blades", -3.5, -0.25, -0.125, 7.0, 0.5, 0.25, 0xD8C7A0)
    .build();

// 2. Share one GridBaker on the client main thread across all rigs (not thread-safe; VoxelFrame is immutable)
private static final GridBaker CLIENT_BAKER = new GridBaker();
private VoxelFrame lastFrame = VoxelFrame.EMPTY;

// 3a. MC 1.21.1 (render) / MC 26.3 (submit with SubmitNodeCollector):
RigPose pose = RigPose.builder().rotateZ("blades", angleRad).build();
lastFrame = CLIENT_BAKER.bake(WINDMILL, pose, GridSpec.SUB_8, lastFrame);
if (ShaderCompat.isShadowPass()) {
    // Shadow pass only: calling drawShadow() in the main pass renders a white silhouette
    CubicRenderer.drawShadow(lastFrame, pos, cameraPos, bufferSourceOrCollector);
} else {
    CubicRenderer.draw(lastFrame, pos, cameraPos, LightSampler.fromLevel(level), bufferSourceOrCollector);
}

// 3b. MC 1.20.1 (camera orientation lives on PoseStack; pass the camera-rotated world PoseStack):
if (ShaderCompat.isShadowPass()) {
    CubicRenderer.drawShadow(lastFrame, worldCameraPose, pos, cameraPos, bufferSource);
} else {
    CubicRenderer.draw(lastFrame, worldCameraPose, pos, cameraPos, LightSampler.fromLevel(level), bufferSource);
}
```

## Gradle Dependency

Cubic publishes `core` (pure Java 17) and per-loader/per-MC artifacts with `sources` and `javadoc` JARs:

- `com.kuronami.cubic:cubic-core:1.0.0`
- `com.kuronami.cubic:cubic-neoforge-1.21.1:1.0.0` / `com.kuronami.cubic:cubic-fabric-1.21.1:1.0.0`
- `com.kuronami.cubic:cubic-forge-1.20.1:1.0.0` / `com.kuronami.cubic:cubic-fabric-1.20.1:1.0.0`
- `com.kuronami.cubic:cubic-neoforge-26.3:1.0.0` / `com.kuronami.cubic:cubic-fabric-26.3:1.0.0`

> **Forge 1.20.1 note:** The published `cubic-forge-1.20.1` JAR is reobfuscated to SRG mappings. In ForgeGradle / Architectury / Loom dev environments, declare it with `fg.deobf(...)` (for example, `implementation fg.deobf("com.kuronami.cubic:cubic-forge-1.20.1:1.0.0")` or `modImplementation("com.kuronami.cubic:cubic-forge-1.20.1:1.0.0")` when your toolchain remaps `modImplementation`).

## Powered by Cubic

- **Voxel Sway** — realtime 1/16 world-grid-locked foliage, banners, capes, ropes, and chains powered by Cubic.

## Issues & Contact

Bug reports and compatibility inquiries: CurseForge comments or X `@kuronami333` DM.

## License

MIT License — see [LICENSE](LICENSE).
