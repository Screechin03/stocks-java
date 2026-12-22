import { useEffect, useMemo } from 'react';
import * as THREE from 'three';
import { RoundedBoxGeometry } from 'three/addons/geometries/RoundedBoxGeometry.js';

const RADIUS = 0.13;

/**
 * Hundreds of blocks in one draw call, each with its own size but the SAME corner radius.
 * Scaling a rounded box would stretch its corners, so the vertex shader moves the corners apart instead
 * (like 9-slice scaling for images, in 3D).
 */
const keepCorners = (shader: { vertexShader: string }) => {
  shader.vertexShader = 'attribute vec3 aSize;\n' + shader.vertexShader.replace(
    '#include <begin_vertex>',
    `float fit = min(1.0, min(aSize.x, min(aSize.y, aSize.z)) / ${(2 * RADIUS).toFixed(3)});
     vec3 transformed = position * fit + sign(position) * (aSize * 0.5 - ${RADIUS.toFixed(3)} * fit);`,
  );
};

export function useBlocks(max: number, look: THREE.MeshPhysicalMaterialParameters, detail = 4) {
  const mesh = useMemo(() => {
    const side = 2 * RADIUS + 0.002; // a hair more than a ball, so every vertex knows which corner it belongs to
    const geometry = new RoundedBoxGeometry(side, side, side, detail, RADIUS);
    geometry.setAttribute('aSize', new THREE.InstancedBufferAttribute(new Float32Array(max * 3), 3));
    const material = new THREE.MeshPhysicalMaterial(look);
    material.onBeforeCompile = keepCorners;
    const shadow = new THREE.MeshDepthMaterial({ depthPacking: THREE.RGBADepthPacking });
    shadow.onBeforeCompile = keepCorners;
    const m = new THREE.InstancedMesh(geometry, material, max);
    m.customDepthMaterial = shadow;
    m.castShadow = m.receiveShadow = true;
    m.frustumCulled = false;
    m.count = 0;
    return m;
    // eslint-disable-next-line -- look is a constant at every call site
  }, [max, detail]);
  useEffect(() => () => {
    mesh.geometry.dispose();
    (mesh.material as THREE.Material).dispose();
  }, [mesh]);
  return mesh;
}

const place = new THREE.Matrix4();

/** A block standing on the board: x and y are its centre, it sticks out from 0 to `depth`. */
export function setBlock(mesh: THREE.InstancedMesh, i: number, x: number, y: number, width: number, height: number, depth: number) {
  mesh.setMatrixAt(i, place.makeTranslation(x, y, depth / 2));
  (mesh.geometry.getAttribute('aSize') as THREE.InstancedBufferAttribute).setXYZ(i, width, height, depth);
}

export function commit(mesh: THREE.InstancedMesh, count: number) {
  mesh.count = count;
  mesh.instanceMatrix.needsUpdate = true;
  mesh.geometry.getAttribute('aSize').needsUpdate = true;
  if (mesh.instanceColor) mesh.instanceColor.needsUpdate = true;
}
