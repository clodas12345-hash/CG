import { MapPinned, RotateCcw, ShieldCheck } from 'lucide-react';
import { useState } from 'react';
import { ConfirmActionModal } from './ConfirmActionModal';
import {
  DEFAULT_AUTO_ACCEPT_CONFIG,
  type AutoAcceptConfig,
  type AutomationConfig,
  type AutomationMode,
  type DeviceLayoutMode,
  type DriverSettings,
  type SplitZoneId,
  type VehicleType,
} from '../types/ride';
import {
  computeVehicleBreakdown,
  DEFAULT_DRIVER_SETTINGS,
} from '../utils/rideCalculator';
import { speakSoftRideVerdict } from '../utils/rideVoice';

interface AutomationSettingsPanelProps {
  deviceLayout: DeviceLayoutMode;
  settings: DriverSettings;
  onChangeSettings: (next: DriverSettings) => void;
  automation: AutomationConfig;
  onChangeAutomation: (next: AutomationConfig) => void;
  onManualAction: (mode: 'tap' | 'swipe_down') => void;
  autoAcceptConfig?: AutoAcceptConfig;
  onChangeAutoAccept?: (next: AutoAcceptConfig) => void;
  onOpenSpRegionsMap?: () => void;
}

export function AutomationSettingsPanel({
  deviceLayout,
  settings,
  onChangeSettings,
  automation,
  onChangeAutomation,
  onManualAction,
  autoAcceptConfig = DEFAULT_AUTO_ACCEPT_CONFIG,
  onChangeAutoAccept,
  onOpenSpRegionsMap,
}: AutomationSettingsPanelProps) {

  const [confirmResetOpen, setConfirmResetOpen] = useState(false);
  const activeVehicleType: VehicleType = settings.vehicleType ?? 'combustion';
  const vehicleBreakdown = computeVehicleBreakdown(settings);

  const applyVehiclePatch = (patch: Partial<DriverSettings>) => {
    const merged: DriverSettings = {
      ...DEFAULT_DRIVER_SETTINGS,
      ...settings,
      ...patch,
    };
    const breakdown = computeVehicleBreakdown(merged);
    onChangeSettings({
      ...merged,
      costPerKm: breakdown.totalPerKm,
    });
  };

  const chosenAutoAcceptApps = (['Uber', '99', 'InDrive'] as const).filter(
    (app) => autoAcceptConfig.apps[app]
  );

  return (
    <div className="space-y-6">
      {/* Quick Auto-Accept (Uber, 99, InDrive) Checkboxes Card */}
      <section className="rounded-2xl border border-emerald-500/40 dark:border-emerald-500/30 bg-white dark:bg-slate-900 p-5 space-y-3.5 shadow-xs">
        <div className="flex flex-wrap items-center justify-between gap-3">
          <div className="flex items-start gap-2.5">
            <div
              className={`w-9 h-9 rounded-xl flex items-center justify-center shrink-0 ${
                autoAcceptConfig.enabled
                  ? 'bg-emerald-500/20 text-emerald-500'
                  : 'bg-slate-100 dark:bg-slate-800 text-slate-500'
              }`}
            >
              <ShieldCheck className="w-5 h-5" />
            </div>
            <div>
              <h2 className="text-base font-semibold text-slate-900 dark:text-white">
                Aceite Automático (Uber · 99 · InDrive)
              </h2>
              <p className="text-xs text-slate-500 dark:text-slate-400 mt-0.5">
                Marque os aplicativos abaixo que podem aceitar corridas automaticamente dentro das suas metas e regiões.
              </p>
            </div>
          </div>

          <button
            type="button"
            onClick={() =>
              onChangeAutoAccept?.({
                ...autoAcceptConfig,
                enabled: !autoAcceptConfig.enabled,
              })
            }
            className={`px-3.5 py-2 rounded-lg text-xs font-semibold transition-colors whitespace-nowrap shrink-0 min-h-[38px] ${
              autoAcceptConfig.enabled
                ? 'bg-emerald-600 text-white hover:bg-emerald-500'
                : 'bg-slate-200 text-slate-800 hover:bg-slate-300 dark:bg-slate-800 dark:text-slate-200 dark:hover:bg-slate-700'
            }`}
          >
            {autoAcceptConfig.enabled ? 'Aceite Ativo ✓' : 'Ativar Aceite'}
          </button>
        </div>

        <div className="grid grid-cols-3 gap-2">
          {(['Uber', '99', 'InDrive'] as const).map((app) => {
            const checked = autoAcceptConfig.apps[app];
            return (
              <label
                key={app}
                className={`flex items-center justify-center gap-2 py-2.5 px-3 rounded-xl border text-xs font-bold cursor-pointer select-none transition-colors ${
                  checked
                    ? 'border-emerald-500 bg-emerald-500/15 text-emerald-700 dark:text-emerald-300'
                    : 'border-slate-200 dark:border-slate-700 bg-slate-50 dark:bg-slate-950 text-slate-600 dark:text-slate-400 hover:bg-slate-100 dark:hover:bg-slate-800'
                }`}
              >
                <input
                  type="checkbox"
                  checked={checked}
                  onChange={(e) =>
                    onChangeAutoAccept?.({
                      ...autoAcceptConfig,
                      apps: {
                        ...autoAcceptConfig.apps,
                        [app]: e.target.checked,
                      },
                    })
                  }
                  className="w-4 h-4 rounded accent-emerald-600 cursor-pointer"
                />
                <span>{app}</span>
              </label>
            );
          })}
        </div>

        <div className="flex flex-wrap items-center justify-between gap-2 pt-1 text-xs">
          <span
            className={`font-mono font-semibold ${
              chosenAutoAcceptApps.length === 0
                ? 'text-amber-600 dark:text-amber-400'
                : autoAcceptConfig.enabled || autoAcceptConfig.scheduleEnabled
                  ? 'text-emerald-600 dark:text-emerald-400'
                  : 'text-slate-500 dark:text-slate-400'
            }`}
          >
            {(() => {
              if (chosenAutoAcceptApps.length === 0) return 'Nenhum app selecionado';
              const appsText = chosenAutoAcceptApps.join(', ');
              const schedSuffix = autoAcceptConfig.scheduleEnabled
                ? ` · Horário ${autoAcceptConfig.scheduleStart}–${autoAcceptConfig.scheduleEnd}`
                : '';
              if (autoAcceptConfig.enabled) return `Ativo: ${appsText}${schedSuffix}`;
              if (autoAcceptConfig.scheduleEnabled) {
                return `Agendado (${autoAcceptConfig.scheduleStart}–${autoAcceptConfig.scheduleEnd}): ${appsText}`;
              }
              return `Pronto: ${appsText}`;
            })()}
          </span>

          {onOpenSpRegionsMap && (
            <button
              type="button"
              onClick={onOpenSpRegionsMap}
              className="inline-flex items-center gap-1.5 px-3 py-1.5 rounded-lg border border-emerald-500/40 bg-emerald-500/10 text-emerald-700 dark:text-emerald-300 hover:bg-emerald-500/20 font-semibold transition-colors"
            >
              <MapPinned className="w-3.5 h-3.5" />
              Metas e Mapa SP
            </button>
          )}
        </div>
      </section>

      {/* Automation & Auto-Clicker Section */}
      <section className="rounded-2xl border border-slate-200 dark:border-slate-800 bg-white dark:bg-slate-900 p-5 space-y-4">
        <div className="flex items-center justify-between gap-4">
          <div>
            <h2 className="text-base font-semibold text-slate-900 dark:text-white">
              Clicador Automático e Atualização de Tela
            </h2>
            <p className="text-xs text-slate-500 dark:text-slate-400 mt-0.5">
              Pausa automática de {automation.pauseOnRideSec}s sempre que uma corrida aparecer.
            </p>
          </div>
          <button
            type="button"
            onClick={() =>
              onChangeAutomation({ ...automation, enabled: !automation.enabled })
            }
            className={`px-3.5 py-2 rounded-lg text-xs font-semibold transition-colors whitespace-nowrap shrink-0 min-h-[38px] ${
              automation.enabled
                ? 'bg-emerald-600 text-white hover:bg-emerald-500'
                : 'bg-slate-200 text-slate-800 hover:bg-slate-300 dark:bg-slate-800 dark:text-slate-200 dark:hover:bg-slate-700'
            }`}
          >
            {automation.enabled ? 'Ativado' : 'Desativado'}
          </button>
        </div>

        {/* Multi-Window Split-Screen Zone Isolation (2 or 3 panes) */}
        {(deviceLayout === 'tablet_3' || deviceLayout === 'split_2') && (
          <div className="rounded-xl border border-slate-200 dark:border-slate-800 bg-slate-50 dark:bg-slate-950 p-3.5 space-y-3">
            <div>
              <p className="text-xs font-semibold text-slate-900 dark:text-white">
                Zona exclusiva do clicador (Tela Dividida em {deviceLayout === 'split_2' ? '2' : '3'})
              </p>
              <p className="text-[11px] text-slate-500 dark:text-slate-400 mt-0.5">
                {deviceLayout === 'split_2'
                  ? 'Escolha apenas uma metade da tela para o clicador trabalhar; a outra fica somente em leitura de ganhos.'
                  : 'Escolha apenas uma parte da tela para o clicador trabalhar; as outras 2 ficam somente em leitura de ganhos.'}
              </p>
            </div>

            <div className={`grid gap-2 ${deviceLayout === 'split_2' ? 'grid-cols-2' : 'grid-cols-3'}`}>
              {((
                deviceLayout === 'split_2'
                  ? [
                      { id: 'left', label: 'Esquerda / Sup.' },
                      { id: 'right', label: 'Direita / Inf.' },
                    ]
                  : [
                      { id: 'left', label: 'Esquerda' },
                      { id: 'center', label: 'Centro' },
                      { id: 'right', label: 'Direita' },
                    ]
              ) as Array<{ id: SplitZoneId; label: string }>).map((z) => (
                <button
                  key={z.id}
                  type="button"
                  onClick={() =>
                    onChangeAutomation({ ...automation, activeClickerZone: z.id })
                  }
                  className={`py-2 px-2.5 rounded-xl text-xs font-semibold border transition-colors ${
                    automation.activeClickerZone === z.id
                      ? 'border-emerald-600 bg-emerald-600/10 text-emerald-700 dark:text-emerald-300'
                      : 'border-slate-200 dark:border-slate-700 text-slate-600 dark:text-slate-400 hover:bg-white dark:hover:bg-slate-900'
                  }`}
                >
                  {z.label} ({automation.splitZones[z.id]})
                </button>
              ))}
            </div>

            <div className="flex flex-wrap items-center justify-between gap-2 text-xs pt-1">
              <span className="text-slate-600 dark:text-slate-400">
                Pausar clicador ({automation.pauseOnRideSec}s) quando tocar corrida em:
              </span>
              <div className="inline-flex p-1 rounded-lg bg-slate-200/80 dark:bg-slate-800">
                <button
                  type="button"
                  onClick={() =>
                    onChangeAutomation({
                      ...automation,
                      pauseTriggerScope: 'any_zone',
                    })
                  }
                  className={`px-2.5 py-1 rounded-md text-[11px] font-medium transition-colors ${
                    automation.pauseTriggerScope === 'any_zone'
                      ? 'bg-white dark:bg-slate-900 text-slate-900 dark:text-white shadow-sm'
                      : 'text-slate-600 dark:text-slate-400'
                  }`}
                >
                  Qualquer das {deviceLayout === 'split_2' ? '2' : '3'} telas
                </button>
                <button
                  type="button"
                  onClick={() =>
                    onChangeAutomation({
                      ...automation,
                      pauseTriggerScope: 'clicker_zone_only',
                    })
                  }
                  className={`px-2.5 py-1 rounded-md text-[11px] font-medium transition-colors ${
                    automation.pauseTriggerScope === 'clicker_zone_only'
                      ? 'bg-white dark:bg-slate-900 text-slate-900 dark:text-white shadow-sm'
                      : 'text-slate-600 dark:text-slate-400'
                  }`}
                >
                  Só na tela do clicador
                </button>
              </div>
            </div>
          </div>
        )}

        {/* Mode Selector */}
        <div>
          <label className="block text-xs font-medium text-slate-600 dark:text-slate-400 mb-2">
            Modo de gesto automático
          </label>
          <div className="grid grid-cols-3 gap-2">
            {(
              [
                { id: 'tap', label: 'Clique Fixo' },
                { id: 'swipe_down', label: 'Arrastar ↓' },
                { id: 'alternate', label: 'Alternado' },
              ] as Array<{ id: AutomationMode; label: string }>
            ).map((opt) => (
              <button
                key={opt.id}
                type="button"
                onClick={() =>
                  onChangeAutomation({ ...automation, mode: opt.id })
                }
                className={`py-2.5 px-3 rounded-xl text-xs font-semibold border transition-colors min-h-[42px] whitespace-nowrap ${
                  automation.mode === opt.id
                    ? 'border-emerald-600 bg-emerald-600/10 text-emerald-700 dark:text-emerald-300'
                    : 'border-slate-200 dark:border-slate-700 text-slate-600 dark:text-slate-400 hover:bg-slate-50 dark:hover:bg-slate-800'
                }`}
              >
                {opt.label}
              </button>
            ))}
          </div>
        </div>

        {/* Timing Sliders */}
        <div className="grid grid-cols-1 sm:grid-cols-2 gap-4">
          <div>
            <div className="flex items-center justify-between text-xs mb-1.5">
              <span className="text-slate-600 dark:text-slate-400">
                Intervalo entre ações
              </span>
              <span className="font-mono tabular-nums font-semibold text-slate-900 dark:text-white">
                {automation.intervalSec}s
              </span>
            </div>
            <input
              type="range"
              min={1}
              max={15}
              step={1}
              value={automation.intervalSec}
              onChange={(e) =>
                onChangeAutomation({
                  ...automation,
                  intervalSec: Number(e.target.value),
                })
              }
              className="w-full accent-emerald-600 cursor-pointer"
            />
          </div>

          <div>
            <div className="flex items-center justify-between text-xs mb-1.5">
              <span className="text-slate-600 dark:text-slate-400">
                Pausa ao detectar corrida
              </span>
              <span className="font-mono tabular-nums font-semibold text-amber-600 dark:text-amber-400">
                {automation.pauseOnRideSec}s
              </span>
            </div>
            <input
              type="range"
              min={5}
              max={20}
              step={1}
              value={automation.pauseOnRideSec}
              onChange={(e) =>
                onChangeAutomation({
                  ...automation,
                  pauseOnRideSec: Number(e.target.value),
                })
              }
              className="w-full accent-amber-500 cursor-pointer"
            />
          </div>
        </div>

        {/* Touch-to-Pause Input Box */}
        <div className="rounded-xl border border-slate-200 dark:border-slate-800 bg-slate-50 dark:bg-slate-950 p-3.5 flex items-center justify-between gap-4">
          <div className="min-w-0">
            <label
              htmlFor="pause-on-touch-input"
              className="block text-xs font-semibold text-slate-900 dark:text-white"
            >
              Pausa ao tocar na tela (segundos)
            </label>
            <p className="text-[11px] text-slate-500 dark:text-slate-400 mt-0.5">
              Quando o clicador estiver ativado e você tocar em qualquer parte da tela, ele pausa por esse tempo.
            </p>
          </div>
          <input
            id="pause-on-touch-input"
            type="number"
            min={0}
            max={120}
            step={1}
            value={automation.pauseOnTouchSec ?? 10}
            onChange={(e) => {
              const raw = e.target.value;
              const parsed = raw === '' ? 0 : Number(raw);
              const clamped = Number.isFinite(parsed)
                ? Math.max(0, Math.min(120, Math.round(parsed)))
                : 10;
              onChangeAutomation({
                ...automation,
                pauseOnTouchSec: clamped,
              });
            }}
            className="w-20 shrink-0 rounded-lg border border-slate-200 dark:border-slate-700 bg-white dark:bg-slate-900 px-3 py-2 text-center text-sm font-mono tabular-nums font-bold text-amber-600 dark:text-amber-400 focus:outline-none focus:ring-2 focus:ring-amber-500"
          />
        </div>

        {/* Auto-simulate toggle & manual gesture test */}
        <div className="pt-2 border-t border-slate-100 dark:border-slate-800 flex flex-wrap items-center justify-between gap-3">
          <label className="inline-flex items-center gap-2.5 text-xs text-slate-700 dark:text-slate-300 cursor-pointer">
            <input
              type="checkbox"
              checked={automation.autoSimulateRides}
              onChange={(e) =>
                onChangeAutomation({
                  ...automation,
                  autoSimulateRides: e.target.checked,
                })
              }
              className="w-4 h-4 rounded accent-emerald-600"
            />
            <span>Simular entrada de corridas durante automação</span>
          </label>

          <div className="flex items-center gap-2">
            <button
              type="button"
              onClick={() => onManualAction('tap')}
              className="px-3 py-1.5 rounded-lg text-xs font-medium border border-slate-200 dark:border-slate-700 text-slate-700 dark:text-slate-300 hover:bg-slate-100 dark:hover:bg-slate-800 transition-colors"
            >
              Testar Clique
            </button>
            <button
              type="button"
              onClick={() => onManualAction('swipe_down')}
              className="px-3 py-1.5 rounded-lg text-xs font-medium border border-slate-200 dark:border-slate-700 text-slate-700 dark:text-slate-300 hover:bg-slate-100 dark:hover:bg-slate-800 transition-colors"
            >
              Testar Arraste ↓
            </button>
          </div>
        </div>
      </section>

      {/* Floating Multi-Point Auto-Clicker Parameters & 10-Button Guide */}
      <section className="rounded-2xl border border-slate-200 dark:border-slate-800 bg-white dark:bg-slate-900 p-5 space-y-4">
        <div>
          <h2 className="text-base font-semibold text-slate-900 dark:text-white">
            Barra Flutuante de Auto Clique
          </h2>
          <p className="text-xs text-slate-500 dark:text-slate-400 mt-0.5">
            Configuração estilo barra lateral com alvos verdes numerados (1 → 1) e pausa automática ao tocar corrida.
          </p>
        </div>

        <div className="rounded-xl border border-slate-200 dark:border-slate-800 bg-slate-50 dark:bg-slate-950 p-3.5 space-y-3">
          <p className="text-xs font-semibold text-slate-900 dark:text-white">
            Parâmetros de tempo e ciclos
          </p>
          <div className="grid grid-cols-2 gap-3">
            <div>
              <label className="block text-[11px] font-medium text-slate-700 dark:text-slate-300 mb-1">
                Duração do clique (segundos)
              </label>
              <input
                type="number"
                min={1}
                max={5}
                value={Math.max(1, Math.round((automation.tapDurationMs ?? 1000) / 1000))}
                onChange={(e) =>
                  onChangeAutomation({
                    ...automation,
                    tapDurationMs: Math.max(1, Math.min(5, Number(e.target.value) || 1)) * 1000,
                  })
                }
                className="w-full rounded-lg border border-slate-200 dark:border-slate-700 bg-white dark:bg-slate-900 px-3 py-2 text-xs font-mono tabular-nums text-slate-900 dark:text-white"
              />
              <p className="text-[10px] text-slate-500 dark:text-slate-400 mt-1 leading-tight">
                Tempo que o dedo virtual pressiona a tela antes de soltar (toque normal = 1s).
              </p>
            </div>

            <div>
              <label className="block text-[11px] font-medium text-slate-700 dark:text-slate-300 mb-1">
                Duração do arraste (segundos)
              </label>
              <input
                type="number"
                min={1}
                max={10}
                value={Math.max(1, Math.round((automation.swipeDurationMs ?? 1000) / 1000))}
                onChange={(e) =>
                  onChangeAutomation({
                    ...automation,
                    swipeDurationMs: Math.max(1, Math.min(10, Number(e.target.value) || 1)) * 1000,
                  })
                }
                className="w-full rounded-lg border border-slate-200 dark:border-slate-700 bg-white dark:bg-slate-900 px-3 py-2 text-xs font-mono tabular-nums text-slate-900 dark:text-white"
              />
              <p className="text-[10px] text-slate-500 dark:text-slate-400 mt-1 leading-tight">
                Tempo de deslizar a tela da origem ao destino (1s = suave; maior = mais lento).
              </p>
            </div>

            <div>
              <label className="block text-[11px] font-medium text-slate-700 dark:text-slate-300 mb-1">
                Atraso antes do passo (segundos)
              </label>
              <input
                type="number"
                min={1}
                max={30}
                value={Math.max(1, Math.round((automation.stepDelayMs ?? 1000) / 1000))}
                onChange={(e) =>
                  onChangeAutomation({
                    ...automation,
                    stepDelayMs: Math.max(1, Math.min(30, Number(e.target.value) || 1)) * 1000,
                  })
                }
                className="w-full rounded-lg border border-slate-200 dark:border-slate-700 bg-white dark:bg-slate-900 px-3 py-2 text-xs font-mono tabular-nums text-slate-900 dark:text-white"
              />
              <p className="text-[10px] text-slate-500 dark:text-slate-400 mt-1 leading-tight">
                Tempo de espera antes de ir para o próximo alvo da lista (dá tempo do app abrir/carregar).
              </p>
            </div>

            <div>
              <label className="block text-[11px] font-medium text-slate-700 dark:text-slate-300 mb-1">
                Espera entre ciclos (segundos)
              </label>
              <input
                type="number"
                min={1}
                max={60}
                value={Math.max(1, Math.round((automation.loopDelayMs ?? 2000) / 1000))}
                onChange={(e) =>
                  onChangeAutomation({
                    ...automation,
                    loopDelayMs: Math.max(1, Math.min(60, Number(e.target.value) || 2)) * 1000,
                  })
                }
                className="w-full rounded-lg border border-slate-200 dark:border-slate-700 bg-white dark:bg-slate-900 px-3 py-2 text-xs font-mono tabular-nums text-slate-900 dark:text-white"
              />
              <p className="text-[10px] text-slate-500 dark:text-slate-400 mt-1 leading-tight">
                Descanso ao terminar todos os passos antes de reiniciar o primeiro alvo.
              </p>
            </div>
          </div>

          <div className="flex items-center gap-2 pt-1">
            <div className="flex-1 inline-flex p-1 rounded-lg bg-slate-200/80 dark:bg-slate-800">
              <button
                type="button"
                onClick={() => onChangeAutomation({ ...automation, stopMode: 'infinite' })}
                className={`flex-1 py-1.5 rounded-md text-[11px] font-semibold transition-colors ${
                  (automation.stopMode ?? 'infinite') === 'infinite'
                    ? 'bg-emerald-600 text-white'
                    : 'text-slate-600 dark:text-slate-400'
                }`}
              >
                Contínuo
              </button>
              <button
                type="button"
                onClick={() => onChangeAutomation({ ...automation, stopMode: 'cycles' })}
                className={`flex-1 py-1.5 rounded-md text-[11px] font-semibold transition-colors ${
                  automation.stopMode === 'cycles'
                    ? 'bg-emerald-600 text-white'
                    : 'text-slate-600 dark:text-slate-400'
                }`}
              >
                Por ciclos
              </button>
            </div>
            <input
              type="number"
              min={1}
              max={9999}
              disabled={(automation.stopMode ?? 'infinite') !== 'cycles'}
              value={automation.maxCycles ?? 50}
              onChange={(e) =>
                onChangeAutomation({
                  ...automation,
                  maxCycles: Math.max(1, Math.min(9999, Number(e.target.value) || 50)),
                })
              }
              className="w-20 rounded-lg border border-slate-200 dark:border-slate-700 bg-white dark:bg-slate-900 px-2.5 py-1.5 text-center text-xs font-mono tabular-nums text-slate-900 dark:text-white disabled:opacity-40"
              aria-label="Limite de ciclos"
            />
          </div>
        </div>

        <div className="rounded-xl border border-slate-200 dark:border-slate-800 bg-slate-50 dark:bg-slate-950 p-3.5 space-y-1.5 text-[11.5px] text-slate-700 dark:text-slate-300 leading-relaxed">
          <p className="text-xs font-semibold text-slate-900 dark:text-white mb-1.5">
            Função de cada botão da barra flutuante
          </p>
          <p><strong>▶ Play / Pausar</strong> — inicia ou pausa a sequência automática.</p>
          <p><strong>◎ Gravar</strong> — toca ou arrasta na tela para criar um alvo na posição exata.</p>
          <p><strong>+ Adicionar Clique</strong> — cria um círculo verde numerado (1, 2, 3...) arrastável.</p>
          <p><strong>⤢ Adicionar Arraste</strong> — cria a faixa verde (1 → 1) para deslizar a tela.</p>
          <p><strong>− Remover</strong> — apaga o último alvo adicionado.</p>
          <p><strong>💾 Salvar</strong> — grava todas as posições e tempos no aparelho.</p>
          <p><strong>⚙ Configurações</strong> — abre esta tela de parâmetros (s e ciclos).</p>
          <p><strong>👁 Olho</strong> — esconde ou mostra os alvos verdes sem parar o auto clique.</p>
          <p><strong>✕ Fechar</strong> — para a execução e fecha a barra flutuante.</p>
          <p><strong>⌃ Recolher</strong> — minimiza a barra para sobrar mais espaço na tela.</p>
        </div>
      </section>

      {/* Semaphore Thresholds & Vehicle Cost Section */}
      <section className="rounded-2xl border border-slate-200 dark:border-slate-800 bg-white dark:bg-slate-900 p-5 space-y-4">
        <div className="flex items-center justify-between gap-3">
          <div>
            <h2 className="text-base font-semibold text-slate-900 dark:text-white">
              Metas do Semáforo e Custos por km
            </h2>
            <p className="text-xs text-slate-500 dark:text-slate-400 mt-0.5">
              Defina quando uma corrida fica Verde, Amarela ou Vermelha.
            </p>
          </div>
          <button
            type="button"
            onClick={() => setConfirmResetOpen(true)}
            className="inline-flex items-center gap-1.5 text-xs font-medium text-slate-500 hover:text-slate-900 dark:text-slate-400 dark:hover:text-white transition-colors"
          >
            <RotateCcw className="w-3.5 h-3.5" />
            Padrão
          </button>
        </div>

        {/* Evaluate Mode */}
        <div className="flex flex-wrap items-center justify-between gap-3 text-xs">
          <span className="text-slate-600 dark:text-slate-400">
            Base de avaliação do semáforo
          </span>
          <div className="inline-flex p-1 rounded-lg bg-slate-100 dark:bg-slate-800">
            <button
              type="button"
              onClick={() => onChangeSettings({ ...settings, evaluateOn: 'gross' })}
              className={`px-3 py-1 rounded-md font-medium transition-colors ${
                settings.evaluateOn === 'gross'
                  ? 'bg-white dark:bg-slate-900 text-slate-900 dark:text-white shadow-sm'
                  : 'text-slate-600 dark:text-slate-400'
              }`}
            >
              Valor Bruto
            </button>
            <button
              type="button"
              onClick={() => onChangeSettings({ ...settings, evaluateOn: 'net' })}
              className={`px-3 py-1 rounded-md font-medium transition-colors ${
                settings.evaluateOn === 'net'
                  ? 'bg-white dark:bg-slate-900 text-slate-900 dark:text-white shadow-sm'
                  : 'text-slate-600 dark:text-slate-400'
              }`}
            >
              Lucro Líquido
            </button>
          </div>
        </div>

        <div className="space-y-2.5">
          <label className="flex items-center justify-between gap-3 rounded-xl border border-slate-200 dark:border-slate-800 bg-slate-50 dark:bg-slate-950 px-3.5 py-2.5 text-xs cursor-pointer">
            <div>
              <span className="font-semibold text-slate-800 dark:text-slate-200 block">
                Leitura por voz suave e pop-up único (1x a cada 30s por corrida)
              </span>
              <span className="text-[11px] text-slate-500 dark:text-slate-400">
                Fala primeiro aceitar, analisar ou recusar corrida, valor e app.
              </span>
            </div>
            <input
              type="checkbox"
              checked={settings.voiceReadEnabled ?? true}
              onChange={(e) =>
                onChangeSettings({ ...settings, voiceReadEnabled: e.target.checked })
              }
              className="w-4 h-4 rounded accent-emerald-600 shrink-0"
            />
          </label>

          <div className="flex flex-wrap items-center justify-between gap-3 rounded-xl border border-slate-200 dark:border-slate-800 bg-slate-50 dark:bg-slate-950 px-3.5 py-2 text-xs">
            <span className="text-slate-600 dark:text-slate-400 font-medium">
              Tipo de voz
            </span>
            <div className="flex items-center gap-2">
              <div className="inline-flex p-1 rounded-lg bg-slate-200/80 dark:bg-slate-800">
                <button
                  type="button"
                  onClick={() => onChangeSettings({ ...settings, voiceGender: 'female' })}
                  className={`px-3 py-1 rounded-md font-medium transition-colors ${
                    (settings.voiceGender ?? 'female') !== 'male'
                      ? 'bg-white dark:bg-slate-900 text-slate-900 dark:text-white shadow-sm'
                      : 'text-slate-600 dark:text-slate-400'
                  }`}
                >
                  Feminina
                </button>
                <button
                  type="button"
                  onClick={() => onChangeSettings({ ...settings, voiceGender: 'male' })}
                  className={`px-3 py-1 rounded-md font-medium transition-colors ${
                    settings.voiceGender === 'male'
                      ? 'bg-white dark:bg-slate-900 text-slate-900 dark:text-white shadow-sm'
                      : 'text-slate-600 dark:text-slate-400'
                  }`}
                >
                  Masculina
                </button>
              </div>
              <button
                type="button"
                onClick={() =>
                  speakSoftRideVerdict(
                    {
                      app: '99',
                      fareBRL: 65.78,
                      pickupDistanceKm: 1.2,
                      tripDistanceKm: 14.5,
                      originAddress: 'Av. Paulista',
                      destinationAddress: 'Pinheiros',
                    },
                    { verdict: 'green' },
                    {
                      enabled: true,
                      bypassCooldown: true,
                      voiceGender: settings.voiceGender ?? 'female',
                    }
                  )
                }
                className="px-2.5 py-1 rounded-lg border border-sky-500/40 text-sky-600 dark:text-sky-400 font-semibold hover:bg-sky-500/10 transition-colors"
              >
                Testar
              </button>
            </div>
          </div>
        </div>

        {/* R$/km and R$/hour inputs */}
        <div className="grid grid-cols-2 gap-3">
          <div>
            <label className="block text-xs text-emerald-700 dark:text-emerald-400 font-medium mb-1">
              Verde mínimo (R$/km)
            </label>
            <input
              type="number"
              step="0.1"
              min="0.5"
              value={settings.minPerKmGreen}
              onChange={(e) =>
                onChangeSettings({
                  ...settings,
                  minPerKmGreen: Number(e.target.value) || 0,
                })
              }
              className="w-full rounded-xl border border-slate-200 dark:border-slate-700 bg-slate-50 dark:bg-slate-950 px-3 py-2 text-sm font-mono tabular-nums text-slate-900 dark:text-white focus:outline-none focus:ring-2 focus:ring-emerald-500"
            />
          </div>

          <div>
            <label className="block text-xs text-amber-700 dark:text-amber-400 font-medium mb-1">
              Amarelo piso (R$/km)
            </label>
            <input
              type="number"
              step="0.1"
              min="0.3"
              value={settings.minPerKmYellow}
              onChange={(e) =>
                onChangeSettings({
                  ...settings,
                  minPerKmYellow: Number(e.target.value) || 0,
                })
              }
              className="w-full rounded-xl border border-slate-200 dark:border-slate-700 bg-slate-50 dark:bg-slate-950 px-3 py-2 text-sm font-mono tabular-nums text-slate-900 dark:text-white focus:outline-none focus:ring-2 focus:ring-amber-500"
            />
          </div>

          <div>
            <label className="block text-xs text-emerald-700 dark:text-emerald-400 font-medium mb-1">
              Verde mínimo (R$/hora)
            </label>
            <input
              type="number"
              step="1"
              min="10"
              value={settings.minPerHourGreen}
              onChange={(e) =>
                onChangeSettings({
                  ...settings,
                  minPerHourGreen: Number(e.target.value) || 0,
                })
              }
              className="w-full rounded-xl border border-slate-200 dark:border-slate-700 bg-slate-50 dark:bg-slate-950 px-3 py-2 text-sm font-mono tabular-nums text-slate-900 dark:text-white focus:outline-none focus:ring-2 focus:ring-emerald-500"
            />
          </div>

          <div>
            <label className="block text-xs text-amber-700 dark:text-amber-400 font-medium mb-1">
              Amarelo piso (R$/hora)
            </label>
            <input
              type="number"
              step="1"
              min="10"
              value={settings.minPerHourYellow}
              onChange={(e) =>
                onChangeSettings({
                  ...settings,
                  minPerHourYellow: Number(e.target.value) || 0,
                })
              }
              className="w-full rounded-xl border border-slate-200 dark:border-slate-700 bg-slate-50 dark:bg-slate-950 px-3 py-2 text-sm font-mono tabular-nums text-slate-900 dark:text-white focus:outline-none focus:ring-2 focus:ring-amber-500"
            />
          </div>
        </div>

        {/* Vehicle Powertrain & Operational Cost Breakdown */}
        <div className="pt-3 border-t border-slate-100 dark:border-slate-800 space-y-3">
          <div className="flex items-center justify-between text-xs">
            <span className="font-medium text-slate-700 dark:text-slate-300">
              Custo operacional do carro
            </span>
            <span className="font-mono tabular-nums font-bold text-slate-900 dark:text-white">
              R$ {vehicleBreakdown.totalPerKm.toFixed(2).replace('.', ',')}/km
            </span>
          </div>

          <div
            className="grid grid-cols-3 gap-1 p-1 rounded-xl bg-slate-100 dark:bg-slate-800"
            role="radiogroup"
            aria-label="Tipo de motorização do veículo"
          >
            {(
              [
                { id: 'combustion', label: 'Combustão' },
                { id: 'hybrid', label: 'Híbrido' },
                { id: 'electric', label: 'Elétrico' },
              ] as Array<{ id: VehicleType; label: string }>
            ).map((opt) => (
              <button
                key={opt.id}
                type="button"
                role="radio"
                aria-checked={activeVehicleType === opt.id}
                onClick={() => applyVehiclePatch({ vehicleType: opt.id })}
                className={`py-1.5 px-2 rounded-lg text-xs font-semibold transition-colors whitespace-nowrap ${
                  activeVehicleType === opt.id
                    ? 'bg-emerald-600 text-white shadow-xs'
                    : 'text-slate-600 dark:text-slate-400 hover:text-slate-900 dark:hover:text-white'
                }`}
              >
                {opt.label}
              </button>
            ))}
          </div>

          {activeVehicleType === 'electric' ? (
            <div className="grid grid-cols-3 gap-2.5">
              <div>
                <label className="block text-[11px] text-slate-500 dark:text-slate-400 mb-1">
                  Energia (R$/kWh)
                </label>
                <input
                  type="number"
                  step="0.05"
                  min="0.1"
                  value={settings.electricityPricePerKwh ?? 0.85}
                  onChange={(e) =>
                    applyVehiclePatch({
                      electricityPricePerKwh: Math.max(0, Number(e.target.value) || 0),
                    })
                  }
                  className="w-full rounded-lg border border-slate-200 dark:border-slate-700 bg-slate-50 dark:bg-slate-950 px-2.5 py-1.5 text-xs font-mono tabular-nums text-slate-900 dark:text-white"
                />
              </div>

              <div>
                <label className="block text-[11px] text-slate-500 dark:text-slate-400 mb-1">
                  Eficiência (km/kWh)
                </label>
                <input
                  type="number"
                  step="0.2"
                  min="1"
                  value={settings.electricKmPerKwh ?? 6.8}
                  onChange={(e) =>
                    applyVehiclePatch({
                      electricKmPerKwh: Math.max(0.5, Number(e.target.value) || 6.8),
                    })
                  }
                  className="w-full rounded-lg border border-slate-200 dark:border-slate-700 bg-slate-50 dark:bg-slate-950 px-2.5 py-1.5 text-xs font-mono tabular-nums text-slate-900 dark:text-white"
                />
              </div>

              <div>
                <label className="block text-[11px] text-slate-500 dark:text-slate-400 mb-1">
                  Manutenção (R$/km)
                </label>
                <input
                  type="number"
                  step="0.01"
                  min="0"
                  value={settings.electricMaintenancePerKm ?? 0.07}
                  onChange={(e) =>
                    applyVehiclePatch({
                      electricMaintenancePerKm: Math.max(0, Number(e.target.value) || 0),
                    })
                  }
                  className="w-full rounded-lg border border-slate-200 dark:border-slate-700 bg-slate-50 dark:bg-slate-950 px-2.5 py-1.5 text-xs font-mono tabular-nums text-slate-900 dark:text-white"
                />
              </div>
            </div>
          ) : activeVehicleType === 'hybrid' ? (
            <div className="space-y-2.5">
              <div className="grid grid-cols-3 gap-2.5">
                <div>
                  <label className="block text-[11px] text-slate-500 dark:text-slate-400 mb-1">
                    Combustível (R$/L)
                  </label>
                  <input
                    type="number"
                    step="0.05"
                    min="1"
                    value={settings.fuelPricePerLiter}
                    onChange={(e) =>
                      applyVehiclePatch({
                        fuelPricePerLiter: Math.max(0, Number(e.target.value) || 0),
                      })
                    }
                    className="w-full rounded-lg border border-slate-200 dark:border-slate-700 bg-slate-50 dark:bg-slate-950 px-2.5 py-1.5 text-xs font-mono tabular-nums text-slate-900 dark:text-white"
                  />
                </div>

                <div>
                  <label className="block text-[11px] text-slate-500 dark:text-slate-400 mb-1">
                    Consumo (km/L)
                  </label>
                  <input
                    type="number"
                    step="0.5"
                    min="1"
                    value={settings.hybridKmPerLiter ?? 18.5}
                    onChange={(e) =>
                      applyVehiclePatch({
                        hybridKmPerLiter: Math.max(0.5, Number(e.target.value) || 18.5),
                      })
                    }
                    className="w-full rounded-lg border border-slate-200 dark:border-slate-700 bg-slate-50 dark:bg-slate-950 px-2.5 py-1.5 text-xs font-mono tabular-nums text-slate-900 dark:text-white"
                  />
                </div>

                <div>
                  <label className="block text-[11px] text-slate-500 dark:text-slate-400 mb-1">
                    Manutenção (R$/km)
                  </label>
                  <input
                    type="number"
                    step="0.01"
                    min="0"
                    value={settings.hybridMaintenancePerKm ?? 0.11}
                    onChange={(e) =>
                      applyVehiclePatch({
                        hybridMaintenancePerKm: Math.max(0, Number(e.target.value) || 0),
                      })
                    }
                    className="w-full rounded-lg border border-slate-200 dark:border-slate-700 bg-slate-50 dark:bg-slate-950 px-2.5 py-1.5 text-xs font-mono tabular-nums text-slate-900 dark:text-white"
                  />
                </div>
              </div>

              <div className="grid grid-cols-3 gap-2.5 rounded-xl border border-slate-200 dark:border-slate-800 bg-slate-50 dark:bg-slate-950 p-2.5">
                <div>
                  <label className="block text-[10px] text-slate-500 dark:text-slate-400 mb-1">
                    Plug-in % elét.
                  </label>
                  <input
                    type="number"
                    step="5"
                    min="0"
                    max="100"
                    value={settings.hybridElectricSharePct ?? 0}
                    onChange={(e) =>
                      applyVehiclePatch({
                        hybridElectricSharePct: Math.max(
                          0,
                          Math.min(100, Number(e.target.value) || 0)
                        ),
                      })
                    }
                    className="w-full rounded-lg border border-slate-200 dark:border-slate-700 bg-white dark:bg-slate-900 px-2.5 py-1.5 text-xs font-mono tabular-nums text-slate-900 dark:text-white"
                  />
                </div>

                <div>
                  <label className="block text-[10px] text-slate-500 dark:text-slate-400 mb-1">
                    Tarifa (R$/kWh)
                  </label>
                  <input
                    type="number"
                    step="0.05"
                    min="0.1"
                    value={settings.electricityPricePerKwh ?? 0.85}
                    onChange={(e) =>
                      applyVehiclePatch({
                        electricityPricePerKwh: Math.max(0, Number(e.target.value) || 0),
                      })
                    }
                    className="w-full rounded-lg border border-slate-200 dark:border-slate-700 bg-white dark:bg-slate-900 px-2.5 py-1.5 text-xs font-mono tabular-nums text-slate-900 dark:text-white"
                  />
                </div>

                <div>
                  <label className="block text-[10px] text-slate-500 dark:text-slate-400 mb-1">
                    Cons. (km/kWh)
                  </label>
                  <input
                    type="number"
                    step="0.2"
                    min="1"
                    value={settings.electricKmPerKwh ?? 6.8}
                    onChange={(e) =>
                      applyVehiclePatch({
                        electricKmPerKwh: Math.max(0.5, Number(e.target.value) || 6.8),
                      })
                    }
                    className="w-full rounded-lg border border-slate-200 dark:border-slate-700 bg-white dark:bg-slate-900 px-2.5 py-1.5 text-xs font-mono tabular-nums text-slate-900 dark:text-white"
                  />
                </div>
              </div>
            </div>
          ) : (
            <div className="grid grid-cols-3 gap-2.5">
              <div>
                <label className="block text-[11px] text-slate-500 dark:text-slate-400 mb-1">
                  Combustível (R$/L)
                </label>
                <input
                  type="number"
                  step="0.05"
                  min="1"
                  value={settings.fuelPricePerLiter}
                  onChange={(e) =>
                    applyVehiclePatch({
                      fuelPricePerLiter: Math.max(0, Number(e.target.value) || 0),
                    })
                  }
                  className="w-full rounded-lg border border-slate-200 dark:border-slate-700 bg-slate-50 dark:bg-slate-950 px-2.5 py-1.5 text-xs font-mono tabular-nums text-slate-900 dark:text-white"
                />
              </div>

              <div>
                <label className="block text-[11px] text-slate-500 dark:text-slate-400 mb-1">
                  Consumo (km/L)
                </label>
                <input
                  type="number"
                  step="0.5"
                  min="1"
                  value={settings.kmPerLiter}
                  onChange={(e) =>
                    applyVehiclePatch({
                      kmPerLiter: Math.max(0.5, Number(e.target.value) || 11.5),
                    })
                  }
                  className="w-full rounded-lg border border-slate-200 dark:border-slate-700 bg-slate-50 dark:bg-slate-950 px-2.5 py-1.5 text-xs font-mono tabular-nums text-slate-900 dark:text-white"
                />
              </div>

              <div>
                <label className="block text-[11px] text-slate-500 dark:text-slate-400 mb-1">
                  Manutenção (R$/km)
                </label>
                <input
                  type="number"
                  step="0.02"
                  min="0"
                  value={settings.maintenancePerKm}
                  onChange={(e) =>
                    applyVehiclePatch({
                      maintenancePerKm: Math.max(0, Number(e.target.value) || 0),
                    })
                  }
                  className="w-full rounded-lg border border-slate-200 dark:border-slate-700 bg-slate-50 dark:bg-slate-950 px-2.5 py-1.5 text-xs font-mono tabular-nums text-slate-900 dark:text-white"
                />
              </div>
            </div>
          )}

          <p className="text-[11px] font-mono tabular-nums text-slate-500 dark:text-slate-400">
            {activeVehicleType === 'electric'
              ? `Energia R$ ${vehicleBreakdown.energyPerKm.toFixed(2).replace('.', ',')}/km + Manut. R$ ${vehicleBreakdown.maintenancePerKm.toFixed(2).replace('.', ',')}/km · ${(100 / Math.max(0.5, settings.electricKmPerKwh ?? 6.8)).toFixed(1).replace('.', ',')} kWh/100km`
              : activeVehicleType === 'hybrid'
                ? `${Math.round(settings.hybridElectricSharePct ?? 0) > 0 ? `Misto (${Math.round(settings.hybridElectricSharePct ?? 0)}% elét.): ` : 'Híbrido (HEV): '}Energia R$ ${vehicleBreakdown.energyPerKm.toFixed(2).replace('.', ',')}/km + Manut. R$ ${vehicleBreakdown.maintenancePerKm.toFixed(2).replace('.', ',')}/km`
                : `Combustível R$ ${vehicleBreakdown.energyPerKm.toFixed(2).replace('.', ',')}/km + Manut. R$ ${vehicleBreakdown.maintenancePerKm.toFixed(2).replace('.', ',')}/km`}
          </p>
        </div>
      </section>

      <ConfirmActionModal
        open={confirmResetOpen}
        title="Restaurar padrão"
        message="Deseja restaurar as metas do semáforo e os custos do veículo para os valores padrão?"
        confirmLabel="Restaurar"
        tone="warning"
        onCancel={() => setConfirmResetOpen(false)}
        onConfirm={() => {
          onChangeSettings(DEFAULT_DRIVER_SETTINGS);
          setConfirmResetOpen(false);
        }}
      />
    </div>
  );
}
