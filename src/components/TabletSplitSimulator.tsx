import {
  ArrowDown,
  Crosshair,
  MapPin,
  MousePointerClick,
  Navigation,
  PauseCircle,
  Play,
  Star,
} from 'lucide-react';
import { useEffect, useRef, useState } from 'react';
import type {
  AutomationConfig,
  RideCalculation,
  RideOffer,
  SplitApp,
  SplitZoneId,
} from '../types/ride';
import { formatBRL } from '../utils/rideCalculator';
import type { GestureEffect } from './DriverPhoneSimulator';
import { SemaphoreOverlayCard } from './SemaphoreOverlayCard';

interface TabletSplitSimulatorProps {
  paneCount?: 2 | 3;
  orientation?: 'horizontal' | 'vertical';
  onChangeOrientation?: (orientation: 'horizontal' | 'vertical') => void;
  splitOffers: Record<SplitZoneId, RideOffer | null>;
  splitCalcs: Record<SplitZoneId, RideCalculation | null>;
  automation: AutomationConfig;
  onChangeZoneApp: (zoneId: SplitZoneId, app: SplitApp) => void;
  onSelectClickerZone: (zoneId: SplitZoneId) => void;
  onUpdateTapPoint: (xPercent: number, yPercent: number) => void;
  onToggleAutomation: () => void;
  pauseRemainingMs: number;
  nextActionInMs: number;
  actionCount: number;
  lastGesture: GestureEffect | null;
  onTriggerZoneRide: (zoneId: SplitZoneId) => void;
  onTriggerAllRides: () => void;
  onAcceptZoneRide: (zoneId: SplitZoneId) => void;
  onRejectZoneRide: (zoneId: SplitZoneId) => void;
}

const ZONE_LABELS: Record<SplitZoneId, string> = {
  left: 'Tela 1 · Esquerda',
  center: 'Tela 2 · Centro',
  right: 'Tela 3 · Direita',
};

const ZONE_LABELS_SPLIT2_H: Record<SplitZoneId, string> = {
  left: 'Tela 1 · Esquerda',
  center: 'Tela 2 · Centro',
  right: 'Tela 2 · Direita',
};

const ZONE_LABELS_SPLIT2_V: Record<SplitZoneId, string> = {
  left: 'Tela 1 · Superior',
  center: 'Tela 2 · Centro',
  right: 'Tela 2 · Inferior',
};

const APP_STYLES: Record<
  SplitApp,
  { topBar: string; cta: string; title: string }
> = {
  Uber: {
    topBar: 'bg-neutral-950 text-white',
    cta: 'bg-neutral-900 hover:bg-neutral-800 text-white',
    title: 'Uber Driver',
  },
  '99': {
    topBar: 'bg-amber-400 text-neutral-950',
    cta: 'bg-amber-400 hover:bg-amber-300 text-neutral-950',
    title: '99 Motorista',
  },
  InDrive: {
    topBar: 'bg-lime-400 text-neutral-950',
    cta: 'bg-lime-400 hover:bg-lime-300 text-neutral-950',
    title: 'InDrive',
  },
  Waze: {
    topBar: 'bg-cyan-600 text-white',
    cta: 'bg-cyan-600 hover:bg-cyan-500 text-white',
    title: 'Waze Navegação',
  },
  Outro: {
    topBar: 'bg-slate-800 text-white',
    cta: 'bg-slate-700 hover:bg-slate-600 text-white',
    title: 'Outro App',
  },
};

export function TabletSplitSimulator({
  paneCount = 3,
  orientation = 'horizontal',
  onChangeOrientation,
  splitOffers,
  splitCalcs,
  automation,
  onChangeZoneApp,
  onSelectClickerZone,
  onUpdateTapPoint,
  onToggleAutomation,
  pauseRemainingMs,
  nextActionInMs,
  actionCount,
  lastGesture,
  onTriggerZoneRide,
  onTriggerAllRides,
  onAcceptZoneRide,
  onRejectZoneRide,
}: TabletSplitSimulatorProps) {
  const isSplit2 = paneCount === 2;
  const activeZones: SplitZoneId[] = isSplit2 ? ['left', 'right'] : ['left', 'center', 'right'];
  const zoneLabels = isSplit2
    ? orientation === 'vertical'
      ? ZONE_LABELS_SPLIT2_V
      : ZONE_LABELS_SPLIT2_H
    : ZONE_LABELS;
  const safeClickerZone: SplitZoneId = activeZones.includes(automation.activeClickerZone)
    ? automation.activeClickerZone
    : 'left';
  const clickerSurfaceRef = useRef<HTMLDivElement>(null);
  const [dismissedZones, setDismissedZones] = useState<
    Record<SplitZoneId, boolean>
  >({ left: false, center: false, right: false });

  useEffect(() => {
    setDismissedZones((prev) => ({ ...prev, left: false }));
  }, [splitOffers.left?.id]);

  useEffect(() => {
    setDismissedZones((prev) => ({ ...prev, center: false }));
  }, [splitOffers.center?.id]);

  useEffect(() => {
    setDismissedZones((prev) => ({ ...prev, right: false }));
  }, [splitOffers.right?.id]);

  const isPausedByRide = pauseRemainingMs > 0;
  const pauseProgress =
    automation.pauseOnRideSec > 0
      ? Math.max(0, Math.min(1, pauseRemainingMs / (automation.pauseOnRideSec * 1000)))
      : 0;

  const handlePaneClick = (
    zoneId: SplitZoneId,
    e: React.MouseEvent<HTMLDivElement>
  ) => {
    if (zoneId !== safeClickerZone || splitOffers[zoneId]) return;
    const rect = clickerSurfaceRef.current?.getBoundingClientRect();
    if (!rect) return;
    const x = Math.round(((e.clientX - rect.left) / rect.width) * 100);
    const y = Math.round(((e.clientY - rect.top) / rect.height) * 100);
    onUpdateTapPoint(
      Math.max(10, Math.min(90, x)),
      Math.max(16, Math.min(88, y))
    );
  };

  return (
    <div className="space-y-4">
      {/* Toolbar */}
      <div className="flex flex-wrap items-center justify-between gap-3">
        <div className="text-xs text-slate-600 dark:text-slate-400">
          Leitura simultânea das {paneCount} divisões da tela · Clicador isolado na{' '}
          <strong className="text-slate-900 dark:text-white">
            {zoneLabels[safeClickerZone]} ({automation.splitZones[safeClickerZone]})
          </strong>
        </div>

        <div className="flex flex-wrap items-center gap-2">
          {isSplit2 && onChangeOrientation && (
            <div
              className="inline-flex p-0.5 rounded-xl border border-slate-200 dark:border-slate-700 bg-slate-100 dark:bg-slate-800"
              role="group"
              aria-label="Orientação da divisão em 2"
            >
              <button
                type="button"
                onClick={() => onChangeOrientation('horizontal')}
                className={`px-2.5 py-1.5 rounded-lg text-[11px] font-semibold transition-colors whitespace-nowrap ${
                  orientation === 'horizontal'
                    ? 'bg-white dark:bg-slate-900 text-slate-900 dark:text-white shadow-sm'
                    : 'text-slate-600 dark:text-slate-400'
                }`}
              >
                Lado a Lado
              </button>
              <button
                type="button"
                onClick={() => onChangeOrientation('vertical')}
                className={`px-2.5 py-1.5 rounded-lg text-[11px] font-semibold transition-colors whitespace-nowrap ${
                  orientation === 'vertical'
                    ? 'bg-white dark:bg-slate-900 text-slate-900 dark:text-white shadow-sm'
                    : 'text-slate-600 dark:text-slate-400'
                }`}
              >
                Superior / Inferior
              </button>
            </div>
          )}

          <button
            type="button"
            onClick={onTriggerAllRides}
            className="px-3.5 py-2 rounded-xl text-xs font-semibold bg-slate-900 text-white hover:bg-slate-800 dark:bg-slate-100 dark:text-slate-950 dark:hover:bg-white transition-colors whitespace-nowrap min-h-[40px]"
          >
            Simular Corrida nas {paneCount} Telas
          </button>

          <button
            type="button"
            onClick={onToggleAutomation}
            className={`px-3.5 py-2 rounded-xl text-xs font-semibold inline-flex items-center gap-1.5 transition-colors whitespace-nowrap min-h-[40px] ${
              automation.enabled
                ? 'bg-rose-600 hover:bg-rose-500 text-white'
                : 'bg-emerald-600 hover:bg-emerald-500 text-white'
            }`}
          >
            {automation.enabled ? (
              <>
                <PauseCircle className="w-4 h-4" />
                Parar Clicador
              </>
            ) : (
              <>
                <Play className="w-4 h-4" />
                Iniciar Clicador
              </>
            )}
          </button>
        </div>
      </div>

      {/* Adaptive Multi-Window Frame */}
      <div
        className={`w-full mx-auto border-4 border-slate-800 dark:border-slate-700 bg-slate-950 shadow-2xl overflow-hidden rounded-[1.75rem] ${
          isSplit2 && orientation === 'vertical' ? 'max-w-[440px]' : ''
        }`}
      >
        {/* Top Status Bar */}
        <div className="px-4 py-2 bg-slate-950 border-b border-slate-800 flex flex-wrap items-center justify-between gap-3 text-xs text-slate-300">
          <span className="font-medium">
            {isSplit2
              ? orientation === 'vertical'
                ? 'Celular / Tablet Retrato · Dividida em 2'
                : 'Tablet / Celular Paisagem · Dividida em 2'
              : 'Tablet · Tela Dividida em 3 Partes'}
          </span>
          <div className="flex items-center gap-4 font-mono tabular-nums">
            <span>
              Clicador: {automation.splitZones[safeClickerZone]} ({zoneLabels[safeClickerZone]})
            </span>
            <span
              className={
                isPausedByRide
                  ? 'text-amber-400 font-semibold'
                  : automation.enabled
                    ? 'text-emerald-400 font-semibold'
                    : 'text-slate-400'
              }
            >
              {isPausedByRide
                ? `Pausa ${(pauseRemainingMs / 1000).toFixed(1)}s`
                : automation.enabled
                  ? `Próx. gesto ${(nextActionInMs / 1000).toFixed(1)}s (${actionCount})`
                  : 'Clicador parado'}
            </span>
          </div>
        </div>

        {/* 10s Pause Bar spanning Tablet Top when paused */}
        {isPausedByRide && (
          <div className="bg-amber-950/95 border-b border-amber-500/50 px-4 py-2">
            <div className="flex items-center justify-between text-xs text-amber-100">
              <span className="font-semibold">
                Corrida detectada — clicador autônomo pausado com segurança
              </span>
              <span className="font-mono tabular-nums font-bold text-amber-300">
                {(pauseRemainingMs / 1000).toFixed(1)}s
              </span>
            </div>
            <div className="mt-1.5 h-1.5 w-full bg-amber-900 rounded-full overflow-hidden">
              <div
                className="h-full bg-amber-400 origin-left transition-transform duration-100"
                style={{ transform: `scaleX(${pauseProgress})` }}
              />
            </div>
          </div>
        )}

        {/* Split Screen Panes (2 or 3) */}
        <div
          className={
            isSplit2
              ? orientation === 'vertical'
                ? 'grid grid-cols-1 divide-y divide-slate-800'
                : 'grid grid-cols-1 md:grid-cols-2 divide-y md:divide-y-0 md:divide-x divide-slate-800'
              : 'grid grid-cols-1 lg:grid-cols-3 divide-y lg:divide-y-0 lg:divide-x divide-slate-800'
          }
        >
          {activeZones.map((zoneId) => {
            const assignedApp = automation.splitZones[zoneId];
            const offer = splitOffers[zoneId];
            const calc = splitCalcs[zoneId];
            const isClickerPane = safeClickerZone === zoneId;
            const style = APP_STYLES[assignedApp];

            return (
              <div key={zoneId} className="flex flex-col bg-slate-900">
                {/* Pane App Bar & Controls */}
                <div className="p-2.5 bg-slate-950/90 border-b border-slate-800 flex flex-wrap items-center justify-between gap-2">
                  <div className="flex items-center gap-2">
                    <span className="text-[11px] font-medium text-slate-400">
                      {zoneLabels[zoneId]}
                    </span>
                    <select
                      value={assignedApp}
                      onChange={(e) =>
                        onChangeZoneApp(
                          zoneId,
                          e.target.value as SplitApp
                        )
                      }
                      aria-label={`Aplicativo da ${zoneLabels[zoneId]}`}
                      className="rounded-lg border border-slate-700 bg-slate-900 px-2 py-1 text-xs font-semibold text-white"
                    >
                      <option value="99">99</option>
                      <option value="Waze">Waze</option>
                      <option value="Uber">Uber</option>
                      <option value="InDrive">InDrive</option>
                    </select>
                  </div>

                  <div className="flex items-center gap-1.5">
                    <button
                      type="button"
                      onClick={() => onSelectClickerZone(zoneId)}
                      className={`px-2.5 py-1 rounded-lg text-[11px] font-semibold transition-colors whitespace-nowrap ${
                        isClickerPane
                          ? 'bg-emerald-600 text-white'
                          : 'bg-slate-800 text-slate-300 hover:bg-slate-700'
                      }`}
                    >
                      {isClickerPane ? 'Clicador Ativo' : 'Usar Clicador'}
                    </button>

                    <button
                      type="button"
                      onClick={() => onTriggerZoneRide(zoneId)}
                      className="px-2.5 py-1 rounded-lg text-[11px] font-semibold bg-slate-800 hover:bg-slate-700 text-slate-200 transition-colors whitespace-nowrap"
                    >
                      + Corrida
                    </button>
                  </div>
                </div>

                {/* App Header Strip inside the Split Pane */}
                <div
                  className={`px-3.5 py-2 flex items-center justify-between text-xs font-semibold ${style.topBar}`}
                >
                  <span>{style.title}</span>
                  <span className="font-mono tabular-nums text-[11px] opacity-85">
                    {isClickerPane
                      ? 'Zona do clicador'
                      : 'Leitura passiva'}
                  </span>
                </div>

                {/* Pane Viewport */}
                <div
                  ref={isClickerPane ? clickerSurfaceRef : undefined}
                  onClick={(e) => handlePaneClick(zoneId, e)}
                  className={`relative overflow-hidden select-none ${
                    isSplit2 && orientation === 'vertical' ? 'h-[310px]' : 'h-[500px]'
                  } ${
                    isClickerPane && !offer
                      ? 'cursor-crosshair'
                      : 'cursor-default'
                  }`}
                >
                  {/* Vector Map Background */}
                  <svg
                    className="absolute inset-0 w-full h-full opacity-30 pointer-events-none"
                    viewBox="0 0 360 500"
                    fill="none"
                    aria-hidden="true"
                  >
                    <rect width="360" height="500" fill="#0F172A" />
                    <path
                      d="M0 95 L360 130 M0 230 L360 200 M0 365 L360 395"
                      stroke="#334155"
                      strokeWidth="2"
                    />
                    <path
                      d="M80 0 L105 500 M185 0 L170 500 M280 0 L260 500"
                      stroke="#334155"
                      strokeWidth="2"
                    />
                    <circle cx="180" cy="245" r="6" fill="#38BDF8" />
                  </svg>

                  {/* Idle State for this Split Pane */}
                  {!offer && (
                    <div className="relative z-10 h-full flex flex-col justify-between p-3 pointer-events-none">
                      <div className="space-y-2">
                        {assignedApp === 'InDrive' ? (
                          <div className="space-y-1.5">
                            <p className="text-[11px] text-slate-400">
                              Lista de pedidos · InDrive
                            </p>
                            {[
                              { route: 'Moema → Itaim', val: 'R$ 16,00' },
                              { route: 'Pinheiros → Lapa', val: 'R$ 18,50' },
                              { route: 'Paulista → Centro', val: 'R$ 14,00' },
                            ].map((item, idx) => (
                              <div
                                key={idx}
                                className="rounded-lg bg-slate-800/80 border border-slate-700/70 px-2.5 py-2 flex items-center justify-between text-[11px]"
                              >
                                <span className="text-slate-200 truncate">
                                  {item.route}
                                </span>
                                <span className="font-mono tabular-nums font-semibold text-lime-300">
                                  {item.val}
                                </span>
                              </div>
                            ))}
                          </div>
                        ) : (
                          <div className="rounded-xl bg-slate-800/80 border border-slate-700/70 px-3 py-2 text-xs text-slate-200">
                            {assignedApp} online · aguardando corrida
                          </div>
                        )}
                      </div>

                      <div className="rounded-xl bg-slate-950/90 border border-slate-800 p-3 text-[11px] space-y-1">
                        {isClickerPane ? (
                          <>
                            <div className="flex items-center justify-between text-emerald-400 font-semibold">
                              <span>Clicador Autônomo Isolado</span>
                              <span className="font-mono tabular-nums">
                                X:{automation.tapXPercent}% Y:{automation.tapYPercent}%
                              </span>
                            </div>
                            <p className="text-slate-400">
                              {isSplit2
                                ? 'Toque nesta tela para posicionar o clique. A outra tela não recebe cliques.'
                                : 'Toque nesta tela para posicionar o clique. As outras 2 telas não recebem cliques.'}
                            </p>
                          </>
                        ) : (
                          <>
                            <p className="font-semibold text-slate-300">
                              Monitoramento passivo de ganhos
                            </p>
                            <p className="text-slate-400">
                              Sem cliques automáticos nesta janela; calcula R$/km e R$/h assim que tocar corrida.
                            </p>
                          </>
                        )}
                      </div>
                    </div>
                  )}

                  {/* Clicker Crosshair & Gesture Animation ONLY on Active Clicker Pane */}
                  {isClickerPane && !offer && (
                    <>
                      <div
                        className="absolute z-20 -translate-x-1/2 -translate-y-1/2 pointer-events-none"
                        style={{
                          left: `${automation.tapXPercent}%`,
                          top: `${automation.tapYPercent}%`,
                        }}
                      >
                        <div className="w-8 h-8 rounded-full border-2 border-emerald-400 bg-emerald-500/15 flex items-center justify-center">
                          <Crosshair className="w-3.5 h-3.5 text-emerald-300" />
                        </div>
                      </div>

                      {lastGesture && (
                        <div key={lastGesture.id} className="pointer-events-none">
                          {lastGesture.type === 'tap' ? (
                            <div
                              className="absolute z-20 -translate-x-1/2 -translate-y-1/2"
                              style={{
                                left: `${lastGesture.xPercent}%`,
                                top: `${lastGesture.yPercent}%`,
                              }}
                            >
                              <div className="w-9 h-9 rounded-full border-2 border-emerald-400 animate-tap-ripple" />
                              <MousePointerClick className="w-3.5 h-3.5 text-emerald-300 absolute top-1/2 left-1/2 -translate-x-1/2 -translate-y-1/2" />
                            </div>
                          ) : (
                            <div className="absolute z-20 left-1/2 -translate-x-1/2 top-16 flex flex-col items-center animate-swipe-trail">
                              <div className="w-8 h-8 rounded-full bg-sky-400/30 border-2 border-sky-300 flex items-center justify-center">
                                <ArrowDown className="w-3.5 h-3.5 text-sky-200" />
                              </div>
                              <div className="w-1 h-12 rounded-full bg-gradient-to-b from-sky-300/80 to-transparent -mt-1" />
                            </div>
                          )}
                        </div>
                      )}
                    </>
                  )}

                  {/* Active Ride Offer + Dismissable Semaphore Pop-up in this Pane */}
                  {offer && calc && (
                    <div className="absolute inset-0 z-20 flex flex-col justify-end p-2.5 bg-slate-950/60 backdrop-blur-[2px]">
                      {dismissedZones[zoneId] && (
                        <div className="mb-auto flex justify-end">
                          <button
                            type="button"
                            onClick={() =>
                              setDismissedZones((prev) => ({
                                ...prev,
                                [zoneId]: false,
                              }))
                            }
                            className="px-2.5 py-1 rounded-lg bg-slate-900/90 border border-slate-700 text-[11px] font-semibold text-slate-200 hover:bg-slate-800 transition-colors"
                          >
                            Ver cálculo ({formatBRL(calc.grossPerKm)}/km)
                          </button>
                        </div>
                      )}

                      {!dismissedZones[zoneId] && (
                        <div
                          onClick={(e) => {
                            e.stopPropagation();
                            setDismissedZones((prev) => ({
                              ...prev,
                              [zoneId]: true,
                            }));
                          }}
                          title="Toque para fechar o pop-up e liberar a corrida"
                          className="absolute inset-0 z-30 flex items-center justify-center p-3 bg-slate-950/45 cursor-pointer"
                        >
                          <div className="w-full">
                            <SemaphoreOverlayCard
                              offer={offer}
                              calc={calc}
                              compact
                              dismissHint="Toque na tela para fechar o pop-up e tocar na corrida"
                            />
                          </div>
                        </div>
                      )}

                      <div className="rounded-xl bg-slate-900 border border-slate-700 p-3 shadow-xl space-y-2">
                        <div className="flex items-start justify-between gap-2">
                          <div>
                            <p className="text-[11px] text-slate-400">
                              {offer.app} · {offer.category}
                            </p>
                            <p className="text-lg font-bold font-mono tabular-nums text-white">
                              {formatBRL(offer.fareBRL)}
                            </p>
                          </div>
                          <div className="flex items-center gap-1 text-[11px] text-amber-300 font-mono tabular-nums">
                            <Star className="w-3 h-3 fill-amber-300 text-amber-300" />
                            <span>{offer.passengerRating}</span>
                          </div>
                        </div>

                        <div className="space-y-1 text-[11px]">
                          <div className="flex items-center gap-1.5 text-slate-200">
                            <Navigation className="w-3 h-3 text-sky-400 shrink-0" />
                            <span className="truncate">
                              {offer.pickupDistanceKm.toFixed(1)} km · {offer.originAddress}
                            </span>
                          </div>
                          <div className="flex items-center gap-1.5 text-slate-200">
                            <MapPin className="w-3 h-3 text-emerald-400 shrink-0" />
                            <span className="truncate">
                              {offer.tripDistanceKm.toFixed(1)} km · {offer.destinationAddress}
                            </span>
                          </div>
                        </div>

                        <div className="grid grid-cols-2 gap-2 pt-0.5">
                          <button
                            type="button"
                            onClick={() => onRejectZoneRide(zoneId)}
                            className="min-h-[38px] rounded-lg border border-slate-700 bg-slate-800 hover:bg-slate-700 text-[11px] font-semibold text-slate-200"
                          >
                            Recusar
                          </button>
                          <button
                            type="button"
                            onClick={() => onAcceptZoneRide(zoneId)}
                            className={`min-h-[38px] rounded-lg text-[11px] font-semibold ${style.cta}`}
                          >
                            Aceitar
                          </button>
                        </div>
                      </div>
                    </div>
                  )}
                </div>
              </div>
            );
          })}
        </div>
      </div>
    </div>
  );
}
