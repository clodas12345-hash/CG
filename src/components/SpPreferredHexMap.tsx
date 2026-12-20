import L from 'leaflet';
import 'leaflet/dist/leaflet.css';
import {
  CheckCircle2,
  Crosshair,
  Hexagon,
  MapPin,
  ShieldCheck,
  Trash2,
  ZoomIn,
} from 'lucide-react';
import { useEffect, useMemo, useRef, useState } from 'react';
import type { AutoAcceptConfig, AutoAcceptRegionMode, HexGridMode } from '../types/ride';
import {
  axialToLatLng,
  buildHexVertices,
  getBrushHexKeys,
  latLngToAxial,
  makeHexKey,
  parseHexKey,
  SP_CENTER_LAT,
  SP_CENTER_LNG,
  SP_NEIGHBORHOODS,
} from '../utils/spHexGrid';

interface SpPreferredHexMapProps {
  config: AutoAcceptConfig;
  onChange: (next: AutoAcceptConfig) => void;
}

const REGION_MODES: Array<{ id: AutoAcceptRegionMode; label: string }> = [
  { id: 'origin', label: 'Embarque' },
  { id: 'dest', label: 'Destino' },
  { id: 'either', label: 'Embarque ou Destino' },
  { id: 'both', label: 'Embarque e Destino' },
];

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

  const [currentZoom, setCurrentZoom] = useState<number>(12);
  const [paintMode, setPaintMode] = useState<'add' | 'remove'>('add');
  const paintModeRef = useRef(paintMode);
  paintModeRef.current = paintMode;

  const preferredSet = useMemo(
    () => new Set(config.preferredHexKeys),
    [config.preferredHexKeys]
  );

  const count500m2 = useMemo(
    () => config.preferredHexKeys.filter((k) => k.startsWith('a:')).length,
    [config.preferredHexKeys]
  );
  const count500m = useMemo(
    () => config.preferredHexKeys.filter((k) => k.startsWith('z:')).length,
    [config.preferredHexKeys]
  );

  const applyHexClick = (lat: number, lng: number) => {
    const cur = configRef.current;
    const mode = cur.gridMode;
    const { q, r } = latLngToAxial(lat, lng, mode);
    const affected = getBrushHexKeys(mode, q, r, brushRef.current);
    const nextSet = new Set(cur.preferredHexKeys);
    const centerKey = makeHexKey(mode, q, r);
    const shouldAdd =
      brushRef.current === 0 ? !nextSet.has(centerKey) : paintModeRef.current === 'add';

    for (const key of affected) {
      if (shouldAdd) {
        if (nextSet.size < 4000) nextSet.add(key);
      } else {
        nextSet.delete(key);
      }
    }
    onChange({
      ...cur,
      preferredHexKeys: Array.from(nextSet),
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
    const mode = cur.gridMode;
    const zoom = map.getZoom();
    setCurrentZoom(zoom);
    const bounds = map.getBounds();
    const selSet = new Set(cur.preferredHexKeys);

    // 1) Renderiza hexágonos selecionados visíveis (sempre visíveis mesmo em zoom baixo)
    const minZoomForPoly = mode === 'a' ? 16.5 : 11;
    let drawnSelected = 0;
    for (const key of cur.preferredHexKeys) {
      const parsed = parseHexKey(key);
      if (!parsed) continue;
      const [cLat, cLng] = axialToLatLng(parsed.q, parsed.r, parsed.mode);
      if (!bounds.pad(0.25).contains([cLat, cLng])) continue;

      const isAreaMode = parsed.mode === 'a';
      const showPoly = isAreaMode ? zoom >= 16.5 : zoom >= 11;
      if (showPoly && drawnSelected < 450) {
        L.polygon(buildHexVertices(cLat, cLng, parsed.mode), {
          color: isAreaMode ? '#047857' : '#059669',
          weight: isAreaMode ? 1.5 : 1.8,
          fillColor: isAreaMode ? '#10B981' : '#34D399',
          fillOpacity: isAreaMode ? 0.45 : 0.34,
          interactive: false,
        }).addTo(selectedLayer);
        drawnSelected++;
      } else if (drawnSelected < 350) {
        L.circleMarker([cLat, cLng], {
          radius: isAreaMode ? 4 : 6,
          color: '#065F46',
          weight: 1.5,
          fillColor: '#10B981',
          fillOpacity: 0.78,
          interactive: false,
        }).addTo(selectedLayer);
        drawnSelected++;
      }
    }

    // 2) Renderiza a grade hexagonal da área visível (com limite seguro para fluidez total)
    if (zoom < minZoomForPoly) return;

    const nw = latLngToAxial(bounds.getNorth(), bounds.getWest(), mode);
    const se = latLngToAxial(bounds.getSouth(), bounds.getEast(), mode);
    const ne = latLngToAxial(bounds.getNorth(), bounds.getEast(), mode);
    const sw = latLngToAxial(bounds.getSouth(), bounds.getWest(), mode);

    const minQ = Math.min(nw.q, se.q, ne.q, sw.q) - 1;
    const maxQ = Math.max(nw.q, se.q, ne.q, sw.q) + 1;
    const minR = Math.min(nw.r, se.r, ne.r, sw.r) - 1;
    const maxR = Math.max(nw.r, se.r, ne.r, sw.r) + 1;

    const maxCells = 420;
    let count = 0;
    for (let r = minR; r <= maxR && count < maxCells; r++) {
      for (let q = minQ; q <= maxQ && count < maxCells; q++) {
        const [cLat, cLng] = axialToLatLng(q, r, mode);
        if (!bounds.pad(0.05).contains([cLat, cLng])) continue;
        const key = makeHexKey(mode, q, r);
        if (selSet.has(key)) continue;

        L.polygon(buildHexVertices(cLat, cLng, mode), {
          color: '#334155',
          weight: mode === 'a' ? 0.75 : 0.9,
          opacity: 0.35,
          fillColor: '#94A3B8',
          fillOpacity: 0.04,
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
      zoom: 12,
      minZoom: 10,
      maxZoom: 19,
      zoomControl: true,
    });

    L.tileLayer('https://{s}.tile.openstreetmap.org/{z}/{x}/{y}.png', {
      attribution: '© OpenStreetMap',
      maxZoom: 19,
    }).addTo(map);

    gridLayerRef.current = L.layerGroup().addTo(map);
    selectedLayerRef.current = L.layerGroup().addTo(map);
    mapRef.current = map;

    map.on('click', (e: L.LeafletMouseEvent) => {
      applyHexClick(e.latlng.lat, e.latlng.lng);
    });
    map.on('moveend zoomend', () => {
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
    renderOverlays();
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [config.gridMode, config.preferredHexKeys]);

  const handleSwitchMode = (mode: HexGridMode) => {
    onChange({ ...config, gridMode: mode });
    const map = mapRef.current;
    if (!map) return;
    if (mode === 'a' && map.getZoom() < 17) {
      map.setZoom(17, { animate: true });
    } else if (mode === 'z' && map.getZoom() > 14) {
      map.setZoom(12, { animate: true });
    }
  };

  const handleJumpNeighborhood = (lat: number, lng: number) => {
    const map = mapRef.current;
    if (!map) return;
    const targetZoom = config.gridMode === 'a' ? 17 : 13;
    map.setView([lat, lng], targetZoom, { animate: true });
  };

  const handleZoomFor500m2 = () => {
    const map = mapRef.current;
    if (!map) return;
    map.setZoom(17, { animate: true });
  };

  const needsZoomIn =
    (config.gridMode === 'a' && currentZoom < 16.5) ||
    (config.gridMode === 'z' && currentZoom < 11);

  return (
    <div className="space-y-5">
      {/* Interactive São Paulo Hexagonal Map Card */}
      <section className="rounded-2xl border border-slate-200 dark:border-slate-800 bg-white dark:bg-slate-900 p-4 sm:p-5 space-y-4">
        <div className="flex flex-wrap items-start justify-between gap-3">
          <div>
            <h2 className="text-base sm:text-lg font-semibold text-slate-900 dark:text-white flex items-center gap-2">
              <Hexagon className="w-5 h-5 text-emerald-500" />
              Mapa Hexagonal de São Paulo
            </h2>
            <p className="text-xs text-slate-500 dark:text-slate-400 mt-0.5">
              Toque no mapa para marcar suas regiões preferidas de aceite automático.{' '}
              {config.gridMode === 'a'
                ? 'Modo 500 m² exato (lado ~13,9 m, precisão por rua).'
                : 'Modo zona 500 m (fácil marcar bairros inteiros).'}
            </p>
          </div>

          <div className="flex items-center gap-2">
            <div className="inline-flex p-1 rounded-xl bg-slate-100 dark:bg-slate-800 text-xs font-semibold">
              <button
                type="button"
                onClick={() => handleSwitchMode('a')}
                className={`px-3 py-1.5 rounded-lg transition-colors ${
                  config.gridMode === 'a'
                    ? 'bg-emerald-600 text-white shadow-sm'
                    : 'text-slate-600 dark:text-slate-400'
                }`}
              >
                500 m²
              </button>
              <button
                type="button"
                onClick={() => handleSwitchMode('z')}
                className={`px-3 py-1.5 rounded-lg transition-colors ${
                  config.gridMode === 'z'
                    ? 'bg-emerald-600 text-white shadow-sm'
                    : 'text-slate-600 dark:text-slate-400'
                }`}
              >
                500 m (Bairro)
              </button>
            </div>
          </div>
        </div>

        {/* Toolbar: Brush + Action + Quick Jump */}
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
                onClick={() => setBrushRadius(b.r)}
                className={`px-2.5 py-1 rounded-lg border font-medium transition-colors ${
                  brushRadius === b.r
                    ? 'border-emerald-500 bg-emerald-500/15 text-emerald-700 dark:text-emerald-300'
                    : 'border-slate-200 dark:border-slate-700 text-slate-600 dark:text-slate-400'
                }`}
              >
                {b.label}
              </button>
            ))}

            {brushRadius > 0 && (
              <div className="inline-flex ml-1 p-0.5 rounded-lg bg-slate-100 dark:bg-slate-800">
                <button
                  type="button"
                  onClick={() => setPaintMode('add')}
                  className={`px-2 py-0.5 rounded font-medium ${
                    paintMode === 'add'
                      ? 'bg-emerald-600 text-white'
                      : 'text-slate-500'
                  }`}
                >
                  Marcar
                </button>
                <button
                  type="button"
                  onClick={() => setPaintMode('remove')}
                  className={`px-2 py-0.5 rounded font-medium ${
                    paintMode === 'remove'
                      ? 'bg-rose-600 text-white'
                      : 'text-slate-500'
                  }`}
                >
                  Apagar
                </button>
              </div>
            )}
          </div>

          <div className="flex items-center gap-2">
            <span className="font-mono tabular-nums text-emerald-600 dark:text-emerald-400 font-semibold">
              {preferredSet.size} selecionados
              {count500m2 > 0 && count500m > 0
                ? ` (${count500m2}×500m² · ${count500m}×500m)`
                : ''}
            </span>
            <button
              type="button"
              onClick={() => handleJumpNeighborhood(SP_CENTER_LAT, SP_CENTER_LNG)}
              className="inline-flex items-center gap-1 px-2.5 py-1 rounded-lg border border-slate-200 dark:border-slate-700 text-slate-700 dark:text-slate-300 hover:bg-slate-100 dark:hover:bg-slate-800"
            >
              <Crosshair className="w-3.5 h-3.5" />
              Centro SP
            </button>
            {preferredSet.size > 0 && (
              <button
                type="button"
                onClick={() => onChange({ ...config, preferredHexKeys: [] })}
                className="inline-flex items-center gap-1 px-2.5 py-1 rounded-lg border border-rose-300 dark:border-rose-800 text-rose-600 dark:text-rose-400 hover:bg-rose-50 dark:hover:bg-rose-950/50"
              >
                <Trash2 className="w-3.5 h-3.5" />
                Limpar
              </button>
            )}
          </div>
        </div>

        {/* Neighborhood Quick-Jump Strip */}
        <div className="flex items-center gap-1.5 overflow-x-auto pb-1">
          <MapPin className="w-3.5 h-3.5 text-slate-400 shrink-0" />
          {SP_NEIGHBORHOODS.map((n) => (
            <button
              key={n.name}
              type="button"
              onClick={() => handleJumpNeighborhood(n.lat, n.lng)}
              className="shrink-0 px-2.5 py-1 rounded-lg bg-slate-100 dark:bg-slate-800 hover:bg-emerald-500/20 text-[11px] font-medium text-slate-700 dark:text-slate-300 transition-colors"
            >
              {n.name}
            </button>
          ))}
        </div>

        {/* Map Container */}
        <div className="relative rounded-xl overflow-hidden border border-slate-300 dark:border-slate-700 h-[380px] sm:h-[430px] bg-slate-100">
          <div ref={containerRef} className="w-full h-full z-0" />

          {needsZoomIn && (
            <div className="absolute bottom-3 left-1/2 -translate-x-1/2 z-[400] flex items-center gap-2 px-3 py-2 rounded-xl bg-slate-900/90 text-white text-xs shadow-lg border border-slate-700">
              <span>
                {config.gridMode === 'a'
                  ? 'Aproxime para ver a grade exata de 500 m²'
                  : 'Aproxime um pouco para ver a grade de 500 m'}
              </span>
              <button
                type="button"
                onClick={handleZoomFor500m2}
                className="inline-flex items-center gap-1 px-2.5 py-1 rounded-lg bg-emerald-600 hover:bg-emerald-500 font-semibold"
              >
                <ZoomIn className="w-3.5 h-3.5" />
                Aproximar
              </button>
            </div>
          )}
        </div>
      </section>

      {/* Auto-Accept Criteria Panel */}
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
                No app Android, aceita automaticamente corridas verdes que atingirem suas metas e estiverem nos hexágonos marcados.
              </p>
            </div>
          </div>

          <button
            type="button"
            onClick={() => onChange({ ...config, enabled: !config.enabled })}
            className={`px-4 py-2 rounded-xl text-xs font-bold transition-colors ${
              config.enabled
                ? 'bg-emerald-600 hover:bg-emerald-500 text-white'
                : 'bg-slate-200 dark:bg-slate-800 text-slate-700 dark:text-slate-300'
            }`}
          >
            {config.enabled ? 'Ativo ✓' : 'Desativado'}
          </button>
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
              Exigir hexágono preferido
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

          <div className="flex items-center gap-3">
            {(['Uber', '99', 'InDrive'] as const).map((app) => (
              <label
                key={app}
                className="inline-flex items-center gap-1.5 font-medium text-slate-700 dark:text-slate-300 cursor-pointer"
              >
                <input
                  type="checkbox"
                  checked={config.apps[app]}
                  onChange={(e) =>
                    onChange({
                      ...config,
                      apps: { ...config.apps, [app]: e.target.checked },
                    })
                  }
                  className="rounded border-slate-400 text-emerald-600"
                />
                {app}
              </label>
            ))}
          </div>
        </div>

        {config.enabled && config.requireRegion && preferredSet.size === 0 && (
          <div className="rounded-xl border border-amber-400/50 bg-amber-500/10 px-3 py-2 text-xs text-amber-800 dark:text-amber-300 flex items-center gap-2">
            <CheckCircle2 className="w-4 h-4 shrink-0" />
            <span>
              Marque pelo menos 1 hexágono no mapa acima. Por segurança, o aceite automático não dispara sem nenhuma região selecionada.
            </span>
          </div>
        )}
      </section>
    </div>
  );
}
