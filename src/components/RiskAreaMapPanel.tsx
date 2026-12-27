import L from 'leaflet';
import 'leaflet/dist/leaflet.css';
import {
  Crosshair,
  MapPin,
  Maximize2,
  Minimize2,
  Pencil,
  ShieldAlert,
  Trash2,
  Undo2,
  Volume2,
  ZoomIn,
} from 'lucide-react';
import type React from 'react';
import { useEffect, useMemo, useRef, useState } from 'react';
import type { HexGridMode, HexTierId, RideOffer, RiskAlertMode, RiskAreaConfig } from '../types/ride';
import { ConfirmActionModal } from './ConfirmActionModal';
import {
  applyBrushToPreferredKeys,
  axialToLatLng,
  buildHexVertices,
  fillPolygonPreferredHexKeys,
  getTierDef,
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
  SP_REGION_PRESETS,
  spacingForMode,
  summarizePreferredKeys,
  tierIndexFineToCoarse,
} from '../utils/spHexGrid';
import { RISK_AREA_SPEECH_MESSAGE, speakRiskAreaAlert } from '../utils/rideVoice';

interface RiskAreaMapPanelProps {
  config: RiskAreaConfig;
  onChange: (next: RiskAreaConfig) => void;
  voiceEnabled?: boolean;
  voiceGender?: 'female' | 'male';
}

const RISK_ALERT_MODES: Array<{ id: RiskAlertMode; label: string }> = [
  { id: 'either', label: 'Início OU Final na área' },
  { id: 'origin', label: 'Só início (embarque)' },
  { id: 'dest', label: 'Só final (destino)' },
];

const SCALE_BUTTONS: Array<{ mode: HexGridMode; label: string }> = [
  { mode: 'auto', label: 'Auto (Zoom)' },
  { mode: 'e', label: 'Macro 6 km' },
  { mode: 'z', label: 'Bairro 500 m' },
  { mode: 'a', label: 'Micro 500 m²' },
];

const RISK_QUICK_SPOTS: Array<{ name: string; lat: number; lng: number; zoom: number }> = [
  { name: 'Centro', lat: -23.5505, lng: -46.6333, zoom: 12.5 },
  { name: 'Paulista', lat: -23.5614, lng: -46.6559, zoom: 13.5 },
  { name: 'Tatuapé', lat: -23.5401, lng: -46.5766, zoom: 13 },
  { name: 'Penha', lat: -23.5249, lng: -46.5442, zoom: 13 },
  { name: 'Itaquera', lat: -23.5425, lng: -46.4562, zoom: 12.5 },
  { name: 'Capão', lat: -23.6669, lng: -46.7745, zoom: 13 },
  { name: 'Grajaú', lat: -23.7485, lng: -46.6968, zoom: 12.5 },
  { name: 'Brasilândia', lat: -23.4578, lng: -46.6915, zoom: 13 },
  { name: 'Guarulhos', lat: -23.4543, lng: -46.5333, zoom: 11.5 },
  { name: 'Heliópolis', lat: -23.6114, lng: -46.5906, zoom: 13.5 },
  { name: 'Paraisópolis', lat: -23.6163, lng: -46.7276, zoom: 13.5 },
];

function normalizeText(value: string): string {
  return value
    .trim()
    .toLowerCase()
    .normalize('NFD')
    .replace(/[\u0300-\u036f]/g, '');
}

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

/** Checks if a ride offer starts or ends inside any SP preset covered by the marked risk hexes. */
export function evaluateRideRiskArea(
  offer: Pick<RideOffer, 'originAddress' | 'destinationAddress' | 'originRegion' | 'destinationRegion'>,
  config: RiskAreaConfig
): { matched: boolean; whereLabel: string } {
  if (!config.enabled || config.riskHexKeys.length === 0) {
    return { matched: false, whereLabel: '' };
  }

  const riskPresets = SP_REGION_PRESETS.filter((preset) =>
    isSpRegionSelected(preset, config.riskHexKeys)
  );
  if (riskPresets.length === 0) {
    return { matched: false, whereLabel: '' };
  }

  const originText = normalizeText(`${offer.originAddress ?? ''} ${offer.originRegion ?? ''}`);
  const destText = normalizeText(`${offer.destinationAddress ?? ''} ${offer.destinationRegion ?? ''}`);

  const matchesAnyPreset = (text: string): boolean => {
    if (!text) return false;
    return riskPresets.some((p) => {
      const nameNorm = normalizeText(p.name);
      return nameNorm.length >= 4 && text.includes(nameNorm);
    });
  };

  const originInRisk =
    (config.alertMode === 'either' || config.alertMode === 'origin') && matchesAnyPreset(originText);
  const destInRisk =
    (config.alertMode === 'either' || config.alertMode === 'dest') && matchesAnyPreset(destText);

  if (!originInRisk && !destInRisk) {
    return { matched: false, whereLabel: '' };
  }
  const whereLabel =
    originInRisk && destInRisk
      ? 'Embarque e Destino'
      : originInRisk
        ? 'Embarque'
        : 'Destino';
  return { matched: true, whereLabel };
}

export function RiskAreaMapPanel({
  config,
  onChange,
  voiceEnabled = true,
  voiceGender = 'female',
}: RiskAreaMapPanelProps) {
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

  const [pencilMode, setPencilMode] = useState(false);
  const pencilModeRef = useRef(false);
  pencilModeRef.current = pencilMode;

  const [activeStroke, setActiveStroke] = useState<Array<[number, number]>>([]);
  const activeStrokeRef = useRef<Array<[number, number]>>([]);
  const isDrawingRef = useRef(false);
  const lastDrawPxRef = useRef<{ x: number; y: number }>({ x: 0, y: 0 });
  const [undoStack, setUndoStack] = useState<string[][]>([]);
  const [isFullscreen, setIsFullscreen] = useState(false);
  const [confirmClearOpen, setConfirmClearOpen] = useState(false);
  const [savedNotice, setSavedNotice] = useState<string | null>(null);
  const [, setMapTick] = useState(0);

  const activeTier = useMemo(
    () => resolveActiveTier(config.gridMode, currentZoom),
    [config.gridMode, currentZoom]
  );
  const activeTierDef = useMemo(() => getTierDef(activeTier), [activeTier]);
  const summary = useMemo(() => summarizePreferredKeys(config.riskHexKeys), [config.riskHexKeys]);

  const pushUndo = (snapshot: string[]) => {
    setUndoStack((prev) => [...prev.slice(-24), [...snapshot]]);
  };

  const handleUndo = () => {
    if (undoStack.length === 0) return;
    const prevKeys = undoStack[undoStack.length - 1];
    setUndoStack((prev) => prev.slice(0, -1));
    onChange({ ...configRef.current, riskHexKeys: prevKeys });
  };

  const applyHexClick = (lat: number, lng: number) => {
    if (pencilModeRef.current) return;
    const map = mapRef.current;
    const cur = configRef.current;
    const zoom = map ? map.getZoom() : 11;
    const tier = resolveActiveTier(cur.gridMode, zoom);
    const { q, r } = latLngToAxial(lat, lng, tier);
    pushUndo(cur.riskHexKeys);
    const nextKeys = applyBrushToPreferredKeys(
      cur.riskHexKeys,
      tier,
      q,
      r,
      brushRef.current,
      paintModeRef.current
    );
    onChange({ ...cur, riskHexKeys: nextKeys });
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
    const selSet = new Set(cur.riskHexKeys);

    const parsedVisible: Array<{
      tier: HexTierId;
      cLat: number;
      cLng: number;
      order: number;
    }> = [];

    for (const rawKey of cur.riskHexKeys) {
      const parsed = parseHexKey(rawKey);
      if (!parsed) continue;
      const [cLat, cLng] = axialToLatLng(parsed.q, parsed.r, parsed.tier);
      if (!isHexNearBounds(bounds, cLat, cLng, parsed.tier)) continue;
      const tIdx = tierIndexFineToCoarse(parsed.tier);
      parsedVisible.push({
        tier: parsed.tier,
        cLat,
        cLng,
        order: -tIdx * 2,
      });
    }
    parsedVisible.sort((a, b) => a.order - b.order);

    let drawnSelected = 0;
    for (const item of parsedVisible) {
      if (drawnSelected >= 280) break;
      const itemIdx = tierIndexFineToCoarse(item.tier);
      const isCoarser = itemIdx > activeIdx;
      const isSame = item.tier === tier;
      const showPoly = zoom >= minZoomForTier(item.tier) || isCoarser;
      if (showPoly) {
        L.polygon(buildHexVertices(item.cLat, item.cLng, item.tier), {
          color: isSame ? '#991B1B' : '#DC2626',
          weight: isSame ? 1.8 : isCoarser ? 1.4 : 1.1,
          opacity: isCoarser ? 0.72 : 0.92,
          fillColor: isCoarser ? '#F87171' : '#EF4444',
          fillOpacity: isSame ? 0.44 : isCoarser ? 0.22 : 0.38,
          interactive: false,
        }).addTo(selectedLayer);
      } else {
        L.circleMarker([item.cLat, item.cLng], {
          radius: 5,
          color: '#7F1D1D',
          weight: 1.2,
          fillColor: '#EF4444',
          fillOpacity: 0.85,
          interactive: false,
        }).addTo(selectedLayer);
      }
      drawnSelected++;
    }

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

    const maxCells = 220;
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
          opacity: 0.34,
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
    map.on('moveend zoomend', () => {
      setMapTick((t) => t + 1);
      renderOverlays();
    });

    const timer = window.setTimeout(() => {
      map.invalidateSize();
      renderOverlays();
    }, 80);

    return () => {
      window.clearTimeout(timer);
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
  }, [config.gridMode, config.riskHexKeys]);

  useEffect(() => {
    const timer = window.setTimeout(() => {
      mapRef.current?.invalidateSize();
      setMapTick((t) => t + 1);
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
      // ignore
    }
    const ll = mapRef.current.containerPointToLatLng([x, y]);
    const init: Array<[number, number]> = [[ll.lat, ll.lng]];
    activeStrokeRef.current = init;
    setActiveStroke(init);
    isDrawingRef.current = true;
    lastDrawPxRef.current = { x, y };
  };

  const handleDrawPointerMove = (e: React.PointerEvent<SVGSVGElement>) => {
    if (!pencilMode || !isDrawingRef.current || !mapRef.current) return;
    e.preventDefault();
    const rect = e.currentTarget.getBoundingClientRect();
    const x = e.clientX - rect.left;
    const y = e.clientY - rect.top;
    if (Math.hypot(x - lastDrawPxRef.current.x, y - lastDrawPxRef.current.y) < 5) return;
    const ll = mapRef.current.containerPointToLatLng([x, y]);
    const next: Array<[number, number]> = [...activeStrokeRef.current, [ll.lat, ll.lng]];
    activeStrokeRef.current = next;
    setActiveStroke(next);
    lastDrawPxRef.current = { x, y };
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
    const stroke = activeStrokeRef.current;
    activeStrokeRef.current = [];
    setActiveStroke([]);
    if (stroke.length >= 3) {
      const cur = configRef.current;
      const tier = resolveActiveTier(cur.gridMode, mapRef.current.getZoom());
      pushUndo(cur.riskHexKeys);
      const nextKeys = fillPolygonPreferredHexKeys(cur.riskHexKeys, tier, stroke);
      onChange({ ...cur, riskHexKeys: nextKeys });
      setSavedNotice('Área de risco desenhada salva em vermelho!');
      window.setTimeout(() => setSavedNotice(null), 2800);
    }
  };

  const handleJump = (lat: number, lng: number, zoom: number) => {
    const map = mapRef.current;
    if (!map) return;
    const targetZoom = config.gridMode === 'auto' ? zoom : idealZoomForTier(config.gridMode);
    map.setView([lat, lng], targetZoom, { animate: true });
  };

  const needsZoomIn = config.gridMode !== 'auto' && currentZoom < minZoomForTier(activeTier);

  return (
    <div className="space-y-4">
      {/* Alert Settings Card */}
      <section className="rounded-2xl border border-rose-500/35 bg-white dark:bg-slate-900 p-4 sm:p-5 space-y-4">
        <div className="flex flex-wrap items-start justify-between gap-3">
          <div className="flex items-start gap-2.5">
            <div
              className={`w-9 h-9 rounded-xl flex items-center justify-center shrink-0 ${
                config.enabled
                  ? 'bg-rose-500/20 text-rose-500'
                  : 'bg-slate-100 dark:bg-slate-800 text-slate-500'
              }`}
            >
              <ShieldAlert className="w-5 h-5" />
            </div>
            <div>
              <h3 className="text-base font-semibold text-slate-900 dark:text-white">
                Área de Risco (Alerta Automático)
              </h3>
              <p className="text-xs text-slate-500 dark:text-slate-400">
                Quando a corrida iniciar ou finalizar em uma área demarcada em vermelho, o app exibe alerta no pop-up e fala: <strong>&ldquo;{RISK_AREA_SPEECH_MESSAGE}&rdquo;</strong>.
              </p>
            </div>
          </div>

          <div className="flex items-center gap-2">
            <button
              type="button"
              onClick={() =>
                speakRiskAreaAlert({
                  enabled: true,
                  bypassCooldown: true,
                  voiceGender,
                })
              }
              className="inline-flex items-center gap-1.5 px-3 py-2 rounded-xl border border-rose-400/50 bg-rose-500/10 text-rose-600 dark:text-rose-300 text-xs font-semibold hover:bg-rose-500/20 transition-colors"
            >
              <Volume2 className="w-3.5 h-3.5" />
              Testar voz
            </button>

            <button
              type="button"
              onClick={() => onChange({ ...config, enabled: !config.enabled })}
              className={`px-4 py-2 rounded-xl text-xs font-bold transition-colors ${
                config.enabled
                  ? 'bg-rose-600 hover:bg-rose-500 text-white'
                  : 'bg-slate-200 dark:bg-slate-800 text-slate-700 dark:text-slate-300'
              }`}
            >
              {config.enabled ? 'Alerta Ativo ✓' : 'Ativar Alerta'}
            </button>
          </div>
        </div>

        <div className="flex flex-wrap items-center gap-2 text-xs">
          <span className="font-semibold text-slate-600 dark:text-slate-300">Alertar quando:</span>
          {RISK_ALERT_MODES.map((m) => (
            <button
              key={m.id}
              type="button"
              onClick={() => onChange({ ...config, alertMode: m.id })}
              className={`px-3 py-1.5 rounded-lg border font-semibold transition-colors ${
                config.alertMode === m.id
                  ? 'border-rose-500 bg-rose-600 text-white'
                  : 'border-slate-200 dark:border-slate-700 text-slate-600 dark:text-slate-400 hover:border-rose-400'
              }`}
            >
              {m.label}
            </button>
          ))}
        </div>

        {!voiceEnabled && (
          <p className="text-[11px] text-amber-600 dark:text-amber-400">
            Obs.: a leitura por voz está desativada nas configurações — o alerta visual continuará aparecendo no pop-up.
          </p>
        )}
      </section>

      {/* Interactive Red Hex Map */}
      <section className="rounded-2xl border border-slate-200 dark:border-slate-800 bg-white dark:bg-slate-900 p-4 sm:p-5 space-y-3">
        <div className="flex flex-wrap items-start justify-between gap-3">
          <div>
            <h2 className="text-base font-semibold text-slate-900 dark:text-white flex items-center gap-2">
              <ShieldAlert className="w-4 h-4 text-rose-500" />
              Demarcar Áreas de Risco no Mapa
            </h2>
            <p className="text-xs text-slate-500 dark:text-slate-400 mt-0.5">
              Toque nos hexágonos ou use o Lápis para contornar regiões perigosas em vermelho.
            </p>
          </div>

          <div className="flex flex-wrap items-center gap-1 p-1 rounded-xl bg-slate-100 dark:bg-slate-800 text-[11px] font-semibold">
            {SCALE_BUTTONS.map((btn) => (
              <button
                key={btn.mode}
                type="button"
                onClick={() => {
                  onChange({ ...config, gridMode: btn.mode });
                  if (btn.mode !== 'auto' && mapRef.current) {
                    mapRef.current.setZoom(idealZoomForTier(btn.mode), { animate: true });
                  }
                }}
                className={`px-2.5 py-1.5 rounded-lg transition-colors ${
                  config.gridMode === btn.mode
                    ? 'bg-rose-600 text-white shadow-sm'
                    : 'text-slate-600 dark:text-slate-400'
                }`}
              >
                {btn.label}
              </button>
            ))}
          </div>
        </div>

        {/* Scale legend strip */}
        <div className="flex flex-wrap items-center gap-1.5 text-[11px]">
          <span className="text-slate-500 dark:text-slate-400 font-medium">Escala:</span>
          {HEX_TIERS_FINE_TO_COARSE.slice()
            .reverse()
            .map((t) => (
              <button
                key={t.id}
                type="button"
                onClick={() => mapRef.current?.setZoom(idealZoomForTier(t.id), { animate: true })}
                className={`px-2 py-0.5 rounded-md font-mono transition-colors ${
                  activeTier === t.id
                    ? 'bg-rose-600 text-white font-bold'
                    : 'bg-slate-100 dark:bg-slate-800 text-slate-600 dark:text-slate-400'
                }`}
              >
                {t.shortLabel}
              </button>
            ))}
        </div>

        {/* Toolbar */}
        <div className="flex flex-wrap items-center justify-between gap-2 text-xs">
          <div className="flex flex-wrap items-center gap-1.5">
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
                    ? 'border-rose-500 bg-rose-500/15 text-rose-700 dark:text-rose-300'
                    : 'border-slate-200 dark:border-slate-700 text-slate-600 dark:text-slate-400'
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
                  ? 'border-rose-500 bg-rose-600 text-white'
                  : 'border-slate-200 dark:border-slate-700 text-slate-700 dark:text-slate-300'
              }`}
            >
              <Pencil className="w-3.5 h-3.5" />
              Lápis
            </button>

            <button
              type="button"
              disabled={undoStack.length === 0}
              onClick={handleUndo}
              className="inline-flex items-center gap-1 px-2.5 py-1 rounded-lg border border-slate-200 dark:border-slate-700 text-slate-700 dark:text-slate-300 disabled:opacity-40 font-semibold"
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
                }}
                className={`px-2 py-0.5 rounded font-medium ${
                  paintMode === 'add' ? 'bg-rose-600 text-white' : 'text-slate-500'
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
                  paintMode === 'remove' ? 'bg-slate-700 text-white' : 'text-slate-500'
                }`}
              >
                − Remover
              </button>
            </div>
          </div>

          <div className="flex flex-wrap items-center gap-2">
            <span className="font-mono tabular-nums text-rose-600 dark:text-rose-400 font-semibold">
              {summary.positive} {summary.positive === 1 ? 'área' : 'áreas'} de risco
            </span>
            <button
              type="button"
              onClick={() => handleJump(SP_CENTER_LAT, SP_CENTER_LNG, 11)}
              className="inline-flex items-center gap-1 px-2.5 py-1 rounded-lg border border-slate-200 dark:border-slate-700 text-slate-700 dark:text-slate-300"
            >
              <Crosshair className="w-3.5 h-3.5" />
              SP Geral
            </button>
            {config.riskHexKeys.length > 0 && (
              <button
                type="button"
                onClick={() => setConfirmClearOpen(true)}
                className="inline-flex items-center gap-1 px-2.5 py-1 rounded-lg border border-rose-300 dark:border-rose-800 text-rose-600 dark:text-rose-400"
              >
                <Trash2 className="w-3.5 h-3.5" />
                Limpar
              </button>
            )}
          </div>
        </div>

        {savedNotice && (
          <div className="rounded-lg bg-rose-500/15 border border-rose-500/40 px-3 py-1.5 text-xs font-semibold text-rose-700 dark:text-rose-300">
            {savedNotice}
          </div>
        )}

        {/* Quick jumps */}
        <div className="flex items-center gap-1.5 overflow-x-auto pb-1">
          <MapPin className="w-3.5 h-3.5 text-slate-400 shrink-0" />
          {RISK_QUICK_SPOTS.map((spot) => (
            <button
              key={spot.name}
              type="button"
              onClick={() => handleJump(spot.lat, spot.lng, spot.zoom)}
              className="shrink-0 px-2.5 py-1 rounded-lg bg-slate-100 dark:bg-slate-800 hover:bg-rose-500/20 text-[11px] font-medium text-slate-700 dark:text-slate-300 transition-colors"
            >
              {spot.name}
            </button>
          ))}
        </div>

        {/* Map container */}
        <div
          className={
            isFullscreen
              ? 'fixed inset-0 z-[60] flex flex-col bg-slate-950 p-3 sm:p-4 gap-3'
              : 'space-y-0'
          }
        >
          {isFullscreen && (
            <div className="flex items-center justify-between rounded-xl border border-slate-800 bg-slate-900 px-3 py-2 text-xs text-white">
              <span className="font-bold text-rose-400">
                Área de Risco · {summary.positive} marcadas
              </span>
              <button
                type="button"
                onClick={() => setIsFullscreen(false)}
                className="inline-flex items-center gap-1.5 px-3 py-1.5 rounded-lg bg-rose-600 font-bold text-white"
              >
                <Minimize2 className="w-3.5 h-3.5" />
                Concluir ✓
              </button>
            </div>
          )}

          <div
            className={`relative rounded-xl overflow-hidden border border-rose-500/35 bg-slate-100 ${
              isFullscreen ? 'flex-1 min-h-0' : 'h-[480px] sm:h-[560px]'
            }`}
          >
            <div ref={containerRef} className="w-full h-full z-0" />

            {(pencilMode || activeStroke.length > 0) && mapRef.current && (
              <svg
                onPointerDown={handleDrawPointerDown}
                onPointerMove={handleDrawPointerMove}
                onPointerUp={handleDrawPointerUp}
                onPointerCancel={handleDrawPointerUp}
                className={`absolute inset-0 w-full h-full z-[390] touch-none select-none ${
                  pencilMode ? 'cursor-crosshair pointer-events-auto' : 'pointer-events-none'
                }`}
              >
                {activeStroke.length >= 2 && (
                  <polygon
                    points={activeStroke
                      .map(([lat, lng]) => {
                        const pt = mapRef.current!.latLngToContainerPoint([lat, lng]);
                        return `${pt.x},${pt.y}`;
                      })
                      .join(' ')}
                    fill="rgba(239, 68, 68, 0.28)"
                    stroke="#DC2626"
                    strokeWidth={3}
                  />
                )}
              </svg>
            )}

            <div className="absolute top-3 left-14 z-[400] px-2.5 py-1.5 rounded-lg bg-slate-900/85 text-white text-[11px] font-mono shadow-md border border-slate-700 pointer-events-none">
              Risco atual: <strong className="text-rose-400">{activeTierDef.label}</strong>
              {pencilMode && <span className="ml-2 text-rose-300">· Lápis</span>}
            </div>

            <button
              type="button"
              onClick={() => setIsFullscreen((v) => !v)}
              className="absolute top-3 right-3 z-[400] inline-flex items-center gap-1.5 px-3 py-1.5 rounded-lg bg-slate-900/90 hover:bg-slate-800 text-white text-xs font-semibold shadow-md border border-slate-700"
            >
              {isFullscreen ? (
                <>
                  <Minimize2 className="w-3.5 h-3.5 text-rose-400" />
                  Reduzir
                </>
              ) : (
                <>
                  <Maximize2 className="w-3.5 h-3.5 text-rose-400" />
                  Tela cheia
                </>
              )}
            </button>

            {needsZoomIn && (
              <div className="absolute bottom-3 left-1/2 -translate-x-1/2 z-[400] flex items-center gap-2 px-3 py-2 rounded-xl bg-slate-900/90 text-white text-xs shadow-lg border border-slate-700">
                <span>Aproxime para ver a grade de {activeTierDef.shortLabel}</span>
                <button
                  type="button"
                  onClick={() => mapRef.current?.setZoom(idealZoomForTier(activeTier), { animate: true })}
                  className="inline-flex items-center gap-1 px-2.5 py-1 rounded-lg bg-rose-600 font-semibold"
                >
                  <ZoomIn className="w-3.5 h-3.5" />
                  Aproximar
                </button>
              </div>
            )}
          </div>
        </div>
      </section>

      <ConfirmActionModal
        open={confirmClearOpen}
        title="Limpar áreas de risco"
        message={`Deseja remover todas as ${summary.positive} áreas de risco demarcadas no mapa?`}
        confirmLabel="Limpar tudo"
        onCancel={() => setConfirmClearOpen(false)}
        onConfirm={() => {
          pushUndo(config.riskHexKeys);
          onChange({ ...config, riskHexKeys: [] });
          setConfirmClearOpen(false);
        }}
      />
    </div>
  );
}
