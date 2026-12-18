import { useLoader } from '@react-three/fiber';
import type { BufferGeometry, Mesh } from 'three';
import { GLTFLoader } from 'three/addons/loaders/GLTFLoader.js';

/**
 * The hardware on the board, modelled as code in web/models/*.sculta and built with `npm run models`.
 * Only the shapes are used: the scene brings its own materials, so every part shares one look.
 */
const url = (file: string) => `/models/${file}.glb`;
for (const file of ['grip', 'rail', 'level', 'bolt', 'stop']) useLoader.preload(GLTFLoader, url(file));

export function usePart(file: string, name: string): BufferGeometry {
  const { nodes } = useLoader(GLTFLoader, url(file));
  return (nodes[name] as Mesh).geometry;
}
