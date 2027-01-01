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
  - `api.rig`: `FaceUv` (half-open sub-rectangle sampling preventing 1px atlas bleed) & 6-face `BoxUvLayout`, `VoxelBox`, hierarchical `VoxelRigDef` (per-part `restEuler`, structural `ownerPartIndex` attribution for rotated cubes, and implicit `T*S*R` `rootPlacement`), `RigPose` (unit quaternion, additive `addEulerXYZ`, translation, finite local `scale`, and `hideSelf`/`hideSubtree` visibility controls), `PartMask` (selective part/subtree baking), `RigKinematics` / `PartTransform` / `PartCapsule` (shared hierarchy solver with local↔world point/direction transforms and automatic collision capsules), `CollisionSource` (`GEOMETRY_ONLY` default / `OCCUPIED_VOXELS`), `BakedRigSnapshot`, caller-owned `GridBaker` (two-tier rigid fast path + general 3×3 affine inverse rasterizer with O(1) zero-scale subtree pruning, cross-tile face culling, hash-based reuse, masked baking, and `bakePartCollider`), and periodic symmetry `FrameCache` (`symmetryPeriodRad`, LRU memory cap).
  - `api.model`: Zero-dependency Bedrock `1.12.0+` `.geo.json` & `.animation.json` pipeline (`BlockbenchLoader`, `BlockbenchGeometry`, `BlockbenchAnimation`, `BlockbenchAnimationSet`, `BlockbenchAnimator`, `MolangContext`, `ModelPlacement`, `UvCompatibilityMode`, `LoadReport`, `LoopMode`, `CollisionClipTable`, and deterministic multi-layer crossfade `RigAnimPlayer` / `RigAnimLayer` / `PoseModifier` with `StateSnapshot` sync). Includes GeckoLib 4.8.x easing curves (`elastic`, `bounce`, `back`, `step`, Catmull-Rom), degree-mode `StrictMath` Molang, 84-pattern Box/Per-Face UV mapping normalized to `.geo.json` `texture_width`/`texture_height` (HD resource-pack safe), automatic double-siding of zero-thickness decorative plates visually while excluding them from default collision, pre-baked `geometryHash`-deduplicated `CollisionClipTable` with O(1) zero-allocation `colliderAt`, `sweptBlocks()`, and automatic pure-translation bridging to `TranslatingCollider`.
  - `api.collision`: `Box3d`, per-block `BlockSliceCollider`, immutable 3D greedy-merged `VoxelCollider` (with 3D-DDA `raycast`, `translated`, and nearest-voxel `translatedSnapped`), `VoxelRaycastHit`, owner-part-tagged `PartTaggedCollider` & `PartRaycastHit` (with deterministic overlap priority and bone-local hit conversion), closed-form `CatenaryCurve`, `EntityCollisionHelper`, and `TranslatingCollider`.
  - `api.motion`: `MotionStep`, `ClothConfig`/`ClothSim` (arbitrary vertex pin masks, 4-corner tarps, sliding curtains with Long Range Attachment, full v1.0 strip compatibility), `RopeConfig`/`RopeSim` (per-node masses, extra loads, substepped dual-end tether, capsule/sphere/plane/cylinder colliders, `samplePointAndTangent`), `PendulumConfig`/`PendulumSim`, `AngleHysteresis`.
  - `api.wind`: `WindSample`, read-only `WindSampler`, immutable `WorldWind`.
  - `api.lod`: `LodTier`, `DistanceBudget`.
- `com.kuronami.cubic.common.v1.*` (Minecraft common bridge, safe on dedicated servers, zero client class references):
  - `CubicCollision`: Direct `BitSetDiscreteVoxelShape` O(1)-indexed `VoxelShape` conversion (`toVoxelShape`, `toBlockShapeMap`), `toWorldAabbs`, `raycast`, and bone-attributed `raycastParts` without slow `Shapes.or` loops.
  - `CubicGeckoLib`: Zero-dependency presence probe (`isAvailable()`, `majorVersion()`) that never loads GeckoLib classes when absent.
  - `CubicModels` & `BakedClipShapes`: Mod-scoped `.geo.json`/`.animation.json` loading directly from the owning mod container across all 6 loaders (safe on dedicated servers and compatible with both GeckoLib 4 `geo/...` and GeckoLib 5 `geckolib/models/...` paths), one-line static/directional `VoxelShape` baking (`bakeStaticBlockShapes`, `bakeStaticDirectionalShapes`), and pre-baked animated `BakedClipShapes` (`shapeAt(timeSec, relPos)` in O(1), `sweptBlockPositions()`, and `createTranslatingCollider`).
- `com.kuronami.cubic.client.v1.*` (Minecraft client-only rendering bridge, never loaded on servers):
  - `CubicRenderer`: World-grid-locked `draw(...)` and shadow-pass-only `drawShadow(...)` (taking `BlockPos origin, Vec3 cameraPos, ...` on MC 1.21.1/26.3, plus the camera-rotated `PoseStack worldCameraPose` on MC 1.20.1), along with `drawWithPose(...)` and `emitToConsumer(...)` for entity-attached geometry.
  - `CubicClientModels`: Combines mod-scoped Bedrock `.geo.json` with active client resource-pack textures via `TextureSampler` into cached visual `VoxelRigDef` instances, automatically evicted on client resource reloads (`F3+T`).
  - `LightSampler`: Per-tile world light sampling (`LightSampler.fromLevel(level)` with 6-neighbor fallback against opaque-block blackouts, or `LightSampler.constant(light)`).
  - `RenderOptions`: Emissive, Nether directional shading, vanilla shading toggle, and continuous `withOffset` options.
  - `ShaderCompat`: Cached reflection bridge for Iris / Oculus shader pack and shadow-pass detection.
  - `TextureSampler`: Arbitrary `W×H` ARGB texture reader with negative caching for missing resources, `4096×4096` safety bounds, and resource-reload (`F3+T`) cache clearing (on MC 26.3, vanilla skins/capes are read from `DynamicTexture#getPixels()`, while GPU readback for custom non-`DynamicTexture` subclasses returns `null`).
- `com.kuronami.cubic.compat.geckolib.v1.*` (Optional soft-isolated GeckoLib 4/5 client bridge — zero hard dependency, never class-loaded when GeckoLib is absent):
  - `GeoPoseBridge`: Extracts live `RigPose` from GeckoLib 4 (`BakedGeoModel`/`GeoBone`) or GeckoLib 5 (`BakedGeoModel`/`BoneSnapshots`), preserving rotations, translations, scales, and `hideSelf`/`hideSubtree` visibility semantics.
  - `GeoPhysicsAttachment`: Pins `ClothSim`, `RopeSim`, or `PendulumSim` to live GeckoLib bones with automatic bone `PartCapsule` push-out colliders and immutable `VoxelFrame` output.
  - `CubicGeoRenderLayer`: One-line `GeoRenderLayer` compositing per-instance physics attachments (`VoxelFrame` baked with FPS-independent per-instance `dt` and shadow-pass guards) and selective 1/16 grid-locked bone frames onto any existing GeckoLib renderer.
  - `CubicGeoBlockRenderer` / `CubicGeoEntityRenderer`: Drop-in GeckoLib block/entity renderer replacements supporting both per-bone cubic overrides and full/masked world-grid-locked rasterization (`withFullGridLock`, `withPartMask`, `GridLockMode`, pre-render cancel / invisibility / `reRender` guards, and shader shadow passes; note that `CubicGeoRenderLayer` does not receive entity tint color from GeckoLib's layer callback).
  - `CubicMolangBridge`: Exposes `WorldWind` and custom runtime variables back into GeckoLib `MathParser` (`ThreadLocal` stack scopes on GeckoLib 4; `ControllerState` + `DataTicket` on GeckoLib 5).

Note: Depend only on `com.kuronami.cubic.api.*`, `com.kuronami.cubic.common.v1.*`, `com.kuronami.cubic.client.v1.*`, and (when GeckoLib is present) `com.kuronami.cubic.compat.geckolib.v1.*`. Classes under `com.kuronami.cubic.internal.*` are private and may change without notice.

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

## Blockbench / GeckoLib Auto-Collision (`common.v1.CubicModels`)

Attach exact 1/16 server-synced `VoxelShape` collision directly to any Bedrock/GeckoLib `.geo.json` and `.animation.json` without hand-writing `Shapes.box(...)` calls:

```java
// 1. Static directional block shapes (4 horizontal facings, zero Shapes.box):
Map<Direction, Map<BlockPos, VoxelShape>> shapes =
    CubicModels.bakeStaticDirectionalShapes(
        ResourceLocation.fromNamespaceAndPath("mymod", "geo/arch_gate.geo.json"),
        GridSpec.SUB_16);

// 2. Animated clip collision with automatic sweptBlockPositions() for PROXY_VOLUME blocks:
BakedClipShapes drawbridge = CubicModels.bakeClipShapes(
    ResourceLocation.fromNamespaceAndPath("mymod", "geo/drawbridge.geo.json"),
    ResourceLocation.fromNamespaceAndPath("mymod", "animations/drawbridge.animation.json"),
    "open_close", GridSpec.SUB_8, ModelPlacement.BLOCK_NORTH, 20);
// On block placement, place dynamicShape() proxies once at drawbridge.sweptBlockPositions().
// On getCollisionShape: return drawbridge.shapeAt(timeSec, relPos); // O(1), zero allocation.

// 3. Pure-translation clips automatically bridge to TranslatingCollider for smooth entity carry:
if (clipShapes.isPureTranslation()) {
    TranslatingCollider tc = clipShapes.createTranslatingCollider(new GridBaker());
    clipShapes.updateTranslatingCollider(tc, timeSec);
}
```

On MC `26.3`, use `net.minecraft.resources.Identifier` (or the cross-version `(String modId, String path)` overloads). On Fabric with `splitEnvironmentSourceSets()`, place server-accessible `.geo.json` and `.animation.json` files under `src/main/resources`.

## Composable Rig Primitives & Soft-Isolated GeckoLib 4/5 Bridge (`v1.3.0`)

Four zero-dependency core primitives combine cleanly with optional GeckoLib 4 (MC 1.20.1 / 1.21.1) and GeckoLib 5 (MC 26.3) render hooks:

```java
// 1. Server-synced multi-layer crossfade animation + code pose modifiers:
RigAnimPlayer player = new RigAnimPlayer(rig);
player.addLayer("base", RigAnimLayer.BlendMode.OVERRIDE, PartMask.ALL);
player.addLayer("upper", RigAnimLayer.BlendMode.OVERRIDE, PartMask.subtree(rig, "torso"));
player.play("base", walkClip, 0.2);
player.play("upper", swingClip, 0.15);
player.addModifier((pose, ctx, t) -> pose.addEulerXYZ("head", headPitchRad, headYawRad, 0.0));
player.advanceTicks(1);
RigPose pose = player.evaluate(partialTick, MolangContext.EMPTY);

// 2. Bone-attributed 1/16 voxel hitboxes & bone-local hit tracking (arrows, weakpoints, part break):
PartTaggedCollider tagged = baker.bakePartCollider(
    rig, pose, GridSpec.SUB_16, PartMask.ALL, List.of("shield", "horn"), prevTagged, CollisionSource.GEOMETRY_ONLY);
CubicCollision.raycastParts(tagged, originVec, rayStart, rayEnd).ifPresent(hit -> {
    String hitBone = hit.partName(); // e.g. "shield" or "horn" (rotated cubes auto-attributed to owner bone)
    double[] attachedWorldPos = new double[3];
    tagged.kinematics().worldPoint(hitBone, hit.localHitX(), hit.localHitY(), hit.localHitZ(), attachedWorldPos);
});

// 3. Soft-isolated GeckoLib 4/5 hybrid physics or full grid-locked rendering (guard with CubicGeckoLib.isAvailable()):
if (CubicGeckoLib.isAvailable()) {
    // Attach ClothSim/RopeSim/PendulumSim to live GeckoLib bones with automatic bone capsules,
    // or drop in CubicGeoBlockRenderer / CubicGeoEntityRenderer with .withFullGridLock(GridSpec.SUB_16).
}
```

## Official Blockbench Plugin (`Cubic Voxel Preview`)

The repository ships a zero-build MIT Blockbench plugin at [tools/blockbench-plugin/cubic_voxel_preview.js](tools/blockbench-plugin/cubic_voxel_preview.js) that previews the exact voxel occupancy, 3D greedy-merged collision boxes, and occupied block bounds computed by Cubic Lib (`1/1` to `1/16` presets) — including live animation pose tracking in Animate mode — without modifying Blockbench undo history.

1. In Blockbench, open **File → Plugins → Load Plugin from File** and select `tools/blockbench-plugin/cubic_voxel_preview.js`.
2. Toggle the live overlay from **View → Toggle Cubic Voxel Preview** or use the **Cubic Voxel Preview** side panel to adjust resolution, fill mode, placement, display mode (`Voxels + Collision` / `Voxels Only` / `Collision Wireframe Only`), block bounds, and original-model visibility, while inspecting real-time `Occupied Voxels`, `3D Greedy Boxes`, `Occupied Blocks`, `geometryHash`, and `Mode / Pose`.
3. The plugin renders with unified `BufferGeometry` draw calls (at most 3 draw calls total) and automatically restores original model visibility and disposes all Three.js geometries, materials, panel UI, and listeners on refresh, project switch, and plugin unload.

## Gradle Dependency

### Via CurseMaven

CurseForge Project ID: `1915425` (`cubic-lib`).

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
    // Pick the artifact matching your Minecraft version and mod loader (Cubic Lib 1.3.0):
    // MC 1.21.1 NeoForge:
    implementation "curse.maven:cubic-lib-1915425:10814078"
    // MC 1.21.1 Fabric:
    // modImplementation "curse.maven:cubic-lib-1915425:10814080"
    // MC 1.20.1 Forge (FG / Architectury / Loom):
    // implementation fg.deobf("curse.maven:cubic-lib-1915425:10814082")
    // MC 1.20.1 Fabric:
    // modImplementation "curse.maven:cubic-lib-1915425:10814083"
    // MC 26.3 NeoForge:
    // implementation "curse.maven:cubic-lib-1915425:10814085"
    // MC 26.3 Fabric:
    // modImplementation "curse.maven:cubic-lib-1915425:10814087"
}
```

### Local / Maven Coordinates (`1.3.0`)

Cubic publishes `core` (pure Java 17) and per-loader/per-MC artifacts with `sources` and `javadoc` JARs:

- `com.kuronami.cubic:cubic-core:1.3.0`
- `com.kuronami.cubic:cubic-neoforge-1.21.1:1.3.0` / `com.kuronami.cubic:cubic-fabric-1.21.1:1.3.0`
- `com.kuronami.cubic:cubic-forge-1.20.1:1.3.0` / `com.kuronami.cubic:cubic-fabric-1.20.1:1.3.0`
- `com.kuronami.cubic:cubic-neoforge-26.3:1.3.0` / `com.kuronami.cubic:cubic-fabric-26.3:1.3.0`

Forge 1.20.1 note: `cubic-forge-1.20.1` is reobfuscated to SRG mappings. In ForgeGradle, Architectury, or Loom dev environments, declare it with `fg.deobf(...)` (for example, `implementation fg.deobf("com.kuronami.cubic:cubic-forge-1.20.1:1.2.0")` or `modImplementation("com.kuronami.cubic:cubic-forge-1.20.1:1.2.0")` when your toolchain remaps `modImplementation`).

## Mods using Cubic

- [Voxel Sway](https://www.curseforge.com/minecraft/mc-mods/voxel-sway): 1/16 grid-locked physics for vanilla banners, chains, lanterns, plants, crops, cobwebs, leashes, and capes.

## Issues and contact

Bug reports and compatibility inquiries: CurseForge comments or X `@kuronami333` DM.

## License

MIT License. See [LICENSE](LICENSE).
