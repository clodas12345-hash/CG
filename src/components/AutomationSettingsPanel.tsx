import { Bell, Camera, MapPin, Mic, RotateCcw, Users } from 'lucide-react';
import { useState } from 'react';
import type {
  AutomationConfig,
  AutomationMode,
  DeviceLayoutMode,
  DriverSettings,
  SplitZoneId,
} from '../types/ride';
import { DEFAULT_DRIVER_SETTINGS } from '../utils/rideCalculator';

interface AutomationSettingsPanelProps {
  deviceLayout: DeviceLayoutMode;
  settings: DriverSettings;
  onChangeSettings: (next: DriverSettings) => void;
  automation: AutomationConfig;
  onChangeAutomation: (next: AutomationConfig) => void;
  onManualAction: (mode: 'tap' | 'swipe_down') => void;
}

export function AutomationSettingsPanel({
  deviceLayout,
  settings,
  onChangeSettings,
  automation,
  onChangeAutomation,
  onManualAction,
}: AutomationSettingsPanelProps) {
  const [notifStatus, setNotifStatus] = useState<string>(() =>
    typeof Notification !== 'undefined' ? Notification.permission : 'unsupported'
  );
  const [mediaStatus, setMediaStatus] = useState<'idle' | 'granted' | 'denied'>('idle');
  const [geoStatus, setGeoStatus] = useState<'idle' | 'granted' | 'denied'>('idle');
  const [contactsNote, setContactsNote] = useState<string | null>(null);

  const requestNotifications = async () => {
    if (typeof Notification === 'undefined') {
      setNotifStatus('unsupported');
      return;
    }
    const res = await Notification.requestPermission();
    setNotifStatus(res);
    if (res === 'granted') {
      new Notification('RotaLucro · Notificações Ativas', {
        body: 'Alertas flutuantes e push liberados para novas corridas.',
      });
    }
  };

  const requestCameraAndMic = async () => {
    if (!navigator.mediaDevices?.getUserMedia) {
      setMediaStatus('denied');
      return;
    }
    try {
      const stream = await navigator.mediaDevices.getUserMedia({ video: true, audio: true });
      stream.getTracks().forEach((t) => t.stop());
      setMediaStatus('granted');
    } catch {
      setMediaStatus('denied');
    }
  };

  const requestGeolocation = () => {
    if (!navigator.geolocation) {
      setGeoStatus('denied');
      return;
    }
    navigator.geolocation.getCurrentPosition(
      () => setGeoStatus('granted'),
      () => setGeoStatus('denied'),
      { enableHighAccuracy: true, timeout: 8000 }
    );
  };

  const requestContacts = async () => {
    const nav = navigator as Navigator & {
      contacts?: { select: (props: string[], opts?: { multiple?: boolean }) => Promise<unknown[]> };
    };
    if (nav.contacts?.select) {
      try {
        await nav.contacts.select(['name', 'tel'], { multiple: false });
        setContactsNote('Acesso a contatos liberado no navegador.');
      } catch {
        setContactsNote('Seleção de contatos cancelada.');
      }
    } else {
      setContactsNote('Permissão READ_CONTACTS declarada no APK Android para acesso nativo.');
    }
  };

  const updateFuelCost = (fuelPrice: number, kmPerL: number, maint: number) => {
    const fuelPerKm = kmPerL > 0 ? fuelPrice / kmPerL : 0;
    const totalCost = Math.round((fuelPerKm + maint) * 100) / 100;
    onChangeSettings({
      ...settings,
      fuelPricePerLiter: fuelPrice,
      kmPerLiter: kmPerL,
      maintenancePerKm: maint,
      costPerKm: totalCost,
    });
  };

  return (
    <div className="space-y-6">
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

        {/* Tablet Split-Screen Zone Isolation */}
        {deviceLayout === 'tablet_3' && (
          <div className="rounded-xl border border-slate-200 dark:border-slate-800 bg-slate-50 dark:bg-slate-950 p-3.5 space-y-3">
            <div>
              <p className="text-xs font-semibold text-slate-900 dark:text-white">
                Zona exclusiva do clicador (Tela Dividida em 3)
              </p>
              <p className="text-[11px] text-slate-500 dark:text-slate-400 mt-0.5">
                Escolha apenas uma parte da tela para o clicador trabalhar; as outras 2 ficam somente em leitura de ganhos.
              </p>
            </div>

            <div className="grid grid-cols-3 gap-2">
              {(
                [
                  { id: 'left', label: 'Esquerda' },
                  { id: 'center', label: 'Centro' },
                  { id: 'right', label: 'Direita' },
                ] as Array<{ id: SplitZoneId; label: string }>
              ).map((z) => (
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
                  Qualquer das 3 telas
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
            onClick={() => onChangeSettings(DEFAULT_DRIVER_SETTINGS)}
            className="inline-flex items-center gap-1.5 text-xs font-medium text-slate-500 hover:text-slate-900 dark:text-slate-400 dark:hover:text-white transition-colors"
          >
            <RotateCcw className="w-3.5 h-3.5" />
            Padrão
          </button>
        </div>

        {/* Evaluate Mode */}
        <div className="flex items-center justify-between gap-3 text-xs">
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

        {/* Vehicle Cost Breakdown */}
        <div className="pt-3 border-t border-slate-100 dark:border-slate-800 space-y-3">
          <div className="flex items-center justify-between text-xs">
            <span className="font-medium text-slate-700 dark:text-slate-300">
              Custo operacional do carro
            </span>
            <span className="font-mono tabular-nums font-bold text-slate-900 dark:text-white">
              R$ {settings.costPerKm.toFixed(2)}/km
            </span>
          </div>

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
                  updateFuelCost(
                    Number(e.target.value) || 0,
                    settings.kmPerLiter,
                    settings.maintenancePerKm
                  )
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
                  updateFuelCost(
                    settings.fuelPricePerLiter,
                    Number(e.target.value) || 1,
                    settings.maintenancePerKm
                  )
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
                  updateFuelCost(
                    settings.fuelPricePerLiter,
                    settings.kmPerLiter,
                    Number(e.target.value) || 0
                  )
                }
                className="w-full rounded-lg border border-slate-200 dark:border-slate-700 bg-slate-50 dark:bg-slate-950 px-2.5 py-1.5 text-xs font-mono tabular-nums text-slate-900 dark:text-white"
              />
            </div>
          </div>
        </div>
      </section>

      {/* Permissions & Push/Floating Notifications Section */}
      <section className="rounded-2xl border border-slate-200 dark:border-slate-800 bg-white dark:bg-slate-900 p-5 space-y-4">
        <div>
          <h2 className="text-base font-semibold text-slate-900 dark:text-white">
            Notificações Push, Flutuantes e Permissões do Sistema
          </h2>
          <p className="text-xs text-slate-500 dark:text-slate-400 mt-0.5">
            Todas as permissões também estão habilitadas no AndroidManifest.xml do APK (sobreposição, acessibilidade, segundo plano, câmera, microfone, contatos e GPS).
          </p>
        </div>

        <div className="grid grid-cols-1 sm:grid-cols-2 gap-2.5">
          <button
            type="button"
            onClick={requestNotifications}
            className="flex items-center justify-between gap-2 px-3.5 py-2.5 rounded-xl border border-slate-200 dark:border-slate-700 hover:bg-slate-50 dark:hover:bg-slate-800 text-xs font-semibold text-slate-800 dark:text-slate-200 transition-colors"
          >
            <span className="inline-flex items-center gap-2">
              <Bell className="w-4 h-4 text-emerald-500" />
              Notificações Push e Flutuantes
            </span>
            <span className="font-mono text-[11px] text-slate-500 dark:text-slate-400">
              {notifStatus === 'granted' ? 'Liberado' : notifStatus === 'denied' ? 'Bloqueado' : 'Ativar'}
            </span>
          </button>

          <button
            type="button"
            onClick={requestCameraAndMic}
            className="flex items-center justify-between gap-2 px-3.5 py-2.5 rounded-xl border border-slate-200 dark:border-slate-700 hover:bg-slate-50 dark:hover:bg-slate-800 text-xs font-semibold text-slate-800 dark:text-slate-200 transition-colors"
          >
            <span className="inline-flex items-center gap-2">
              <Camera className="w-4 h-4 text-sky-500" />
              <Mic className="w-4 h-4 text-sky-500 -ml-1" />
              Câmera e Microfone
            </span>
            <span className="font-mono text-[11px] text-slate-500 dark:text-slate-400">
              {mediaStatus === 'granted' ? 'Liberado' : mediaStatus === 'denied' ? 'Negado' : 'Ativar'}
            </span>
          </button>

          <button
            type="button"
            onClick={requestGeolocation}
            className="flex items-center justify-between gap-2 px-3.5 py-2.5 rounded-xl border border-slate-200 dark:border-slate-700 hover:bg-slate-50 dark:hover:bg-slate-800 text-xs font-semibold text-slate-800 dark:text-slate-200 transition-colors"
          >
            <span className="inline-flex items-center gap-2">
              <MapPin className="w-4 h-4 text-amber-500" />
              Localização (Mapa de Calor)
            </span>
            <span className="font-mono text-[11px] text-slate-500 dark:text-slate-400">
              {geoStatus === 'granted' ? 'Liberado' : geoStatus === 'denied' ? 'Negado' : 'Ativar'}
            </span>
          </button>

          <button
            type="button"
            onClick={requestContacts}
            className="flex items-center justify-between gap-2 px-3.5 py-2.5 rounded-xl border border-slate-200 dark:border-slate-700 hover:bg-slate-50 dark:hover:bg-slate-800 text-xs font-semibold text-slate-800 dark:text-slate-200 transition-colors"
          >
            <span className="inline-flex items-center gap-2">
              <Users className="w-4 h-4 text-emerald-500" />
              Contatos
            </span>
            <span className="font-mono text-[11px] text-slate-500 dark:text-slate-400">
              {contactsNote ? 'Verificado' : 'Ativar'}
            </span>
          </button>
        </div>

        {contactsNote && (
          <p className="text-[11px] text-slate-500 dark:text-slate-400">
            {contactsNote}
          </p>
        )}
      </section>
    </div>
  );
}
