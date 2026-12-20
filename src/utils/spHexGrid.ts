import type { HexGridMode } from '../types/ride';

export const SP_CENTER_LAT = -23.5505;
export const SP_CENTER_LNG = -46.6333;

// Hexágono regular de EXATAMENTE 500 m²: A = (3√3 / 2) * s² -> s = sqrt(2*500 / (3√3)) ≈ 13.8726 m
export const HEX_500M2_SIDE_METERS = Math.sqrt((2 * 500) / (3 * Math.sqrt(3)));
export const HEX_500M2_SPACING_METERS = HEX_500M2_SIDE_METERS * Math.sqrt(3);

// Grade macro de 500 m entre centros (usada no Mapa de Calor e seleção rápida por bairro)
export const HEX_500M_SPACING_METERS = 500.0;

export const SP_NEIGHBORHOODS: Array<{ name: string; lat: number; lng: number }> = [
  { name: 'Centro', lat: -23.5505, lng: -46.6333 },
  { name: 'Paulista', lat: -23.5614, lng: -46.6559 },
  { name: 'Pinheiros', lat: -23.5673, lng: -46.6939 },
  { name: 'Tatuapé', lat: -23.5401, lng: -46.5766 },
  { name: 'Penha', lat: -23.5249, lng: -46.5442 },
  { name: 'Moema', lat: -23.6012, lng: -46.6657 },
  { name: 'Vila Mariana', lat: -23.5892, lng: -46.6347 },
  { name: 'Santana', lat: -23.5028, lng: -46.6258 },
  { name: 'Barra Funda', lat: -23.5256, lng: -46.6673 },
  { name: 'Itaquera', lat: -23.5425, lng: -46.4562 },
  { name: 'Morumbi', lat: -23.6001, lng: -46.7165 },
  { name: 'Congonhas', lat: -23.6261, lng: -46.6564 },
];

export function spacingForMode(mode: HexGridMode): number {
  return mode === 'a' ? HEX_500M2_SPACING_METERS : HEX_500M_SPACING_METERS;
}

export function latLngToAxial(
  lat: number,
  lng: number,
  mode: HexGridMode
): { q: number; r: number } {
  const spacing = spacingForMode(mode);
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
  mode: HexGridMode
): [number, number] {
  const spacing = spacingForMode(mode);
  const metersPerDegLat = 111320.0;
  const metersPerDegLng =
    111320.0 * Math.max(0.1, Math.cos((SP_CENTER_LAT * Math.PI) / 180));
  const size = spacing / Math.sqrt(3);
  const x = size * (Math.sqrt(3) * q + (Math.sqrt(3) / 2) * r);
  const y = size * (1.5 * r);
  return [SP_CENTER_LAT + y / metersPerDegLat, SP_CENTER_LNG + x / metersPerDegLng];
}

export function makeHexKey(mode: HexGridMode, q: number, r: number): string {
  return `${mode}:${q}:${r}`;
}

export function parseHexKey(
  key: string
): { mode: HexGridMode; q: number; r: number } | null {
  const parts = key.split(':');
  if (parts.length !== 3) return null;
  const mode = parts[0] === 'a' ? 'a' : parts[0] === 'z' ? 'z' : null;
  const q = Number(parts[1]);
  const r = Number(parts[2]);
  if (!mode || !Number.isInteger(q) || !Number.isInteger(r)) return null;
  return { mode, q, r };
}

export function buildHexVertices(
  centerLat: number,
  centerLng: number,
  mode: HexGridMode
): Array<[number, number]> {
  const spacing = spacingForMode(mode);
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
  mode: HexGridMode,
  centerQ: number,
  centerR: number,
  ringRadius: number
): string[] {
  const out: string[] = [];
  for (let dq = -ringRadius; dq <= ringRadius; dq++) {
    const rMin = Math.max(-ringRadius, -dq - ringRadius);
    const rMax = Math.min(ringRadius, -dq + ringRadius);
    for (let dr = rMin; dr <= rMax; dr++) {
      out.push(makeHexKey(mode, centerQ + dq, centerR + dr));
    }
  }
  return out;
}

export function isPointInPreferredHexes(
  lat: number,
  lng: number,
  preferredKeys: Set<string>
): boolean {
  if (preferredKeys.size === 0) return false;
  const a = latLngToAxial(lat, lng, 'a');
  if (preferredKeys.has(makeHexKey('a', a.q, a.r))) return true;
  const z = latLngToAxial(lat, lng, 'z');
  return preferredKeys.has(makeHexKey('z', z.q, z.r));
}
