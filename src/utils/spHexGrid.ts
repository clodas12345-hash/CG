import type { HexGridMode, HexTierId } from '../types/ride';

export const SP_CENTER_LAT = -23.5505;
export const SP_CENTER_LNG = -46.6333;

// Hexágono regular de EXATAMENTE 500 m²: A = (3√3 / 2) * s² -> s = sqrt(2*500 / (3√3)) ≈ 13.8726 m
export const HEX_500M2_SIDE_METERS = Math.sqrt((2 * 500) / (3 * Math.sqrt(3)));
export const HEX_500M2_SPACING_METERS = HEX_500M2_SIDE_METERS * Math.sqrt(3);

// Grade de 500 m entre centros (usada no Mapa de Calor e compatível com seleções anteriores)
export const HEX_500M_SPACING_METERS = 500.0;

export interface HexTierDef {
  id: HexTierId;
  spacingMeters: number;
  label: string;
  shortLabel: string;
  kind: 'micro' | 'bairro' | 'macro';
}

// Ordenado do MAIS FINO (micro) para o MAIS AMPLO (macro)
export const HEX_TIERS_FINE_TO_COARSE: HexTierDef[] = [
  {
    id: 'a',
    spacingMeters: HEX_500M2_SPACING_METERS,
    label: '500 m² exato (Rua)',
    shortLabel: '500 m²',
    kind: 'micro',
  },
  {
    id: 'b',
    spacingMeters: 150.0,
    label: '150 m (Quarteirão)',
    shortLabel: '150 m',
    kind: 'micro',
  },
  {
    id: 'z',
    spacingMeters: HEX_500M_SPACING_METERS,
    label: '500 m (Bairro)',
    shortLabel: '500 m',
    kind: 'bairro',
  },
  {
    id: 'c',
    spacingMeters: 1000.0,
    label: '1 km (Setor)',
    shortLabel: '1 km',
    kind: 'bairro',
  },
  {
    id: 'd',
    spacingMeters: 2500.0,
    label: '2,5 km (Região)',
    shortLabel: '2,5 km',
    kind: 'macro',
  },
  {
    id: 'e',
    spacingMeters: 6000.0,
    label: '6 km (Macro / Serra)',
    shortLabel: '6 km',
    kind: 'macro',
  },
];

const TIER_MAP: Record<HexTierId, HexTierDef> = HEX_TIERS_FINE_TO_COARSE.reduce(
  (acc, item) => {
    acc[item.id] = item;
    return acc;
  },
  {} as Record<HexTierId, HexTierDef>
);

export const SP_NEIGHBORHOODS: Array<{ name: string; lat: number; lng: number; zoom?: number }> = [
  { name: 'Centro', lat: -23.5505, lng: -46.6333, zoom: 12 },
  { name: 'Serra Cantareira', lat: -23.4375, lng: -46.6365, zoom: 10 },
  { name: 'Guarulhos', lat: -23.4543, lng: -46.5333, zoom: 10.5 },
  { name: 'Paulista', lat: -23.5614, lng: -46.6559, zoom: 13.5 },
  { name: 'Pinheiros', lat: -23.5673, lng: -46.6939, zoom: 13.5 },
  { name: 'Tatuapé', lat: -23.5401, lng: -46.5766, zoom: 13 },
  { name: 'Penha', lat: -23.5249, lng: -46.5442, zoom: 13 },
  { name: 'Moema', lat: -23.6012, lng: -46.6657, zoom: 13.5 },
  { name: 'Vila Mariana', lat: -23.5892, lng: -46.6347, zoom: 13.5 },
  { name: 'Santana', lat: -23.5028, lng: -46.6258, zoom: 13 },
  { name: 'Barra Funda', lat: -23.5256, lng: -46.6673, zoom: 13 },
  { name: 'Itaquera', lat: -23.5425, lng: -46.4562, zoom: 12.5 },
  { name: 'Morumbi', lat: -23.6001, lng: -46.7165, zoom: 13 },
  { name: 'Congonhas', lat: -23.6261, lng: -46.6564, zoom: 13 },
  { name: 'Mairiporã', lat: -23.3189, lng: -46.5869, zoom: 10 },
];

export function isValidHexTier(value: string): value is HexTierId {
  return value in TIER_MAP;
}

export function getTierDef(tier: HexTierId): HexTierDef {
  return TIER_MAP[tier];
}

export function tierIndexFineToCoarse(tier: HexTierId): number {
  return HEX_TIERS_FINE_TO_COARSE.findIndex((t) => t.id === tier);
}

/**
 * Escolhe o tamanho ideal do hexágono conforme o zoom:
 * Zoom afastado -> Macro (6 km / 2,5 km) para selecionar uma região inteira como a Serra de uma só vez.
 * Zoom aproximado -> Micro (150 m / 500 m² exato) para precisão rua a rua.
 */
export function resolveTierForZoom(zoom: number): HexTierId {
  if (zoom < 10.3) return 'e';
  if (zoom < 11.7) return 'd';
  if (zoom < 13.0) return 'c';
  if (zoom < 14.3) return 'z';
  if (zoom < 16.2) return 'b';
  return 'a';
}

export function resolveActiveTier(mode: HexGridMode, zoom: number): HexTierId {
  return mode === 'auto' ? resolveTierForZoom(zoom) : mode;
}

export function minZoomForTier(tier: HexTierId): number {
  switch (tier) {
    case 'e':
      return 8.5;
    case 'd':
      return 9.5;
    case 'c':
      return 11.0;
    case 'z':
      return 12.2;
    case 'b':
      return 13.6;
    case 'a':
      return 15.8;
  }
}

export function idealZoomForTier(tier: HexTierId): number {
  switch (tier) {
    case 'e':
      return 9.8;
    case 'd':
      return 11.0;
    case 'c':
      return 12.3;
    case 'z':
      return 13.6;
    case 'b':
      return 15.0;
    case 'a':
      return 17.2;
  }
}

export function spacingForMode(mode: HexTierId): number {
  return TIER_MAP[mode].spacingMeters;
}

export function latLngToAxial(
  lat: number,
  lng: number,
  tier: HexTierId
): { q: number; r: number } {
  const spacing = spacingForMode(tier);
  const metersPerDegLat = 111320.0;
  const metersPerDegLng =
    111320.0 * Math.max(0.1, Math.cos((SP_CENTER_LAT * Math.PI) / 180));
  const x = (lng - SP_CENTER_LNG) * metersPerDegLng;
  const y = (lat - SP_CENTER_LAT) * metersPerDegLat;
  const size = spacing / Math.sqrt(3);

  const fracQ = ((Math.sqrt(3) / 3) * x - (1 / 3) * y) / size;
  const fracR = ((2 / 3) * y) / size;
  const fracS = -fracQ - fracR;

  let q = Math.round(fracQ);
  let r = Math.round(fracR);
  const s = Math.round(fracS);

  const qDiff = Math.abs(q - fracQ);
  const rDiff = Math.abs(r - fracR);
  const sDiff = Math.abs(s - fracS);

  if (qDiff > rDiff && qDiff > sDiff) {
    q = -r - s;
  } else if (rDiff > sDiff) {
    r = -q - s;
  }

  return { q, r };
}

export function axialToLatLng(
  q: number,
  r: number,
  tier: HexTierId
): [number, number] {
  const spacing = spacingForMode(tier);
  const metersPerDegLat = 111320.0;
  const metersPerDegLng =
    111320.0 * Math.max(0.1, Math.cos((SP_CENTER_LAT * Math.PI) / 180));
  const size = spacing / Math.sqrt(3);
  const x = size * (Math.sqrt(3) * q + (Math.sqrt(3) / 2) * r);
  const y = size * (1.5 * r);
  return [SP_CENTER_LAT + y / metersPerDegLat, SP_CENTER_LNG + x / metersPerDegLng];
}

export function makeHexKey(tier: HexTierId, q: number, r: number): string {
  return `${tier}:${q}:${r}`;
}

export function makeExclusionKey(key: string): string {
  return key.startsWith('!') ? key : `!${key}`;
}

export function parseHexKey(
  rawKey: string
): { tier: HexTierId; q: number; r: number; excluded: boolean; baseKey: string } | null {
  const excluded = rawKey.startsWith('!');
  const baseKey = excluded ? rawKey.slice(1) : rawKey;
  const parts = baseKey.split(':');
  if (parts.length !== 3) return null;
  if (!isValidHexTier(parts[0])) return null;
  const q = Number(parts[1]);
  const r = Number(parts[2]);
  if (!Number.isInteger(q) || !Number.isInteger(r)) return null;
  return { tier: parts[0], q, r, excluded, baseKey };
}

export function buildHexVertices(
  centerLat: number,
  centerLng: number,
  tier: HexTierId
): Array<[number, number]> {
  const spacing = spacingForMode(tier);
  const metersPerDegLat = 111320.0;
  const metersPerDegLng =
    111320.0 * Math.max(0.1, Math.cos((centerLat * Math.PI) / 180));
  const radius = (spacing / Math.sqrt(3)) * 0.985;
  const pts: Array<[number, number]> = [];
  for (let i = 0; i < 6; i++) {
    const angle = ((60 * i - 30) * Math.PI) / 180;
    const dx = radius * Math.cos(angle);
    const dy = radius * Math.sin(angle);
    pts.push([centerLat + dy / metersPerDegLat, centerLng + dx / metersPerDegLng]);
  }
  return pts;
}

export function getBrushHexKeys(
  tier: HexTierId,
  centerQ: number,
  centerR: number,
  ringRadius: number
): string[] {
  const out: string[] = [];
  for (let dq = -ringRadius; dq <= ringRadius; dq++) {
    const rMin = Math.max(-ringRadius, -dq - ringRadius);
    const rMax = Math.min(ringRadius, -dq + ringRadius);
    for (let dr = rMin; dr <= rMax; dr++) {
      out.push(makeHexKey(tier, centerQ + dq, centerR + dr));
    }
  }
  return out;
}

/**
 * Avalia do nível MAIS FINO (micro 500 m²) até o MAIS AMPLO (macro 6 km):
 * o primeiro match define se o ponto está dentro (chave positiva) ou recortado fora (!chave).
 */
export function isPointInPreferredHexes(
  lat: number,
  lng: number,
  preferredKeys: Set<string>,
  skipTierOrFiner?: HexTierId
): boolean {
  if (preferredKeys.size === 0) return false;
  const startIdx = skipTierOrFiner ? tierIndexFineToCoarse(skipTierOrFiner) + 1 : 0;
  for (let i = startIdx; i < HEX_TIERS_FINE_TO_COARSE.length; i++) {
    const tier = HEX_TIERS_FINE_TO_COARSE[i].id;
    const { q, r } = latLngToAxial(lat, lng, tier);
    const base = makeHexKey(tier, q, r);
    if (preferredKeys.has(`!${base}`)) return false;
    if (preferredKeys.has(base)) return true;
  }
  return false;
}

/**
 * Aplica pintura/recorte de forma inteligente entre camadas macro e micro.
 */
export function applyBrushToPreferredKeys(
  currentKeys: string[],
  tier: HexTierId,
  centerQ: number,
  centerR: number,
  brushRadius: number,
  paintMode: 'add' | 'remove',
  maxTotalKeys = 4000
): string[] {
  const nextSet = new Set(currentKeys);
  const [tapLat, tapLng] = axialToLatLng(centerQ, centerR, tier);
  const shouldAdd =
    brushRadius === 0
      ? !isPointInPreferredHexes(tapLat, tapLng, nextSet)
      : paintMode === 'add';

  const affected = getBrushHexKeys(tier, centerQ, centerR, brushRadius);
  const myIdx = tierIndexFineToCoarse(tier);

  for (const key of affected) {
    const parsed = parseHexKey(key);
    if (!parsed) continue;
    const [hcLat, hcLng] = axialToLatLng(parsed.q, parsed.r, tier);
    const exclKey = makeExclusionKey(key);

    if (shouldAdd) {
      nextSet.delete(exclKey);
      // Limpa recortes mais finos dentro deste hexágono recém-pintado
      if (myIdx > 0) {
        for (const existing of Array.from(nextSet)) {
          if (!existing.startsWith('!')) continue;
          const ep = parseHexKey(existing);
          if (!ep) continue;
          if (tierIndexFineToCoarse(ep.tier) < myIdx) {
            const [eLat, eLng] = axialToLatLng(ep.q, ep.r, ep.tier);
            const owner = latLngToAxial(eLat, eLng, tier);
            if (owner.q === parsed.q && owner.r === parsed.r) {
              nextSet.delete(existing);
            }
          }
        }
      }
      if (!isPointInPreferredHexes(hcLat, hcLng, nextSet, tier)) {
        if (nextSet.size < maxTotalKeys) nextSet.add(key);
      }
    } else {
      nextSet.delete(key);
      // Se um hexágono macro maior ainda cobrir esta área, cria um recorte fino (!chave)
      if (isPointInPreferredHexes(hcLat, hcLng, nextSet, tier)) {
        if (nextSet.size < maxTotalKeys) nextSet.add(exclKey);
      } else {
        nextSet.delete(exclKey);
      }
    }
  }

  return Array.from(nextSet);
}

export function summarizePreferredKeys(keys: string[]): {
  positive: number;
  excluded: number;
  macro: number;
  bairro: number;
  micro: number;
} {
  let positive = 0;
  let excluded = 0;
  let macro = 0;
  let bairro = 0;
  let micro = 0;
  for (const k of keys) {
    const p = parseHexKey(k);
    if (!p) continue;
    if (p.excluded) {
      excluded++;
      continue;
    }
    positive++;
    const def = TIER_MAP[p.tier];
    if (def.kind === 'macro') macro++;
    else if (def.kind === 'bairro') bairro++;
    else micro++;
  }
  return { positive, excluded, macro, bairro, micro };
}
