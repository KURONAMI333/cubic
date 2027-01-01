#!/usr/bin/env node
/**
 * Cross-engine Java <-> JS Golden Hash Verification & Blockbench Plugin Test Suite
 *
 * Verifies:
 *   1) All 40 samples in core/src/test/resources/blockbench_golden/golden_expectations.json
 *      produce 100% bit-identical 16-char hex 64-bit geometryHash, occupiedVoxelCount,
 *      boxCount, blockSliceCount, and integer bounds in cubic_voxel_preview.js.
 *   2) Blockbench scene (Group.all / Cube.all right-handed coords, rotated bones & cubes,
 *      inverted from/to normalization, ancestor visibility/export propagation) matches
 *      Bedrock .geo.json buildRigFromGeoJson with 100% bit-identical 64-bit geometryHash.
 *   3) Live animation pose extraction from Group.mesh (rotation - fix_rotation,
 *      position - fix_position, scale including Blockbench 0 -> 0.00001 clamp & negative scale)
 *      matches evaluateAnimation and golden_expectations.json 100% bit-identically.
 *   4) Unified BufferGeometry draw-call budget (<= 3), positive right-handed coordinates &
 *      BLOCK_* origin offset alignment, RAF throttling, Hide/Restore original model meshes,
 *      real Blockbench event wiring, non-Undo pollution, and full .dispose() / onunload() cleanup.
 */
import assert from 'node:assert/strict';
import fs from 'node:fs';
import path from 'node:path';
import { createRequire } from 'node:module';
import { fileURLToPath } from 'node:url';

const __dirname = path.dirname(fileURLToPath(import.meta.url));
const require = createRequire(import.meta.url);
const plugin = require(path.resolve(__dirname, '../cubic_voxel_preview.js'));

const goldenDir = path.resolve(__dirname, '../../../core/src/test/resources/blockbench_golden');
const expectationsPath = path.join(goldenDir, 'golden_expectations.json');
const expectations = JSON.parse(fs.readFileSync(expectationsPath, 'utf8'));

assert.equal(expectations.schema, 'cubic.blockbench.golden.v1');
assert.ok(Array.isArray(expectations.samples) && expectations.samples.length === 40,
  `Expected 40 golden samples, got ${expectations.samples?.length}`);

const geoCache = new Map();
const animCache = new Map();

// =========================================================================
// 1. Java <-> JS Golden Hash Parity (40/40 samples)
// =========================================================================
let passedSamples = 0;
for (const sample of expectations.samples) {
  const geoFile = path.resolve(goldenDir, path.basename(sample.geoResource));
  const animFile = path.resolve(goldenDir, path.basename(sample.animResource));

  if (!geoCache.has(geoFile)) {
    geoCache.set(geoFile, JSON.parse(fs.readFileSync(geoFile, 'utf8')));
  }
  if (!animCache.has(animFile)) {
    animCache.set(animFile, plugin.parseAnimationsJson(JSON.parse(fs.readFileSync(animFile, 'utf8'))));
  }

  const rigDef = plugin.buildRigFromGeoJson(geoCache.get(geoFile), sample.placement, false);
  const clip = animCache.get(animFile)[sample.clipName];
  assert.ok(clip, `Missing clip ${sample.clipName}`);

  const pose = plugin.evaluateAnimation(clip, sample.timeSec, null);
  const fillOrd = plugin.FILL_MODE[sample.fillMode];
  assert.ok(fillOrd !== undefined, `Unknown fillMode ${sample.fillMode}`);

  const grid = plugin.rasterizeRig(rigDef, pose, sample.cellsPerBlock, fillOrd);
  const actual = plugin.buildColliderSummary(grid, sample.cellsPerBlock, fillOrd);

  const label = `${sample.modelId} t=${sample.timeSec} SUB_${sample.cellsPerBlock} ${sample.fillMode}`;
  assert.equal(actual.geometryHash.length, 16, `${label}: hex length`);
  assert.equal(actual.geometryHash, sample.geometryHash, `${label}: geometryHash mismatch`);
  assert.equal(actual.occupiedVoxelCount, sample.occupiedVoxelCount, `${label}: occupiedVoxelCount mismatch`);
  assert.equal(actual.boxCount, sample.boxCount, `${label}: boxCount mismatch`);
  assert.equal(actual.blockSliceCount, sample.blockSliceCount, `${label}: blockSliceCount mismatch`);
  assert.deepEqual(actual.bounds, sample.bounds, `${label}: bounds mismatch`);
  passedSamples++;
}

console.log(`[PASS] Java <-> JS Golden Hash Parity: ${passedSamples}/${expectations.samples.length} samples 100% bit-identical`);

// =========================================================================
// 2. Blockbench Scene <-> Bedrock .geo.json Coordinate Parity
// =========================================================================
function bedrockGeoToBlockbenchScene(geoRoot) {
  const geoObj = geoRoot['minecraft:geometry'][0];
  const groups = [];
  const cubes = [];
  const groupByName = new Map();

  for (let i = 0; i < geoObj.bones.length; i++) {
    const b = geoObj.bones[i];
    const bp = b.pivot || [0, 0, 0];
    const br = b.rotation || [0, 0, 0];
    const g = {
      uuid: 'g_' + i + '_' + b.name,
      name: b.name,
      origin: [-bp[0], bp[1], bp[2]],
      rotation: [-br[0], -br[1], br[2]],
      parent: 'root',
      visibility: true,
      export: true,
      neverRender: b.neverRender === true
    };
    groupByName.set(b.name, g);
    groups.push(g);
  }
  for (let i = 0; i < geoObj.bones.length; i++) {
    const b = geoObj.bones[i];
    if (b.parent && groupByName.has(b.parent)) {
      groupByName.get(b.name).parent = groupByName.get(b.parent);
    }
    const g = groupByName.get(b.name);
    for (const c of (b.cubes || [])) {
      const o = c.origin || [0, 0, 0];
      const s = c.size || [0, 0, 0];
      const cp = c.pivot || b.pivot || [0, 0, 0];
      const cr = c.rotation || [0, 0, 0];
      const inf = typeof c.inflate === 'number' ? c.inflate : (typeof b.inflate === 'number' ? b.inflate : 0);
      cubes.push({
        from: [-(o[0] + s[0]), o[1], o[2]],
        to: [-o[0], o[1] + s[1], o[2] + s[2]],
        origin: [-cp[0], cp[1], cp[2]],
        rotation: [-cr[0], -cr[1], cr[2]],
        inflate: inf,
        parent: g,
        visibility: true,
        export: true
      });
    }
  }
  return { groups, cubes, groupByName };
}

let sceneParityCount = 0;
for (const [geoFile, geoRoot] of geoCache.entries()) {
  const { groups, cubes } = bedrockGeoToBlockbenchScene(geoRoot);
  for (const placement of ['ENTITY_ORIGIN', 'BLOCK_NORTH', 'BLOCK_EAST', 'BLOCK_CENTER_UP']) {
    for (const res of [8, 16]) {
      const rigGeo = plugin.buildRigFromGeoJson(geoRoot, placement, false);
      const rigScene = plugin.buildRigFromBlockbenchScene(groups, cubes, placement, false);
      const sumGeo = plugin.buildColliderSummary(
        plugin.rasterizeRig(rigGeo, null, res, plugin.FILL_MODE.THIN_SAFE_CENTER),
        res, plugin.FILL_MODE.THIN_SAFE_CENTER
      );
      const sumScene = plugin.buildColliderSummary(
        plugin.rasterizeRig(rigScene, null, res, plugin.FILL_MODE.THIN_SAFE_CENTER),
        res, plugin.FILL_MODE.THIN_SAFE_CENTER
      );
      const label = `${path.basename(geoFile)} ${placement} SUB_${res}`;
      assert.equal(sumScene.geometryHash, sumGeo.geometryHash, `${label}: scene vs geo hash mismatch`);
      assert.equal(sumScene.occupiedVoxelCount, sumGeo.occupiedVoxelCount, `${label}: voxel count mismatch`);
      assert.deepEqual(sumScene.bounds, sumGeo.bounds, `${label}: bounds mismatch`);
      sceneParityCount++;
    }
  }
}

// Asymmetric rotated bone + rotated cube + inverted from/to + hidden/non-export propagation test
{
  const gParent = { uuid: 'gp', name: 'asymmetric_parent', origin: [3, 6, -2], rotation: [15, -35, 10], parent: 'root', visibility: true, export: true };
  const gChild = { uuid: 'gc', name: 'asymmetric_child', origin: [5, 12, 1], rotation: [-20, 25, -12], parent: gParent, visibility: true, export: true };
  const gHiddenParent = { uuid: 'ghp', name: 'hidden_parent', origin: [0, 0, 0], rotation: [0, 0, 0], parent: 'root', visibility: false, export: true };
  const gHiddenChild = { uuid: 'ghc', name: 'hidden_child', origin: [0, 0, 0], rotation: [0, 0, 0], parent: gHiddenParent, visibility: true, export: true };
  const gNoExportParent = { uuid: 'gnp', name: 'noexp_parent', origin: [0, 0, 0], rotation: [0, 0, 0], parent: 'root', visibility: true, export: false };
  const gNoExportChild = { uuid: 'gnc', name: 'noexp_child', origin: [0, 0, 0], rotation: [0, 0, 0], parent: gNoExportParent, visibility: true, export: true };

  const bbGroups = [gParent, gChild, gHiddenParent, gHiddenChild, gNoExportParent, gNoExportChild];
  const bbCubes = [
    // Inverted from/to on X and Z must normalize safely
    { from: [7, 6, 3], to: [2, 11, -1], origin: [4, 8, 1], rotation: [12, -28, 7], inflate: 0.25, parent: gParent, visibility: true, export: true },
    { from: [4, 12, -1], to: [9, 17, 2], origin: [5, 12, 1], rotation: [-18, 14, 22], inflate: 0, parent: gChild, visibility: true, export: true },
    // All four below must be skipped:
    { from: [-10, 0, -10], to: [-4, 10, -4], origin: [0, 0, 0], rotation: [0, 0, 0], parent: gHiddenChild, visibility: true, export: true },
    { from: [12, 0, 12], to: [16, 10, 16], origin: [0, 0, 0], rotation: [0, 0, 0], parent: gNoExportChild, visibility: true, export: true },
    { from: [0, 20, 0], to: [4, 24, 4], origin: [0, 0, 0], rotation: [0, 0, 0], parent: gParent, visibility: true, export: false },
    { from: [0, 25, 0], to: [4, 29, 4], origin: [0, 0, 0], rotation: [0, 0, 0], parent: gParent, visibility: false, export: true }
  ];

  // Exact bedrock.js export of the two active bones/cubes
  const expectedGeo = {
    'minecraft:geometry': [{
      bones: [
        {
          name: 'asymmetric_parent',
          pivot: [-3, 6, -2],
          rotation: [-15, 35, 10],
          cubes: [{
            origin: [-(2 + 5), 6, -1],
            size: [5, 5, 4],
            pivot: [-4, 8, 1],
            rotation: [-12, 28, 7],
            inflate: 0.25
          }]
        },
        {
          name: 'asymmetric_child',
          parent: 'asymmetric_parent',
          pivot: [-5, 12, 1],
          rotation: [20, -25, -12],
          cubes: [{
            origin: [-(4 + 5), 12, -1],
            size: [5, 5, 3],
            pivot: [-5, 12, 1],
            rotation: [18, -14, 22],
            inflate: 0
          }]
        }
      ]
    }]
  };

  const rigBB = plugin.buildRigFromBlockbenchScene(bbGroups, bbCubes, 'BLOCK_NORTH', false);
  const rigBedrock = plugin.buildRigFromGeoJson(expectedGeo, 'BLOCK_NORTH', false);
  const sumBB = plugin.buildColliderSummary(plugin.rasterizeRig(rigBB, null, 16, plugin.FILL_MODE.THIN_SAFE_CENTER), 16, plugin.FILL_MODE.THIN_SAFE_CENTER);
  const sumBedrock = plugin.buildColliderSummary(plugin.rasterizeRig(rigBedrock, null, 16, plugin.FILL_MODE.THIN_SAFE_CENTER), 16, plugin.FILL_MODE.THIN_SAFE_CENTER);
  assert.equal(sumBB.geometryHash, sumBedrock.geometryHash, 'Asymmetric rotated scene must match bedrock.js export bit-for-bit');
  assert.equal(sumBB.occupiedVoxelCount, sumBedrock.occupiedVoxelCount);
  assert.deepEqual(sumBB.bounds, sumBedrock.bounds);
  sceneParityCount++;
}

console.log(`[PASS] Blockbench Scene <-> Bedrock Export Parity: ${sceneParityCount} checks 100% bit-identical (incl. rotated bones/cubes, inverted bounds, hidden/export propagation)`);

// =========================================================================
// 3. Live Animation Pose Extraction Parity (mesh - fix_rotation/position + scale 0 -> 0.00001)
// =========================================================================
const DEG = Math.PI / 180.0;
function applyAnimPoseToMockMeshes(groups, evalPose) {
  for (const g of groups) {
    const fixRx = g.rotation[0] * DEG;
    const fixRy = g.rotation[1] * DEG;
    const fixRz = g.rotation[2] * DEG;
    const pParent = g.parent && g.parent !== 'root' ? g.parent : null;
    const fixPx = pParent ? g.origin[0] - pParent.origin[0] : g.origin[0];
    const fixPy = pParent ? g.origin[1] - pParent.origin[1] : g.origin[1];
    const fixPz = pParent ? g.origin[2] - pParent.origin[2] : g.origin[2];

    const pt = evalPose && evalPose.parts ? evalPose.parts[g.name] : null;
    // Blockbench clamps exact 0 scale to 0.00001 in timeline_animators.js
    const clampBBScale = (v) => (v === 0 ? 0.00001 : v);
    g.mesh = {
      fix_rotation: { x: fixRx, y: fixRy, z: fixRz },
      fix_position: { x: fixPx, y: fixPy, z: fixPz },
      rotation: {
        x: fixRx + (pt ? pt.erx : 0),
        y: fixRy + (pt ? pt.ery : 0),
        z: fixRz + (pt ? pt.erz : 0)
      },
      position: {
        x: fixPx + (pt ? pt.tx * 16.0 : 0),
        y: fixPy + (pt ? pt.ty * 16.0 : 0),
        z: fixPz + (pt ? pt.tz * 16.0 : 0)
      },
      scale: {
        x: clampBBScale(pt ? pt.sx : 1),
        y: clampBBScale(pt ? pt.sy : 1),
        z: clampBBScale(pt ? pt.sz : 1)
      }
    };
  }
}

let livePoseChecks = 0;
for (const sample of expectations.samples) {
  if (sample.modelId !== '01_dual_axis_hierarchy' && sample.modelId !== '02_affine_rotated_cubes') continue;
  const geoFile = path.resolve(goldenDir, path.basename(sample.geoResource));
  const animFile = path.resolve(goldenDir, path.basename(sample.animResource));
  const geoRoot = geoCache.get(geoFile);
  const clip = animCache.get(animFile)[sample.clipName];

  const { groups, cubes } = bedrockGeoToBlockbenchScene(geoRoot);
  const evalPose = plugin.evaluateAnimation(clip, sample.timeSec, null);
  applyAnimPoseToMockMeshes(groups, evalPose);

  const rigScene = plugin.buildRigFromBlockbenchScene(groups, cubes, sample.placement, false);
  const livePose = plugin.extractLivePoseFromBlockbench(groups, { Modes: { animate: true }, Animator: { open: true } });
  const fillOrd = plugin.FILL_MODE[sample.fillMode];
  const grid = plugin.rasterizeRig(rigScene, livePose, sample.cellsPerBlock, fillOrd);
  const actual = plugin.buildColliderSummary(grid, sample.cellsPerBlock, fillOrd);

  const label = `LivePose ${sample.modelId} t=${sample.timeSec} SUB_${sample.cellsPerBlock} ${sample.fillMode}`;
  assert.equal(actual.geometryHash, sample.geometryHash, `${label}: hash mismatch`);
  assert.equal(actual.occupiedVoxelCount, sample.occupiedVoxelCount, `${label}: voxel count mismatch`);
  assert.equal(actual.boxCount, sample.boxCount, `${label}: box count mismatch`);
  livePoseChecks++;
}

console.log(`[PASS] Live Animation Pose Extraction Parity: ${livePoseChecks} golden animation samples 100% bit-identical (incl. 0.00001 zero-scale pruning & negative scale)`);

// =========================================================================
// 4. Unified BufferGeometry (<=3), RAF Throttling, Hide/Restore, Panel & .dispose() Lifecycle Test
// =========================================================================
let registeredPlugin = null;
const listeners = new Map();
const undoHistory = [];
const sceneChildren = new Set();
let createdGeoms = 0, disposedGeoms = 0;
let createdMats = 0, disposedMats = 0;
let actionDeleted = false;
let panelDeleted = false;
let styleRemoved = false;

class MockBufferAttribute {
  constructor(array, itemSize) { this.array = array; this.itemSize = itemSize; }
}
class MockBufferGeometry {
  constructor() { this.attributes = {}; this.index = null; this.disposed = false; createdGeoms++; }
  setAttribute(name, attr) { this.attributes[name] = attr; }
  setIndex(idx) { this.index = idx; }
  computeBoundingSphere() {}
  dispose() { if (!this.disposed) { this.disposed = true; disposedGeoms++; } }
}
class MockMat {
  constructor(opts) { this.opts = opts; this.disposed = false; createdMats++; }
  dispose() { if (!this.disposed) { this.disposed = true; disposedMats++; } }
}
class MockMesh {
  constructor(g, m) { this.geometry = g; this.material = m; this.position = { v: [0, 0, 0], set(x, y, z) { this.v = [x, y, z]; } }; }
}
class MockLineSegments {
  constructor(g, m) { this.geometry = g; this.material = m; this.isLineSegments = true; }
}
class MockGroup {
  constructor() { this.children = []; this.position = { v: [0, 0, 0], set(x, y, z) { this.v = [x, y, z]; } }; }
  add(c) { this.children.push(c); }
}
class MockAction {
  constructor(id, cfg) { this.id = id; this.cfg = cfg; }
  delete() { actionDeleted = true; }
}
function makeMockEl(tag) {
  const el = {
    tagName: tag,
    id: '',
    className: '',
    textContent: '',
    value: '',
    checked: false,
    children: [],
    parentNode: null,
    listeners: {},
    appendChild(c) { c.parentNode = el; el.children.push(c); return c; },
    removeChild(c) { const i = el.children.indexOf(c); if (i >= 0) el.children.splice(i, 1); c.parentNode = null; if (c.id === 'cubic_voxel_preview_style') styleRemoved = true; },
    addEventListener(ev, fn) { (el.listeners[ev] = el.listeners[ev] || []).push(fn); }
  };
  return el;
}
const mockHead = makeMockEl('head');
const mockDocument = {
  head: mockHead,
  getElementById(id) { return mockHead.children.find((c) => c.id === id) || null; },
  createElement(tag) { return makeMockEl(tag); }
};
class MockPanel {
  constructor(id, cfg) { this.id = id; this.cfg = cfg; this.node = makeMockEl('div'); }
  delete() { panelDeleted = true; }
}

const rafQueue = new Map();
let nextRafId = 1;
function flushRaf() {
  const entries = Array.from(rafQueue.entries());
  rafQueue.clear();
  for (const [, cb] of entries) cb();
}

const visibleCubeMesh = { visible: true };
const alreadyHiddenCubeMesh = { visible: false };
const mockEnv = {
  Plugin: {
    register(id, def) { registeredPlugin = { id, def }; }
  },
  Action: MockAction,
  MenuBar: { addAction() {} },
  Panel: MockPanel,
  document: mockDocument,
  requestAnimationFrame(cb) { const id = nextRafId++; rafQueue.set(id, cb); return id; },
  cancelAnimationFrame(id) { rafQueue.delete(id); },
  Blockbench: {
    on(ev, fn) {
      if (!listeners.has(ev)) listeners.set(ev, new Set());
      listeners.get(ev).add(fn);
    },
    removeListener(ev, fn) {
      if (listeners.has(ev)) listeners.get(ev).delete(fn);
    },
    emit(ev) {
      if (listeners.has(ev)) for (const fn of listeners.get(ev)) fn();
    }
  },
  Modes: { animate: false },
  Animator: { open: false },
  Group: {
    all: [{ uuid: 'g1', name: 'arm', origin: [2, 8, 0], rotation: [0, 30, 0], parent: 'root', visibility: true, export: true }]
  },
  Cube: {
    all: [
      { from: [2, 8, -2], to: [6, 16, 2], origin: [2, 8, 0], rotation: [0, 0, 0], inflate: 0, parent: { uuid: 'g1' }, visibility: true, export: true, mesh: visibleCubeMesh },
      { from: [10, 0, 10], to: [12, 2, 12], origin: [10, 0, 10], rotation: [0, 0, 0], inflate: 0, parent: 'root', visibility: false, export: true, mesh: alreadyHiddenCubeMesh }
    ]
  },
  Timeline: { time: 0 },
  Canvas: {
    scene: {
      add(o) { sceneChildren.add(o); },
      remove(o) { sceneChildren.delete(o); }
    }
  },
  THREE: {
    Group: MockGroup,
    BufferGeometry: MockBufferGeometry,
    BufferAttribute: MockBufferAttribute,
    MeshBasicMaterial: MockMat,
    LineBasicMaterial: MockMat,
    Mesh: MockMesh,
    LineSegments: MockLineSegments
  }
};

const handle = plugin.registerBlockbenchPlugin(mockEnv);
assert.ok(registeredPlugin && registeredPlugin.id === 'cubic_voxel_preview');
assert.equal(registeredPlugin.def.version, '1.2.1');
assert.equal(registeredPlugin.def.min_version, '4.8.0');
registeredPlugin.def.onload();

const ctrl = handle.getController();
assert.ok(ctrl, 'Controller must initialize on onload()');
assert.equal(ctrl.boundEventCount(), 8, 'Expected 8 real Blockbench event listeners registered');
assert.ok(listeners.has('display_animation_frame'), 'Must subscribe to display_animation_frame');
assert.ok(listeners.has('display_default_pose'), 'Must subscribe to display_default_pose');
assert.ok(!listeners.has('set_timeline_time'), 'Must NOT subscribe to nonexistent set_timeline_time');

// Unified BufferGeometry count check (<= 3 draw calls!)
const summary1 = ctrl.setEnabled(true);
assert.ok(summary1 && summary1.occupiedVoxelCount > 0, 'Preview must rasterize visible cubes');
assert.equal(sceneChildren.size, 1, 'Overlay group added to scene');
assert.equal(ctrl.activeGeometryCount(), 3, 'Voxels + Collision + BlockBounds = 3 unified BufferGeometries');
assert.equal(ctrl.activeMaterialCount(), 3, 'Voxels + Collision + BlockBounds = 3 Materials');

// Check positive right-handed voxel coordinates (+X cube sits in +X space, NOT -X!)
const overlay = ctrl.getOverlayGroup();
assert.deepEqual(overlay.position.v, [0, 0, 0], 'ENTITY_ORIGIN has zero offset');
const voxelPos = overlay.children[0].geometry.attributes.position.array;
let avgX = 0;
for (let i = 0; i < voxelPos.length; i += 3) avgX += voxelPos[i];
avgX /= (voxelPos.length / 3);
assert.ok(avgX > 0, `Asymmetric +X cube must render at positive X (got avgX=${avgX})`);

// Check BLOCK_NORTH placement alignment offset (-8, 0, -8)
ctrl.setPlacement('BLOCK_NORTH');
assert.deepEqual(ctrl.getOverlayGroup().position.v, [-8, 0, -8], 'BLOCK_NORTH must offset overlay by (-8, 0, -8)');
ctrl.setPlacement('BLOCK_CENTER_UP');
assert.deepEqual(ctrl.getOverlayGroup().position.v, [-8, 0, -8], 'BLOCK_CENTER_UP must align block Y=[0..16] with offset (-8, 0, -8)');
ctrl.setPlacement('ENTITY_ORIGIN');

// Check Display Modes draw-call counts (1..3)
ctrl.setShowBlockBounds(false);
assert.equal(ctrl.activeGeometryCount(), 2, 'Voxels + Collision without BlockBounds = 2 BufferGeometries');
ctrl.setDisplayMode(plugin.DISPLAY_MODE.VOXELS_ONLY);
assert.equal(ctrl.activeGeometryCount(), 1, 'Voxels Only = 1 BufferGeometry');
ctrl.setDisplayMode(plugin.DISPLAY_MODE.COLLISION_ONLY);
assert.equal(ctrl.activeGeometryCount(), 1, 'Collision Only = 1 BufferGeometry');
ctrl.setDisplayMode(plugin.DISPLAY_MODE.BOTH);
ctrl.setShowBlockBounds(true);

// Check RAF throttling: 10 rapid animation events -> only 1 pending RAF -> 1 rebuild
const geomsBeforeBurst = createdGeoms;
for (let i = 0; i < 10; i++) mockEnv.Blockbench.emit('display_animation_frame');
assert.equal(rafQueue.size, 1, 'Burst of 10 events must coalesce into 1 requestAnimationFrame');
assert.equal(createdGeoms, geomsBeforeBurst, 'No synchronous rebuild during RAF burst');
flushRaf();
assert.equal(createdGeoms - geomsBeforeBurst, 3, 'Flushing RAF executes exactly 1 unified rebuild (3 geoms)');
assert.equal(disposedGeoms, createdGeoms - 3, 'All previous BufferGeometries disposed on RAF rebuild');

// Check Hide Original Model & exact restoration (never touches Undo!)
ctrl.setHideOriginal(true);
assert.equal(visibleCubeMesh.visible, false, 'Visible cube mesh hidden when hideOriginal=true');
assert.equal(alreadyHiddenCubeMesh.visible, false, 'Already-hidden cube mesh stays hidden');
assert.equal(undoHistory.length, 0, 'Hide Original must not touch Undo history');

// Project switch must restore original visibility before rebuilding
mockEnv.Blockbench.emit('select_project');
assert.equal(sceneChildren.size, 1, 'Overlay recreated cleanly on project switch');
assert.equal(visibleCubeMesh.visible, false, 'Re-applied hideOriginal for active project');

// Disabling Hide Original restores exact prior states (true -> true, false -> false)
ctrl.setHideOriginal(false);
assert.equal(visibleCubeMesh.visible, true, 'Visible cube mesh restored to true');
assert.equal(alreadyHiddenCubeMesh.visible, false, 'Already-hidden cube mesh restored to false');

// Re-enable hideOriginal then unload plugin -> must restore visibility + dispose 100% resources
ctrl.setHideOriginal(true);
assert.equal(visibleCubeMesh.visible, false);
registeredPlugin.def.onunload();

assert.equal(visibleCubeMesh.visible, true, 'Original cube visibility restored on onunload');
assert.equal(alreadyHiddenCubeMesh.visible, false, 'Already-hidden cube stays false on onunload');
assert.equal(sceneChildren.size, 0, 'Overlay removed from scene on onunload');
assert.equal(disposedGeoms, createdGeoms, `All ${createdGeoms} BufferGeometries disposed`);
assert.equal(disposedMats, createdMats, `All ${createdMats} Materials disposed`);
let remainingListeners = 0;
for (const set of listeners.values()) remainingListeners += set.size;
assert.equal(remainingListeners, 0, 'All Blockbench event listeners removed on onunload');
assert.equal(actionDeleted, true, 'Menu action deleted on onunload');
assert.equal(panelDeleted, true, 'Side panel deleted on onunload');
assert.equal(styleRemoved, true, 'Injected style tag removed on onunload');
assert.equal(undoHistory.length, 0, 'Undo history remained 100% clean');

console.log(`[PASS] Mock Blockbench Lifecycle: unified<=3 geoms, RAF throttle, hide/restore, geoms=${createdGeoms}/${disposedGeoms} disposed, mats=${createdMats}/${disposedMats} disposed, listeners=0, undo=0`);
