import * as THREE from './three.module.min.js?v=1.0.20c';

/**
 * Spatial 3D Acoustic Stage powered by Three.js.
 * Combines undulating harmonic rings, layered spatial waveforms, and subtle acoustic
 * orbital nodes that adapt seamlessly across walkthrough chapters and Light/Dark modes.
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
  const camera = new THREE.PerspectiveCamera(44, window.innerWidth / window.innerHeight, 0.1, 120);
  camera.position.set(0, 1.5, 11.4);
  camera.lookAt(0, -0.1, 0);

  const rootGroup = new THREE.Group();
  rootGroup.position.set(-1.3, 0.4, -0.2);
  scene.add(rootGroup);

  const ringCount = 11;
  const ringSegments = 180;
  const rings = [];

  let isLightMode = document.documentElement.getAttribute('data-theme') === 'light';
  const targetColor = new THREE.Color(isLightMode ? '#047857' : '#10b981');
  const currentColor = new THREE.Color(isLightMode ? '#047857' : '#10b981');
  const secondaryColor = new THREE.Color(isLightMode ? '#1d4ed8' : '#60a5fa');
  const currentSecondary = new THREE.Color(isLightMode ? '#1d4ed8' : '#60a5fa');

  for (let i = 0; i < ringCount; i++) {
    const baseRadius = 2.0 + i * 0.78;
    const positions = new Float32Array((ringSegments + 1) * 3);
    const geometry = new THREE.BufferGeometry();
    geometry.setAttribute('position', new THREE.BufferAttribute(positions, 3));

    const isAccentRing = i % 2 === 0;
    const baseOpacity = isLightMode
      ? Math.max(0.14, 0.36 - i * 0.02)
      : Math.max(0.2, 0.56 - i * 0.032);
    const material = new THREE.LineBasicMaterial({
      color: isAccentRing ? currentColor : currentSecondary,
      transparent: true,
      opacity: baseOpacity,
    });

    const line = new THREE.Line(geometry, material);
    line.rotation.x = -Math.PI * 0.34;
    line.position.z = -i * 0.2;
    rootGroup.add(line);
    rings.push({
      line,
      geometry,
      material,
      baseRadius,
      baseOpacity,
      index: i,
      phaseOffset: i * 0.62,
      harmonicOrder: 3 + (i % 5),
      isAccentRing,
    });
  }

  // Dual sweeping horizontal acoustic phase waves
  const wavePoints = 180;
  const lowerWavePositions = new Float32Array(wavePoints * 3);
  const lowerWaveGeo = new THREE.BufferGeometry();
  lowerWaveGeo.setAttribute('position', new THREE.BufferAttribute(lowerWavePositions, 3));
  const lowerWaveMat = new THREE.LineBasicMaterial({
    color: currentColor,
    transparent: true,
    opacity: isLightMode ? 0.3 : 0.45,
  });
  const lowerWaveLine = new THREE.Line(lowerWaveGeo, lowerWaveMat);
  lowerWaveLine.position.set(-0.5, -2.0, -0.9);
  scene.add(lowerWaveLine);

  const upperWavePositions = new Float32Array(wavePoints * 3);
  const upperWaveGeo = new THREE.BufferGeometry();
  upperWaveGeo.setAttribute('position', new THREE.BufferAttribute(upperWavePositions, 3));
  const upperWaveMat = new THREE.LineBasicMaterial({
    color: currentSecondary,
    transparent: true,
    opacity: isLightMode ? 0.24 : 0.38,
  });
  const upperWaveLine = new THREE.Line(upperWaveGeo, upperWaveMat);
  upperWaveLine.position.set(0.4, 2.15, -1.7);
  scene.add(upperWaveLine);

  // Subtle orbiting acoustic field nodes tethered along harmonic contours
  const nodeCount = 140;
  const nodePositions = new Float32Array(nodeCount * 3);
  const nodeSeeds = [];
  for (let i = 0; i < nodeCount; i++) {
    nodeSeeds.push({
      radius: 2.2 + (i % 9) * 0.85,
      angle: (i / nodeCount) * Math.PI * 2 * 3,
      speed: 0.08 + (i % 5) * 0.025,
      zSpread: ((i % 7) - 3) * 0.38,
    });
  }
  const nodeGeo = new THREE.BufferGeometry();
  nodeGeo.setAttribute('position', new THREE.BufferAttribute(nodePositions, 3));
  const nodeMat = new THREE.PointsMaterial({
    color: currentColor,
    size: 0.055,
    transparent: true,
    opacity: isLightMode ? 0.42 : 0.6,
  });
  const nodeField = new THREE.Points(nodeGeo, nodeMat);
  nodeField.rotation.x = -Math.PI * 0.34;
  rootGroup.add(nodeField);

  let pointerX = 0;
  let pointerY = 0;
  let smoothPointerX = 0;
  let smoothPointerY = 0;
  let scrollProgress = 0;
  let smoothScroll = 0;
  let energyTarget = 0.44;
  let smoothEnergy = 0.44;
  let rafId = 0;
  let isVisible = true;
  let moodHexPrimary = '#10b981';
  let moodHexSecondary = '#60a5fa';

  function updatePaletteTargets() {
    if (isLightMode) {
      targetColor.set(moodHexPrimary).lerp(new THREE.Color('#047857'), 0.45);
      secondaryColor.set(moodHexSecondary).lerp(new THREE.Color('#1d4ed8'), 0.45);
    } else {
      targetColor.set(moodHexPrimary);
      secondaryColor.set(moodHexSecondary);
    }
    for (let i = 0; i < rings.length; i++) {
      const r = rings[i];
      r.baseOpacity = isLightMode
        ? Math.max(0.14, 0.36 - r.index * 0.02)
        : Math.max(0.2, 0.56 - r.index * 0.032);
    }
  }

  function updateGeometry(timeSec) {
    for (let r = 0; r < rings.length; r++) {
      const entry = rings[r];
      const attr = entry.geometry.getAttribute('position');
      const arr = attr.array;
      const amp = 0.09 + smoothEnergy * 0.16;

      for (let s = 0; s <= ringSegments; s++) {
        const theta = (s / ringSegments) * Math.PI * 2;
        const harmonic =
          Math.sin(theta * entry.harmonicOrder + timeSec * 0.9 + entry.phaseOffset) * amp +
          Math.cos(theta * 2 - timeSec * 0.48) * (amp * 0.45);
        const rad = entry.baseRadius + harmonic;
        const idx = s * 3;
        arr[idx] = Math.cos(theta) * rad;
        arr[idx + 1] = Math.sin(theta) * rad;
        arr[idx + 2] = Math.sin(theta * 3 + timeSec * 0.65 + entry.phaseOffset) * (0.16 + smoothEnergy * 0.2);
      }
      attr.needsUpdate = true;
    }

    const nAttr = nodeGeo.getAttribute('position');
    const nArr = nAttr.array;
    for (let i = 0; i < nodeCount; i++) {
      const seed = nodeSeeds[i];
      const a = seed.angle + timeSec * seed.speed;
      const r = seed.radius + Math.sin(a * 3 + timeSec * 0.7) * 0.16;
      const idx = i * 3;
      nArr[idx] = Math.cos(a) * r;
      nArr[idx + 1] = Math.sin(a) * r;
      nArr[idx + 2] = seed.zSpread + Math.cos(a * 2 - timeSec * 0.4) * 0.14;
    }
    nAttr.needsUpdate = true;

    const lAttr = lowerWaveGeo.getAttribute('position');
    const lArr = lAttr.array;
    const uAttr = upperWaveGeo.getAttribute('position');
    const uArr = uAttr.array;
    for (let p = 0; p < wavePoints; p++) {
      const norm = p / (wavePoints - 1);
      const x = (norm - 0.5) * 21;
      const envelope = Math.sin(norm * Math.PI);
      const y =
        Math.sin(norm * 14 - timeSec * 1.18) * (0.3 + smoothEnergy * 0.36) * envelope +
        Math.cos(norm * 6 + timeSec * 0.52) * 0.1 * envelope;
      const uy =
        Math.cos(norm * 10 + timeSec * 0.85) * (0.24 + smoothEnergy * 0.28) * envelope;
      const idx = p * 3;
      lArr[idx] = x;
      lArr[idx + 1] = y;
      lArr[idx + 2] = 0;
      uArr[idx] = x;
      uArr[idx + 1] = uy;
      uArr[idx + 2] = 0;
    }
    lAttr.needsUpdate = true;
    uAttr.needsUpdate = true;
  }

  function handleResize() {
    const w = window.innerWidth;
    const h = window.innerHeight;
    renderer.setSize(w, h, false);
    camera.aspect = w / h;
    camera.updateProjectionMatrix();
    rootGroup.position.x = w < 900 ? -0.25 : -1.55;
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
    smoothPointerX += (pointerX - smoothPointerX) * 0.045;
    smoothPointerY += (pointerY - smoothPointerY) * 0.045;
    smoothScroll += (scrollProgress - smoothScroll) * 0.06;
    smoothEnergy += (energyTarget - smoothEnergy) * 0.05;

    currentColor.lerp(targetColor, 0.055);
    currentSecondary.lerp(secondaryColor, 0.055);

    for (let i = 0; i < rings.length; i++) {
      const r = rings[i];
      r.material.color.copy(r.isAccentRing ? currentColor : currentSecondary);
      r.material.opacity += (r.baseOpacity - r.material.opacity) * 0.08;
    }
    lowerWaveMat.color.copy(currentColor);
    lowerWaveMat.opacity += ((isLightMode ? 0.3 : 0.45) - lowerWaveMat.opacity) * 0.08;
    upperWaveMat.color.copy(currentSecondary);
    upperWaveMat.opacity += ((isLightMode ? 0.24 : 0.38) - upperWaveMat.opacity) * 0.08;
    nodeMat.color.copy(currentColor);
    nodeMat.opacity += ((isLightMode ? 0.42 : 0.6) - nodeMat.opacity) * 0.08;

    updateGeometry(t);

    rootGroup.rotation.y = smoothPointerX * 0.16 + smoothScroll * 0.4;
    rootGroup.rotation.z = smoothPointerY * 0.07 + smoothScroll * 0.2;
    camera.position.x = smoothPointerX * 0.45;
    camera.position.y = 1.5 - smoothScroll * 0.9 - smoothPointerY * 0.25;
    camera.lookAt(0, -0.15 - smoothScroll * 0.3, 0);

    renderer.render(scene, camera);

    if (prefersReducedMotion) {
      cancelAnimationFrame(rafId);
    }
  }

  renderFrame();

  return {
    setMood(hexPrimary, hexSecondary, energy = 0.45) {
      if (hexPrimary) moodHexPrimary = hexPrimary;
      if (hexSecondary) moodHexSecondary = hexSecondary;
      energyTarget = Math.min(1, Math.max(0.15, energy));
      updatePaletteTargets();
      if (prefersReducedMotion) {
        currentColor.copy(targetColor);
        currentSecondary.copy(secondaryColor);
        updateGeometry(0.5);
        renderer.render(scene, camera);
      }
    },
    setTheme(theme) {
      isLightMode = theme === 'light';
      updatePaletteTargets();
      if (prefersReducedMotion) {
        currentColor.copy(targetColor);
        currentSecondary.copy(secondaryColor);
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
