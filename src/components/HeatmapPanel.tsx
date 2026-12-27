import { Clock, Flame, Hexagon, ShieldAlert, TrendingUp, X } from 'lucide-react';
import { useMemo, useState } from 'react';
import type { AnalyzedRideRecord, AutoAcceptConfig, RideApp, RiskAreaConfig } from '../types/ride';
import { DEFAULT_AUTO_ACCEPT_CONFIG, DEFAULT_RISK_AREA_CONFIG } from '../types/ride';
import {
  buildHourlyBreakdownForDay,
  computeWeightedStats,
  dedupeRideRecords,
  formatDayLabel,
  getAvailableDayKeys,
  isRealisticRideRecord,
  todayDayKey,
} from '../utils/rideAnalytics';
import { extractRegion, formatBRL } from '../utils/rideCalculator';
import { RiskAreaMapPanel } from './RiskAreaMapPanel';
import { SpPreferredHexMap } from './SpPreferredHexMap';

interface HeatmapPanelProps {
  records: AnalyzedRideRecord[];
  onSeedSampleHistory: () => void;
  autoAcceptConfig?: AutoAcceptConfig;
  onAutoAcceptChange?: (next: AutoAcceptConfig) => void;
  riskAreaConfig?: RiskAreaConfig;
  onRiskAreaChange?: (next: RiskAreaConfig) => void;
  voiceEnabled?: boolean;
  voiceGender?: 'female' | 'male';
}

const TIME_SLOTS = [
  { id: 0, label: '00h–03h', start: 0, end: 3 },
  { id: 1, label: '03h–06h', start: 3, end: 6 },
  { id: 2, label: '06h–09h', start: 6, end: 9 },
  { id: 3, label: '09h–12h', start: 9, end: 12 },
  { id: 4, label: '12h–15h', start: 12, end: 15 },
  { id: 5, label: '15h–18h', start: 15, end: 18 },
  { id: 6, label: '18h–21h', start: 18, end: 21 },
  { id: 7, label: '21h–24h', start: 21, end: 24 },
];

interface CellStats {
  region: string;
  slotIndex: number;
  slotLabel: string;
  count: number;
  avgPerHour: number;
  avgPerKm: number;
  totalNetBRL: number;
  records: AnalyzedRideRecord[];
}

export function HeatmapPanel({
  records,
  onSeedSampleHistory,
  autoAcceptConfig = DEFAULT_AUTO_ACCEPT_CONFIG,
  onAutoAcceptChange,
  riskAreaConfig = DEFAULT_RISK_AREA_CONFIG,
  onRiskAreaChange,
  voiceEnabled = true,
  voiceGender = 'female',
}: HeatmapPanelProps) {
  const [subView, setSubView] = useState<'heat' | 'auto_regions' | 'risk_area'>('auto_regions');
  const [scope, setScope] = useState<'accepted' | 'all'>('accepted');
  const [appFilter, setAppFilter] = useState<'Todas' | RideApp>('Todas');
  const [selectedCellKey, setSelectedCellKey] = useState<string | null>(null);
  const [selectedDayKey, setSelectedDayKey] = useState<string>(() => todayDayKey());
  const [isHoursModalOpen, setIsHoursModalOpen] = useState(false);

  const filteredRecords = useMemo(() => {
    const deduped = dedupeRideRecords(records);
    return deduped.filter((item) => {
      if (!isRealisticRideRecord(item)) return false;
      if (scope === 'accepted' && item.decision !== 'accepted') return false;
      if (appFilter !== 'Todas' && item.offer.app !== appFilter) return false;
      return true;
    });
  }, [records, scope, appFilter]);

  const availableDayKeys = useMemo(
    () => getAvailableDayKeys(filteredRecords),
    [filteredRecords]
  );

  const activeDayKey = availableDayKeys.includes(selectedDayKey)
    ? selectedDayKey
    : availableDayKeys[0];

  const hourlyEntries = useMemo(
    () => buildHourlyBreakdownForDay(filteredRecords, activeDayKey, scope),
    [filteredRecords, activeDayKey, scope]
  );

  const latestHourEntry = hourlyEntries[0] ?? null;
  const previousHourEntry = hourlyEntries[1] ?? null;

  const { regions, cellMap, maxCount, topHotspots, regionTotals } = useMemo(() => {
    const map = new Map<string, AnalyzedRideRecord[]>();
    const regionCounts = new Map<string, { count: number; totalNet: number }>();

    for (const item of filteredRecords) {
      const region =
        item.offer.originRegion || extractRegion(item.offer.originAddress);
      const hour = new Date(item.offer.timestamp).getHours();
      const slotIndex = Math.min(7, Math.floor(hour / 3));
      const key = `${region}__${slotIndex}`;

      const list = map.get(key) ?? [];
      list.push(item);
      map.set(key, list);

      const cur = regionCounts.get(region) ?? { count: 0, totalNet: 0 };
      cur.count += 1;
      cur.totalNet += item.calc.netProfitBRL;
      regionCounts.set(region, cur);
    }

    const sortedRegions = Array.from(regionCounts.entries())
      .sort((a, b) => b[1].count - a[1].count)
      .map(([reg]) => reg);

    const statsMap = new Map<string, CellStats>();
    let peak = 0;

    for (const [key, list] of map.entries()) {
      const [region, slotIdxStr] = key.split('__');
      const slotIndex = Number(slotIdxStr);
      const count = list.length;
      if (count > peak) peak = count;

      const weighted = computeWeightedStats(list);

      statsMap.set(key, {
        region,
        slotIndex,
        slotLabel: TIME_SLOTS[slotIndex]?.label ?? '',
        count,
        avgPerHour: weighted.avgPerHour,
        avgPerKm: weighted.avgPerKm,
        totalNetBRL: weighted.totalNetBRL,
        records: list,
      });
    }

    const ranked = Array.from(statsMap.values())
      .sort((a, b) => {
        if (b.count !== a.count) return b.count - a.count;
        return b.avgPerHour - a.avgPerHour;
      })
      .slice(0, 3);

    return {
      regions: sortedRegions,
      cellMap: statsMap,
      maxCount: peak,
      topHotspots: ranked,
      regionTotals: regionCounts,
    };
  }, [filteredRecords]);

  const selectedCell = selectedCellKey ? cellMap.get(selectedCellKey) ?? null : null;

  const getHeatCellClasses = (count: number) => {
    if (count === 0 || maxCount === 0) {
      return 'bg-slate-100 dark:bg-slate-950 text-slate-400 dark:text-slate-600 border-slate-200/70 dark:border-slate-800/80';
    }
    const ratio = count / maxCount;
    if (ratio >= 0.8) {
      return 'bg-amber-500 text-slate-950 border-amber-400 font-bold';
    }
    if (ratio >= 0.55) {
      return 'bg-emerald-500 text-slate-950 border-emerald-400 font-bold';
    }
    if (ratio >= 0.3) {
      return 'bg-emerald-600/35 text-emerald-900 dark:text-emerald-200 border-emerald-500/40 font-semibold';
    }
    return 'bg-emerald-600/15 text-emerald-800 dark:text-emerald-300 border-emerald-500/25 font-medium';
  };

  return (
    <div className="space-y-5">
      {/* Mode switcher: Heat Matrix vs São Paulo Hexagonal Preferred Regions vs Risk Area */}
      <div className="inline-flex flex-wrap p-1 rounded-xl bg-slate-200/80 dark:bg-slate-800 border border-slate-300/60 dark:border-slate-700 gap-1">
        <button
          type="button"
          onClick={() => setSubView('auto_regions')}
          className={`inline-flex items-center gap-1.5 px-3 py-2 rounded-lg text-xs font-semibold transition-colors ${
            subView === 'auto_regions'
              ? 'bg-white dark:bg-slate-900 text-emerald-600 dark:text-emerald-400 shadow-sm'
              : 'text-slate-600 dark:text-slate-400'
          }`}
        >
          <Hexagon className="w-3.5 h-3.5" />
          Regiões SP & Aceite Auto
        </button>
        <button
          type="button"
          onClick={() => setSubView('heat')}
          className={`inline-flex items-center gap-1.5 px-3 py-2 rounded-lg text-xs font-semibold transition-colors ${
            subView === 'heat'
              ? 'bg-white dark:bg-slate-900 text-amber-600 dark:text-amber-400 shadow-sm'
              : 'text-slate-600 dark:text-slate-400'
          }`}
        >
          <Flame className="w-3.5 h-3.5" />
          Mapa de Calor
        </button>
        <button
          type="button"
          onClick={() => setSubView('risk_area')}
          className={`inline-flex items-center gap-1.5 px-3 py-2 rounded-lg text-xs font-semibold transition-colors ${
            subView === 'risk_area'
              ? 'bg-rose-600 text-white shadow-sm'
              : 'text-rose-600 dark:text-rose-400 hover:bg-rose-500/10'
          }`}
        >
          <ShieldAlert className="w-3.5 h-3.5" />
          Área de Risco
        </button>
      </div>

      {subView === 'auto_regions' ? (
        <SpPreferredHexMap
          config={autoAcceptConfig}
          onChange={(next) => onAutoAcceptChange?.(next)}
        />
      ) : subView === 'risk_area' ? (
        <RiskAreaMapPanel
          config={riskAreaConfig}
          onChange={(next) => onRiskAreaChange?.(next)}
          voiceEnabled={voiceEnabled}
          voiceGender={voiceGender}
        />
      ) : (
      <section className="rounded-2xl border border-slate-200 dark:border-slate-800 bg-white dark:bg-slate-900 p-5 space-y-4">
        <div className="flex flex-wrap items-center justify-between gap-4">
          <div>
            <h2 className="text-lg font-semibold text-slate-900 dark:text-white">
              Mapa de Calor por Região e Horário
            </h2>
            <p className="text-xs text-slate-500 dark:text-slate-400 mt-0.5">
              Identifique em quais bairros e faixas de horário você mais aceita corridas e tem maior ganho por hora.
            </p>
          </div>

          <div className="flex flex-wrap items-center gap-2">
            <div className="inline-flex p-1 rounded-xl bg-slate-100 dark:bg-slate-800">
              <button
                type="button"
                onClick={() => setScope('accepted')}
                className={`px-3 py-1.5 rounded-lg text-xs font-semibold transition-colors ${
                  scope === 'accepted'
                    ? 'bg-white dark:bg-slate-900 text-slate-900 dark:text-white shadow-sm'
                    : 'text-slate-600 dark:text-slate-400'
                }`}
              >
                Corridas Aceitas
              </button>
              <button
                type="button"
                onClick={() => setScope('all')}
                className={`px-3 py-1.5 rounded-lg text-xs font-semibold transition-colors ${
                  scope === 'all'
                    ? 'bg-white dark:bg-slate-900 text-slate-900 dark:text-white shadow-sm'
                    : 'text-slate-600 dark:text-slate-400'
                }`}
              >
                Todas Analisadas
              </button>
            </div>

            <div className="inline-flex p-1 rounded-xl bg-slate-100 dark:bg-slate-800">
              {(['Todas', 'Uber', '99', 'InDrive'] as const).map((app) => (
                <button
                  key={app}
                  type="button"
                  onClick={() => setAppFilter(app)}
                  className={`px-3 py-1.5 rounded-lg text-xs font-medium transition-colors ${
                    appFilter === app
                      ? 'bg-white dark:bg-slate-900 text-slate-900 dark:text-white shadow-sm'
                      : 'text-slate-600 dark:text-slate-400'
                  }`}
                >
                  {app}
                </button>
              ))}
            </div>
          </div>
        </div>

        {filteredRecords.length === 0 ? (
          <div className="rounded-xl border border-dashed border-slate-300 dark:border-slate-700 bg-slate-50 dark:bg-slate-950 p-10 text-center space-y-3">
            <div className="w-11 h-11 rounded-xl bg-amber-500/15 text-amber-500 mx-auto flex items-center justify-center">
              <Flame className="w-5 h-5" />
            </div>
            <p className="text-sm font-semibold text-slate-900 dark:text-white">
              Ainda não há {scope === 'accepted' ? 'corridas aceitas' : 'corridas'} registradas
            </p>
            <p className="text-xs text-slate-500 dark:text-slate-400 max-w-md mx-auto">
              Aceite corridas no Simulador ou registre pelo Leitor IA para alimentar automaticamente seu mapa de calor de regiões e horários.
            </p>
            <button
              type="button"
              onClick={onSeedSampleHistory}
              className="px-4 py-2.5 rounded-xl bg-emerald-600 hover:bg-emerald-500 text-white text-xs font-semibold transition-colors"
            >
              Carregar Semana de Exemplo no Mapa
            </button>
          </div>
        ) : (
          <div className="space-y-6">
            {/* Hora a Hora · Última Hora + Dia + Botão Analisar outras horas */}
            <div className="rounded-xl border border-emerald-500/35 dark:border-emerald-500/25 bg-slate-50 dark:bg-slate-950 p-4 space-y-3">
              <div className="flex flex-wrap items-center justify-between gap-2">
                <div className="flex items-center gap-2">
                  <Clock className="w-4 h-4 text-emerald-500 shrink-0" />
                  <h3 className="text-sm font-bold text-slate-900 dark:text-white">
                    Hora a Hora · Última Hora
                  </h3>
                </div>

                <div className="flex flex-wrap items-center gap-1.5">
                  {availableDayKeys.map((dk) => (
                    <button
                      key={dk}
                      type="button"
                      onClick={() => setSelectedDayKey(dk)}
                      className={`px-2.5 py-1 rounded-lg text-[11px] font-semibold transition-colors whitespace-nowrap ${
                        activeDayKey === dk
                          ? 'bg-emerald-600 text-white'
                          : 'bg-white dark:bg-slate-900 border border-slate-200 dark:border-slate-700 text-slate-600 dark:text-slate-300'
                      }`}
                    >
                      {formatDayLabel(dk)}
                    </button>
                  ))}
                </div>
              </div>

              {latestHourEntry ? (
                <div className="rounded-xl border border-slate-200 dark:border-slate-800 bg-white dark:bg-slate-900 p-3.5 flex flex-wrap items-center justify-between gap-3">
                  <div className="space-y-0.5">
                    <p className="text-xs font-semibold text-emerald-600 dark:text-emerald-400 font-mono tabular-nums">
                      {formatDayLabel(activeDayKey)} · Faixa {latestHourEntry.hourLabel}
                    </p>
                    <p className="text-xs font-mono tabular-nums text-slate-600 dark:text-slate-300">
                      {latestHourEntry.count}{' '}
                      {latestHourEntry.count === 1 ? 'corrida' : 'corridas'} ·{' '}
                      {latestHourEntry.greenRate}% verde · {latestHourEntry.totalKm.toFixed(1).replace('.', ',')} km
                    </p>
                    {previousHourEntry && (
                      <p className="text-[11px] font-mono tabular-nums text-slate-500 dark:text-slate-400">
                        {(() => {
                          const diff = latestHourEntry.avgPerHour - previousHourEntry.avgPerHour;
                          const sign = diff >= 0 ? '+' : '';
                          return `${sign}${formatBRL(diff)}/h vs ${previousHourEntry.hourLabel} (${formatBRL(previousHourEntry.avgPerHour)}/h)`;
                        })()}
                      </p>
                    )}
                  </div>

                  <div className="text-right font-mono tabular-nums">
                    <p className="text-base font-bold text-slate-900 dark:text-white">
                      {formatBRL(latestHourEntry.avgPerHour)}/h · {formatBRL(latestHourEntry.avgPerKm)}/km
                    </p>
                    <p className="text-xs text-slate-500 dark:text-slate-400">
                      Bruto {formatBRL(latestHourEntry.totalFareBRL)} · Líq.{' '}
                      {formatBRL(latestHourEntry.totalNetBRL)}
                    </p>
                  </div>
                </div>
              ) : (
                <p className="text-xs text-slate-500 dark:text-slate-400">
                  Nenhuma corrida encontrada em {formatDayLabel(activeDayKey)}.
                </p>
              )}

              <button
                type="button"
                onClick={() => setIsHoursModalOpen(true)}
                className="w-full sm:w-auto inline-flex items-center justify-center gap-2 px-4 py-2 rounded-xl border border-emerald-500/40 bg-emerald-500/10 hover:bg-emerald-500/20 text-emerald-700 dark:text-emerald-300 text-xs font-semibold transition-colors"
              >
                <Clock className="w-3.5 h-3.5" />
                Analisar outras horas do dia ({hourlyEntries.length})
              </button>
            </div>

            {/* Top 3 Hotspots Summary */}
            <div className="grid grid-cols-1 md:grid-cols-3 gap-4">
              {topHotspots.map((spot, idx) => (
                <button
                  key={`${spot.region}_${spot.slotIndex}`}
                  type="button"
                  onClick={() =>
                    setSelectedCellKey(`${spot.region}__${spot.slotIndex}`)
                  }
                  className="text-left rounded-xl border border-slate-200 dark:border-slate-800 bg-slate-50 dark:bg-slate-950 p-4 hover:border-emerald-500/50 transition-colors space-y-1.5"
                >
                  <div className="flex items-center justify-between text-xs">
                    <span className="font-semibold text-emerald-600 dark:text-emerald-400 inline-flex items-center gap-1">
                      <TrendingUp className="w-3.5 h-3.5" />
                      Melhor Ponto #{idx + 1}
                    </span>
                    <span className="font-mono tabular-nums text-slate-500 dark:text-slate-400">
                      {spot.slotLabel}
                    </span>
                  </div>
                  <p className="text-base font-bold text-slate-900 dark:text-white truncate">
                    {spot.region}
                  </p>
                  <p className="text-xs font-mono tabular-nums text-slate-600 dark:text-slate-300">
                    {spot.count} {spot.count === 1 ? 'corrida' : 'corridas'} · Média{' '}
                    {formatBRL(spot.avgPerHour)}/h · {formatBRL(spot.avgPerKm)}/km
                  </p>
                </button>
              ))}
            </div>

            {/* Thermal Legend */}
            <div className="flex flex-wrap items-center justify-between gap-3 text-xs text-slate-500 dark:text-slate-400">
              <span>
                Toque em qualquer bloco da matriz para ver os cartões aceitos naquela região e horário.
              </span>
              <div className="flex items-center gap-2">
                <span>Menos ativa</span>
                <span className="w-4 h-4 rounded bg-slate-200 dark:bg-slate-800 border border-slate-300 dark:border-slate-700" />
                <span className="w-4 h-4 rounded bg-emerald-600/25" />
                <span className="w-4 h-4 rounded bg-emerald-600/50" />
                <span className="w-4 h-4 rounded bg-emerald-500" />
                <span className="w-4 h-4 rounded bg-amber-500" />
                <span>Pico máximo</span>
              </div>
            </div>

            {/* Region x Hour Thermal Matrix */}
            <div className="overflow-x-auto">
              <table className="w-full border-separate border-spacing-1.5 text-xs">
                <thead>
                  <tr>
                    <th className="text-left py-2 px-2 font-semibold text-slate-700 dark:text-slate-300 min-w-[140px]">
                      Região / Bairro
                    </th>
                    {TIME_SLOTS.map((slot) => (
                      <th
                        key={slot.id}
                        className="py-2 px-1 text-center font-mono tabular-nums font-medium text-slate-500 dark:text-slate-400 min-w-[78px]"
                      >
                        {slot.label}
                      </th>
                    ))}
                    <th className="py-2 px-2 text-right font-semibold text-slate-700 dark:text-slate-300">
                      Total
                    </th>
                  </tr>
                </thead>
                <tbody>
                  {regions.map((region) => {
                    const regMeta = regionTotals.get(region);
                    return (
                      <tr key={region}>
                        <td className="py-1.5 px-2 font-semibold text-slate-800 dark:text-slate-200 whitespace-nowrap">
                          {region}
                        </td>
                        {TIME_SLOTS.map((slot) => {
                          const key = `${region}__${slot.id}`;
                          const cell = cellMap.get(key);
                          const count = cell?.count ?? 0;
                          const isSelected = selectedCellKey === key;

                          return (
                            <td key={slot.id}>
                              <button
                                type="button"
                                disabled={count === 0}
                                onClick={() => setSelectedCellKey(key)}
                                className={`w-full rounded-lg border px-1.5 py-2 text-center font-mono tabular-nums transition-transform ${getHeatCellClasses(
                                  count
                                )} ${
                                  isSelected
                                    ? 'ring-2 ring-sky-400 scale-[1.03]'
                                    : count > 0
                                      ? 'hover:scale-[1.02] cursor-pointer'
                                      : 'cursor-default'
                                }`}
                              >
                                <span className="block text-xs leading-none">
                                  {count > 0 ? count : '·'}
                                </span>
                                {cell && (
                                  <span className="block text-[10px] opacity-85 mt-1 leading-none">
                                    {Math.round(cell.avgPerHour)}/h
                                  </span>
                                )}
                              </button>
                            </td>
                          );
                        })}
                        <td className="py-1.5 px-2 text-right font-mono tabular-nums font-semibold text-slate-900 dark:text-white whitespace-nowrap">
                          {regMeta?.count ?? 0} ({formatBRL(regMeta?.totalNet ?? 0)})
                        </td>
                      </tr>
                    );
                  })}
                </tbody>
              </table>
            </div>

            {/* Selected Heatmap Cell Drilldown */}
            {selectedCell && (
              <div className="rounded-xl border border-slate-200 dark:border-slate-800 bg-slate-50 dark:bg-slate-950 p-4 space-y-3">
                <div className="flex flex-wrap items-center justify-between gap-2">
                  <div>
                    <h3 className="text-sm font-semibold text-slate-900 dark:text-white">
                      {selectedCell.region} · {selectedCell.slotLabel}
                    </h3>
                    <p className="text-xs font-mono tabular-nums text-slate-500 dark:text-slate-400">
                      {selectedCell.count} corridas · Média {formatBRL(selectedCell.avgPerHour)}/h ·{' '}
                      {formatBRL(selectedCell.avgPerKm)}/km · Lucro líquido acumulado:{' '}
                      {formatBRL(selectedCell.totalNetBRL)}
                    </p>
                  </div>
                  <button
                    type="button"
                    onClick={() => setSelectedCellKey(null)}
                    className="text-xs font-medium text-slate-500 hover:text-slate-900 dark:text-slate-400 dark:hover:text-white"
                  >
                    Fechar detalhe
                  </button>
                </div>

                <div className="grid grid-cols-1 md:grid-cols-2 gap-2.5">
                  {selectedCell.records.map((rec) => (
                    <div
                      key={rec.offer.id}
                      className="rounded-lg border border-slate-200 dark:border-slate-800 bg-white dark:bg-slate-900 p-3 text-xs flex items-center justify-between gap-3"
                    >
                      <div className="min-w-0">
                        <p className="font-semibold text-slate-900 dark:text-white truncate">
                          {rec.offer.app} · {rec.offer.originAddress}
                        </p>
                        <p className="text-slate-500 dark:text-slate-400 truncate">
                          → {rec.offer.destinationAddress} ({rec.offer.tripTimeMin} min)
                        </p>
                      </div>
                      <div className="text-right font-mono tabular-nums shrink-0">
                        <p className="font-bold text-emerald-600 dark:text-emerald-400">
                          {formatBRL(rec.offer.fareBRL)}
                        </p>
                        <p className="text-[11px] text-slate-500 dark:text-slate-400">
                          {formatBRL(rec.calc.grossPerHour)}/h
                        </p>
                      </div>
                    </div>
                  ))}
                </div>
              </div>
            )}
          </div>
        )}
      </section>
      )}

      {isHoursModalOpen && (
        <div
          className="fixed inset-0 z-50 flex items-center justify-center bg-slate-950/70 backdrop-blur-xs p-4"
          onClick={() => setIsHoursModalOpen(false)}
          role="dialog"
          aria-modal="true"
          aria-label="Análise hora a hora do dia"
        >
          <div
            className="w-full max-w-xl rounded-2xl border border-slate-200 dark:border-slate-800 bg-white dark:bg-slate-900 p-5 space-y-4 max-h-[82vh] flex flex-col shadow-xl"
            onClick={(e) => e.stopPropagation()}
          >
            <div className="flex items-center justify-between gap-3">
              <div>
                <h3 className="text-base font-bold text-slate-900 dark:text-white">
                  Análise Hora a Hora · {formatDayLabel(activeDayKey)}
                </h3>
                <p className="text-xs text-slate-500 dark:text-slate-400 mt-0.5">
                  Todas as horas do dia escolhido com média real (soma ÷ tempo e km).
                </p>
              </div>
              <button
                type="button"
                onClick={() => setIsHoursModalOpen(false)}
                className="w-8 h-8 rounded-lg border border-slate-200 dark:border-slate-700 flex items-center justify-center text-slate-500 hover:text-slate-900 dark:hover:text-white"
                aria-label="Fechar análise hora a hora"
              >
                <X className="w-4 h-4" />
              </button>
            </div>

            <div className="flex flex-wrap items-center gap-1.5">
              {availableDayKeys.map((dk) => (
                <button
                  key={dk}
                  type="button"
                  onClick={() => setSelectedDayKey(dk)}
                  className={`px-3 py-1.5 rounded-lg text-xs font-semibold transition-colors whitespace-nowrap ${
                    activeDayKey === dk
                      ? 'bg-emerald-600 text-white'
                      : 'bg-slate-100 dark:bg-slate-800 text-slate-600 dark:text-slate-300'
                  }`}
                >
                  {formatDayLabel(dk)}
                </button>
              ))}
            </div>

            <div className="overflow-y-auto space-y-2 pr-1">
              {hourlyEntries.length === 0 ? (
                <p className="text-xs text-slate-500 dark:text-slate-400 py-6 text-center">
                  Nenhuma hora registrada para este dia com os filtros atuais.
                </p>
              ) : (
                hourlyEntries.map((entry, idx) => (
                  <div
                    key={`${entry.dayKey}_${entry.hour}`}
                    className={`rounded-xl border p-3.5 flex flex-wrap items-center justify-between gap-2 ${
                      idx === 0
                        ? 'border-emerald-500/50 bg-emerald-500/10'
                        : 'border-slate-200 dark:border-slate-800 bg-slate-50 dark:bg-slate-950'
                    }`}
                  >
                    <div>
                      <p className="text-sm font-bold font-mono tabular-nums text-slate-900 dark:text-white">
                        {entry.hourLabel}
                        {idx === 0 ? ' · Última hora' : ''}
                      </p>
                      <p className="text-[11px] font-mono tabular-nums text-slate-500 dark:text-slate-400">
                        {entry.count} {entry.count === 1 ? 'corrida' : 'corridas'} ·{' '}
                        {entry.greenRate}% verde · {entry.totalKm.toFixed(1).replace('.', ',')} km
                      </p>
                    </div>
                    <div className="text-right font-mono tabular-nums">
                      <p className="text-sm font-bold text-emerald-600 dark:text-emerald-400">
                        {formatBRL(entry.avgPerHour)}/h · {formatBRL(entry.avgPerKm)}/km
                      </p>
                      <p className="text-[11px] text-slate-500 dark:text-slate-400">
                        Bruto {formatBRL(entry.totalFareBRL)} · Líq. {formatBRL(entry.totalNetBRL)}
                      </p>
                    </div>
                  </div>
                ))
              )}
            </div>
          </div>
        </div>
      )}
    </div>
  );
}
