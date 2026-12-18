import { AlertTriangle, CheckCircle2, XCircle } from 'lucide-react';
import type { RideCalculation, RideOffer } from '../types/ride';
import { formatBRL } from '../utils/rideCalculator';

interface SemaphoreOverlayCardProps {
  offer: RideOffer;
  calc: RideCalculation;
  compact?: boolean;
  onDismiss?: () => void;
  dismissHint?: string;
}

export function SemaphoreOverlayCard({
  offer,
  calc,
  compact = false,
  onDismiss,
  dismissHint,
}: SemaphoreOverlayCardProps) {
  const verdictStyles = {
    green: {
      container:
        'bg-emerald-950/95 border-emerald-500/50 text-emerald-50 dark:bg-emerald-950/95',
      headerBg: 'bg-emerald-600 text-white',
      metricHighlight: 'text-emerald-300',
      Icon: CheckCircle2,
    },
    yellow: {
      container:
        'bg-amber-950/95 border-amber-500/50 text-amber-50 dark:bg-amber-950/95',
      headerBg: 'bg-amber-600 text-white',
      metricHighlight: 'text-amber-300',
      Icon: AlertTriangle,
    },
    red: {
      container:
        'bg-rose-950/95 border-rose-500/50 text-rose-50 dark:bg-rose-950/95',
      headerBg: 'bg-rose-600 text-white',
      metricHighlight: 'text-rose-300',
      Icon: XCircle,
    },
  }[calc.verdict];

  const VerdictIcon = verdictStyles.Icon;

  return (
    <div
      onClick={onDismiss}
      className={`rounded-2xl border shadow-xl backdrop-blur-md overflow-hidden ${verdictStyles.container} ${
        onDismiss ? 'cursor-pointer select-none' : ''
      }`}
      role="status"
      aria-live="polite"
    >
      <div
        className={`flex items-center justify-between gap-2 px-3.5 py-2 text-xs font-semibold ${verdictStyles.headerBg}`}
      >
        <div className="flex items-center gap-1.5 min-w-0">
          <VerdictIcon className="w-4 h-4 shrink-0" />
          <span className="truncate">{calc.verdictLabel}</span>
        </div>
        <span className="font-mono tabular-nums text-[11px] opacity-90 whitespace-nowrap shrink-0">
          {offer.app} · {offer.category}
        </span>
      </div>

      <div className={compact ? 'p-3 space-y-2.5' : 'p-4 space-y-3'}>
        <div className="grid grid-cols-2 gap-3">
          <div>
            <p className="text-[11px] text-white/70">Ganho por km</p>
            <p
              className={`font-mono tabular-nums font-bold ${
                compact ? 'text-xl' : 'text-2xl'
              } ${verdictStyles.metricHighlight}`}
            >
              {formatBRL(calc.grossPerKm)}
              <span className="text-xs font-normal text-white/70">/km</span>
            </p>
            <p className="text-[11px] font-mono tabular-nums text-white/65">
              Líq: {formatBRL(calc.netPerKm)}/km
            </p>
          </div>

          <div>
            <p className="text-[11px] text-white/70">Ganho por hora</p>
            <p
              className={`font-mono tabular-nums font-bold ${
                compact ? 'text-xl' : 'text-2xl'
              } ${verdictStyles.metricHighlight}`}
            >
              {formatBRL(calc.grossPerHour)}
              <span className="text-xs font-normal text-white/70">/h</span>
            </p>
            <p className="text-[11px] font-mono tabular-nums text-white/65">
              Líq: {formatBRL(calc.netPerHour)}/h
            </p>
          </div>
        </div>

        <div className="h-px bg-white/10" />

        <div className="grid grid-cols-3 gap-2 text-xs">
          <div>
            <span className="block text-[11px] text-white/65">Dist. Total</span>
            <span className="font-mono tabular-nums font-semibold text-white">
              {calc.totalDistanceKm.toFixed(1)} km
            </span>
          </div>
          <div>
            <span className="block text-[11px] text-white/65">Tempo Total</span>
            <span className="font-mono tabular-nums font-semibold text-white">
              {calc.totalTimeMin} min
            </span>
          </div>
          <div>
            <span className="block text-[11px] text-white/65">Lucro Líq.</span>
            <span className="font-mono tabular-nums font-semibold text-white">
              {formatBRL(calc.netProfitBRL)}
            </span>
          </div>
        </div>

        <p className="text-[11px] text-white/75 leading-snug">
          {calc.verdictReason}
        </p>

        {dismissHint && (
          <p className="text-[11px] font-medium text-white/90 pt-1 border-t border-white/15 text-center">
            {dismissHint}
          </p>
        )}
      </div>
    </div>
  );
}
