// First-person weapon models for LensTag, built from simple 3D parts with three.js.
// render.mjs opens index.html in a headless browser, which calls renderWeapon()
// and saves the picture (transparent background) for the app.
import * as THREE from 'three';
import { RoundedBoxGeometry } from 'three/addons/geometries/RoundedBoxGeometry.js';
import { RoomEnvironment } from 'three/addons/environments/RoomEnvironment.js';

const M = {
  metal: new THREE.MeshStandardMaterial({ color: 0x2b2e33, metalness: 0.75, roughness: 0.36 }),
  metalDark: new THREE.MeshStandardMaterial({ color: 0x1b1d20, metalness: 0.7, roughness: 0.45 }),
  polymer: new THREE.MeshStandardMaterial({ color: 0x232427, metalness: 0.15, roughness: 0.62 }),
  wood: new THREE.MeshStandardMaterial({ color: 0x5a3a22, metalness: 0.05, roughness: 0.55 }),
  glove: new THREE.MeshStandardMaterial({ color: 0x2f2c29, metalness: 0.05, roughness: 0.82 }),
  gloveKnuckle: new THREE.MeshStandardMaterial({ color: 0x3d3833, metalness: 0.05, roughness: 0.9 }),
  sleeve: new THREE.MeshStandardMaterial({ color: 0x4a5536, metalness: 0.0, roughness: 0.95 }),
  cuff: new THREE.MeshStandardMaterial({ color: 0x262626, metalness: 0.0, roughness: 0.9 }),
  glass: new THREE.MeshStandardMaterial({ color: 0x2a5f6e, metalness: 0.3, roughness: 0.05, transparent: true, opacity: 0.16 }),
  redDot: new THREE.MeshBasicMaterial({ color: 0xff2a2a }),
  tritium: new THREE.MeshBasicMaterial({ color: 0x8dff7a }),
  hole: new THREE.MeshBasicMaterial({ color: 0x050505 }),
};

function rbox(w, h, d, mat, r = Math.min(w, h, d) * 0.18) {
  return new THREE.Mesh(new RoundedBoxGeometry(w, h, d, 3, r), mat);
}

/** Cylinder whose axis runs along z (the view direction). */
function tube(rFront, rBack, len, mat, seg = 24) {
  const g = new THREE.CylinderGeometry(rFront, rBack, len, seg);
  g.rotateX(Math.PI / 2);
  return new THREE.Mesh(g, mat);
}

/** A capsule or cylinder stretched between two points: fingers, forearms. */
function limb(a, b, r0, r1, mat, capsule = true) {
  const A = new THREE.Vector3(...a);
  const B = new THREE.Vector3(...b);
  const len = A.distanceTo(B);
  const g = capsule
    ? new THREE.CapsuleGeometry((r0 + r1) / 2, Math.max(len - r0 - r1, 0.0001), 6, 12)
    : new THREE.CylinderGeometry(r1, r0, len, 16);
  const mesh = new THREE.Mesh(g, mat);
  mesh.position.copy(A).lerp(B, 0.5);
  mesh.quaternion.setFromUnitVectors(new THREE.Vector3(0, 1, 0), B.clone().sub(A).normalize());
  return mesh;
}

function at(mesh, x, y, z, rx = 0, ry = 0, rz = 0) {
  mesh.position.set(x, y, z);
  mesh.rotation.set(rx, ry, rz);
  return mesh;
}

/** A curled finger: three joints from knuckle to tip. */
function finger(points, r, mat) {
  const g = new THREE.Group();
  for (let i = 0; i < points.length - 1; i++) {
    g.add(limb(points[i], points[i + 1], r, r * 0.92, mat));
  }
  return g;
}

// ---- rifle -------------------------------------------------------------------
// Gun-local axes: x right, y up, -z forward (towards the target). z = 0 is the
// back of the receiver.
function buildRifle() {
  const g = new THREE.Group();
  // Receiver
  g.add(at(rbox(0.05, 0.055, 0.31, M.metal), 0, 0, -0.15));
  g.add(at(rbox(0.044, 0.05, 0.23, M.metalDark), 0, -0.048, -0.13));
  g.add(at(rbox(0.006, 0.03, 0.08, M.metalDark), 0.027, 0.005, -0.12)); // ejection port cover
  // Top rail with notches
  g.add(at(rbox(0.03, 0.012, 0.5, M.metalDark, 0.002), 0, 0.034, -0.37));
  for (let i = 0; i < 21; i++) g.add(at(rbox(0.031, 0.004, 0.01, M.metal, 0.001), 0, 0.041, -0.15 - i * 0.022));
  // Handguard with vent slots
  g.add(at(tube(0.031, 0.034, 0.38, M.polymer, 8), 0, -0.004, -0.5, 0, 0, Math.PI / 8));
  for (let i = 0; i < 6; i++) {
    g.add(at(rbox(0.004, 0.012, 0.035, M.hole, 0.001), -0.033, 0.0, -0.36 - i * 0.05));
    g.add(at(rbox(0.004, 0.012, 0.035, M.hole, 0.001), 0.033, 0.0, -0.36 - i * 0.05));
  }
  // Barrel, gas block, muzzle brake
  g.add(at(tube(0.011, 0.012, 0.24, M.metalDark), 0, -0.004, -0.8));
  g.add(at(rbox(0.026, 0.03, 0.03, M.metalDark), 0, 0.004, -0.71));
  g.add(at(tube(0.017, 0.017, 0.07, M.metal, 12), 0, -0.004, -0.93));
  for (let i = 0; i < 3; i++) g.add(at(rbox(0.036, 0.005, 0.008, M.hole, 0.001), 0, -0.004, -0.91 - i * 0.018));
  // Front sight post
  g.add(at(rbox(0.007, 0.055, 0.01, M.metalDark, 0.002), 0, 0.045, -0.71));
  g.add(at(rbox(0.03, 0.012, 0.02, M.metalDark, 0.003), 0, 0.022, -0.71));
  // Magazine: curved, in three tilted pieces
  g.add(at(rbox(0.03, 0.07, 0.075, M.polymer), 0, -0.1, -0.2, 0.12));
  g.add(at(rbox(0.03, 0.07, 0.072, M.polymer), 0, -0.162, -0.218, 0.3));
  g.add(at(rbox(0.031, 0.05, 0.07, M.polymer), 0, -0.21, -0.245, 0.48));
  // Pistol grip and trigger
  g.add(at(rbox(0.033, 0.12, 0.048, M.polymer), 0, -0.11, -0.02, -0.38));
  g.add(at(rbox(0.006, 0.026, 0.008, M.metal, 0.002), 0, -0.078, -0.075, -0.3));
  g.add(at(rbox(0.008, 0.006, 0.07, M.metalDark, 0.002), 0, -0.098, -0.07)); // trigger guard
  // Buffer tube (stock goes behind the camera)
  g.add(at(tube(0.019, 0.019, 0.12, M.metalDark, 16), 0, -0.006, 0.06));
  // Charging handle
  g.add(at(rbox(0.05, 0.01, 0.02, M.metalDark, 0.003), 0.0, 0.024, 0.01));

  // Red-dot sight: mount, round housing, glass, the dot
  const sz = -0.2;
  g.add(at(rbox(0.026, 0.018, 0.07, M.metalDark), 0, 0.048, sz));
  const housing = new THREE.Mesh(new THREE.CylinderGeometry(0.024, 0.024, 0.075, 32, 1, true), M.metal);
  housing.material = housing.material.clone();
  housing.material.side = THREE.DoubleSide;
  housing.geometry.rotateX(Math.PI / 2);
  g.add(at(housing, 0, 0.083, sz));
  for (const dz of [-0.037, 0.037]) {
    g.add(at(new THREE.Mesh(new THREE.TorusGeometry(0.024, 0.004, 10, 32), M.metalDark), 0, 0.083, sz + dz));
  }
  g.add(at(rbox(0.012, 0.022, 0.028, M.metalDark), 0.028, 0.083, sz)); // adjustment turret
  g.add(at(rbox(0.022, 0.012, 0.028, M.metalDark), 0, 0.11, sz));
  g.add(at(new THREE.Mesh(new THREE.CircleGeometry(0.022, 32), M.glass), 0, 0.083, sz - 0.01));
  g.add(at(new THREE.Mesh(new THREE.SphereGeometry(0.0013, 12, 12), M.redDot), 0, 0.083, sz - 0.009));

  // Support hand around the handguard (left hand)
  const hz = -0.52;
  g.add(at(rbox(0.07, 0.03, 0.095, M.glove), -0.005, -0.045, hz, 0, 0.05));
  for (let i = 0; i < 4; i++) {
    const z = hz - 0.035 + i * 0.024;
    g.add(finger([[-0.03, -0.05, z], [-0.045, -0.02, z], [-0.04, 0.012, z - 0.004], [-0.02, 0.03, z - 0.008]], 0.0105, i % 2 ? M.glove : M.gloveKnuckle));
  }
  g.add(finger([[0.025, -0.045, hz + 0.03], [0.04, -0.02, hz + 0.0], [0.035, 0.012, hz - 0.03]], 0.011, M.glove)); // thumb
  g.add(limb([-0.005, -0.07, hz + 0.03], [-0.17, -0.3, 0.0], 0.034, 0.045, M.glove, false)); // wrist / forearm
  g.add(limb([-0.05, -0.14, hz + 0.2], [-0.26, -0.43, 0.3], 0.052, 0.075, M.sleeve, false));
  g.add(limb([-0.035, -0.11, hz + 0.14], [-0.06, -0.15, hz + 0.21], 0.05, 0.053, M.cuff, false));

  // Trigger hand around the grip (right hand)
  g.add(at(rbox(0.062, 0.1, 0.075, M.glove), 0.008, -0.105, 0.005, -0.38));
  for (let i = 0; i < 3; i++) {
    const y = -0.095 - i * 0.026;
    g.add(finger([[0.03, y, -0.02 - i * 0.008], [0.01, y - 0.004, -0.055 - i * 0.01], [-0.022, y - 0.006, -0.05 - i * 0.01]], 0.0105, M.gloveKnuckle));
  }
  g.add(finger([[0.03, -0.06, -0.03], [0.022, -0.065, -0.07], [0.004, -0.075, -0.085]], 0.01, M.glove)); // index finger
  g.add(finger([[-0.03, -0.055, 0.01], [-0.035, -0.035, -0.04], [-0.032, -0.02, -0.07]], 0.011, M.glove)); // thumb
  g.add(limb([0.02, -0.15, 0.04], [0.16, -0.36, 0.34], 0.036, 0.046, M.glove, false));
  g.add(limb([0.07, -0.22, 0.14], [0.24, -0.46, 0.5], 0.055, 0.08, M.sleeve, false));
  g.add(limb([0.055, -0.2, 0.11], [0.075, -0.23, 0.155], 0.05, 0.055, M.cuff, false));

  return { group: g, muzzle: new THREE.Vector3(0, -0.004, -0.97), pose: { x: 0, y: -0.15, z: -0.22, yaw: 0, roll: 0, pitch: 0.06 },
    // Aiming down sights: the eye looks through the centre of the red-dot glass.
    sight: new THREE.Vector3(0, 0.083, -0.21), eyeRelief: 0.2 };
}

// ---- pistol ------------------------------------------------------------------
function buildPistol() {
  const g = new THREE.Group();
  g.add(at(rbox(0.031, 0.034, 0.19, M.metal, 0.004), 0, 0.02, -0.09));        // slide
  for (let i = 0; i < 7; i++) {                                               // serrations
    g.add(at(rbox(0.032, 0.026, 0.003, M.metalDark, 0.0005), 0, 0.02, -0.01 - i * 0.007));
  }
  g.add(at(rbox(0.028, 0.026, 0.16, M.polymer), 0, -0.008, -0.1));           // frame
  g.add(at(new THREE.Mesh(new THREE.CircleGeometry(0.006, 20), M.hole), 0, 0.022, -0.186)); // bore
  g.add(at(rbox(0.026, 0.11, 0.05, M.polymer), 0, -0.075, -0.015, -0.3));    // grip
  g.add(at(rbox(0.006, 0.006, 0.055, M.polymer, 0.002), 0, -0.04, -0.085));  // trigger guard
  // Sights with glowing dots
  g.add(at(rbox(0.024, 0.01, 0.01, M.metalDark, 0.002), 0, 0.042, -0.005));
  g.add(at(rbox(0.005, 0.01, 0.008, M.metalDark, 0.001), 0, 0.042, -0.175));
  for (const x of [-0.007, 0.007]) {
    g.add(at(new THREE.Mesh(new THREE.SphereGeometry(0.0014, 10, 10), M.tritium), x, 0.044, 0.001));
  }
  g.add(at(new THREE.Mesh(new THREE.SphereGeometry(0.0014, 10, 10), M.tritium), 0, 0.045, -0.171));

  // Shooting hand (right) wrapped around the grip
  g.add(at(rbox(0.06, 0.1, 0.072, M.glove), 0.012, -0.075, -0.005, -0.3));
  for (let i = 0; i < 3; i++) {
    const y = -0.06 - i * 0.024;
    g.add(finger([[0.03, y, -0.03 - i * 0.008], [0.01, y - 0.003, -0.06 - i * 0.01], [-0.02, y - 0.004, -0.055 - i * 0.01]], 0.0085, M.gloveKnuckle));
  }
  g.add(finger([[0.025, -0.02, -0.03], [0.022, -0.025, -0.075], [0.006, -0.032, -0.085]], 0.0095, M.glove)); // index
  // Support hand (left) cupping from the side, both thumbs forward
  g.add(at(rbox(0.035, 0.09, 0.08, M.gloveKnuckle), -0.03, -0.07, -0.02, -0.3, 0.1));
  for (let i = 0; i < 3; i++) {
    const y = -0.075 - i * 0.022;
    g.add(finger([[-0.045, y, -0.04], [-0.035, y, -0.075], [-0.005, y - 0.003, -0.08]], 0.0085, M.glove));
  }
  g.add(finger([[-0.028, -0.02, -0.03], [-0.026, -0.005, -0.075], [-0.024, 0.0, -0.11]], 0.0105, M.glove)); // support thumb
  g.add(finger([[0.02, -0.018, -0.02], [0.022, -0.006, -0.06], [0.02, -0.002, -0.09]], 0.0105, M.glove));    // shooting thumb
  // Forearms and sleeves meeting below the screen
  g.add(limb([0.02, -0.11, 0.02], [0.13, -0.36, 0.33], 0.034, 0.045, M.glove, false));
  g.add(limb([-0.035, -0.1, 0.0], [-0.17, -0.35, 0.33], 0.034, 0.045, M.glove, false));
  g.add(limb([0.06, -0.2, 0.13], [0.2, -0.5, 0.5], 0.052, 0.08, M.sleeve, false));
  g.add(limb([-0.08, -0.19, 0.12], [-0.25, -0.5, 0.5], 0.052, 0.08, M.sleeve, false));
  g.add(limb([0.045, -0.17, 0.09], [0.065, -0.21, 0.14], 0.048, 0.053, M.cuff, false));
  g.add(limb([-0.06, -0.16, 0.08], [-0.085, -0.2, 0.13], 0.048, 0.053, M.cuff, false));

  return { group: g, muzzle: new THREE.Vector3(0, 0.022, -0.19), pose: { x: 0, y: -0.1, z: -0.27, yaw: 0, roll: 0, pitch: 0.07 },
    // Aiming down sights: rear sight notch lined up with the front post.
    sight: new THREE.Vector3(0, 0.0445, 0.001), eyeRelief: 0.25 };
}

export function renderWeapon(name, width, height, background, ads = false) {
  const canvas = document.createElement('canvas');
  canvas.width = width;
  canvas.height = height;
  document.body.appendChild(canvas);
  const renderer = new THREE.WebGLRenderer({ canvas, antialias: true, alpha: true, preserveDrawingBuffer: true });
  renderer.setPixelRatio(1);
  renderer.setSize(width, height, false);
  renderer.outputColorSpace = THREE.SRGBColorSpace;
  renderer.toneMapping = THREE.ACESFilmicToneMapping;
  renderer.toneMappingExposure = 1.05;
  renderer.shadowMap.enabled = true;
  renderer.shadowMap.type = THREE.PCFSoftShadowMap;

  const scene = new THREE.Scene();
  if (background) scene.background = new THREE.Color(background);
  const pmrem = new THREE.PMREMGenerator(renderer);
  scene.environment = pmrem.fromScene(new RoomEnvironment(), 0.04).texture;
  scene.environmentIntensity = 0.55;

  const camera = new THREE.PerspectiveCamera(50, width / height, 0.01, 10);
  const key = new THREE.DirectionalLight(0xffffff, 2.6);
  key.position.set(-1.2, 2.2, 0.8);
  key.castShadow = true;
  key.shadow.mapSize.set(2048, 2048);
  key.shadow.camera.near = 0.5;
  key.shadow.camera.far = 5;
  key.shadow.bias = -0.0004;
  scene.add(key);
  const rim = new THREE.DirectionalLight(0xbfd4ff, 1.2);
  rim.position.set(1.5, 0.3, -1.0);
  scene.add(rim);
  scene.add(new THREE.HemisphereLight(0xdfe8f0, 0x3a3530, 0.6));

  const w = name === 'rifle' ? buildRifle() : buildPistol();
  const holder = new THREE.Group();
  holder.add(w.group);
  w.group.traverse((o) => { if (o.isMesh) { o.castShadow = true; o.receiveShadow = true; } });
  if (ads) {
    // Put the sight straight ahead on the camera's axis, so the dot sits on the crosshair.
    holder.position.set(-w.sight.x, -w.sight.y, -w.eyeRelief - w.sight.z);
  } else {
    holder.position.set(w.pose.x, w.pose.y, w.pose.z);
    holder.rotation.set(w.pose.pitch, w.pose.yaw, w.pose.roll);
  }
  scene.add(holder);
  renderer.render(scene, camera);

  // Where the muzzle is on screen (0..1), so the app can draw the flash there.
  holder.updateMatrixWorld(true);
  const m = w.muzzle.clone().applyMatrix4(w.group.matrixWorld).project(camera);
  return { muzzle: [(m.x + 1) / 2, (1 - m.y) / 2], canvas };
}
