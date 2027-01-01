<p><img src="https://media.forgecdn.net/attachments/description/1915425/description_276859bd-20dd-4e42-9cec-f829f1e8ffc9.png" alt="Cubic voxel animation library banner" width="776"></p>

Animate articulated rigs, cloth, ropes, and pendulums directly on Minecraft's world voxel grid (1/4 to 1/32 block resolution) so every moving part stays aligned with block axes.

Cubic Lib is a library for mod developers. On its own it adds no blocks, items, visuals, or config files; install it if another mod lists it as a dependency.

<p><img src="https://media.forgecdn.net/attachments/description/1915425/description_eb5219a6-bd73-420c-939a-3f52f2ffed69.gif" alt="Comparison of standard slanted rotation and Cubic grid-locked voxelization" width="776"></p>

## What you can build

- **Articulated voxel rigs & bone kinematics**: Define hierarchical multi-part models (or load Bedrock `.geo.json` / `.animation.json` directly) and pose them with rotations, scales, multi-layer crossfades, and per-part visibility. Moving parts re-rasterize onto the orthogonal voxel grid at your chosen resolution.
- **Exact voxel collision & bone-attributed hitboxes**: Generate deterministic server-synced `VoxelShape` collision, swept animated clip tables, smooth axis-aligned translating colliders, and per-bone 3D-DDA raycasts with bone-local hit coordinates.
- **Cloth, ropes, and pendulums**: Built-in physics solvers for cloth grids, hanging cords, and two-axis pendulums, paired with a shared 3D wind field and automatic bone capsule colliders.
- **Optional GeckoLib 4 & 5 integration**: Zero-required-dependency bridge (`com.kuronami.cubic.compat.geckolib.v1.*`) adding per-instance physics attachments, selective or full world-grid-locked drop-in renderers, and Molang variable bridging when GeckoLib is installed.
- **Grid-locked rendering and shadows**: Draw baked voxel frames aligned to world block coordinates with per-tile world lighting, vanilla directional face shading when shaders are off, and shadow-pass silhouettes under Iris and Oculus.
- **Distance LOD control**: Scale update frequency across distance tiers with a shared per-frame budget.

<p><img src="https://media.forgecdn.net/attachments/description/1915425/description_6a73fe11-1d51-46e3-bfa4-ed7fa80d3cba.gif" alt="In-game example of 1/16 grid-locked cloth, hanging pendulums, and shader shadows rendered with Cubic" width="776"></p>

## Getting started

The geometry and physics engine (`com.kuronami.cubic.api.*`) is pure Java 17 with no Minecraft dependencies, separate from the rendering bridge (`com.kuronami.cubic.client.v1.*`).

See the [README](https://github.com/KURONAMI333/cubic#readme) for Gradle coordinates, quickstart code, and API boundaries.

## Limits and notes

- Makes no changes to vanilla gameplay, visuals, or world saves when installed alone.
- Uses no Mixins and writes no config files.
- Leave at least 1 voxel of clearance between rotating rigs and adjacent solid blocks to avoid overlap.

<p><a href="https://www.patreon.com/KURONAMI333"><img src="https://media.forgecdn.net/attachments/description/1564253/description_0b5d69f3-bf0d-4a38-8894-6883abaa65e9.png" width="250" height="100" alt="Support my mods on Patreon"></a> <a href="https://x.com/kuronami333"><img src="https://media.forgecdn.net/attachments/description/1564253/description_0ed421f9-f6e1-4334-8e1e-fac25c804fe6.png" width="250" height="100" alt="Follow @kuronami333 on X"></a> <a href="https://www.youtube.com/channel/UCoimycJCVZmxNKyX9Vr7Apg"><img src="https://media.forgecdn.net/attachments/description/1564253/description_b953be14-e0c1-4290-b5d3-5ae75107ce90.png" width="250" height="100" alt="Watch KURONAMI on YouTube"></a></p>

<p><img src="https://media.forgecdn.net/attachments/description/1537959/description_582d8b5a-1840-40ee-b403-c361b7f74006.png" alt="Need a custom mod?" width="776" height="95"></p>

<p align="center" style="text-align: center;">Paid commissions for videos, streams and servers. Send me your idea: <a href="mailto:kuronami.mods@gmail.com">kuronami.mods@gmail.com</a></p>

<p><img src="https://media.forgecdn.net/attachments/description/1537959/description_a7712950-22d2-40cb-94f6-b8edc51870b9.png" alt="" width="776" height="56"></p>

MIT License. Free to use, fork and include in any modpack.
Bugs and questions: comment on the CurseForge page, or DM [@kuronami333 on X](https://x.com/kuronami333).
Source code: https://github.com/KURONAMI333/cubic
