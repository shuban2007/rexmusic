import * as THREE from './three.module.min.js';

/**
 * Subtle 3D Acoustic Field Background powered by Three.js.
 * Renders precision concentric harmonic waveform ribbons and subtle acoustic contour lines
 * tinted cleanly to the active walkthrough chapter without distracting particles or heavy GPU load.
 */
export function initAcousticStage(canvas) {
  if (!canvas) return null;

  const prefersReducedMotion =
    window.matchMedia && window.matchMedia('(prefers-reduced-motion: reduce)').matches;

  let renderer;
  try {
    renderer = new THREE.WebGLRenderer({
      canvas,
      antialias: true,
      alpha: true,
      powerPreference: 'low-power',
    });
  } catch {
    return null;
  }

  const pixelRatio = Math.min(window.devicePixelRatio || 1, 1.75);
  renderer.setPixelRatio(pixelRatio);
  renderer.setSize(window.innerWidth, window.innerHeight, false);

  const scene = new THREE.Scene();
  const camera = new THREE.PerspectiveCamera(42, window.innerWidth / window.innerHeight, 0.1, 100);
  camera.position.set(0, 1.8, 12.2);
  camera.lookAt(0, -0.2, 0);

  const rootGroup = new THREE.Group();
  rootGroup.position.set(-1.8, 0.35, -0.4);
  scene.add(rootGroup);

  const ringCount = 9;
  const ringSegments = 180;
  const rings = [];

  const targetColor = new THREE.Color('#10b981');
  const currentColor = new THREE.Color('#10b981');
  const secondaryColor = new THREE.Color('#60a5fa');
  const currentSecondary = new THREE.Color('#60a5fa');

  for (let i = 0; i < ringCount; i++) {
    const baseRadius = 2.4 + i * 0.84;
    const positions = new Float32Array((ringSegments + 1) * 3);
    const geometry = new THREE.BufferGeometry();
    geometry.setAttribute('position', new THREE.BufferAttribute(positions, 3));

    const isAccentRing = i % 2 === 0;
    const material = new THREE.LineBasicMaterial({
      color: isAccentRing ? currentColor : currentSecondary,
      transparent: true,
      opacity: Math.max(0.18, 0.52 - i * 0.036),
    });

    const line = new THREE.Line(geometry, material);
    line.rotation.x = -Math.PI * 0.34;
    line.position.z = -i * 0.22;
    rootGroup.add(line);
    rings.push({
      line,
      geometry,
      material,
      baseRadius,
      phaseOffset: i * 0.65,
      harmonicOrder: 3 + (i % 4),
      isAccentRing,
    });
  }

  // Dual horizontal acoustic sweep ribbons in upper & lower soundstage
  const wavePoints = 160;
  const wavePositions = new Float32Array(wavePoints * 3);
  const waveGeo = new THREE.BufferGeometry();
  waveGeo.setAttribute('position', new THREE.BufferAttribute(wavePositions, 3));
  const waveMat = new THREE.LineBasicMaterial({
    color: currentColor,
    transparent: true,
    opacity: 0.42,
  });
  const waveLine = new THREE.Line(waveGeo, waveMat);
  waveLine.position.set(-0.8, -2.15, -1.2);
  scene.add(waveLine);

  const upperWavePositions = new Float32Array(wavePoints * 3);
  const upperWaveGeo = new THREE.BufferGeometry();
  upperWaveGeo.setAttribute('position', new THREE.BufferAttribute(upperWavePositions, 3));
  const upperWaveMat = new THREE.LineBasicMaterial({
    color: currentSecondary,
    transparent: true,
    opacity: 0.34,
  });
  const upperWaveLine = new THREE.Line(upperWaveGeo, upperWaveMat);
  upperWaveLine.position.set(0.6, 2.25, -2.0);
  scene.add(upperWaveLine);

  let pointerX = 0;
  let pointerY = 0;
  let smoothPointerX = 0;
  let smoothPointerY = 0;
  let scrollProgress = 0;
  let smoothScroll = 0;
  let energyTarget = 0.42;
  let smoothEnergy = 0.42;
  let rafId = 0;
  let isVisible = true;

  function updateGeometry(timeSec) {
    for (let r = 0; r < rings.length; r++) {
      const entry = rings[r];
      const attr = entry.geometry.getAttribute('position');
      const arr = attr.array;
      const amp = 0.08 + smoothEnergy * 0.14;

      for (let s = 0; s <= ringSegments; s++) {
        const theta = (s / ringSegments) * Math.PI * 2;
        const harmonic =
          Math.sin(theta * entry.harmonicOrder + timeSec * 0.85 + entry.phaseOffset) * amp +
          Math.cos(theta * 2 - timeSec * 0.45) * (amp * 0.42);
        const rad = entry.baseRadius + harmonic;
        const idx = s * 3;
        arr[idx] = Math.cos(theta) * rad;
        arr[idx + 1] = Math.sin(theta) * rad;
        arr[idx + 2] = Math.sin(theta * 3 + timeSec * 0.6 + entry.phaseOffset) * (0.14 + smoothEnergy * 0.16);
      }
      attr.needsUpdate = true;
    }

    const wAttr = waveGeo.getAttribute('position');
    const wArr = wAttr.array;
    const uAttr = upperWaveGeo.getAttribute('position');
    const uArr = uAttr.array;
    for (let p = 0; p < wavePoints; p++) {
      const norm = p / (wavePoints - 1);
      const x = (norm - 0.5) * 20;
      const envelope = Math.sin(norm * Math.PI);
      const y =
        Math.sin(norm * 14 - timeSec * 1.15) * (0.28 + smoothEnergy * 0.34) * envelope +
        Math.cos(norm * 6 + timeSec * 0.5) * 0.1 * envelope;
      const uy =
        Math.cos(norm * 10 + timeSec * 0.8) * (0.22 + smoothEnergy * 0.26) * envelope;
      const idx = p * 3;
      wArr[idx] = x;
      wArr[idx + 1] = y;
      wArr[idx + 2] = 0;
      uArr[idx] = x;
      uArr[idx + 1] = uy;
      uArr[idx + 2] = 0;
    }
    wAttr.needsUpdate = true;
    uAttr.needsUpdate = true;
  }

  function handleResize() {
    const w = window.innerWidth;
    const h = window.innerHeight;
    renderer.setSize(w, h, false);
    camera.aspect = w / h;
    camera.updateProjectionMatrix();
    rootGroup.position.x = w < 900 ? -0.4 : -2.2;
  }

  function handlePointerMove(e) {
    if (prefersReducedMotion) return;
    pointerX = (e.clientX / Math.max(1, window.innerWidth) - 0.5) * 2;
    pointerY = (e.clientY / Math.max(1, window.innerHeight) - 0.5) * 2;
  }

  function handleScroll() {
    const maxScroll = Math.max(1, document.documentElement.scrollHeight - window.innerHeight);
    scrollProgress = Math.min(1, Math.max(0, window.scrollY / maxScroll));
  }

  function handleVisibility() {
    isVisible = document.visibilityState === 'visible';
  }

  window.addEventListener('resize', handleResize);
  window.addEventListener('pointermove', handlePointerMove, { passive: true });
  window.addEventListener('scroll', handleScroll, { passive: true });
  document.addEventListener('visibilitychange', handleVisibility);

  handleResize();
  handleScroll();

  const clock = new THREE.Clock();

  function renderFrame() {
    rafId = requestAnimationFrame(renderFrame);
    if (!isVisible) return;

    const t = prefersReducedMotion ? 0.5 : clock.getElapsedTime();
    smoothPointerX += (pointerX - smoothPointerX) * 0.04;
    smoothPointerY += (pointerY - smoothPointerY) * 0.04;
    smoothScroll += (scrollProgress - smoothScroll) * 0.06;
    smoothEnergy += (energyTarget - smoothEnergy) * 0.05;

    currentColor.lerp(targetColor, 0.045);
    currentSecondary.lerp(secondaryColor, 0.045);

    for (let i = 0; i < rings.length; i++) {
      const r = rings[i];
      r.material.color.copy(r.isAccentRing ? currentColor : currentSecondary);
    }
    waveMat.color.copy(currentColor);
    upperWaveMat.color.copy(currentSecondary);

    updateGeometry(t);

    rootGroup.rotation.y = smoothPointerX * 0.14 + smoothScroll * 0.35;
    rootGroup.rotation.z = smoothPointerY * 0.06 + smoothScroll * 0.18;
    camera.position.y = 1.8 - smoothScroll * 1.1;
    camera.lookAt(0, -0.25 - smoothScroll * 0.35, 0);

    renderer.render(scene, camera);

    if (prefersReducedMotion) {
      cancelAnimationFrame(rafId);
    }
  }

  renderFrame();

  return {
    setMood(hexPrimary, hexSecondary, energy = 0.45) {
      if (hexPrimary) targetColor.set(hexPrimary);
      if (hexSecondary) secondaryColor.set(hexSecondary);
      energyTarget = Math.min(1, Math.max(0.15, energy));
      if (prefersReducedMotion) {
        currentColor.copy(targetColor);
        currentSecondary.copy(secondaryColor);
        updateGeometry(0.5);
        renderer.render(scene, camera);
      }
    },
    destroy() {
      cancelAnimationFrame(rafId);
      window.removeEventListener('resize', handleResize);
      window.removeEventListener('pointermove', handlePointerMove);
      window.removeEventListener('scroll', handleScroll);
      document.removeEventListener('visibilitychange', handleVisibility);
      renderer.dispose();
    },
  };
}
