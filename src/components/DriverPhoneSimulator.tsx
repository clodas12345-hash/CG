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
  RideApp,
  RideCalculation,
  RideOffer,
} from '../types/ride';
import { formatBRL } from '../utils/rideCalculator';
import { SemaphoreOverlayCard } from './SemaphoreOverlayCard';

export interface GestureEffect {
  id: number;
  type: 'tap' | 'swipe_down';
  xPercent: number;
  yPercent: number;
}

interface DriverPhoneSimulatorProps {
  deviceVariant?: 'phone' | 'tablet_1';
  selectedApp: Exclude<RideApp, 'Outro'>;
  onSelectApp: (app: Exclude<RideApp, 'Outro'>) => void;
  activeOffer: RideOffer | null;
  activeCalc: RideCalculation | null;
  automation: AutomationConfig;
  onUpdateTapPoint: (xPercent: number, yPercent: number) => void;
  onToggleAutomation: () => void;
  pauseRemainingMs: number;
  nextActionInMs: number;
  actionCount: number;
  lastGesture: GestureEffect | null;
  onTriggerRide: (app?: Exclude<RideApp, 'Outro'>) => void;
  onAcceptRide: () => void;
  onRejectRide: () => void;
}

export function DriverPhoneSimulator({
  deviceVariant = 'phone',
  selectedApp,
  onSelectApp,
  activeOffer,
  activeCalc,
  automation,
  onUpdateTapPoint,
  onToggleAutomation,
  pauseRemainingMs,
  nextActionInMs,
  actionCount,
  lastGesture,
  onTriggerRide,
  onAcceptRide,
  onRejectRide,
}: DriverPhoneSimulatorProps) {
  const isTabletSingle = deviceVariant === 'tablet_1';
  const screenRef = useRef<HTMLDivElement>(null);
  const [popupDismissed, setPopupDismissed] = useState(false);

  useEffect(() => {
    setPopupDismissed(false);
  }, [activeOffer?.id]);

  const isPausedByRide = pauseRemainingMs > 0;
  const pauseProgress =
    automation.pauseOnRideSec > 0
      ? Math.max(0, Math.min(1, pauseRemainingMs / (automation.pauseOnRideSec * 1000)))
      : 0;

  const handleScreenClick = (e: React.MouseEvent<HTMLDivElement>) => {
    if (activeOffer) return;
    const rect = screenRef.current?.getBoundingClientRect();
    if (!rect) return;
    const x = Math.round(((e.clientX - rect.left) / rect.width) * 100);
    const y = Math.round(((e.clientY - rect.top) / rect.height) * 100);
    onUpdateTapPoint(
      Math.max(8, Math.min(92, x)),
      Math.max(15, Math.min(88, y))
    );
  };

  const appAccent = {
    Uber: {
      topBar: 'bg-neutral-950 text-white',
      cta: 'bg-neutral-900 hover:bg-neutral-800 text-white',
      label: 'Uber Driver',
    },
    '99': {
      topBar: 'bg-amber-400 text-neutral-950',
      cta: 'bg-amber-400 hover:bg-amber-300 text-neutral-950',
      label: '99 Motorista',
    },
    InDrive: {
      topBar: 'bg-lime-400 text-neutral-950',
      cta: 'bg-lime-400 hover:bg-lime-300 text-neutral-950',
      label: 'InDrive',
    },
    Waze: {
      topBar: 'bg-cyan-600 text-white',
      cta: 'bg-cyan-600 hover:bg-cyan-500 text-white',
      label: 'Waze Navegação',
    },
    Outro: {
      topBar: 'bg-slate-800 text-white',
      cta: 'bg-slate-700 hover:bg-slate-600 text-white',
      label: 'Outro App',
    },
  }[activeOffer && activeOffer.app !== 'Outro' ? activeOffer.app : selectedApp];

  return (
    <div className="flex flex-col items-center">
      {/* Segmented app selector + quick trigger toolbar */}
      <div className="w-full flex flex-wrap items-center justify-between gap-3 mb-4">
        <div
          className="inline-flex items-center p-1 rounded-xl bg-slate-200/80 dark:bg-slate-800/90 border border-slate-300/60 dark:border-slate-700/80"
          role="tablist"
          aria-label="Selecionar aplicativo simulado"
        >
          {(['Uber', '99', 'InDrive'] as const).map((app) => (
            <button
              key={app}
              type="button"
              role="tab"
              aria-selected={selectedApp === app}
              onClick={() => onSelectApp(app)}
              className={`px-3.5 py-2 text-xs font-semibold rounded-lg transition-colors whitespace-nowrap shrink-0 min-h-[36px] ${
                selectedApp === app
                  ? 'bg-white dark:bg-slate-900 text-slate-900 dark:text-white shadow-sm'
                  : 'text-slate-600 dark:text-slate-400 hover:text-slate-900 dark:hover:text-white'
              }`}
            >
              {app}
            </button>
          ))}
        </div>

        <div className="flex items-center gap-2">
          <button
            type="button"
            onClick={() => onTriggerRide(selectedApp)}
            className="px-3.5 py-2 rounded-lg text-xs font-semibold bg-slate-900 text-white hover:bg-slate-800 dark:bg-slate-100 dark:text-slate-950 dark:hover:bg-white transition-colors whitespace-nowrap shrink-0 min-h-[40px]"
          >
            Simular Corrida {selectedApp}
          </button>
          <button
            type="button"
            onClick={onToggleAutomation}
            className={`px-3.5 py-2 rounded-lg text-xs font-semibold inline-flex items-center gap-1.5 transition-colors whitespace-nowrap shrink-0 min-h-[40px] ${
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

      {/* Smartphone or Single-Screen Tablet Frame */}
      <div
        className={`w-full border-4 border-slate-800 dark:border-slate-700 bg-slate-950 shadow-2xl overflow-hidden ${
          isTabletSingle ? 'max-w-[820px] rounded-[1.75rem]' : 'max-w-[390px] rounded-[2rem]'
        }`}
      >
        {/* Simulated App Header */}
        <div
          className={`px-4 py-3 flex items-center justify-between text-xs font-semibold ${appAccent.topBar}`}
        >
          <span>
            {appAccent.label} · {isTabletSingle ? 'Tablet 1 Tela' : 'Celular 1 Tela'}
          </span>
          <span className="font-mono tabular-nums opacity-85">
            {isPausedByRide
              ? `Pausa ${(pauseRemainingMs / 1000).toFixed(1)}s`
              : automation.enabled
                ? `Próx. ${(nextActionInMs / 1000).toFixed(1)}s`
                : 'Aguardando'}
          </span>
        </div>

        {/* Interactive Screen Surface */}
        <div
          ref={screenRef}
          onClick={handleScreenClick}
          title={
            activeOffer
              ? 'Automação pausada enquanto há corrida na tela'
              : 'Clique para posicionar o alvo do clicador automático'
          }
          className={`relative bg-slate-900 text-slate-100 select-none overflow-hidden cursor-crosshair ${
            isTabletSingle ? 'h-[480px] sm:h-[520px]' : 'h-[580px]'
          }`}
        >
          {/* Stylized Vector Street Grid Map */}
          <svg
            className="absolute inset-0 w-full h-full opacity-35 pointer-events-none"
            viewBox={isTabletSingle ? '0 0 820 520' : '0 0 390 580'}
            preserveAspectRatio="xMidYMid slice"
            fill="none"
            aria-hidden="true"
          >
            <rect width={isTabletSingle ? '820' : '390'} height={isTabletSingle ? '520' : '580'} fill="#0F172A" />
            {isTabletSingle ? (
              <>
                <path
                  d="M0 100 L820 140 M0 250 L820 220 M0 390 L820 430"
                  stroke="#334155"
                  strokeWidth="2"
                />
                <path
                  d="M140 0 L175 520 M410 0 L385 520 M670 0 L635 520"
                  stroke="#334155"
                  strokeWidth="2"
                />
                <path
                  d="M60 0 L760 520"
                  stroke="#475569"
                  strokeWidth="4"
                  strokeDasharray="6 6"
                />
                <circle cx="400" cy="250" r="70" stroke="#1E293B" strokeWidth="1.5" />
                <circle cx="400" cy="250" r="140" stroke="#1E293B" strokeWidth="1.5" />
                <circle cx="400" cy="250" r="8" fill="#38BDF8" />
              </>
            ) : (
              <>
                <path
                  d="M0 110 L390 155 M0 245 L390 215 M0 380 L390 420 M0 490 L390 465"
                  stroke="#334155"
                  strokeWidth="2"
                />
                <path
                  d="M75 0 L105 580 M195 0 L175 580 M310 0 L285 580"
                  stroke="#334155"
                  strokeWidth="2"
                />
                <path
                  d="M40 0 L345 580"
                  stroke="#475569"
                  strokeWidth="4"
                  strokeDasharray="6 6"
                />
                <circle cx="192" cy="285" r="56" stroke="#1E293B" strokeWidth="1.5" />
                <circle cx="192" cy="285" r="105" stroke="#1E293B" strokeWidth="1.5" />
                <circle cx="192" cy="285" r="7" fill="#38BDF8" />
              </>
            )}
          </svg>

          {/* 10s Ride Detection Pause Banner */}
          {isPausedByRide && (
            <div className="absolute top-3 left-3 right-3 z-30 rounded-xl bg-amber-950/95 border border-amber-500/60 px-3 py-2 shadow-lg">
              <div className="flex items-center justify-between gap-2 text-xs text-amber-100">
                <span className="font-semibold">
                  Clicador pausado por corrida
                </span>
                <span className="font-mono tabular-nums font-bold text-amber-300">
                  {(pauseRemainingMs / 1000).toFixed(1)}s
                </span>
              </div>
              <div className="mt-1.5 h-1.5 w-full bg-amber-900/80 rounded-full overflow-hidden">
                <div
                  className="h-full bg-amber-400 origin-left transition-transform duration-100"
                  style={{ transform: `scaleX(${pauseProgress})` }}
                />
              </div>
            </div>
          )}

          {/* Idle App UI (when no ride offer is open) */}
          {!activeOffer && (
            <div className="relative z-10 h-full flex flex-col justify-between p-4 pointer-events-none">
              <div className="mt-8 space-y-2">
                {selectedApp === 'InDrive' ? (
                  <div className="space-y-2">
                    <div className="flex items-center justify-between text-xs text-slate-300 px-1">
                      <span>Pedidos próximos</span>
                      <span className="font-mono tabular-nums">
                        Corridas disponíveis
                      </span>
                    </div>
                    {[
                      { route: 'Vila Mariana → Paraíso', price: 'R$ 13,50', km: '3.2 km' },
                      { route: 'Pinheiros → Barra Funda', price: 'R$ 19,00', km: '6.8 km' },
                      { route: 'Moema → Itaim Bibi', price: 'R$ 15,00', km: '4.1 km' },
                    ].map((row, idx) => (
                      <div
                        key={idx}
                        className="rounded-xl bg-slate-800/80 border border-slate-700/70 px-3 py-2.5 flex items-center justify-between text-xs"
                      >
                        <span className="text-slate-200 truncate pr-2">{row.route}</span>
                        <span className="font-mono tabular-nums font-semibold text-lime-300 shrink-0">
                          {row.price} · {row.km}
                        </span>
                      </div>
                    ))}
                  </div>
                ) : (
                  <div className="rounded-xl bg-slate-800/80 border border-slate-700/70 px-3.5 py-2.5 flex items-center justify-between text-xs">
                    <span className="text-slate-200">
                      {automation.enabled
                        ? 'Buscando e atualizando tela...'
                        : 'Você está online · Aguardando'}
                    </span>
                    <span className="font-mono tabular-nums text-slate-400">
                      {actionCount} ações
                    </span>
                  </div>
                )}
              </div>

              {/* Bottom Idle Radar Status */}
              <div className="rounded-2xl bg-slate-950/90 border border-slate-800 p-3.5 space-y-1.5">
                <div className="flex items-center justify-between text-xs">
                  <span className="text-slate-400">Alvo do clique na tela</span>
                  <span className="font-mono tabular-nums text-sky-400">
                    X: {automation.tapXPercent}% · Y: {automation.tapYPercent}%
                  </span>
                </div>
                <p className="text-xs text-slate-400 leading-relaxed">
                  Toque em qualquer ponto do mapa acima para mover o alvo do clique automático.
                </p>
              </div>
            </div>
          )}

          {/* Crosshair Target Marker (visible when idle) */}
          {!activeOffer && (
            <div
              className="absolute z-20 -translate-x-1/2 -translate-y-1/2 pointer-events-none"
              style={{
                left: `${automation.tapXPercent}%`,
                top: `${automation.tapYPercent}%`,
              }}
            >
              <div className="w-9 h-9 rounded-full border-2 border-sky-400/90 bg-sky-500/15 flex items-center justify-center shadow-sm">
                <Crosshair className="w-4 h-4 text-sky-300" />
              </div>
            </div>
          )}

          {/* Animated Tap / Swipe-Down Gesture Indicator */}
          {lastGesture && !activeOffer && (
            <div key={lastGesture.id} className="pointer-events-none">
              {lastGesture.type === 'tap' ? (
                <div
                  className="absolute z-20 -translate-x-1/2 -translate-y-1/2"
                  style={{
                    left: `${lastGesture.xPercent}%`,
                    top: `${lastGesture.yPercent}%`,
                  }}
                >
                  <div className="w-10 h-10 rounded-full border-2 border-emerald-400 animate-tap-ripple" />
                  <MousePointerClick className="w-4 h-4 text-emerald-300 absolute top-1/2 left-1/2 -translate-x-1/2 -translate-y-1/2" />
                </div>
              ) : (
                <div
                  className="absolute z-20 left-1/2 -translate-x-1/2 top-24 flex flex-col items-center animate-swipe-trail"
                >
                  <div className="w-9 h-9 rounded-full bg-sky-400/30 border-2 border-sky-300 flex items-center justify-center">
                    <ArrowDown className="w-4 h-4 text-sky-200" />
                  </div>
                  <div className="w-1 h-14 rounded-full bg-gradient-to-b from-sky-300/80 to-transparent -mt-1" />
                </div>
              )}
            </div>
          )}

          {/* Active Ride Card + Dismissable Floating Gigu Semaphore Pop-up */}
          {activeOffer && activeCalc && (
            <div className="absolute inset-0 z-20 flex flex-col justify-end p-3 pt-16 bg-slate-950/55 backdrop-blur-[2px]">
              {/* Reopen calculation button when popup was dismissed */}
              {popupDismissed && (
                <div className="mb-auto flex justify-end">
                  <button
                    type="button"
                    onClick={() => setPopupDismissed(false)}
                    className="px-3 py-1.5 rounded-lg bg-slate-900/90 border border-slate-700 text-[11px] font-semibold text-slate-200 hover:bg-slate-800 transition-colors"
                  >
                    Ver cálculo ({formatBRL(activeCalc.grossPerKm)}/km)
                  </button>
                </div>
              )}

              {/* Click anywhere on screen/popup to dismiss popup immediately and free the ride card */}
              {!popupDismissed && (
                <div
                  onClick={(e) => {
                    e.stopPropagation();
                    setPopupDismissed(true);
                  }}
                  title="Clique na tela para fechar o pop-up e tocar na corrida"
                  className="absolute inset-0 z-30 flex items-center justify-center p-4 bg-slate-950/40 cursor-pointer"
                >
                  <div className={isTabletSingle ? 'w-full max-w-md' : 'w-full'}>
                    <SemaphoreOverlayCard
                      offer={activeOffer}
                      calc={activeCalc}
                      compact
                      dismissHint="Toque em qualquer ponto da tela para fechar este pop-up e acessar a corrida"
                    />
                  </div>
                </div>
              )}

              {/* Native-style Incoming Ride Request Card */}
              <div
                className={`rounded-2xl bg-slate-900 border border-slate-700 p-4 shadow-2xl space-y-3 ${
                  isTabletSingle ? 'w-full max-w-md mx-auto' : ''
                }`}
              >
                <div className="flex items-start justify-between gap-2">
                  <div>
                    <p className="text-xs text-slate-400">
                      {activeOffer.app} · {activeOffer.category}
                      {activeOffer.dynamicBoost ? ` · ${activeOffer.dynamicBoost}` : ''}
                    </p>
                    <p className="text-2xl font-bold font-mono tabular-nums text-white mt-0.5">
                      {formatBRL(activeOffer.fareBRL)}
                    </p>
                  </div>
                  <div className="flex items-center gap-1 text-xs text-amber-300 font-mono tabular-nums">
                    <Star className="w-3.5 h-3.5 fill-amber-300 text-amber-300" />
                    <span>{activeOffer.passengerRating}</span>
                  </div>
                </div>

                <div className="space-y-1.5 text-xs">
                  <div className="flex items-start gap-2 text-slate-200">
                    <Navigation className="w-3.5 h-3.5 text-sky-400 mt-0.5 shrink-0" />
                    <div className="min-w-0">
                      <span className="font-mono tabular-nums text-slate-400 mr-1.5">
                        {activeOffer.pickupTimeMin} min ({activeOffer.pickupDistanceKm.toFixed(1)} km)
                      </span>
                      <span className="truncate block">{activeOffer.originAddress}</span>
                    </div>
                  </div>
                  <div className="flex items-start gap-2 text-slate-200">
                    <MapPin className="w-3.5 h-3.5 text-emerald-400 mt-0.5 shrink-0" />
                    <div className="min-w-0">
                      <span className="font-mono tabular-nums text-slate-400 mr-1.5">
                        {activeOffer.tripTimeMin} min ({activeOffer.tripDistanceKm.toFixed(1)} km)
                      </span>
                      <span className="truncate block">{activeOffer.destinationAddress}</span>
                    </div>
                  </div>
                </div>

                <div className="grid grid-cols-2 gap-2.5 pt-1">
                  <button
                    type="button"
                    onClick={onRejectRide}
                    className="min-h-[44px] rounded-xl border border-slate-700 bg-slate-800 hover:bg-slate-700 text-xs font-semibold text-slate-200 transition-colors"
                  >
                    Recusar
                  </button>
                  <button
                    type="button"
                    onClick={onAcceptRide}
                    className={`min-h-[44px] rounded-xl text-xs font-semibold transition-colors ${appAccent.cta}`}
                  >
                    Aceitar Corrida
                  </button>
                </div>
              </div>
            </div>
          )}
        </div>
      </div>
    </div>
  );
}
