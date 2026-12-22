import { useFrame, useThree, type ThreeEvent } from '@react-three/fiber';
import { useEffect, useRef, useState } from 'react';
import * as THREE from 'three';
import { inr, type Stop } from '../money';
import { usePriceDrag } from './drag';
import { usePart } from './parts';
import { COLOR, HEIGHT, ease, tag, yOf, type Shared } from './view';

/**
 * Your stop-loss and your target: two clamps on the slider's rail. When the slider reaches one, your shares are sold.
 * Drag a clamp to change its price. If its price is off the board, it waits at the end of the rail.
 * The exchange's own clamp, which buys back borrowed shares in time, is dark red and can't be moved.
 */
export function Stops({ view, data, stop }: Shared & { stop: Stop }) {
  return (
    <>
      {stop.lower !== null && <Clamp view={view} data={data} stop={stop} side="lower" price={stop.lower} />}
      {stop.upper !== null && <Clamp view={view} data={data} stop={stop} side="upper" price={stop.upper} />}
    </>
  );
}

function Clamp({ view, data, stop, side, price }: Shared & { stop: Stop; side: 'lower' | 'upper'; price: number }) {
  const group = useRef<THREE.Group>(null!);
  const shown = useRef(price); // where you dragged it, until the server has confirmed the new price
  const [hover, setHover] = useState(false);
  const [held, setHeld] = useState(false);
  const gl = useThree((s) => s.gl);
  const clamp = usePart('stop', 'clamp');
  const knob = usePart('stop', 'knob');
  useEffect(() => { shown.current = price; }, [price, stop]);
  useEffect(() => {
    if (!hover && !held) return;
    gl.domElement.style.cursor = held ? 'grabbing' : 'grab';
    return () => { gl.domElement.style.cursor = ''; };
  }, [gl, hover, held]);

  const drag = usePriceDrag(view, data);
  const grab = (e: ThreeEvent<PointerEvent>) => {
    setHeld(true);
    drag(e, {
      from: shown.current,
      // A stop can't jump over the current price: it would fire the moment you let go.
      range: () => {
        const { min, max, tick } = data.current.limits;
        const last = data.current.quote?.last ?? view.current.last;
        return side === 'lower' ? [min, last - 2 * tick] : [last + 2 * tick, max];
      },
      move: (p) => { shown.current = p; },
      end: (p) => {
        setHeld(false);
        if (p === null) shown.current = price;
        else data.current.onMoveStop(stop.id, side, p);
      },
    });
  };

  useFrame(({ camera, size }, dt) => {
    const v = view.current;
    const end = HEIGHT / 2 - 0.5;
    const y = THREE.MathUtils.clamp(yOf(v, shown.current), -end, end);
    const g = group.current;
    g.position.set(v.sliderX, held ? y : ease(g.position.y, y, 16, dt), ease(g.position.z, held ? 0.62 : 0.42, 14, dt));
    g.scale.setScalar(ease(g.scale.x, held ? 1.1 : hover ? 1.06 : 1, 14, dt));
    const verb = stop.verb ?? (stop.side === 'SELL' ? 'Sell' : 'Buy');
    tag(v, camera, size, `stop${stop.id}${side}`, [v.sliderX + 1.6, g.position.y, 0.9], `${verb} ${stop.quantity} at ${inr(shown.current)}`);
  });

  return (
    <group ref={group} position={[2.7, 0, 0.42]}>
      <mesh geometry={clamp} castShadow receiveShadow>
        <meshPhysicalMaterial color={stop.forced ? COLOR.alarm : COLOR.yours} roughness={0.3} clearcoat={0.8} />
      </mesh>
      <mesh geometry={knob} castShadow>
        <meshStandardMaterial color="#a9ada7" metalness={0.7} roughness={0.4} />
      </mesh>
      {!stop.forced && <mesh visible={false} onPointerDown={grab} onPointerOver={(e) => { e.stopPropagation(); setHover(true); }} onPointerOut={() => setHover(false)}>
        <boxGeometry args={[3.6, 1.7, 1]} />
      </mesh>}
    </group>
  );
}
