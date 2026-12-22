import { useThree } from '@react-three/fiber';
import { useEffect, useMemo } from 'react';
import * as THREE from 'three';
import { RoomEnvironment } from 'three/addons/environments/RoomEnvironment.js';
import { RoundedBoxGeometry } from 'three/addons/geometries/RoundedBoxGeometry.js';
import { usePart } from './parts';
import { COLOR } from './view';

/** Soft light from all around, for scenes where z is up. */
export function useStudio() {
  const { gl, camera, scene, invalidate } = useThree();
  useEffect(() => {
    const pmrem = new THREE.PMREMGenerator(gl);
    const studio = pmrem.fromScene(new RoomEnvironment(), 0.04);
    scene.environment = studio.texture;
    scene.environmentIntensity = 0.5;
    camera.up.set(0, 0, 1);
    invalidate();
    return () => { scene.environment = null; studio.dispose(); pmrem.dispose(); };
  }, [gl, scene, camera, invalidate]);
}

/** The board that blocks stand on, held by four bolts. */
export function Slab({ width, depth }: { width: number; depth: number }) {
  const shape = useMemo(() => new RoundedBoxGeometry(width, depth, 1.2, 5, 0.5), [width, depth]);
  useEffect(() => () => shape.dispose(), [shape]);
  const bolt = usePart('bolt', 'bolt');
  const socket = usePart('bolt', 'socket');
  return (
    <>
      <mesh geometry={shape} position={[0, 0, -0.6]} castShadow receiveShadow>
        <meshPhysicalMaterial color={COLOR.board} roughness={0.68} clearcoat={0.15} clearcoatRoughness={0.6} />
      </mesh>
      <mesh position={[0, 0, -1.25]} receiveShadow>
        <planeGeometry args={[300, 300]} />
        <shadowMaterial color={COLOR.ink} transparent opacity={0.22} />
      </mesh>
      {[[-1, -1], [1, -1], [-1, 1], [1, 1]].map(([x, y], i) => (
        <mesh key={i} geometry={bolt} scale={0.55} position={[x * (width / 2 - 0.5), y * (depth / 2 - 0.5), 0.05]} rotation={[0, 0, i * 0.7]} receiveShadow>
          <meshStandardMaterial color="#a9ada7" metalness={0.7} roughness={0.4} />
          <mesh geometry={socket} position={[0, 0, 0.09]}><meshBasicMaterial color="#3a3e3b" /></mesh>
        </mesh>
      ))}
    </>
  );
}
