<p><img src="https://media.forgecdn.net/attachments/description/1915425/description_276859bd-20dd-4e42-9cec-f829f1e8ffc9.png" alt="Cubic voxel animation library banner" width="776"></p>

Cubic is a voxel animation, exact voxel collision, and physics library for Minecraft. It re-rasterizes moving parts onto the world voxel grid (from 1/4 to 1/32 block resolution) so rotations, physics, and block-grid collision shapes stay aligned with Minecraft's block axes.

Install it when another mod such as [Voxel Sway](https://www.curseforge.com/minecraft/mc-mods/voxel-sway) requires it, or depend on its Java 17 core, `common.v1` collision bridge, and `client.v1` renderer in your own mod.

<p><img src="https://media.forgecdn.net/attachments/description/1915425/description_eb5219a6-bd73-420c-939a-3f52f2ffed69.gif" alt="Comparison of standard slanted rotation and Cubic grid-locked voxelization" width="776"></p>

## What it provides

- **Articulated voxel rigs (`api.rig`)**: Hierarchical multi-part definitions (`VoxelRigDef` with per-part rest rotations and root placement), 6-face per-face UV layouts (`FaceUv`, `BoxUvLayout`), poses (`RigPose` with quaternion/Euler rotation, translation, and non-uniform/zero scale), a two-tier rigid/affine `GridBaker` building immutable greedy-meshed `VoxelFrame` tiles (`32x32x32` sparse chunks) with occupancy and geometry hash reuse, and rotational-symmetry `FrameCache` with LRU memory limits.
- **Blockbench / Bedrock model & animation loader (`api.model`, `common.v1`, `client.v1`)**: Zero-dependency `.geo.json` and `.animation.json` parser (`BlockbenchLoader`, `BlockbenchAnimator`) supporting GeckoLib-compatible easings, degree-mode `StrictMath` Molang, HD texture UV normalization, pre-baked `CollisionClipTable` / `BakedClipShapes` with O(1) lookup and `sweptBlockPositions()`, mod-scoped server resource loading (`CubicModels`), client texture binding (`CubicClientModels`), and a standalone MIT Blockbench preview plugin in the repository.
- **Exact voxel collision (`api.collision`, `common.v1`)**: Deterministic `StrictMath` geometry-only `VoxelCollider` (3D greedy-merged boxes, per-block bitset slices, 3D-DDA `raycast`, and zero-reraster `translated` / `TranslatingCollider` snapped offsets), analytical `CatenaryCurve`, `EntityCollisionHelper`, and `CubicCollision` for O(1) `BitSetDiscreteVoxelShape`-backed `VoxelShape` generation on both client and server.
- **World-grid renderer (`client.v1`)**: `CubicRenderer` draws `VoxelFrame` tiles locked to block coordinates (or smoothly translated via `RenderOptions.withOffset`) with per-tile world lighting (`LightSampler`), Iris/Oculus shadow-pass silhouette output (`ShaderCompat`), and vanilla directional face shading when shaders are off.
- **Physics and wind (`api.motion`, `api.wind`, `api.lod`)**: `ClothSim` with arbitrary vertex pin masks and Long Range Attachment (banners, capes, 4-corner tarps, sliding curtains), `RopeSim` with per-node mass/load support and capsule colliders, 2-axis `PendulumSim`, angle hysteresis, 3D `WorldWind`, and `DistanceBudget` LOD tiers.
- **Both-side loadable & vanilla-server compatible**: Loads cleanly on both clients and dedicated servers, while staying 100% compatible when installed client-side only on vanilla servers. Uses 0 Mixins, 0 config files, 0 registries, 0 packets, and requires only Fabric API on Fabric.

## Mods using Cubic

[Voxel Sway](https://www.curseforge.com/minecraft/mc-mods/voxel-sway) uses Cubic to animate vanilla banners, chains, lanterns, vines, crops, cobwebs, leashes, and capes on the 1/16 voxel grid with shader shadows.

<p><img src="https://media.forgecdn.net/attachments/description/1915425/description_6a73fe11-1d51-46e3-bfa4-ed7fa80d3cba.gif" alt="Voxel Sway banners and hanging lanterns animated with Cubic" width="776"></p>

## For developers

The pure Java 17 engine (`com.kuronami.cubic.api.*`) has no Minecraft dependencies and is split from the server-safe collision adapter (`com.kuronami.cubic.common.v1.*`) and client rendering bridge (`com.kuronami.cubic.client.v1.*`). CurseMaven coordinates, collision contracts, and quickstart examples are in the GitHub README.

<p><a href="https://www.patreon.com/KURONAMI333"><img src="https://media.forgecdn.net/attachments/description/1564253/description_0b5d69f3-bf0d-4a38-8894-6883abaa65e9.png" width="250" height="100" alt="Support my mods on Patreon"></a> <a href="https://x.com/kuronami333"><img src="https://media.forgecdn.net/attachments/description/1564253/description_0ed421f9-f6e1-4334-8e1e-fac25c804fe6.png" width="250" height="100" alt="Follow @kuronami333 on X"></a> <a href="https://www.youtube.com/channel/UCoimycJCVZmxNKyX9Vr7Apg"><img src="https://media.forgecdn.net/attachments/description/1564253/description_b953be14-e0c1-4290-b5d3-5ae75107ce90.png" width="250" height="100" alt="Watch KURONAMI on YouTube"></a></p>

License: MIT. Free to include in any modpack on any platform.
Bugs and questions: comment on the CurseForge page, or DM [@kuronami333 on X](https://x.com/kuronami333).
Source code: https://github.com/KURONAMI333/cubic
