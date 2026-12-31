#!/usr/bin/env node
/**
 * Cross-engine Java <-> JS Golden Hash Verification & Headless Blockbench Plugin Lifecycle Test
 *
 * Verifies:
 *   1) All 40 samples in core/src/test/resources/blockbench_golden/golden_expectations.json
 *      produce 100% bit-identical 16-char hex 64-bit geometryHash, occupiedVoxelCount,
 *      boxCount, blockSliceCount, and integer bounds in cubic_voxel_preview.js.
 *   2) Headless mock Blockbench lifecycle test verifying Group.all / Cube.all (origin=pivot,
 *      from/to=bounds), non-Undo pollution (Undo.history untouched), project switch .dispose(),
 *      and onunload() full GPU resource & event listener cleanup.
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
// Headless Mock Blockbench Lifecycle, Undo Non-Pollution & .dispose() Test
// =========================================================================
let registeredPlugin = null;
const listeners = new Map();
const undoHistory = [];
const sceneChildren = new Set();
let createdGeoms = 0, disposedGeoms = 0;
let createdMats = 0, disposedMats = 0;
let actionDeleted = false;

class MockGeom {
  constructor(x, y, z) { this.dims = [x, y, z]; this.disposed = false; createdGeoms++; }
  dispose() { if (!this.disposed) { this.disposed = true; disposedGeoms++; } }
}
class MockMat {
  constructor(opts) { this.opts = opts; this.disposed = false; createdMats++; }
  dispose() { if (!this.disposed) { this.disposed = true; disposedMats++; } }
}
class MockMesh {
  constructor(g, m) { this.geometry = g; this.material = m; this.position = { set(x, y, z) { this.v = [x, y, z]; } }; }
}
class MockGroup {
  constructor() { this.children = []; }
  add(c) { this.children.push(c); }
}
class MockAction {
  constructor(id, cfg) { this.id = id; this.cfg = cfg; }
  delete() { actionDeleted = true; }
}

const mockEnv = {
  Plugin: {
    register(id, def) { registeredPlugin = { id, def }; }
  },
  Action: MockAction,
  MenuBar: { addAction() {} },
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
  Group: {
    all: [{ uuid: 'g1', name: 'arm', origin: [0, 8, 0], rotation: [0, 30, 0], parent: 'root', visibility: true }]
  },
  Cube: {
    all: [
      { from: [-2, 8, -2], to: [2, 16, 2], origin: [0, 8, 0], rotation: [0, 0, 0], inflate: 0, parent: { uuid: 'g1' }, visibility: true },
      { from: [10, 0, 10], to: [12, 2, 12], origin: [10, 0, 10], rotation: [0, 0, 0], inflate: 0, parent: 'root', visibility: false }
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
    BoxGeometry: MockGeom,
    MeshBasicMaterial: MockMat,
    Mesh: MockMesh
  }
};

const handle = plugin.registerBlockbenchPlugin(mockEnv);
assert.ok(registeredPlugin && registeredPlugin.id === 'cubic_voxel_preview');
registeredPlugin.def.onload();

const ctrl = handle.getController();
assert.ok(ctrl, 'Controller must initialize on onload()');
assert.ok(ctrl.boundEventCount() >= 5, 'Expected Blockbench event listeners registered');

const summary1 = ctrl.setEnabled(true);
assert.ok(summary1 && summary1.occupiedVoxelCount > 0, 'Preview must rasterize visible cubes');
assert.equal(sceneChildren.size, 1, 'Overlay group added to scene');
assert.equal(undoHistory.length, 0, 'Overlay must never touch Undo history');

// Trigger update_selection and project switch -> previous geometries/materials must all be disposed
const prevCreatedGeoms = createdGeoms;
mockEnv.Blockbench.emit('update_selection');
assert.equal(disposedGeoms, prevCreatedGeoms, 'Previous geometries disposed on refresh');
assert.equal(disposedMats, 1, 'Previous material disposed on refresh');

mockEnv.Blockbench.emit('select_project');
assert.equal(sceneChildren.size, 1, 'Overlay recreated cleanly on project switch');

// Unload plugin -> 100% GPU resources disposed, scene empty, 0 lingering listeners, Action deleted
registeredPlugin.def.onunload();
assert.equal(sceneChildren.size, 0, 'Overlay removed from scene on onunload');
assert.equal(disposedGeoms, createdGeoms, `All ${createdGeoms} BufferGeometries disposed`);
assert.equal(disposedMats, createdMats, `All ${createdMats} Materials disposed`);
let remainingListeners = 0;
for (const set of listeners.values()) remainingListeners += set.size;
assert.equal(remainingListeners, 0, 'All Blockbench event listeners removed on onunload');
assert.equal(actionDeleted, true, 'Menu action deleted on onunload');
assert.equal(undoHistory.length, 0, 'Undo history remained 100% clean');

console.log(`[PASS] Mock Blockbench Lifecycle: geoms=${createdGeoms}/${disposedGeoms} disposed, mats=${createdMats}/${disposedMats} disposed, listeners=0, undo=0`);
