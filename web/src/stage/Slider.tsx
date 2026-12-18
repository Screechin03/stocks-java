import { useFrame, useThree, type ThreeEvent } from '@react-three/fiber';
import { useEffect, useMemo, useRef, useState } from 'react';
import * as THREE from 'three';
import { inr } from '../money';
import { usePriceDrag } from './drag';
import { usePart } from './parts';
import { COLOR, HEIGHT, ease, leftEdge, tag, yOf, type Shared } from './view';

/** Light that fell through the amber onto the board. Painted once, so it costs nothing per frame. */
function glowTexture() {
  const c = document.createElement('canvas');
  c.width = c.height = 128;
  const g = c.getContext('2d')!;
  const light = g.createRadialGradient(64, 64, 0, 64, 64, 64);
  light.addColorStop(0, 'rgba(255,158,28,.85)');
  light.addColorStop(0.45, 'rgba(255,140,10,.35)');
  light.addColorStop(1, 'rgba(255,140,10,0)');
  g.fillStyle = light;
  g.fillRect(0, 0, 128, 128);
  return new THREE.CanvasTexture(c);
}

/** The thing you grab: a piece of amber glass in a slot. Where you leave it is where the market goes. */
export function Slider({ view, data }: Shared) {
  const grip = useRef<THREE.Group>(null!);
  const slot = useRef<THREE.Group>(null!);
  const now = useRef<THREE.Mesh>(null!);
  const glow = useRef<THREE.Mesh>(null!);
  const [hover, setHover] = useState(false);
  const [held, setHeld] = useState(false);
  const gl = useThree((s) => s.gl);
  const glass = usePart('grip', 'glass');
  const needle = usePart('grip', 'needle');
  const rail = usePart('rail', 'rail');
  const spill = useMemo(glowTexture, []);

  useEffect(() => {
    gl.domElement.style.cursor = held ? 'grabbing' : hover ? 'grab' : '';
  }, [gl, hover, held]);

  useEffect(() => { // a finger on the board scrolls the page, a finger on the slider must not
    const canvas = gl.domElement;
    const hold = (e: TouchEvent) => { if (view.current.dragging) e.preventDefault(); }; // pointerdown has already run
    canvas.addEventListener('touchstart', hold, { passive: false });
    return () => canvas.removeEventListener('touchstart', hold);
  }, [gl, view]);

  useFrame(({ camera, size }, dt) => {
    const v = view.current;
    const { preview, target } = data.current;
    const y = THREE.MathUtils.clamp(yOf(v, preview ?? target ?? v.last), -HEIGHT / 2 - 0.4, HEIGHT / 2 + 0.4);
    const eased = v.dragging ? y : ease(grip.current.position.y, y, 16, dt);
    const lift = ease(grip.current.position.z, held ? 1.05 : 0.72, 14, dt);
    grip.current.position.set(v.sliderX, eased, lift);
    grip.current.scale.setScalar(ease(grip.current.scale.x, held ? 1.1 : hover ? 1.05 : 1, 14, dt));
    slot.current.position.x = v.sliderX;
    glow.current.position.set(v.sliderX + 0.9 + lift * 0.5, eased - 1 - lift * 0.5, 0.03);

    const left = leftEdge(v);
    const right = v.bookX - 0.3;
    now.current.position.set((left + right) / 2, yOf(v, v.last), 0.42);
    now.current.scale.y = right - left;
    tag(v, camera, size, 'price', [v.sliderX, eased + 0.95, lift + 0.5], inr(preview ?? (data.current.quote?.last || v.last)));
  });

  const drag = usePriceDrag(view, data);
  const grab = (e: ThreeEvent<PointerEvent>) => {
    setHeld(true);
    drag(e, {
      from: data.current.preview ?? data.current.target ?? view.current.last,
      range: () => [data.current.limits.min, data.current.limits.max],
      move: (p) => data.current.onPreview(p),
      end: (p) => {
        setHeld(false);
        if (p === null) data.current.onPreview(null);
        else data.current.onRelease(p);
      },
    });
  };

  return (
    <>
      <group ref={slot}>
        <mesh geometry={rail} position={[0, 0, 0.06]} castShadow receiveShadow>
          <meshStandardMaterial color="#383c39" metalness={0.25} roughness={0.5} />
        </mesh>
      </group>
      <mesh ref={now} rotation={[0, 0, Math.PI / 2]} castShadow>
        <cylinderGeometry args={[0.055, 0.055, 1, 10]} />
        <meshStandardMaterial color={COLOR.ink} roughness={0.5} />
      </mesh>
      <mesh ref={glow}>
        <planeGeometry args={[5, 4]} />
        <meshBasicMaterial map={spill} transparent depthWrite={false} />
      </mesh>
      <group ref={grip} position={[2.7, 0, 0.72]}>
        <mesh geometry={glass}>
          <meshPhysicalMaterial color="#ffd08a" transmission={0.86} thickness={1.1} ior={1.38} roughness={0.12} attenuationColor="#ffab2e"
            attenuationDistance={3.2} clearcoat={1} clearcoatRoughness={0.04} emissive="#ff9d0a" emissiveIntensity={0.42} />
        </mesh>
        <mesh geometry={needle} position={[0, 0, 0.59]} scale={[0.62, 1, 1]}><meshBasicMaterial color={COLOR.ink} /></mesh>
        <mesh visible={false} onPointerDown={grab} onPointerOver={(e) => { e.stopPropagation(); setHover(true); }} onPointerOut={() => setHover(false)}>
          <boxGeometry args={[4, 3.2, 2]} />
        </mesh>
      </group>
    </>
  );
}
