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
    if (preferredKeys.has(base) || preferredKeys.has(`!${base}`)) return true;
  }
  return false;
}

const HEX_AXIAL_DIRS: ReadonlyArray<[number, number]> = [
  [1, 0],
  [1, -1],
  [0, -1],
  [-1, 0],
  [-1, 1],
  [0, 1],
];

function hexAxialDistance(q1: number, r1: number, q2: number, r2: number): number {
  const dq = q1 - q2;
  const dr = r1 - r2;
  return (Math.abs(dq) + Math.abs(dq + dr) + Math.abs(dr)) / 2;
}

function maxBridgeStepsForTier(tier: HexTierId): number {
  switch (tier) {
    case 'a':
      return 10;
    case 'b':
      return 8;
    case 'z':
      return 6;
    case 'c':
      return 5;
    case 'd':
      return 4;
    case 'e':
      return 3;
  }
}

function isCoveredByCoarserGreen(
  q: number,
  r: number,
  tier: HexTierId,
  keySet: Set<string>
): boolean {
  const idx = tierIndexFineToCoarse(tier);
  if (idx < 0 || idx >= HEX_TIERS_FINE_TO_COARSE.length - 1) return false;
  const [lat, lng] = axialToLatLng(q, r, tier);
  for (let i = idx + 1; i < HEX_TIERS_FINE_TO_COARSE.length; i++) {
    const ct = HEX_TIERS_FINE_TO_COARSE[i].id;
    const { q: cq, r: cr } = latLngToAxial(lat, lng, ct);
    if (keySet.has(makeHexKey(ct, cq, cr))) return true;
  }
  return false;
}

function buildHexComponents(cells: Map<string, [number, number]>): Array<Array<[number, number]>> {
  const visited = new Set<string>();
  const comps: Array<Array<[number, number]>> = [];
  for (const [k, start] of cells.entries()) {
    if (visited.has(k)) continue;
    visited.add(k);
    const comp: Array<[number, number]> = [];
    const queue: Array<[number, number]> = [start];
    let head = 0;
    while (head < queue.length) {
      const cur = queue[head++];
      comp.push(cur);
      for (const [dq, dr] of HEX_AXIAL_DIRS) {
        const nq = cur[0] + dq;
        const nr = cur[1] + dr;
        const nk = `${nq},${nr}`;
        if (cells.has(nk) && !visited.has(nk)) {
          visited.add(nk);
          queue.push([nq, nr]);
        }
      }
    }
    comps.push(comp);
  }
  return comps;
}

/**
 * 1) Ativa todos os pontos vermelhos (!tier:q:r) como área verde ativa.
 * 2) Junta hexágonos não colados (na mesma escala ou encostando na área macro próxima)
 *    e fecha lacunas cercadas por verde.
 */
export function healAndJoinPreferredHexKeys(
  rawKeys: string[],
  maxTotalKeys = 4000
): string[] {
  const keySet = new Set<string>();
  for (const rk of rawKeys) {
    const parsed = parseHexKey(rk);
    if (!parsed) continue;
    keySet.add(makeHexKey(parsed.tier, parsed.q, parsed.r));
  }
  if (keySet.size === 0) return [];

  for (let tIdx = HEX_TIERS_FINE_TO_COARSE.length - 1; tIdx >= 0; tIdx--) {
    if (keySet.size >= maxTotalKeys) break;
    const tier = HEX_TIERS_FINE_TO_COARSE[tIdx].id;
    const cells = new Map<string, [number, number]>();
    for (const k of keySet) {
      const p = parseHexKey(k);
      if (p && p.tier === tier) {
        cells.set(`${p.q},${p.r}`, [p.q, p.r]);
      }
    }
    if (cells.size === 0) continue;

    // A) Juntar componentes separados na mesma escala dentro do alcance local
    const maxBridge = maxBridgeStepsForTier(tier);
    let comps = buildHexComponents(cells);
    while (comps.length > 1 && keySet.size < maxTotalKeys) {
      let bestA: [number, number] | null = null;
      let bestB: [number, number] | null = null;
      let bestDist = maxBridge + 1;
      for (let i = 0; i < comps.length; i++) {
        const c1 = comps[i];
        for (let j = i + 1; j < comps.length; j++) {
          const c2 = comps[j];
          for (const a of c1) {
            for (const b of c2) {
              const d = hexAxialDistance(a[0], a[1], b[0], b[1]);
              if (d < bestDist) {
                bestDist = d;
                bestA = a;
                bestB = b;
                if (d <= 2) break;
              }
            }
            if (bestDist <= 2) break;
          }
        }
      }
      if (!bestA || !bestB || bestDist <= 1) break;
      const [aq, ar] = bestA;
      const [bq, br] = bestB;
      const aS = -aq - ar;
      const bS = -bq - br;
      for (let step = 1; step < bestDist; step++) {
        const frac = step / bestDist;
        const fq = aq + (bq - aq) * frac + 1e-6;
        const fr = ar + (br - ar) * frac + 1e-6;
        const fs = aS + (bS - aS) * frac - 2e-6;
        let rq = Math.round(fq);
        let rr = Math.round(fr);
        const rs = Math.round(fs);
        const qd = Math.abs(rq - fq);
        const rd = Math.abs(rr - fr);
        const sd = Math.abs(rs - fs);
        if (qd > rd && qd > sd) {
          rq = -rr - rs;
        } else if (rd > sd) {
          rr = -rq - rs;
        }
        const cellKey = `${rq},${rr}`;
        if (!cells.has(cellKey)) {
          cells.set(cellKey, [rq, rr]);
          if (!isCoveredByCoarserGreen(rq, rr, tier, keySet) && keySet.size < maxTotalKeys) {
            keySet.add(makeHexKey(tier, rq, rr));
          }
        }
      }
      comps = buildHexComponents(cells);
    }

    // B) Colar grupos finos até a borda da área macro próxima (até 4 hexágonos)
    if (tIdx < HEX_TIERS_FINE_TO_COARSE.length - 1) {
      for (const comp of buildHexComponents(cells)) {
        if (keySet.size >= maxTotalKeys) break;
        const alreadyTouchesCoarser = comp.some(
          ([cq, cr]) =>
            isCoveredByCoarserGreen(cq, cr, tier, keySet) ||
            HEX_AXIAL_DIRS.some(([dq, dr]) =>
              isCoveredByCoarserGreen(cq + dq, cr + dr, tier, keySet)
            )
        );
        if (alreadyTouchesCoarser) continue;

        const parent = new Map<string, [number, number] | null>();
        const distMap = new Map<string, number>();
        const queue: Array<[number, number]> = [];
        for (const c of comp) {
          const ck = `${c[0]},${c[1]}`;
          parent.set(ck, null);
          distMap.set(ck, 0);
          queue.push(c);
        }
        let bridgeEnd: [number, number] | null = null;
        let head = 0;
        while (head < queue.length && !bridgeEnd) {
          const cur = queue[head++];
          const dist = distMap.get(`${cur[0]},${cur[1]}`) ?? 0;
          if (dist >= 4) continue;
          for (const [dq, dr] of HEX_AXIAL_DIRS) {
            const nq = cur[0] + dq;
            const nr = cur[1] + dr;
            const nk = `${nq},${nr}`;
            if (parent.has(nk)) continue;
            parent.set(nk, cur);
            distMap.set(nk, dist + 1);
            if (isCoveredByCoarserGreen(nq, nr, tier, keySet)) {
              bridgeEnd = cur;
              break;
            }
            queue.push([nq, nr]);
          }
        }
        let walk = bridgeEnd;
        while (walk) {
          const wk = `${walk[0]},${walk[1]}`;
          if (cells.has(wk)) break;
          cells.set(wk, walk);
          if (keySet.size < maxTotalKeys) {
            keySet.add(makeHexKey(tier, walk[0], walk[1]));
          }
          walk = parent.get(wk) ?? null;
        }
      }
    }

    // C) Preencher lacunas cercadas por >= 4 vizinhos verdes
    for (let pass = 0; pass < 2; pass++) {
      if (keySet.size >= maxTotalKeys) break;
      const candidates = new Map<string, [number, number]>();
      for (const [cq, cr] of cells.values()) {
        for (const [dq, dr] of HEX_AXIAL_DIRS) {
          const nq = cq + dq;
          const nr = cr + dr;
          const nk = `${nq},${nr}`;
          if (!cells.has(nk) && !isCoveredByCoarserGreen(nq, nr, tier, keySet)) {
            candidates.set(nk, [nq, nr]);
          }
        }
      }
      let added = false;
      for (const [ck, [cq, cr]] of candidates.entries()) {
        let greenNeighbors = 0;
        for (const [dq, dr] of HEX_AXIAL_DIRS) {
          const nq = cq + dq;
          const nr = cr + dr;
          if (
            cells.has(`${nq},${nr}`) ||
            isCoveredByCoarserGreen(nq, nr, tier, keySet)
          ) {
            greenNeighbors++;
          }
        }
        if (greenNeighbors >= 4) {
          cells.set(ck, [cq, cr]);
          if (keySet.size < maxTotalKeys) {
            keySet.add(makeHexKey(tier, cq, cr));
          }
          added = true;
        }
      }
      if (!added) break;
    }
  }

  return Array.from(keySet);
}

/**
 * Aplica pintura (+ Marcar -> ativa verde e junta áreas) ou remoção (- Remover) sem gerar recortes vermelhos.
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
  const nextSet = new Set<string>();
  for (const rk of currentKeys) {
    const parsed = parseHexKey(rk);
    if (parsed) nextSet.add(makeHexKey(parsed.tier, parsed.q, parsed.r));
  }

  const affected = getBrushHexKeys(tier, centerQ, centerR, brushRadius);
  const myIdx = tierIndexFineToCoarse(tier);

  if (paintMode === 'add') {
    for (const key of affected) {
      const parsed = parseHexKey(key);
      if (!parsed) continue;
      const [hcLat, hcLng] = axialToLatLng(parsed.q, parsed.r, tier);
      if (!isPointInPreferredHexes(hcLat, hcLng, nextSet, tier)) {
        if (nextSet.size < maxTotalKeys) nextSet.add(key);
      }
    }
    return healAndJoinPreferredHexKeys(Array.from(nextSet), maxTotalKeys);
  } else {
    for (const key of affected) {
      nextSet.delete(key);
      const parsed = parseHexKey(key);
      if (!parsed) continue;
      const [hcLat, hcLng] = axialToLatLng(parsed.q, parsed.r, tier);
      if (myIdx > 0) {
        for (const existing of Array.from(nextSet)) {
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
      for (let i = myIdx + 1; i < HEX_TIERS_FINE_TO_COARSE.length; i++) {
        const ct = HEX_TIERS_FINE_TO_COARSE[i].id;
        const { q: cq, r: cr } = latLngToAxial(hcLat, hcLng, ct);
        nextSet.delete(makeHexKey(ct, cq, cr));
      }
    }
    return Array.from(nextSet);
  }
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
