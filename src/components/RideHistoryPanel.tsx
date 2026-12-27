import {
  Calendar,
  Clock,
  Download,
  LayoutGrid,
  MapPin,
  Navigation,
  Route,
  Star,
  Table2,
  Trash2,
  X,
} from 'lucide-react';
import { Fragment, useMemo, useState } from 'react';
import type { AnalyzedRideRecord, RideApp, VerdictLevel } from '../types/ride';
import {
  ALL_MAIN_CATEGORIES,
  extractRegion,
  formatBRL,
} from '../utils/rideCalculator';
import { ConfirmActionModal } from './ConfirmActionModal';

const PLACEHOLDER_ADDRESSES = new Set([
  'entrada manual',
  'simulação rápida',
  'origem não informada',
  'destino não informado',
  'embarque detectado na tela',
  'destino detectado na tela',
  'endereço não capturado',
  'destino não capturado',
]);

function isLocatableAddress(address?: string): boolean {
  if (!address) return false;
  const normalized = address.trim().toLowerCase();
  return normalized.length >= 5 && !PLACEHOLDER_ADDRESSES.has(normalized);
}

function buildMapsPlaceUrl(address: string): string {
  return `https://www.google.com/maps/search/?api=1&query=${encodeURIComponent(address)}`;
}

function buildMapsDirectionsUrl(origin: string, destination: string): string {
  return `https://www.google.com/maps/dir/?api=1&origin=${encodeURIComponent(origin)}&destination=${encodeURIComponent(destination)}`;
}

export type HistoryPeriodFilter =
  | 'ALL'
  | 'TODAY'
  | 'YESTERDAY'
  | 'WEEK'
  | 'MONTH'
  | 'CUSTOM_DAY';

export function dayKeyFromTimestamp(ts: number): string {
  const d = new Date(ts);
  const y = d.getFullYear();
  const m = String(d.getMonth() + 1).padStart(2, '0');
  const day = String(d.getDate()).padStart(2, '0');
  return `${y}-${m}-${day}`;
}

export function matchesHistoryPeriod(
  ts: number,
  period: HistoryPeriodFilter,
  customDayKey?: string,
  nowMs: number = Date.now()
): boolean {
  if (period === 'CUSTOM_DAY' || (customDayKey && customDayKey.trim().length > 0)) {
    if (!customDayKey) return true;
    return dayKeyFromTimestamp(ts) === customDayKey;
  }
  if (period === 'TODAY') {
    return dayKeyFromTimestamp(ts) === dayKeyFromTimestamp(nowMs);
  }
  if (period === 'YESTERDAY') {
    const y = new Date(nowMs);
    y.setDate(y.getDate() - 1);
    return dayKeyFromTimestamp(ts) === dayKeyFromTimestamp(y.getTime());
  }
  if (period === 'WEEK') {
    const start = new Date(nowMs);
    start.setDate(start.getDate() - 6);
    start.setHours(0, 0, 0, 0);
    return ts >= start.getTime();
  }
  if (period === 'MONTH') {
    const start = new Date(nowMs);
    start.setDate(start.getDate() - 29);
    start.setHours(0, 0, 0, 0);
    return ts >= start.getTime();
  }
  return true;
}

function formatHistoryDayLabel(dayKey: string, nowMs: number = Date.now()): string {
  const todayKey = dayKeyFromTimestamp(nowMs);
  const y = new Date(nowMs);
  y.setDate(y.getDate() - 1);
  const yesterdayKey = dayKeyFromTimestamp(y.getTime());
  const [yy, mm, dd] = dayKey.split('-');
  const shortDate = yy && mm && dd ? `${dd}/${mm}` : dayKey;
  if (dayKey === todayKey) return `Hoje (${shortDate})`;
  if (dayKey === yesterdayKey) return `Ontem (${shortDate})`;
  if (yy && mm && dd) {
    const dateObj = new Date(Number(yy), Number(mm) - 1, Number(dd));
    const dow = dateObj
      .toLocaleDateString('pt-BR', { weekday: 'short' })
      .replace('.', '');
    const cap = dow.charAt(0).toUpperCase() + dow.slice(1);
    return `${cap} (${shortDate})`;
  }
  return shortDate;
}

function describeHistoryPeriod(
  period: HistoryPeriodFilter,
  customDayKey: string,
  nowMs: number = Date.now()
): string {
  if (period === 'CUSTOM_DAY' && customDayKey) {
    return formatHistoryDayLabel(customDayKey, nowMs);
  }
  switch (period) {
    case 'TODAY':
      return 'Hoje';
    case 'YESTERDAY':
      return 'Ontem';
    case 'WEEK':
      return 'Semana (7 dias)';
    case 'MONTH':
      return 'Mês (30 dias)';
    default:
      return 'Tudo';
  }
}

interface RideHistoryPanelProps {
  records: AnalyzedRideRecord[];
  onDeleteRecord: (id: string) => void;
  onClearFiltered: (
    appFilter: 'Todas' | RideApp,
    decisionFilter: 'Todas' | 'accepted' | 'rejected',
    periodFilter?: HistoryPeriodFilter,
    customDayKey?: string
  ) => void;
}

export function RideHistoryPanel({
  records,
  onDeleteRecord,
  onClearFiltered,
}: RideHistoryPanelProps) {
  const [viewMode, setViewMode] = useState<'cards' | 'table'>('cards');
  const [appFilter, setAppFilter] = useState<'Todas' | RideApp>('Todas');
  const [categoryFilter, setCategoryFilter] = useState<string>('Todas');
  const [verdictFilter, setVerdictFilter] = useState<'Todos' | VerdictLevel>('Todos');
  const [decisionFilter, setDecisionFilter] = useState<
    'Todas' | 'accepted' | 'rejected'
  >('Todas');
  const [periodFilter, setPeriodFilter] = useState<HistoryPeriodFilter>('ALL');
  const [customDayKey, setCustomDayKey] = useState<string>('');
  const [confirmState, setConfirmState] = useState<
    | { kind: 'delete'; record: AnalyzedRideRecord }
    | { kind: 'clear'; count: number; appDesc: string; decDesc: string; periodDesc: string }
    | null
  >(null);

  const todayKey = dayKeyFromTimestamp(Date.now());

  const matchingClearCount = useMemo(() => {
    const nowMs = Date.now();
    return records.filter((item) => {
      const matchApp = appFilter === 'Todas' || item.offer.app === appFilter;
      const matchDecision =
        decisionFilter === 'Todas' || item.decision === decisionFilter;
      const matchPeriod = matchesHistoryPeriod(
        item.offer.timestamp,
        periodFilter,
        customDayKey,
        nowMs
      );
      return matchApp && matchDecision && matchPeriod;
    }).length;
  }, [records, appFilter, decisionFilter, periodFilter, customDayKey]);

  const filtered = useMemo(() => {
    const nowMs = Date.now();
    return records
      .filter((item) => {
        if (appFilter !== 'Todas' && item.offer.app !== appFilter) return false;
        if (categoryFilter !== 'Todas' && item.offer.category !== categoryFilter) {
          return false;
        }
        if (verdictFilter !== 'Todos' && item.calc.verdict !== verdictFilter) return false;
        if (decisionFilter !== 'Todas' && item.decision !== decisionFilter) return false;
        if (!matchesHistoryPeriod(item.offer.timestamp, periodFilter, customDayKey, nowMs)) {
          return false;
        }
        return true;
      })
      .sort((a, b) => b.offer.timestamp - a.offer.timestamp);
  }, [records, appFilter, categoryFilter, verdictFilter, decisionFilter, periodFilter, customDayKey]);

  const groupedByDay = useMemo(() => {
    const groups = new Map<string, AnalyzedRideRecord[]>();
    for (const item of filtered) {
      const key = dayKeyFromTimestamp(item.offer.timestamp);
      const list = groups.get(key);
      if (list) {
        list.push(item);
      } else {
        groups.set(key, [item]);
      }
    }
    return Array.from(groups.entries()).map(([dayKey, items]) => {
      const accepted = items.filter((r) => r.decision === 'accepted');
      const acceptedGross = accepted.reduce((sum, r) => sum + r.offer.fareBRL, 0);
      return {
        dayKey,
        label: formatHistoryDayLabel(dayKey),
        items,
        acceptedCount: accepted.length,
        acceptedGross,
      };
    });
  }, [filtered]);

  const exportCsv = () => {
    if (filtered.length === 0) return;
    const header = [
      'Data/Hora',
      'Aplicativo',
      'Categoria',
      'Nota Passageiro',
      'Região Embarque',
      'Endereço Embarque',
      'Região Destino',
      'Endereço Destino',
      'Valor (R$)',
      'Tempo Embarque (min)',
      'Dist. Embarque (km)',
      'Tempo Corrida (min)',
      'Dist. Corrida (km)',
      'Dist. Total (km)',
      'Tempo Total (min)',
      'R$/km Bruto',
      'R$/hora Bruto',
      'Lucro Líquido (R$)',
      'Semáforo',
      'Decisão',
    ];
    const rows = filtered.map((r) => [
      new Date(r.offer.timestamp).toLocaleString('pt-BR'),
      r.offer.app,
      r.offer.category,
      r.offer.passengerRating || '—',
      `"${(r.offer.originRegion || extractRegion(r.offer.originAddress)).replace(/"/g, '""')}"`,
      `"${r.offer.originAddress.replace(/"/g, '""')}"`,
      `"${(r.offer.destinationRegion || extractRegion(r.offer.destinationAddress)).replace(/"/g, '""')}"`,
      `"${r.offer.destinationAddress.replace(/"/g, '""')}"`,
      r.offer.fareBRL.toFixed(2),
      String(r.offer.pickupTimeMin),
      r.offer.pickupDistanceKm.toFixed(1),
      String(r.offer.tripTimeMin),
      r.offer.tripDistanceKm.toFixed(1),
      r.calc.totalDistanceKm.toFixed(1),
      String(r.calc.totalTimeMin),
      r.calc.grossPerKm.toFixed(2),
      r.calc.grossPerHour.toFixed(2),
      r.calc.netProfitBRL.toFixed(2),
      r.calc.verdictLabel,
      r.decision === 'accepted'
        ? r.autoAccepted
          ? r.autoAcceptReason
            ? `"Aceita automaticamente (${r.autoAcceptReason.replace(/"/g, '""')})"`
            : 'Aceita automaticamente'
          : 'Aceita'
        : r.decision === 'rejected'
          ? 'Recusada'
          : 'Registrada',
    ]);
    const csvContent =
      '\uFEFF' + [header.join(';'), ...rows.map((row) => row.join(';'))].join('\n');
    const blob = new Blob([csvContent], { type: 'text/csv;charset=utf-8;' });
    const url = URL.createObjectURL(blob);
    const link = document.createElement('a');
    link.href = url;
    link.download = `click-certo-corridas-${new Date().toISOString().slice(0, 10)}.csv`;
    link.click();
    URL.revokeObjectURL(url);
  };

  const verdictLabelMap: Record<
    VerdictLevel,
    { text: string; cls: string; borderCls: string }
  > = {
    green: {
      text: 'Ótima · Aceitar',
      cls: 'text-emerald-600 dark:text-emerald-400',
      borderCls: 'border-emerald-500/30',
    },
    yellow: {
      text: 'Avaliar · Média',
      cls: 'text-amber-600 dark:text-amber-400',
      borderCls: 'border-amber-500/30',
    },
    red: {
      text: 'Ruim · Recusar',
      cls: 'text-rose-600 dark:text-rose-400',
      borderCls: 'border-rose-500/30',
    },
  };

  const decisionText = (record: AnalyzedRideRecord) => {
    if (record.decision === 'accepted') {
      if (record.autoAccepted) {
        return record.autoAcceptReason
          ? `Aceita automaticamente (${record.autoAcceptReason})`
          : 'Aceita automaticamente';
      }
      return 'Aceita pelo motorista';
    }
    if (record.decision === 'rejected') return 'Recusada';
    if (record.decision === 'expired') return 'Tempo expirado';
    return 'Salva pelo leitor';
  };

  return (
    <section className="rounded-2xl border border-slate-200 dark:border-slate-800 bg-white dark:bg-slate-900 overflow-hidden">
      <div className="p-5 border-b border-slate-200 dark:border-slate-800 flex flex-wrap items-center justify-between gap-4">
        <div>
          <h2 className="text-lg font-semibold text-slate-900 dark:text-white">
            Histórico e Cartões Salvos das Corridas
          </h2>
          <p className="text-xs text-slate-500 dark:text-slate-400 mt-0.5">
            {filtered.length} cartões registrados com endereço, nota, valor, tempo até embarque e tempo da viagem
          </p>
        </div>

        <div className="flex flex-wrap items-center gap-2">
          {/* Cards vs Table Switch */}
          <div className="inline-flex p-1 rounded-xl bg-slate-100 dark:bg-slate-800">
            <button
              type="button"
              onClick={() => setViewMode('cards')}
              className={`px-3 py-1.5 rounded-lg text-xs font-medium inline-flex items-center gap-1.5 transition-colors ${
                viewMode === 'cards'
                  ? 'bg-white dark:bg-slate-900 text-slate-900 dark:text-white shadow-sm'
                  : 'text-slate-600 dark:text-slate-400'
              }`}
            >
              <LayoutGrid className="w-3.5 h-3.5" />
              Cartões
            </button>
            <button
              type="button"
              onClick={() => setViewMode('table')}
              className={`px-3 py-1.5 rounded-lg text-xs font-medium inline-flex items-center gap-1.5 transition-colors ${
                viewMode === 'table'
                  ? 'bg-white dark:bg-slate-900 text-slate-900 dark:text-white shadow-sm'
                  : 'text-slate-600 dark:text-slate-400'
              }`}
            >
              <Table2 className="w-3.5 h-3.5" />
              Tabela
            </button>
          </div>

          {/* App filter */}
          <div className="inline-flex p-1 rounded-xl bg-slate-100 dark:bg-slate-800">
            {(['Todas', 'Uber', '99', 'InDrive'] as const).map((app) => (
              <button
                key={app}
                type="button"
                onClick={() => setAppFilter(app)}
                className={`px-3 py-1.5 rounded-lg text-xs font-medium transition-colors whitespace-nowrap ${
                  appFilter === app
                    ? 'bg-white dark:bg-slate-900 text-slate-900 dark:text-white shadow-sm'
                    : 'text-slate-600 dark:text-slate-400'
                }`}
              >
                {app}
              </button>
            ))}
          </div>

          <select
            value={categoryFilter}
            onChange={(e) => setCategoryFilter(e.target.value)}
            aria-label="Filtrar por categoria"
            className="rounded-xl border border-slate-200 dark:border-slate-700 bg-slate-50 dark:bg-slate-950 px-3 py-2 text-xs font-medium text-slate-700 dark:text-slate-200"
          >
            <option value="Todas">Todas categorias</option>
            {ALL_MAIN_CATEGORIES.map((cat) => (
              <option key={cat} value={cat}>
                {cat}
              </option>
            ))}
          </select>

          <select
            value={decisionFilter}
            onChange={(e) =>
              setDecisionFilter(e.target.value as 'Todas' | 'accepted' | 'rejected')
            }
            aria-label="Filtrar por decisão"
            className="rounded-xl border border-slate-200 dark:border-slate-700 bg-slate-50 dark:bg-slate-950 px-3 py-2 text-xs font-medium text-slate-700 dark:text-slate-200"
          >
            <option value="Todas">Todas decisões</option>
            <option value="accepted">Somente Aceitas</option>
            <option value="rejected">Somente Recusadas</option>
          </select>

          <select
            value={verdictFilter}
            onChange={(e) =>
              setVerdictFilter(e.target.value as 'Todos' | VerdictLevel)
            }
            aria-label="Filtrar por semáforo"
            className="rounded-xl border border-slate-200 dark:border-slate-700 bg-slate-50 dark:bg-slate-950 px-3 py-2 text-xs font-medium text-slate-700 dark:text-slate-200"
          >
            <option value="Todos">Todos semáforos</option>
            <option value="green">Ótima (Verde)</option>
            <option value="yellow">Avaliar (Amarelo)</option>
            <option value="red">Recusar (Vermelho)</option>
          </select>

          <button
            type="button"
            onClick={exportCsv}
            disabled={filtered.length === 0}
            className="px-3.5 py-2 rounded-xl border border-slate-200 dark:border-slate-700 text-xs font-semibold text-slate-700 dark:text-slate-200 hover:bg-slate-50 dark:hover:bg-slate-800 inline-flex items-center gap-1.5 disabled:opacity-40 transition-colors"
          >
            <Download className="w-3.5 h-3.5" />
            Exportar CSV
          </button>

          {records.length > 0 && (
            <button
              type="button"
              disabled={matchingClearCount === 0}
              onClick={() => {
                const appDesc = appFilter === 'Todas' ? 'todos os apps' : appFilter;
                const decDesc =
                  decisionFilter === 'accepted'
                    ? 'somente corridas aceitas'
                    : decisionFilter === 'rejected'
                      ? 'somente corridas recusadas'
                      : 'todas as corridas (aceitas e recusadas)';
                const periodDesc = describeHistoryPeriod(periodFilter, customDayKey);
                setConfirmState({
                  kind: 'clear',
                  count: matchingClearCount,
                  appDesc,
                  decDesc,
                  periodDesc,
                });
              }}
              className="px-3.5 py-2 rounded-xl border border-rose-200 dark:border-rose-900/60 text-xs font-semibold text-rose-600 dark:text-rose-400 hover:bg-rose-50 dark:hover:bg-rose-950/50 disabled:opacity-40 transition-colors"
            >
              {appFilter === 'Todas' &&
              decisionFilter === 'Todas' &&
              periodFilter === 'ALL' &&
              !customDayKey
                ? 'Limpar Tudo'
                : `Limpar (${appFilter === 'Todas' ? 'Todos' : appFilter} · ${describeHistoryPeriod(periodFilter, customDayKey)})`}
            </button>
          )}
        </div>
      </div>

      {/* Period / Day separation bar + Calendar date picker */}
      <div className="px-5 py-3 border-b border-slate-200 dark:border-slate-800 bg-slate-50/70 dark:bg-slate-950/40 flex flex-wrap items-center justify-between gap-2.5">
        <div className="inline-flex flex-wrap p-1 rounded-xl bg-slate-200/70 dark:bg-slate-800">
          {(
            [
              { id: 'ALL', label: 'Tudo' },
              { id: 'TODAY', label: 'Hoje' },
              { id: 'YESTERDAY', label: 'Ontem' },
              { id: 'WEEK', label: 'Semana' },
              { id: 'MONTH', label: 'Mês' },
            ] as const
          ).map((opt) => {
            const active = periodFilter === opt.id && !customDayKey;
            return (
              <button
                key={opt.id}
                type="button"
                onClick={() => {
                  setCustomDayKey('');
                  setPeriodFilter(opt.id);
                }}
                className={`px-3 py-1.5 rounded-lg text-xs font-medium transition-colors whitespace-nowrap ${
                  active
                    ? 'bg-white dark:bg-slate-900 text-slate-900 dark:text-white shadow-sm'
                    : 'text-slate-600 dark:text-slate-400 hover:text-slate-900 dark:hover:text-white'
                }`}
              >
                {opt.label}
              </button>
            );
          })}
        </div>

        <div className="flex items-center gap-2">
          <label className="inline-flex items-center gap-2 rounded-xl border border-slate-200 dark:border-slate-700 bg-white dark:bg-slate-900 px-3 py-1.5 text-xs font-medium text-slate-700 dark:text-slate-200 cursor-pointer">
            <Calendar className="w-3.5 h-3.5 text-sky-500 shrink-0" />
            <span className="whitespace-nowrap">Dia no calendário:</span>
            <input
              type="date"
              max={todayKey}
              value={customDayKey}
              aria-label="Escolher dia no calendário"
              onChange={(e) => {
                const val = e.target.value;
                if (val) {
                  setCustomDayKey(val);
                  setPeriodFilter('CUSTOM_DAY');
                } else {
                  setCustomDayKey('');
                  setPeriodFilter('ALL');
                }
              }}
              className="bg-transparent text-xs font-mono font-semibold text-slate-900 dark:text-white focus:outline-none"
            />
          </label>

          {customDayKey && (
            <button
              type="button"
              onClick={() => {
                setCustomDayKey('');
                setPeriodFilter('ALL');
              }}
              className="inline-flex items-center gap-1 px-2.5 py-1.5 rounded-xl border border-rose-200 dark:border-rose-900/60 text-xs font-semibold text-rose-600 dark:text-rose-400 hover:bg-rose-50 dark:hover:bg-rose-950/40 transition-colors"
            >
              <X className="w-3.5 h-3.5" />
              Limpar dia
            </button>
          )}
        </div>
      </div>

      {filtered.length === 0 ? (
        <div className="p-12 text-center space-y-2">
          <p className="text-sm font-medium text-slate-800 dark:text-slate-200">
            Nenhuma corrida registrada para este filtro
          </p>
          <p className="text-xs text-slate-500 dark:text-slate-400 max-w-md mx-auto">
            Quando aparecer uma corrida no Simulador ou no Leitor IA, todos os dados completos do cartão (endereços, nota, valor, tempo até buscar e duração) ficam salvos aqui.
          </p>
        </div>
      ) : viewMode === 'cards' ? (
        <div className="p-5 space-y-6">
          {groupedByDay.map((group) => (
            <div key={group.dayKey} className="space-y-3">
              <div className="flex flex-wrap items-center justify-between gap-2 px-3.5 py-2 rounded-xl bg-slate-100 dark:bg-slate-800/80 border border-slate-200 dark:border-slate-700/70">
                <span className="text-xs font-bold text-slate-900 dark:text-white">
                  {group.label}
                </span>
                <span className="text-xs font-semibold font-mono tabular-nums text-emerald-600 dark:text-emerald-400">
                  {group.items.length} {group.items.length === 1 ? 'corrida' : 'corridas'}
                  {group.acceptedCount > 0
                    ? ` · ${group.acceptedCount} ${group.acceptedCount === 1 ? 'aceita' : 'aceitas'} (${formatBRL(group.acceptedGross)})`
                    : ''}
                </span>
              </div>

              <div className="grid grid-cols-1 md:grid-cols-2 xl:grid-cols-3 gap-4">
                {group.items.map((item) => {
            const vInfo = verdictLabelMap[item.calc.verdict];
            const originRegion =
              item.offer.originRegion || extractRegion(item.offer.originAddress);
            const destRegion =
              item.offer.destinationRegion ||
              extractRegion(item.offer.destinationAddress);

            return (
              <article
                key={item.offer.id}
                className={`rounded-2xl border ${vInfo.borderCls} bg-slate-50 dark:bg-slate-950 p-4 flex flex-col justify-between gap-3`}
              >
                {/* Card Top: App · Category · Timestamp · Rating */}
                <div className="flex items-start justify-between gap-2">
                  <div className="min-w-0">
                    <div className="flex items-center gap-1.5 text-xs text-slate-500 dark:text-slate-400">
                      <span className="font-semibold text-slate-900 dark:text-white">
                        {item.offer.app}
                      </span>
                      <span aria-hidden="true">·</span>
                      <span className="truncate">{item.offer.category}</span>
                      <span aria-hidden="true">·</span>
                      <span className="font-mono tabular-nums">
                        {new Date(item.offer.timestamp).toLocaleString('pt-BR', {
                          day: '2-digit',
                          month: '2-digit',
                          hour: '2-digit',
                          minute: '2-digit',
                        })}
                      </span>
                    </div>
                    <p className={`text-xs font-semibold mt-0.5 ${vInfo.cls}`}>
                      {vInfo.text} · {decisionText(item)}
                    </p>
                  </div>

                  <div className="flex items-center gap-2 shrink-0">
                    <span className="inline-flex items-center gap-1 text-xs font-mono tabular-nums font-semibold text-amber-500 dark:text-amber-300">
                      <Star className="w-3.5 h-3.5 fill-amber-400 text-amber-400" />
                      {item.offer.passengerRating || '—'}
                    </span>
                    <button
                      type="button"
                      onClick={() => setConfirmState({ kind: 'delete', record: item })}
                      aria-label="Excluir cartão"
                      className="p-1.5 rounded-lg text-slate-400 hover:text-rose-500 hover:bg-rose-500/10 transition-colors"
                    >
                      <Trash2 className="w-3.5 h-3.5" />
                    </button>
                  </div>
                </div>

                {/* Fare & Key Metrics */}
                <div className="grid grid-cols-3 gap-2 py-2.5 border-y border-slate-200 dark:border-slate-800">
                  <div>
                    <span className="block text-[11px] text-slate-500 dark:text-slate-400">
                      Valor Pago
                    </span>
                    <span className="text-base font-bold font-mono tabular-nums text-slate-900 dark:text-white">
                      {formatBRL(item.offer.fareBRL)}
                    </span>
                  </div>
                  <div>
                    <span className="block text-[11px] text-slate-500 dark:text-slate-400">
                      Por km / hora
                    </span>
                    <span className="text-xs font-mono tabular-nums font-semibold text-slate-800 dark:text-slate-200 block">
                      {formatBRL(item.calc.grossPerKm)}/km
                    </span>
                    <span className="text-xs font-mono tabular-nums font-semibold text-slate-800 dark:text-slate-200 block">
                      {formatBRL(item.calc.grossPerHour)}/h
                    </span>
                  </div>
                  <div className="text-right">
                    <span className="block text-[11px] text-slate-500 dark:text-slate-400">
                      Lucro Líquido
                    </span>
                    <span className="text-base font-bold font-mono tabular-nums text-emerald-600 dark:text-emerald-400">
                      {formatBRL(item.calc.netProfitBRL)}
                    </span>
                  </div>
                </div>

                {/* Full Origin & Destination Details + Map Links */}
                <div className="space-y-2.5 text-xs">
                  <div className="flex items-start gap-2">
                    <Navigation className="w-3.5 h-3.5 text-sky-500 mt-0.5 shrink-0" />
                    <div className="min-w-0 flex-1">
                      <p className="text-[11px] text-slate-500 dark:text-slate-400">
                        Partida · <strong className="text-slate-700 dark:text-slate-300">{originRegion}</strong>
                      </p>
                      <p className="text-slate-800 dark:text-slate-200 leading-snug">
                        {item.offer.originAddress}
                      </p>
                      <p className="font-mono tabular-nums text-[11px] text-sky-600 dark:text-sky-400 mt-0.5 inline-flex items-center gap-1">
                        <Clock className="w-3 h-3" />
                        Busca: {item.offer.pickupTimeMin} min ({item.offer.pickupDistanceKm.toFixed(1)} km)
                      </p>
                    </div>
                    {isLocatableAddress(item.offer.originAddress) && (
                      <a
                        href={buildMapsPlaceUrl(item.offer.originAddress)}
                        target="_blank"
                        rel="noopener noreferrer"
                        title="Localizar partida no mapa"
                        aria-label="Localizar partida no mapa"
                        className="shrink-0 p-1.5 rounded-lg border border-sky-500/30 bg-sky-500/10 text-sky-600 dark:text-sky-400 hover:bg-sky-500/20 transition-colors"
                      >
                        <MapPin className="w-3.5 h-3.5" />
                      </a>
                    )}
                  </div>

                  <div className="flex items-start gap-2">
                    <MapPin className="w-3.5 h-3.5 text-emerald-500 mt-0.5 shrink-0" />
                    <div className="min-w-0 flex-1">
                      <p className="text-[11px] text-slate-500 dark:text-slate-400">
                        Destino · <strong className="text-slate-700 dark:text-slate-300">{destRegion}</strong>
                      </p>
                      <p className="text-slate-800 dark:text-slate-200 leading-snug">
                        {item.offer.destinationAddress}
                      </p>
                      <p className="font-mono tabular-nums text-[11px] text-emerald-600 dark:text-emerald-400 mt-0.5 inline-flex items-center gap-1">
                        <Clock className="w-3 h-3" />
                        Corrida: {item.offer.tripTimeMin} min ({item.offer.tripDistanceKm.toFixed(1)} km)
                      </p>
                    </div>
                    {isLocatableAddress(item.offer.destinationAddress) && (
                      <a
                        href={buildMapsPlaceUrl(item.offer.destinationAddress)}
                        target="_blank"
                        rel="noopener noreferrer"
                        title="Localizar destino no mapa"
                        aria-label="Localizar destino no mapa"
                        className="shrink-0 p-1.5 rounded-lg border border-emerald-500/30 bg-emerald-500/10 text-emerald-600 dark:text-emerald-400 hover:bg-emerald-500/20 transition-colors"
                      >
                        <MapPin className="w-3.5 h-3.5" />
                      </a>
                    )}
                  </div>

                  {isLocatableAddress(item.offer.originAddress) &&
                    isLocatableAddress(item.offer.destinationAddress) && (
                      <a
                        href={buildMapsDirectionsUrl(
                          item.offer.originAddress,
                          item.offer.destinationAddress
                        )}
                        target="_blank"
                        rel="noopener noreferrer"
                        className="w-full mt-1 py-1.5 px-3 rounded-lg border border-slate-200 dark:border-slate-700 bg-white dark:bg-slate-900 hover:bg-slate-100 dark:hover:bg-slate-800 text-[11px] font-semibold text-slate-700 dark:text-slate-200 inline-flex items-center justify-center gap-1.5 transition-colors"
                      >
                        <Route className="w-3.5 h-3.5 text-emerald-500" />
                        Ver rota completa no mapa
                      </a>
                    )}
                </div>
              </article>
            );
          })}
              </div>
            </div>
          ))}
        </div>
      ) : (
        <div className="overflow-x-auto">
          <table className="w-full text-left border-collapse text-xs">
            <thead>
              <tr className="border-b border-slate-200 dark:border-slate-800 text-slate-500 dark:text-slate-400 bg-slate-50/70 dark:bg-slate-950/50">
                <th className="py-3 px-4 font-medium">App / Nota / Hora</th>
                <th className="py-3 px-4 font-medium">Origem → Destino</th>
                <th className="py-3 px-4 font-medium text-right">Valor</th>
                <th className="py-3 px-4 font-medium text-right">Busca</th>
                <th className="py-3 px-4 font-medium text-right">Corrida</th>
                <th className="py-3 px-4 font-medium text-right">R$/km · R$/h</th>
                <th className="py-3 px-4 font-medium text-right">Lucro Líq.</th>
                <th className="py-3 px-4 font-medium">Semáforo</th>
                <th className="py-3 px-4 font-medium text-right">Ação</th>
              </tr>
            </thead>
            <tbody className="divide-y divide-slate-100 dark:divide-slate-800/80">
              {groupedByDay.map((group) => (
                <Fragment key={group.dayKey}>
                  <tr className="bg-slate-100/90 dark:bg-slate-800/70">
                    <td colSpan={9} className="py-2 px-4">
                      <div className="flex items-center justify-between gap-2">
                        <span className="font-bold text-slate-900 dark:text-white">
                          {group.label}
                        </span>
                        <span className="font-semibold font-mono tabular-nums text-emerald-600 dark:text-emerald-400">
                          {group.items.length} {group.items.length === 1 ? 'corrida' : 'corridas'}
                          {group.acceptedCount > 0
                            ? ` · ${group.acceptedCount} ${group.acceptedCount === 1 ? 'aceita' : 'aceitas'} (${formatBRL(group.acceptedGross)})`
                            : ''}
                        </span>
                      </div>
                    </td>
                  </tr>
                  {group.items.map((item) => {
                const vInfo = verdictLabelMap[item.calc.verdict];
                return (
                  <tr
                    key={item.offer.id}
                    className="hover:bg-slate-50/80 dark:hover:bg-slate-800/40 transition-colors"
                  >
                    <td className="py-3 px-4 whitespace-nowrap">
                      <span className="font-semibold text-slate-900 dark:text-white">
                        {item.offer.app}
                      </span>
                      <span className="text-slate-400 mx-1">·</span>
                      <span className="text-slate-600 dark:text-slate-300 font-medium">
                        {item.offer.category}
                      </span>
                      <span className="block font-mono tabular-nums text-slate-500 dark:text-slate-400 mt-0.5">
                        <span className="text-amber-500">★ {item.offer.passengerRating || '—'}</span>
                        {' · '}
                        {new Date(item.offer.timestamp).toLocaleTimeString('pt-BR', {
                          hour: '2-digit',
                          minute: '2-digit',
                        })}
                      </span>
                    </td>
                    <td className="py-3 px-4 max-w-[280px]">
                      <div className="flex items-center gap-1.5">
                        <p className="truncate text-slate-800 dark:text-slate-200 flex-1">
                          {item.offer.originAddress}
                        </p>
                        {isLocatableAddress(item.offer.originAddress) && (
                          <a
                            href={buildMapsPlaceUrl(item.offer.originAddress)}
                            target="_blank"
                            rel="noopener noreferrer"
                            title="Abrir partida no mapa"
                            aria-label="Abrir partida no mapa"
                            className="shrink-0 text-sky-500 hover:text-sky-400"
                          >
                            <MapPin className="w-3.5 h-3.5" />
                          </a>
                        )}
                      </div>
                      <div className="flex items-center gap-1.5 mt-0.5">
                        <p className="truncate text-slate-500 dark:text-slate-400 flex-1">
                          → {item.offer.destinationAddress}
                        </p>
                        {isLocatableAddress(item.offer.destinationAddress) && (
                          <a
                            href={buildMapsPlaceUrl(item.offer.destinationAddress)}
                            target="_blank"
                            rel="noopener noreferrer"
                            title="Abrir destino no mapa"
                            aria-label="Abrir destino no mapa"
                            className="shrink-0 text-emerald-500 hover:text-emerald-400"
                          >
                            <MapPin className="w-3.5 h-3.5" />
                          </a>
                        )}
                      </div>
                    </td>
                    <td className="py-3 px-4 text-right font-mono tabular-nums font-semibold text-slate-900 dark:text-white whitespace-nowrap">
                      {formatBRL(item.offer.fareBRL)}
                    </td>
                    <td className="py-3 px-4 text-right font-mono tabular-nums text-slate-600 dark:text-slate-300 whitespace-nowrap">
                      {item.offer.pickupTimeMin}m · {item.offer.pickupDistanceKm.toFixed(1)}km
                    </td>
                    <td className="py-3 px-4 text-right font-mono tabular-nums text-slate-600 dark:text-slate-300 whitespace-nowrap">
                      {item.offer.tripTimeMin}m · {item.offer.tripDistanceKm.toFixed(1)}km
                    </td>
                    <td className="py-3 px-4 text-right font-mono tabular-nums font-semibold text-slate-900 dark:text-white whitespace-nowrap">
                      {formatBRL(item.calc.grossPerKm)}/km · {formatBRL(item.calc.grossPerHour)}/h
                    </td>
                    <td className="py-3 px-4 text-right font-mono tabular-nums text-emerald-600 dark:text-emerald-400 font-semibold whitespace-nowrap">
                      {formatBRL(item.calc.netProfitBRL)}
                    </td>
                    <td className={`py-3 px-4 font-semibold whitespace-nowrap ${vInfo.cls}`}>
                      <div>{vInfo.text}</div>
                      {item.decision === 'accepted' && item.autoAccepted && (
                        <div className="text-[11px] font-medium text-emerald-600 dark:text-emerald-400">
                          Aceita automaticamente
                        </div>
                      )}
                    </td>
                    <td className="py-3 px-4 text-right">
                      <button
                        type="button"
                        onClick={() => setConfirmState({ kind: 'delete', record: item })}
                        aria-label="Excluir corrida"
                        className="p-1.5 rounded-lg text-slate-400 hover:text-rose-500 hover:bg-rose-500/10 transition-colors"
                      >
                        <Trash2 className="w-3.5 h-3.5" />
                      </button>
                    </td>
                  </tr>
                );
              })}
                </Fragment>
              ))}
            </tbody>
          </table>
        </div>
      )}

      <ConfirmActionModal
        open={confirmState !== null}
        title={confirmState?.kind === 'clear' ? 'Limpar histórico' : 'Excluir corrida'}
        message={
          confirmState?.kind === 'clear'
            ? `Deseja limpar ${confirmState.decDesc} de ${confirmState.appDesc} no período "${confirmState.periodDesc}" (${confirmState.count} registro${confirmState.count === 1 ? '' : 's'})? Esta ação remove os registros selecionados do histórico.`
            : confirmState?.kind === 'delete'
              ? `Deseja excluir a corrida ${confirmState.record.offer.app} de ${formatBRL(confirmState.record.offer.fareBRL)} do histórico?`
              : ''
        }
        confirmLabel={confirmState?.kind === 'clear' ? 'Limpar' : 'Excluir'}
        onCancel={() => setConfirmState(null)}
        onConfirm={() => {
          if (!confirmState) return;
          if (confirmState.kind === 'clear') {
            onClearFiltered(appFilter, decisionFilter, periodFilter, customDayKey);
          } else {
            onDeleteRecord(confirmState.record.offer.id);
          }
          setConfirmState(null);
        }}
      />
    </section>
  );
}
