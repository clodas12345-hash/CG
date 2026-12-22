import L from 'leaflet';
import 'leaflet/dist/leaflet.css';
import {
  CheckCircle2,
  ChevronDown,
  ChevronUp,
  Clock,
  Crosshair,
  Hexagon,
  MapPin,
  Maximize2,
  Minimize2,
  Pencil,
  Search,
  ShieldCheck,
  Trash2,
  Undo2,
  ZoomIn,
} from 'lucide-react';
import type React from 'react';
import { useEffect, useMemo, useRef, useState } from 'react';
import type { AutoAcceptConfig, AutoAcceptRegionMode, HexGridMode, HexTierId } from '../types/ride';
import { ConfirmActionModal } from './ConfirmActionModal';
import {
  applyBrushToPreferredKeys,
  applySpRegionPresetsBatch,
  axialToLatLng,
  buildHexVertices,
  fillPolygonPreferredHexKeys,
  getTierDef,
  healAndJoinPreferredHexKeys,
  HEX_TIERS_FINE_TO_COARSE,
  idealZoomForTier,
  isSpRegionSelected,
  latLngToAxial,
  makeHexKey,
  minZoomForTier,
  parseHexKey,
  resolveActiveTier,
  SP_CENTER_LAT,
  SP_CENTER_LNG,
  SP_NEIGHBORHOODS,
  SP_REGION_PRESETS,
  SP_ZONE_CATEGORIES,
  spacingForMode,
  summarizePreferredKeys,
  tierIndexFineToCoarse,
  toggleSpRegionPreset,
} from '../utils/spHexGrid';
import type { SpZoneCategory } from '../utils/spHexGrid';

interface SpPreferredHexMapProps {
  config: AutoAcceptConfig;
  onChange: (next: AutoAcceptConfig) => void;
}

const REGION_MODES: Array<{ id: AutoAcceptRegionMode; label: string }> = [
  { id: 'either', label: 'Dentro OU indo p/ região' },
  { id: 'origin', label: 'Só embarque na região' },
  { id: 'dest', label: 'Só destino p/ região' },
  { id: 'both', label: 'Embarque E destino' },
];

const SCALE_BUTTONS: Array<{ mode: HexGridMode; label: string }> = [
  { mode: 'auto', label: 'Auto (Zoom)' },
  { mode: 'e', label: 'Macro 6 km' },
  { mode: 'z', label: 'Bairro 500 m' },
  { mode: 'a', label: 'Micro 500 m²' },
];

function isHexNearBounds(
  bounds: L.LatLngBounds,
  cLat: number,
  cLng: number,
  tier: HexTierId
): boolean {
  const padMeters = spacingForMode(tier) * 0.75;
  const padLat = padMeters / 111320.0;
  const padLng = padMeters / (111320.0 * Math.max(0.1, Math.cos((SP_CENTER_LAT * Math.PI) / 180)));
  return (
    cLat >= bounds.getSouth() - padLat &&
    cLat <= bounds.getNorth() + padLat &&
    cLng >= bounds.getWest() - padLng &&
    cLng <= bounds.getEast() + padLng
  );
}

function parseHHMMToMinutes(hhmm: string, fallbackMin: number): number {
  const parts = hhmm.split(':');
  if (parts.length !== 2) return fallbackMin;
  const h = Number(parts[0]);
  const m = Number(parts[1]);
  if (!Number.isInteger(h) || !Number.isInteger(m) || h < 0 || h > 23 || m < 0 || m > 59) {
    return fallbackMin;
  }
  return h * 60 + m;
}

function isWithinAutoAcceptSchedule(
  startHHMM: string,
  endHHMM: string,
  now = new Date()
): boolean {
  const startMin = parseHHMMToMinutes(startHHMM, 18 * 60);
  const endMin = parseHHMMToMinutes(endHHMM, 22 * 60);
  const nowMin = now.getHours() * 60 + now.getMinutes();
  if (startMin <= endMin) {
    return nowMin >= startMin && nowMin <= endMin;
  }
  return nowMin >= startMin || nowMin <= endMin;
}

interface DrawPt {
  x: number;
  y: number;
  lat: number;
  lng: number;
}

interface SegInter {
  x: number;
  y: number;
  lat: number;
  lng: number;
  tA: number;
  tB: number;
}

interface JunctionStop {
  pos: number;
  nodeId: number;
  pt: DrawPt;
}

interface PolyEdge {
  id: number;
  u: number;
  v: number;
  pts: DrawPt[];
}

function segmentIntersect(a1: DrawPt, a2: DrawPt, b1: DrawPt, b2: DrawPt): SegInter | null {
  const dax = a2.x - a1.x;
  const day = a2.y - a1.y;
  const dbx = b2.x - b1.x;
  const dby = b2.y - b1.y;
  const den = dax * dby - day * dbx;
  if (Math.abs(den) < 1e-4) return null;
  const dx = b1.x - a1.x;
  const dy = b1.y - a1.y;
  const tA = (dx * dby - dy * dbx) / den;
  const tB = (dx * day - dy * dax) / den;
  if (tA >= 0 && tA <= 1 && tB >= 0 && tB <= 1) {
    return {
      x: a1.x + dax * tA,
      y: a1.y + day * tA,
      lat: a1.lat + (a2.lat - a1.lat) * tA,
      lng: a1.lng + (a2.lng - a1.lng) * tA,
      tA,
      tB,
    };
  }
  return null;
}

function projectPointOnSeg(p: DrawPt, a: DrawPt, b: DrawPt): { t: number; proj: DrawPt } {
  const dx = b.x - a.x;
  const dy = b.y - a.y;
  const lenSq = dx * dx + dy * dy;
  const rawT = lenSq < 1e-4 ? 0 : ((p.x - a.x) * dx + (p.y - a.y) * dy) / lenSq;
  const t = Math.max(0, Math.min(1, rawT));
  return {
    t,
    proj: {
      x: a.x + dx * t,
      y: a.y + dy * t,
      lat: a.lat + (b.lat - a.lat) * t,
      lng: a.lng + (b.lng - a.lng) * t,
    },
  };
}

function polygonAreaPx(pts: DrawPt[]): number {
  if (pts.length < 3) return 0;
  let sum = 0;
  let j = pts.length - 1;
  for (let i = 0; i < pts.length; i++) {
    sum += (pts[j].x + pts[i].x) * (pts[j].y - pts[i].y);
    j = i;
  }
  return Math.abs(sum) * 0.5;
}

function detectClosedPolygonLatLng(
  rawStrokes: Array<Array<[number, number]>>,
  map: L.Map,
  allowWideSnap: boolean
): Array<[number, number]> | null {
  if (rawStrokes.length === 0) return null;
  const minAreaPx = 220;
  const strokes: DrawPt[][] = [];

  for (const rs of rawStrokes) {
    const pts: DrawPt[] = [];
    for (const [lat, lng] of rs) {
      const p = map.latLngToContainerPoint([lat, lng]);
      if (
        pts.length === 0 ||
        Math.hypot(p.x - pts[pts.length - 1].x, p.y - pts[pts.length - 1].y) >= 2.5
      ) {
        pts.push({ x: p.x, y: p.y, lat, lng });
      }
    }
    if (pts.length >= 2) strokes.push(pts);
  }
  if (strokes.length === 0) return null;

  // 1) Fechamento em um único traço (auto-interseção ou encontro início↔fim)
  for (let sIdx = strokes.length - 1; sIdx >= 0; sIdx--) {
    const pts = strokes[sIdx];
    if (pts.length < 4) continue;
    for (let i = 0; i < pts.length - 3; i++) {
      for (let j = i + 2; j < pts.length - 1; j++) {
        const inter = segmentIntersect(pts[i], pts[i + 1], pts[j], pts[j + 1]);
        if (!inter) continue;
        const loop: DrawPt[] = [
          { x: inter.x, y: inter.y, lat: inter.lat, lng: inter.lng },
        ];
        for (let k = i + 1; k <= j; k++) loop.push(pts[k]);
        if (loop.length >= 4 && polygonAreaPx(loop) >= minAreaPx) {
          return loop.map((pt) => [pt.lat, pt.lng]);
        }
      }
    }
    let totalLen = 0;
    for (let i = 0; i < pts.length - 1; i++) {
      totalLen += Math.hypot(pts[i + 1].x - pts[i].x, pts[i + 1].y - pts[i].y);
    }
    const snapCloseDist = allowWideSnap ? 34 : 20;
    if (pts.length >= 5 && totalLen >= 56) {
      const endDist = Math.hypot(
        pts[pts.length - 1].x - pts[0].x,
        pts[pts.length - 1].y - pts[0].y
      );
      if (endDist <= snapCloseDist && polygonAreaPx(pts) >= minAreaPx) {
        return pts.map((pt) => [pt.lat, pt.lng]);
      }
    }
  }

  // 2) Encontro entre múltiplos traços (cruzamentos e/ou junções de pontas formando polígono)
  if (strokes.length < 2) return null;
  const stopsPerStroke: JunctionStop[][] = strokes.map(() => []);
  let nextNodeId = 0;

  const findNearbyStopNode = (
    sIdx: number,
    x: number,
    y: number,
    maxDist: number
  ): number | null => {
    for (const st of stopsPerStroke[sIdx]) {
      if (Math.hypot(st.pt.x - x, st.pt.y - y) <= maxDist) return st.nodeId;
    }
    return null;
  };

  // A) Cruzamentos geométricos entre traços
  const clusterDist = 14;
  for (let a = 0; a < strokes.length - 1; a++) {
    const pa = strokes[a];
    for (let b = a + 1; b < strokes.length; b++) {
      const pb = strokes[b];
      for (let i = 0; i < pa.length - 1; i++) {
        for (let j = 0; j < pb.length - 1; j++) {
          const inter = segmentIntersect(pa[i], pa[i + 1], pb[j], pb[j + 1]);
          if (!inter) continue;
          const existing =
            findNearbyStopNode(a, inter.x, inter.y, clusterDist) ??
            findNearbyStopNode(b, inter.x, inter.y, clusterDist);
          const nid = existing ?? nextNodeId++;
          const hitPt: DrawPt = {
            x: inter.x,
            y: inter.y,
            lat: inter.lat,
            lng: inter.lng,
          };
          stopsPerStroke[a].push({ pos: i + inter.tA, nodeId: nid, pt: hitPt });
          stopsPerStroke[b].push({ pos: j + inter.tB, nodeId: nid, pt: hitPt });
        }
      }
    }
  }

  // B) Encaixe de pontas (endpoint ↔ endpoint ou endpoint ↔ segmento de outro traço)
  const snapEndDist = allowWideSnap ? 32 : 20;
  const snapSegDist = allowWideSnap ? 26 : 16;
  for (let s = 0; s < strokes.length; s++) {
    const ps = strokes[s];
    const ends: Array<{ endPos: number; endPt: DrawPt }> = [
      { endPos: 0, endPt: ps[0] },
      { endPos: ps.length - 1, endPt: ps[ps.length - 1] },
    ];
    for (const { endPos, endPt } of ends) {
      let bestOther = -1;
      let bestPos = 0;
      let bestDist = Number.POSITIVE_INFINITY;
      let bestSnapPt = endPt;

      for (let o = 0; o < strokes.length; o++) {
        if (o === s) continue;
        const po = strokes[o];
        const dStart = Math.hypot(endPt.x - po[0].x, endPt.y - po[0].y);
        if (dStart <= snapEndDist && dStart < bestDist) {
          bestDist = dStart;
          bestOther = o;
          bestPos = 0;
          bestSnapPt = po[0];
        }
        const poLast = po[po.length - 1];
        const dEnd = Math.hypot(endPt.x - poLast.x, endPt.y - poLast.y);
        if (dEnd <= snapEndDist && dEnd < bestDist) {
          bestDist = dEnd;
          bestOther = o;
          bestPos = po.length - 1;
          bestSnapPt = poLast;
        }
        for (let k = 0; k < po.length - 1; k++) {
          const { t, proj } = projectPointOnSeg(endPt, po[k], po[k + 1]);
          const dSeg = Math.hypot(endPt.x - proj.x, endPt.y - proj.y);
          if (dSeg <= snapSegDist && dSeg < bestDist) {
            bestDist = dSeg;
            bestOther = o;
            bestPos = k + t;
            bestSnapPt = proj;
          }
        }
      }

      if (bestOther >= 0) {
        const existingNode =
          findNearbyStopNode(s, endPt.x, endPt.y, 16) ??
          findNearbyStopNode(bestOther, bestSnapPt.x, bestSnapPt.y, 16);
        const nid = existingNode ?? nextNodeId++;
        stopsPerStroke[s].push({ pos: endPos, nodeId: nid, pt: bestSnapPt });
        stopsPerStroke[bestOther].push({ pos: bestPos, nodeId: nid, pt: bestSnapPt });
      }
    }
  }

  // C) Arestas entre paradas e busca de menor ciclo simples
  const edges: PolyEdge[] = [];
  let nextEdgeId = 0;
  for (let s = 0; s < strokes.length; s++) {
    const stops = [...stopsPerStroke[s]].sort((a, b) => a.pos - b.pos);
    if (stops.length < 2) continue;
    const ps = strokes[s];
    for (let k = 0; k < stops.length - 1; k++) {
      const a = stops[k];
      const b = stops[k + 1];
      if (b.pos - a.pos < 0.05) continue;
      const segPts: DrawPt[] = [a.pt];
      const firstIdx = Math.floor(a.pos) + 1;
      const lastIdx = Math.ceil(b.pos) - 1;
      for (let idx = firstIdx; idx <= lastIdx; idx++) {
        if (idx >= 0 && idx < ps.length) segPts.push(ps[idx]);
      }
      segPts.push(b.pt);

      if (a.nodeId === b.nodeId) {
        if (segPts.length >= 4 && polygonAreaPx(segPts) >= minAreaPx) {
          return segPts.map((pt) => [pt.lat, pt.lng]);
        }
        continue;
      }
      edges.push({ id: nextEdgeId++, u: a.nodeId, v: b.nodeId, pts: segPts });
    }
  }

  if (edges.length < 2) return null;
  const adj = new Map<number, PolyEdge[]>();
  for (const e of edges) {
    const listU = adj.get(e.u) ?? [];
    listU.push(e);
    adj.set(e.u, listU);
    const listV = adj.get(e.v) ?? [];
    listV.push(e);
    adj.set(e.v, listV);
  }

  for (let eIdx = edges.length - 1; eIdx >= 0; eIdx--) {
    const startEdge = edges[eIdx];
    const queue: number[] = [startEdge.v];
    const parentNode = new Map<number, number>();
    const parentEdge = new Map<number, PolyEdge>();
    const visited = new Set<number>([startEdge.v]);
    let head = 0;
    let reachedU = false;

    while (head < queue.length && !reachedU) {
      const cur = queue[head++];
      for (const nbEdge of adj.get(cur) ?? []) {
        if (nbEdge.id === startEdge.id) continue;
        const nextNode = nbEdge.u === cur ? nbEdge.v : nbEdge.u;
        if (!visited.has(nextNode)) {
          visited.add(nextNode);
          parentNode.set(nextNode, cur);
          parentEdge.set(nextNode, nbEdge);
          if (nextNode === startEdge.u) {
            reachedU = true;
            break;
          }
          queue.push(nextNode);
        }
      }
    }

    if (reachedU) {
      const chainNodes: number[] = [];
      const chainEdges: PolyEdge[] = [];
      let walk = startEdge.u;
      while (walk !== startEdge.v) {
        const pEdge = parentEdge.get(walk);
        const pNode = parentNode.get(walk);
        if (!pEdge || pNode === undefined) break;
        chainNodes.push(walk);
        chainEdges.push(pEdge);
        walk = pNode;
      }
      const polygon: DrawPt[] = [...startEdge.pts];
      for (let i = chainEdges.length - 1; i >= 0; i--) {
        const ce = chainEdges[i];
        const targetNode = chainNodes[i];
        const forward = ce.v === targetNode;
        const directed = forward ? ce.pts : [...ce.pts].reverse();
        for (let pIdx = 1; pIdx < directed.length; pIdx++) {
          polygon.push(directed[pIdx]);
        }
      }
      if (polygon.length >= 4 && polygonAreaPx(polygon) >= minAreaPx) {
        return polygon.map((pt) => [pt.lat, pt.lng]);
      }
    }
  }
  return null;
}

export function SpPreferredHexMap({ config, onChange }: SpPreferredHexMapProps) {
  const containerRef = useRef<HTMLDivElement | null>(null);
  const mapRef = useRef<L.Map | null>(null);
  const gridLayerRef = useRef<L.LayerGroup | null>(null);
  const selectedLayerRef = useRef<L.LayerGroup | null>(null);
  const configRef = useRef(config);
  configRef.current = config;

  const [brushRadius, setBrushRadius] = useState<number>(0);
  const brushRef = useRef(brushRadius);
  brushRef.current = brushRadius;

  const [currentZoom, setCurrentZoom] = useState<number>(11);
  const [paintMode, setPaintMode] = useState<'add' | 'remove'>('add');
  const paintModeRef = useRef(paintMode);
  paintModeRef.current = paintMode;

  const [showAppPicker, setShowAppPicker] = useState(false);
  const [draftApps, setDraftApps] = useState(config.apps);
  const [zoneFilter, setZoneFilter] = useState<'Todas' | SpZoneCategory>('Todas');
  const [regionQuery, setRegionQuery] = useState('');
  const [isRegionsExpanded, setIsRegionsExpanded] = useState(false);
  const [isFullscreen, setIsFullscreen] = useState(false);
  const [savedNotice, setSavedNotice] = useState<string | null>(null);
  const [confirmClearMode, setConfirmClearMode] = useState<'all' | 'visible' | null>(null);

  const [pencilMode, setPencilMode] = useState(false);
  const pencilModeRef = useRef(false);
  pencilModeRef.current = pencilMode;

  const [pendingStrokes, setPendingStrokes] = useState<Array<Array<[number, number]>>>([]);
  const pendingStrokesRef = useRef<Array<Array<[number, number]>>>([]);
  const [activeStroke, setActiveStroke] = useState<Array<[number, number]>>([]);
  const activeStrokeRef = useRef<Array<[number, number]>>([]);
  const [previewPolyLatLng, setPreviewPolyLatLng] = useState<Array<[number, number]> | null>(null);
  const [undoStack, setUndoStack] = useState<string[][]>([]);
  const isDrawingRef = useRef(false);
  const lastDrawPxRef = useRef<{ x: number; y: number }>({ x: 0, y: 0 });
  const [, setMapViewTick] = useState(0);
  const [nowTick, setNowTick] = useState(() => Date.now());

  useEffect(() => {
    const id = window.setInterval(() => setNowTick(Date.now()), 30000);
    return () => window.clearInterval(id);
  }, []);

  const scheduleActiveNow = useMemo(() => {
    if (!config.scheduleEnabled) return false;
    return isWithinAutoAcceptSchedule(config.scheduleStart, config.scheduleEnd, new Date(nowTick));
  }, [config.scheduleEnabled, config.scheduleStart, config.scheduleEnd, nowTick]);

  const activeTier = useMemo(
    () => resolveActiveTier(config.gridMode, currentZoom),
    [config.gridMode, currentZoom]
  );
  const activeTierDef = useMemo(() => getTierDef(activeTier), [activeTier]);
  const summary = useMemo(
    () => summarizePreferredKeys(config.preferredHexKeys),
    [config.preferredHexKeys]
  );

  const filteredRegions = useMemo(() => {
    const norm = (v: string) =>
      v
        .trim()
        .toLowerCase()
        .normalize('NFD')
        .replace(/[\u0300-\u036f]/g, '');
    const q = norm(regionQuery);
    return SP_REGION_PRESETS.filter((preset) => {
      const zoneOk = zoneFilter === 'Todas' || preset.zone === zoneFilter;
      const queryOk = !q || norm(preset.name).includes(q) || norm(preset.zone).includes(q);
      return zoneOk && queryOk;
    });
  }, [zoneFilter, regionQuery]);

  const activePresets = useMemo(
    () =>
      SP_REGION_PRESETS.filter((preset) =>
        isSpRegionSelected(preset, config.preferredHexKeys)
      ),
    [config.preferredHexKeys]
  );
  const activePresetCount = activePresets.length;

  const pushUndoSnapshot = (snapshotKeys: string[]) => {
    setUndoStack((prev) => [...prev.slice(-29), [...snapshotKeys]]);
  };

  const handleUndo = () => {
    if (activeStrokeRef.current.length > 0) {
      activeStrokeRef.current = [];
      isDrawingRef.current = false;
      setActiveStroke([]);
      setPreviewPolyLatLng(null);
      return;
    }
    if (pendingStrokesRef.current.length > 0) {
      const nextPending = pendingStrokesRef.current.slice(0, -1);
      pendingStrokesRef.current = nextPending;
      setPendingStrokes(nextPending);
      setPreviewPolyLatLng(null);
      return;
    }
    if (undoStack.length > 0) {
      const previous = undoStack[undoStack.length - 1];
      setUndoStack((prev) => prev.slice(0, -1));
      onChange({ ...configRef.current, preferredHexKeys: previous });
    }
  };

  const canUndo =
    activeStroke.length > 0 || pendingStrokes.length > 0 || undoStack.length > 0;

  const applyHexClick = (lat: number, lng: number) => {
    if (pencilModeRef.current) return;
    const map = mapRef.current;
    const cur = configRef.current;
    const zoom = map ? map.getZoom() : 11;
    const tier = resolveActiveTier(cur.gridMode, zoom);
    const { q, r } = latLngToAxial(lat, lng, tier);
    pushUndoSnapshot(cur.preferredHexKeys);
    const nextKeys = applyBrushToPreferredKeys(
      cur.preferredHexKeys,
      tier,
      q,
      r,
      brushRef.current,
      paintModeRef.current
    );
    onChange({
      ...cur,
      preferredHexKeys: nextKeys,
    });
  };

  const renderOverlays = () => {
    const map = mapRef.current;
    const gridLayer = gridLayerRef.current;
    const selectedLayer = selectedLayerRef.current;
    if (!map || !gridLayer || !selectedLayer) return;

    gridLayer.clearLayers();
    selectedLayer.clearLayers();

    const cur = configRef.current;
    const zoom = map.getZoom();
    setCurrentZoom(zoom);
    const tier = resolveActiveTier(cur.gridMode, zoom);
    const activeIdx = tierIndexFineToCoarse(tier);
    const bounds = map.getBounds();
    const selSet = new Set(cur.preferredHexKeys);

    // 1) Renderiza hexágonos selecionados de TODAS as escalas (macros por baixo, micros e recortes por cima)
    const parsedVisible: Array<{
      tier: HexTierId;
      q: number;
      r: number;
      excluded: boolean;
      cLat: number;
      cLng: number;
      order: number;
    }> = [];

    for (const rawKey of cur.preferredHexKeys) {
      const parsed = parseHexKey(rawKey);
      if (!parsed) continue;
      const [cLat, cLng] = axialToLatLng(parsed.q, parsed.r, parsed.tier);
      if (!isHexNearBounds(bounds, cLat, cLng, parsed.tier)) continue;
      // Mais amplos (maior índice) primeiro; todos ativos em verde
      const tIdx = tierIndexFineToCoarse(parsed.tier);
      parsedVisible.push({
        tier: parsed.tier,
        q: parsed.q,
        r: parsed.r,
        excluded: false,
        cLat,
        cLng,
        order: -tIdx * 2,
      });
    }

    parsedVisible.sort((a, b) => a.order - b.order);

    let drawnSelected = 0;
    for (const item of parsedVisible) {
      if (drawnSelected >= 480) break;
      const itemIdx = tierIndexFineToCoarse(item.tier);
      const isCoarserThanView = itemIdx > activeIdx;
      const isSameScale = item.tier === tier;
      const showPoly = zoom >= minZoomForTier(item.tier) || isCoarserThanView;

      if (showPoly) {
        L.polygon(buildHexVertices(item.cLat, item.cLng, item.tier), {
          color: isSameScale ? '#047857' : '#059669',
          weight: isSameScale ? 1.8 : isCoarserThanView ? 1.4 : 1.1,
          opacity: isCoarserThanView ? 0.72 : 0.92,
          fillColor: isCoarserThanView ? '#34D399' : '#10B981',
          fillOpacity: isSameScale ? 0.42 : isCoarserThanView ? 0.2 : 0.38,
          interactive: false,
        }).addTo(selectedLayer);
        drawnSelected++;
      } else {
        L.circleMarker([item.cLat, item.cLng], {
          radius: 5,
          color: '#065F46',
          weight: 1.2,
          fillColor: '#10B981',
          fillOpacity: 0.82,
          interactive: false,
        }).addTo(selectedLayer);
        drawnSelected++;
      }
    }

    // 2) Grade vazia do nível ativo (adaptativa ao zoom no modo Auto!)
    const minGridZ = minZoomForTier(tier);
    if (zoom < minGridZ) return;

    const nw = latLngToAxial(bounds.getNorth(), bounds.getWest(), tier);
    const se = latLngToAxial(bounds.getSouth(), bounds.getEast(), tier);
    const ne = latLngToAxial(bounds.getNorth(), bounds.getEast(), tier);
    const sw = latLngToAxial(bounds.getSouth(), bounds.getWest(), tier);

    const minQ = Math.min(nw.q, se.q, ne.q, sw.q) - 1;
    const maxQ = Math.max(nw.q, se.q, ne.q, sw.q) + 1;
    const minR = Math.min(nw.r, se.r, ne.r, sw.r) - 1;
    const maxR = Math.max(nw.r, se.r, ne.r, sw.r) + 1;

    const maxCells = 380;
    let count = 0;
    for (let r = minR; r <= maxR && count < maxCells; r++) {
      for (let q = minQ; q <= maxQ && count < maxCells; q++) {
        const [cLat, cLng] = axialToLatLng(q, r, tier);
        if (!isHexNearBounds(bounds, cLat, cLng, tier)) continue;
        const key = makeHexKey(tier, q, r);
        if (selSet.has(key) || selSet.has(`!${key}`)) continue;

        L.polygon(buildHexVertices(cLat, cLng, tier), {
          color: '#334155',
          weight: tier === 'e' || tier === 'd' ? 1.0 : 0.75,
          opacity: 0.36,
          fillColor: '#94A3B8',
          fillOpacity: 0.03,
          interactive: false,
        }).addTo(gridLayer);
        count++;
      }
    }
  };

  useEffect(() => {
    if (!containerRef.current || mapRef.current) return;

    const map = L.map(containerRef.current, {
      center: [SP_CENTER_LAT, SP_CENTER_LNG],
      zoom: 11,
      minZoom: 8.5,
      maxZoom: 19,
      zoomSnap: 0.5,
      zoomControl: true,
    });

    L.tileLayer('https://mt{s}.google.com/vt/lyrs=m&hl=pt-BR&x={x}&y={y}&z={z}', {
      attribution: '© Google Maps',
      subdomains: ['0', '1', '2', '3'],
      maxZoom: 20,
    }).addTo(map);

    gridLayerRef.current = L.layerGroup().addTo(map);
    selectedLayerRef.current = L.layerGroup().addTo(map);
    mapRef.current = map;

    map.on('click', (e: L.LeafletMouseEvent) => {
      applyHexClick(e.latlng.lat, e.latlng.lng);
    });
    map.on('move zoom moveend zoomend', () => {
      setMapViewTick((t) => t + 1);
      renderOverlays();
    });

    setTimeout(() => {
      map.invalidateSize();
      renderOverlays();
    }, 80);

    return () => {
      map.remove();
      mapRef.current = null;
      gridLayerRef.current = null;
      selectedLayerRef.current = null;
    };
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, []);

  useEffect(() => {
    const map = mapRef.current;
    if (!map) return;
    if (pencilMode) {
      map.dragging.disable();
      map.doubleClickZoom.disable();
    } else {
      map.dragging.enable();
      map.doubleClickZoom.enable();
    }
  }, [pencilMode]);

  useEffect(() => {
    renderOverlays();
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [config.gridMode, config.preferredHexKeys]);

  useEffect(() => {
    const timer = window.setTimeout(() => {
      mapRef.current?.invalidateSize();
      setMapViewTick((t) => t + 1);
      renderOverlays();
    }, 90);
    return () => window.clearTimeout(timer);
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [isFullscreen]);

  const handleDrawPointerDown = (e: React.PointerEvent<SVGSVGElement>) => {
    if (!pencilMode || !mapRef.current) return;
    e.preventDefault();
    e.stopPropagation();
    const rect = e.currentTarget.getBoundingClientRect();
    const x = e.clientX - rect.left;
    const y = e.clientY - rect.top;
    try {
      e.currentTarget.setPointerCapture(e.pointerId);
    } catch {
      // ignore capture error
    }
    const ll = mapRef.current.containerPointToLatLng([x, y]);
    const initial: Array<[number, number]> = [[ll.lat, ll.lng]];
    activeStrokeRef.current = initial;
    setActiveStroke(initial);
    isDrawingRef.current = true;
    lastDrawPxRef.current = { x, y };
    setPreviewPolyLatLng(null);
  };

  const handleDrawPointerMove = (e: React.PointerEvent<SVGSVGElement>) => {
    if (!pencilMode || !isDrawingRef.current || !mapRef.current) return;
    e.preventDefault();
    const rect = e.currentTarget.getBoundingClientRect();
    const x = e.clientX - rect.left;
    const y = e.clientY - rect.top;
    if (Math.hypot(x - lastDrawPxRef.current.x, y - lastDrawPxRef.current.y) < 5) {
      return;
    }
    const ll = mapRef.current.containerPointToLatLng([x, y]);
    const nextActive: Array<[number, number]> = [...activeStrokeRef.current, [ll.lat, ll.lng]];
    activeStrokeRef.current = nextActive;
    setActiveStroke(nextActive);
    lastDrawPxRef.current = { x, y };

    const all =
      nextActive.length >= 2
        ? [...pendingStrokesRef.current, nextActive]
        : pendingStrokesRef.current;
    setPreviewPolyLatLng(detectClosedPolygonLatLng(all, mapRef.current, false));
  };

  const handleDrawPointerUp = (e: React.PointerEvent<SVGSVGElement>) => {
    if (!isDrawingRef.current || !mapRef.current) return;
    e.preventDefault();
    isDrawingRef.current = false;
    try {
      e.currentTarget.releasePointerCapture(e.pointerId);
    } catch {
      // ignore
    }
    const map = mapRef.current;
    const rect = e.currentTarget.getBoundingClientRect();
    const x = e.clientX - rect.left;
    const y = e.clientY - rect.top;
    let finalActive = activeStrokeRef.current;
    if (
      finalActive.length === 0 ||
      Math.hypot(x - lastDrawPxRef.current.x, y - lastDrawPxRef.current.y) >= 2
    ) {
      const ll = map.containerPointToLatLng([x, y]);
      finalActive = [...finalActive, [ll.lat, ll.lng]];
    }

    const nextPending =
      finalActive.length >= 2
        ? [...pendingStrokesRef.current, finalActive]
        : pendingStrokesRef.current;

    activeStrokeRef.current = [];
    setActiveStroke([]);

    const closed = detectClosedPolygonLatLng(nextPending, map, true);
    if (closed && closed.length >= 3) {
      const cur = configRef.current;
      const tier = resolveActiveTier(cur.gridMode, map.getZoom());
      pushUndoSnapshot(cur.preferredHexKeys);
      const nextKeys = fillPolygonPreferredHexKeys(cur.preferredHexKeys, tier, closed);
      pendingStrokesRef.current = [];
      setPendingStrokes([]);
      setPreviewPolyLatLng(null);
      onChange({ ...cur, preferredHexKeys: nextKeys });
      setSavedNotice('Área desenhada salva automaticamente!');
      window.setTimeout(() => setSavedNotice(null), 3000);
    } else {
      pendingStrokesRef.current = nextPending;
      setPendingStrokes(nextPending);
      setPreviewPolyLatLng(null);
    }
  };

  const handleSwitchMode = (mode: HexGridMode) => {
    onChange({ ...config, gridMode: mode });
    const map = mapRef.current;
    if (!map || mode === 'auto') return;
    map.setZoom(idealZoomForTier(mode), { animate: true });
  };

  const handleJumpNeighborhood = (lat: number, lng: number, preferredZoom?: number) => {
    const map = mapRef.current;
    if (!map) return;
    const targetZoom =
      config.gridMode === 'auto'
        ? preferredZoom ?? 12.5
        : idealZoomForTier(config.gridMode);
    map.setView([lat, lng], targetZoom, { animate: true });
  };

  const handleZoomToActiveTier = () => {
    const map = mapRef.current;
    if (!map) return;
    map.setZoom(idealZoomForTier(activeTier), { animate: true });
  };

  const needsZoomIn = config.gridMode !== 'auto' && currentZoom < minZoomForTier(activeTier);

  return (
    <div className="space-y-5">
      {/* Auto-Accept Criteria Panel (shown FIRST at the top without scrolling) */}
      <section className="rounded-2xl border border-slate-200 dark:border-slate-800 bg-white dark:bg-slate-900 p-4 sm:p-5 space-y-4">
        <div className="flex flex-wrap items-center justify-between gap-3">
          <div className="flex items-start gap-2.5">
            <div
              className={`w-9 h-9 rounded-xl flex items-center justify-center shrink-0 ${
                config.enabled
                  ? 'bg-emerald-500/20 text-emerald-500'
                  : 'bg-slate-100 dark:bg-slate-800 text-slate-500'
              }`}
            >
              <ShieldCheck className="w-5 h-5" />
            </div>
            <div>
              <h3 className="text-base font-semibold text-slate-900 dark:text-white">
                Aceite Automático Inteligente
              </h3>
              <p className="text-xs text-slate-500 dark:text-slate-400">
                No app Android, clica automaticamente em <strong>Aceitar</strong>, <strong>Tenho interesse</strong>, <strong>Confirmar</strong> ou botão equivalente nas corridas verdes dentro das metas e da região.
              </p>
            </div>
          </div>

          <button
            type="button"
            onClick={() => {
              if (config.enabled) {
                setShowAppPicker(false);
                onChange({ ...config, enabled: false });
              } else {
                setDraftApps(config.apps);
                setShowAppPicker(true);
              }
            }}
            className={`px-4 py-2 rounded-xl text-xs font-bold transition-colors ${
              config.enabled
                ? 'bg-emerald-600 hover:bg-emerald-500 text-white'
                : 'bg-slate-200 dark:bg-slate-800 text-slate-700 dark:text-slate-300 hover:bg-emerald-600 hover:text-white'
            }`}
          >
            {config.enabled ? 'Ativo ✓' : 'Ativar Aceite Auto'}
          </button>
        </div>

        {/* Seletor de aplicativos dentro do clique do Aceite Automático */}
        {showAppPicker && !config.enabled && (
          <div className="rounded-xl border border-emerald-500/60 bg-emerald-500/10 p-3.5 space-y-3">
            <div>
              <p className="text-xs font-bold text-emerald-900 dark:text-emerald-200">
                Em quais aplicativos aceitar automaticamente?
              </p>
              <p className="text-[11px] text-slate-600 dark:text-slate-300 mt-0.5">
                Escolha Uber, 99 e/ou InDrive antes de ativar o aceite automático com seus parâmetros.
              </p>
            </div>

            <div className="grid grid-cols-3 gap-2">
              {(['Uber', '99', 'InDrive'] as const).map((app) => {
                const active = draftApps[app];
                return (
                  <label
                    key={app}
                    className={`flex items-center justify-center gap-2 py-2 px-2 rounded-lg border text-xs font-bold cursor-pointer select-none transition-colors ${
                      active
                        ? 'border-emerald-500 bg-emerald-600 text-white shadow-sm'
                        : 'border-slate-300 dark:border-slate-700 bg-white dark:bg-slate-900 text-slate-600 dark:text-slate-400'
                    }`}
                  >
                    <input
                      type="checkbox"
                      checked={active}
                      onChange={() =>
                        setDraftApps((prev) => ({ ...prev, [app]: !prev[app] }))
                      }
                      className="w-4 h-4 rounded accent-emerald-700 cursor-pointer"
                    />
                    <span>{app}</span>
                  </label>
                );
              })}
            </div>

            <div className="flex items-center justify-end gap-2">
              <button
                type="button"
                onClick={() => setShowAppPicker(false)}
                className="px-3 py-1.5 rounded-lg border border-slate-300 dark:border-slate-700 text-xs font-medium text-slate-600 dark:text-slate-300"
              >
                Cancelar
              </button>
              <button
                type="button"
                disabled={!draftApps.Uber && !draftApps['99'] && !draftApps.InDrive}
                onClick={() => {
                  onChange({ ...config, enabled: true, apps: draftApps });
                  setShowAppPicker(false);
                }}
                className="px-3.5 py-1.5 rounded-lg bg-emerald-600 hover:bg-emerald-500 disabled:opacity-40 disabled:cursor-not-allowed text-xs font-bold text-white"
              >
                Confirmar e Ativar
              </button>
            </div>
          </div>
        )}

        {/* Caixas de seleção (checkboxes) visíveis para Uber, 99 e InDrive */}
        <div className="rounded-xl border border-slate-200 dark:border-slate-800 bg-slate-50 dark:bg-slate-950/60 p-3 space-y-2">
          <div className="flex flex-wrap items-center justify-between gap-2 text-xs">
            <span className="font-semibold text-slate-700 dark:text-slate-200">
              Marque os apps com aceite automático:
            </span>
            <span
              className={`font-mono text-[11px] font-semibold ${
                !config.apps.Uber && !config.apps['99'] && !config.apps.InDrive
                  ? 'text-amber-600 dark:text-amber-400'
                  : config.enabled
                    ? 'text-emerald-600 dark:text-emerald-400'
                    : 'text-slate-500 dark:text-slate-400'
              }`}
            >
              {(() => {
                const chosen = (['Uber', '99', 'InDrive'] as const).filter(
                  (a) => config.apps[a]
                );
                if (chosen.length === 0) return 'Nenhum app selecionado';
                return config.enabled
                  ? `Ativo: ${chosen.join(', ')}`
                  : `Pronto: ${chosen.join(', ')}`;
              })()}
            </span>
          </div>

          <div className="grid grid-cols-3 gap-2">
            {(['Uber', '99', 'InDrive'] as const).map((app) => {
              const active = config.apps[app];
              return (
                <label
                  key={app}
                  className={`flex items-center justify-center gap-2 py-2.5 px-2 rounded-lg border text-xs font-bold cursor-pointer select-none transition-colors ${
                    active
                      ? 'border-emerald-500 bg-emerald-500/15 text-emerald-700 dark:text-emerald-300'
                      : 'border-slate-300 dark:border-slate-700 bg-white dark:bg-slate-900 text-slate-500 dark:text-slate-400'
                  }`}
                >
                  <input
                    type="checkbox"
                    checked={active}
                    onChange={(e) =>
                      onChange({
                        ...config,
                        apps: { ...config.apps, [app]: e.target.checked },
                      })
                    }
                    className="w-4 h-4 rounded accent-emerald-600 cursor-pointer"
                  />
                  <span>{app}</span>
                </label>
              );
            })}
          </div>
        </div>

        <div className="grid grid-cols-2 sm:grid-cols-4 gap-3 text-xs">
          <label className="space-y-1">
            <span className="text-slate-600 dark:text-slate-400 font-medium">
              Mín. R$/km
            </span>
            <input
              type="number"
              step="0.1"
              min="0.5"
              value={config.minPerKm}
              onChange={(e) =>
                onChange({
                  ...config,
                  minPerKm: Math.max(0.5, Number(e.target.value) || 0.5),
                })
              }
              className="w-full rounded-lg border border-slate-300 dark:border-slate-700 bg-slate-50 dark:bg-slate-950 px-3 py-2 font-mono text-slate-900 dark:text-white"
            />
          </label>
          <label className="space-y-1">
            <span className="text-slate-600 dark:text-slate-400 font-medium">
              Mín. R$/hora
            </span>
            <input
              type="number"
              step="1"
              min="10"
              value={config.minPerHour}
              onChange={(e) =>
                onChange({
                  ...config,
                  minPerHour: Math.max(10, Number(e.target.value) || 10),
                })
              }
              className="w-full rounded-lg border border-slate-300 dark:border-slate-700 bg-slate-50 dark:bg-slate-950 px-3 py-2 font-mono text-slate-900 dark:text-white"
            />
          </label>
          <label className="space-y-1">
            <span className="text-slate-600 dark:text-slate-400 font-medium">
              Valor mín. (R$)
            </span>
            <input
              type="number"
              step="1"
              min="3"
              value={config.minFareBRL}
              onChange={(e) =>
                onChange({
                  ...config,
                  minFareBRL: Math.max(3, Number(e.target.value) || 3),
                })
              }
              className="w-full rounded-lg border border-slate-300 dark:border-slate-700 bg-slate-50 dark:bg-slate-950 px-3 py-2 font-mono text-slate-900 dark:text-white"
            />
          </label>
          <label className="space-y-1">
            <span className="text-slate-600 dark:text-slate-400 font-medium">
              Nota mín. (★)
            </span>
            <input
              type="number"
              step="0.05"
              min="3"
              max="5"
              value={config.minRating}
              onChange={(e) =>
                onChange({
                  ...config,
                  minRating: Math.min(5, Math.max(3, Number(e.target.value) || 3)),
                })
              }
              className="w-full rounded-lg border border-slate-300 dark:border-slate-700 bg-slate-50 dark:bg-slate-950 px-3 py-2 font-mono text-slate-900 dark:text-white"
            />
          </label>
        </div>

        <div className="flex flex-wrap items-center justify-between gap-3 pt-1 border-t border-slate-200 dark:border-slate-800 text-xs">
          <div className="flex flex-wrap items-center gap-2">
            <label className="inline-flex items-center gap-2 font-medium text-slate-700 dark:text-slate-300 cursor-pointer">
              <input
                type="checkbox"
                checked={config.requireRegion}
                onChange={(e) =>
                  onChange({ ...config, requireRegion: e.target.checked })
                }
                className="rounded border-slate-400 text-emerald-600"
              />
              Exigir região preferida
            </label>

            {config.requireRegion && (
              <div className="inline-flex flex-wrap gap-1 ml-1">
                {REGION_MODES.map((m) => (
                  <button
                    key={m.id}
                    type="button"
                    onClick={() => onChange({ ...config, regionMode: m.id })}
                    className={`px-2.5 py-1 rounded-lg border font-medium ${
                      config.regionMode === m.id
                        ? 'border-emerald-500 bg-emerald-500/15 text-emerald-700 dark:text-emerald-300'
                        : 'border-slate-200 dark:border-slate-700 text-slate-600 dark:text-slate-400'
                    }`}
                  >
                    {m.label}
                  </button>
                ))}
              </div>
            )}
          </div>
        </div>

        {/* Aceite Automático por Horário (ex.: volta pra casa às 18h) */}
        <div className="rounded-xl border border-emerald-500/35 bg-slate-50 dark:bg-slate-950/60 p-3.5 space-y-3 text-xs">
          <div className="flex flex-wrap items-center justify-between gap-2">
            <label className="inline-flex items-center gap-2 font-semibold text-slate-800 dark:text-slate-100 cursor-pointer">
              <input
                type="checkbox"
                checked={config.scheduleEnabled}
                onChange={(e) =>
                  onChange({ ...config, scheduleEnabled: e.target.checked })
                }
                className="w-4 h-4 rounded accent-emerald-600 cursor-pointer"
              />
              <Clock className="w-4 h-4 text-emerald-500 shrink-0" />
              <span>Aceite automático por horário (ex.: voltar pra casa às 18h)</span>
            </label>
            {config.scheduleEnabled && (
              <span
                className={`px-2 py-0.5 rounded-md font-mono text-[11px] font-bold ${
                  scheduleActiveNow
                    ? 'bg-emerald-600 text-white'
                    : 'bg-slate-200 dark:bg-slate-800 text-slate-700 dark:text-slate-300'
                }`}
              >
                {scheduleActiveNow
                  ? `Ativo agora (${config.scheduleStart}–${config.scheduleEnd})`
                  : `Aguardando (${config.scheduleStart}–${config.scheduleEnd})`}
              </span>
            )}
          </div>

          <div className="grid grid-cols-2 gap-3">
            <label className="space-y-1">
              <span className="text-[11px] font-medium text-slate-600 dark:text-slate-400">
                Horário de início
              </span>
              <input
                type="time"
                value={config.scheduleStart}
                onChange={(e) =>
                  onChange({
                    ...config,
                    scheduleStart: e.target.value || '18:00',
                  })
                }
                className="w-full rounded-lg border border-slate-300 dark:border-slate-700 bg-white dark:bg-slate-900 px-3 py-2 font-mono text-slate-900 dark:text-white"
              />
            </label>
            <label className="space-y-1">
              <span className="text-[11px] font-medium text-slate-600 dark:text-slate-400">
                Horário de término
              </span>
              <input
                type="time"
                value={config.scheduleEnd}
                onChange={(e) =>
                  onChange({
                    ...config,
                    scheduleEnd: e.target.value || '22:00',
                  })
                }
                className="w-full rounded-lg border border-slate-300 dark:border-slate-700 bg-white dark:bg-slate-900 px-3 py-2 font-mono text-slate-900 dark:text-white"
              />
            </label>
          </div>

          <label className="inline-flex items-center gap-2 text-[11.5px] font-medium text-slate-700 dark:text-slate-300 cursor-pointer">
            <input
              type="checkbox"
              checked={config.scheduleRegionOnly}
              onChange={(e) =>
                onChange({ ...config, scheduleRegionOnly: e.target.checked })
              }
              className="w-4 h-4 rounded accent-emerald-600 cursor-pointer"
            />
            <span>No horário, aceitar qualquer valor indo p/ região cadastrada</span>
          </label>
        </div>

        {(config.enabled || config.scheduleEnabled) &&
          !config.apps.Uber &&
          !config.apps['99'] &&
          !config.apps.InDrive && (
            <div className="rounded-xl border border-amber-400/50 bg-amber-500/10 px-3 py-2 text-xs text-amber-800 dark:text-amber-300 flex items-center gap-2">
              <CheckCircle2 className="w-4 h-4 shrink-0" />
              <span>
                Selecione ao menos um aplicativo (Uber, 99 ou InDrive) acima para o aceite automático funcionar.
              </span>
            </div>
          )}

        {(config.enabled || config.scheduleEnabled) &&
          (config.requireRegion || config.scheduleEnabled) &&
          summary.positive === 0 && (
            <div className="rounded-xl border border-amber-400/50 bg-amber-500/10 px-3 py-2 text-xs text-amber-800 dark:text-amber-300 flex items-center gap-2">
              <CheckCircle2 className="w-4 h-4 shrink-0" />
              <span>
                Marque pelo menos 1 hexágono ou desenhe uma região com o Lápis no mapa abaixo. Por segurança, o aceite automático não dispara sem nenhuma região selecionada.
              </span>
            </div>
          )}
      </section>

      {/* Interactive São Paulo Hexagonal Map Card */}
      <section className="rounded-2xl border border-slate-200 dark:border-slate-800 bg-white dark:bg-slate-900 p-4 sm:p-5 space-y-4">
        <div className="flex flex-wrap items-start justify-between gap-3">
          <div>
            <h2 className="text-base sm:text-lg font-semibold text-slate-900 dark:text-white flex items-center gap-2">
              <Hexagon className="w-5 h-5 text-emerald-500" />
              Mapa Hexagonal de São Paulo (Macro ↔ Micro)
            </h2>
            <p className="text-xs text-slate-500 dark:text-slate-400 mt-0.5">
              Clique em um hexágono para marcar em verde e <strong>clique de novo para desmarcar</strong>. Afaste o zoom para regiões inteiras ou aproxime até <strong>500 m² exatos</strong>.
            </p>
          </div>

          <div className="flex flex-wrap items-center gap-1 p-1 rounded-xl bg-slate-100 dark:bg-slate-800 text-[11px] font-semibold">
            {SCALE_BUTTONS.map((btn) => (
              <button
                key={btn.mode}
                type="button"
                onClick={() => handleSwitchMode(btn.mode)}
                className={`px-2.5 py-1.5 rounded-lg transition-colors ${
                  config.gridMode === btn.mode
                    ? 'bg-emerald-600 text-white shadow-sm'
                    : 'text-slate-600 dark:text-slate-400 hover:text-slate-900 dark:hover:text-white'
                }`}
              >
                {btn.label}
              </button>
            ))}
          </div>
        </div>

        {/* Scale Legend Strip */}
        <div className="flex flex-wrap items-center gap-1.5 text-[11px]">
          <span className="text-slate-500 dark:text-slate-400 font-medium">Escala ativa:</span>
          {HEX_TIERS_FINE_TO_COARSE.slice()
            .reverse()
            .map((t) => (
              <button
                key={t.id}
                type="button"
                onClick={() => {
                  const map = mapRef.current;
                  if (map) map.setZoom(idealZoomForTier(t.id), { animate: true });
                }}
                className={`px-2 py-0.5 rounded-md font-mono transition-colors ${
                  activeTier === t.id
                    ? 'bg-emerald-600 text-white font-bold'
                    : 'bg-slate-100 dark:bg-slate-800 text-slate-600 dark:text-slate-400 hover:bg-emerald-500/15'
                }`}
              >
                {t.shortLabel}
              </button>
            ))}
        </div>

        {/* Toolbar: Brush + Pencil + Undo + Action + Counter */}
        <div className="flex flex-wrap items-center justify-between gap-2 text-xs">
          <div className="flex flex-wrap items-center gap-1.5">
            <span className="text-slate-500 dark:text-slate-400 font-medium mr-1">
              Pincel:
            </span>
            {[
              { r: 0, label: '1 hex' },
              { r: 1, label: '7 hex' },
              { r: 2, label: '19 hex' },
            ].map((b) => (
              <button
                key={b.r}
                type="button"
                onClick={() => {
                  setBrushRadius(b.r);
                  setPencilMode(false);
                }}
                className={`px-2.5 py-1 rounded-lg border font-medium transition-colors ${
                  brushRadius === b.r && !pencilMode
                    ? 'border-emerald-500 bg-emerald-500/15 text-emerald-700 dark:text-emerald-300'
                    : 'border-slate-200 dark:border-slate-700 text-slate-600 dark:text-slate-400'
                }`}
              >
                {b.label}
              </button>
            ))}

            <button
              type="button"
              onClick={() => setPencilMode((v) => !v)}
              className={`inline-flex items-center gap-1 px-2.5 py-1 rounded-lg border font-bold transition-colors ${
                pencilMode
                  ? 'border-emerald-500 bg-emerald-600 text-white shadow-sm'
                  : 'border-slate-200 dark:border-slate-700 text-slate-700 dark:text-slate-300 hover:bg-emerald-500/15'
              }`}
              title="Desenhar região à mão livre no mapa"
            >
              <Pencil className="w-3.5 h-3.5" />
              Lápis
            </button>

            <button
              type="button"
              disabled={!canUndo}
              onClick={handleUndo}
              className="inline-flex items-center gap-1 px-2.5 py-1 rounded-lg border border-slate-200 dark:border-slate-700 text-slate-700 dark:text-slate-300 hover:bg-slate-100 dark:hover:bg-slate-800 disabled:opacity-40 disabled:cursor-not-allowed font-semibold transition-colors"
              title="Desfazer último traço ou seleção anterior"
            >
              <Undo2 className="w-3.5 h-3.5" />
              Voltar
            </button>

            <div className="inline-flex ml-1 p-0.5 rounded-lg bg-slate-100 dark:bg-slate-800">
              <button
                type="button"
                onClick={() => {
                  setPaintMode('add');
                  setPencilMode(false);
                  if (config.preferredHexKeys.length > 0) {
                    pushUndoSnapshot(config.preferredHexKeys);
                    onChange({
                      ...config,
                      preferredHexKeys: healAndJoinPreferredHexKeys(config.preferredHexKeys),
                    });
                  }
                }}
                className={`px-2 py-0.5 rounded font-medium ${
                  paintMode === 'add'
                    ? 'bg-emerald-600 text-white'
                    : 'text-slate-500'
                }`}
              >
                + Marcar
              </button>
              <button
                type="button"
                onClick={() => {
                  setPaintMode('remove');
                  setPencilMode(false);
                }}
                className={`px-2 py-0.5 rounded font-medium ${
                  paintMode === 'remove'
                    ? 'bg-rose-600 text-white'
                    : 'text-slate-500'
                }`}
              >
                − Remover
              </button>
            </div>
          </div>

          <div className="flex flex-wrap items-center gap-2">
            <span className="font-mono tabular-nums text-emerald-600 dark:text-emerald-400 font-semibold">
              {summary.positive} regiões
              {summary.macro > 0 || summary.micro > 0 || summary.bairro > 0
                ? ` (${summary.macro} macro · ${summary.bairro} bairro · ${summary.micro} micro)`
                : ''}
            </span>
            <button
              type="button"
              onClick={() => handleJumpNeighborhood(SP_CENTER_LAT, SP_CENTER_LNG, 11)}
              className="inline-flex items-center gap-1 px-2.5 py-1 rounded-lg border border-slate-200 dark:border-slate-700 text-slate-700 dark:text-slate-300 hover:bg-slate-100 dark:hover:bg-slate-800"
            >
              <Crosshair className="w-3.5 h-3.5" />
              SP Geral
            </button>
            {config.preferredHexKeys.length > 0 && (
              <button
                type="button"
                onClick={() => setConfirmClearMode('all')}
                className="inline-flex items-center gap-1 px-2.5 py-1 rounded-lg border border-rose-300 dark:border-rose-800 text-rose-600 dark:text-rose-400 hover:bg-rose-50 dark:hover:bg-rose-950/50"
              >
                <Trash2 className="w-3.5 h-3.5" />
                Limpar
              </button>
            )}
          </div>
        </div>

        {(pencilMode || pendingStrokes.length > 0) && (
          <div className="rounded-xl border border-emerald-500/40 bg-emerald-500/10 px-3 py-2 text-xs font-medium text-emerald-800 dark:text-emerald-200 flex items-center justify-between gap-2">
            <span>
              ✏️ <strong>Modo Lápis:</strong> desenhe ao redor da área desejada. Quando as linhas se encontrarem, toda a área dentro é salva automaticamente.
            </span>
            {pendingStrokes.length > 0 && (
              <span className="font-mono text-[11px] font-bold shrink-0">
                {pendingStrokes.length} traço(s) aberto(s)
              </span>
            )}
          </div>
        )}

        {/* Neighborhood Quick-Jump Strip */}
        <div className="flex items-center gap-1.5 overflow-x-auto pb-1">
          <MapPin className="w-3.5 h-3.5 text-slate-400 shrink-0" />
          {SP_NEIGHBORHOODS.map((n) => (
            <button
              key={n.name}
              type="button"
              onClick={() => handleJumpNeighborhood(n.lat, n.lng, n.zoom)}
              className="shrink-0 px-2.5 py-1 rounded-lg bg-slate-100 dark:bg-slate-800 hover:bg-emerald-500/20 text-[11px] font-medium text-slate-700 dark:text-slate-300 transition-colors"
            >
              {n.name}
            </button>
          ))}
        </div>

        {/* Map Container (larger inline + optional fullscreen mode) */}
        <div
          className={
            isFullscreen
              ? 'fixed inset-0 z-[60] flex flex-col bg-slate-950 p-3 sm:p-4 gap-3'
              : 'space-y-0'
          }
        >
          {isFullscreen && (
            <div className="flex flex-wrap items-center justify-between gap-2 rounded-xl border border-slate-800 bg-slate-900 px-3 py-2 text-xs text-white">
              <div className="flex flex-wrap items-center gap-1.5">
                <span className="font-bold text-emerald-400 mr-1">
                  {summary.positive} regiões
                </span>
                {[
                  { r: 0, label: '1 hex' },
                  { r: 1, label: '7 hex' },
                  { r: 2, label: '19 hex' },
                ].map((b) => (
                  <button
                    key={b.r}
                    type="button"
                    onClick={() => {
                      setBrushRadius(b.r);
                      setPencilMode(false);
                    }}
                    className={`px-2.5 py-1 rounded-lg border font-medium ${
                      brushRadius === b.r && !pencilMode
                        ? 'border-emerald-500 bg-emerald-500/20 text-emerald-300'
                        : 'border-slate-700 text-slate-300'
                    }`}
                  >
                    {b.label}
                  </button>
                ))}
                <button
                  type="button"
                  onClick={() => setPencilMode((v) => !v)}
                  className={`inline-flex items-center gap-1 px-2.5 py-1 rounded-lg border font-bold ${
                    pencilMode
                      ? 'border-emerald-400 bg-emerald-600 text-white'
                      : 'border-slate-700 text-slate-200 hover:bg-slate-800'
                  }`}
                >
                  <Pencil className="w-3.5 h-3.5" />
                  Lápis
                </button>
                <button
                  type="button"
                  disabled={!canUndo}
                  onClick={handleUndo}
                  className="inline-flex items-center gap-1 px-2.5 py-1 rounded-lg border border-slate-700 text-slate-200 hover:bg-slate-800 disabled:opacity-40 font-semibold"
                >
                  <Undo2 className="w-3.5 h-3.5" />
                  Voltar
                </button>
                <button
                  type="button"
                  onClick={() => {
                    setPencilMode(false);
                    setPaintMode(paintMode === 'add' ? 'remove' : 'add');
                  }}
                  className={`px-2.5 py-1 rounded-lg font-semibold ${
                    paintMode === 'add' ? 'bg-emerald-600 text-white' : 'bg-rose-600 text-white'
                  }`}
                >
                  {paintMode === 'add' ? '+ Marcar' : '− Remover'}
                </button>
              </div>
              <button
                type="button"
                onClick={() => setIsFullscreen(false)}
                className="inline-flex items-center gap-1.5 px-3 py-1.5 rounded-lg bg-emerald-600 hover:bg-emerald-500 font-bold text-white"
              >
                <Minimize2 className="w-3.5 h-3.5" />
                Concluir ✓
              </button>
            </div>
          )}

          <div
            className={`relative rounded-xl overflow-hidden border border-slate-300 dark:border-slate-700 bg-slate-100 ${
              isFullscreen
                ? 'flex-1 min-h-0 mx-3 sm:mx-5 my-3'
                : 'h-[520px] sm:h-[620px] mx-5 sm:mx-8 my-4'
            }`}
          >
            <div ref={containerRef} className="w-full h-full z-0" />

            {/* SVG Freehand Pencil Overlay */}
            {(pencilMode || pendingStrokes.length > 0 || activeStroke.length > 0) && mapRef.current && (
              <svg
                onPointerDown={handleDrawPointerDown}
                onPointerMove={handleDrawPointerMove}
                onPointerUp={handleDrawPointerUp}
                onPointerCancel={handleDrawPointerUp}
                className={`absolute inset-0 w-full h-full z-[390] touch-none select-none ${
                  pencilMode ? 'cursor-crosshair pointer-events-auto' : 'pointer-events-none'
                }`}
              >
                {previewPolyLatLng && previewPolyLatLng.length >= 3 && (
                  <polygon
                    points={previewPolyLatLng
                      .map(([lat, lng]) => {
                        const pt = mapRef.current!.latLngToContainerPoint([lat, lng]);
                        return `${pt.x},${pt.y}`;
                      })
                      .join(' ')}
                    fill="rgba(16, 185, 129, 0.28)"
                    stroke="none"
                  />
                )}
                {[...pendingStrokes, ...(activeStroke.length > 0 ? [activeStroke] : [])].map(
                  (stroke, sIdx) => {
                    if (stroke.length === 0 || !mapRef.current) return null;
                    const pts = stroke.map(([lat, lng]) =>
                      mapRef.current!.latLngToContainerPoint([lat, lng])
                    );
                    const polyPoints = pts.map((p) => `${p.x},${p.y}`).join(' ');
                    const first = pts[0];
                    const last = pts[pts.length - 1];
                    return (
                      <g key={sIdx}>
                        {pts.length >= 2 && (
                          <>
                            <polyline
                              points={polyPoints}
                              fill="none"
                              stroke="rgba(52, 211, 153, 0.35)"
                              strokeWidth={10}
                              strokeLinecap="round"
                              strokeLinejoin="round"
                            />
                            <polyline
                              points={polyPoints}
                              fill="none"
                              stroke="#059669"
                              strokeWidth={4}
                              strokeLinecap="round"
                              strokeLinejoin="round"
                            />
                          </>
                        )}
                        <circle
                          cx={first.x}
                          cy={first.y}
                          r={5.5}
                          fill="#10B981"
                          stroke="#FFFFFF"
                          strokeWidth={2}
                        />
                        {pts.length >= 2 && (
                          <circle
                            cx={last.x}
                            cy={last.y}
                            r={5.5}
                            fill="#10B981"
                            stroke="#FFFFFF"
                            strokeWidth={2}
                          />
                        )}
                      </g>
                    );
                  }
                )}
              </svg>
            )}

            {/* Live Hex Scale Badge */}
            <div className="absolute top-3 left-14 z-[400] px-2.5 py-1.5 rounded-lg bg-slate-900/85 text-white text-[11px] font-mono shadow-md border border-slate-700 pointer-events-none">
              Hexágono atual: <strong className="text-emerald-400">{activeTierDef.label}</strong>
              {pencilMode && <span className="ml-2 text-emerald-300">· ✏️ Lápis</span>}
            </div>

            {/* Expand / Collapse Fullscreen Button */}
            <button
              type="button"
              onClick={() => setIsFullscreen((v) => !v)}
              className="absolute top-3 right-3 z-[400] inline-flex items-center gap-1.5 px-3 py-1.5 rounded-lg bg-slate-900/90 hover:bg-slate-800 text-white text-xs font-semibold shadow-md border border-slate-700"
            >
              {isFullscreen ? (
                <>
                  <Minimize2 className="w-3.5 h-3.5 text-emerald-400" />
                  Reduzir
                </>
              ) : (
                <>
                  <Maximize2 className="w-3.5 h-3.5 text-emerald-400" />
                  Tela cheia
                </>
              )}
            </button>

            {needsZoomIn && (
              <div className="absolute bottom-3 left-1/2 -translate-x-1/2 z-[400] flex items-center gap-2 px-3 py-2 rounded-xl bg-slate-900/90 text-white text-xs shadow-lg border border-slate-700">
                <span>Aproxime para ver a grade de {activeTierDef.shortLabel}</span>
                <button
                  type="button"
                  onClick={handleZoomToActiveTier}
                  className="inline-flex items-center gap-1 px-2.5 py-1 rounded-lg bg-emerald-600 hover:bg-emerald-500 font-semibold"
                >
                  <ZoomIn className="w-3.5 h-3.5" />
                  Aproximar
                </button>
              </div>
            )}
          </div>
        </div>

        {/* Full Searchable São Paulo Region Checklist (retracted by default, expandable to select) */}
        <div className="pt-3 border-t border-slate-200 dark:border-slate-800 space-y-3">
          <button
            type="button"
            onClick={() => setIsRegionsExpanded((prev) => !prev)}
            className="w-full flex items-center justify-between gap-3 rounded-xl border border-slate-200 dark:border-slate-800 bg-slate-50 dark:bg-slate-950/70 hover:border-emerald-500/60 px-3.5 py-2.5 text-left transition-colors"
          >
            <div className="min-w-0 flex-1">
              <div className="text-sm font-semibold text-slate-900 dark:text-white">
                Escolher por Região (Todas as Regiões de SP)
              </div>
              <p className="text-[11px] text-slate-500 dark:text-slate-400 truncate mt-0.5">
                {isRegionsExpanded
                  ? 'Marque ou desmarque bairros e regiões abaixo — sincroniza com o mapa.'
                  : activePresets.length === 0
                    ? 'Toque para abrir a lista e selecionar bairros'
                    : activePresets.length <= 3
                      ? `Selecionados: ${activePresets.map((p) => p.name).join(', ')}`
                      : `Selecionados: ${activePresets
                          .slice(0, 3)
                          .map((p) => p.name)
                          .join(', ')} +${activePresets.length - 3}`}
              </p>
            </div>
            <div className="flex items-center gap-2 shrink-0">
              <span className="font-mono text-xs font-bold text-emerald-600 dark:text-emerald-400">
                {activePresetCount} / {SP_REGION_PRESETS.length}
              </span>
              <span className="inline-flex items-center gap-1 px-2.5 py-1 rounded-lg border border-emerald-500/50 bg-emerald-500/15 text-[11px] font-bold text-emerald-700 dark:text-emerald-300">
                {isRegionsExpanded ? (
                  <>
                    Recolher
                    <ChevronUp className="w-3.5 h-3.5" />
                  </>
                ) : (
                  <>
                    Selecionar
                    <ChevronDown className="w-3.5 h-3.5" />
                  </>
                )}
              </span>
            </div>
          </button>

          {isRegionsExpanded && (
            <div className="space-y-3">
              <div className="flex flex-wrap items-center gap-2">
                <div className="relative flex-1 min-w-[220px]">
                  <Search className="w-3.5 h-3.5 text-slate-400 absolute left-3 top-1/2 -translate-y-1/2 pointer-events-none" />
                  <input
                    type="text"
                    value={regionQuery}
                    onChange={(e) => setRegionQuery(e.target.value)}
                    placeholder="Buscar bairro ou região (ex.: Moema, Serra, Tatuapé)..."
                    className="w-full rounded-xl border border-slate-300 dark:border-slate-700 bg-slate-50 dark:bg-slate-950 pl-8 pr-3 py-2 text-xs text-slate-900 dark:text-white placeholder:text-slate-400"
                  />
                </div>

                <button
                  type="button"
                  disabled={filteredRegions.length === 0}
                  onClick={() => {
                    pushUndoSnapshot(config.preferredHexKeys);
                    onChange({
                      ...config,
                      preferredHexKeys: applySpRegionPresetsBatch(
                        config.preferredHexKeys,
                        filteredRegions,
                        true
                      ),
                    });
                  }}
                  className="px-3 py-2 rounded-xl bg-emerald-600 hover:bg-emerald-500 disabled:opacity-40 text-xs font-semibold text-white"
                >
                  Marcar visíveis
                </button>

                <button
                  type="button"
                  disabled={filteredRegions.length === 0}
                  onClick={() => setConfirmClearMode('visible')}
                  className="px-3 py-2 rounded-xl border border-slate-300 dark:border-slate-700 text-xs font-semibold text-rose-600 dark:text-rose-400 hover:bg-rose-50 dark:hover:bg-rose-950/40 disabled:opacity-40"
                >
                  Desmarcar visíveis
                </button>
              </div>

              <div className="flex flex-wrap items-center gap-1.5 text-[11px]">
                {(['Todas', ...SP_ZONE_CATEGORIES] as const).map((zone) => (
                  <button
                    key={zone}
                    type="button"
                    onClick={() => setZoneFilter(zone)}
                    className={`px-2.5 py-1 rounded-lg font-medium transition-colors ${
                      zoneFilter === zone
                        ? 'bg-emerald-600 text-white'
                        : 'bg-slate-100 dark:bg-slate-800 text-slate-600 dark:text-slate-400 hover:bg-emerald-500/15'
                    }`}
                  >
                    {zone}
                  </button>
                ))}
              </div>

              {filteredRegions.length === 0 ? (
                <div className="rounded-xl border border-slate-200 dark:border-slate-800 bg-slate-50 dark:bg-slate-950/50 p-4 text-center text-xs text-slate-500 dark:text-slate-400">
                  Nenhuma região encontrada para "{regionQuery}".
                </div>
              ) : (
                <div className="max-h-[460px] overflow-y-auto overscroll-contain pr-1 grid grid-cols-1 sm:grid-cols-2 lg:grid-cols-3 gap-2">
                  {filteredRegions.map((preset) => {
                    const selected = isSpRegionSelected(preset, config.preferredHexKeys);
                    return (
                      <div
                        key={preset.id}
                        className={`flex items-center justify-between gap-2 px-2.5 py-2 rounded-xl border text-xs transition-colors ${
                          selected
                            ? 'border-emerald-500/60 bg-emerald-500/10 text-emerald-800 dark:text-emerald-200'
                            : 'border-slate-200 dark:border-slate-800 bg-slate-50 dark:bg-slate-950/60 text-slate-700 dark:text-slate-300'
                        }`}
                      >
                        <label className="flex items-center gap-2 min-w-0 flex-1 cursor-pointer select-none">
                          <input
                            type="checkbox"
                            checked={selected}
                            onChange={(e) => {
                              pushUndoSnapshot(config.preferredHexKeys);
                              onChange({
                                ...config,
                                preferredHexKeys: toggleSpRegionPreset(
                                  config.preferredHexKeys,
                                  preset,
                                  e.target.checked
                                ),
                              });
                            }}
                            className="w-4 h-4 rounded accent-emerald-600 shrink-0 cursor-pointer"
                          />
                          <span className="truncate font-medium">
                            {preset.name}
                            <span className="ml-1.5 text-[10px] text-slate-500 dark:text-slate-400 font-normal">
                              · {preset.zone}
                            </span>
                          </span>
                        </label>
                        <button
                          type="button"
                          onClick={() =>
                            handleJumpNeighborhood(preset.lat, preset.lng, preset.defaultZoom)
                          }
                          className="shrink-0 px-2 py-1 rounded-lg bg-slate-200/80 dark:bg-slate-800 hover:bg-emerald-600 hover:text-white text-[10.5px] font-semibold text-slate-700 dark:text-slate-300 transition-colors"
                        >
                          Ver
                        </button>
                      </div>
                    );
                  })}
                </div>
              )}

              <div className="pt-1 flex flex-wrap items-center justify-between gap-2">
                <button
                  type="button"
                  onClick={() => {
                    onChange({ ...config });
                    setSavedNotice(
                      summary.positive === 0
                        ? 'Lista salva: nenhuma região marcada no momento.'
                        : `Regiões salvas! ${activePresetCount} bairros/regiões (${summary.positive} hexágonos verdes).`
                    );
                    window.setTimeout(() => setSavedNotice(null), 3500);
                  }}
                  className="w-full sm:w-auto px-4 py-2.5 rounded-xl bg-emerald-600 hover:bg-emerald-500 text-xs font-bold text-white shadow-sm transition-colors"
                >
                  Salvar Regiões Selecionadas
                </button>
                {savedNotice && (
                  <span className="text-xs font-semibold text-emerald-600 dark:text-emerald-400">
                    {savedNotice}
                  </span>
                )}
              </div>
            </div>
          )}
        </div>
      </section>

      <ConfirmActionModal
        open={confirmClearMode !== null}
        title={
          confirmClearMode === 'visible'
            ? 'Desmarcar regiões visíveis'
            : 'Limpar todas as regiões'
        }
        message={
          confirmClearMode === 'visible'
            ? `Deseja desmarcar as ${filteredRegions.length} regiões visíveis na lista atual?`
            : `Deseja limpar todas as ${summary.positive} regiões verdes marcadas no mapa?`
        }
        confirmLabel={confirmClearMode === 'visible' ? 'Desmarcar' : 'Limpar'}
        onCancel={() => setConfirmClearMode(null)}
        onConfirm={() => {
          if (confirmClearMode === 'all') {
            pushUndoSnapshot(config.preferredHexKeys);
            onChange({ ...config, preferredHexKeys: [] });
          } else if (confirmClearMode === 'visible') {
            pushUndoSnapshot(config.preferredHexKeys);
            onChange({
              ...config,
              preferredHexKeys: applySpRegionPresetsBatch(
                config.preferredHexKeys,
                filteredRegions,
                false
              ),
            });
          }
          setConfirmClearMode(null);
        }}
      />
    </div>
  );
}
