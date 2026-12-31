<p><img src="https://media.forgecdn.net/attachments/description/1915425/description_276859bd-20dd-4e42-9cec-f829f1e8ffc9.png" alt="Cubic voxel animation library banner" width="776"></p>

# Cubic

Both-side loadable voxel animation, exact voxel collision, articulated rig rasterization, and physics library for Minecraft. Moving parts are re-rasterized onto the world voxel grid (1/4 to 1/32 block resolution) so both rendering and block-grid collision stay aligned with Minecraft's block axes.

<p><img src="https://media.forgecdn.net/attachments/description/1915425/description_eb5219a6-bd73-420c-939a-3f52f2ffed69.gif" alt="Comparison of standard slanted rotation and Cubic grid-locked voxelization" width="776"></p>

- **CurseForge**: https://www.curseforge.com/minecraft/mc-mods/cubic-lib
- **Both-side loadable & vanilla-server safe**: Runs on clients and dedicated servers alike for shared deterministic collision and physics, while remaining 100% compatible when installed client-side only on vanilla servers (`displayTest = IGNORE_ALL_VERSION`, zero packets, zero registries).
- **No mixins or config files**: 0 Mixins, 0 config files, 0 registries, 0 network channels, no extra dependencies on NeoForge/Forge, and Fabric API only on Fabric (no Forge Config API Port).
- **License**: MIT. Free to depend on in open-source or closed-source mods and modpacks.
- **Targets**: Minecraft `1.21.1` (NeoForge / Fabric), `1.20.1` (Forge / Fabric), and `26.3` (NeoForge / Fabric).

## Architecture

Cubic splits its pure Java 17 geometry/physics core from both-side Minecraft collision and client-only rendering bridges:

- `com.kuronami.cubic.api.*` (pure Java 17, no Minecraft dependencies, `StrictMath` deterministic geometry, SemVer 1.x):
  - `api.voxel`: `GridSpec` (`SUB_16`, `SUB_8`, `SUB_4`, `SUB_2`, `BLOCK_1`, `1..32` cells/block), `FillMode` (`THIN_SAFE_CENTER`, `CENTER_SAMPLE`, `CONSERVATIVE`), `VoxelColor`, `VoxelBounds`, `VoxelTexture`, immutable `32^3`-tiled `VoxelTile` and `VoxelFrame` (with color-independent `geometryHash()`), scoped `VoxelWriter`.
  - `api.rig`: `FaceUv` & 6-face `BoxUvLayout`, `VoxelBox`, hierarchical `VoxelRigDef`, rigid-only `RigPose`, `CollisionSource` (`GEOMETRY_ONLY` default / `OCCUPIED_VOXELS`), `BakedRigSnapshot`, caller-owned `GridBaker` (`bake`, `bakeCollider`, `bakeWithCollider`, cross-tile face culling, hash-based reuse), and periodic symmetry `FrameCache` (`symmetryPeriodRad`, LRU memory cap).
  - `api.collision`: `Box3d`, per-block `BlockSliceCollider`, immutable 3D greedy-merged `VoxelCollider` (with 3D-DDA `raycast`, `translated`, and nearest-voxel `translatedSnapped`), `VoxelRaycastHit`, closed-form `CatenaryCurve`, `EntityCollisionHelper`, and `TranslatingCollider`.
  - `api.motion`: `MotionStep`, `ClothConfig`/`ClothSim` (arbitrary vertex pin masks, 4-corner tarps, sliding curtains with Long Range Attachment, full v1.0 strip compatibility), `RopeConfig`/`RopeSim` (per-node masses, extra loads, substepped dual-end tether, capsule/sphere/plane/cylinder colliders, `samplePointAndTangent`), `PendulumConfig`/`PendulumSim`, `AngleHysteresis`.
  - `api.wind`: `WindSample`, read-only `WindSampler`, immutable `WorldWind`.
  - `api.lod`: `LodTier`, `DistanceBudget`.
- `com.kuronami.cubic.common.v1.*` (Minecraft common bridge, safe on dedicated servers, zero client class references):
  - `CubicCollision`: Direct `BitSetDiscreteVoxelShape` O(1)-indexed `VoxelShape` conversion (`toVoxelShape`, `toBlockShapeMap`), `toWorldAabbs`, and `raycast` without slow `Shapes.or` loops.
- `com.kuronami.cubic.client.v1.*` (Minecraft client-only rendering bridge, never loaded on servers):
  - `CubicRenderer`: World-grid-locked `draw(...)` and shadow-pass-only `drawShadow(...)` (taking `BlockPos origin, Vec3 cameraPos, ...` on MC 1.21.1/26.3, plus the camera-rotated `PoseStack worldCameraPose` on MC 1.20.1), along with `drawWithPose(...)` and `emitToConsumer(...)` for entity-attached geometry.
  - `LightSampler`: Per-tile world light sampling (`LightSampler.fromLevel(level)` with 6-neighbor fallback against opaque-block blackouts, or `LightSampler.constant(light)`).
  - `RenderOptions`: Emissive, Nether directional shading, vanilla shading toggle, and continuous `withOffset` options.
  - `ShaderCompat`: Cached reflection bridge for Iris / Oculus shader pack and shadow-pass detection.
  - `TextureSampler`: Arbitrary `W×H` ARGB texture reader with negative caching for missing resources, `4096×4096` safety bounds, and resource-reload (`F3+T`) cache clearing (on MC 26.3, vanilla skins/capes are read from `DynamicTexture#getPixels()`, while GPU readback for custom non-`DynamicTexture` subclasses returns `null`).

Note: Depend only on `com.kuronami.cubic.api.*`, `com.kuronami.cubic.common.v1.*`, and `com.kuronami.cubic.client.v1.*`. Classes under `com.kuronami.cubic.internal.*` are private and may change without notice.

## Quickstart (Rendering Inside a BlockEntityRenderer)

Leave at least 1 voxel of clearance between rotating rigs and adjacent walls so rasterized cells do not overlap neighboring blocks.

Share one `GridBaker` per thread (for example, one on the client main thread and one on the server thread). Because `VoxelFrame`, `VoxelCollider`, and `BakedRigSnapshot` outputs are immutable and the baker clears its scratch grid between calls, sharing one baker across `N` rigs keeps scratch memory to a single rig. Call `baker.trimPool()` on level unload to release retained scratch tiles.

```java
// 1. Define a reusable articulated rig once (block units, resolution-independent)
private static final VoxelRigDef WINDMILL = VoxelRigDef.builder()
    .part("hub", 0.5, 0.5, 0.5)
    .addSolidBox("hub", -0.25, -0.25, -0.25, 0.5, 0.5, 0.5, 0x8A6A4A)
    .child("hub", "blades", 0.0, 0.0, 0.375)
    .addSolidBox("blades", -0.25, -3.5, -0.125, 0.5, 7.0, 0.25, 0xD8C7A0)
    .addSolidBox("blades", -3.5, -0.25, -0.125, 7.0, 0.5, 0.25, 0xD8C7A0)
    .build();

// 2. Share one GridBaker on the client main thread (or wrap in FrameCache for periodic rigs)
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

## Exact Voxel Collision & Motion Contracts (`common.v1.CubicCollision`)

Every block whose collision shape changes dynamically must be registered with `BlockBehaviour.Properties#dynamicShape()`, and should call `level.sendBlockUpdated(pos, state, state, Block.UPDATE_ALL)` when its static shape changes so pathfinding caches refresh.

1. **`STATIC` (sculpted / state-driven blocks)**: Bake with `GridBaker.bakeCollider(...)` only when voxels change (using `CollisionSource.GEOMETRY_ONLY` by default so client resource packs cannot desync server collision), then return `CubicCollision.toVoxelShape(collider, 0, 0, 0)` from `getShape`/`getCollisionShape`.
2. **`STEPPED` / `PROXY_VOLUME` (drawbridges, gates, walkable structures)**: Place invisible `dynamicShape()` proxy blocks across the swept volume once on placement (0 per-tick `setBlock`). Each proxy returns `CubicCollision.toVoxelShape(controller.currentCollider(), bx, by, bz)` in O(1), keeping real block shapes underfoot so `allow-flight=false` servers do not kick standing players.
3. **`CONTINUOUS` (rotating blades, pushers)**: On server and client ticks, evaluate `EntityCollisionHelper.computePushOut(...)` against the current-tick `VoxelCollider` (collision aligns to within 1 grid cell of the tick pose).
4. **Smooth Axis-Aligned Translation + Snapped Collision (`TranslatingCollider`)**: For drawers, sliding doors, elevators, gondolas, and moving platforms that translate without rotating:
   - Bake a single immutable `VoxelFrame` and `VoxelCollider` once.
   - Render with `RenderOptions.builder().offset(...)` using `translatingCollider.interpolatedOffset(partialTick, out)` (0.00 ms CPU re-bake; faces remain world-axis-aligned).
   - Serve collision via `translatingCollider.currentCollider()` (nearest `1/n` voxel snap with max error `<= 0.5/n` blocks, zero allocation on ticks where the snapped cell does not change) and carry standing entities smoothly with `translatingCollider.tickDelta(delta)` + `EntityCollisionHelper.isStandingOn(...)`.
   - **Z-fighting clearance**: Leave at least 1 voxel of clearance (or a recessed rail/groove) between moving parts and flush stationary walls so coplanar faces do not Z-fight during sub-voxel translation.

```java
// Server-safe collision bake (zero mesh generation) + O(1) VoxelShape lookup
VoxelCollider collider = SERVER_BAKER.bakeCollider(BRIDGE_RIG, pose, GridSpec.SUB_8, previousCollider);
VoxelShape blockShape = CubicCollision.toVoxelShape(collider, relBx, relBy, relBz);

// Periodic rotating rig cache with 3-blade rotational symmetry (1/3 memory)
FrameCache cache = FrameCache.builder(WINDMILL_3BLADE, GridSpec.SUB_8, this::poseForAngle)
    .slotCount(32)
    .rotationalSymmetry(3)
    .maxCachedFrames(32)
    .buildCollider(true)
    .build();
BakedRigSnapshot snap = cache.getOrBake(angleRad, CLIENT_BAKER); // 0.00 ms CPU re-bake on hit
```

## Gradle Dependency

### Via CurseMaven

CurseForge Project ID: `1915425` (`cubic-lib`). Update the trailing file ID when a newer Cubic release is uploaded to CurseForge.

```groovy
repositories {
    maven {
        url "https://cursemaven.com"
        content {
            includeGroup "curse.maven"
        }
    }
}

dependencies {
    // Pick the artifact matching your Minecraft version and mod loader
    // (file IDs below point to v1.0.0 on CurseForge; replace with v1.1.0 file IDs once published):
    // MC 1.21.1 NeoForge:
    implementation "curse.maven:cubic-lib-1915425:10762636"
    // MC 1.21.1 Fabric:
    // modImplementation "curse.maven:cubic-lib-1915425:10762637"
    // MC 1.20.1 Forge (FG / Architectury / Loom):
    // implementation fg.deobf("curse.maven:cubic-lib-1915425:10762638")
    // MC 1.20.1 Fabric:
    // modImplementation "curse.maven:cubic-lib-1915425:10762642"
    // MC 26.3 NeoForge:
    // implementation "curse.maven:cubic-lib-1915425:10762644"
    // MC 26.3 Fabric:
    // modImplementation "curse.maven:cubic-lib-1915425:10762645"
}
```

### Local / Maven Coordinates (`1.1.0`)

Cubic publishes `core` (pure Java 17) and per-loader/per-MC artifacts with `sources` and `javadoc` JARs:

- `com.kuronami.cubic:cubic-core:1.1.0`
- `com.kuronami.cubic:cubic-neoforge-1.21.1:1.1.0` / `com.kuronami.cubic:cubic-fabric-1.21.1:1.1.0`
- `com.kuronami.cubic:cubic-forge-1.20.1:1.1.0` / `com.kuronami.cubic:cubic-fabric-1.20.1:1.1.0`
- `com.kuronami.cubic:cubic-neoforge-26.3:1.1.0` / `com.kuronami.cubic:cubic-fabric-26.3:1.1.0`

Forge 1.20.1 note: `cubic-forge-1.20.1` is reobfuscated to SRG mappings. In ForgeGradle, Architectury, or Loom dev environments, declare it with `fg.deobf(...)` (for example, `implementation fg.deobf("com.kuronami.cubic:cubic-forge-1.20.1:1.1.0")` or `modImplementation("com.kuronami.cubic:cubic-forge-1.20.1:1.1.0")` when your toolchain remaps `modImplementation`).

## Mods using Cubic

- [Voxel Sway](https://www.curseforge.com/minecraft/mc-mods/voxel-sway): 1/16 grid-locked physics for vanilla banners, chains, lanterns, plants, crops, cobwebs, leashes, and capes.

## Issues and contact

Bug reports and compatibility inquiries: CurseForge comments or X `@kuronami333` DM.

## License

MIT License. See [LICENSE](LICENSE).
