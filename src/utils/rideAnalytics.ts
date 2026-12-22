import type { AnalyzedRideRecord, RideOffer } from '../types/ride';

export type KpiPeriod = 'today' | 'yesterday' | '7d' | 'all';

export interface WeightedStatsResult {
  analyzedCount: number;
  acceptedCount: number;
  greenCount: number;
  greenRate: number;
  avgPerHour: number;
  avgPerKm: number;
  totalFareBRL: number;
  totalNetBRL: number;
  totalKm: number;
  totalTimeMin: number;
}

export interface DayComparisonSummary extends WeightedStatsResult {
  dayKey: string;
  label: string;
}

export interface HourlyBreakdownEntry {
  dayKey: string;
  hour: number;
  hourLabel: string;
  count: number;
  acceptedCount: number;
  greenRate: number;
  avgPerHour: number;
  avgPerKm: number;
  totalFareBRL: number;
  totalNetBRL: number;
  totalKm: number;
  totalTimeMin: number;
}

const DECISION_PRIORITY: Record<string, number> = {
  accepted: 3,
  rejected: 2,
  expired: 1,
};

export function isNearDuplicateOffer(a: RideOffer, b: RideOffer): boolean {
  if (a.id === b.id) return true;
  if (a.app !== b.app) return false;
  if (Math.abs(a.timestamp - b.timestamp) > 90_000) return false;
  if (Math.abs(a.fareBRL - b.fareBRL) > 0.15) return false;
  const distA = (a.pickupDistanceKm || 0) + (a.tripDistanceKm || 0);
  const distB = (b.pickupDistanceKm || 0) + (b.tripDistanceKm || 0);
  return Math.abs(distA - distB) <= 0.25;
}

export function mergeRideRecord(
  existing: AnalyzedRideRecord,
  incoming: AnalyzedRideRecord
): AnalyzedRideRecord {
  const existingPrio = DECISION_PRIORITY[existing.decision ?? ''] ?? 0;
  const incomingPrio = DECISION_PRIORITY[incoming.decision ?? ''] ?? 0;
  const pickIncoming = incomingPrio >= existingPrio;
  const primary = pickIncoming ? incoming : existing;
  const secondary = pickIncoming ? existing : incoming;

  const betterOrigin =
    primary.offer.originAddress.length >= secondary.offer.originAddress.length
      ? primary.offer.originAddress
      : secondary.offer.originAddress;
  const betterDest =
    primary.offer.destinationAddress.length >= secondary.offer.destinationAddress.length
      ? primary.offer.destinationAddress
      : secondary.offer.destinationAddress;

  const mergedDecision =
    incomingPrio >= existingPrio
      ? incoming.decision ?? existing.decision
      : existing.decision ?? incoming.decision;
  const mergedAutoAccepted =
    mergedDecision === 'accepted' && Boolean(existing.autoAccepted || incoming.autoAccepted);
  const mergedAutoAcceptReason = mergedAutoAccepted
    ? incoming.autoAcceptReason || existing.autoAcceptReason
    : undefined;

  return {
    offer: {
      ...primary.offer,
      originAddress: betterOrigin,
      destinationAddress: betterDest,
      timestamp: Math.max(existing.offer.timestamp, incoming.offer.timestamp),
    },
    calc: primary.calc,
    decision: mergedDecision,
    ...(mergedAutoAccepted ? { autoAccepted: true } : {}),
    ...(mergedAutoAcceptReason ? { autoAcceptReason: mergedAutoAcceptReason } : {}),
  };
}

export function dedupeRideRecords(
  records: AnalyzedRideRecord[]
): AnalyzedRideRecord[] {
  const sorted = [...records].sort((a, b) => b.offer.timestamp - a.offer.timestamp);
  const out: AnalyzedRideRecord[] = [];
  for (const item of sorted) {
    const matchIdx = out.findIndex((existing) =>
      isNearDuplicateOffer(existing.offer, item.offer)
    );
    if (matchIdx >= 0) {
      out[matchIdx] = mergeRideRecord(out[matchIdx], item);
    } else {
      out.push(item);
    }
  }
  return out;
}

export function isRealisticRideRecord(rec: AnalyzedRideRecord): boolean {
  const fare = rec.offer.fareBRL;
  const totalKm = rec.calc.totalDistanceKm;
  const totalMin = rec.calc.totalTimeMin;
  if (!Number.isFinite(fare) || fare < 4.0) return false;
  if (!Number.isFinite(totalKm) || totalKm < 0.35) return false;
  if (!Number.isFinite(totalMin) || totalMin < 2) return false;
  if (!Number.isFinite(rec.calc.grossPerHour) || rec.calc.grossPerHour > 240) return false;
  if (!Number.isFinite(rec.calc.grossPerKm) || rec.calc.grossPerKm > 15) return false;
  return true;
}

export function dayKeyFromTimestamp(ts: number): string {
  const d = new Date(ts);
  const y = d.getFullYear();
  const m = String(d.getMonth() + 1).padStart(2, '0');
  const day = String(d.getDate()).padStart(2, '0');
  return `${y}-${m}-${day}`;
}

export function todayDayKey(now = Date.now()): string {
  return dayKeyFromTimestamp(now);
}

export function yesterdayDayKey(now = Date.now()): string {
  const d = new Date(now);
  d.setDate(d.getDate() - 1);
  return dayKeyFromTimestamp(d.getTime());
}

const WEEKDAYS_PT = ['Dom', 'Seg', 'Ter', 'Qua', 'Qui', 'Sex', 'Sáb'];

export function formatDayLabel(dayKey: string, now = Date.now()): string {
  const today = todayDayKey(now);
  if (dayKey === today) return 'Hoje';
  const yesterday = yesterdayDayKey(now);
  if (dayKey === yesterday) return 'Ontem';

  const d2 = new Date(now);
  d2.setDate(d2.getDate() - 2);
  if (dayKey === dayKeyFromTimestamp(d2.getTime())) return 'Anteontem';

  const parts = dayKey.split('-').map(Number);
  if (parts.length === 3 && parts.every(Number.isFinite)) {
    const dt = new Date(parts[0], parts[1] - 1, parts[2]);
    const dd = String(parts[2]).padStart(2, '0');
    const mm = String(parts[1]).padStart(2, '0');
    return `${dd}/${mm} (${WEEKDAYS_PT[dt.getDay()] ?? ''})`;
  }
  return dayKey;
}

export function filterRecordsByPeriod(
  records: AnalyzedRideRecord[],
  period: KpiPeriod,
  now = Date.now()
): AnalyzedRideRecord[] {
  if (period === 'all') return records;
  const today = todayDayKey(now);
  const yesterday = yesterdayDayKey(now);
  if (period === 'today') {
    return records.filter((r) => dayKeyFromTimestamp(r.offer.timestamp) === today);
  }
  if (period === 'yesterday') {
    return records.filter((r) => dayKeyFromTimestamp(r.offer.timestamp) === yesterday);
  }
  const cutoff = new Date(now);
  cutoff.setHours(0, 0, 0, 0);
  cutoff.setDate(cutoff.getDate() - 6);
  const cutoffMs = cutoff.getTime();
  return records.filter((r) => r.offer.timestamp >= cutoffMs);
}

export function computeWeightedStats(
  records: AnalyzedRideRecord[]
): WeightedStatsResult {
  const deduped = dedupeRideRecords(records);
  const valid = deduped.filter(isRealisticRideRecord);
  const source = valid.length > 0 ? valid : deduped;

  if (source.length === 0) {
    return {
      analyzedCount: 0,
      acceptedCount: 0,
      greenCount: 0,
      greenRate: 0,
      avgPerHour: 0,
      avgPerKm: 0,
      totalFareBRL: 0,
      totalNetBRL: 0,
      totalKm: 0,
      totalTimeMin: 0,
    };
  }

  let greenCount = 0;
  let acceptedCount = 0;
  let totalFareBRL = 0;
  let totalNetBRL = 0;
  let totalKm = 0;
  let totalTimeMin = 0;

  for (const r of source) {
    if (r.calc.verdict === 'green') greenCount += 1;
    if (r.decision === 'accepted') acceptedCount += 1;
    totalFareBRL += Math.max(0, r.offer.fareBRL);
    totalNetBRL += r.calc.netProfitBRL;
    totalKm += Math.max(0, r.calc.totalDistanceKm);
    totalTimeMin += Math.max(0, r.calc.totalTimeMin);
  }

  const totalHours = totalTimeMin / 60;
  const avgPerHour = totalHours > 0 ? totalFareBRL / totalHours : 0;
  const avgPerKm = totalKm > 0 ? totalFareBRL / totalKm : 0;
  const greenRate = Math.round((greenCount / source.length) * 100);

  return {
    analyzedCount: source.length,
    acceptedCount,
    greenCount,
    greenRate,
    avgPerHour,
    avgPerKm,
    totalFareBRL,
    totalNetBRL,
    totalKm,
    totalTimeMin,
  };
}

export function getAvailableDayKeys(
  records: AnalyzedRideRecord[],
  now = Date.now()
): string[] {
  const deduped = dedupeRideRecords(records);
  const keys = new Set<string>();
  for (const r of deduped) {
    if (isRealisticRideRecord(r)) {
      keys.add(dayKeyFromTimestamp(r.offer.timestamp));
    }
  }
  if (keys.size === 0) {
    keys.add(todayDayKey(now));
  }
  return Array.from(keys).sort((a, b) => b.localeCompare(a));
}

export function buildDayComparisonSummaries(
  records: AnalyzedRideRecord[],
  now = Date.now()
): DayComparisonSummary[] {
  const deduped = dedupeRideRecords(records);
  const valid = deduped.filter(isRealisticRideRecord);
  const byDay = new Map<string, AnalyzedRideRecord[]>();

  for (const r of valid) {
    const dk = dayKeyFromTimestamp(r.offer.timestamp);
    const list = byDay.get(dk) ?? [];
    list.push(r);
    byDay.set(dk, list);
  }

  return Array.from(byDay.entries())
    .sort((a, b) => b[0].localeCompare(a[0]))
    .map(([dayKey, list]) => ({
      dayKey,
      label: formatDayLabel(dayKey, now),
      ...computeWeightedStats(list),
    }));
}

export function buildHourlyBreakdownForDay(
  records: AnalyzedRideRecord[],
  dayKey: string,
  scope: 'accepted' | 'all' = 'accepted'
): HourlyBreakdownEntry[] {
  const deduped = dedupeRideRecords(records);
  const dayRecords = deduped.filter((r) => {
    if (!isRealisticRideRecord(r)) return false;
    if (dayKeyFromTimestamp(r.offer.timestamp) !== dayKey) return false;
    if (scope === 'accepted' && r.decision !== 'accepted') return false;
    return true;
  });

  const byHour = new Map<number, AnalyzedRideRecord[]>();
  for (const r of dayRecords) {
    const h = new Date(r.offer.timestamp).getHours();
    const list = byHour.get(h) ?? [];
    list.push(r);
    byHour.set(h, list);
  }

  return Array.from(byHour.entries())
    .sort((a, b) => b[0] - a[0])
    .map(([hour, list]) => {
      const stats = computeWeightedStats(list);
      const nextHour = (hour + 1) % 24;
      const hourLabel = `${String(hour).padStart(2, '0')}h–${String(nextHour).padStart(2, '0')}h`;
      return {
        dayKey,
        hour,
        hourLabel,
        count: stats.analyzedCount,
        acceptedCount: stats.acceptedCount,
        greenRate: stats.greenRate,
        avgPerHour: stats.avgPerHour,
        avgPerKm: stats.avgPerKm,
        totalFareBRL: stats.totalFareBRL,
        totalNetBRL: stats.totalNetBRL,
        totalKm: stats.totalKm,
        totalTimeMin: stats.totalTimeMin,
      };
    });
}
