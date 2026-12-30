**Cubic** is a lightweight, zero-Mixin, zero-config client & core library mod that lets Minecraft mods animate articulated rigs, windmills, cloth, ropes, pendulums, and custom shapes directly on Minecraft's orthogonal world voxel grid (1/4, 1/8, 1/16, up to 1/32 block resolution) instead of smooth slanted polygons.

Install Cubic when another mod (such as **Voxel Sway**) lists it as a required dependency, or depend on its MIT-licensed Java 17 core and versioned `client.v1` rendering API in your own mod.

## Highlights

- **Grid-locked articulated voxel rigs (`api.rig`)** — Define hierarchical multi-part rigs (`VoxelRigDef`), pose them with rotations and translations (`RigPose`), and bake immutable, greedy-meshed `VoxelFrame` snapshots via `GridBaker` with sparse `32x32x32` tiling, cross-tile boundary culling, and automatic occupancy-hash frame reuse.
- **Shader-safe rendering (`client.v1`)** — `CubicRenderer` renders immutable `VoxelFrame` tiles with pure translation on the world grid, per-tile lighting (`LightSampler`), automatic Iris/Oculus shadow-pass silhouette support (`ShaderCompat`), and vanilla directional shading when shaders are off.
- **Reusable physics & procedural wind (`api.motion`, `api.wind`, `api.lod`)** — Includes generic Verlet/PBD `ClothSim`, `RopeSim`, 2-axis `PendulumSim`, angle hysteresis, immutable 3D `WorldWind` (Overworld gusts, Nether updrafts, End swells), and `DistanceBudget` LOD tiers.
- **Clean library footprint** — 0 Mixins, 0 config files, 0 extra dependencies (no Forge Config API Port required), dedicated-server safe no-op, and MIT licensed.

## Supported Versions & Loaders

- Minecraft **1.20.1** (Forge & Fabric)
- Minecraft **1.21.1** (NeoForge & Fabric)
- Minecraft **26.3** (NeoForge & Fabric)

## For Mod Developers

Cubic separates its pure Java 17 engine (`com.kuronami.cubic.api.*`) from thin Minecraft client adapters (`com.kuronami.cubic.client.v1.*`). See the GitHub repository README for Gradle setup and quickstart examples.

<p><a href="https://www.patreon.com/KURONAMI333"><img src="https://media.forgecdn.net/attachments/description/1564253/description_0b5d69f3-bf0d-4a38-8894-6883abaa65e9.png" width="250" height="100" alt="Support my mods on Patreon"></a> <a href="https://x.com/kuronami333"><img src="https://media.forgecdn.net/attachments/description/1564253/description_0ed421f9-f6e1-4334-8e1e-fac25c804fe6.png" width="250" height="100" alt="Follow @kuronami333 on X"></a> <a href="https://www.youtube.com/channel/UCoimycJCVZmxNKyX9Vr7Apg"><img src="https://media.forgecdn.net/attachments/description/1564253/description_b953be14-e0c1-4290-b5d3-5ae75107ce90.png" width="250" height="100" alt="Watch KURONAMI on YouTube"></a></p>

License: MIT. Free to include in any modpack on any platform.
Bugs and questions: comment on the CurseForge page, or DM [@kuronami333 on X](https://x.com/kuronami333).
Source code: https://github.com/KURONAMI333/cubic
